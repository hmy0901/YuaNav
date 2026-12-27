# YuaNav `v0.1.0-alpha.5` 獨立自包含交接報告（Handoff Report）

> **報告日期**：2026-12-28
> **適用讀者**：本報告為**完全自包含**文件，無須存取任何本機開發路徑或私密環境即可完整審閱 `v0.1.0-alpha.5` 之所有技術結論、原始碼變更、實測數據、限制與下一步決策。
> **核心總評（誠實結論，絕不粉飾）**：依規格第 11 節「核心完成只在 T04–T07 同時通過時成立」，**`v0.1.0-alpha.5` 尚未達成核心全通過**：
> - **T04（無另裝 Open Headunit 的單 APK 合法真實 AA 接收引擎）**：**`BLOCKED`**（受限於 Google Automotive Link mTLS 憑證授權邊界，嚴禁夾帶／擷取／代理 Google 參考私鑰）。
> - **T05（YuaNav 前景同屏顯示真實 Google 地圖＋大字面板）**：**`PARTIAL`**（改採合規最高階路線 C：`no_ui=true` + `AapProjectionActivity` `FLAG_ACTIVITY_LAUNCH_ADJACENT` 並排分割協作，仍須外部 Open Headunit 與多視窗支援；單視窗裝置附帶已根因修復之備援大字懸浮卡）。
> - **T06（100/150/200% 地圖道路名稱放大）**：**`PARTIAL`**（平台未提供「僅放大地圖路名」獨立 API 故獨立路名目標為 `BLOCKED`；已實接 Open Headunit AAP 邏輯 DPI 協商控制同步放大地圖路名與 AA UI，並將 YuaNav 原生面板擴充至 200%，但實機同路線像素字高截圖待 Tab S9／車機量測）。
> - **本版已紮實交付且驗證通過之重點成果**：(1) Open Headunit 21 項安全駕駛設定官方 IPC 實接；(2) `NavigationCoordinator` 預設導航模式、BLE 自動啟動（零重複選模式、冪等防重送）與雙模式安全抵達自動返回狀態機；(3) 手機橫／直向與 `800×480`–`1920×1080` + 200% 大字響應式防裁切（保留 `alpha.4` 美感與手機端 UI）；(4) Tab S9 大字懸浮卡根因修復並於 API 29 實測渲染與安全清除；(5) 全 14 模組 **64 / 64 自動化測試 PASS**、正式簽章 `versionCode=5` 原地升級驗證 PASS 與公開前安全重稽核 0 秘密外洩。

---

## 1. 版本、Git 基準、簽章、依賴與發布產物

