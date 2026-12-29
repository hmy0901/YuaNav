# YuaNav `v0.1.0-alpha.6` 研究報告 02：真實導航資料來源盤點、合規審查與能力矩陣

> **研究日期**：2026-12-29
> **對應模組**：`:navigation-core`（`GuidanceDataSourceModels.kt`、`NavigationGuidanceFusionEngine.kt`）、`:backend-adapter`（`GoogleMapsNotificationParser.kt`、`GoogleMapsAccessibilityParser.kt`、`OpenHeadunitNavContract.kt`）、`:headunit`（`GoogleMapsNotificationCompanionService.kt`、`GoogleMapsAccessibilityDataSourceService.kt`）
> **合規紅線**：所有資料來源皆僅使用官方公開 Android API、使用者明確授權、最小權限；絕不呼叫未公開 Google 後端、攔截 TLS、擷取憑證、繞過 `FLAG_SECURE`、複製 Google Reference 私鑰或偽造導航資料。

---

## 1. 既有 `alpha.5` 盤點與 `alpha.6` 可替換介面重構

### 1.1 `alpha.5` 既有資產盤點
- `GoogleMapsNotificationParser.kt`：支援單一路口（第 1 轉彎）、距離、剩餘時間／距離解析，但尚無圓環出口優先判定、無顯式「接著／Then」第二轉彎解析、無 ETA 解析、亦未接上多來源融合模型。
- `GoogleMapsNotificationCompanionService.kt`：僅攔截 `com.google.android.apps.maps` 導航通知，但冷啟動時未掃描 `getActiveNotifications()`，亦無 `RemoteViews` 公開文字備援與單調時鐘 TTL。
- `OpenHeadunitNavContract.kt`：支援 AA Channel 10 結構化欄位（僅於 AA 模式有效），本版完整保留於 AA 實驗模式並新增 `toGuidanceObservation()` 接入統一融合介面。

### 1.2 `alpha.6` 統一資料來源介面（`NavigationDataSource`）
於 `:navigation-core/GuidanceDataSourceModels.kt` 建立可替換介面與靜態能力宣告（`DataSourceCapabilities`），所有來源統一輸出 `GuidanceObservation` 並送入 `NavigationGuidanceFusionEngine`：

---

## 2. 資料來源能力與合規矩陣（`GuidanceCapabilityMatrix`）

