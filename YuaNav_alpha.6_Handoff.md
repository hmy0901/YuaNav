# YuaNav `v0.1.0-alpha.6` 獨立自包含交接報告（Handoff Report）

> **報告日期**：2026-12-29
> **適用讀者**：本報告為**完全自包含**文件，無須存取任何本機開發路徑或私密環境即可完整審閱 `v0.1.0-alpha.6` 之所有架構變更、實作索引、資料來源能力、實測證據、T01–T20 驗收矩陣、效能與截圖、已知限制、安全／授權決策及精簡實機驗收清單。
> **核心總評（誠實結論，絕不粉飾）**：
> - **P0 方向大改版已完成並落地（免 AA 開發娛樂主機、免 Open Headunit、免 Root/ADB/Shizuku/付費 API）**：新安裝與原地升級預設全面切換為**原版 Google Maps 分割畫面（左原版 Maps / 右 YuaNav 原生大字 1–3 路口面板）**；AA Self-Mode 與 21 項 Open Headunit 設定完整保留但降格收折於「進階／實驗模式」區，Maps 主線路徑絕不觸發 AA 或 OHU。
> - **核心狀態誠實標記**：
>   - **PASS（自動化 + API 29 模擬器）**：**T01**（雙端原簽章原地覆蓋與一次性遷移）、**T02**（免 AA/OHU 主線運作）、**T10**（12 場景含 3 窄分割窗格＋9 張 API 29 實拍零重要裁切）、**T12**（狀態機防誤判抵達）、**T16**（API 29 備援懸浮卡活體渲染與清除）、**T17**（AA 實驗模式隔離保留）；全 14 模組 **75 / 75 單元與 Robolectric 測試 PASS（20 套件）**、雙端 `lintVitalRelease` PASS、0 新增運行期 APK 依賴。
>   - **PARTIAL**：**T03 / T04**（API 29 真實分割視窗左 Maps `[0,0][635,720]` + 右 YuaNav `[645,0][1280,720]` 與第二筆目的地零重複 Task 已實證，但 Android 10 全螢幕無法單靠公開旗標自動進入分割、OS 控管左右順序與分割比例）、**T05 / T06 / T07 / T08**（繁簡英通知＋選用被動無障礙＋融合引擎＋偏航跨來源清除均通過單元與 UI 驗證，但 API 29 模擬器預載之 2019 年版 Google Maps `10.16.7` 受阻於 Google 強制升級牆 `https://maps.gstatic.com/gmm/upgrades/index.html`，故更新版 Maps 真實道路串流須於實體 Tab S9 驗證）、**T11 / T13 / T14 / T15 / T19**（單元／API 29 基準 PASS，Android 公開 API 無法強制關閉 OS 分割容器，且實體道路／Android 17 Tab S9／實體 Android 10 車機硬體待測）、**T20**（安全掃描全 PASS，倉庫維持 `PRIVATE` 待 A/B 拍板）。
>   - **BLOCKED**：**T09 原版 Google Maps 獨立地圖道路文字放大**（平台未開放第三方獨立調整 Maps 路名字級 API；右側原生面板 100–200% 已 `PASS`，但絕不冒充 Maps 路名已放大）。
>   - **NOT TESTED（待實體硬體／道路實測）**：**T18**（手機飛航離線續航與原車 HFP/A2DP/AVRCP 通話音樂共存），以及所有實體 Tab S9（Android 17）＋ S25 Ultra 與實體 Android 10 副廠車機道路實測項。

---

## 1. 版本、Git 基準、簽章、依賴與發布產物