| 項目 | 實際核實值 |
| :--- | :--- |
| **GitHub 倉庫** | `https://github.com/hmy0901/YuaNav`（目前可見性：**`PRIVATE`**，授權 **`AGPL-3.0-only`**） |
| **基準 Commit / Tag** | `44c3ea4ba12d8ee962921ae50182ce06d8b1d3be`（`v0.1.0-alpha.4`） |
| **本版 Tag / Release** | **`v0.1.0-alpha.5`**（Prerelease，掛載於 `main` 分支，保留 `alpha.1`–`alpha.4` 既有 Tag 與 Release 不動）<br>Release 連結：`https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.5` |
| **APK 套件與版本** | `com.yuanav.headunit` (`versionCode=5`, `versionName="0.1.0-alpha.5"`, `minSdk=29`, `targetSdk=37`)<br>`com.yuanav.mobile` (`versionCode=5`, `versionName="0.1.0-alpha.5"`, `minSdk=29`, `targetSdk=37`) |
| **正式簽章憑證 SHA-256** | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`（倉外 RSA-4096 Keystore，與 `alpha.2` / `alpha.3` / `alpha.4` 完全一致，支援直接覆蓋原地升級） |
| **車機端正式 APK** | `yuanav-headunit-v0.1.0-alpha.5-release.apk`（13,173,564 B）<br>SHA-256：`01a025992cf0ec173d1210f97fccff816490185fbe8fffd15e896889868fcffc` |
| **手機端正式 APK** | `yuanav-mobile-v0.1.0-alpha.5-release.apk`（12,727,134 B）<br>SHA-256：`13dd859ea15bdd78fb2ab1953ff5577ff4696b17d7c9ceb3727d27fdddf6cb` |
| **依賴異動與合規** | **0 項新增運行期 APK 依賴**（所有打包依賴皆為 Apache-2.0，與 `AGPL-3.0-only` 單向相容）；僅於 `:backend-adapter` 測試期加入既有已列管之 `org.robolectric:robolectric:4.14.1`（MIT，不入 APK）。**零 Google 專有 SDK、零 Google 參考私鑰、零 FFmpeg、零 Open Headunit 源碼或 APK 夾帶**。 |

---

## 2. 承接使用者 `alpha.4` 實機（S25 Ultra + Tab S9）回饋總帳

本版嚴格保留使用者既有實機回報，絕不以模擬器結果覆蓋實機事實：
- **既有實機已通過（本版完整保留不破壞）**：原地覆蓋升級與永久 BLE 配對保留、手機端 UI、`alpha.4` 車機端視覺美感、目的地分享、Open Headunit 本機 Self-Mode 啟動、AA 內 Google Maps 顯示、分享後自動啟動 AA 導航。
- **既有實機失敗／不滿意與本版對應處理**：
  1. **地圖道路名稱太小** → 實證 Google 無獨立路名 API（`BLOCKED`），本版已實接 Open Headunit AAP `resolutionId` + `dpi-pixel-density` + `dpi-floor-override`（100/150/200% 整體邏輯縮放目標）並擴充 YuaNav 原生面板至 200%，待 Tab S9 同路線實拍量測。
  2. **外部 Open Headunit 佔滿全螢幕遮住 YuaNav 大字面板** → 本版改以 `no_ui=true` + `AapProjectionActivity` `FLAG_ACTIVITY_LAUNCH_ADJACENT` 並排分割協作（於多視窗平板／車機同屏可見），並根因修復備援懸浮卡；單視窗跨 App 內嵌受 Android 10+ 權限限制仍為 `PARTIAL`。
  3. **希望單 APK 免另裝 Open Headunit 並於 YuaNav 內調整其設定** → 單 APK 真實 AA 接收端因 GAL mTLS 憑證授權誠實標記 **`BLOCKED`**；Open Headunit 21 項常用駕駛設定已透過官方 `AutomationReceiver` IPC 實接進 YuaNav 車機設定頁。
  4. **在 S25 Ultra 手機橫／直向執行車機 APK 出現裁切** → 實證重現並修復（`<640dp` 雙列頂列與單欄垂直堆疊、`<460dp` 短高度緊湊間距、`WindowInsets` 挖孔避讓），經 Robolectric 9 場景與 API 29 實機模擬器實拍確認零裁切，待 S25 Ultra 實機複測。
  5. **Tab S9 固定大字懸浮卡失敗** → 定位五大根因（非 FGS、缺 API 30+ `WindowContext`、靜默吞錯、無內建 Channel 10 監聽、未換算 dp/px），已徹底重構並於 API 29 實證渲染與安全清除，待 Tab S9（Android 17）實機複測。
  6. **希望預設導航模式收到 BLE 即自動執行、免重複選模式、抵達後自動返回待命** → 新增 `NavigationCoordinator` 集中狀態機完整實作，待實車雙模式驗收。
- **既有尚未於實機驗證項目（維持 `NOT TESTED`）**：YuaNav 即時 Channel 10 遙測畫面、手機離線後平板獨立導航、倉庫轉 Public 後之免 PAT 匿名更新、實體車機藍牙通話共存與 30 分鐘硬體效能。

---

## 3. P0-A：單 APK 合法接收引擎可行性與路線 A–E 實證（`01-receiver-and-licensing.md`）

上游核實對象：`https://github.com/andreknieriem/open-headunit`（`main` HEAD `dedd4b1eda79e0e7c4e0ef3797543f99c0b4e26`，`v4.2.2` / unreleased `4.2.3`，`AGPL-3.0`）。

