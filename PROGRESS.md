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

---

## `v0.1.0-alpha.7` 啟動（HOLD 已解除）

- **時間**：2026-12-31 01:32 +08:00
- **基準核實**：
  - `main` / `origin/main`：`b60184d2678144deb76f67218be2ee9c01fc4cc2`（Tag `v0.1.0-alpha.6` → `eeb4ee6c8ea056ba07c2d0d182611b3b1157c8ae`）。
  - GitHub：`hmy0901/YuaNav`，`PUBLIC`，`AGPL-3.0-only`；保留 4 份未追蹤 Paseo 初始化文件（`YuaNav_Paseo_Master_Handoff.md`、`docs/paseo/*.md`）。
  - 主機資源：4 CPU、11 GiB RAM（目前可用 ~2.2 GiB，Swap 12 GiB）、`/data` 可用 225 GiB → **Gradle 與模擬器嚴格序列執行，輕量 AI 研究子代理平行 3–5 個**。
  - AVD：`yuanav_api29_gms`、`yuanav_api29_aosp` 均存在；倉外簽章設定 `~/.yuanav-signing/signing.properties` 存在（不讀取內容）。
  - Paseo Provider 重盤點（6 個可用）：`antigravity`、`codex`、`copilot`、`opencode`、`mistral-vibe`、**新增 `kiro`（Kiro CLI，8 模型：`auto`/`claude-sonnet-4.5`/`claude-haiku-4.5`/`deepseek-3.2`/`minimax-m2.5`/`minimax-m2.1`/`glm-5`/`qwen3-coder-next`）**；不可用：`claude`（獨立）、`pi`、`omp`、`muse`。
- **授權範圍**：`T01–T08`（核心：Maps 路名放大查證、自動分割、真實即時 1–3 轉彎、偏航清除、抵達返回、**雙端自訂 YuaNav 藍牙顯示名稱且改名免重配**、UI/懸浮備援、效能回歸）及 `v0.1.0-alpha.7`（`versionCode=7`）正式簽章公開 Prerelease 發布。
- **誠實基線**：`alpha.6` 尚未進行任何使用者實機測試，相關 V/HU 驗收項維持 `NOT TESTED`。
- **證據目錄**：`docs/research/alpha.7/`（`agents/`、`screenshots/`）。
- **Phase 1（完成 — 跨 Provider 獨立研究 Wave 1，4/4 完成）**：
  - `codex/gpt-6.2-sol` (`xhigh`) → [task-b-guidance-codex.md](docs/research/alpha.7/agents/task-b-guidance-codex.md)：靜態審查發現 **4 項 P0 + 5 項 P1**（舊事件錯綁新 session、偏航後 null-revision 跨來源回灌舊第 2/3 轉彎、抵達文字／AA 0m 誤判、舊返回通知破壞新行程、`CONTEXT_IGNORE_SECURITY` RemoteViews、繁簡英解析邊界、`loadToken()` 外等）。
  - `kiro/claude-sonnet-4.5` (`kiro_default`) → [task-a-maps-split-kiro.md](docs/research/alpha.7/agents/task-a-maps-split-kiro.md)：核實 T01/T02 五層機制與 FYT L6315/UIS7862 Android 10 三大風險，提出 5 項低風險改善建議（復原指引、Maps 版本提示、One UI App Pair 引導、WindowMetrics 防禦紀錄等）。
  - `opencode/opencode/deepseek-v4.1-flash-free` (`high`) → [task-c-ble-name-design-opencode.md](docs/research/alpha.7/agents/task-c-ble-name-design-opencode.md)：驗證 `displayName` 未納入金鑰衍生／HMAC／`identityHint6`；完成嚴格向後相容 `alpha.6` 的 Wire v2 協定設計（`PEER_METADATA_UPDATE(16)`/`SYNC(17)`、`STATUS_PING` 加密能力探測、8 欄 + `peer_meta_v1_` sidecar 原子儲存、pre-ACK 驗證與 22 個測試案例）。
  - `mistral-vibe/mistral-5-0-nano` (`high`) → [task-e-audit-mistral.md](docs/research/alpha.7/agents/task-e-audit-mistral.md)：依賴／授權／Manifest 稽核 PASS；發現雙端設定頁呼叫 `loadToken()` 繞過 `loadActiveTokenOrNull()` 守衛及 `User-Agent` 停在 `alpha.4`，並列出 13 處升版同步位置。
