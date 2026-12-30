# YuaNav `v0.1.0-alpha.6` 開發進度紀錄（PROGRESS.md）

> 基準 commit：`13a2d36`（`v0.1.0-alpha.5`, `main`）
> 目標版本：`v0.1.0-alpha.6`（`versionCode = 6`）
> 核心方向變更：以**原版 Google Maps 分割畫面（左地圖＋右 YuaNav 原生大字 1–3 路口面板）**為主線，免 AA 開發娛樂主機、免 Open Headunit、免 Root/ADB/Shizuku/付費 API；AA 降格為選用實驗模式並於升級時進行一次性遷移。

---

## Phase A：基準查核、研究與能力矩陣（完成）

- **時間**：2026-12-29 13:05–13:18 +08:00
- **基準核實**：
  - Git：`main` @ `13a2d36`（clean working tree），remote `origin = https://github.com/hmy0901/YuaNav.git`，tags `v0.1.0-alpha.1`–`alpha.5`。
  - GitHub 狀態：`PRIVATE`（`isPrivate: true`），Collaborators 僅 `hmy0901`，Deploy Keys/Webhooks 皆 `0`，既有 5 個 Prerelease 完整存在；匿名 API 實測 `HTTP 404`。
  - 工具鏈：JDK `17.0.21.1`、Android SDK `platforms;android-29/34/36/37.0`、`build-tools;37.0.0`、`emulator 37.3.10`、既有倉外正式簽章設定（`~/.yuanav-signing/signing.properties`）可用；無 `/dev/kvm` ACL（嚴守規則不提權，以官方 QEMU TCG + SwiftShader 執行 `yuanav_api29_gms`）。
  - Baseline 測試：`./gradlew test --no-daemon` 全 14 模組 PASS（64/64）。
- **完成產出**：
  - 查核 Android 10–17 多視窗、BAL、`NotificationListenerService`、Google Play `AccessibilityService` (`isAccessibilityTool="false"`)、`MediaProjection` 與 Google Maps Intent 官方規範。
  - 確立可替換多來源能力矩陣與合規邊界。

---

## Phase B：Maps-First 狀態機、分割協作、資料來源與融合引擎（完成）

- **時間**：2026-12-29 13:18–13:24 +08:00
- **核心實作**：
  - `:navigation-core`：新增 `GuidanceDataSourceModels.kt`（`NavigationDataSource`、`GuidanceObservation`、`UpcomingManeuver`、`ManeuverDistanceBasis`、`TimedField`、`FusedGuidanceState`、`GuidanceCapabilityMatrix`、`GuidancePanelCapacityPolicy`）與 `NavigationGuidanceFusionEngine.kt`（`sessionId`/`routeRevision` 隔離、monotonic TTL、1–3 轉彎序列一致性、偏航跨來源清除、方向衝突降級、禁止 OCR 單獨輸出與覆蓋原生來源、`currentRoad` 不冒充目標道路）；擴充 `NavigationCoordinator.kt` 為 Maps-first 預設並加入 `LAUNCHING`、`INTERRUPTED`、`PostLaunchActionNotification`。
  - `:backend-adapter`：強化 `GoogleMapsNotificationParser.kt`（繁中／簡中／英文、圓環出口優先判定、顯式「接著／Then」第 2 轉彎、ETA、非導航過濾）；新增純被動唯讀 `GoogleMapsAccessibilityParser.kt`（頂部橫幅、接著副標、停車展開步驟 `FROM_PREVIOUS_TURN`、目前道路、底部行程列、忽略探索頁）；更新 `HeadunitEnvironmentPolicy.kt` 為 Maps-first 主線推薦並分離 `aaExperimentalAvailable`；更新 `OpenHeadunitNavContract.kt` 接入統一融合介面。
  - `:navigation-web`：更新 `LocalMapsEmbeddingProbe.kt`（移除 `FLAG_ACTIVITY_MULTIPLE_TASK`，採 `NEW_TASK | LAUNCH_ADJACENT | CLEAR_TOP` 防止重複 Maps Task）。
  - `:headunit`：新增 `WindowMetricsAndSplitHelper.kt`（API 30+ `WindowMetrics` + API 29 回退、實時分割百分比與左右窗格判定）、`GoogleMapsAccessibilityDataSourceService.kt` + `yuanav_maps_accessibility_config.xml`（`isAccessibilityTool="false"`, `canPerformGestures="false"`, 雙重同意、450ms 節流、160 節點上限）；強化 `GoogleMapsNotificationCompanionService.kt`（冷啟動 `activeNotifications` 掃描＋公開 `RemoteViews` 文字備援＋斷線隔離）；更新 `HeadunitSessionStateHolder.kt` 與 `HeadunitLinkReceiverService.kt`（新增 BAL 啟動通知，BLE v2 零妥協保留）。

