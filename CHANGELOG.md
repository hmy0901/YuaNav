# Changelog

All notable changes to YuaNav will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0-alpha.8] - 2026-12-31 (Prerelease — 完全移除無障礙服務、非 AGY 主導車機 UI 全面重製、通知完整公開欄位與匿名診斷、P2-1..P2-4 修復)

### Removed (Policy Change — [ADR-015](docs/research/adr/ADR-015-no-accessibility-and-headunit-ui-redesign.md))
- **T01 徹底移除 Google Maps `AccessibilityService` 依賴**：刪除 `GoogleMapsAccessibilityDataSourceService`、`GoogleMapsAccessibilityParser`、`yuanav_maps_accessibility_config.xml`、Manifest `<service>`（`BIND_ACCESSIBILITY_SERVICE`）、`GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY`、`ACCESSIBILITY_TTL_MS`、`EnvironmentCapabilities.accessibilityAssistEnabled`、`hasOtherLiveSource`、舊偏好公開存取器及三語 UI/字串入口。雙端發布 APK 已驗證零無障礙服務元件；**保留 YuaNav 自身 UI 之 TalkBack `android:contentDescription`**。
- 新增 `schema v6 → v8` 單次原子升級遷移（及 service-only 啟動清理），僅移除 `pref_a11y_source_consented` / `pref_a11y_source_enabled`，完整保留 BLE 配對、顯示名稱、語言、主題、字級、導航模式與回家設定。

### Added & Redesigned
- **T07 車機端原創 UI 全面重製（嚴格由非 AGY Provider 主導）**：經 Kiro（方案 A）與 OpenCode DeepSeek（方案 B）獨立提案及 Copilot 封存評審後，由 **Codex（`gpt-6.2-sol`, `high`）** 主導實作方案 B 為主體＋方案 A 未知轉彎文案：
  - 平面低眩光語彙（夜間深石板灰 `#0E1519`／暖米白 `#F1EDE3`、日間暖灰 `#ECE9E1`／深青 `#1E5B58`），消除大圓角卡片堆疊、巨大 Logo 與重複「導航中」。
  - 依視窗尺寸自動切換寬橫向 60/40 與窄直式分割母版（涵蓋 `320×480`～`1920×1080`）；原創「方脊切角」`ManeuverArrowView`（`UNKNOWN` 絕不畫圓點或假箭頭）；所有互動按鈕 ≥48×48dp；極窄視窗 200% 字級防裁切壓縮 pass。
  - 保留手機端 `mobile` `alpha.7` 既有 UI。
- **T03.4 本機匿名通知診斷（`NotificationDiagnosticsStore`）**：預設關閉、僅停車手動啟動（最長 5 分鐘）、純 RAM ring buffer（64 筆／32 KiB／15 分鐘留存）、嚴格白名單 JSON（零其他 App／原始文字／路名／精確時間或距離），支援一鍵清除與 SAF `ACTION_CREATE_DOCUMENT` 匯出。
- **T08 One UI App Pair 一次性短指引**：說明 Tab S9 左右相反 50:50 係因 YuaNav 主動發起 `LAUNCH_ADJACENT`，並引導停車時一次性建立「左 Maps 60% / 右 YuaNav 40%」App Pair。

### Fixed & Hardened
- **T03 通知公開欄位與首步解析**：讀取並保留 base/expanded provenance（`EXTRA_TITLE`、`EXTRA_TITLE_BIG`、`EXTRA_TEXT`、`EXTRA_BIG_TEXT`、`EXTRA_TEXT_LINES`、`EXTRA_SUB_TEXT`、`EXTRA_INFO_TEXT`、`EXTRA_SUMMARY_TEXT`、`tickerText`、API 36+ `shortCriticalText`），修復 `EXTRA_TEXT_LINES` 可供給首步與 `Then`、逐欄 8 行／200 字截斷與獨立 `textLinesTruncated`；排除 `CallStyle` 通知與診斷類別；強化繁簡英「朝…前進」「前往…（文字性操作無假方向）」「隨後」「第二個／二号出口」`.5 km`、`0.5 千米`、嚴格 `ETA` 標籤詞界；修復 `bestInstructionLine` 誤選「導航中」及 `nextDistM` 同組回退。
- **T05/T06 呈現契約與 P2-1..P2-4 修復**：
  - `firstTurnUnavailable`：有新鮮 ETA 但缺首步時顯示真實 ETA＋「尚未取得轉彎資訊」（無假箭頭與推測文案）；`firstStepIsTextOnly`：顯示文字性操作＋ETA、無箭頭。
  - P2-1 移除 wall-clock 預檢改單調時序＋有界版本索引；P2-2 重連掃描僅供診斷不寫 live；P2-3 `retiredRevisions` 有界 LRU(32)＋TTL(120s)；P2-4 `reroutingActive` 允許同簽章新 live 版本恢復；多 key arrival 連續性保留；同毫秒 arrival tie-break；overlay 執行當下重算；修復前行程 `ARRIVED` 狀態未比對 `sessionGeneration` 劫持新行程之 bug。
