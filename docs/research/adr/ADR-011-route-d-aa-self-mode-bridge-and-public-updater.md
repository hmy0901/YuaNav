# ADR-011：Route D 本機 AA Self-Mode 外部橋接、車機橫向座艙重製與公開匿名 Release 更新器

- **日期**：2026-12-27
- **狀態**：已採納（`v0.1.0-alpha.4`）

## 1. 背景與實證結論
經 2026-12-27 於官方 Android 10 (API 29) Google APIs 映像（含 `Maps 10.16.7`、`Android Auto 4.3.591848`）及 `andreknieriem/open-headunit`（`dedd4b1eda79`, `AGPL-3.0`）實源核實與未修改建置：
1. **路線 A / B（無 AA 獨立啟動 Google Maps 車用 UI / 最小 `androidx.car.app` Host）確認 `BLOCKED`**：`com.google.android.apps.maps` 未實作 `androidx.car.app.CarAppService`，其車用投影 UI 封裝於專有 `GmmCarProjectionService`（須 GMS Car / Gearhead Binder，外部呼叫無視窗並逾時回收）。
2. **路線 C（在 YuaNav 內嵌最小 AAP 接收端）確認 `BLOCKED`（合規 + 協定雙重限制）**：AAP mTLS 依賴 `Google-Android-Reference` 憑證私鑰（禁止散布於 YuaNav 公開倉），且 `DISPLAY_TYPE_MAIN` 無法省略 AA 桌面框。
3. **路線 E（AAOS 原生 Maps）確認 `BLOCKED`**：屬 OEM 商業 GAS 授權，不可合法移植。
4. **路線 D（本機 AA Self-Mode 外部橋接）為目前唯一可合法取得真正 Google Maps AA 車用介面且不依賴手機投影之備案**，並可透過 Open Headunit 公開且使用者授權之 `NAVIGATION_UPDATE` 廣播取得來自 AA Channel 10 (`ID_NAV`) 之真實結構化導航欄位。

## 2. 架構決策
1. **零 Google 私鑰、零專有二進位之 Route D 外部橋接（`HeadunitEnvironmentPolicy` + `OpenHeadunitNavContract` + `OpenHeadunitBridge`）**：
   - 於 `:backend-adapter` 新增純 Kotlin、可完整單元測試之環境能力分級引擎與 Open Headunit 公開 Intent/Channel 10 結構化遙測解析器（`DataMode.ANDROID_AUTO_SELF_MODE_BRIDGE`），明確維持 `AGPL-3.0-only` 純淨度。
   - 僅顯示真實可取得欄位（下一轉向、距離、目標路名、**目前道路**、目的地、圓環出口、總剩餘距離／時間與 **ETA**）；缺漏欄位（下下轉向、車道引導）保持 `null`（顯示未知／隱藏），收到 STOP 或逾時 30 秒立即清除。
   - 明確標示此模式為「本機 AA Self-Mode 備案（需本機 GMS + Maps + AA + 使用者另裝 Open Headunit；Android 10 AA 16.4+ / AA 17.4+ 重啟須手動開 `127.0.0.1:5277` Headunit Server）」，絕不冒充免 AA 獨立車用 UI。
   - 完整保留 Route F1（分割畫面 `FLAG_ACTIVITY_LAUNCH_ADJACENT`、原版 Maps 跳轉與修復主題/主執行緒之備援懸浮卡）。
2. **車機橫向座艙 UI 全面重製（保留手機端 alpha.3 UI）**：
   - 以低眩光深色座艙配色（`#0B1016` / `#131B24`）、54dp 精簡頂列、雙區待機儀表板（即時呈現 GMS/Maps/AA/OHU 環境矩陣）、2×2 大觸控啟動磚與「無有效遙測時呈現平靜等待卡、有真實事件時呈現高對比大字導航卡」重構車機端，支援 100/125/150% 字級、四語系、深淺主題與 `65:35 / 60:40 / 70:30 / 100%` 版面。
3. **公開倉庫免 PAT 匿名自動更新（`:updater`）**：
   - 改寫 `GitHubPrivateUpdater` 與 `OkHttpGitHubUpdaterTransport` 預設以匿名 HTTPS 查詢 `/repos/hmy0901/YuaNav/releases?per_page=20`（絕不用排除 prerelease 的 `/releases/latest`），明確區分 `ALPHA / BETA / STABLE` 頻道，支援單次短退避重試、離線／速率限制偵測、`browser_download_url` 公開資產下載、嚴格 GitHub 網域白名單與跨網域零 Auth 標頭外洩。
   - 保留 `SHA256SUMS.txt`、套件 ID、`versionCode` 防降級、`minSdk` 與正式簽章憑證（`E6:D5:86:...`）全套校驗，並提供安全清除本機舊版 Private PAT 功能（不遠端撤銷使用者 Token）。