| 項目 | 實際核實值 |
| :--- | :--- |
| **GitHub 倉庫** | `https://github.com/hmy0901/YuaNav`（可見性：**`PRIVATE`**，授權 **`AGPL-3.0-only`**，未改寫歷史） |
| **基準 Commit / Tag** | `13a2d3688d14f6ede32a015c6680dce11aa20bcb`（`v0.1.0-alpha.5`） |
| **本版 Tag / Release** | **`v0.1.0-alpha.6`**（Prerelease，掛載於 `main` 分支，保留 `alpha.1`–`alpha.5` 既有 Tag 與 Release 不動）<br>Release 連結：`https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.6` |
| **APK 套件與版本** | `com.yuanav.headunit` (`versionCode=6`, `versionName="0.1.0-alpha.6"`, `minSdk=29`, `targetSdk=37`)<br>`com.yuanav.mobile` (`versionCode=6`, `versionName="0.1.0-alpha.6"`, `minSdk=29`, `targetSdk=37`) |
| **正式簽章憑證 SHA-256** | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`（沿用 `alpha.2`–`alpha.5` 倉外 RSA-4096 Keystore，V2 Scheme 驗證通過，支援直接覆蓋原地升級） |
| **車機端正式 APK** | `dist/v0.1.0-alpha.6/yuanav-headunit-v0.1.0-alpha.6-release.apk`（`13,361,496 B`）<br>SHA-256：`f2e82a28ff108473f7d8fdece5c7480dc42f3446918d5e6c186942e9b1ea9fda` |
| **手機端正式 APK** | `dist/v0.1.0-alpha.6/yuanav-mobile-v0.1.0-alpha.6-release.apk`（`12,731,662 B`）<br>SHA-256：`58af83d2cda74479fcf319f69a718e3be2356e26c710f6b00b06746b4f9e30e0` |
| **校驗碼清單** | `dist/v0.1.0-alpha.6/SHA256SUMS.txt` |
| **依賴異動與合規** | **0 項新增運行期 APK 依賴，0 項新增測試期依賴**（所有打包依賴皆為 Apache-2.0，與 `AGPL-3.0-only` 單向相容）。零 OCR 原生模型、零 Google 專有 SDK、零 Google Reference TLS 私鑰、零 FFmpeg、零 Open Headunit 源碼或 APK 夾帶。 |

---

## 2. 承接前版（`alpha.5`）使用者實機事實（S25 Ultra + Tab S9，完整保留不覆蓋）

使用者於 `v0.1.0-alpha.5` 實體裝置（S25 Ultra + Tab S9）實測回報原文摘要：

| 項目 | `alpha.5` 實機結果 | 本版（`alpha.6`）對應處置 |
| :--- | :---: | :--- |
| Google Maps 地圖與 YuaNav 面板同時顯示 | **PASS** | 全面轉為免 AA 之原版 Maps 分割畫面主線，並於進入多視窗時自動切純右側面板 |
| 預設 AA 模式收到目的地即自動導航 | **PASS** | 完整保留於 AA 實驗區；預設主線改為原版 Maps 自動啟動免開開發娛樂主機 |
| 150% / 200% DPI 路名放大 & 放大後路口清晰 | **NOT TESTED** | 誠實確認原版 Maps 獨立路名放大為 `BLOCKED`；強化右側 100–200% 面板並提供系統顯示設定復原引導 |
| 即時真實轉彎資訊 | **NOT TESTED** | 新建多來源融合引擎（優先 Maps 導航通知＋選用被動無障礙）支援 1–3 個真實路口與偏航清除 |
| AA 設定實際生效 | **NOT TESTED** | 保留 21 項 OHU IPC 於折疊之「進階／實驗模式」區，不影響 Maps 主線 |
| 大字懸浮卡 | **NOT TESTED** | 改接 `FusedGuidanceState` 且 Maps 主線不註冊 AA 廣播，API 29 活體渲染與清除實證 PASS |
| Google Maps 預設模式自動導航 | **NOT TESTED** | 升級為預設主線（`GOOGLE_MAPS_NATIVE` + `SPLIT_SCREEN_ADJACENT`） |
| AA / Google Maps 抵達返回 & 返回後接收下一目的地 | **NOT TESTED** | 擴充 `NavigationCoordinator`（`LAUNCHING`/`INTERRUPTED`/BAL 通知/移除 `MULTIPLE_TASK`） |
| 手機橫／直向防裁切 & Tab S9 防裁切 | **NOT TESTED** | 擴充 3 項窄分割右窗格 Robolectric 驗證（12/12 PASS）＋API 29 9 張實拍驗證 |
| 原地升級及配對保留（使用者實機） | **NOT TESTED** | 沿用同簽章 `versionCode=6` + 一次性 schema v6 遷移保留配對與設定（API 29 雙端覆蓋實證 PASS） |
| 整體體驗滿意 | **NOT TESTED** | 徹底解決「須手動啟動 AA 開發娛樂主機太麻煩」之核心痛點 |

---

## 3. 本版架構變更總覽（[ADR-013](docs/research/adr/ADR-013-native-maps-split-and-guidance-fusion.md)）

1. **主線切換與一次性升級遷移**：
   - 預設模式由 `AA_SELF_MODE` 切換為 `GOOGLE_MAPS_NATIVE`（並排分割優先；單視窗安全降級為全螢幕原版 Maps + 可選備援懸浮卡）。
   - `YuaNavAppearanceStore.runAlpha6UpgradeMigrationIfNeeded()` 執行一次性 schema v6 遷移：原地升級時將舊預設 `AA_SELF_MODE` 遷至 `GOOGLE_MAPS_NATIVE` 並顯示可關閉提示橫幅，**100% 保留 BLE 永久身分、已配對手機、語言、主題、字級、抵達延遲與 21 項 OHU 設定**；若使用者手動切回 AA 實驗模式，後續重啟不再覆蓋。
   - **AA 實驗降格**：車機設定頁將 AA 與 OHU 設定收納於預設收合之「進階／實驗模式」區；原版 Maps 主線**絕不**啟動 AA／Open Headunit、不註冊 AA 廣播、不要求開發娛樂主機。
2. **合規分割畫面協作（零 hidden API、零 ADB 前提）**：
   - `LocalMapsEmbeddingProbe` 移除 `FLAG_ACTIVITY_MULTIPLE_TASK`，改以 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_LAUNCH_ADJACENT | FLAG_ACTIVITY_CLEAR_TOP`（`0x14001000`）避免第二筆目的地開出重複 Maps 任務。
   - `WindowMetricsAndSplitHelper` 以 API 30+ `currentWindowMetrics / maximumWindowMetrics`（API 29 回退）即時量測實際視窗與左右窗格位置；進入分割或 `<640dp` 時自動隱藏左側佔位舞台與無效假比例鈕，誠實回報系統分隔線比例（如 `System Split: Maps ~50% / YuaNav 50% (R)`）。
