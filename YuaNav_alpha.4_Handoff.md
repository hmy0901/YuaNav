# YuaNav `v0.1.0-alpha.4` 獨立交接與技術決策報告（Handoff Report）

> **用途**：本檔案為完全自包含之交接文件，可直接交付 ChatGPT 或其他協作者進行下一輪決策，**無須存取任何本機私有路徑**。
> **發布日期**：2026-12-27
> **版本／標籤**：`v0.1.0-alpha.4`（`versionCode=4`，Prerelease）
> **基準 Commit**：`f1aac99f0d5425624bb8b10ca201e8564898ee01`（`v0.1.0-alpha.3`）
> **GitHub Release URL**：`https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.4`
> **當前倉庫狀態**：`PRIVATE`（公開前掃描確認 **0 筆秘密／金鑰／Token 外洩**，僅因舊歷史 commit `c239e67`/`5b066fc` 殘留 4 處開發機家目錄路徑文字，依不擅自改寫歷史原則暫維持 Private，待使用者一鍵拍板選項 A 或 B）
> **授權**：自有程式碼維持 **`AGPL-3.0-only`**；零專有 Google SDK 二進位、零 Google 私鑰、零專有 APK 夾帶。

---

## 1. 一句話核心結論（誠實、不粉飾）

1. **無 Android Auto 獨立啟動 Google Maps 車用 UI（核心研究目標）**：**`NO / BLOCKED`**。
   - 經官方 Android 10 (API 29) Google APIs 模擬器實機 manifest 與動態探針證實：`com.google.android.apps.maps` **未實作**公開 `androidx.car.app.CarAppService`（`No services found`），且不開放跨 App Activity Embedding；其真正車用投影介面封裝於專有 Service **`GmmCarProjectionService`** 與 **`CarNavigationProviderService`**，必須由 GMS Car / Android Auto (`gearhead`) 綁定注入虛擬顯示，外部啟動無視窗並逾時回收。
2. **本版可合法取得真正 Google Maps AA 車用介面且不依賴手機投影之唯一可行方案**：**Route D — 本機 Android Auto Self-Mode 外部協作橋接**（使用者於車機另裝官方 GMS + Maps + AA 與開源 `andreknieriem/open-headunit`，YuaNav 零私鑰、僅以公開 `127.0.0.1` loopback Intent 與使用者授權之 `NAVIGATION_UPDATE` 廣播讀取真實 AA Channel 10 結構化導航欄位），並完整保留 **Route F1（分割畫面 + 原版 Maps 跳轉）** 穩定免費備援。
3. **本版全部工程交付均已實測通過**：
   - 車機端橫向座艙 UI 全面重製（低眩光夜間配色、雙區待機環境矩陣、平靜等待卡 / 150% 大字即時 Channel 10 導航卡）；手機端完整保留好評之 `alpha.3` UI。
   - `:updater` 升級支援**公開免 PAT 匿名自動更新**（`/releases?per_page=20`、`ALPHA`/`BETA`/`STABLE` 選頻、`browser_download_url`、SHA-256 + 套件 + `versionCode` + 正式簽章校驗 + 舊 PAT 一鍵安全清除）。
   - 全 14 模組 **52 / 52 自動化測試通過（16 套件 0 失敗）**、雙端 `lintVitalRelease` 通過、正式簽章延續 `E6:D5:86:...`、Android 10 模擬器實測 **`alpha.3 (v3) → alpha.4 (v4)` 原地升級 `Success`（保留身分與偏好）**。

---

## 2. 路線 A–F 完整實證比較矩陣

