# Changelog

All notable changes to YuaNav will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0-alpha.5] - 2026-12-28 (Prerelease — 合法單 APK 授權閘門實證 BLOCKED、Open Headunit 官方設定 IPC 實接、預設模式與自動抵達返回狀態機、手機/平板/車機響應式防裁切與大字懸浮卡根因修復)

### Research & Architecture (P0)
- **P0-A 單 APK 合法接收引擎與上游 IPC 閘門（[01-receiver-and-licensing.md](docs/research/alpha.5/01-receiver-and-licensing.md)、[ADR-012](docs/research/adr/ADR-012-navigation-coordinator-and-ohu-ipc.md)）**：
  - 核實 `andreknieriem/open-headunit`（`dedd4b1eda79`, `v4.2.2`/unreleased `4.2.3`, `AGPL-3.0`）與 Google Automotive Link mTLS 協定：單 APK 內建合法真實 Android Auto 接收引擎（路線 A/B，T04）因無公開可授權接收端憑證而誠實標記 **`BLOCKED`**；嚴守合規紅線，零複製／匯入／代理 `res/raw/privkey` 亦不打包或靜默安裝第三方 APK。
  - 審查並排除 `NetworkStreamOutput`（綁定 `0.0.0.0:5000` 暴露至 LAN 且 `ID_INP2` 無觸控輸入），改採合規最高階 **路線 C**：`ACTION_START_SELF_MODE` (`no_ui=true`) + `AapProjectionActivity` (`FLAG_ACTIVITY_LAUNCH_ADJACENT` 並排分割) + 官方 `AutomationReceiver` 設定 IPC。
- **P0-B 地圖道路名稱放大 100/150/200% 研究（[02-navigation-readability.md](docs/research/alpha.5/02-navigation-readability.md)）**：
  - 誠實區分四層：(1) 獨立僅放大 Google 地圖道路標籤為平台未開放（`BLOCKED`）；(2) 透過 Open Headunit AAP `resolutionId` + `dpi-pixel-density` + `dpi-floor-override` 實接 100/150/200% 整體邏輯 DPI 縮放（明示會同步放大 AA UI 並縮小可見 dp 視野、變更須重連，並計算 HUIG `748×450 dp` 下限）；(3) YuaNav 原生面板擴充至 **`100% / 125% / 150% / 200%`**；(4) 不採 OCR 重繪原版地圖。
- **P0-C/D/E 設定盤點與全自動導航生命週期（[03-settings-and-lifecycle.md](docs/research/alpha.5/03-settings-and-lifecycle.md)）**：完成 21 項上游安全駕駛設定鍵核實與 `NavigationCoordinator` 雙模式安全抵達／返回架構。

### Added & Changed
- **Open Headunit 官方設定實接（`:backend-adapter` + `:headunit`）**：
  - 新增 `OpenHeadunitSettingsContract`（嚴格白名單 21 項安全設定鍵、上游真實編碼字串 `"Auto"`/`"H.264"`/`"H.265"`、100/150/200% DPI 規劃器與 JSON 編解碼），擴充 `OpenHeadunitBridge` 支援 `ACTION_QUERY_STATE`、`ACTION_GET_SETTINGS`、`ACTION_SET_SETTINGS`、`ACTION_SET_NIGHT_MODE`、`ACTION_RESTART_AUDIO`、`no_ui=true` 與 `FLAG_ACTIVITY_LAUNCH_ADJACENT` 並排投影。
  - 於 `HeadunitSettingsActivity` 新增「Open Headunit 連線與顯示設定」分組：支援一鍵讀取即時狀態與設定、調整 AA 縮放目標（100/150/200%）、解析度、HUIG 覆寫、30/60 FPS、編碼、強制軟解、僅導航語音（`maps-audio-only`）、日夜模式即時同步與右駕切換；未安裝或未開啟外部組態時自動停用並提供明確操作提示。
- **預設導航模式與全自動導航生命週期（`:navigation-core` + `:ui-core` + `:headunit`）**：
  - 新增 `NavigationCoordinator` 集中狀態機（`IDLE / RECEIVED / RESOLVING / STARTING / NAVIGATING / REROUTING / TEMPORARILY_DISCONNECTED / ARRIVED / RETURNING / CANCELLED / ENDED_WITHOUT_CONFIRMED_ARRIVAL / ERROR`）、`(messageId, sessionGeneration)` 冪等去重環與導航中更換目的地確認流程。
  - 雙模式分別實作安全抵達判斷：AA 模式要求 `EVENT_DESTINATION` (`<= 50m`) 與終點確認（絕不將單純 STOP／斷線／偏航／途經點誤判為抵達）；原版 Google Maps 模式強化 `GoogleMapsNotificationCompanionService`（過濾非導航通知、追蹤單一導航通知鍵、讀完整 `EXTRA_BIG_TEXT`）。
  - 支援抵達倒數自動回待命（0/3/5/10 秒，預設 3 秒；倒數期間恢復導航或收到新目的地自動取消），絕不 `force-stop` Maps 或 AA；遭 Android 10–17 背景啟動限制 BAL 阻擋時發送含 `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` 之合規「返回 YuaNav」通知。
