# Changelog

All notable changes to YuaNav will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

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

### Known Limitations (Honest Disclosure)
- 無法在無 Android Auto 下單獨啟動 Google Maps 車用投影 UI（`BLOCKED`）。
- Route D 須使用者另行於車機安裝官方 GMS + Maps + AA 與開源 Open Headunit；Android 10 (AA 16.4+) 與 AA 17.4+ 冷開機後須手動於 AA 開發人員設定重新啟動 Headunit Server (`127.0.0.1:5277`)。
- Open Headunit 目前 `NAVIGATION_UPDATE` 尚未廣播「下下轉向」與「車道引導」，YuaNav 誠實隱藏／標示未知。
- 實體裝置（S25 Ultra、Tab S9、實體 Android 10 車機）之實機多輪測試、音訊共存與 30 分鐘硬體 GPU 效能維持 `NOT TESTED` 待使用者實機驗收。

---

## [0.1.0-alpha.3] - 2026-12-27 (Private Prerelease — 藍牙開關自動重連修復、雙端原生 Material 3 UI 重製、獨立四語系與大字體；App 內建真實 Google 導航受系統與網頁限制仍未完成)

### Fixed (P0-D: 修復 S25 Ultra + Tab S9 藍牙開關後重連失敗)
- **藍牙 Radio OFF/ON 復原狀態機與 Generation Token（ADR-009）**：
  - 定位三大根因：(1) 車機端未監聽 `BluetoothAdapter.ACTION_STATE_CHANGED`，藍牙重開後殘留失效之 `BluetoothGattServer`／`Advertiser`；(2) 手機端缺乏 Generation Token 隔離，舊連線延遲回呼污染新連線且優先連線已輪換舊 RPA MAC；(3) Android 10–17 / Samsung `STATE_ON` 後 HAL 熱身競態與 `addService()` 未等 `onServiceAdded()` 即廣播。
  - 新增 `BluetoothRadioLifecycleMonitor`（API 33+ `RECEIVER_NOT_EXPORTED`，API 29–32 相容系統廣播註冊）與純狀態機 `BleRadioRecoveryController`（有界指數退避 `[300, 650, 1300, 2500, 4000] ms`）。
  - 長期信任（`AndroidKeystorePeerStore`）與短期 GATT 會話徹底分離：藍牙關閉時只清理執行期連線與重組緩衝區，重開後靜默執行 Wire v2 `SESSION_AUTH` 衍生全新前向保密會話金鑰（0 SAS），並自動續傳未過期且未取消之待傳佇列。
  - 新增 `BleRadioRecoveryTest`（4 項故障注入測試驗證 5 輪藍牙開關、舊世代回呼隔離、HAL 熱身重試與缺權限停止）。

### Added (P0-A / P0-B / P0-C / P0-E / P1)
- **P0-E 兩端原生 Material 3 UI 全面重製（`:ui-core`，ADR-010）**：
  - 建立共享 Material 3 設計 Token（淺色乾淨中性、低眩光深色夜間駕駛主題、統一藍色 Accent、向量圖示、>=48dp/54dp 觸控目標）。
  - 手機端重製為品牌頁首 + 預設車機英雄卡 + 真實藍牙狀態膠囊 + 裝置管理 + 輕量分享卡 + 獨立分組設定頁（`MobileSettingsActivity`）。
  - 車機端重製為極簡頂部控制列 + 乾淨雙欄待機儀表板（零假地圖）+ 可調比例橫向工作區（`65/35`、`60/40`、`70/30`、全螢幕）+ 大字導航優先卡片 + 獨立設定頁（`HeadunitSettingsActivity`）。
- **P1 兩端獨立四語系、主題、字體與版面設定**：
  - 支援「跟隨系統 / 繁體中文（台灣）/ 简体中文 / English」，採 `AppCompatDelegate.setApplicationLocales` + `AppLocalesMetadataHolderService` (`autoStoreLocales=true`) 與 Service 本地化 Context，於 Android 10 (API 29) 實機模擬器實測通過且切換不破壞配對、待傳佇列與導航狀態。
  - 獨立字級調整（標準 100% / 大 125% / 特大 150%）、日夜主題與一鍵恢復預設設定。
- **P0-A / P0-B / P0-C 本地 Google Maps 嵌入探針、同畫面輔助與隔離式網頁預覽（`:navigation-web`，ADR-008）**：
  - 新增非特權本地嵌入實測探針 `LocalMapsEmbeddingProbe`（Android 10 實測確認 A2 `VirtualDisplay` 封鎖跨 UID 第三方 Activity：`isActivityStartAllowedOnDisplay => false`）。
  - 新增合法免費之**同畫面導航輔助**：A3 分割畫面並排啟動原版 Maps（`FLAG_ACTIVITY_LAUNCH_ADJACENT`）與 A4 使用者授權大字懸浮輔助卡片（`LargeFontNavigationOverlayService`，100%/125%/150%，45 秒過期清除）。
  - 新增隔離式 `GoogleMapsWebHostView` 選用實驗模式（嚴格官方 HTTPS 網域白名單含台灣 `www.google.com.tw/maps*`、TLS fail-closed、零 JS bridge、外部 `intent://` 跳轉偵測、HTML `textZoom` 100%/125%/150% 與桌面版切換），明確標示為「網頁預覽（非即時逐向導航）」。
- **保留持久正式簽章與 Private 更新器**：
  - `versionCode` 升至 `3`（`0.1.0-alpha.3`），沿用原 `E6:D5:86:...` Release Keystore，經 Android 10 模擬器實測可直接原地覆蓋 `alpha.2` 正式版無須卸載。

### Known Limitations (Honest Disclosure)
- **App 內建真實 Google 導航仍未完成（BLOCKED）**：非特權 App 於 Android 10+ 無法跨 UID 嵌入原版 Google Maps Activity；Google Maps 網頁版於 WebView 中不支援原生 GPS 語音逐向導航（且未更新之 Android 10 出廠 Chromium 74 WebView 不相容新版 Maps JS）。
- Google 地圖 WebGL 道路標籤與原版 Maps App 內路名無法由第三方 App 獨立放大（已於 UI 誠實說明，僅 YuaNav 原生面板／懸浮卡片與網頁 HTML UI 支援 100%/125%/150% 放大）。
- 實體 S25 Ultra + Tab S9 藍牙開關多輪實測與實體 Android 10 車機硬體 GPU／MCU 測試仍保留待實機驗收。

---

## [0.1.0-alpha.2] - 2026-12-27 (Private Prerelease)
- Wire Protocol v2 永久應用層身分與首次配對後靜默重連、分享後自動傳送與待傳佇列、持久 Release Keystore 與共享 `:updater` 模組、P0-C Google Navigation SDK 授權研究。

## [0.1.0-alpha.1] - 2026-12-26 (Initial PoC Private Prerelease)
- 初版 11 模組專案、P0 授權與架構研究（ADR-001~004）、Wire Protocol v1、BLE/LAN、安全連結解析、`route-filter` 拓撲過濾、`YuaNavMapView` 硬體加速 Canvas 渲染器與開發簽章 APK。
