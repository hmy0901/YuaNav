# YuaNav v0.1.0-alpha.7 基線文件、授權、Manifest 與 OTA 合規盤點（Task E-Prep）

> **稽核類型**：唯讀稽核（Read-only audit）。本次未修改任何原始碼、`build.gradle.kts`、設定檔或既有文件；僅建立本報告檔。
> **provider**：`mistral-vibe`　**model**：`mistral-5-0-nano`　**effort**：`high`
> **稽核日期**：2026-12-30（UTC）
> **基準**：`main` @ `b60184d`（工作樹為 alpha.6 基線，`versionCode=6`）
> **遵守限制**：未讀取 `~/.yuanav-signing/`、未執行 Gradle 建置或模擬器、未執行任何 git 寫入操作（commit/push/branch）。

---

## 稽核總評

| 項目 | 結論 |
| :--- | :--- |
| 1. 授權與依賴一致性 | **PASS** — `libs.versions.toml`／`THIRD_PARTY_LICENSES.md`／`NOTICE` 版本全數一致，0 漂移、0 缺漏 |
| 2. Manifest 權限與元件安全 | **PASS（2 項輕微註記）** — 無 `USE_FULL_SCREEN_INTENT`、無過度授權；`exported` 與簽名權限守衛皆正確 |
| 3. `:updater` 稽核 | **PASS（1 項中風險政策不一致＋1 項過舊硬編碼字串）** — 匿名優先、零跨主機 Auth 外洩、SHA-256／包名／簽章／防降級全套校驗完整 |
| 4. alpha.7 版本同步清單 | 已整理 13 處功能性版本字串與文件同步項（見第四節） |

**需關注的 2 項發現**：
- **[中] UI 層繞過 PAT 明確啟用守衛**：雙端設定頁呼叫 `loadToken()` 而非 `loadActiveTokenOrNull()`（詳第三節 3.4）。
- **[低] `User-Agent: YuaNav-Updater/0.1.0-alpha.4` 硬編碼過舊**（`GitHubPrivateUpdater.kt:96`、`:124`），應隨 alpha.7 同步或參數化。

---

## 1. 授權與依賴一致性

### 1.1 版本對照（`gradle/libs.versions.toml` vs `THIRD_PARTY_LICENSES.md`）

| 依賴 | libs.versions.toml | THIRD_PARTY_LICENSES.md | 結果 |
| :--- | :--- | :--- | :--- |
| Kotlin stdlib | `2.2.10` | `2.2.10` | 一致 |
| Kotlinx Coroutines (core/android/test) | `1.10.1` | `1.10.1` | 一致 |
| androidx.core:core-ktx | `1.15.0` | `1.15.0` | 一致 |
| androidx.appcompat | `1.7.0` | `1.7.0` | 一致 |
| androidx.activity-ktx | `1.10.1` | `1.10.1` | 一致 |
| androidx.constraintlayout | `2.2.1` | `2.2.1` | 一致 |
| androidx.recyclerview | `1.4.0` | `1.4.0` | 一致 |
| androidx.lifecycle-runtime-ktx | `2.8.7` | `2.8.7` | 一致 |
| com.google.android.material | `1.12.0` | `1.12.0` | 一致 |
| com.squareup.okhttp3:okhttp | `4.12.0` | `4.12.0` | 一致 |
| JUnit 4 | `4.13.2` | `4.13.2` | 一致 |
| Robolectric | `4.14.1` | `4.14.1` | 一致 |
| AndroidX Test core / junit / runner | `1.6.1` / `1.2.1` / `1.6.2` | `1.6.1` / `1.2.1` / `1.6.2` | 一致 |
| Android Gradle Plugin | `9.1.1`（`agp`） | `9.1.1` | 一致 |
| Gradle Wrapper | `gradle-9.3.1-bin.zip`（`gradle/wrapper/gradle-wrapper.properties`） | `9.3.1` | 一致 |

**結論**：0 筆版本漂移、0 筆缺漏。`NOTICE` 清單（Kotlin stdlib/Coroutines、AndroidX 全套、Material、OkHttp＋Public Suffix List MPL-2.0 說明、僅建置/測試期工具）與上述兩份文件完全覆蓋，無遺漏。`LICENSE` 為 AGPL v3 原文；`NOTICE` 宣告 `AGPL-3.0-only` 與所有源碼檔頭 `SPDX-License-Identifier: AGPL-3.0-only` 一致。

### 1.2 輕微註記（文件同步項，非合規缺口）

- `THIRD_PARTY_LICENSES.md` 第 4 行「核對日期」仍為 `2026-12-29`（alpha.6 註記），alpha.7 定版時應更新日期與版本註記（若無依賴變動，僅文件文字）。
- `gradle.properties` 無版本欄位，無需同步。

