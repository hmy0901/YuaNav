# YuaNav v0.1.0-alpha.8｜Task C（T04）無障礙本機 OCR、MediaProjection、同意與依賴稽核

- **代理**：Task C 獨立研究與合規稽核（Mistral Vibe）
- **基準 commit**：`d52e49d`（`docs: record v0.1.0-alpha.7 release verification in PROGRESS.md`）
- **查閱日**：2026-12-31
- **稽核界線**：僅靜態閱讀專案檔案與公開文件網路查證；**未**修改任何原始碼、設定、Gradle、git 歷史或簽章檔，**未**讀取 `~/.yuanav-signing/`；本報告為唯一撰寫的檔案。所有舉例一律使用匿名假名，不包含真實使用者街道名或私密行程。

---

## 1. 執行摘要與 T04 建議狀態

> **T04 建議狀態：RESEARCH ONLY（維持研究狀態）**。
> `alpha.8` 不應引入任何螢幕擷取能力（MediaProjection）、不應復活或替代任何無障礙讀取路徑。若主線確有必要驗證本機 OCR 可行性，**僅建議能力分級 (a)**——使用者主動分享單張靜態路線清單截圖＋Apache-2.0 本機離線 OCR 的極簡 opt-in PoC，且完全隔離主導航、永久標示「路線預覽（非即時）」。能力分級 (b)/(c)（需要 MediaProjection 即時/半即時擷取）**建議 BLOCKED**，理由見第四節。

- **Provider（若 PoC）**：社群開源 **Tesseract OCR / Tesseract4Android（Apache-2.0）**；長期候選 **PaddleOCR + Paddle Lite（Apache-2.0）**。明確**排除** Google ML Kit（專有條款／封閉二進位／GMS 依賴，且違反專案 NOTICE 自我約束）。
- **Model**：`chi_tra`（繁中）＋ `eng` traineddata，來自 `tesseract-ocr/tessdata`（Apache-2.0）。
- **Effort**：PoC (a) 約 **M**；能力 (b)/(c) 約 **L** 且風險不符 alpha.8 政策。

---

## 2. Android MediaProjection 公開規範核對（API 29 / 34 / 37）

