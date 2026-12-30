# YuaNav `v0.1.0-alpha.7` 獨立自包含交接報告（Handoff Report）

> **報告日期**：2026-12-31（+08:00）
> **適用讀者**：本文件完全自包含，供下一個 Paseo / AGY / Codex 對話直接接手，無須讀取本機私密路徑或舊對話資料庫。
> **核心總評（誠實結論，不粉飾）**：
> - **T06 雙端自訂 YuaNav 藍牙顯示名稱（免重新配對、不改 OS 系統藍牙名稱）**：**已完成實作並通過 2 輪跨 Provider 審查與全量自動化測試（98/98 PASS）**；實體 S25 Ultra ↔ Tab S9 BLE 混版實測待驗收（`NOT TESTED`）。
> - **T03–T05 導航資料可信度／偏航防回灌／抵達防誤判／BAL／`Auto/1/2/3` 上限**：**已完成 Codex 審查列出之 4 項 P0 + 5 項 P1 修復並通過 OpenCode 跨 Provider 複審（0 BLOCKER / 0 P1 / 4 P2）**；更新版 Google Maps 真實道路導航資料流待實車驗收（`NOT TESTED`）。
> - **Google 平台限制**：原版 Google Maps 獨立道路名稱放大維持 **`BLOCKED`**（已加強系統顯示設定復原步驟）；Android 10 全螢幕自動進分割與 OS 分割容器強制退出維持 **`PARTIAL`**；本機 OCR 維持研究狀態（預設關）。
> - **公開發布與安全**：倉庫 `hmy0901/YuaNav` 為 `PUBLIC`、`AGPL-3.0-only`；**0 新增運行期依賴**、雙端正式簽章 V2 指紋完全一致（`E6:D5:86:...`）、`APK_SCAN_HITS=0`、`WORKTREE_SECRET_HITS=0`。

---

## 1. 版本、Git 基準、模組、簽章與產物