### 2.1 研究基準與實測環境
- **Android 10 (API 29) Google APIs 實機模擬器**（`google/sdk_gphone_x86_64:10/QSR1.211112.011/13135432`）：內建 `com.google.android.apps.maps 10.16.7`（`versionCode=1016701040`）、`com.google.android.projection.gearhead 4.3.591848-release`、`com.google.android.gms`、`com.google.android.webview 74.0.3729.185`。
- **Open Headunit 實源核實與無修改建置**：`https://github.com/andreknieriem/open-headunit`（HEAD `dedd4b1eda79e0e7c4e0ef3797543f99c0b4e26`, 2026-12-25, `AGPL-3.0`, `v4.2.2`）於倉外以 JDK 17 + CMake 3.22.1 + NDK 29.0.14206865 成功編譯未修改版 `com.andrerinas.headunitrevived_4.2.2_debug.apk`（34 MB）。
- **Android SDK DHU 2.0**：安裝官方 `extras;google;auto` 並核實 `config/*.ini`（僅桌機開發測試工具，非車機部署 Host）。

### 2.2 路線 A–F 實測 verdict 表

| 路線 | 方案說明 | 結論 | 真正取得 Maps AA 車用 UI？ | 最小依賴與實證關鍵證據 | 費用 / 合規風險 |
| :---: | :--- | :---: | :---: | :--- | :--- |
| **A** | 無 AA 發送/接收端，直接啟動 Google Maps 公開車用入口（Vanagon / `UiModeManager` / `GmmCarProjectionService`） | **`BLOCKED`** | 否 | `Maps.apk` 無公開獨立車用 Activity；`am start` Vanagon `CATEGORY_NAVIGATION` 僅進普通 Maps；`am startservice` 呼叫 `GmmCarProjectionService` / `CarNavigationProviderService` 無視窗且 `ActivityManager: Timeout executing service` 後遭閒置回收。 | 免費／受 Google 專有 Binder 封鎖 |
| **B** | 最小合法 `androidx.car.app` Host + Surface | **`BLOCKED`**（對 Google Maps） | 否 | `cmd package query-services -a androidx.car.app.CarAppService` → `No services found`；`Maps.apk` manifest `CarAppService=False`。第三方 Car App 另受 `HostValidator` 簽章白名單限制。 | 免費／Maps 不採用此 API |
| **C** | 在 YuaNav 內部拆分 Open Headunit 最小 AAP 通道（嘗試省略 AA 桌面） | **`BLOCKED`**（合規 + 協定雙阻塞） | 無法剝除主 AA 桌面 | `open-headunit` 之 `res/raw/cert` + `privkey` 實測為 `O=Google-Android-Reference` / `O=Google Automotive Link`（2014–2044）mTLS 私鑰，且含專有 `play-services-nearby:19.3.0`。將 Google 參考私鑰搬入 YuaNav 公開倉違反合規紅線；且 AAP 主畫面 `ID_VID` 無法省略 AA 桌面框。 | **高合規風險（禁止夾帶 Google 私鑰）** |
| **D** | **本機 AA Self-Mode / Loopback（外部合法 Open Headunit 協作橋接，誠實標示非獨立車用 UI）** | **`PARTIAL`（本版實作）** | **是（透過本機 AA 迴路，非免 AA 獨立介面）** | 需車機本機安裝 **GMS + Google Maps + Android Auto + 使用者另裝 Open Headunit**。無須手機投影，手機離線/關機可獨立導航；Open Headunit 支援停用 `ID_BTH`/`ID_AUD`/`ID_AU1` 避免搶佔車機藍牙／音樂，並透過公開 `AutomationReceiver` (`127.0.0.1`) 與 `NAVIGATION_UPDATE` 廣播提供真實 AA Channel 10 結構化導航欄位。**重要限制**：AA `DeveloperHeadUnitNetworkService` 為 `exported=false`，Android 10 (AA 16.4+) 與全版本 AA 17.4+ 冷開機後須使用者手動於 AA 開發人員設定開啟 Headunit Server (`127.0.0.1:5277`)。 | **低風險（YuaNav 零私鑰、零專有二進位，純公開 Intent 契約）** |
| **E** | AAOS 原生 Google Maps（GAS） | **`BLOCKED`** | 是（僅出廠 AAOS+GAS 車機） | 須車廠商業 GAS 合約與 VHAL / CTS / ATS / DTS 認證，禁止非法移植專有 GAS APK。 | 商業 OEM 授權／不可移植 |
| **F1** | OEM 多視窗分割畫面（`FLAG_ACTIVITY_LAUNCH_ADJACENT`）+ 原版 Maps 跳轉備援 | **`PARTIAL`（本版保留）** | 否（普通 Google Maps） | alpha.3 已於 Tab S9 實測通過；本版完整保留作為無 AA／無 Open Headunit 裝置的穩定免費備援，並修復備援懸浮卡主題與執行緒缺陷。 | 免費／零合規風險 |
| **F2** | `scrcpy` / Shizuku `VirtualDisplay` / Freeform | **`BLOCKED`** | 否（僅普通手機 Maps） | Android 10 非 Root 重開機即失效須接電腦重授權；Android 15+ 受 `ADD_TRUSTED_DISPLAY` 限制。 | 免費／不可靠且非 AA UI |