- **Phase 2（完成 — 平行實作與交叉審查）**：
  - `alpha7/ble-name`（`copilot/auto`）：提交 `dc2103b` → 經 `codex/gpt-6.2-sol` 2 輪安全與編譯審查（攔截 B1–B4、P1-1..P1-5、P2-1..P2-6）→ 修復提交 `5845d88`、`fdb6051`、`f54d48d`。
  - `alpha7/guidance`（`antigravity/gemini-4-neon`, `high`）：提交 `9c2208f`；`kiro/claude-sonnet-4.5` 審查中途遭遇限流（熔斷不重試），由 `opencode/opencode/deepseek-v4.1-flash-free` (`high`) 接手完成審查（**0 BLOCKER / 0 P1 / 4 P2**）。
  - `alpha7/maps-ui`（`opencode/nvidia/qwen/qwen4-35b-a3b`）：完成 3/5 檔乾淨差異（`WindowMetricsAndSplitHelper.kt`、`GitHubPrivateUpdater.kt`、`GitHubUpdaterAndVerifierTest.kt`）後歸檔，由主控套用並補齊 `AndroidManifest.xml` 與 `THIRD_PARTY_LICENSES.md`。
- **Phase 3（完成 — 主控整合、實修 Bug、全量測試與正式簽章建置）**：
  - 零衝突合併 `alpha7/ble-name` 與 `alpha7/guidance` 至 `main`；完成車機藍牙顯示名稱 UI、三處 BAL `PendingIntent` 移除 sender-side 寬鬆設定、雙端改用 `loadActiveTokenOrNull()`、強化地圖復原步驟與升版至 `0.1.0-alpha.7`（`versionCode=7`）。
  - 建置測試攔截並修復 3 處真實問題：`BleHeadunitGattServer.kt:702`（`launch` → `launchSessionJob`）、`LanHeadunitFallbackServer`（斷線引發 `acceptJob` 被取消 → `SupervisorJob` sibling launch）、`CharInfoReadCodecTest`（25 字例修正並補超長負面斷言）。
  - `./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease :headunit:assembleRelease :mobile:assembleRelease --no-daemon` → **BUILD SUCCESSFUL（98 / 98 測試 PASS，25 套件，0 失敗）**。
  - 雙端正式簽章 APK 輸出至 `dist/v0.1.0-alpha.7/`（V2 SHA-256 `E6:D5:86:...`、`versionCode=7`、`minSdk=29`、`targetSdk=37`），`APK_SCAN_HITS=0`、`WORKTREE_SECRET_HITS=0`；已移除文件內 2 處 `/home/...` 路徑改為 `~/`。
  - API 29 TCG 模擬器嘗試（`-memory 2048`）開機後 `system_server` 重啟（`Can't find service: package`），誠實標記本輪 `alpha.7` 模擬器升級為 `NOT TESTED`。
- **Phase 4（完成 — 公開 GitHub Prerelease 發布與嚴格匿名驗證）**：
  - Git commit：`788d7a8adcf6a1e50a50ca1bb9948136571e6314`（`788d7a8`），annotated tag `v0.1.0-alpha.7` 已推送至 `origin/main`。
  - Public GitHub Prerelease：`https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.7`（`prerelease: true`, `draft: false`, 3 資產：`yuanav-headunit-v0.1.0-alpha.7-release.apk`、`yuanav-mobile-v0.1.0-alpha.7-release.apk`、`SHA256SUMS.txt`）。
  - 嚴格匿名驗證（`env -i curl`，零 PAT／Cookie／Authorization Header，`x-ratelimit-limit: 60`）：Repo API `HTTP 200`（`public`, `AGPL-3.0`）、Releases API `HTTP 200`（共 7 個 Release）、3 資產匿名下載皆 `HTTP 200` 且與本機 `dist/v0.1.0-alpha.7/` 位元組一致（`BYTE_IDENTICAL=YES`）、`sha256sum -c` PASS、`apksigner` V2 憑證 `E6:D5:86:...` 與 `versionCode=7` / `minSdk=29` / `targetSdk=37` 全數核對通過。
  - **誠實邊界**：匿名 API／下載驗證不等同實體裝置 OTA；`alpha.6` 與 `alpha.7` 之 V01–V13 / HU01–HU03 實機／道路項目維持 `NOT TESTED`。
  - 已歸檔兩個已合併且乾淨的 Paseo worktree（`alpha7/ble-name`、`alpha7/guidance`）；`alpha7/maps-ui` 因含已套用至 `main` 之未提交原始工作差異，依規則未強行 `--force` 刪除。


---

## `v0.1.0-alpha.8` 啟動（全面禁用無障礙服務＋非 AGY 主導車機 UI 重製）