3. **可替換多來源融合引擎與 1–3 路口自適應面板**：
   - `NavigationGuidanceFusionEngine` 強制 `sessionId` / `routeRevision` 隔離、monotonic TTL、明確距離基準（`FROM_CURRENT_POSITION` / `FROM_PREVIOUS_TURN` / `UNKNOWN`）、偏航立即**跨所有來源**清空第 2/3 轉彎、無 `routeRevision` 錨點不一致即清除舊後續序列、方向衝突降級、`currentRoad` 不冒充目標道路，且嚴禁實驗 OCR 單獨產出轉向或覆蓋原生可信來源。
   - `GuidancePanelCapacityPolicy` 依真實視窗寬高與字體倍率動態分配版面：**第 1 轉彎永遠最大且免捲動完整可見**，第 2/3 轉彎僅在空間與真實來源同時允許時呈現，無資料時平靜顯示等待卡，絕不偽造假道路或假距離。

---

## 4. 實作檔案索引（按模組）

| 模組 | 新增／更新檔案 | 核心職責 |
| :--- | :--- | :--- |
| **`:navigation-core`** | `GuidanceDataSourceModels.kt`（新）、`NavigationGuidanceFusionEngine.kt`（新）、`NavigationCoordinator.kt`、`NavigationGuidanceFusionEngineTest.kt`（新）、`NavigationCoordinatorTest.kt` | 多來源介面、能力矩陣、融合引擎（TTL／距離基準／偏航跨來源清除／OCR 防護）、面板容量策略與 Maps-first 狀態機 |
| **`:backend-adapter`** | `GoogleMapsNotificationParser.kt`、`GoogleMapsAccessibilityParser.kt`（新）、`HeadunitEnvironmentPolicy.kt`、`OpenHeadunitNavContract.kt`、`MapsGuidanceParsersTest.kt`（新）、`HeadunitBridgeAndEnvironmentTest.kt` | 繁簡英強化通知解析（圓環出口優先、顯式「接著／Then」第 2 轉彎、ETA）、純被動唯讀無障礙解析、Maps-first 環境政策與統一觀測輸出 |
| **`:ui-core`** | `YuaNavAppearanceStore.kt`、`YuaNavAppearanceStoreTest.kt` | `SPLIT_50_50`、Maps-first 預設、一次性 schema v6 升級遷移與資料來源同意偏好 |
| **`:navigation-web`** | `LocalMapsEmbeddingProbe.kt` | 移除 `MULTIPLE_TASK`，採 `NEW_TASK \| LAUNCH_ADJACENT \| CLEAR_TOP` 防止重複 Maps Task |
| **`:headunit`** | `WindowMetricsAndSplitHelper.kt`（新）、`GoogleMapsAccessibilityDataSourceService.kt`（新）、`res/xml/yuanav_maps_accessibility_config.xml`（新）、`GoogleMapsNotificationCompanionService.kt`、`HeadunitSessionStateHolder.kt`、`HeadunitMainActivity.kt`、`HeadunitSettingsActivity.kt`、`LargeFontNavigationOverlayService.kt`、`HeadunitLinkReceiverService.kt`、`AndroidManifest.xml`、3 份 layout XML、3 語系 `strings.xml`、`build.gradle.kts` (`versionCode=6`)、`HeadunitMultiResolutionUiTest.kt` | 真實 `WindowMetrics` 分割感測、冷啟動通知掃描＋`RemoteViews` 備援、雙重同意被動無障礙服務（`isAccessibilityTool="false"`）、右側自適應 1–3 路口面板、Maps-first 設定頁＋折疊 AA 區、融合版備援懸浮卡、BAL 啟動通知 |
| **`:mobile`** | `build.gradle.kts` (`versionCode=6`)、`MobileSettingsActivity.kt`、`activity_mobile_settings.xml` | 同步升版 `0.1.0-alpha.6 (versionCode=6)`，完整保留既有手機端 UI、BLE v2 與分享流程零破壞 |
| **文件與研究** | `PROGRESS.md`、`docs/research/alpha.6/01`–`07`、`docs/research/alpha.6/screenshots/01`–`09`、`docs/research/adr/ADR-013-native-maps-split-and-guidance-fusion.md`、`docs/TEST_REPORT.md`、`docs/BUILD_AND_ACCEPTANCE.md`、`CHANGELOG.md`、`README.md`、`THIRD_PARTY_LICENSES.md`、`YuaNav_alpha.6_Handoff.md` | 完整設計決策、實證紀錄、合規安全稽核與獨立交接報告 |