| 資料來源 | 類型與啟用策略 | 使用者授權需求 | 可合法取得之欄位 | 實測／預期延遲 | 第 2 / 第 3 轉彎能力 | Google Play / 側載合規與限制 |
| :--- | :--- | :--- | :--- | :---: | :--- | :--- |
| **1. Google Maps 導航通知** (`GOOGLE_MAPS_NOTIFICATION`) | **優先主線**（推薦開啟） | 系統「通知存取權（Notification Access）」；僅監聽 `com.google.android.apps.maps` | 第 1 轉彎箭頭／路名／即時距離、圓環出口、剩餘時間／距離、ETA、偏航／抵達字樣；部分版本／路口附帶「接著／Then」第 2 轉彎 | `< 50 ms`（通知更新即推播），**0% OCR 錯字** | **部分支援（僅第 2 轉彎）**：僅當 Maps 通知原文確實含「接著／然後／随后／Then」時才提取，距離基準為 `UNKNOWN`；絕不憑空捏造 | 100% 官方公開 `NotificationListenerService` API；**不讀取、不儲存其他 App 通知**；須防通知被移除時誤判抵達。不同語系、Maps 版本與路況下欄位可能缺漏（缺漏欄位維持 `null`）。 |
| **2. 使用者授權被動無障礙** (`GOOGLE_MAPS_ACCESSIBILITY`) | **選用增強**（預設關閉，雙重門檻） | App 內**明確告知與同意對話框** + 系統無障礙設定開啟（`isAccessibilityTool="false"`, `canPerformGestures="false"`） | Maps 導航頂部主橫幅、Maps「接著」副標（第 2 轉彎）、目前道路膠囊（獨立欄位）、底部行程列（ETA／剩餘時間距離）、以及**使用者停車手動展開**之步驟列表（第 2–3 轉彎，`FROM_PREVIOUS_TURN`） | `~100–450 ms`（節流 450ms、節點上限 160） | **支援（條件式）**：(a) Maps 原生「接著」副標自動提供第 2 轉彎；(b) 若要第 3 轉彎須使用者於**停車時手動點開** Maps 步驟列表（YuaNav 嚴格被動唯讀，**絕不自動點擊或操作 Maps UI**） | Google Play 無障礙政策要求非身障輔助工具必須設 `isAccessibilityTool="false"` 且具備 App 內醒目揭露與使用者同意；上架 Play Store 須提交 Permission Declaration Form（不保證獲批），故定位為**側載／自用選配**，授權撤回即無縫退回通知來源。 |
| **3. 分享 URL / 官方路線步驟序列** | **僅目的地解析**（非路線來源） | 無額外權限 | 僅精確目的地座標（`!3d!4d`）、Place ID、查詢字串與使用者輸入之途經點 | N/A | **無（0 個轉彎）** | 公開分享連結與 `google.navigation:` URI **完全不包含**逐路口轉向序列；嚴禁將視角中心（`@lat,lng`）當作精確目的地，嚴禁呼叫未公開 Google 私有端點。 |
| **4. 本機離線 OCR** (`LOCAL_OCR_EXPERIMENTAL`) | **實驗研究（預設關閉、不作主流程）** | Android 14–17 每次連線須手動點擊 `MediaProjection` 單次同意視窗 + `FOREGROUND_SERVICE_MEDIA_PROJECTION` | 僅理論上可擷取未設 `FLAG_SECURE` 之畫面局部文字 | 預估 `300–900 ms` + 高 CPU/記憶體開銷 + 繁中筆畫易錯字 | 無法理解道路拓撲或辨識未展開之第 2/3 轉彎 | **不可作無操作主流程**：Android 14+ 強制 `MediaProjection` Token 嚴格單次使用（重用拋 `SecurityException`）、Android 15/16 鎖屏自動中止且具持續狀態列錄屏標示。融合引擎強制禁止 OCR 單獨產出轉向或覆蓋原生來源。 |
| **5. Android Auto Channel 10** (`ANDROID_AUTO_CHANNEL_10`) | **保留（僅 AA 實驗模式）** | 使用者自行安裝 Open Headunit 並開啟 `Share navigation with apps` | 第 1 轉彎（結構化枚舉＋公尺）、目標路名、目前道路、圓環出口、目的地、剩餘時間／距離、ETA | `< 30 ms` | **無（僅第 1 轉彎）** | 保留作為 `alpha.5` 既有 AA 實驗回歸；**原版 Maps 主線絕不啟用或要求安裝 Open Headunit / 開發娛樂主機**。 |
| **6. Google Routes API / Navigation SDK** | **未啟用（僅商業研究選項）** | 須申請商業授權／API Key 與計費帳號 | 完整合法路線 `steps[]`、`routeRevision`、即時重算 | 雲端依網路 | **完整支援（3+ 路口）** | 屬付費／商業合約方案，與本專案免費開源原則不符，**本版不開通、不使用任何金鑰**。 |

---

## 3. 各資料來源深潛審查與官方依據