---

## Phase C：自適應 1–3 路口面板、地圖可讀性、設定遷移與備援懸浮卡（完成）

- **時間**：2026-12-29 13:24–13:30 +08:00
- **核心實作**：
  - `:ui-core`：`YuaNavAppearanceStore.kt` 新增 `SPLIT_50_50`、Maps-first 預設、一次性 schema v6 升級遷移（`AA_SELF_MODE → GOOGLE_MAPS_NATIVE`，保留所有既有設定與手動切回 AA 能力）與資料來源偏好。
  - `:headunit`：重構 `HeadunitMainActivity.kt` / `activity_headunit_main.xml`（Maps-first 待機、一次性遷移橫幅、純右側分割窗格模式隱藏左側佔位舞台與假比例切換鈕、自適應 1–3 轉彎卡片保證第 1 轉彎免捲動可見）與 `HeadunitSettingsActivity.kt` / `activity_headunit_settings.xml`（Maps-first 分組、明確告知無障礙對話框、路名放大誠實引導、AA 與 21 項 OHU 設定預設收折於進階實驗區）；更新 `LargeFontNavigationOverlayService.kt` 渲染 `FusedGuidanceState` 且 Maps 主線不註冊 AA 廣播；雙端升版至 `versionCode = 6`, `versionName = "0.1.0-alpha.6"`。
- **測試與建置驗證（100% PASS）**：
  - `./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease :headunit:assembleRelease :mobile:assembleRelease --no-daemon` → **BUILD SUCCESSFUL**，**75 / 75 測試 PASS（20 測試套件，0 失敗、0 錯誤、0 略過）**，雙端 `lintVitalRelease` 通過（0 資源格式警告）。
  - 建置雙端正式簽章 APK 至 `dist/v0.1.0-alpha.6/`，核對 `apksigner` V2 憑證 SHA-256 `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` 完全吻合，**0 新增運行期 APK 依賴**。

---

## Phase D：API 29 模擬器實測、安全稽核、文件與發布（完成）

- **時間**：2026-12-29 13:30–14:52 +08:00
- **API 29 GMS 模擬器實測證據（`yuanav_api29_gms`, 3.5 GB RAM, `1280×720 @ 160dpi`, Google Maps `10.16.7`）**：
  - **T01 雙端原地升級**：`com.yuanav.headunit` `alpha.5 (v5) → alpha.6 (v6)` 原地覆蓋成功（`userId=10147`, `firstInstallTime=13:33:46`, `lastUpdateTime=13:47:27`）；`com.yuanav.mobile` `alpha.5 (v5) → alpha.6 (v6)` 原地覆蓋成功（`userId=10146`, `firstInstallTime=14:43:16`, `lastUpdateTime=14:46:33`）。
  - **T04 真實 Android 10 分割畫面**：實證 `Stack id=4 [0,0][635,720]` Google Maps 左 + `Stack id=2 [645,0][1280,720]` YuaNav 右，YuaNav 自動進入純右窗格並即時顯示 `System Split: Maps ~50% / YuaNav 50% (R)`；第二筆目的地（`flg=0x14001000`）維持分割且重用 `taskId=10`（零重複 Task）；同步證實 API 29 全螢幕發送 `LAUNCH_ADJACENT` 不會自動進入分割。
  - **Maps `10.16.7` 舊版升級牆實測發現**：預載之 2019 年版 Google Maps `10.16.7` 跳過登入後遭 Google 導向強制升級頁 `https://maps.gstatic.com/gmm/upgrades/index.html`（`net::ERR_CONNECTION_CLOSED`），故更新版真實 Maps 即時導航通知串流與同路線路名像素字高實拍誠實標記 `NOT TESTED` 待實體 Tab S9 驗收。
  - **T16 備援懸浮卡**：實證 `appop=SYSTEM_ALERT_WINDOW` 活體渲染與關閉後 `OVERLAY_CLEANLY_REMOVED`。
  - **T19 待機記憶體基準（僅代表 API 29 模擬器，絕不冒充實車）**：`TOTAL PSS = 54,840 KB (~53.6 MB)`、`SWAP = 0 KB`、`WebViews = 0`、`Views = 158`。
  - **9 張視覺檢核去敏截圖（`docs/research/alpha.6/screenshots/01`–`09`）**：全數核驗 `meta_chunks=[]`（僅 `IDAT/IEND/IHDR`）。