---

## 5. 資料來源能力與合規矩陣（詳見 `02-navigation-data-sources.md`）

| 資料來源 | 角色與預設狀態 | 授權需求 | 可合法取得欄位 | 第 2 / 第 3 轉彎 | TTL | 合規與限制 |
| :--- | :--- | :--- | :--- | :--- | :---: | :--- |
| **Google Maps 導航通知** | **優先主線（推薦）** | 系統「通知存取權」（嚴格僅讀 `com.google.android.apps.maps`） | 第 1 轉彎箭頭／路名／即時距離、圓環出口、剩餘時間距離、ETA、偏航／抵達字樣；偶含「接著／Then」第 2 轉彎 | 僅限原文含顯式「接著／Then」時提供第 2 筆（`UNKNOWN` 距離基準） | `45s` | 100% 官方公開 API、0% OCR 錯字、不讀其他 App 通知；通知消失絕不直接當抵達 |
| **被動無障礙讀取** | **選用增強（預設關閉）** | App 內醒目告知同意 + 系統無障礙授權（雙重門檻） | Maps 主橫幅、「接著」副標、獨立目前道路膠囊、底部行程列、**使用者停車手動展開之步驟列表** | 自動讀「接著」第 2 筆；第 3 筆須停車手動展開步驟（`FROM_PREVIOUS_TURN`） | `20s` | `isAccessibilityTool="false"`, `canPerformGestures="false"`，嚴格被動唯讀絕不操作介面；屬側載／自用選配（Play Store 須提交宣告表），撤回即退回通知 |
| **分享 URL / `google.navigation:`** | **僅目的地解析** | 無 | 精確目的地（`!3d!4d`）、Place ID、查詢字串、途經點 | **無（0 個）** | — | 不含逐路口路線序列；絕不以 `@lat,lng` 地圖中心充當目的地 |
| **本機離線 OCR** | **實驗研究（預設停用）** | Android 14–17 每次連線手動同意 `MediaProjection` + FGS | 理論局部畫面文字（受 `FLAG_SECURE` 黑屏保護） | 無法辨識未展開序列 | `5s` | Android 14+ Token 嚴格單次使用、鎖屏即停，**不可作無操作主流程**；融合引擎禁 OCR 單獨輸出或覆蓋原生來源 |
| **AA Channel 10** | **保留（僅 AA 實驗模式）** | 外部 Open Headunit | 結構化第 1 轉彎、目前道路、圓環出口、ETA | 無（僅第 1 轉彎） | `30s` | 僅於使用者主動切回 AA 實驗模式時啟用；Maps 主線絕不觸發 |
| **Google Routes API / Navigation SDK** | **未啟用（僅商業研究）** | 付費商業授權與 API Key | 完整合法路線 `steps[]` 與 `routeRevision` | 完整支援（3+ 筆） | — | 付費商業方案，本版免費開源不開通、不使用金鑰 |

---

## 6. 真實導航、分割視窗與路名放大實證紀錄