- 雙端升版至 `0.1.0-alpha.8`（`versionCode=8`），`OkHttpGitHubUpdaterTransport` `User-Agent` 對齊 `0.1.0-alpha.8`。

### Verified & Honest Limitations
- 全 14 模組 **`99 / 99` 自動化測試 PASS（25 套件）**、雙端 `lintVitalRelease` PASS、0 新增運行期依賴、正式簽章 V2 指紋一致（`E6:D5:86:...`）。
- T02 原版 Maps 即時 `active route` 與完整「路線」選單在零無障礙條件下仍為 **`BLOCKED`**；T04 本機 OCR 維持 **`RESEARCH ONLY`**；獨立放大 Maps 路名維持 **`BLOCKED`**。
- 本輪未重啟 API 29 TCG 模擬器（`NOT TESTED`）；實體 S25 Ultra / Tab S9 / FYT Android 10 車機 V01–V13 與 HU01–HU03 維持 **`NOT TESTED`**。

---

## [0.1.0-alpha.7] - 2026-12-31 (Prerelease — 雙端自訂 YuaNav 藍牙顯示名稱同步免重配、T03–T05 導航可信度／偏航防回灌／抵達防誤判硬化、Auto/1/2/3 上限設定、BAL 與公開更新器政策修正)

### Added
- **T06 雙端自訂 YuaNav 藍牙顯示名稱（免重新配對、不改 Android 系統藍牙名稱，[ADR-014](docs/research/adr/ADR-014-display-name-sync-and-guidance-hardening.md)）**：
  - 密碼學身分不變：`ProtocolCrypto`、`identity_id`、`identityHint6`、`masterPairKey`、SAS、雙向 HMAC 皆未納入顯示名稱；廣播維持 `setIncludeDeviceName(false)`，全庫零呼叫 `BluetoothAdapter.setName`。
  - 新增 `DisplayNameRules`（嚴格 UTF-8、原始字元檢查後 trim/NFC、grapheme ≤ 24 且 UTF-8 ≤ 96 bytes、禁控制／換行／bidi／零寬濫用／`U+034F`／`U+2063`／孤立 variation selector）與 `PeerMetadataPayload` / `CharInfoReadCodec`。
  - Wire v2 向後相容擴充：`MessageType` 新增 `PEER_METADATA_UPDATE(16)` / `PEER_METADATA_SYNC(17)`，以既有 `STATUS_PING(6)` 進行加密能力探測確認支援後才送新 opcode（`alpha.6` 零崩潰零重試）；`ReliableEncryptedChannel` 新增 pre-ACK 驗證與 `Mutex` 序列發送。
  - 原子持久化與防回滾：`LocalDisplayNameStore`（獨立 `yuanav_local_display_profile_v1`）與 `AndroidKeystorePeerStore` `peer_meta_v1_` sidecar（嚴格保留 `alpha.6` 8 欄記錄、process-wide 共用鎖、`commit()` 失敗還原記憶體值）。
  - 雙端設定頁新增「YuaNav 藍牙顯示名稱」編輯、驗證、重設預設與非系統名稱說明；同名多裝置清單顯示 ID hint 區分。
- **T03 右側面板 `Auto / 1 / 2 / 3` 轉彎顯示上限設定**：新增 `FollowTurnDisplayLimit`（自舊布林無縫遷移）與 `PanelBudget.maxManeuvers`。

