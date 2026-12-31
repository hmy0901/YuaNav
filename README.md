# YuaNav

> **最新版本（`v0.1.0-alpha.8` Public Prerelease — `versionCode=8`，完全移除無障礙服務＋非 AGY 主導車機端 UI 全面重製＋通知完整欄位與匿名診斷）**
> - **Repository 狀態**：`PUBLIC`，授權 **`AGPL-3.0-only`**，零新增運行期依賴，沿用 `E6:D5:86:...` 正式簽章原地升級。
> - **`alpha.8` 核心變動**：
>   1. **完全禁用並移除 Google Maps `AccessibilityService`（[ADR-015](docs/research/adr/ADR-015-no-accessibility-and-headunit-ui-redesign.md)）**：雙端發布 APK 零無障礙服務元件；升級遷移（schema v6→v8）保留 BLE 配對、顯示名稱、主題、語言與導航模式；保留 YuaNav 自身 UI TalkBack 語意。
>   2. **車機端原創 UI 全面重製（非 AGY 主導：Kiro 提案 A＋OpenCode DeepSeek 提案 B→Copilot 評審→Codex `gpt-6.2-sol` 實作）**：平面低眩光語彙、寬版 60/40 與窄直式分割自適應、原創幾何箭頭（`UNKNOWN` 不畫假箭頭）、全按鈕 ≥48dp、有 ETA 無首步顯示真實 ETA＋「尚未取得轉彎資訊」。保留手機端 `alpha.7` UI。
>   3. **通知公開欄位修復與匿名診斷**：修復 `EXTRA_TEXT_LINES` 首步解析、繁簡英／嚴格 ETA／`CallStyle` 排除、P2-1..P2-4 融合可靠性與 `NotificationDiagnosticsStore`（預設關閉、純 RAM、SAF 匿名 JSON 匯出）。
>   4. **誠實邊界**：**`99 / 99` 自動化測試 PASS（25 套件）**、雙端 `lintVitalRelease` PASS。T02 原版 Maps 即時 `active route` 與完整步驟清單在零無障礙條件下為 **`BLOCKED`**；T04 本機 OCR 為 **`RESEARCH ONLY`**；獨立放大 Maps 路名為 **`BLOCKED`**；實體 S25 Ultra / Tab S9 / FYT 車機 V01–V13 與 HU01–HU03 維持 **`NOT TESTED`**。
> - **文件索引（`alpha.8`）**：[YuaNav_alpha.8_Handoff.md](YuaNav_alpha.8_Handoff.md) · [ADR-015](docs/research/adr/ADR-015-no-accessibility-and-headunit-ui-redesign.md) · [docs/research/alpha.8/](docs/research/alpha.8/) · [BUILD_AND_ACCEPTANCE.md](docs/BUILD_AND_ACCEPTANCE.md)

> **版本狀態（`v0.1.0-alpha.7` Public Prerelease — `versionCode=7`，原版 Google Maps 分割畫面主線＋雙端自訂 YuaNav 藍牙顯示名稱免重配＋T03–T05 導航可信度硬化）**
> - **Repository 狀態**：已正式公開（`PUBLIC`），授權 **`AGPL-3.0-only`**，支援免 PAT 匿名公開更新檢查與下載（實機 App 內 OTA 仍待實體裝置驗證）。
> - **`alpha.7` 核心新增與強化（零新增運行期依賴、沿用 `E6:D5:86:...` 正式簽章原地升級）**：
>   1. **T06 雙端自訂 YuaNav 藍牙顯示名稱（免重新配對）**：獨立應用層名稱設定（非 OS 系統藍牙名稱、零呼叫 `BluetoothAdapter.setName`），Wire v2 加密 `STATUS_PING` 能力協商＋`PEER_METADATA_UPDATE(16)/SYNC(17)`＋`peer_meta_v1_` sidecar 原子防回滾，向下相容 `alpha.6` 混版連線。
>   2. **T03–T05 導航資料可信度、偏航防回灌與抵達防誤判硬化**：`GuidanceSessionToken` 工作階段隔離、移除 `CONTEXT_IGNORE_SECURITY` 跨套件 `RemoteViews` inflate、無障礙視窗精確匹配與資源預算、偏航 `routeEpoch`/`retiredRevisions` 防舊步驟回灌、嚴格抵達文案與未知遙測誠實標示、舊返回通知防誤殺、BAL 合規修正，以及右側面板 **`Auto / 1 / 2 / 3`** 轉彎顯示上限設定。
>   3. **更新器政策一致性與穩定性**：雙端設定頁改呼叫 `loadActiveTokenOrNull()`、`User-Agent` 對齊 `0.1.0-alpha.7`、修正 LAN `acceptJob` 結構化並行斷線問題與首配 `PAIR_COMMIT` 落盤原子性。
>   4. **驗證與誠實邊界**：全 14 模組 **98 / 98 自動化測試 PASS（25 套件）**、雙端 `lintVitalRelease` PASS。原版 Maps 獨立路名放大仍為 **`BLOCKED`**，Android 10 全螢幕自動進分割與 OS 分割強制退出為 **`PARTIAL`**；`alpha.6` / `alpha.7` 之實體裝置（S25 Ultra + Tab S9 + FYT Android 10 車機）與道路測試維持 **`NOT TESTED`**。
> - **文件索引（`alpha.7`）**：[YuaNav_alpha.7_Handoff.md](YuaNav_alpha.7_Handoff.md) · [ADR-014](docs/research/adr/ADR-014-display-name-sync-and-guidance-hardening.md) · [跨 Provider 代理報告](docs/research/alpha.7/agents/) · [公開化審查報告](YuaNav_Public_Release_Report.md)