### 2.3 啟動 Google Maps 車用 UI 之最小必要依賴總結
若要在車機本機呈現真正 Google Maps Android Auto 車用介面（不靠手機投影），最小必要條件為：
1. **Google Mobile Services (`com.google.android.gms`)**（無 GMS 之純 AOSP 車機無法運作）。
2. **Google Maps (`com.google.android.apps.maps`)**（使用車機本機 GPS 與網路）。
3. **Android Auto (`com.google.android.projection.gearhead`)**（提供專有 `gms.car` 投影宿主）。
4. **合法且可獨立安裝之外部 AAP 接收端**（如開源 `andreknieriem/open-headunit` GitHub Release，由使用者自行安裝並於其設定授權將導航廣播分享給 YuaNav）。
5. **Android 10 (AA 16.4+) 或全版本 AA 17.4+**：冷開機後須於 AA 開發人員設定手動啟用 **Headunit Server (`127.0.0.1:5277`)**。

---

## 3. 本版（`v0.1.0-alpha.4`）架構與實際可用功能

維持 14 個 Gradle 模組（零新增運行期第三方依賴）：
- **Route D 環境能力偵測與 AA Channel 10 橋接（`:backend-adapter` + `:headunit`）**：
  - `HeadunitEnvironmentPolicy` + `HeadunitEnvironmentInspector`：自動判別四層環境（無 GMS／有 GMS 無 AA／有 GMS+AA 無接收端／完整 Route D）、Android 10 (AA 16.4+) 與 AA 17.4+ 的 `127.0.0.1:5277` 路徑、WebView Chromium < 100 警告與硬體 H.264/HEVC `MediaCodec` 清單。
  - `OpenHeadunitNavContract` + `OpenHeadunitBridge`：純 Kotlin 公開 Intent 契約，僅傳送 `127.0.0.1` loopback 指令（不暴露至 LAN）；即時解析 Open Headunit `NAVIGATION_UPDATE`（源自 AA Channel 10 `ID_NAV`），呈現真實「下一轉向箭頭、距離、目標道路、**目前道路**、目的地、圓環出口編號、剩餘時間／距離與 **ETA**」。未暴露之 `followingTurn` 與 `laneGuidance` 嚴格保持 `null`（隱藏不偽造），收到 STOP 或超過 30 秒自動清除回平靜等待卡。
- **車機橫向座艙 UI 全面重製（`:ui-core` + `:headunit`）**：
  - 低眩光深色座艙配色（`#0B1016` / `#131B24`）、54dp 精簡頂列、雙區待機儀表板（即時顯示 GMS/Maps/AA/OHU 環境矩陣）、2×2 高對比啟動磚、無有效遙測時呈現平靜等待卡、有真實事件時呈現高對比大字導航卡；支援 100/125/150% 大字、65/35・60/40・70/30・100% 版面、深淺主題與獨立四語系。
  - 修復 alpha.3 備援大字懸浮卡（`LargeFontNavigationOverlayService`）之 Material3 `ContextThemeWrapper` 與 Main-Looper 執行緒派發缺陷。