| 路線 | 策略 | 結論 | 單 APK？ | 同屏？ | 關鍵證據 |
| :---: | :--- | :---: | :---: | :---: | :--- |
| **A** | YuaNav 內合法整合開源 AA 接收引擎 | **`BLOCKED`** | 目標 | 目標 | AA 發送端（`gearhead`）強制 mTLS 驗證接收端憑證鏈須由 **Google Automotive Link Root CA** 簽發。Google 未提供公開／開源接收端憑證或 SDK；Open Headunit 之 `res/raw/privkey` 實測為 `Google-Android-Reference` 參考私鑰，依合規紅線嚴禁複製、擷取、下載、匯入或代理。自簽憑證無法通過真實 `gearhead` mTLS。 |
| **B** | 同 APK 獨立模組／分進程接收服務 | **`BLOCKED`** | 目標 | 目標 | 分進程不改變 mTLS 憑證授權要求，且嚴禁夾帶或靜默安裝外部 Open Headunit APK 冒充單 APK。 |
| **C** | 上游公開正式 IPC 協作（**本版實作**） | **`PARTIAL`** | **否** | **部分**（多視窗並排） | 100% 合法零私鑰。利用 `ACTION_START_SELF_MODE` (`no_ui=true`) + `AapProjectionActivity`（`exported=true`, `resizeableActivity=true`, `FLAG_ACTIVITY_LAUNCH_ADJACENT`）與官方 `AutomationReceiver` 設定 IPC；另審查排除上游 `NetworkStreamOutput`（綁定 `0.0.0.0:5000` 暴露 LAN 且 `ID_INP2` 無觸控輸入）。 |
| **D** | Google Navigation SDK / AAOS GAS | **`BLOCKED`** | 商業授權 | 商業授權 | 屬付費／車廠商業合約授權，免費開源條件下不可啟用。 |
| **E** | 外部 Self-Mode / 分割畫面 / 原版 Maps 備援 | **`PASS`** | 否 | 分割／懸浮 | 穩定保留作為使用者主動選項與零依賴備援，絕不冒充單 APK 完成證據。 |

---

## 4. P0-B：地圖道路名稱放大（100/150/200%）與三層誠實分層（`02-navigation-readability.md`）

1. **Google 地圖獨立道路標籤放大（僅放大路名、不縮視野）**：**`BLOCKED`**（Android Auto 與原版 Google Maps 皆無公開第三方 API）。
2. **AA 協商邏輯 DPI 縮放（透過 Open Headunit `resolutionId` + `dpi-pixel-density` + `dpi-floor-override` 寫入 AAP `ServiceDiscoveryResponse`）**：**`PARTIAL`**（YuaNav 已實作精確規劃器與設定同步，待實體 Tab S9／車機同路線像素字高實拍）。
   - 核實上游 `AnnouncedDensityPolicy.kt`：可見畫布 $\text{canvasDp} = \lfloor \text{visiblePx} \times 160 / \text{densityDpi} \rfloor$；提高宣告 DPI 會同步等比放大**地圖路名與 AA 原生 UI**，同時縮小可見 dp 視野，變更後須重連 AA 生效。
   - **Google HUIG 橫向畫布下限 `748×450 dp`**：
     - **720p (`1280×720`)**：`100% = 160 dpi` (`1280×720 dp`)；**`150% = 240 dpi`**（`853×480 dp`，**合規不破 HUIG 下限，實機建議起點**）；**`200% = 320 dpi`**（`640×360 dp`，**須勾選 `dpi-floor-override=true`**）。
     - **1080p (`1920×1080`)**：`100% = 240 dpi`；**`150% = 360 dpi`**（不破 HUIG 下限）；**`200% = 480 dpi`**（須勾選 `dpi-floor-override=true`）。
     - 直向 `PORTRAIT_FLOOR`（`730 dp`）上游強制不可覆寫，避免 Maps 觸控失效。
3. **YuaNav 原生轉彎與路口面板**：擴充至 **`100% / 125% / 150% / 200%`**（`UiFontScaleOption.SUPER_LARGE`），搭配大型轉彎箭頭、特大距離、3 行繁中長路名防裁切與目前道路／ETA 強調（API 29 與 Robolectric 全數 **PASS**，但**絕不以原生面板取代地圖標籤目標**）。
4. **OCR 疊字方案**：明確不納入正式駕駛模式（延遲／誤判／遮擋風險）。

---

## 5. P0-C：Open Headunit 設定實接整合（`03-settings-and-lifecycle.md`）

