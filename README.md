# NexTAK ICU

把手機相機（之後還有螢幕、USB 攝影機、HDMI 擷取卡、IP 攝影機與其他連到手機的設備）的即時影像推到 MediaMTX 影像伺服器，讓 ATAK 與網頁觀看。

- **獨立 App**：`app/`
- **可重用的推流核心**：`stream-core/`（Android library）。其他 App（例如 NexTAK）可以直接引用這個模組。

授權：Apache-2.0（見 `LICENSE`、`NOTICE`）。與 TAK 協定互通，但不是官方 TAK 產品。

## 目前進度（0.1.0，第 1 階段）

| 功能 | 狀態 |
|---|---|
| 掃 QR、從相簿選 QR 圖片，或貼上網頁文字匯入伺服器設定（RTMP/RTMPS/RTSP/RTSPS/SRT 位址或 App JSON） | 已實作，有單元測試 |
| 推流位址組合（RTSP、RTSPS、RTMP、RTMPS、SRT） | 已實作，有單元測試 |
| 自動選擇推流方式：區網／VPN 用 SRT→RTSP→RTMP，公網只用加密方式（SRT→RTSPS→RTMPS），可手動鎖定 | 已實作，有單元測試 |
| 失敗自動換下一種方式；整輪失敗後 1、2、4…30 秒重試；換網路立即重試；金鑰失效時停止並提示 | 已實作，有單元測試 |
| 推流金鑰以 Android Keystore 加密保存；記錄與畫面上遮蔽金鑰；匯入與設定頁禁止截圖 | 已實作 |
| 相機推流（前後鏡頭、補光燈、雙指縮放）、自動調整位元率、過熱降畫質 | 已實作，**尚未實機驗證** |
| 前景服務：螢幕關閉或切到其他 App 時持續推流，通知列可停止 | 已實作，**尚未實機驗證** |
| 主畫面：全螢幕預覽、大按鈕、狀態列（綠／黃／紅）、連線詳情 | 已實作，**尚未實機驗證** |
| 推流中切換來源：手機相機、USB 攝影機／熱像儀／HDMI 擷取卡（UVC）、手機螢幕（例如無人機 App） | 已實作，**尚未實機驗證** |
| 轉推網路設備：RTSP 來源（IP 攝影機、遙控器、編碼器）拉流後直接轉推，不重新編碼；H.264/H.265，AAC 聲音一併轉推；最多同時 5 路 | 已實作，NAL 處理有單元測試，**尚未實機驗證** |
| 畫面疊字：呼號、時間（本地或 UTC）、MGRS 或經緯度、方位 | 已實作，MGRS 與文字格式有單元測試，**尚未實機驗證** |
| 推流中拍照（含 GPS EXIF）與本機錄影，存到相簿「NexTAK ICU」 | 已實作，**尚未實機驗證** |
| 繁體中文介面，英文為第二語言 | 已實作 |
| App 內更新：從 GitHub Releases 檢查、下載，驗證 SHA-256 與簽章後安裝（見 `docs/RELEASE.md`） | 已實作，有單元測試，**尚未實機驗證** |

尚未實機驗證的項目，以實機測試結果為準（見 `docs/TESTING.md`）。

## 建置

需要 JDK 17 以上與 Android SDK（compileSdk 36）。

```bash
./gradlew :stream-core:testDebugUnitTest   # 單元測試
./gradlew :app:assembleDebug               # 產生 app/build/outputs/apk/debug/app-debug.apk
```

RootEncoder 由 JitPack 發佈，建置時需要能連到 `jitpack.io`。

## 伺服器位址格式

`<dev>` 手機短名、`<key>` 推流金鑰、`<name>` 畫面名稱（小寫英數與 `-`）。

| 方式 | 位址 |
|---|---|
| RTSP | `rtsp://<dev>:<key>@<host>:8554/dev/<dev>/<name>` |
| RTSPS | `rtsps://<dev>:<key>@<tls_host>:8322/dev/<dev>/<name>` |
| RTMP | `rtmp://<host>:1935/dev/<dev>/<name>?user=<dev>&pass=<key>` |
| RTMPS | `rtmps://<tls_host>:1936/dev/<dev>/<name>?user=<dev>&pass=<key>` |
| SRT | `srt://<host>:8890?streamid=publish:dev/<dev>/<name>:<dev>:<key>` |

App 專用 QR（JSON）：

```json
{"v":1,"dev":"phone1","key":"...","hosts":["192.0.2.10"],"tls_host":"stream.example.com","srt":false,"name":"cam"}
```

## 在其他 App 中使用 stream-core

```kotlin
// settings.gradle.kts：includeBuild 或把本 repo 當 Git submodule 加入後
implementation(project(":stream-core"))
```

主要類別：`ProfileImporter`（匯入）、`ProfileRepository`（加密保存）、`StreamService`（前景服務，主畫面＋轉推）、`StreamSession`（相機／USB／螢幕推流）、`RelaySession`（RTSP 轉推，不重新編碼）、`RoutedSession`（共用的選擇、切換、重連）、`StreamStatus`（狀態）。
