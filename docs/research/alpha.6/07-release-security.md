# YuaNav `v0.1.0-alpha.6` 研究報告 07：發布安全、簽章一致性、授權合規與公開閘門稽核

> **稽核日期**：2026-12-29
> **倉庫狀態**：`https://github.com/hmy0901/YuaNav` — **`PRIVATE`（維持私人，未改寫歷史、未強制推送、未切換公開）**
> **稽核總評**：工作樹、全部 14 支歷代 APK（`alpha.1`–`alpha.6`）、所有新截圖與依賴均 **0 筆秘密／金鑰／Token／專有二進位外洩**，`AGPL-3.0-only` 100% 合規；依既有閘門規範，因舊歷史 commit `c239e67` 與 `5b066fc` 之 4 行無密碼家目錄路徑仍待使用者明確拍板 **選項 A / 選項 B**，本版繼續維持 **`PRIVATE`**。

---

## 1. 正式簽章與版本一致性核對（`versionCode = 6`）

沿用 `alpha.2`–`alpha.5` 倉外持久 RSA-4096 Release Keystore（位於 `~/.yuanav-signing/`，絕不提交至 Git、絕不輸出密碼或私鑰）：

| 產物 | 套件與版本 | 大小 | 憑證 V2 SHA-256 指紋 | 檔案 SHA-256 |
| :--- | :--- | :---: | :--- | :--- |
| `yuanav-headunit-v0.1.0-alpha.6-release.apk` | `com.yuanav.headunit`<br>`versionCode=6`<br>`versionName="0.1.0-alpha.6"`<br>`minSdk=29`, `targetSdk=37` | 13,361,496 B | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `f2e82a28ff108473f7d8fdece5c7480dc42f3446918d5e6c186942e9b1ea9fda` |
| `yuanav-mobile-v0.1.0-alpha.6-release.apk` | `com.yuanav.mobile`<br>`versionCode=6`<br>`versionName="0.1.0-alpha.6"`<br>`minSdk=29`, `targetSdk=37` | 12,731,662 B | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `58af83d2cda74479fcf319f69a718e3be2356e26c710f6b00b06746b4f9e30e0` |

- `apksigner verify --verbose --print-certs` 雙端皆回傳 `Verifies`（V2 Scheme），指紋與規格預期值逐字元 100% 吻合。

---

## 2. 全方位安全與外洩掃描結果

| 掃描範圍 | 掃描項目 | 結果 | 備註 |
| :--- | :--- | :---: | :--- |
| **工作樹與 `HEAD` 全部追蹤檔** | PEM 私鑰、GitHub PAT (`ghp_`/`github_pat_`)、Google API Key (`AIza...`)、Keystore 密碼、Linux 家目錄路徑、個人 GPS 行程 | **PASS（0 筆外洩）** | 測試座標全採公開地標（台北車站 / 台北 101） |
| **全 14 支歷代 APK (`alpha.1`–`alpha.6`)** | ZIP 內部條目掃描 `privkey`、`signing.properties`、`.jks`/`.keystore`、`play-services-nearby`、`ffmpeg`/`libav*`、`Google-Android-Reference` | **PASS（0 / 14 支異常）** | 雙端 `alpha.6` 各 881 條目，零可疑檔案 |
| **運行期 APK 依賴異動 (`git diff 13a2d36`)** | 所有模組 `build.gradle.kts` | **PASS（0 項新增依賴）** | 僅變更 `versionCode 5→6` 與 `versionName`；無任何新增 SDK、OCR 模型或第三方二進位 |
| **新截圖中繼資料 (`docs/research/alpha.6/screenshots/*.png`)** | PNG chunk 掃描（`tEXt` / `iTXt` / `zTXt` / `eXIf`） | **PASS（`meta_chunks=[]`）** | 全部去敏截圖無任何 EXIF、裝置序號或文字中繼資料 |
| **GitHub 倉庫元資料與權限** | `gh repo view` / `collaborators` / `keys` / `hooks` / `releases` | **PASS** | `visibility=PRIVATE`、`licenseInfo=AGPL-3.0`、Collaborators 僅 `hmy0901`、Deploy Keys `0`、Webhooks `0`、既有 `alpha.1`–`alpha.5` Prerelease 完好無改動 |
| **匿名 GitHub Releases API 實測** | `curl https://api.github.com/repos/hmy0901/YuaNav/releases` | **`HTTP 404`（預期，因 `PRIVATE`）** | 依誠實原則不宣稱匿名免 PAT 更新已於線上驗證通過；`:updater` 6/6 單元測試 PASS（零跨主機 `Authorization` 外洩） |
| **Git 全歷史物件（`git rev-list --all`）** | 舊 commit `c239e67` (`alpha.1`) 與 `5b066fc` (`alpha.2`) | **HOLD PRIVATE（待 A/B 決策）** | 既有 3 個舊 blob 中仍含 4 行不含密碼之 Linux 家目錄路徑文字（`HEAD` 已全部去敏為 `~/`）。**本指令非選項 A 或 B 之授權**，嚴守不改寫歷史、不切換公開原則。 |

---

## 3. 授權與政策合規審查

1. **自有程式碼授權（`AGPL-3.0-only`）**：全數新增檔案（`GuidanceDataSourceModels.kt`、`NavigationGuidanceFusionEngine.kt`、`GoogleMapsAccessibilityParser.kt`、`GoogleMapsAccessibilityDataSourceService.kt`、`WindowMetricsAndSplitHelper.kt` 等）均標註 `SPDX-License-Identifier: AGPL-3.0-only` 檔頭，並與現有 [LICENSE](../../../LICENSE) 及 [THIRD_PARTY_LICENSES.md](../../../THIRD_PARTY_LICENSES.md) 保持一致。
2. **第三方依賴相容性**：全部打包進入 APK 之第三方依賴維持既有 Apache-2.0（Kotlin stdlib/Coroutines、AndroidX、Material 3、OkHttp），與 `AGPL-3.0-only` 單向相容，零 GPL/LGPL 預編譯二進位與零專有 Google SDK 二進位。
3. **BLE v2 安全零妥協**：未為追求自動化而放寬任何安全控制；保留永久應用層身分、ECDH P-256 + HKDF-SHA256 + 6 碼 SAS + AES-256-GCM AEAD、Android Keystore 信任庫、重放防護、ACK／去重與藍牙開關自動復原。
4. **Google Play 無障礙與通知權限合規**：
   - `GoogleMapsNotificationCompanionService` 僅處理 `com.google.android.apps.maps` 導航通知，零讀取／零儲存其他 App 通知；
   - `GoogleMapsAccessibilityDataSourceService` 明確宣告 `isAccessibilityTool="false"`、`canPerformGestures="false"`、`packageNames="com.google.android.apps.maps"`，預設關閉且強制 App 內醒目揭露與明確同意，定位為側載／自用選配。

---

## 4. 公開化閘門（仍待使用者明確拍板）

倉庫維持 **`PRIVATE`** 直到使用者明確選擇：
- **選項 A（建議，零歷史改寫）**：接受舊 commit `c239e67` / `5b066fc` 之 4 行無密碼歷史路徑文字，明確指示切換 `hmy0901/YuaNav` 為 **Public**，隨即即可實測線上免 PAT 匿名更新。
- **選項 B（先淨化歷史再公開）**：明確授權使用 `git filter-repo` 僅將該 4 行家目錄路徑改寫為 `~/`、強制推送並同步既有 tag/Release 後再轉 Public。
