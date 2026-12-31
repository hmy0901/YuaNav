# ADR-015：全面移除 Google Maps 無障礙服務與非 AGY 主導車機 UI 重製（v0.1.0-alpha.8）

- **狀態**：已採納（2026-12-31）
- **版本**：`v0.1.0-alpha.8`（`versionCode = 8`）
- **取代／修訂**：修訂 [ADR-013](ADR-013-native-maps-split-and-guidance-fusion.md) 中關於「選用被動無障礙資料源」的條款；保留其餘原版 Maps 分割主線、融合隔離與 AA 實驗降格原則。

## 背景

1. 使用者於 Galaxy Tab S9（Android 17）實測 `v0.1.0-alpha.7` 後明確表示「通知有開、無障礙沒開，我不要無障礙」，並指出當時畫面顯示 ETA 卻顯示第一轉彎未知，以及對舊版過多卡片、留白過大的車機 UI 不滿意。
2. 跨 Provider 獨立研究確認：在不使用無障礙、不付費、不觸碰私有介面的前提下，原版 Maps 即時 `active route` 與完整「路線」清單並無公開讀取 API；唯一合法即時文字來源僅為標準公開通知 extras（`PARTIAL`）。
3. 靜態審查亦定位出 `alpha.7` 的兩個具體缺陷：`EXTRA_TEXT_LINES` 未供首步解析；無首步時有效 ETA 會被面板隱藏或包成大字未知。

## 決策

1. **完全禁用並移除 Maps 無障礙服務（T01）**：
   - 刪除 `GoogleMapsAccessibilityDataSourceService`、`GoogleMapsAccessibilityParser`、`yuanav_maps_accessibility_config.xml`、Manifest `<service>`（`BIND_ACCESSIBILITY_SERVICE`）、`GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY` 與所有相關 UI／字串／設定存取器。
   - 升級遷移（schema v6 → v8）幂等清除舊偏好鍵 `pref_a11y_source_consented` / `pref_a11y_source_enabled`，完整保留 BLE 配對、顯示名稱、語言、主題與導航模式。
   - **保留 YuaNav 自身 UI 的 TalkBack `contentDescription`**。
2. **以標準通知＋本機匿名診斷定位真實欄位缺口（T03）**：
   - 擴充公開欄位擷取（含 `EXTRA_TEXT_LINES`、`EXTRA_SUB_TEXT`、`EXTRA_INFO_TEXT`、`EXTRA_SUMMARY_TEXT`、`tickerText`、API 36+ `shortCriticalText`）並嚴格維持零跨套件 `RemoteViews.apply()`／零 `CONTEXT_IGNORE_SECURITY`。
   - 新增預設關閉、純 RAM、上限 64 筆／32 KiB／15 分鐘留存之 `NotificationDiagnosticsStore`，僅允許使用者停車時以 SAF 匯出嚴格白名單匿名 JSON。
   - 有新鮮 ETA 但無首步時，誠實顯示真實 ETA ＋「尚未取得轉彎資訊」，隱藏假箭頭與推測文案。
3. **本機 OCR 維持 `RESEARCH ONLY`（T04）**：
   - 不引入 `MediaProjection` 或 `FOREGROUND_SERVICE_MEDIA_PROJECTION`；明確排除專有 Google ML Kit（違反 `AGPL-3.0-only` 與 `NOTICE`）。
4. **由非 AGY Provider 主導車機端原創 UI 全面重製（T07）**：
   - Kiro（方案 A）與 OpenCode DeepSeek（方案 B）各自獨立提案，Copilot 封存交叉評審後決議採**方案 B 為主體**＋方案 A「尚未取得轉彎資訊」明確文案，並由 Codex（`gpt-6.2-sol`, `high`）主導實作。
   - 保留原生 Android View/XML/Canvas（零 WebView、零新增 runtime 依賴）、全部既有功能與手機端 `alpha.7` UI；所有觸控區 ≥48×48dp。
5. **修復 P2-1..P2-4 與 T08 引導**：
   - P2-1 移除壁鐘預檢改用單調時序＋有界版本索引；P2-2 重連掃描不寫入 live；P2-3 `retiredRevisions` 改有界 LRU(32)＋TTL(120s)；P2-4 `reroutingActive` 允許同簽章新 live 版本恢復。
   - Tab S9 左右相反提供一次性 One UI App Pair 短指引（左 Maps 60% / 右 YuaNav 40%）。

## 後果與誠實邊界

- 若 Google Maps 現行版本之公開通知 extras 本身不包含首步文字或第 2/3 步，YuaNav 不會以無障礙、私有介面或合成資料捏造指令；將誠實顯示真實 ETA ＋「尚未取得轉彎資訊」。
- 實體 S25 Ultra、Tab S9（Android 17）及 FYT Android 10 車機實測仍待使用者依 `docs/BUILD_AND_ACCEPTANCE.md` 執行。
