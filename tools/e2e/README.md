# 本機端對端測試：壞網路與長時間推流

用真的推流程式碼（`RelaySession` → RootEncoder）推到本機 MediaMTX，中間經過 `netimpair.py` 模擬掉包、延遲、頻寬不足和斷線。再從伺服器端讀回來，檢查觀看端實際收到什麼。只在本機跑，不進 CI。

## 準備（一次）

1. MediaMTX（任何近期版本），SRT 開在 8890、RTSP 開在 8554、RTMP 開在 1935，路徑不限制發布。
2. 一路來源推到 `rtsp://127.0.0.1:8554/src`，例如：

   ```
   ffmpeg -re -f lavfi -i testsrc2=size=640x360:rate=30 -f lavfi -i sine=frequency=440:sample_rate=48000 \
     -c:v libx264 -preset ultrafast -tune zerolatency -g 60 -b:v 1500k -pix_fmt yuv420p -c:a aac -b:a 64k \
     -f rtsp -rtsp_transport tcp rtsp://127.0.0.1:8554/src
   ```

3. 三個模擬器（設定檔放在 `E2E_RIG`，預設 `/tmp/mtx`）。`reader.sh` 也要複製到同一個資料夾：

   ```
   python3 tools/e2e/netimpair.py udp 9890 8890 /tmp/mtx/imp_srt.json
   python3 tools/e2e/netimpair.py tcp 9554 8554 /tmp/mtx/imp_rtsp.json
   python3 tools/e2e/netimpair.py tcp 9935 1935 /tmp/mtx/imp_rtmp.json
   cp tools/e2e/reader.sh /tmp/mtx/
   ```

## 執行

```
./gradlew :stream-core:testDebugUnitTest -Pe2e -Pe2eScenario=SRT --tests '*RelayE2eTest.outages'
python3 tools/e2e/analyze.py stream-core/build/e2e/outages_srt
```

情境：`lossy`（掉包 2%→8%、延遲）、`outages`（斷線 5／15／45 秒）、`squeeze`（頻寬 900 kbps）、`long`（`-Pe2eSeconds=1800`）。協定：`SRT`、`RTSP`、`RTMP`。

`analyze.py` 逐段印出：有畫面的秒數、最長中斷、fps、斷線結束後幾秒恢復，以及伺服器看到幾次重新發布。

## 2026-12-23 結果（v0.17.0）

來源 640×360、30 fps、1.5 Mbps，含 AAC 聲音。

| 情境 | SRT | RTSP | RTMP |
|---|---|---|---|
| 延遲 40ms＋掉包 2% | 不斷線，30 fps，聲音完整 | 不斷線，30 fps | 不斷線，30 fps |
| 延遲 80ms＋掉包 8% | 不斷線，27 fps（延遲 1000ms 補不及的部分） | 不斷線，30 fps | 不斷線，30 fps |
| 斷線 5 秒 | 不重連，緩衝補回 | 同左 | 同左 |
| 斷線 15 秒後恢復 | 5 秒內有畫面 | 立即 | 3 秒 |
| 斷線 45 秒後恢復 | 11 秒（修正前：永遠不會） | 立即 | 2 秒 |
| 頻寬 900 kbps（來源 1.5 Mbps） | 轉推無法降畫質，剩 10 fps，不斷線；狀態顯示壅塞 | 卡頓不斷線 | — |
| 30 分鐘，延遲 40ms＋掉包 0.5% | 1797/1800 秒有畫面，30 fps，記憶體穩定 | — | — |

這次找到並修正的問題：

- 轉推有 AAC 聲音的來源時，RTSP 函式庫 5.4.0 遇到一包多段聲音（RFC 3640）會送出空資料，SRT 伺服器每 3 秒踢掉連線。上游的修正版要求 compileSdk 37，所以改為內建 RTSP 用戶端並套上修正（third_party/rtsp-client），並修正聲音時間戳（時脈換算、同一包多段要依序排開）。
- 轉推的影像時間戳單位錯了 1000 倍（微秒當成毫秒）。
- 轉推多 slice 編碼的來源時，每個 slice 被當成一格送出（伺服器看到 43 fps）。現在同一時間戳的 NAL 合成一格。
- SRT 斷線超過伺服器逾時後，App 一直顯示推流中，但伺服器已經關掉這條連線，再也收不到畫面。現在 6 秒沒有伺服器回應就重連（相機推流、第二伺服器、轉推都適用）。
- 重連間隔最長 30 秒改成 8 秒。
- SRT 走 UDP，頻寬不足時傳送佇列不會塞住，App 看不出壅塞，相機推流的自動降畫質也不會啟動。改用伺服器回報的往返延遲（比連線中最好的值多 100ms 算壅塞）。重送次數不能用：即使沒掉包，伺服器重複的掉包回報也會讓它每秒增加上百。

模擬器注意：抖動要保持封包順序（真實網路如此），隨機打亂順序會讓 SRT 看起來嚴重掉包。