| 項目 | 核實值 |
| :--- | :--- |
| **Repository** | `https://github.com/hmy0901/YuaNav`（`PUBLIC`，`AGPL-3.0-only`，保留 `LICENSE`、`NOTICE`、`THIRD_PARTY_LICENSES.md`） |
| **前一版基準** | `main` @ `b60184d2678144deb76f67218be2ee9c01fc4cc2`（Tag `v0.1.0-alpha.6` → `eeb4ee6c8ea056ba07c2d0d182611b3b1157c8ae`） |
| **本版 Tag / Release** | **`v0.1.0-alpha.7`**（Public Prerelease，`versionCode=7`，`versionName="0.1.0-alpha.7"`）<br>預期 Release URL：`https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.7`（發布後以匿名 curl 驗證） |
| **套件與 SDK** | `com.yuanav.headunit` / `com.yuanav.mobile`（`minSdk=29`, `targetSdk=37`, `compileSdk=37`） |
| **正式憑證 V2 SHA-256** | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`（沿用 `alpha.2`–`alpha.6` 倉外 RSA-4096 Keystore） |
| **模組結構** | 維持既有 **14 個 Gradle 模組**（0 新增運行期依賴、0 新增測試期依賴） |
| **車機端正式 APK** | `dist/v0.1.0-alpha.7/yuanav-headunit-v0.1.0-alpha.7-release.apk`（`13,547,248 B`）<br>SHA-256：`0f21a8981d525d4c9875774f4fdbebfd8c865729f6d8f1145a2eb69e3192ff28` |
| **手機端正式 APK** | `dist/v0.1.0-alpha.7/yuanav-mobile-v0.1.0-alpha.7-release.apk`（`12,849,506 B`）<br>SHA-256：`aab8cc5afd92d1e80936b2915b40bdf4667fbbd909e73add323326cea811ea14` |
| **校驗碼清單** | `dist/v0.1.0-alpha.7/SHA256SUMS.txt` |

---

## 2. 真實跨 Provider 多智能體調度證據表（6 / 6 可用 Provider 實際參與）

> Host：`srv_umui8YanRCgA`（Paseo `0.23.0`，無遠端 Host、無 usage reporting → 額度統一標記 `unknown`）。三個原有導入歷史對話全程唯讀保留未動。

| 階段 | 任務 | Provider / Model（Effort） | Worktree / Branch / Commit | 狀態與實際產出 |
| :--- | :--- | :--- | :--- | :--- |
| Wave 1 研究 | Task A（T01/T02 Maps/Split/FYT） | `kiro` / `claude-sonnet-4.5` (`kiro_default`) | 主工作區唯讀 | **完成** → [task-a-maps-split-kiro.md](docs/research/alpha.7/agents/task-a-maps-split-kiro.md)（*註：主控覆核修正其誤寫 Tab S9 為 Android 15 及 `values-zh-rTW` 路徑之細節*） |
| Wave 1 研究 | Task B（T03–T05 導航／BAL 審查） | `codex` / `gpt-6.2-sol` (`xhigh`) | 主工作區唯讀 | **完成** → [task-b-guidance-codex.md](docs/research/alpha.7/agents/task-b-guidance-codex.md)（抓出 **4 P0 + 5 P1** 真實缺陷） |
| Wave 1 設計 | Task C-Design（T06 協定與混版） | `opencode` / `opencode/deepseek-v4.1-flash-free` (`high`) | 主工作區唯讀 | **完成** → [task-c-ble-name-design-opencode.md](docs/research/alpha.7/agents/task-c-ble-name-design-opencode.md)（`$0.00`；確認 `SessionAuthPayload` 忽略尾端、8 欄 sidecar、pre-ACK 與 22 測例） |
| Wave 1 稽核 | Task E-Prep（授權/Manifest/OTA） | `mistral-vibe` / `mistral-5-0-nano` (`high`) | 主工作區唯讀 | **完成** → [task-e-audit-mistral.md](docs/research/alpha.7/agents/task-e-audit-mistral.md)（抓出 `loadToken()` 繞過守衛、`User-Agent` 過舊、13 處升版清單） |
| Wave 2 實作 | Task C（T06 BLE 顯示名稱） | `copilot` / `auto` (`allow-all`) | `alpha7/ble-name` (`dc2103b` → `5845d88` → `fdb6051` → `f54d48d`) | **完成（含 2 輪修復）** → [task-c-impl-copilot.md](docs/research/alpha.7/agents/task-c-impl-copilot.md) |
| Wave 2 實作 | Task B（T03–T05 P0/P1 + Auto/1/2/3） | `antigravity` / `gemini-4-neon` (`high`) | `alpha7/guidance` (`9c2208f`) | **完成** → [task-b-impl-neon.md](docs/research/alpha.7/agents/task-b-impl-neon.md) |
| Wave 2 實作 | Task D（Updater/SplitHelper/註解） | `opencode` / `nvidia/qwen/qwen4-35b-a3b` (`default`) | `alpha7/maps-ui`（未 commit，已套用 3/5 乾淨差異） | **部分完成後歸檔**（`$0.00`；耗時 >40m，主控套用其已完成的 3 檔差異並補完 `AndroidManifest.xml` 與 `THIRD_PARTY_LICENSES.md`） |
| 交叉審查 | Task C-Review（跨 Provider 審查 `dc2103b` & 複審 `fdb6051`） | `codex` / `gpt-6.2-sol` (`high`) | 主工作區唯讀 | **完成（2 輪）** → [task-c-review-codex.md](docs/research/alpha.7/agents/task-c-review-codex.md)（阻攔 Kotlin 2.2.10 編譯錯、BLE busy、LAN 自等 ACK、rev 回滾與 LAN 首配非原子） |
| 交叉審查 | Task B-Review（嘗試審查 `9c2208f`） | `kiro` / `claude-sonnet-4.5` | 主工作區唯讀 | **限流中斷（已記錄）**（`The request was throttled by the service`；依熔斷規範不重試） |
| 交叉審查 | Task B-Review（接手完成 `9c2208f`） | `opencode` / `opencode/deepseek-v4.1-flash-free` (`high`) | 主工作區唯讀 | **完成** → [task-b-review-opencode.md](docs/research/alpha.7/agents/task-b-review-opencode.md)（`$0.00`；0 BLOCKER / 0 P1 / 4 P2，三語各 283 keys 全齊） |
| 主控整合 | 接線／修 bug／測試／簽章／發布 | `antigravity` / `gemini-helium` (`high`) | `main` | 完成整合（零衝突）、修復 `BleHeadunitGattServer:702`、`LanHeadunitFallbackServer` `acceptJob` 取消 bug、`CharInfoReadCodecTest` 超長字例、接通車機名稱 UI／3 BAL setters／`loadActiveTokenOrNull()`／升版 `7` |

> **註**：`claude`（獨立 Provider）、`pi`、`omp`、`muse` 仍為 `unavailable`；未虛構任何未發生之調度。

---

## 3. 新架構決策與重要修正（[ADR-014](docs/research/adr/ADR-014-display-name-sync-and-guidance-hardening.md)）

- **T06 名稱協定**：維持 Wire v2、零改 `ProtocolCrypto.kt` / `identity_id` / `identityHint6` / `masterPairKey` / `BluetoothAdapter.setName`；新增 `DisplayNameRules`、`PeerMetadataPayload`、`MessageType(16/17)`、`STATUS_PING(6)` 加密能力探測、`peer_meta_v1_` sidecar（保留 8 欄 `alpha.6` 相容）、process-wide 共用鎖、`commit()` 失敗記憶體還原、LAN `PAIR_COMMIT` 驗證＋落盤成功才回 ACK、以及 `LanHeadunitFallbackServer` `SupervisorJob` sibling client handler。
- **T03–T05 導航與 BAL**：`GuidanceSessionToken` 工作階段隔離、移除 `CONTEXT_IGNORE_SECURITY` 與跨套件 `RemoteViews.apply()`、被動無障礙精確視窗與資源預算、`routeEpoch`/`retiredRevisions`、`routeRevision == null` 禁跨來源借用、嚴格繁簡英解析與抵達文案、`GpsStatus.Unknown`/`NetworkStatus.UNKNOWN`、`(generation, returnEventId)` 返回防誤殺、移除三處建立端 sender-side BAL setter、`FollowTurnDisplayLimit`（`AUTO/1/2/3`）。
- **T01/T02/Updater**：加強地圖可讀性對話框之完整復原步驟；`WindowMetricsAndSplitHelper` 細化例外分類日誌與平台邊界說明；雙端設定頁 `loadToken() → loadActiveTokenOrNull()`；`OkHttpGitHubUpdaterTransport` `User-Agent` 參數化對齊 `0.1.0-alpha.7`；Manifest `ACCESS_LOCAL_NETWORK` 註解改為 API 36。

---

## 4. 驗證狀態與誠實邊界（詳見 [docs/TEST_REPORT.md](docs/TEST_REPORT.md)）

- **自動化測試**：**98 / 98 PASS（25 套件，0 失敗、0 錯誤、0 略過）**；雙端 `lintVitalRelease` PASS。
- **API 29 模擬器嘗試紀錄（誠實揭露）**：本輪嘗試以 `-memory 2048` 啟動 `yuanav_api29_gms`（TCG 無 KVM）測試 `alpha.6 → alpha.7` 原地升級，開機完成後 `system_server` 出現 `Can't find service: package`（軟體模擬記憶體不足／watchdog 重啟），因此**本輪 `alpha.7` 模擬器升級與新截圖誠實標記 `NOT TESTED`**（不偽造截圖、不拿 `alpha.6` 冒充 `alpha.7`）。
- **使用者實機狀態**：`v0.1.0-alpha.6` 與 `v0.1.0-alpha.7` 皆尚未完成實體 S25 Ultra + Tab S9（Android 17）+ FYT L6315 / UIS7862（Android 10）道路測試；所有 **V01–V13、HU01–HU03** 項目維持空白待填（見 [docs/BUILD_AND_ACCEPTANCE.md](docs/BUILD_AND_ACCEPTANCE.md)）。
- **已記錄之非阻塞 P2（後續依實車樣本收斂）**：`isPreSessionNotification` 壁鐘邊界、`retiredRevisions` LRU 上限、`reroutingActive` 同簽章恢復（詳見 [task-b-review-opencode.md](docs/research/alpha.7/agents/task-b-review-opencode.md)）。

---

## 5. 下一版（`alpha.8`）建議方向

1. **首要輸入**：依 [docs/BUILD_AND_ACCEPTANCE.md](docs/BUILD_AND_ACCEPTANCE.md) 收集 S25 Ultra + Tab S9（Android 17）實測 V01–V13（尤其更新版 Google Maps 真實通知原文、改名與 `alpha.6↔alpha.7` 混版、免 PAT 實機 OTA、同路線 100/150/200% 截圖）與 FYT Android 10 車機診斷（HU01–HU03）。
2. **後續精準調整**：依實測通知／無障礙樣本微調繁簡英 parser、收斂 4 項非阻塞 P2，並視需要實作「已配對對端本地別名」與更完整的 `CHAR_INFO_READ` 待驗證提示 UI。