- **安全掃描與文件產出**：
  - 掃描工作樹、全 14 支歷代 APK（`alpha.1`–`alpha.6`）、9 張截圖與依賴皆 **0 秘密／私鑰／專有二進位外洩**；倉庫維持 `PRIVATE`（舊 commit `c239e67`/`5b066fc` 4 行無密碼家目錄路徑待使用者 A/B 拍板）。
  - 完成 7 份研究報告（`docs/research/alpha.6/01`–`07`）、`ADR-013`、`TEST_REPORT.md`、`BUILD_AND_ACCEPTANCE.md`、`CHANGELOG.md`、`README.md`、`THIRD_PARTY_LICENSES.md`。
- **阻塞／待使用者確認**：
  - 獨立放大原版 Maps 路名為平台未開放（`BLOCKED`）；
  - 倉庫公開化仍待使用者明確拍板選項 A 或選項 B；
  - 實體 Tab S9 + S25 Ultra 與實體 Android 10 車機道路實測待使用者依短版清單執行。
- **下一步**：已產出最終自包含 `YuaNav_alpha.6_Handoff.md`，執行 Git commit + annotated tag `v0.1.0-alpha.6` 並發布 GitHub Private Prerelease，移交使用者進行實體裝置驗收與公開閘門 A/B 拍板。

---

## Post-alpha.6：公開化安全終檢與正式轉為 Public（選項 A，完成）

- **時間**：2026-12-30 16:52–16:58 +08:00
- **授權**：使用者明確授權採**選項 A**（將 `hmy0901/YuaNav` 由 Private 轉為 Public，保留完整 Git 歷史、不執行 `git filter-repo`、不強制推送，接受舊歷史 `c239e67`/`5b066fc` 已揭露之 4 行非秘密家目錄路徑文字）。
- **最終安全與授權審查（0 筆未揭露敏感資訊）**：
  - 掃描全部 6 個 commits / 385 個 Git blobs、35 張非建置 PNG（`meta_chunks=[]`）、14 支歷代 APK（ZIP 條目＋二進位載荷 0 異常）、6 個 Release（22 / 22 資產 SHA-256 吻合、Release notes 0 命中）、GitHub Actions/Secrets/Vars/Environments/Issues/PRs/Webhooks/Deploy Keys 皆為 `0`、Wiki 未初始化、Collaborators 僅 `hmy0901`。
  - 核實 `LICENSE`（`AGPL-3.0-only`）、`THIRD_PARTY_LICENSES.md` 完整，並補齊根目錄 `NOTICE` 檔（純文件補件，未更動任何 App 程式碼、`versionCode`、簽章或 `alpha.6` Release）。
- **公開化與嚴格匿名驗證（`env -i`，零 PAT／Cookie／Authorization Header）**：
  - `gh repo edit hmy0901/YuaNav --visibility public` → 確認 `visibility: PUBLIC`、`isPrivate: false`。
  - 匿名 `curl` 驗證 Repository HTML（`HTTP 200`）、Repo API（`HTTP 200`）、Releases API `/releases?per_page=20`（`HTTP 200`, `x-ratelimit-limit: 60`）及匿名下載 `SHA256SUMS.txt` 與雙端 `alpha.6` APK（全數 `HTTP 200`、`sha256sum -c` PASS、與本機 `dist/v0.1.0-alpha.6/` 位元組一致、`apksigner` V2 憑證 `E6:D5:86:...` 與 `versionCode=6` 不變）。
  - 原始碼與 `./gradlew :updater:test`（6/6 PASS）確認雙端更新器支援匿名優先更新（誠實註記：匿名 API 驗證不等同實機 OTA 驗證）。
- **產出報告**：新增 [YuaNav_Public_Release_Report.md](YuaNav_Public_Release_Report.md) 與 [NOTICE](NOTICE)。