1. **真實 Android 10 (API 29) 分割視窗實證（`yuanav_api29_gms`, `1280×720`, Google Maps `10.16.7`）**：
   - **從全螢幕發送 `NEW_TASK | LAUNCH_ADJACENT | CLEAR_TOP` (`0x14001000`)**：Android 10 於 `Stack #3 mode=fullscreen` 開啟 Maps（證實 API 29 不會從全螢幕自動進分割，須首次開啟一次多視窗；Android 12L–17 大螢幕／Samsung One UI App Pair 則支援直接雙開）。
   - **真實分割畫面（左 Maps / 右 YuaNav）**：`am stack list` 實證 `Stack id=4 bounds=[0,0][635,720] mWindowingMode=split-screen-primary` (`taskId=10: com.google.android.apps.maps`) 與 `Stack id=2 bounds=[645,0][1280,720] mWindowingMode=split-screen-secondary` (`taskId=8: com.yuanav.headunit`) 同屏 `visible=true`。截圖 `06_real_split_maps_left_yuanav_right_1280x720.png` 證實 YuaNav 自動進入純右窗格、隱藏左側舞台與假比例鈕，並即時顯示 **`System Split: Maps ~50% / YuaNav 50% (R)`**。
   - **第二筆目的地任務重用**：於分割狀態再次發送 `flg=0x14001000`，雙方維持分割可見且 Maps 乾淨重用 `taskId=10`（**0 個重複 Maps 任務**）。
2. **預載 Google Maps `10.16.7` 舊版強制升級牆實證（誠實邊界揭露）**：
   - 於 API 29 官方 Google APIs 模擬器跳過 Maps 登入後，預載之 2019 年版 Maps `10.16.7` 被 Google 強制導向 `https://maps.gstatic.com/gmm/upgrades/index.html` 並顯示 `net::ERR_CONNECTION_CLOSED`（見截圖 `06` 左窗格），故本機模擬器無法取得新版 Maps 之即時道路向量圖磚與即時導航通知。
   - **實務發現與誠實立場**：實體 Android 10 副廠車機亦須先更新至現行版 Google Maps 才可導航；本報告**絕不偽造地圖截圖或以合成通知冒充真實 Google Maps**，新版 Maps 真實道路通知、第 2/3 轉彎與路名像素字高對照誠實標記 `NOT TESTED` 列入 Tab S9 精簡實機驗收清單。
3. **地圖道路名稱放大誠實結論（`04-map-readability.md`）**：
   - 獨立放大原版 Google Maps 路名字級為平台未開放（**`BLOCKED`**）；YuaNav 絕不自動更動系統 DPI 或將 `adb wm density` 當正式功能，改提供右側 100–200% 原生大字面板、系統分割寬度建議與可復原之 Android 顯示設定入口。

---

## 7. 完整強制驗收矩陣（T01–T20，詳表見 `docs/TEST_REPORT.md`）

> 自動化總成績：**75 / 75 PASS（全 14 模組、20 測試套件、0 失敗、0 錯誤、0 略過）**；雙端 `lintVitalRelease` PASS。