- **手機端回歸保留（`:mobile`）**：完整保留使用者認可之 alpha.3 手機端 UI、BLE v2 永久配對、藍牙開關復原、分享自動傳送與待傳佇列，僅升級 `versionCode=4` 與公開更新器設定介面。
- **公開免 PAT 匿名自動更新器（`:updater`）**：
  - 預設以**匿名 HTTPS** 呼叫 `/repos/hmy0901/YuaNav/releases?per_page=20`（絕不使用排除 prerelease 的 `/releases/latest`），明確區分 `ALPHA` / `BETA` / `STABLE` 頻道，支援單次退避重試、離線／限流回報、`browser_download_url` 公開資產下載、嚴格 GitHub 網域白名單與跨網域零 Auth 外洩。
  - 下載後驗證 `SHA256SUMS.txt`、套件 ID、`versionCode` 防降級、`minSdk` 與正式簽章憑證（`E6:D5:86:...`）；提供一鍵安全清除本機舊版 Private PAT（不撤銷遠端 Token），倉庫轉 Public 前亦可選用本地 PAT 無縫備援。

---

## 4. 全部自動化測試（52/52）與 T01–T16 驗收矩陣

- **自動化測試總數**：**52 / 52 PASS（16 套件，0 失敗、0 錯誤、0 略過）**；`:headunit:lintVitalRelease` 與 `:mobile:lintVitalRelease` 均 **PASS**。
  - 新增測試：`HeadunitBridgeAndEnvironmentTest` (3)、`GitHubUpdaterAndVerifierTest` (+2 → 6)、`HeadunitMultiResolutionUiTest` (+1 → 5)；既有 alpha.3 46 項全數回歸通過。