- **時間**：2026-12-31 13:08 +08:00
- **基準核實**：
  - `main` / `origin/main`：`d52e49d`（Tag `v0.1.0-alpha.7` → `788d7a8adcf6a1e50a50ca1bb9948136571e6314`，維持不變）。
  - GitHub：`https://github.com/hmy0901/YuaNav`，`PUBLIC`，`AGPL-3.0-only`；倉外簽章設定 `~/.yuanav-signing/signing.properties` 存在（不讀取內容）。
  - 資源：4 CPU、11 GiB RAM（可用 ~3.2 GiB，Swap 12 GiB）→ Gradle/模擬器嚴格序列，輕量 AI 研究／提案平行 5 個。
  - AVD：`yuanav_api29_gms`、`yuanav_api29_aosp`、`yuadl_api35_test` 等（另有 Android 35 system image 可用）。
  - `alpha7/maps-ui` 殘留 worktree 安全處置：比對全部 3 個已修改檔（`WindowMetricsAndSplitHelper.kt`、`GitHubPrivateUpdater.kt`、`GitHubUpdaterAndVerifierTest.kt`）與 `main` SHA-256 **100% 相同**、無未追蹤／staged 檔案；已備份原始 patch 至非公開 scratch（SHA-256 `f1c2d86c54005ca66a0121d46e78b6cdee30a8daae306474a4cd9071b64defe4`），隨後乾淨還原並透過 Paseo `archive_workspace` 移除（未使用 `--force`）。
- **新增 `alpha.7` Tab S9 實測證據（使用者提供 3 張照片並明示）**：
  - 分割畫面顯示：`PASS`（僅 Tab S9 分割顯示，非全自動分割／Android 10 PASS）。
  - 窗格順序：**`FAIL`**（YuaNav 在左、Maps 在右，約 50:50；產品期望左 Maps 60% / 右 YuaNav 40%）。
  - 通知存取：使用者明確已開啟；無障礙服務：使用者明確未開啟且**拒絕使用**（本版完全禁用無障礙服務）。
  - ETA：曾顯示 `13:15`（部分資料可讀）；第一導航步驟：**YuaNav 顯示未知**（Maps 畫面有提示）；第 2/3 步：未顯示／未驗證。
  - 原生 Maps「路線」選單：使用者手動可展開看到依序步驟、路段距離與部分匝道／車道資訊（結構參考已去敏化，公開檔一律使用假名路名）。
  - UI：使用者要求全新、簡潔、高密度、低眩光、適合車載的車機介面（**非 AGY Provider 主導設計與實作**）。
  - 地圖道路字體：無確認放大成功證據；其餘（BLE 改名、升級、OTA、偏航、抵達、通話、FYT）維持 `NOT TESTED`。
- **Wave 1 跨 Provider 平行派工（5 個不同 Provider）**：
  - Task A（`antigravity/gemini-4-neon`, `xhigh`）：T02 公開 Google Maps 路線資料／分享／官方 SDK／路線選單研究。
  - Task B（`codex/gpt-6.2-sol`, `xhigh`）：T03/T01/T05/T06 通知公開欄位、首步未知根因、匿名診斷匯出、P2-1..P2-4 修復規格與無障礙移除清單。
  - Task C（`mistral-vibe/mistral-5-0-nano`, `high`）：T04 Android 10–17 MediaProjection、本機 OCR 隱私／AGPL 授權合規獨立研究。
  - Task D1（`kiro/claude-sonnet-4.5`, `kiro_default`）：**非 AGY 獨立提案 A**（儀表式單一平面＋SVG 原型）。
  - Task D2（`opencode/opencode/deepseek-v4.1-flash-free`, `high`）：**非 AGY 獨立提案 B**（自適應方向圖示＋大字排版＋SVG 原型）。

- **Wave 1 研究＋兩獨立非 AGY 提案＋交叉評審（6/6 Provider 全部真實參與，全部完成）**：
  - Task A（`antigravity/gemini-4-neon`, `xhigh`）→ [task-a-public-route-data-neon.md](docs/research/alpha.8/agents/task-a-public-route-data-neon.md)：T02 原版 Maps 即時 `active route`/完整清單 `BLOCKED`；確認 Tab S9 左右相反係因 YuaNav 主動發起 `LAUNCH_ADJACENT` 時系統預設放左側（建議 One UI App Pair）；獨立路名放大維持 `BLOCKED`。
  - Task B（`codex/gpt-6.2-sol`, `xhigh`）→ [task-b-notifications-and-core-codex.md](docs/research/alpha.8/agents/task-b-notifications-and-core-codex.md)：定位兩項可重現缺口（`EXTRA_TEXT_LINES` 未供首步來源；無首步時有效 ETA 被 UI 隱藏），產出 T01 無障礙移除清單、T03 匿名診斷白名單規格、P2-1..P2-4 修復與 `TURN_UNAVAILABLE` 呈現契約。
  - Task C（`mistral-vibe/mistral-5-0-nano`, `high`）→ [task-c-ocr-consent-license-mistral.md](docs/research/alpha.8/agents/task-c-ocr-consent-license-mistral.md)：T04 建議 `RESEARCH ONLY`（能力 b/c `BLOCKED`，僅靜態截圖 a 可評估 Apache-2.0 Tesseract PoC，拒用專有 ML Kit），列出 14 處升版同步點與 Manifest 殘留。
  - Task D1（`kiro/claude-sonnet-4.5`, `kiro_default`）→ [proposal-a-kiro.md](docs/research/alpha.8/design/proposal-a-kiro.md)＋4 張 SVG：儀表式單一平面提案。
  - Task D2（`opencode/opencode/deepseek-v4.1-flash-free`, `high`）→ [proposal-b-opencode.md](docs/research/alpha.8/design/proposal-b-opencode.md)＋4 張 SVG：自適應非對稱排版提案（8 張 SVG 皆通過 XML 檢核且零真實私密路名）。
  - Task D-Review（`copilot/auto`）→ [task-d-ui-review-copilot.md](docs/research/alpha.8/agents/task-d-ui-review-copilot.md)：評審決議以**方案 B 為主體**＋方案 A「尚未取得轉彎資訊」明確文案；拒絕方案 A 保留可選無障礙之錯誤假設、清除方案 B 保留舊偏好欄位建議。