透過 `OpenHeadunitSettingsContract`（`:backend-adapter`）與 `OpenHeadunitBridge`（`:headunit`）串接上游 `AutomationReceiver` 正式公開契約（嚴格 21 項白名單＋範圍校驗，零觸碰 Wi-Fi 熱點密碼／憑證／`navigation-update-share-packages`／`insecure-aa-rfcomm-listener`／`auto-kill-oem-apps`）：
- **免額外開關之即時控制**：`ACTION_QUERY_STATE`（查詢 `state/transport/reason/uptimeMs`）、`ACTION_SET_NIGHT_MODE`（`day/night/auto` 即時同步）、`ACTION_RESTART_AUDIO`、`ACTION_START_SELF_MODE` (`no_ui=true`)、`ACTION_DISCONNECT`。
- **外部組態同步（須使用者於 Open Headunit 開啟 *Allow external configuration*）**：`ACTION_GET_SETTINGS` 與 `ACTION_SET_SETTINGS`（`open-headunit-settings` v1 JSON，剖析回傳 `{ ok, imported, skipped, restartNeeded, error }`）。
- **已實接且具實質作用之設定項**：`resolutionId`（Auto/480p/720p/1080p/1440p）、`dpi-pixel-density`（100/150/200% 目標）、`dpi-floor-override`、`video-fit-mode`、`fullscreen-mode`、`hide-clock` / `hide-battery-level` / `hide-phone-signal`、`fps-limit`（30/60 FPS）、`video-codec`（核實上游真實字串 `"Auto"` / `"H.264"` / `"H.265"`）、`force-software-decoding`、`show-fps-counter`、`auto-start-self-mode`、`reopen-on-reconnection`、**`maps-audio-only`（僅導航語音，省略 `ID_AUD`/`ID_BTH` 保留車機藍牙通話與音樂）**、`enable-audio-sink`、`use-head-unit-microphone`、`static-audio-focus`、`use-aac-audio`、`night-mode`、`right-hand-drive`。
- **誠實 UI 降級**：偵測未安裝 Open Headunit 或外部組態未啟用時，設定頁自動停用寫入按鈕並清楚提示操作路徑，絕不呈現假套用成功。

---

## 6. P0-D / P0-E：預設導航模式、BLE 自動執行與安全抵達返回（`NavigationCoordinator`）

新增集中狀態機 `:navigation-core/NavigationCoordinator.kt`（[ADR-012](docs/research/adr/ADR-012-navigation-coordinator-and-ohu-ipc.md)）：
- **完整狀態集**：`IDLE → RECEIVED → RESOLVING → STARTING → NAVIGATING`（含獨立 `REROUTING`、`TEMPORARILY_DISCONNECTED`）`→ ARRIVED → RETURNING → IDLE`，外加獨立終止／異常態 `CANCELLED`、`ENDED_WITHOUT_CONFIRMED_ARRIVAL`、`ERROR`。
- **預設導航模式與自動化偏好（`YuaNavAppearanceStore` 持久化）**：
  - `defaultNavigationMode`：`AA_SELF_MODE` / `GOOGLE_MAPS_NATIVE` / `ASK_EACH_TIME`。
  - `autoStartOnBleReceive`（預設開）：手機分享原始 Google Maps 目的地後，車機依預設模式自動解析並啟動導航，不再重複彈出模式選擇視窗；以確定性 `messageId` + 單調遞增 `sessionGeneration` 冪等去重（重連／重試／重複 ACK 絕不啟動多次），嚴格區分「BLE 已接收 ACK」與「導航已啟動」。
  - `confirmReplaceWhileNavigating`（預設開，可關）；`fallbackToNativeMapsOnAaFailure`（預設關，不靜默切換未授權模式）；`aaLaunchPresentation`（預設並排分割 `SPLIT_SCREEN_ADJACENT`）。
- **安全優先抵達判斷（兩模式分別處理，嚴防誤判）**：
  - **AA 模式**：單純 `NAVIGATION_STOP` 一律轉為 `ENDED_WITHOUT_CONFIRMED_ARRIVAL`；`disconnected`/`link_lost` 轉為 `TEMPORARILY_DISCONNECTED`；`user_exit` 轉為 `CANCELLED`；**有途經點時絕不觸發最終抵達**。僅在處於 `NAVIGATING`、匹配當前 `sessionGeneration`、無中途站、且收到明確 `EVENT_DESTINATION` (`<= 50m`) 與顯式抵達文字（或在終點 `<= 50m` 後 15 秒內於連線正常下乾淨結束）才進入 `ARRIVED`。
  - **原版 Google Maps 模式**：誠實揭露公開 `google.navigation:` Intent 無官方完成回傳；強化 `GoogleMapsNotificationCompanionService`（過濾離線地圖等非導航通知、讀取 `EXTRA_TITLE_BIG`/`EXTRA_BIG_TEXT`、追蹤單一導航通知鍵），僅於明確終點抵達字樣（無途經點）並伴隨該導航通知消失時進入 `ARRIVED`。
  - **安全返回與 Android BAL 合規**：抵達後依使用者設定倒數（0/3/5/10 秒，預設 3 秒；倒數中若恢復導航或收到新目的地自動取消返回），**絕不 `force-stop` Google Maps 或 AA**（保護音樂與通話）；YuaNav 在前景時直接返回待命頁，若遭外部全螢幕與 Android 10–17 背景啟動限制（BAL）阻擋則發送含官方 `ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED` `PendingIntent` 之「已抵達 · 點此返回 YuaNav」通知（絕不濫用無障礙或偽造全螢幕意圖）。