---

## 2. Manifest 權限與元件安全審查

### 2.1 `headunit/src/main/AndroidManifest.xml`

| 檢查項 | 結果 |
| :--- | :--- |
| `USE_FULL_SCREEN_INTENT` | **未宣告（PASS）** |
| `exported` 審查 | `HeadunitMainActivity` `exported=true`（LAUNCHER，標準）；`HeadunitSettingsActivity`／`HeadunitLinkReceiverService`／`LargeFontNavigationOverlayService` 均 `exported=false`；`FileProvider` `exported=false`＋`grantUriPermissions=true`（PASS） |
| foregroundServiceType | `connectedDevice`（LinkReceiver）與 `specialUse`（Overlay，附 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` 說明）宣告完整（PASS） |
| `GoogleMapsNotificationCompanionService` `exported=true` | 受 `android.permission.BIND_NOTIFICATION_LISTENER_SERVICE`（簽名級權限）守衛，僅系統可綁定，符合 Android慣例（PASS） |
| `GoogleMapsAccessibilityDataSourceService` `exported=true` | 受 `BIND_ACCESSIBILITY_SERVICE`（簽名級）守衛（PASS） |
| accessibility 宣告（`res/xml/yuanav_maps_accessibility_config.xml`） | `isAccessibilityTool="false"`、`canPerformGestures="false"`、`packageNames`僅限於 `com.google.android.apps.maps`、預設關閉（PASS）。註記：`canRetrieveWindowContent="true"`＋`flagRetrieveInteractiveWindows` 為解析 Maps UI 所必需，是本案最敏感的宣告，建議持續列為審查項 |
| FileProvider paths（`res/xml/updater_file_paths.xml`） | 仅 `cache-path/yuanav_updates/`，僅限更新暫存目錄，無 `external-path`／`root-path`（PASS，最小權限） |
| 危險／特殊權限 | `ACCESS_FINE_LOCATION`、`POST_NOTIFICATIONS`、`REQUEST_INSTALL_PACKAGES`、`SYSTEM_ALERT_WINDOW`、`BLUETOOTH_ADVERTISE/CONNECT`、`FOREGROUND_SERVICE*` 均有明確用途（定位導航、更新安裝、A4 Overlay、BLE GATT Server）。`BLUETOOTH_ADVERTISE` 經原始碼確認確有使用（`transport-ble/.../BleHeadunitGattServer.kt:297 startAdvertising`），非過度授權 |
| Play Policy 註記 | `SYSTEM_ALERT_WINDOW` 與 `REQUEST_INSTALL_PACKAGES` 為 Play 上架敏感權限；側載／自用無礙，若日後上架 Play 需另備權限說明（文件註記即可） |
| 輕微筆誤 | Manifest 註解寫 `ACCESS_LOCAL_NETWORK` 為「Android 17 (API 37)」；該 permission 實際於 API 36（Android 16）引入。純註解不準確，無執行期影響 |
| `allowBackup` | `false`（PASS） |
| `queries` | 4 個 package＋3 個 intent scheme（`google.navigation`／`headunit`／`https`），皆為功能所需（PASS） |

### 2.2 `mobile/src/main/AndroidManifest.xml`

- `BLUETOOTH_SCAN` 附 `neverForLocation`、`ACCESS_FINE_LOCATION` 限 `maxSdkVersion=30`（PASS，最小權限實作正確）。
- `FileProvider` 引用 `@xml/updater_file_paths`，`mobile/src/main/res/xml/updater_file_paths.xml` **確實存在**且與 headunit 版內容一致（PASS，無缺資源風險）。
- 無 FGS 相關權限（mobile 無前景服務，宣告完整）；`REQUEST_INSTALL_PACKAGES` 因 mobile 亦內建 `:updater` 而合理。
- `MobileMainActivity` `exported=true`（LAUNCHER＋`SEND text/plain` 分享目標，標準）；`MobileSettingsActivity` `exported=false`（PASS）。
- `allowBackup=false`（PASS）。

**總結**：兩份 Manifest 均無 `USE_FULL_SCREEN_INTENT`、無過度授權、無未守衛的 `exported` 元件。

---

## 3. `:updater` 稽核

### 3.1 匿名優先策略 — PASS（updater 層）

`GitHubPrivateUpdater(allowAnonymousPublic = true)` 預設值；`checkForUpdates()` 第一次請求恆為 `firstToken = null`（無 `Authorization`），僅在匿名回應為 `404`、`403` 且 `rateLimitRemaining == 0`、或 `429` 時才 fallback 使用 PAT。查詢端點固定為 `/releases?per_page=20`（不使用會略過 prerelease 的 `/releases/latest`）。

### 3.2 跨主機零 Auth 外洩 — PASS

- `shouldAttachAuthHeader()`：**僅對 `https`＋`api.github.com` 附上 `Authorization`**；任何其他主機、任何非 HTTPS 都不附。
- `OkHttpClient` 設 `followRedirects=false`／`followSslRedirects=false`；下載重新導向採人工處理，**每一跳都經 `requireTrustedHttps()` 再驗證**（HTTPS＋主機白名單：`api.github.com`、`github.com`、`*.githubusercontent.com` 等），最多 5 跳。
- 全程無任何 token 日誌輸出。

### 3.3 完整性校驗鏈 — PASS

`downloadAndVerifyUpdate()` 強制依序：下載 `SHA256SUMS.txt`（**缺少即拒絕**，不接受無校驗安裝）→ 下載 APK → `ApkIntegrityVerifier.verifyDownloadedApk()` 校驗 SHA-256、`packageName`（防止錯端 APK）、`versionCode` 嚴格大於已安裝版（**防降級**）、`minSdk` 相容、簽章憑證指紋交集比對。安裝一律經 `FileProvider` 喚起 Android 官方使用者確認介面，**無靜默安裝、無 Root/ADB**。
`KeystorePatStore`：Android Keystore AES-256-GCM 加密保存 PAT，`clearToken()` 可一鍵本機清除且不嘗試遠端撤銷，符合文件宣告。

### 3.4 發現（中）：UI 層繞過 PAT 明確啟用守衛

`KeystorePatStore.loadActiveTokenOrNull()` 設計上僅在 `useOptionalPatForApi=true` 時才回傳 PAT（公開模式預設 `false`），且單元測試 `GitHubUpdaterAndVerifierTest.kt:299` 明確斷言「Public mode must not auto-send legacy PAT」。但**實際 UI 呼叫端全數使用 `loadToken()`**，繞過了此守衛：

| 檔案 | 行號 | 呼叫 |
| :--- | :--- | :--- |
| `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSettingsActivity.kt` | 1020 | `bearerToken = patStore.loadToken()`（檢查更新） |
| `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSettingsActivity.kt` | 1068 | `bearerToken = patStore.loadToken()`（下載驗證） |
| `mobile/src/main/kotlin/com/yuanav/mobile/MobileSettingsActivity.kt` | 255 | `bearerToken = patStore.loadToken()`（檢查更新） |
| `mobile/src/main/kotlin/com/yuanav/mobile/MobileSettingsActivity.kt` | 303 | `bearerToken = patStore.loadToken()`（下載驗證） |

**影響**：裝置上若殘留舊版 PAT，即使使用者從未啟用「使用選用 PAT」（`useOptionalPatForApi=false`），該 Token 仍會在匿名請求遇到 404／限流／429 時被當作 fallback 附上，或在 `browser_download_url` 匿名下載失敗時經 `api.github.com` 資產端點帶 Auth 下載——與「公開模式預設全程匿名」的文件與測試宣告不一致。**無跨主機外洩風險**（傳輸層仍僅對 `api.github.com` 附 Auth），屬政策一致性問題而非洩漏。建議四處改為 `loadActiveTokenOrNull()`。

### 3.5 過舊硬編碼版本字串 — 低

`updater/src/main/kotlin/com/yuanav/updater/GitHubPrivateUpdater.kt`：
- `:96` 與 `:124`：`.header("User-Agent", "YuaNav-Updater/0.1.0-alpha.4")`——已停留在 alpha.4 三個版本。
- `:172` KDoc 同樣標註 `(v0.1.0-alpha.4)`。

`docs/paseo/BACKLOG.md:35` 已將此記為 P3。建議 alpha.7 時統一更新，或更佳地參數化（例如由 `:updater` 自身的 `BuildConfig` 提供版本，避免再次漂移）。

### 3.6 錯誤／限流／斷網處理 — PASS

- `UnknownHostException`／`ConnectException` → `UpdateCheckResult.Offline`；`401`／`404` → `AuthRequired`（附手動下載連結與原因）；`403`（剩餘 0）／`429` → `RateLimited`（附 `resetEpochSeconds`）；其他非 2xx → `Error`。
- 5xx 與 `SocketTimeoutException` 各單次重試（600 ms 延遲）；下載單次重試；`CancellationException` 正確清除部分檔案。
- 輕微觀察（非缺口）：PAT fallback 條件要求 `rateLimitRemaining` 標頭存在（缺標頭時保守不 fallback，方向安全）；`verifyDownloadedApk` 在 App 未安裝時拋出的異常會被外層 catch 捕獲為 `Failed`（可接受）。

---

## 4. 升版至 `v0.1.0-alpha.7`（`versionCode=7`）所需同步清單

### 4.1 功能性版本字串（務必更新，精確路徑與行號）

| # | 檔案 | 行號 | 目前內容 | 改為 |
| :--- | :--- | :--- | :--- | :--- |
| 1 | `headunit/build.gradle.kts` | 26 | `versionCode = 6` | `versionCode = 7` |
| 2 | `headunit/build.gradle.kts` | 27 | `versionName = "0.1.0-alpha.6"` | `"0.1.0-alpha.7"` |
| 3 | `mobile/build.gradle.kts` | 26 | `versionCode = 6` | `versionCode = 7` |
| 4 | `mobile/build.gradle.kts` | 27 | `versionName = "0.1.0-alpha.6"` | `"0.1.0-alpha.7"` |
| 5 | `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSettingsActivity.kt` | 931 | diagnostic 文字 `v0.1.0-alpha.6 (versionCode=6)` | alpha.7／versionCode=7 |
| 6 | same | 972 | updater 對話框標題 `"v0.1.0-alpha.6"` | `"v0.1.0-alpha.7"` |
| 7 | same | 1021 | `currentVersionName = "0.1.0-alpha.6"`（**更新比對基準，功能性關鍵**） | `"0.1.0-alpha.7"` |
| 8 | `mobile/src/main/kotlin/com/yuanav/mobile/MobileSettingsActivity.kt` | 176 | diagnostic 文字 `v0.1.0-alpha.6 (versionCode=6)` | alpha.7／versionCode=7 |
| 9 | same | 212 | updater 對話框標題 `"v0.1.0-alpha.6"` | `"v0.1.0-alpha.7"` |
| 10 | same | 256 | `currentVersionName = "0.1.0-alpha.6"`（**更新比對基準**） | `"0.1.0-alpha.7"` |
| 11 | `updater/src/main/kotlin/com/yuanav/updater/GitHubPrivateUpdater.kt` | 96、124 | `User-Agent: YuaNav-Updater/0.1.0-alpha.4` | alpha.7（或參數化，見 3.5） |
| 12 | `headunit/src/main/res/layout/activity_headunit_settings.xml` | 763 | `YuaNav Headunit v0.1.0-alpha.6 (versionCode 6)` | alpha.7／versionCode 7 |
| 13 | `mobile/src/main/res/layout/activity_mobile_settings.xml` | 352、386 | `v0.1.0-alpha.6 (versionCode 6)`／`YuaNav v0.1.0-alpha.6 · AGPL-3.0-only · com.yuanav.mobile` | alpha.7／versionCode 7 |

**結構性建議**（選配）：第 7／10 項的 `currentVersionName` 目前全為硬編碼，且全專案**零 `BuildConfig` 使用**。建議為 `headunit`／`mobile` 開啟 `buildFeatures.buildConfig = true` 並改讀 `BuildConfig.VERSION_NAME`，從根源消除這類漂移；`:updater` 的 User-Agent 同理。

### 4.2 註解／文件層（外觀與文件同步，可依優先級處理）

- KDoc 註解標註 alpha.6：`HeadunitMainActivity.kt:93`、`HeadunitSettingsActivity.kt:49`、`NavigationCoordinator.kt:8`、`GuidanceDataSourceModels.kt:8`、`GoogleMapsNotificationCompanionService.kt:25`、`LargeFontNavigationOverlayService.kt:52`、`HeadunitSessionStateHolder.kt:23`；layout 註解 `activity_headunit_main.xml:211、364`。
- 一次性遷移 banner 文字（產品決策：保留為歷史紀錄或更新）：`headunit/src/main/res/values/strings.xml:260`、`values-en/strings.xml:249`、`values-zh-rCN/strings.xml:249`（`migration_aa_to_maps_banner`）。
- 文件同步：`THIRD_PARTY_LICENSES.md` 文件頭（核對日期／alpha.7 註記）、`CHANGELOG.md`、`PROGRESS.md`、`docs/BUILD_AND_ACCEPTANCE.md`、`docs/TEST_REPORT.md`、`docs/paseo/BACKLOG.md`，並建立 alpha.7 發布報告。**不得修改**歷史文件 `YuaNav_Public_Release_Report.md` 與 `docs/research/alpha.6/*`。

---

## 稽核界線聲明

本報告僅基於靜態原始碼與文件審閱，**未執行建置、單元測試或實機驗證**；關於 `alpha.6` 實機 OTA 之 `NOT TESTED (On-Device OTA)` 狀態維持不變。