| ID | 驗收項目 | 狀態 | 測試層級與關鍵證據／誠實限制 |
| :---: | :--- | :---: | :--- |
| **T01** | 基準與升級 | **PASS（API 29 模擬器 + 單元）** / **NOT TESTED（實體）** | 同憑證 `E6:D5:86:...`；API 29 `alpha.5 → alpha.6` 雙端 `pm install -r -g` `Success`（headunit `uid=10147`、mobile `uid=10146` 皆保留）；單元驗證一次性遷移保留所有設定與手動切回 AA |
| **T02** | 免 AA 依賴 | **PASS（API 29 模擬器 + 單元）** / **NOT TESTED（實體）** | 無 OHU、未啟 AA 開發娛樂主機；截圖 `01`–`03` 與環境測試證實 Maps 主線零 AA/OHU 阻塞與依賴 |
| **T03** | 自動接收 | **PARTIAL（單元 PASS）** / **NOT TESTED（實體雙機）** | `NavigationCoordinatorTest` (7/7) + `GoogleMapsLinkResolverTest` (5/5) + `MobileShareIntentTest` (2/2) 驗證冪等不重啟；實體 BLE 雙機待測 |
| **T04** | 自動分割 | **PARTIAL** | API 29 實證真實左 Maps `[0,0][635,720]` + 右 YuaNav `[645,0][1280,720]`（`06` 截圖）與第二筆重用；API 29 全螢幕不自動進分割、OS 控管順序／比例；Tab S9 One UI 待測 |
| **T05** | 第一轉彎 | **PARTIAL（單元／Parser／UI PASS）** / **NOT TESTED（更新版真實 Maps）** | 繁簡英通知解析、圓環出口優先與免捲動首卡 PASS；API 29 預載 Maps `10.16.7` 受升級牆阻擋，待更新版實機導航驗收 |
| **T06** | 第二／第三轉彎 | **PARTIAL（融合／Parser／UI PASS）** / **NOT TESTED（實車）** | `ManeuverDistanceBasis` 與通知「接著」／無障礙步驟解析＋3 窄分割 UI PASS；無來源絕不湊數，第 3 轉彎須停車手動展開步驟＋無障礙；實車待測 |
| **T07** | 偏航／重規劃 | **PARTIAL（單元＋UI PASS）** / **NOT TESTED（實車）** | `NavigationGuidanceFusionEngineTest` + 3 窄分割 UI 驗證 `isRerouting` 立即跨所有來源清空第 2/3 轉彎與錨點失效清除；實車待測 |
| **T08** | 目前道路與 ETA | **PARTIAL（單元＋UI PASS）** / **NOT TESTED（實車）** | 獨立 `TimedField` TTL，過濾以目標道路冒充之 `currentRoad`，缺漏維持 `null` 不猜測；實車待測 |
| **T09** | 字體可讀性 | **BLOCKED（Maps 獨立路名）** / **PASS（右側 100–200%）** / **NOT TESTED（新版 Maps 同路線實拍）** | 原版 Maps 無獨立路名 API（`BLOCKED`）；右側 100–200% 面板 PASS；因模擬器 Maps `10.16.7` 升級牆未渲染圖磚，同路線實拍列 Tab S9 清單 |
| **T10** | 響應式 | **PASS（Robolectric 12 + API 29 9 張實拍）** / **NOT TESTED（實體 S25 Ultra 挖孔）** | 800×480–1920×1080、S25 Ultra 橫直向及 `448×720`/`512×800`/`320×480` 窄分割第 1 轉彎免捲動完整可見零重要裁切（`800×480` 左底 2 輔助連結位於左側 `ScrollView`） |
| **T11** | 抵達返回 | **PARTIAL（狀態機 PASS；OS 分割強制退出受限）** / **NOT TESTED（實車）** | 明確終點 3s 倒數自動回待機清場且不殺 Maps；Android 公開 API 無法強制關閉 OS 分割容器，全螢幕遭 BAL 阻擋改送合規通知；實車待測 |
| **T12** | 誤判防護 | **PASS（狀態機單元）** / **NOT TESTED（實車）** | 通知消失轉 `INTERRUPTED`、偏航轉 `REROUTING`、途經點／停紅燈／GPS 接近／AA STOP／斷線絕不誤判抵達 |
| **T13** | 下一目的地 | **PARTIAL（狀態機＋API 29 任務重用 PASS）** / **NOT TESTED（實體）** | 返回後遞增 `sessionGeneration`、倒數中新分享立刻取消舊回呼、API 29 第二筆零重複 Maps Task；實體待測 |
| **T14** | BLE 回歸 | **PARTIAL（單元 14/14 PASS）** / **NOT TESTED（alpha.6 實體雙機）** | Wire v2、ECDH/HKDF/SAS/AES-GCM、Keystore、重放防護與藍牙 off/on 復原全數單元 PASS；實體 10 次分享回歸待測 |
| **T15** | 權限與 BAL | **PARTIAL（單元＋API 29）** / **NOT TESTED（Android 17 Tab S9）** | 權限撤回／斷線即時清場、BAL 被拒發送合規可操作通知（零全螢幕意圖／無障礙繞過）；Android 17 實機待測 |
| **T16** | 懸浮備援 | **PASS（API 29 模擬器實證）** / **NOT TESTED（Tab S9 Android 17）** | API 29 實證 `appop=SYSTEM_ALERT_WINDOW` 活體渲染與 `OVERLAY_CLEANLY_REMOVED`（截圖 `04`），Maps 主線不註冊 AA 廣播 |
| **T17** | AA 實驗模式 | **PASS（單元＋UI）** / **NOT TESTED（實體 OHU）** | 既有 21 項 OHU IPC 與 AA 生命週期完整保留並預設收合於進階區（截圖 `02`），Maps 主線絕不啟動 AA/OHU |
| **T18** | 音訊與獨立性 | **NOT TESTED（實體車機／飛航實測）** | 零 HFP/A2DP/AVRCP 介入、絕不 `force-stop` Maps/AA；尚未接入實體車機通話與雙機飛航實測 |
| **T19** | 效能 | **PARTIAL（僅 API 29 模擬器待機基準）** / **NOT TESTED（實車 30 分鐘）** | API 29 待機 **`54,840 KB (~53.6 MB) TOTAL PSS`**、`SWAP = 0 KB`、**`WebViews = 0`**、`Views = 158`（嚴格標示絕不冒充實車硬體） |
| **T20** | 發布與公開閘門 | **PARTIAL（HOLD PRIVATE，安全掃描全 PASS）** | 雙 APK `versionCode=6`、簽章與 SHA-256 一致、0 秘密外洩、0 新增依賴、9 張 PNG `meta_chunks=[]`；因舊 commit 4 行路徑待 A/B 決策維持 `PRIVATE`（匿名 API `HTTP 404`） |