> **前版（`v0.1.0-alpha.6` Prerelease — `versionCode=6`，方向轉為「原版 Google Maps 分割畫面主線」，免 AA 開發娛樂主機 / 免 Open Headunit）**
> - **核心方向變更（承接 `alpha.5` S25 Ultra + Tab S9 實機回饋）**：
>   - **P0 主線（零 AA / 零 OHU / 零 Root / 零 ADB / 零 Shizuku / 零付費 API）**：車機端僅需 `com.yuanav.headunit` 與已安裝之原版 Google Maps（及其正常系統依賴）。手機端（`com.yuanav.mobile`）只安全分享目的地，車機以自身 GPS／網路獨立導航；採**左側原版 Google Maps 分割視窗＋右側 YuaNav 原生大字 1–3 路口面板**。
>   - **AA 實驗模式降格收納**：既有 `alpha.5` Android Auto Self-Mode 橋接與 21 項 Open Headunit IPC 設定完整保留並預設收合於「進階／實驗模式」區；原版 Maps 主線路徑**絕不**啟動 AA、Open Headunit 或要求手動開啟開發娛樂主機。從 `alpha.5` 原地升級會執行一次性遷移（保留 BLE 永久配對、所有其他設定與手動切回 AA 能力）。
> - **本版實質交付成果與誠實邊界（`v0.1.0-alpha.6`, `versionCode=6`）**：
>   1. **原版 Maps 分割協作與真實 `WindowMetrics`（[01-native-maps-split.md](docs/research/alpha.6/01-native-maps-split.md)、[ADR-013](docs/research/adr/ADR-013-native-maps-split-and-guidance-fusion.md)）**：改以 `NEW_TASK | LAUNCH_ADJACENT | CLEAR_TOP`（移除 `MULTIPLE_TASK` 避免重複 Maps Task）；進入多視窗或 `<640dp` 時自動切換純右側導航面板並即時顯示系統分割比例（隱藏無效假比例鈕）；不支援分割之車機誠實降級為全螢幕 Maps + 備援大字懸浮卡。已於 Android 10 (API 29) GMS 模擬器實證真實分割視窗（左 Maps `[0,0][635,720]` / 右 YuaNav `[645,0][1280,720]`）與第二筆目的地任務重用（零重複 Task）。
>   2. **可替換多來源導航融合引擎（[02-navigation-data-sources.md](docs/research/alpha.6/02-navigation-data-sources.md)、[03-maneuver-sequence-and-freshness.md](docs/research/alpha.6/03-maneuver-sequence-and-freshness.md)）**：新增 `NavigationGuidanceFusionEngine`（`sessionId`/`routeRevision` 隔離、monotonic TTL、距離基準 `FROM_CURRENT_POSITION` / `FROM_PREVIOUS_TURN` / `UNKNOWN`、偏航立即跨來源清除第 2/3 轉彎、`currentRoad` 不冒充下一條路、嚴禁 OCR 單獨產出或覆蓋原生來源）。優先採 `NotificationListenerService`（僅讀 Maps、繁中／簡中／英文、圓環出口優先、顯式「接著／Then」第 2 轉彎、冷啟動掃描），選用預設關閉之被動唯讀 `AccessibilityService`（`isAccessibilityTool="false"`、`canPerformGestures="false"`、App 內明確告知雙重同意，絕不自動點擊操作 Maps UI）。
>   3. **右側自適應 1–3 路口面板與防裁切（`GuidancePanelCapacityPolicy`）**：第 1 轉彎永遠最大且免捲動完整可見，第 2/3 轉彎僅在空間與真實來源同時允許時依序顯示，無來源時平靜顯示等待卡絕不偽造；支援 100/125/150/200% 原生大字，經 Robolectric 12 場景（含 3 項窄分割右窗格）與 API 29 9 張去敏實拍驗證零重要裁切。
>   4. **地圖道路名稱放大誠實結論（[04-map-readability.md](docs/research/alpha.6/04-map-readability.md)）**：原版 Google Maps 未提供第三方獨立放大地圖路名字級之公開 API（誠實標記 **`BLOCKED`**）；YuaNav 絕不自動更動全系統 DPI，僅提供右側 100–200% 面板、分割寬度建議與可復原之系統顯示設定引導。
>   5. **安全抵達返回、BLE v2 回歸與正式簽章原地升級（`E6:D5:86:...`, `versionCode=6`）**：全 14 模組 **75 / 75 自動化測試 PASS（20 套件）**、雙端 `lintVitalRelease` PASS、0 新增運行期 APK 依賴；倉庫依公開安全閘門暫維持 `PRIVATE`（0 秘密外洩，仍待使用者就舊歷史 4 行路徑明確選擇 A/B）。