| ID | 項目 | 狀態 | 設備／環境 | 實測證據與誠實備註 |
| :---: | :--- | :---: | :--- | :--- |
| **T01** | alpha.3 46 項回歸 + 新增測試 + 雙端 `lintVitalRelease` | **PASS** | Host JVM + Robolectric API 29 | **52/52 PASS**（16 套件），雙端 `lintVitalRelease` 與 Release APK 建置全過。 |
| **T02** | 正式簽章一致、`alpha.3 → alpha.4` 原地升級與資料保留 | **PASS** | `apksigner` + API 29 AOSP 模擬器 | 雙端簽章 SHA-256 同為 `E6:D5:86:...`；模擬器實測 `alpha.3 (v3)` → `adb install -r` `alpha.4 (v4)` 回傳 `Success`，`yuanav_device_identity_v2.xml` 與 `yuanav_appearance_prefs_v1.xml` 100% 保留。 |
| **T03** | 藍牙開關多輪、10 次分享 exactly-once、重啟免重配、fail-closed | **PARTIAL** / **NOT TESTED**（實機） | Host JVM (`BleRadioRecoveryTest` 4/4, `PermanentPairingAndReconnectTest` 3/3) | 單元與故障注入全過；實體 S25 Ultra + Tab S9 尚未接入本機，列為實機回歸項。 |
| **T04** | 無 AA 獨立啟動 Google Maps 車用 UI | **BLOCKED** | API 29 GMS 模擬器 (`Maps 10.16.7`) | `GmmCarProjectionService` 無視窗且逾時回收，無公開獨立車用 Activity。 |
| **T05** | 最小合法 `CarAppService` Host 啟動 Maps | **BLOCKED** | API 29 GMS 模擬器 | `Maps.apk` 未實作 `CarAppService`（`No services found`）。 |
| **T06** | 本地 Self-Mode 備案（Route D）與必要通道、無手機投影 | **PARTIAL** | Open Headunit (`dedd4b1eda79`) 建置 PASS + 源碼核實 + 橋接測試 | 確認無須手機投影且可停用 `ID_BTH`/`ID_AUD`/`ID_AU1`；實機 Tab S9 / 車機實跑 AA 串流待驗收。 |
| **T07** | API 29 三態 + Android 17 相容矩陣 | **PARTIAL** | API 29 AOSP/GMS 模擬器 + 單元策略 | API 29 三態策略與實證完成；Android 17 Tab S9 與實體 Android 10 車機待實機補測。 |
| **T08** | BLE 目的地傳入、真實 GPS 導航、偏航、語音、手機離線 | **PARTIAL** / **NOT TESTED**（道路） | Host JVM + API 29 模擬器 | 連結解析、確認卡與啟動流程通過；真實道路 GPS 與手機離線續航待實機測試。 |
| **T09** | 真實結構化導航欄位、過期清除、缺失不捏造 | **PASS**（單元 + 模擬器廣播） | `HeadunitBridgeAndEnvironmentTest` + API 29 模擬器 | 實測 AA Channel 10 廣播呈現下一轉向、距離、目標路名、目前道路、剩餘距離／時間與 ETA；未暴露欄位維持 `null`，STOP 與 30 秒逾時清除。 |
| **T10** | 解析度 / DPI / 地圖路名 / 導航提示 / 原生面板放大 | **PARTIAL** | Robolectric + API 29 模擬器實拍 | 原生面板 100/125/150% 放大 PASS；AA 投影內 DPI 影響待實機對照；原版普通 Maps 路名不可單獨放大。 |
| **T11** | 車機 UI 多解析度、150%、四語系、深淺色、手機 UI 回歸 | **PASS**（模擬器 + Robolectric） | 4 解析度測試 + API 29 7 張實拍截圖 | 驗證 1024×600、1280×720、1280×800、1920×720 長繁中路名 150% 無裁切與手機 alpha.4 回歸（見第 5 節截圖索引）。 |
| **T12** | 冷開機／熄火、服務死亡、斷線、網路恢復、無電腦可行性 | **PARTIAL** | manifest / 源碼實證 + 單元測試 | 誠實揭露 Android 10 (AA 16.4+) / AA 17.4+ 冷開機須手動重開 `127.0.0.1:5277` Headunit Server；BLE 與 Route F1 免電腦全恢復；實體車機待測。 |
| **T13** | HFP/A2DP/AVRCP 音訊共存與實體車機 MCU | **NOT TESTED** | 程式碼確認零音訊介入 | 實體車機與通話設備未接入本機。 |
| **T14** | 真實硬體 30 分鐘 FPS / 掉幀 / CPU / PSS / 溫度 / 延遲 | **NOT TESTED**（硬體）；**PARTIAL**（模擬器待機 PSS） | API 29 模擬器 `dumpsys meminfo` | API 29 待機 **`51,218 KB (~50.0 MB) TOTAL PSS`、`WebViews: 0`**（純 CPU 基準 `0.253 ms/frame`）。**絕不冒充實體車機 GPU 效能**，實車 30 分鐘待測。 |
| **T15** | 公開前完整安全／授權掃描、公開狀態與匿名存取 | **PARTIAL（HOLD PRIVATE）** | 全歷史 / 10 支 APK / Release / PNG 掃描 | **0 筆秘密外洩**、`AGPL-3.0-only` 合規；因舊 commit 留有 4 處家目錄路徑文字，暫維持 `PRIVATE` 待拍板。 |
| **T16** | 匿名更新檢查、prerelease、下載、校驗、錯資產拒絕、原地安裝 | **PASS**（6/6 單元整合）／**PARTIAL**（轉 Public 後線上實機） | `GitHubUpdaterAndVerifierTest` (6/6) | 匿名 API、選頻、單次重試、跨網域零 Auth 外洩、雜湊／簽章／防降級拒絕與舊 PAT 清除全過；待倉庫轉 Public 後補跑實機線上點選。 |

---

## 5. 去敏實機模擬器截圖索引（`docs/research/alpha.4/screenshots/`）

全數 7 張皆由 Android 10 (API 29) 實機模擬器真實 `screencap` 擷取，並已逐檔驗證 **`meta_chunks=[]`**（零 EXIF/tEXt 中繼資料、零真實裝置個資）：