| 主題 | Android 10 (API 29) | Android 14 (API 34) | Android 17 (API 37／targetSdk 37） |
| :--- | :--- | :--- | :--- |
| 使用者同意 | 開始**禁止靜默擷取**螢幕緩衝，必須經 `MediaProjectionManager` + 使用者同意流程 | **每次 session（每次 `createVirtualDisplay()`）都須重新同意**； consent Intent／token **只能使用一次**，重用會拋 `SecurityException` | 核心規則維持不變：每 session 重新同意、token 單次使用 |
| 前景服務類型 | 無強制 FGS 類型要求（但背景限制已嚴格） | 必須宣告 `FOREGROUND_SERVICE_MEDIA_PROJECTION` 權限與 `android:foregroundServiceType="mediaProjection"`，否則 `startForeground()` 拋 `MissingForegroundServiceTypeException` | 維持 API 34 要求 |
| 單 App 分享 vs 整幕 |僅整幕虛擬顯示 | 新增 **single-app screen sharing**：可透過 `createScreenCaptureIntent(MediaProjectionConfig)` 只分享單一 App 視窗（仍屬螢幕擷取，须明示同意） | 維持；另調整大螢幕 opt-out 行為（API 16 允許的 large-screen opt-out 在 17 移除，影響擷取尺寸假設） |
| FLAG_SECURE | **不可繞過**。標記 `FLAG_SECURE` 的視窗在 MediaProjection 擷取中顯示為黑幕（若為最上層視窗，整個擷取畫面黑屏） | 同左（平台行為未放寬） | 同左 |
| 旋轉／視窗縮放／多視窗 | 虛擬顯示尺寸固定，旋轉或進入多視窗會改變內容配置，必須偵測並停止 | 同左，另有視窗尺寸變更限制 | 同左 |
| 背景啟動限制 | 不可背景靜默啟動擷取；同意對話必須從可見 Activity 觸發 | 同左，並配合 FGS persistent notification | 同左 |
| 權限撤回 | 使用者可隨時從狀態列停止投影、鎖定螢幕即終止；撤權後須重新同意 | 同左 | 同左 |
| Android 10 整幕風險揭露 | API 29 起平台 layer 對「Restricted Screen Reading」強制要求使用者可見的同意／揭露，不得靜默讀取全螢幕內容 | 強化執行 | 維持 |

**稽核結論**：YuaNav 目前（alpha.7 基線）**沒有**任何 MediaProjection 用法，`headunit`／`mobile` Manifest 也**沒有** `FOREGROUND_SERVICE_MEDIA_PROJECTION`——這是正確狀態，alpha.8 不應為 T04 預先新增。若日後要做能力 (b)/(c)，至少需要：`FOREGROUND_SERVICE_MEDIA_PROJECTION` 權限、`mediaProjection` FGS 類型、每次 session 的使用者同意 Activity Result、FLAG_SECURE 黑幕處理、旋轉／切窗立即停止邏輯。

來源：
- https://developer.android.com/media/grow/media-projection
- https://developer.android.com/about/versions/14/behavior-changes-14
- https://developer.android.com/about/versions/14/changes/fgs-types-required
- https://source.android.com/docs/core/permissions/restricted-screen-reading

---

## 3. 三種 OCR 能力分級評估

### (a) 靜態單張路線清單截圖（使用者主動分享）— **可行，僅建議的 PoC 範圍**
- 使用者在 Parking 模式主動以系統分享（`ACTION_SEND image/*`）選擇單張截圖，YuaNav 本機離線辨識。
- **不需要** MediaProjection、**不需要**任何螢幕擷取權限、**不需要**前景服務；同意 boundary 由系統分享意圖本身建立。
- 注意（給主線，本代理不修改）：`mobile/src/main/AndroidManifest.xml` 目前只宣告 `text/plain` share target，要接收圖片需另外宣告 `image/*` intent-filter。
- 風險：低。符合「靜態 preview，非即時」定位，可永久標示「路線預覽（非即時）」且隔離主導航。

### (b) 手動展開路線清單＋明示授權擷取可見區 — **建議 BLOCKED（alpha.8）**
- 需要完整 MediaProjection 流程（每 session 同意＋`mediaProjection` FGS）。
- **禁止自動滑動／點擊／關閉 Maps**（alpha.8 完全移除無障礙後更無法补償），使用者必須手動展開，體驗與風險都上升。
- FLAG_SECURE 視窗會黑幕；旋轉／切窗必須立即停止；通知核對進度只能作為「佐證」，不能驅動自動操作。
- 複雜度高（Effort L），不符 alpha.8 「移除無障礙、簡化信任邊界」的主線。

### (c) 使用者明示選擇的局部即時擷取（ROI）— **建議 BLOCKED（alpha.8）**
- MediaProjection 本質仍是**整幕擷取同意**；ROI 只能在 App 內裁切，不能降低同意範圍。
- 「僅辨識 Maps 區」在技術上仍暴露整幕內容給擷取管道，視窗變動必須立即停止，錯誤辨識防護難以保證。
- 風險高、 Effort L，**不建議**以任何形式實作。

---

## 4. 本機 OCR 引擎候選與 `AGPL-3.0-only` 相容性＋依賴體積評估

專案授權為 **AGPL-3.0-only**（根 `LICENSE`、`NOTICE`）。Apache-2.0 為與 GPLv3/AGPLv3 **單向相容**的寬鬆授權（FSF 授權清單），可與 AGPL-3.0-only 組合；封閉專有二進位則**不相容**（無對應原始碼，且違反 AGPL 第 6 條 Conveying Non-Source Forms 的義務）。

| 引擎 | 原授權 | 與 AGPL-3.0-only 相容性 | 體積／效率（Android 10 FYT 低階車機 UIS7862） | 結論 |
| :--- | :--- | :--- | :--- | :--- |
| **Google ML Kit Text Recognition** | 專有（Google Play Services AAR＋Google APIs Terms of Service；模型封閉） | **不相容**。封閉二進位無 Corresponding Source；且專案 `NOTICE` 明確禁止打包任何專有 Google Play Services 二進位 | bundled 中文模型約 **+4 MB／ABI**；unbundled 約 260 KB 但首次使用需下載且**依賴 GMS**、離線能力受 Play Services 約束 | **拒用** |
| **Tesseract / Tesseract4Android** | Apache-2.0（`tesseract-ocr/tessdata` 之 `chi_tra` traineddata 亦為 Apache-2.0） | **相容**（單向） | 原生 `.so`＋traineddata 約數 MB；**CPU 密集**，UIS7862 低階車機上識別較慢、耗電較高；`tesseract4android` 原始專案長期未維護，需評估 fork 維護風險 | **條件可行**：僅能力 (a) 靜態圖 PoC |
| **PaddleOCR + Paddle Lite** | Apache-2.0（code 與 models 皆 Apache-2.0） | **相容**（單向） | Android 需整合 C++ Paddle Lite SDK（`.nb` 模型、`libpaddle_light_api_shared.so`），體積較大但**推論較快**、對中文較友善 | 長期研究候選；整合 Effort 高，不適合 alpha.8 極簡 PoC |
| **Android 系統內建** | — | — | **不存在公開 OCR API**，App 無法使用系統內建 OCR | **不可行** |

**APK 體積暴增風險**：Tesseract 路線約數 MB（可接受但需實測）；Paddle Lite 路線較大；ML Kit bundled 約 +4 MB/ABI 且帶來授權與 GMS 依賴問題。任何新依賴都必須同步更新 `gradle/libs.versions.toml`、`THIRD_PARTY_LICENSES.md` 與 `NOTICE`——alpha.8 若不引入 OCR，這些檔案維持現狀。

來源：
- https://developers.google.com/ml-kit/terms
- https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- https://github.com/adaptech-cz/Tesseract4Android（Apache-2.0）
- https://github.com/tesseract-ocr/tessdata（LICENSE: Apache-2.0）
- https://github.com/PaddlePaddle/PaddleOCR（LICENSE: Apache-2.0）
- https://github.com/PaddlePaddle/PaddleOCR/blob/main/deploy/lite/readme.md
- https://www.gnu.org/licenses/license-list.html（Apache-2.0 與 GPLv3 單向相容）

---

## 5. Google 條款、隱私最小化與資料隔離邊界

無論選擇哪條技術路徑，T04 必須維持以下邊界（多數已在現有程式碼中落實，可直接延續）：

1. **RAM-only、預設不留圖、不上傳、不建路線資料庫**；撤權／休眠／切窗立即清除識別結果與影像緩衝。
2. **錯誤辨識防護**：方向／距離衝突、或非同 session 的進度，**絕不輸出即時轉彎**；OCR絕不獨立判定轉向、偏航、抵達或觸發返回。
3. **人工匯入僅能標「路線預覽（非即時）」**且與主導航資料來源**邏輯隔離**。
4. 現有基線已符合部分要求：`YuaNavAppearanceStore.KEY_LOCAL_OCR_EXPERIMENTAL` 預設 `false`（`ui-core/.../YuaNavAppearanceStore.kt:288,369,411`）、`NavigationGuidanceFusionEngine` 的 `LOCAL_OCR_EXPERIMENTAL`來源預設 TTL僅 5 秒（`OCR_EXPERIMENTAL_TTL_MS = 5_000`）且 `evaluate()` 排除 OCR、不會覆蓋可信原生來源。
5. 公開 repo 嚴禁真實使用者街道名或私密行程；測試與文件舉例一律使用匿名假名（如「範例路段 A」「測試用戶甲」）。

---

## 6. 專案現行發布與升版稽核（`alpha.7` → `alpha.8`，`versionCode=8`、`versionName="0.1.0-alpha.8"`）

### 6.1 功能性版本字串同步清單（務必更新）

| # | 檔案 | 行號 | 目前內容 | 改為 |
| :--- | :--- | :--- | :--- | :--- |
| 1 | `headunit/build.gradle.kts` | 26 | `versionCode = 7` | `versionCode = 8` |
| 2 | `headunit/build.gradle.kts` | 27 | `versionName = "0.1.0-alpha.7"` | `"0.1.0-alpha.8"` |
| 3 | `mobile/build.gradle.kts` | 26 | `versionCode = 7` | `versionCode = 8` |
| 4 | `mobile/build.gradle.kts` | 27 | `versionName = "0.1.0-alpha.7"` | `"0.1.0-alpha.8"` |
| 5 | `headunit/.../HeadunitSettingsActivity.kt` | 1024 | diagnostic `v0.1.0-alpha.7 (versionCode=7)` | alpha.8／versionCode=8 |
| 6 | same | 1065 | updater 對話框標題 `"v0.1.0-alpha.7"` | `"v0.1.0-alpha.8"` |
| 7 | same | 1114 | `currentVersionName = "0.1.0-alpha.7"`（**更新比對基準**） | `"0.1.0-alpha.8"` |
| 8 | `mobile/.../MobileSettingsActivity.kt` | 219 | diagnostic `v0.1.0-alpha.7 (versionCode=7)` | alpha.8／versionCode=8 |
| 9 | same | 255 | updater 對話框標題 `"v0.1.0-alpha.7"` | `"v0.1.0-alpha.8"` |
| 10 | same | 299 | `currentVersionName = "0.1.0-alpha.7"`（**更新比對基準**） | `"0.1.0-alpha.8"` |
| 11 | `updater/.../GitHubPrivateUpdater.kt` | 63 | `DEFAULT_USER_AGENT_VERSION = "0.1.0-alpha.7"` | `"0.1.0-alpha.8"` |
| 12 | same | 186 | KDoc `(v0.1.0-alpha.7)` | alpha.8 |
| 13 | `headunit/src/main/res/layout/activity_headunit_settings.xml` | 793 | `YuaNav Headunit v0.1.0-alpha.7 (versionCode 7)` | alpha.8／versionCode 8 |
| 14 | `mobile/src/main/res/layout/activity_mobile_settings.xml` | 390、424 | `v0.1.0-alpha.7 (versionCode 7)`／`YuaNav v0.1.0-alpha.7 · AGPL-3.0-only · com.yuanav.mobile` | alpha.8／versionCode 8 |

### 6.2 註解／文件層同步項（外觀與文件）

- KDoc 註解標註 alpha.7：`NavigationCoordinator.kt:8`、`NavigationGuidanceFusionEngine.kt:10`、`GoogleMapsNotificationCompanionService.kt:17`、`WindowMetricsAndSplitHelper.kt:33,60,113,204`、`LargeFontNavigationOverlayService.kt:53`、`HeadunitSessionStateHolder.kt:52`、`HeadunitGuidanceReliabilityTest.kt:37` 等。
- 文件同步：`THIRD_PARTY_LICENSES.md` 文件頭核對註記、`CHANGELOG.md`、`PROGRESS.md`、`README.md`、`docs/BUILD_AND_ACCEPTANCE.md`、`docs/TEST_REPORT.md`。**不得修改**歷史文件與 `docs/research/alpha.7/*`。
- 結構性建議（延續 alpha.7 審計）：全專案仍零 `BuildConfig` 使用、`currentVersionName` 全為硬編碼；建議開啟 `buildFeatures.buildConfig` 统一由 `BuildConfig.VERSION_NAME` 提供，消除漂移。

### 6.3 Manifest 權限合規稽核（alpha.8 移除無障礙服務後）

**`headunit/src/main/AndroidManifest.xml` 必須同步移除**：

- `GoogleMapsAccessibilityDataSourceService` 的 `<service>` 區塊（含 `android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"`與 `@xml/yuanav_maps_accessibility_config` meta-data）— 這是 alpha.8 移除無障礙後**殘留的不合規宣告**。
- 對應檔案：`headunit/src/main/kotlin/com/yuanav/headunit/GoogleMapsAccessibilityDataSourceService.kt`、`headunit/src/main/res/xml/yuanav_maps_accessibility_config.xml`。
- 字串資源（`values`、`values-en`、`values-zh-rCN` 的 `strings.xml`）：`a11y_service_label`、`a11y_service_description`、`telemetry_source_a11y`、`env_a11y_ok`／`env_a11y_off`、`pref_a11y_source`／`pref_a11y_source_desc`、`a11y_consent_title`／`a11y_consent_body`、`btn_a11y_consent_agree`、`btn_enable_a11y_assist`。
- Kotlin 參考點：`HeadunitSettingsActivity.kt`、`HeadunitMainActivity.kt`、`HeadunitGuidanceReliabilityTest.kt` 中所有 a11y 相關分支與測試。

**`mobile/src/main/AndroidManifest.xml`**：無無障礙相關宣告，權限清單（BLE、網路、`REQUEST_INSTALL_PACKAGES`）合規，**無需變更**。

**注意**：alpha.8 不應為 T04 預先新增 `FOREGROUND_SERVICE_MEDIA_PROJECTION` 或 `mediaProjection` FGS 類型；那只有在未來明確批准能力 (b)/(c) 時才討論。headunit 現有 `FOREGROUND_SERVICE_CONNECTED_DEVICE`／`SPECIAL_USE`／`SYSTEM_ALERT_WINDOW` 等為既有經使用者同意功能，非本次稽核變更範圍。

---

## 7. 最終結論

- **T04 建議狀態：RESEARCH ONLY**。alpha.8 維持本機 OCR 為預設關閉的研究項目，**不引入 MediaProjection、不復活任何無障礙讀取**。
- 若必須驗證可行性，**僅建議能力 (a)** 的極簡 opt-in PoC：使用者主動分享單張靜態截圖＋**Tesseract（Apache-2.0）**本機離線辨識（`chi_tra`＋`eng`），結果僅標「路線預覽（非即時）」且隔離主導航。Provider＝社群開源 Tesseract／Tesseract4Android；Model＝tessdata `chi_tra`/`eng`；Effort＝M。
- 能力 (b)/(c) **BLOCKED**：需要每 session 同意的 MediaProjection＋`mediaProjection` 前景服務，且無法在禁用無障礙的情況下安全自動化 Maps 操作，風險與複雜度不符 alpha.8 政策。
- **ML Kit 明確排除**（專有條款／封閉二進位／GMS 依賴，違反專案 NOTICE 自我約束與 AGPL-3.0-only 發布要求）。
- 升版清單與 Manifest 殘留項見第六節，供主線 alpha.8 實作對照。

---

## 稽核界線聲明

本報告僅基於靜態原始碼與文件審閱及公開網路文件查證（查閱日 2026-12-31），**未執行建置、單元測試或實機驗證**；OCR 引擎體積與 UIS7862 效能數據為公開資料的估計值，實機測試前應視為未驗證。