### 3.1 `NotificationListenerService`（優先主線）
- **官方參考**：`https://developer.android.com/reference/android/service/notification/NotificationListenerService`（檢閱日期 2026-12-29）
- **實作細節（`GoogleMapsNotificationCompanionService.kt` + `GoogleMapsNotificationParser.kt`）**：
  - 套件白名單嚴格限定 `sbn.packageName == "com.google.android.apps.maps"`，其餘任何套件通知於第一行直接 `return`（不讀取、不記錄、不儲存）。
  - 服務連線（`onListenerConnected()`）時主動掃描 `getActiveNotifications()`，解決「Google Maps 先開導航、YuaNav 後冷啟動」之冷啟動同步問題。
  - 依序讀取公開標準 extras（`EXTRA_TITLE`、`EXTRA_TITLE_BIG`、`EXTRA_TEXT`、`EXTRA_BIG_TEXT`、`EXTRA_SUB_TEXT`、`EXTRA_SUMMARY_TEXT`），若新版 Maps 將文字放於自訂 `contentView` / `bigContentView` 則在有界 `RemoteViews`（僅讀公開可見 `TextView`，深度上限與文字數有界）下安全提取文字。
  - 過濾非導航通知（離線地圖下載、評論邀請、時間軸、探索推薦、更新提示）。
  - 支援 **繁體中文（zh-TW）／簡體中文（zh-CN）／英文（en）** 轉彎方向、圓環出口（優先於一般 `出口` 匝道比對，避免「進入圓環第 2 個出口」誤判為右匝道）、公制／英制距離換算、ETA 與顯式「接著／然後／随后／Then」第 2 轉彎解析。
  - 服務斷線（`onListenerDisconnected()`）或權限撤回時立即呼叫 `HeadunitSessionStateHolder.onDataSourceDisconnected(GOOGLE_MAPS_NOTIFICATION)`，絕不殘留過期距離。

### 3.2 被動無障礙服務（`GoogleMapsAccessibilityDataSourceService.kt`）
- **官方政策參考**：
  - Google Play Policy Center — *Use of the AccessibilityService API*: `https://support.google.com/googleplay/android-developer/answer/10964491`（檢閱日期 2026-12-29）
  - Android Developers — *AccessibilityServiceInfo.isAccessibilityTool*: `https://developer.android.com/reference/android/accessibilityservice/AccessibilityServiceInfo`
- **嚴格安全設計**：
  - `res/xml/yuanav_maps_accessibility_config.xml` 明確宣告：
    - `android:packageNames="com.google.android.apps.maps"`
    - `android:isAccessibilityTool="false"`（誠實宣告非身障輔具，絕不冒充 `true` 繞過審查）
    - `android:canPerformGestures="false"`、`android:canRequestTouchExplorationMode="false"`、`android:canRetrieveWindowContent="true"`
  - **雙重同意閘門**：即便使用者在系統開啟服務，若未在 YuaNav App 內閱讀明確告知對話框並主動開啟 `accessibilitySourceConsented && accessibilitySourceEnabled`，服務直接略過所有事件。
  - **絕對被動唯讀**：不呼叫任何 `performAction()`、`dispatchGesture()` 或輸入事件；對探索／搜尋畫面（如「搜尋這裡 / Search here」）自動忽略；每 450 ms 節流、最多走訪 160 個節點以保護低階車機 CPU。
  - **限制誠實揭露**：Google Maps 不同版本之視圖階層與 `contentDescription` 可能變動；在標準導航畫面下可讀到頂部轉彎、「接著」副標與底部行程列，但完整第 3 個路口仍需使用者於停車時手動點開 Maps 步驟清單才會出現在節點樹中。

### 3.3 本機離線 OCR（實驗評估結論：維持預設關閉）
- **官方參考**：
  - Android Developers — *MediaProjection*: `https://developer.android.com/media/grow/media-projection`（檢閱日期 2026-12-29）
  - Android 14 (API 34) 起強制 `MediaProjection` Token 單次使用（不可重複呼叫 `getMediaProjection()` 或 `createVirtualDisplay()`）、強制宣告 `FOREGROUND_SERVICE_MEDIA_PROJECTION`；Android 15/16 進一步於螢幕鎖定時自動終止投影並於狀態列顯示持續錄屏提示；`FLAG_SECURE` 視窗則會自動黑屏。
- **綜合工程結論**：因每次重連皆需使用者手動點選系統授權、在低階 Android 10 車機具高 CPU/記憶體與發熱開銷、繁體中文路名（如「忠孝東路」「仁愛路」「建國南路」）在細字或反光下具錯字風險，故 **不適合作為無操作主流程**。設定頁維持「預設停用＋誠實說明」，不打包大型離線 OCR 模型進 APK（維持雙端 0 新增運行期依賴）。