---

## 7. P0-F / P1：響應式裁切修復與懸浮卡修復證據（`04-responsive-ui.md`）

- **響應式修復**：重構車機主畫面與設定頁支援 `<640dp` 雙列頂列／單欄垂直堆疊、`<460dp` 短高度緊湊間距、`WindowInsetsCompat`（`systemBars | displayCutout`）與 `200%` 大字；手機端保留 `alpha.3/alpha.4` 原版 UI 零破壞。
- **Tab S9 懸浮卡根因修復**：升級為 `foregroundServiceType="specialUse"` 前景服務、API 30+ `createDisplayContext` + `createWindowContext(TYPE_APPLICATION_OVERLAY)`、服務內自建 Channel 10 接收器、5 秒權限與 30 秒過期自動清除看門狗、dp/px 狀態列避讓、拖曳、內建「回 YuaNav」按鈕與真實錯誤回饋。
- **API 29 實機模擬器實測證據**：
  - **T02 原地升級**：`alpha.4 (v4)` → `pm install -r -g` `alpha.5 (v5)` 雙端 `Success`，`identity_id`（`YN-HU-8ff1e0da-47a9-4fed-83f7-8740e9123594`）與偏好設定 100% 保留。
  - **待機記憶體基準（僅代表 API 29 模擬器，不代表實車硬體）**：`TOTAL PSS = 54,737 KB (~53.5 MB)`、`WebViews: 0`、`Activities: 1`。
  - **T14 懸浮卡實測**：`dumpsys window windows` 實證 `Window #2 Window{7c83c1a u0 com.yuanav.headunit} appop=SYSTEM_ALERT_WINDOW` 活體渲染即時導航資訊，且 STOP/HIDE 後 `OVERLAY_CLEANLY_REMOVED`。
  - **7 張無 ANR 去敏截圖（全數 `meta_chunks=[]`，位於 `docs/research/alpha.5/screenshots/`）**：
    1. `alpha5_headunit_settings_1280x720.png`（`1280×720`：預設導航與抵達返回＋Open Headunit IPC 誠實停用狀態）
    2. `alpha5_headunit_1280x720_live_200pct_overlay.png`（`1280×720`：200% 即時 Channel 10＋右上角修復版懸浮卡實拍）
    3. `alpha5_headunit_800x480_small_200pct.png`（`800×480`：小車機 200% 壓力實拍；誠實註記 `65/35`+`200%` 下距離折兩行、建議改 `60/40` 或 `150%`）
    4. `alpha5_headunit_phone_portrait_idle_412x915.png`（`411dp` 手機直向待機：雙列頂列＋單欄卡片零裁切）
    5. `alpha5_headunit_phone_portrait_nav_200pct.png`（`411dp` 手機直向 200% 導航：垂直堆疊零裁切）
    6. `alpha5_headunit_phone_portrait_settings.png`（`411dp` 手機直向設定：單欄捲動零裁切）
    7. `alpha5_headunit_phone_landscape_915x412.png`（`2400×1080 @ 420dpi = 914×411 dp` S25 Ultra 橫向比例待機：全按鈕零裁切）

---

## 8. 完整驗收矩陣摘要（T01–T18，詳表見 `docs/TEST_REPORT.md`）