- **響應式多尺寸車機版面修復（P0-F，保留 alpha.4 美感與手機端 UI）**：
  - 重構 `activity_headunit_main.xml` 與 `activity_headunit_settings.xml` 並於 `HeadunitMainActivity` / `HeadunitSettingsActivity` 加入動態寬高斷點（`<640dp` 雙列頂列 + 單欄直向待機／設定 + 垂直堆疊導航區、`<460dp` 短高度緊湊間距）與 `WindowInsetsCompat`（`systemBars | displayCutout`）避讓。
  - 擴充 `UiFontScaleOption.SUPER_LARGE`（`200%`），於 Robolectric 9 場景（800×480、1024×600、1280×720、1280×800、1920×720、1920×1080、S25 Ultra 橫/直向）與 API 29 實機模擬器驗證零裁切。手機端完整保留 `alpha.3/alpha.4` 好評介面。
- **大字懸浮卡根因修復（P1：`LargeFontNavigationOverlayService`）**：
  - 修正 Tab S9 失敗根因：升級為 `foregroundServiceType="specialUse"` 前景服務、API 30+ 改用 `createDisplayContext` + `createWindowContext(TYPE_APPLICATION_OVERLAY)`、服務內自建獨立 Channel 10 監聽、5 秒權限與過期自動清除看門狗、dp/px 換算與狀態列避讓、拖曳定位、內建「返回 YuaNav」按鈕、200% 字級與真實錯誤狀態回饋。
- **簽章與測試升級（`versionCode=5`）**：
  - 全 14 模組自動化測試由 52 項擴充至 **64 / 64 PASS（18 測試套件）**，雙端 `lintVitalRelease` 通過，沿用正式 RSA-4096 簽章憑證（`E6:D5:86:...`）並通過 API 29 `alpha.4 → alpha.5` 原地升級驗證。
  - 公開前安全閘門重稽核確認 `HEAD` 與全部 12 支 APK **0 筆秘密／私鑰／路徑外洩**；倉庫維持 `PRIVATE` 待使用者對舊歷史 4 行路徑明確拍板 A/B 決策。

### Known Limitations (Honest Disclosure)
- **T04 單 APK 真實 AA 接收引擎維持 `BLOCKED`**（受限於 Google Automotive Link mTLS 憑證授權）。
- **T06 地圖道路名稱獨立放大為 `BLOCKED`、AA 整體邏輯 DPI 縮放為 `PARTIAL`**（需於實體 Tab S9／車機在同路線實測 100/150/200% 像素字高對照）。
- **T11 / T12 / T15 / T17 實體道路抵達、Android 17 Tab S9 背景返回、藍牙通話共存與 30 分鐘實體車機效能**因本機無實體硬體接入，誠實保留 `NOT TESTED` 列入短版實機清單。
- **T18 公開匿名線上更新**因倉庫尚未獲明確 A/B 授權切換 Public，線上實測為 `HTTP 404`（維持 `PARTIAL / HOLD PRIVATE`）。

---

## [0.1.0-alpha.4] - 2026-12-27 (Prerelease — 路線 A–F 實證、Route D 本機 AA Self-Mode 外部橋接、車機橫向座艙 UI 重製與公開免 PAT 更新器；無 AA 獨立啟動 Maps 車用 UI 實證為 BLOCKED)

### Research & Architecture (P0)
- **Google Maps 車用 UI 依賴與路線 A–F 實證（[01-aa-ui-dependencies.md](docs/research/alpha.4/01-aa-ui-dependencies.md)、[02-open-source-and-poc.md](docs/research/alpha.4/02-open-source-and-poc.md)、[ADR-011](docs/research/adr/ADR-011-route-d-aa-self-mode-bridge-and-public-updater.md)）**：
  - 於官方 Android 10 (API 29) Google APIs 模擬器實證：`com.google.android.apps.maps` 未實作 `androidx.car.app.CarAppService`（`No services found`），其車用投影介面封裝於專有 `GmmCarProjectionService`（需 GMS Car / Gearhead Binder；外部呼叫無視窗並逾時回收）。**路線 A（無 AA 獨立啟動 Maps 車用 UI）與路線 B（對 Maps 建置最小 `CarAppService` Host）均確認 `BLOCKED`**。
  - 完整複製並於本機無修改建置 `andreknieriem/open-headunit`（`dedd4b1eda79`, `AGPL-3.0`, `v4.2.2`），核實其內含 `Google-Android-Reference` TLS 私鑰（`res/raw/privkey`）與 `play-services-nearby`，因此**路線 C（將 AAP 接收端直接內嵌 YuaNav）確認因合規與協定限制 `BLOCKED`**，**路線 E（AAOS GAS）確認 `BLOCKED`**。
  - **採行 Route D 外部協作橋接**：零 Google 私鑰、零專有二進位，透過 Open Headunit 公開 `AutomationReceiver`（僅 `127.0.0.1` loopback）與使用者勾選之 `NAVIGATION_UPDATE` 廣播讀取真實 AA Channel 10 (`ID_NAV`) 結構化導航事件，誠實標示為「本機 AA Self-Mode 備案」，並保留 Route F1 分割畫面與原版 Maps 跳轉備援。