| 檔名 | 解析度與條件 | 驗證重點 |
| :--- | :--- | :--- |
| `alpha4_headunit_idle_zhTW_dark_1280x720.png` | 1280×720 · 深色 · 繁體中文（台灣） | 新版低眩光車機座艙待機儀表板、54dp 頂列、雙區配對與即時環境能力矩陣 |
| `alpha4_headunit_idle_en_light_1280x720.png` | 1280×720 · 淺色 · English | 獨立英文語系與日間淺色高對比介面、環境矩陣即時偵測（無 GMS/AA/OHU） |
| `alpha4_headunit_aa_bridge_waiting_1280x720.png` | 1280×720 · 深色 · 繁中 · 125% | Route D 導航工作區：誠實標示「本機 AA Self-Mode 備案」、2×2 大按鈕、無事件時平靜等待卡 |
| `alpha4_headunit_aa_bridge_live_ch10_150pct_1280x720.png` | 1280×720 · 深色 · 繁中 · **150% 大字** | 即時 AA Channel 10 廣播：`320 公尺` + 長路名「市民大道高架道路往信義計畫區方向」雙行無裁切 + `13 分 / 4.9 公里 / 17:05` + 目前道路「建國南路一段」 |
| `alpha4_headunit_1024x600_150pct.png` | **1024×600** · 深色 · 繁中 · **150% 大字** | 常見副廠小車機 1024×600 解析度下 150% 特大字與長路名依然完整無裁切 |
| `alpha4_headunit_settings_1280x720.png` | 1280×720 · 深色 · 繁中 | 雙欄橫向車機設定、環境矩陣入口與「檢查公開 GitHub 版本更新（免 PAT）」 |
| `alpha4_mobile_home_regression.png` | 720×1280 · 淺色 · 直向 | 手機端完整保留 alpha.3 好評 Material 3 介面無破壞 |

---

## 6. 公開前安全與授權閘門結果（待使用者一鍵決策）

完整報告見 `docs/research/alpha.4/04-public-release-security.md`：
- **掃描範圍**：全部 Git refs/branches/tags/227+ blobs、高熵值啟發與正則秘密掃描、工作樹與 `.gitignore`、全部 10 支歷史與本版 APK 解包掃描（`alpha.1`–`alpha.4`）、全部 GitHub Releases 說明與 11 個遠端資產比對、PNG 中繼資料、GitHub Actions（0 runs）、Issues/PRs（0）、Wiki（無）。
- **秘密／Token／私鑰／個資／真實 MAC 命中數**：**`0` 筆**。
- **授權合規**：**`PASS`**（`AGPL-3.0-only`，零 Google 專有 APK/SDK/私鑰）。
- **唯一暫緩轉 Public 原因**：舊歷史 commit `c239e67`（`alpha.1`）與 `5b066fc`（`alpha.2`）之文件曾寫入 **4 處**開發主機 Linux 家目錄路徑文字（`/home/<redacted>/.yuanav-signing/` 與 `/home/<redacted>/.local/bin/gh`）。`HEAD` 已全部清理為 `~/`；依不擅自改寫歷史與公開不可逆原則，暫維持 `PRIVATE`，請使用者拍板：
  - **選項 A（建議，最快）**：若可接受舊 commit 留有本機路徑文字，授權執行 `gh repo edit hmy0901/YuaNav --visibility public --accept-visibility-change-consequences` → 立即開啟免 PAT 匿名公開更新。
  - **選項 B（完全淨化歷史）**：授權以 `git filter-repo` 將舊歷史中之 `/home/<redacted>` 替換為 `~/` 並重簽 tag／強推／同步 Release 後再轉 Public。
  - *(額外提醒：GitHub 網頁端 Private Collaborators / Deploy Keys / Webhooks 請使用者公開前快速目視確認。)*

---

## 7. 最終交付 APK、雜湊與正式簽章

- **正式簽章憑證 SHA-256（與 `alpha.2` / `alpha.3` 完全相同，支援直接原地覆蓋升級）**：
  `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`