| ID | 狀態 | 真實 / 模擬區分與摘要 |
| :---: | :---: | :--- |
| **T01** | **PASS** | Host JVM + Robolectric：**64 / 64 PASS（18 測試套件）**，雙端 `lintVitalRelease` 與簽章建置 PASS |
| **T02** | **PASS** | API 29 模擬器 + `apksigner`：`alpha.4 → alpha.5` 同簽章原地覆蓋 `Success`，身分與設定 100% 保留 |
| **T03** | **PARTIAL / NOT TESTED** | 單元（`BleRadioRecoveryTest` 4/4、`PermanentPairingAndReconnectTest` 3/3）PASS；alpha.5 實機回歸待測 |
| **T04** | **BLOCKED** | 實源核實：單 APK 合法真實 AA 接收端受阻於 Google Automotive Link mTLS 憑證授權 |
| **T05** | **PARTIAL** | 路線 C `no_ui=true` + `FLAG_ACTIVITY_LAUNCH_ADJACENT` 並排協作實作完成；須外部 OHU，Tab S9 實機待測 |
| **T06** | **PARTIAL** | 獨立地圖路名放大 **`BLOCKED`**；AA 邏輯 DPI 100/150/200% 控制＋YuaNav 200% 原生面板完成；實機像素字高量測待測 |
| **T07** | **PARTIAL** | 單元＋API 29 實拍驗證 Channel 10 結構化欄位與過期清除；實體 Open Headunit 實車串流待測 |
| **T08** | **PARTIAL** | 21 項白名單設定 IPC 契約與停用狀態驗證 PASS；實體 Open Headunit 端對端生效待測 |
| **T09** | **PARTIAL** | `NavigationCoordinatorTest` (5/5) 驗證 AA 預設模式自動啟動與冪等；實機 BLE→AA 待測 |
| **T10** | **PARTIAL** | `NavigationCoordinatorTest` 驗證原版 Maps 預設模式、替換確認與備援開關；實機待測 |
| **T11** | **PARTIAL** | 單元驗證 AA 終點抵達倒數與 STOP／斷線／偏航／途經點零誤判；實車道路抵達待測 |
| **T12** | **PARTIAL** | 通知過濾強化與 BAL 備援通知實作完成；Android 17 Tab S9 背景返回行為待實機測 |
| **T13** | **PASS** | Robolectric 9 場景＋API 29 7 張無 ANR 截圖零裁切；實體 S25 Ultra 挖孔複測列清單 |
| **T14** | **PASS (API 29) / NOT TESTED (Tab S9)** | API 29 實證懸浮視窗渲染即時資料並於 STOP/HIDE 乾淨清除；Tab S9 (Android 17) 待實機複測 |
| **T15** | **NOT TESTED** | 未接實體車機與通話設備（已實接 `maps-audio-only` 與零音訊 BLE 設計） |
| **T16** | **PARTIAL** | API 29 相容與零 Root／零手機投影 PASS；實體車機冷開機／AA 16.4+ Headunit Server 待實機測 |
| **T17** | **NOT TESTED** | 僅有 API 29 模擬器待機 `54.7 MB PSS / 0 WebView` 基準；30 分鐘實體車機硬體效能保留待測 |
| **T18** | **PARTIAL (HOLD PRIVATE)** | 安全重稽核 0 秘密外洩；倉庫因舊歷史 4 行路徑待 A/B 決策維持 `PRIVATE`（匿名 API 實測 `HTTP 404`） |

---

## 9. 公開前安全閘門與匿名更新狀態（`05-public-release-audit.md`）

- **掃描結果**：工作樹 204 檔 **0 筆秘密／私鑰／路徑**、全部 12 支已發布 APK（`alpha.1`–`alpha.5`）**0 筆問題**（零 `privkey`、零 `signing.properties`、零 `play-services-nearby`、零 FFmpeg）、7 張新截圖 `meta_chunks=[]`、GitHub Collaborators 僅擁有者本人、Deploy Keys / Webhooks / Actions / Issues / LFS 皆為 `0`。
- **唯一阻塞項（維持 `PRIVATE` 待使用者明確 A/B 決策）**：僅舊 commit `c239e67` 與 `5b066fc`（`alpha.1/alpha.2` 時期）之 3 個歷史 blob 含 4 行不含密碼之 Linux 家目錄路徑字樣（`HEAD` 已全部去敏）。請使用者明確拍板：
  - **選項 A（建議）**：接受該 4 行無密碼歷史路徑字樣，直接切換 `hmy0901/YuaNav` 為 **Public**（零歷史改寫），立即啟用免 PAT 匿名自動更新。
  - **選項 B**：明確授權以 `git filter-repo` 僅清理該 4 行路徑、重寫舊 commit 並強制推送後再切換 Public。