- **Wave 2 隔離 Git worktree 平行實作啟動（零檔案重疊）**：
  - `alpha8/core-no-a11y`（`copilot/auto`）：T01 無障礙徹底移除（Manifest/Service/Parser/Store/Core）＋T03 通知公開欄位與匿名診斷 Store＋P2-1..P2-4＋單元測試。
  - `alpha8/headunit-ui`（`codex/gpt-6.2-sol`, `high` — **非 AGY 主導**）：T07 車機端原創 UI 全面重製（方案 B 為主體＋方案 A 未知轉彎文案＋`NotificationDiagnosticsStore` 停車診斷匯出 UI＋T08 One UI App Pair 指引＋≥48dp 觸控＋零無障礙）。
- **Wave 2 整合、審查修復與全量驗證（完成）**：
  - `alpha8/core-no-a11y`（`a420cc9`，Copilot，17 檔）與 `alpha8/headunit-ui`（`dab5337`，Codex `gpt-6.2-sol` 非 AGY 主導，19 檔）零衝突合併至 `main`。
  - 獨立審查：`opencode/deepseek-v4.1-flash-free` 審查 `a420cc9` 揭露真實 3 P1 + 10 P2（主控已全數修復：P1-1..P1-3、P2-1..P2-4、P2-6..P2-9、`CallStyle` 排除）；`kiro/claude-sonnet-4.5` 審查 `dab5337` 誤查 `main`，主控已直接以 `git grep` 核實 `dab5337` UI/XML/strings 為 0 筆 Maps 無障礙殘留。
  - 測試與真實 bug 修復：`NavigationGuidanceFusionEngineTest` 巢狀 `@Test` 與重複 `aaLeft`、`GoogleMapsNotificationParser` 的 `bestInstructionLine`/`nextDistM`、`HeadunitGuidanceScroll.onMeasure` 寬高判定與 `<520dp` 防裁切壓縮 pass、`HeadunitMainActivity.renderFusedGuidance()` 驗證 `sessionGeneration` 防前行程 `ARRIVED` 劫持新行程。
  - 14 處功能性版本號與 `User-Agent` 對齊 `0.1.0-alpha.8`（`versionCode=8`）。
  - `./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease :headunit:assembleRelease :mobile:assembleRelease --no-daemon` → **`BUILD SUCCESSFUL`（`99 / 99` PASS，25 套件，0 失敗）**。
  - 正式簽章產物：`dist/v0.1.0-alpha.8/`（V2 SHA-256 `E6:D5:86:...`、`minSdk=29`、`targetSdk=37`、零 `AccessibilityService`、零 `mediaProjection`、ZIP `bad=[]`、`PRIVATE_STREET_HITS=0`）。
- **公開 GitHub Prerelease 發布與嚴格匿名驗證（完成）**：
  - Release commit：`31ed22fe9d5200dbd08d8cb4a191a0693cf32b02`（`31ed22f`），annotated tag `v0.1.0-alpha.8` 已推送至 `origin/main`。
  - Public GitHub Prerelease：`https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.8`（`prerelease: true`, `draft: false`, 3 資產）。
  - 嚴格匿名 `env -i curl`（零 PAT/Cookie/Authorization Header，`x-ratelimit-limit: 60`）：Repo API `HTTP 200`、Release API `HTTP 200`、3 資產下載皆 `HTTP 200` 且 **`BYTE_IDENTICAL=YES`**、`sha256sum -c` 通過、雙 APK V2 憑證 `e6d586e1...e9bd` 一致。
  - **誠實邊界**：匿名下載驗證不等同 App 內實機 OTA；`V01–V13` / `HU01–HU03` 仍待實體裝置與道路驗收。
  - 已乾淨歸檔移除本輪兩個已合併 worktree（`alpha8/core-no-a11y`、`alpha8/headunit-ui`，無 `--force`）。