### Fixed & Hardened
- **T03–T05 導航資料可信度與安全（經跨 Provider 審查修復 4 項 P0 + 5 項 P1）**：
  - **工作階段隔離**：新增 `GuidanceSessionToken` 與序列化鎖；通知服務移除 `CONTEXT_IGNORE_SECURITY` 與跨套件 `RemoteViews.apply()`，追蹤 `(key, userHash, postTime)` 防止舊通知重標成新 session；被動無障礙精確匹配 `TYPE_APPLICATION` + `windowId`、節點／字元／時限預算與冷卻後 trailing scan。
  - **偏航防回灌**：`NavigationGuidanceFusionEngine` 統一 `invalidateRouteSequence()` / `routeEpoch` 與 `retiredRevisions`；`routeRevision == null` 時停用跨來源借用與游離快取第 2/3 步；區分局部過期（`staleCleared`）與全部過期（`allTrustedExpired`）；真實導航畫面統一只讀 `FusedGuidanceState`。
  - **抵達防誤判與誠實遙測**：收緊繁簡英抵達文案匹配（拒絕否定／中途站／接近／過往行程）、移除通知滑掉＋近期抵達捷徑、AA `0 m`/通用停止不再單獨觸發抵達；新增 `GpsStatus.Unknown` / `NetworkStatus.UNKNOWN` 停止硬填假遙測。
  - **返回通知與 BAL 合規**：`ACTION_RETURN_HOME` 雙重校驗 `(generation, returnEventId)` 防舊通知誤殺新行程；`HeadunitLinkReceiverService` 三處通知移除 API 34+ 建立端 sender-side BAL setter 並檢查 `areNotificationsEnabled()`。
  - **LAN 穩定性與配對原子性**：修正 `LanHeadunitFallbackServer.start()` 以 `SupervisorJob` sibling launch 處理 client 斷線（防止單一斷線取消 `acceptJob`），並改在 `PAIR_COMMIT` 驗證通過且 `saveTrustedPeer()` 成功落盤後才回覆 `PAIR_COMMIT_ACK`。
  - **更新器政策一致性與版本對齊**：雙端設定頁改呼叫 `patStore.loadActiveTokenOrNull()`（公開模式預設不自動夾帶舊 PAT）；`OkHttpGitHubUpdaterTransport` 將 `User-Agent` 參數化並對齊 `0.1.0-alpha.7`；`WindowMetricsAndSplitHelper` 細化例外日誌與平台邊界說明；修正 Manifest `ACCESS_LOCAL_NETWORK` 註解為 API 36。

### Changed & Verified
- 全 14 模組自動化測試由 `75 / 75`（20 套件）提升至 **`98 / 98`（25 套件，0 失敗、0 錯誤、0 略過）**；雙端 `lintVitalRelease` PASS、0 新增運行期依賴、沿用正式 RSA-4096 憑證（`E6:D5:86:...`）升版至 `versionCode=7`。

### Known Limitations (Honest Disclosure)
- 原版 Google Maps 獨立地圖道路文字放大仍為 **`BLOCKED`**（平台未開放；已加強設定引導之完整復原步驟）。
- Android 10 全螢幕自動進分割與 OS 分割容器強制退出仍受平台公開 API 限制（`PARTIAL`）；本機 OCR 維持研究狀態（預設關閉）。
- `v0.1.0-alpha.6` 與 `v0.1.0-alpha.7` 皆尚未完成實體裝置（S25 Ultra + Tab S9 + 實體 FYT Android 10 車機）與道路實測，相關 V01–V13 / HU01–HU03 項目維持 `NOT TESTED`。

---

## [0.1.0-alpha.6] - 2026-12-29 (Prerelease — 方向轉為「原版 Google Maps 分割畫面主線」免 AA 開發娛樂主機／免 Open Headunit、多來源導航融合引擎、自適應 1–3 路口右側面板與 AA 實驗降格)