---

## 8. 效能基準與去敏截圖索引（`docs/research/alpha.6/screenshots/`）

- **API 29 模擬器待機記憶體基準（僅代表 QEMU TCG + SwiftShader 模擬器，非實車硬體）**：`TOTAL PSS = 54,840 KB (~53.6 MB)`、`TOTAL SWAP = 0 KB`、`WebViews = 0`、`Activities = 1`、`Views = 158`。
- **9 張視覺檢核去敏實拍（全數驗證 `meta_chunks=[]`，僅含 `IDAT/IEND/IHDR`）**：
  1. `01_standby_maps_first_1280x720.png` — `1280×720` Maps-first 待機頁（顯示 `GMS / Maps: 10.16.7`、`Nav Notification Access: Granted (Primary)`，零 AA 阻塞）
  2. `02_settings_maps_first_1280x720.png` — `1280×720` Maps-first 設定頁（`v0.1.0-alpha.6 (versionCode 6)`、右側 **Advanced / Experimental AA 預設收合**）
  3. `03_stage_companion_1280x720.png` — `1280×720` 導航舞台（誠實單視窗標示＋右側平靜等待卡，零偽造）
  4. `04_backup_overlay_live_1280x720.png` — `1280×720` T16 `SYSTEM_ALERT_WINDOW` 備援大字懸浮卡活體渲染實拍
  5. `05_stage_dark_200pct_1280x720.png` — `1280×720` 低眩光深色座艙 + `200%` 字級
  6. `06_real_split_maps_left_yuanav_right_1280x720.png` — **`1280×720` 真實 Android 10 分割畫面**（左 Maps `[0,0][635,720]` 附誠實記錄 `10.16.7` 升級牆；右 YuaNav `[645,0][1280,720]` 自動純右窗格＋即時 `System Split: Maps ~50% / YuaNav 50% (R)`）
  7. `07_small_headunit_800x480_200pct.png` — `800×480` 小車機深色 200%（4 主鈕與右側面板免捲動完整可見）
  8. `08_phone_portrait_411x914dp_200pct.png` — `1080×2400 @ 420dpi`（`411×914 dp` S25 Ultra 直向比例）深色 200% 零裁切
  9. `09_phone_landscape_914x411dp_200pct.png` — `2400×1080 @ 420dpi`（`914×411 dp` S25 Ultra 橫向比例）深色 200% 零裁切

---

## 9. 安全、授權與公開化閘門決策（詳見 `07-release-security.md`）

- **安全重稽核全 PASS**：工作樹 `HEAD` **0 秘密／私鑰／路徑**、全 14 支歷代 APK（`alpha.1`–`alpha.6`）**0 筆異常**（零 `privkey`、零 `signing.properties`、零 `play-services-nearby`、零 FFmpeg）、9 張新截圖 `meta_chunks=[]`、0 新增運行期依賴、Collaborators 僅 `hmy0901`、Deploy Keys/Webhooks 皆 `0`、`AGPL-3.0-only` 完全合規。
- **倉庫維持 `PRIVATE`（唯一公開阻塞項待使用者明確 A/B 拍板）**：舊歷史 commit `c239e67` (`alpha.1`) 與 `5b066fc` (`alpha.2`) 之 3 個歷史 blob 仍含 4 行不含密碼之 Linux 家目錄路徑文字（`HEAD` 已全部去敏為 `~/`）。本輪未改寫歷史、未強制推送、未切換公開（匿名 API 實測 `HTTP 404`）。請使用者明確拍板：
  - **選項 A（建議，零歷史改寫）**：接受該 4 行無密碼歷史路徑文字，指示將 `hmy0901/YuaNav` 轉為 **Public**，立即啟用線上免 PAT 匿名自動更新。
  - **選項 B（先清理歷史再公開）**：明確授權以 `git filter-repo` 僅將該 4 行路徑替換為 `~/`、強推並同步舊 tag/Release 後再轉 Public。