---

## 模組架構（14 個模組）

| 模組 | 職責 |
| :--- | :--- |
| `core-protocol` | Wire Protocol v1/v2、ECDH P-256 / HKDF / HMAC / AES-256-GCM、永久配對與靜默雙向驗證、20-byte 分片重組、ACK/重試/去重/防重放、有界待傳佇列 |
| `transport-ble` | BLE GATT v2 Central/Peripheral（零 HFP/A2DP/AVRCP 介入）、6-byte ScanResponse hint、`BluetoothRadioLifecycleMonitor` + `BleRadioRecoveryController`、Android Keystore 持久信任庫 |
| `transport-lan` | 可選 LAN TCP v2 備援（預設關閉、Android 17 `ACCESS_LOCAL_NETWORK`） |
| `link-resolver` | Google Maps 分享連結安全解析、SSRF/網域/重導防護、嚴格區分 `!3d!4d` 與 `@lat,lng` |
| `navigation-core` | **（alpha.6 擴充）** `NavigationGuidanceFusionEngine`、`GuidanceDataSourceModels`、`GuidancePanelCapacityPolicy`（1–3 路口融合／TTL／偏航清除）與 Maps-first `NavigationCoordinator` |
| `route-filter` | 既有拓撲過濾與標籤防碰撞模組（保留備用） |
| `map-renderer` | 原生硬體加速 Canvas 向量地圖 View（僅供手動開發模擬模式） |
| `backend-adapter` | **（alpha.6 擴充）** 繁簡英強化版 `GoogleMapsNotificationParser`、被動唯讀 `GoogleMapsAccessibilityParser`、Maps-first `HeadunitEnvironmentPolicy`、保留 AA `OpenHeadunitNavContract` / `OpenHeadunitSettingsContract` |
| `test-fixtures` | 嚴格隔離的合成台北模擬資料 |
| `navigation-web` | 隔離式 Google Maps WebView 預覽（選用備援）與 `LocalMapsEmbeddingProbe`（無 `MULTIPLE_TASK` 分割 Intent） |
| `ui-core` | **（alpha.6 擴充）** Material 3 座艙設計 Token、四語系、日夜主題、100–200% 字級、`SPLIT_50_50`、一次性 `alpha.5 → alpha.6` schema v6 遷移與資料來源偏好 |
| `updater` | 公開免 PAT 匿名 GitHub Release 更新器（`ALPHA`/`BETA`/`STABLE`、SHA-256 + 套件 + `versionCode` + 憑證校驗、Private 期間選用加密 PAT 備援） |
| `headunit` | 車機端 Android APK（`com.yuanav.headunit`，API 29–37，`versionCode=6`，原版 Maps 分割畫面＋右側自適應 1–3 路口大字面板＋雙來源服務＋備援懸浮卡＋收折 AA 實驗模式） |
| `mobile` | 手機端 Android APK（`com.yuanav.mobile`，API 29–37，`versionCode=6`，完整保留 alpha.3–5 好評 UI 與更新器） |

---

## 文件索引

- **獨立自包含交接報告**：[YuaNav_alpha.6_Handoff.md](YuaNav_alpha.6_Handoff.md)
- **開發進度紀錄**：[PROGRESS.md](PROGRESS.md)
- **alpha.6 七份專題研究報告（分割畫面、資料來源、序列與新鮮度、路名可讀性、抵達與 BAL、相容與效能、發布安全）**：[docs/research/alpha.6/](docs/research/alpha.6/)
- **alpha.6 Android 10 實機模擬器去敏截圖**：[docs/research/alpha.6/screenshots/](docs/research/alpha.6/screenshots/)
- **架構決策紀錄（ADR-001 至 ADR-013）**：[docs/research/adr/](docs/research/adr/)
- **建置、原地升級與精簡實機驗收清單**：[docs/BUILD_AND_ACCEPTANCE.md](docs/BUILD_AND_ACCEPTANCE.md)
- **完整 T01–T20 驗收矩陣與實測報告**：[docs/TEST_REPORT.md](docs/TEST_REPORT.md)
- **第三方授權清單**：[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)
- **變更日誌**：[CHANGELOG.md](CHANGELOG.md)