### Added & Changed
- **Route D 環境能力偵測與 AA Channel 10 結構化遙測橋接（`:backend-adapter` + `:headunit`）**：
  - 新增 `HeadunitEnvironmentPolicy`、`HeadunitEnvironmentInspector`、`OpenHeadunitNavContract`、`OpenHeadunitBridge` 與 `DataMode.ANDROID_AUTO_SELF_MODE_BRIDGE`。
  - 支援 API 29 AOSP（無 GMS）／有 GMS 無 AA／有 GMS+AA 無接收端／完整 Route D 四層自動診斷、Android 10 (AA 16.4+) 與 AA 17.4+ 手動 `127.0.0.1:5277` Headunit Server 路徑判定、Chromium < 100 WebView 警告與硬體 `MediaCodec` 過濾。
  - 僅呈現真實結構化欄位（下一轉向與距離、目標道路、**目前道路**、目的地、圓環出口、剩餘時間／距離與 **ETA**）；缺漏欄位（下下轉向、車道引導）保持 `null`（絕不偽造），收到 STOP 或逾時 30 秒立即清除。
- **車機端橫向座艙 UI 全面重製（保留手機端 alpha.3 UI）**：
  - 以低眩光深色座艙配色（`#0B1016` / `#131B24`）、54dp 精簡頂列、雙區待機儀表板（即時呈現 GMS/Maps/AA/OHU 環境矩陣）、2×2 大觸控啟動磚與「無有效遙測時呈現平靜等待卡、有真實事件時呈現高對比大字導航卡」重構車機端；支援 100/125/150% 大字、65/35・60/40・70/30・100% 版面與四語系獨立切換。
  - 修復 alpha.3 備援大字懸浮卡（`LargeFontNavigationOverlayService`）未套用 Material3 主題與背景執行緒更新 View 缺陷，並串接 AA Channel 10 遙測。
- **公開倉庫免 PAT 匿名自動更新（`:updater`）**：
  - 預設匿名 HTTPS 查詢 `/repos/hmy0901/YuaNav/releases?per_page=20`（絕不使用會忽略 prerelease 的 `/releases/latest`），明確支援 **`ALPHA` / `BETA` / `STABLE`** 頻道、`browser_download_url` 公開下載、嚴格 GitHub 網域白名單、跨網域零 Auth 外洩、單次退避重試與離線／限流回報；倉庫維持 Private 期間亦保留選用加密 PAT 備援與本機一鍵安全清除（不撤銷遠端 Token）。
  - 保留正式簽章憑證（`E6:D5:86:...`，`versionCode=4`）與完整 SHA-256 + 套件 + `versionCode` + 簽章驗證，直接原地覆蓋升級 `alpha.3` 正式版。
- **公開前完整安全與授權閘門稽核（[04-public-release-security.md](docs/research/alpha.4/04-public-release-security.md)）**：
  - 全 refs/blobs/tags/Release/10 支 APK/PNG 中繼資料掃描確認 **0 筆秘密／金鑰／Token 外洩**，並將 `HEAD` 兩份歷史文件之本機家目錄路徑去敏為 `~/`；因舊 commit `c239e67`/`5b066fc` 歷史仍留存 4 處路徑文字，依不擅自改寫歷史與公開不可逆原則，暫維持 `PRIVATE` 待使用者一鍵拍板。

---

## [0.1.0-alpha.3] - 2026-12-27 (Private Prerelease — 藍牙開關自動重連修復、雙端原生 Material 3 UI 重製、獨立四語系與大字體；App 內建真實 Google 導航受系統與網頁限制仍未完成)
- 藍牙 Radio OFF/ON 復原狀態機與 Generation Token（ADR-009）、雙端原生 Material 3 UI 重製（`:ui-core`, ADR-010）、四語系獨立切換與大字體、A3 分割畫面與 A4 大字懸浮輔助卡片、隔離式 Google Maps 網頁預覽（`:navigation-web`, ADR-008）、正式簽章原地升級（`versionCode=3`）。

## [0.1.0-alpha.2] - 2026-12-27 (Private Prerelease)
- Wire Protocol v2 永久應用層身分與首次配對後靜默重連、分享後自動傳送與待傳佇列、持久 Release Keystore 與共享 `:updater` 模組、P0-C Google Navigation SDK 授權研究。

## [0.1.0-alpha.1] - 2026-12-26 (Initial PoC Private Prerelease)
- 初版 11 模組專案、P0 授權與架構研究（ADR-001~004）、Wire Protocol v1、BLE/LAN、安全連結解析、`route-filter` 拓撲過濾、`YuaNavMapView` 硬體加速 Canvas 渲染器與開發簽章 APK。
