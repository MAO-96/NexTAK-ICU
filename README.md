# NexTAK ICU

把手機相機（之後還有螢幕、USB 攝影機、HDMI 擷取卡、IP 攝影機與其他連到手機的設備）的即時影像推到 MediaMTX 影像伺服器，讓 ATAK 與網頁觀看。

- **獨立 App**：`app/`
- **可重用的推流核心**：`stream-core/`（Android library）。其他 App（例如 NexTAK）可以直接引用這個模組。

授權：Apache-2.0（見 `LICENSE`、`NOTICE`）。與 TAK 協定互通，但不是官方 TAK 產品。

## 功能（0.24.6）

完整版本紀錄見 `CHANGELOG.md`。

| 類別 | 內容 |
|---|---|
| 來源 | 手機前後鏡頭、USB 攝影機／熱像儀／HDMI 擷取卡（UVC，插拔自動切換）、手機螢幕；推流中可切換 |
| 轉發 | RTSP 來源（IP 攝影機、遙控器、編碼器）拉流後直接轉推，不重新編碼；H.264/H.265＋AAC；最多同時 5 路 |
| 推流方式 | SRT、RTSP、RTSPS、RTMP、RTMPS；自動選擇（公網優先加密方式，未加密時持續警告）或手動鎖定；RTSP 可選 TCP／UDP；自訂伺服器位址；匯入自簽 CA；可同時推到第二台伺服器（選用） |
| 畫質 | 480p～4K、最高 60fps；H.264／H.265／AV1；手動或自動位元率；過熱、低電量自動降畫質；影像濾鏡 |
| 連線 | 失敗自動換方式、退避重試；換網路（含換 Wi-Fi）立即重連；認證連續被拒才停止；直播中保持 CPU 與 Wi-Fi 喚醒 |
| 區網模式 | 不需伺服器，MPEG-TS over UDP 多播到區網 |
| ATAK | 影像內嵌 KLV（MISB ST 0601：位置、高度、鏡頭方位、俯仰、視角），走 SRT 與區網模式；區網 CoT 多播；選用 TAK Server（匯入資料包，或伺服器 CA＋使用者憑證，雙向 TLS；可存多台切換）；地圖上顯示攝影機圖示；CoT 可附上觀看位址，ATAK 點圖示直接看畫面；背景持續定位，過期位置不送 |
| 現場操作 | 畫面疊字（呼號、時間、MGRS／經緯度、方位）、拍照（含 GPS EXIF）、本機錄影（由背景服務負責，空間不足自動停止）、斷線時自動補錄（可選，預設關閉）、快速設定方塊、桌面小工具、夜間模式 |
| 安全 | 推流金鑰以 Android Keystore 加密；紀錄與畫面遮蔽金鑰；匯入與設定頁禁止截圖 |
| 診斷 | 連線事件、失敗與當機紀錄存在手機（金鑰遮蔽、不上傳），可由使用者分享 |
| 更新 | App 內從 GitHub Releases 更新，驗證 SHA-256 與簽章 |
| 介面 | 繁體中文為主、英文第二語言（App 內可切換）；低調戰術風深色介面；平板與橫向版面（控制列改到右側） |

實機驗證方式見 `docs/TESTING.md`。

## 建置

需要 JDK 17 以上與 Android SDK（compileSdk 36）。

```bash
./gradlew :stream-core:testDebugUnitTest   # 單元測試
./gradlew :app:assembleDebug               # 產生 app/build/outputs/apk/debug/app-debug.apk
```

RootEncoder 由 JitPack 發佈，建置時需要能連到 `jitpack.io`。它的 `srt`、`udp` 模組改用 `third_party/` 裡加了 KLV 資料軌的版本（見 `third_party/README.md`）。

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