---

## 10. 精簡實機驗收表（S25 Ultra + Tab S9，另列實體 Android 10 車機專項）

> **安全紅線**：道路實測僅由乘客操作或安全停車執行，絕不行駛中調設定、開步驟或截圖。**Tab S9（Android 17）不可替代實體 Android 10 副廠車機驗收。**

### A. S25 Ultra + Tab S9 必測 9 項（全程免 AA 開發娛樂主機、免 Open Headunit）
1. **[ ] T01 / T02 原地覆蓋與零 AA**：直接覆蓋安裝 `alpha.6` 雙端 APK，確認保留 BLE 永久配對、出現一次性 AA→Maps 遷移提示、AA 實驗區收合，且全程免啟動 AA 開發娛樂主機。
2. **[ ] T03 / T04 原版 Maps 分割**：Tab S9 授權通知存取權；建議 One UI 建立一次「左 Google Maps + 右 YuaNav」App Pair；S25 Ultra 分享 1 筆目的地，確認自動開跑、右側自動純窗格顯示實時分割比、不重複開 Maps。
3. **[ ] T05 / T06 / T08 真實第 1–3 轉彎與 ETA**：乘客核對右側第 1 轉彎箭頭／距離／路名免捲動可見且與左側同步；可選開啟「被動無障礙（明確告知同意）」測試「接著」第 2 轉彎及**停車展開步驟**時第 2–3 轉彎距離基準顯示。
4. **[ ] T07 偏航重規劃**：觸發重算確認立即清空舊第 2/3 轉彎，無過期殘留。
5. **[ ] T09 路名可讀性實拍（停車操作）**：同路段 60:40 分割對照系統預設+100% / 調高系統字體+150% / 調高系統螢幕縮放+200%，記錄路名變化並復原。
6. **[ ] T11 / T12 / T13 抵達返回與誤判防護**：確認停紅燈／偏航／關通知不誤判；真抵達後 3s 右側回待機（不殺 Maps），再分享第 2 筆立即正常啟動。
7. **[ ] T14 / T18 BLE 回歸與手機離線**：雙端藍牙 off/on 與連續分享去重；導航中 S25 Ultra 飛航 3 分鐘確認 Tab S9 獨立續航且通話／音樂零干擾。
8. **[ ] T10 / T15 / T16 響應式、Android 17 BAL 與懸浮卡**：確認 S25 Ultra 橫直向與 Tab S9 挖孔無裁切；測試撤權限、鎖屏 BAL 通知及全螢幕下備援懸浮卡顯示／清除。
9. **[ ] T20 匿名免 PAT 更新（轉 Public 後）**：清除舊 PAT 驗證 `ALPHA` 頻道免 Token 檢出 `v0.1.0-alpha.6`。

### B. 實體 Android 10 副廠車機專項（不可用 Tab S9 替代）
- **HU-01**：確認車機 Google Maps 已更新（避免 2019 年出廠 `10.16.7` 強制升級牆）。
- **HU-02**：於單視窗 `800×480` / `1024×600` 驗證降級全螢幕 Maps + 備援懸浮卡不遮擋狀態列與倒車顯影。
- **HU-03**：驗證獨立 MCU 原車藍牙通話（HFP）／音樂（A2DP/AVRCP）與 YuaNav BLE 共存。
- **HU-04**：驗證 ACC 熄火冷開機後 BLE 待命與通知存取恢復。
- **HU-05**：實測 30 分鐘實體車機 GPU FPS、掉幀、CPU、PSS 與機身溫度。

---

## 11. 下一步建議

1. **待使用者拍板與回饋**：(a) 決定倉庫轉 Public 採 **選項 A** 或 **選項 B**；(b) 回報 Tab S9 + S25 Ultra 實體更新版 Google Maps 的真實導航通知原文（繁中／英文）與被動無障礙節點實測回饋，以便下一版（`alpha.7`）精準調校真實路況下的第 1–3 轉彎、目前道路與抵達辨識準確率。
2. **後續演進方向**：依實機 Tab S9 通知／無障礙實測微調解析器規則，完成倉庫公開後之線上免 PAT 更新端對端實測，並在實體 Android 10 車機上補強單視窗降級與 30 分鐘效能基準。
