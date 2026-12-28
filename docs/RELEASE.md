# 發佈新版

App 內更新從本 repo 的 GitHub Releases 下載。Android 只接受**相同簽章**的更新，所以發佈金鑰就是更新的信任根：只存在 GitHub Secrets 與擁有者的離線備份，**不得提交進 repo**。

## 一次性設定：GitHub Secrets

Repo → Settings → Secrets and variables → Actions → New repository secret，新增四個：

| 名稱 | 內容 |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | PKCS12 金鑰檔的 base64 |
| `RELEASE_KEYSTORE_PASSWORD` | 金鑰檔密碼 |
| `RELEASE_KEY_ALIAS` | 金鑰別名 |
| `RELEASE_KEY_PASSWORD` | 金鑰密碼（PKCS12 與金鑰檔密碼相同） |

產生金鑰（只做一次，之後永遠用同一把）：

```bash
keytool -genkeypair -storetype pkcs12 -keystore release.p12 -alias nextak-icu \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=NexTAK ICU"
base64 -w0 release.p12   # 貼到 RELEASE_KEYSTORE_BASE64
```

## 每次發佈

1. 改 `gradle.properties` 的 `appVersion`（例如 `0.1.0` → `0.2.0`），在 `CHANGELOG.md` 加一段 `## [0.2.0] - 日期`。
2. 合併進 `main`。`Release` workflow 會建置簽章 APK、算 SHA-256，建立 tag `v0.2.0` 與 Release。版本號沒有比最新 Release 大時 workflow 會失敗。
3. 使用者開 App 時會看到「有新版本」，或在「設定 → 系統 → 軟體更新」手動檢查。

versionCode = 主 × 1,000,000 ＋ 次 × 1,000 ＋ 修，保證新版永遠比較大。

## App 端的檢查

下載後要以下全部相符才交給系統安裝：檔案大小、SHA-256（GitHub 的 digest 或 `.sha256` 附檔，兩者都沒有就不裝）、套件名稱、版本比目前新、簽章憑證與目前安裝的相同。只看正式 Release，不看 draft 與 prerelease。

注意：自己用 debug 建置裝的版本簽章不同，無法經 App 內更新升級，要先解除安裝再裝正式版。
