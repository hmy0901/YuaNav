# YuaNav — 待辦事項、優先級與技術阻礙（Backlog）

> **更新日期**：2026-12-31（+08:00）
> **目前狀態**：**`v0.1.0-alpha.8`（`versionCode=8`）已完成跨 Provider 開發、非 AGY 車機 UI 重製、無障礙服務徹底移除、全量測試（99/99 PASS）與正式簽章建置**，準備發布 Public Prerelease。
> **誠實狀態提醒**：`alpha.7` 已取得 3 張 Tab S9 分割實拍（分割顯示 PASS、左右相反 50:50 FAIL、無障礙拒開、ETA 可讀但首步未知）；其餘 `alpha.8` V01–V13、HU01–HU03 實機項仍維持 `NOT TESTED`。

---

## 0. 當前前置閘門（開發與實機驗收）

- [ ] 使用者完成並回報 **`v0.1.0-alpha.7`（含 `alpha.6` 主線）實機測試結果**（Galaxy S25 Ultra + Galaxy Tab S9 Android 17；若有實體 FYT Android 10 車機一併回報）。清單見 [docs/BUILD_AND_ACCEPTANCE.md](../BUILD_AND_ACCEPTANCE.md)。

---

## 1. 核心待解決問題清單（共 8 項）

| # | 待辦項目 | 優先級 | 目前狀態（`alpha.7`） | 已知阻礙與技術證據 | 責任方／審查 | 解除阻塞／驗收所需輸入 |
| :---: | :--- | :---: | :---: | :--- | :--- | :--- |
| **B1** | **Google Maps 原生 App 與 YuaNav 自動分割畫面** | **P0** | **`PARTIAL`** | • API 29 已實證真實分割與第二筆重用（零重複 Task），但 Android 10 全螢幕發送 `LAUNCH_ADJACENT` 不會自動進分割；公開 API 不保證固定左右順序與比例。<br>• `alpha.7` 已改善 `WindowMetricsAndSplitHelper` 平台邊界說明、例外分類日誌與 API 29 防禦。 | `kiro/claude-sonnet-4.5` + `opencode/nvidia/qwen/qwen4-35b-a3b`（整合） | Tab S9 Android 17 實測 `LAUNCH_ADJACENT` 與 One UI App Pair 步驟數（V05）。 |
| **B2** | **Google Maps 地圖道路名稱放大** | **P0** | **`BLOCKED`**（獨立路名 API）<br>右面板 100–200% `PASS` | • 原版 Maps 未提供第三方獨立放大路名字級 API（`04-map-readability.md`、`task-a-maps-split-kiro.md`）。<br>• `alpha.7` 強化了系統顯示大小之**完整安全復原步驟**；絕不自動修改全系統 DPI。 | `kiro/claude-sonnet-4.5` + 主控 | Tab S9 更新版 Maps 同路線 60:40 三組對照實拍（V07）。 |
| **B3** | **真實即時取得後續 1～3 個轉彎資訊** | **P0** | **`PARTIAL`** / **`NOT TESTED`**（實車） | • `alpha.7` 已移除 `CONTEXT_IGNORE_SECURITY` 跨套件 `RemoteViews` inflate、收緊無障礙視窗匹配與資源上限、強化繁簡英解析（距離優先、`Then` 單字邊界、匝道方向、千分位／溢位／ETA）、並新增 **`Auto / 1 / 2 / 3`** 轉彎顯示上限。<br>• 本機 OCR 維持研究狀態（預設關閉）。 | `codex/gpt-6.2-sol`（審查）→ `antigravity/gemini-4-neon`（實作）→ `opencode/deepseek-v4.1-flash-free`（交叉審查） | 實車更新版 Maps 真實導航通知原文與（選用）無障礙節點樣本（V08）。 |
| **B4** | **偏航後正確清除及更新路線資訊** | **P0** | **`PARTIAL`** / **`NOT TESTED`**（實車） | • `alpha.7` 已落地 `GuidanceSessionToken`、`routeEpoch`、`retiredRevisions`、`routeRevision == null` 時停用跨來源借用與游離快取第 2/3 步、以及真實畫面統一只讀 `FusedGuidanceState`。<br>• 非阻塞 P2：`retiredRevisions` 上限 LRU、`reroutingActive` 同簽章恢復。 | 同 B3 | 實車偏航與改目的地測試（V09）。 |
| **B5** | **抵達後自動返回 YuaNav 主畫面** | **P1** | **`PARTIAL`** / **`NOT TESTED`**（實車） | • `alpha.7` 已收緊繁簡英抵達文案（拒否定／中途站／接近／過往行程）、移除滑掉捷徑、AA `0 m`/通用停止不誤判、新增 `GpsStatus.Unknown` / `NetworkStatus.UNKNOWN`、`ACTION_RETURN_HOME` 雙重驗證 `(generation, returnEventId)`，並移除 `HeadunitLinkReceiverService` 三處 API 34+ sender-side BAL setter。<br>• 平台限制：公開 API 無法強行關閉 OS 分割容器。 | 同 B3 + 主控整合 | Tab S9 Android 17 抵達與 BAL 通知實測（V10）。 |
| **B6** | **Android 10 實體車機相容性** | **P1** | **`NOT TESTED`**（實體硬體） | • 已彙整 YuaLauncher FYT L6315 / UIS7862 唯讀參考特徵（`ums512_1h10_Natv`、`hasAutomotiveFeature=false`、`com.syu.ms` / `com.syu.fourcamera2`），並確認 API 29 預載 Maps `10.16.7` 升級牆風險。 | `kiro/claude-sonnet-4.5` + 主控 | 實體 FYT Android 10 車機診斷與 30 分鐘體驗（HU01–HU03）。 |
| **B7** | **手機端及車機端藍牙顯示名稱自訂，修改後不需重新配對** | **P1** | **`PASS`（自動化＋單元／LAN 整合）** / **`NOT TESTED`（實體 BLE）** | • **`alpha.7` 已完整實作**（ADR-014）：`DisplayNameRules`、`PeerMetadataPayload`、`MessageType(16/17)`、`STATUS_PING` 加密能力探測、`LocalDisplayNameStore`、`peer_meta_v1_` sidecar（保留 `alpha.6` 8 欄記錄、process-wide 共用鎖、`commit()` 失敗還原）、BLE/LAN 動態同步、雙端設定 UI、同名 ID hint 區分、LAN `PAIR_COMMIT` 落盤原子性與 `acceptJob` 修復；零呼叫 `BluetoothAdapter.setName`。 | `opencode/deepseek-v4.1-flash-free`（設計）→ `copilot/auto`（實作＋2 輪修復）→ `codex/gpt-6.2-sol`（2 輪審查）→ 主控整合 | S25 Ultra ↔ Tab S9 實機改名、離線同步、混版與同名測試（V02–V04）。 |
| **B8** | **公開 Repository 後的免 PAT 實機 OTA 升級驗證** | **P1** | **匿名 API PASS** / **實機 OTA `NOT TESTED`** | • `alpha.7` 修復雙端設定頁 `loadToken() → loadActiveTokenOrNull()` 政策一致性並參數化 `User-Agent: YuaNav-Updater/0.1.0-alpha.7`。<br>• 發布後將再次執行 `env -i curl` 匿名下載三資產驗證；App 內實機 OTA 仍待 S25 Ultra + Tab S9 驗收。 | `mistral-vibe/mistral-5-0-nano`（稽核）→ 主控整合 | S25 Ultra + Tab S9 實機 `alpha.6 → alpha.7` 免 PAT OTA 實測（V01、V13）。 |

---

## 2. 順帶記錄之低風險技術債（後續迭代觀察）

| 項目 | 來源位置 | 說明 | 優先級 |
| :--- | :--- | :--- | :---: |
| **Updater `User-Agent` 版本字串對齊** | `GitHubPrivateUpdater.kt` | **已在 `alpha.7` 結案**（改為參數化預設 `0.1.0-alpha.7`）。 | **已結案** |
| **公開歷史路徑紀錄（選項 A 已接受）** | `YuaNav_Public_Release_Report.md` | 舊歷史 `c239e67`/`5b066fc` 之 4 行無密碼家目錄路徑文字已獲選項 A 接受。 | **已結案** |
| **`isPreSessionNotification` 壁鐘邊界／`retiredRevisions` LRU／`reroutingActive` 同簽章恢復** | `task-b-review-opencode.md` | 4 項非阻塞 P2，待取得真實新版 Maps 實車事件樣本後一併精準收斂。 | **P2** |
| **800×480 左側底部 2 輔助連結需捲動** | `docs/research/alpha.6/06-compatibility-and-performance.md` | 核心導航與 4 主按鈕皆免捲動可見；視實體小車機回饋決定是否微調。 | **P3** |