### Architecture & Research (P0 / P1)
- **原版 Google Maps 分割畫面主線架構（[ADR-013](docs/research/adr/ADR-013-native-maps-split-and-guidance-fusion.md)、[01-native-maps-split.md](docs/research/alpha.6/01-native-maps-split.md)）**：
  - 承接 `alpha.5` 實體裝置（S25 Ultra + Tab S9）回饋，將主線預設導航模式由 `AA_SELF_MODE` 切換為 **`GOOGLE_MAPS_NATIVE`（原版 Google Maps 並排分割畫面）**，車機端零 Open Headunit、零 AA 開發娛樂主機、零 Root／ADB／Shizuku／付費 API 依賴。
  - 原版 Maps 啟動旗標改為 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_LAUNCH_ADJACENT | FLAG_ACTIVITY_CLEAR_TOP`（移除 `FLAG_ACTIVITY_MULTIPLE_TASK` 避免第二筆目的地產生重複 Maps Task），於 Android 10 (API 29) GMS 模擬器實證真實分割視窗（左 Maps `[0,0][635,720]` / 右 YuaNav `[645,0][1280,720]`）與任務重用。
  - 新增 `WindowMetricsAndSplitHelper`（API 30+ `WindowManager.currentWindowMetrics/maximumWindowMetrics` + API 29 回退），進入分割視窗或 `<640dp` 時自動切換純右側大字導航面板、誠實呈現系統實際分割比例並隱藏無效假比例鈕。
- **可替換多來源導航架構、融合引擎與新鮮度生命週期（[02-navigation-data-sources.md](docs/research/alpha.6/02-navigation-data-sources.md)、[03-maneuver-sequence-and-freshness.md](docs/research/alpha.6/03-maneuver-sequence-and-freshness.md)）**：
  - 於 `:navigation-core` 新增 `GuidanceDataSourceModels.kt` 與 `NavigationGuidanceFusionEngine.kt`：支援 `sessionId`／`routeRevision` 隔離、monotonic TTL、明確距離基準（`FROM_CURRENT_POSITION` / `FROM_PREVIOUS_TURN` / `UNKNOWN`）、1–3 路口序列一致性檢查、偏航立即跨所有來源清空第 2/3 轉彎、方向衝突降級、`currentRoad` 絕不冒充目標道路，且強制禁止實驗 OCR 單獨產出轉向或覆蓋原生來源。
  - 優先來源 `GoogleMapsNotificationCompanionService` 強化繁中／簡中／英文解析、圓環出口優先判定、顯式「接著／Then」第 2 轉彎、ETA、冷啟動掃描 `activeNotifications` 與有界公開 `RemoteViews` 文字備援。
  - 新增選用預設關閉之 `GoogleMapsAccessibilityDataSourceService`（`isAccessibilityTool="false"`, `canPerformGestures="false"`, `packageNames="com.google.android.apps.maps"`，強制 App 內明確告知雙重同意，嚴格被動唯讀絕不自動操作 Maps UI）。
- **原版 Maps 地圖路名放大誠實審查（[04-map-readability.md](docs/research/alpha.6/04-map-readability.md)）**：
  - 誠實標記原版 Maps 獨立路名放大為 **`BLOCKED`**（平台未開放），絕不自動更動全系統 DPI；提供右側 100/125/150/200% 原生大字面板、分割寬度建議與可復原之系統顯示設定引導。
- **自動抵達、Android 10–17 BAL 與發布安全稽核（[05-arrival-and-bal.md](docs/research/alpha.6/05-arrival-and-bal.md)、[06-compatibility-and-performance.md](docs/research/alpha.6/06-compatibility-and-performance.md)、[07-release-security.md](docs/research/alpha.6/07-release-security.md)）**：
  - 擴充 `NavigationCoordinator`（`LAUNCHING`、`INTERRUPTED`、Maps-first 啟動與 BAL 失敗通知、安全抵達與防誤判、絕不 `force-stop` Maps/AA）。

### Added & Changed
- **一次性升級遷移與 AA 實驗降格（`:ui-core` + `:headunit`）**：
  - `YuaNavAppearanceStore` 新增 `SPLIT_50_50` 與一次性 schema v6 遷移：原地升級 `alpha.5 → alpha.6` 時將舊版 `AA_SELF_MODE` 預設遷至 `GOOGLE_MAPS_NATIVE` 並顯示一次性可關閉提示橫幅，完整保留 BLE 永久配對、所有既有設定與手動切回 AA 實驗模式能力。
  - `HeadunitSettingsActivity` 以 Maps-first 重新分組，將既有 AA Self-Mode 與 21 項 Open Headunit 設定預設收合於「進階／實驗模式」區，原版 Maps 主線絕不註冊 AA 廣播或啟動 OHU。
- **右側自適應 1–3 路口面板與備援懸浮卡（`:headunit`）**：
  - `GuidancePanelCapacityPolicy` 依真實視窗寬高與字體倍率動態分配版面，確保**第 1 轉彎永遠最大且免捲動完整可見**，第 2/3 轉彎僅在空間與真實來源同時允許時顯示；備援懸浮卡改渲染 `FusedGuidanceState` 並於 API 29 實證活體顯示與乾淨清除。
- **測試、簽章與相容（`versionCode=6`）**：
  - 全 14 模組自動化測試由 64 項擴增至 **75 / 75 PASS（20 測試套件）**，雙端 `lintVitalRelease` 通過，**0 新增運行期 APK 依賴**；沿用既有正式 RSA-4096 簽章憑證（`E6:D5:86:...`）支援直接覆蓋升級 `alpha.5`。

### Known Limitations (Honest Disclosure)
- **Maps 獨立道路文字放大（T09）為 `BLOCKED`**（平台未提供獨立 API）；API 29 模擬器預載 2019 年版 Google Maps `10.16.7` 受阻於 Google 強制升級牆（`maps.gstatic.com/gmm/upgrades/index.html`），故新版 Maps 即時道路導航通知、第 2/3 轉彎道路驗證與同路線像素字高實拍誠實標記 `NOT TESTED`，待實體 Tab S9 實機驗收。
- **自動分割與抵達退出分割（T04 / T11）為 `PARTIAL`**：Android 10 全螢幕無法單靠公開旗標自動進入分割（須首次開啟多視窗），且 Android 公開 API 無法保證固定左右側、無法程式拖曳分割比例或強行關閉 OS 分割容器。
- **倉庫公開化（T20）維持 `PRIVATE`**：全數安全掃描 0 秘密外洩，僅餘舊 commit `c239e67`/`5b066fc` 4 行無密碼家目錄路徑仍待使用者明確拍板選項 A/B，不改寫歷史亦不擅自公開。

---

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