- **GitHub Release 附件（`https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.4`）**：

| 產物 | 套件 / 版本 | 大小 | SHA-256 |
| :--- | :--- | :---: | :--- |
| `yuanav-headunit-v0.1.0-alpha.4-release.apk` | `com.yuanav.headunit` (`versionCode=4`) | 13 MB | `dd688f15fe166a1187939fbe9f1b81d6f63ed8e5894730a13edeeedfab81c845` |
| `yuanav-mobile-v0.1.0-alpha.4-release.apk` | `com.yuanav.mobile` (`versionCode=4`) | 13 MB | `9c8a2e38917b3f6ef9dac3e796ac00907f5096874cdbb5975743baaaf2b02443` |
| `SHA256SUMS.txt` | 雙端校驗碼清單 | 216 B | — |
| `YuaNav_alpha.4_Handoff.md` | 本獨立交接報告 | — | — |

---

## 8. 短版實機驗收清單（S25 Ultra + Tab S9 + 實體 Android 10 車機）

1. **[ ] 原地升級與介面檢視**：以 `alpha.4` 直接覆蓋 S25 Ultra 與 Tab S9 既有 `alpha.3`，確認配對免重配、手機 UI 維持 alpha.3 體驗、Tab S9 新版深色座艙 UI 清晰無壓迫感。
2. **[ ] BLE 快速回歸**：從 S25 Ultra Google Maps 連續分享 3–5 個地點至 Tab S9，並做單端藍牙關開一次，確認免重配自動送達。
3. **[ ] 選用 Route D 實機體驗（Tab S9）**：另裝 Open Headunit (GitHub) 並在 Open Headunit 設定勾選分享導航給 YuaNav（若 AA >= 17.4 先開 Headunit Server `127.0.0.1:5277`）→ 由手機分享地點後點「喚起 AA 車用導航」→ 驗證本機 AA 導航、YuaNav 即時 Channel 10 面板更新，以及手機切飛航 3 分鐘後 Tab S9 獨立續航。
4. **[ ] 倉庫轉 Public 後驗證免 PAT 更新**：清除本機舊 PAT 後不填 Token 直接檢查 `ALPHA`/`BETA`/`STABLE` 更新。
5. **[ ] 實體 Android 10 副廠車機專項（不可用 Tab S9 替代）**：於實車檢視環境矩陣（GMS/Maps/AA/WebView/硬解）、冷開機後 Headunit Server 恢復、HFP/A2DP/AVRCP 藍牙通話音樂共存與 30 分鐘實車硬體 FPS／PSS／溫度。

---

## 9. 阻塞總結與下一輪（`alpha.5` / `beta.1`）建議方向

1. **先決 1 步操作**：使用者拍板公開倉庫選項 A 或 B → 轉 Public 後即刻打通免 PAT 自動更新。
2. **技術路線分歧決策（交給 ChatGPT / 使用者評估）**：
   - **方向 1（持續強化免費合規 Google Maps 體驗）**：實機驗證 Tab S9 + 實體 Android 10 車機上的 **Route D（Open Headunit Self-Mode + Channel 10 遙測）** 與 **Route F1（分割畫面 + 修復後之大字懸浮卡）**，並視需要向上游 `andreknieriem/open-headunit`（同為 AGPL-3.0）提 PR 暴露 `followingTurn` 與 `laneGuidance` 欄位。
   - **方向 2（若未來願意申請商業授權）**：若堅持單一 App 原生整合 Google 逐向導航（無須 AA / Open Headunit），唯一受 Google 官方支援之合規路徑為簽署 **Google Navigation SDK** 商業授權（先前 ADR-007 已建好纯 Kotlin 契約介面 `GoogleNavigationSdkContract`，可無痛對接）。
3. **不建議投入的方向**：繼續嘗試在非 Root Android 10+ 單 App 內跨 UID 嵌入原版 Google Maps Activity、在 YuaNav 倉內複製 Google Reference TLS 私鑰、或依賴出廠 Chromium 74 WebView 做主線導航。