---

## 10. 短版實機驗收清單（S25 Ultra + Tab S9，另列實體 Android 10 車機專項）

> 道路實測僅由乘客操作或安全停車執行；**Tab S9（Android 17）不可替代實體 Android 10 副廠車機驗收。**

### A. S25 Ultra + Tab S9 必測 10 項
1. **直接覆蓋與配對保留**：直接安裝 `alpha.5` 雙端 APK 覆蓋 `alpha.4`，確認免重配 SAS、設定與手機端 UI 完好。
2. **單 APK 狀態核對**：確認停用／未裝 Open Headunit 時設定頁誠實禁用並引導；切「原版 Google Maps」時免裝 Open Headunit 可自動導航。
3. **同屏地圖與大字面板**：Open Headunit 開啟「Share navigation with apps → YuaNav」與「Allow external configuration」→ 選「AA Self-Mode（並排分割）」確認 AA Google Maps 與 YuaNav 200% 面板並排可觸控；另測修復版「大字懸浮卡」在 Tab S9 是否正常顯示與結束清除。
4. **100 / 150 / 200% 地圖字體實測**：於 YuaNav 設定依序套用 720p `160 / 240 / 320 dpi`（200% 勾選突破 HUIG 上限），重連 AA 後於同一條路各拍 1 張對照路名字高與觸控。
5. **Open Headunit 常用設定生效**：驗證 `maps-audio-only`、30/60 FPS、H.264/H.265、日夜模式即時同步與右駕實際寫入並重連保留。
6. **預設 AA 模式自動啟動與抵達返回**：S25 Ultra 分享短程目的地 → 確認 Tab S9 免選模式自動開導航、停紅燈／STOP 不誤判抵達、真正抵達後 3 秒自動回待命，且下一筆分享正常。
7. **預設原版 Maps 模式自動啟動與抵達返回**：授權通知存取 → 分享目的地自動開啟原版 Maps → 觀察抵達辨識及 Android 17 BAL 下直接返回或通知安全返回（絕不殺 Maps）。
8. **S25 Ultra 手機直／橫向跑 Headunit APK**：確認零裁切；若特定系統字級仍有裁切請附 1 張截圖與顯示設定。
9. **手機離線、冷開機與通話共存**：開導航後手機飛航 3 分鐘確認平板續航；驗證藍牙音樂／通話共存與重開機後配對／設定保留。
10. **免 PAT 匿名更新（轉 Public 後）**：清除舊 PAT 不填 Token 點檢查更新，確認 `ALPHA` 頻道正確辨識 `v0.1.0-alpha.5`。

### B. 實體 Android 10 副廠車機專項要求（不可用 Tab S9 替代）
- **HU-01**：查核實機真實 GMS / AA / WebView Chromium 版本 / 硬體 `MediaCodec`（勿假設 ZLink/TLink 為 AA 發送端）。
- **HU-02**：實測 `800×480` / `1024×600` 單視窗車機觸控與修復版懸浮卡是否不遮擋倒車顯影或狀態列。
- **HU-03**：實測副廠獨立 MCU 原車藍牙通話（HFP）／音樂（A2DP/AVRCP）與 YuaNav BLE + `maps-audio-only` 共存。
- **HU-04**：實測汽車 ACC 熄火斷電冷開機後 BLE 待命恢復與 Android 10 (AA 16.4+) Headunit Server 流程。
- **HU-05**：實測 30 分鐘實車硬體 GPU FPS、掉幀、CPU、PSS 與溫度。

---

## 11. 尚未完成與下一步建議

1. **待使用者拍板**：(a) 倉庫轉 Public 採 **選項 A** 或 **選項 B**；(b) 是否維持「Open Headunit 合法外部協作路線 C」為主線，或未來評估申請付費商業版 Google Navigation SDK（路線 D）以達成真正的單 APK 內嵌地圖。
2. **下版（`alpha.6`）聚焦**：承接本次 Tab S9 + S25 Ultra 實機驗收數據（特別是 100/150/200% AA DPI 實拍字高、Android 17 懸浮卡與 BAL 返回表現、Open Headunit IPC 實測回覆）進行針對性微調，並完成倉庫公開後之實機免 PAT 更新端對端驗證。
