# YuaNav `v0.1.0-alpha.8`｜04. 工作階段融合、無障礙移除、偏航與抵達規範（T01 / T05 / T06）

> 彙整自：[task-b-notifications-and-core-codex.md](agents/task-b-notifications-and-core-codex.md) 與 `alpha.7` 遺留 P2 審查 [task-b-review-opencode.md](../alpha.7/agents/task-b-review-opencode.md)。

## 1. T01 徹底移除無障礙服務

- **已移除元件**：`GoogleMapsAccessibilityDataSourceService.kt`、`GoogleMapsAccessibilityParser.kt`、`res/xml/yuanav_maps_accessibility_config.xml`、Manifest `<service>`（含 `BIND_ACCESSIBILITY_SERVICE`）、`GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY`、`ACCESSIBILITY_TTL_MS`、`EnvironmentCapabilities.accessibilityAssistEnabled`、`hasOtherLiveSource`、`accessibilitySourceConsented`/`Enabled` 公開存取器、所有 UI 按鈕／列／狀態與三語字串。
- **升級遷移（schema v6 → v8）**：幂等移除 `yuanav_appearance_prefs_v1` 中的 `pref_a11y_source_consented` 與 `pref_a11y_source_enabled`（即使備份還原帶回舊鍵亦清除），**保留 BLE 配對、顯示名稱、語言、主題、字級、導航模式與回家設定**。
- **明確保留**：YuaNav **自身 UI** 的 TalkBack `android:contentDescription` 與焦點順序（不等於使用無障礙服務讀取 Maps）。

## 2. T05 / T06 核心可靠性與 P2-1..P2-4 修復

| 項目 | 缺陷根因（`alpha.7`） | `alpha.8` 修復設計 |
| :--- | :--- | :--- |
| **P2-1** | `isPreSessionNotification` 用 wall-clock 比較 `sbn.postTime`，系統時鐘調整可能誤判 live 為 replay。 | 移除壁鐘預檢，改用 `elapsedRealtime` 單調時序＋`(key, user, postTime, normalizedContentHash)` 有界版本索引（64 筆／10 分鐘）；arrival 須同 key/user 已有接納且新鮮之非 arrival 導航狀態。 |
| **P2-2** | `onListenerConnected` 重連掃描對非 arrival 舊通知仍會寫入 live 狀態並刷新 TTL。 | 重連掃描僅寫入 snapshot 與匿名診斷，**絕不**寫入 `trackedNotification`、`latestBySource`、TTL 或 coordinator。 |
| **P2-3** | `retiredRevisions` 為無上限 `LinkedHashSet`。 | 改為 `LinkedHashMap` access-order 有界 LRU（上限 32 筆）＋ TTL 120 秒，超時／淘汰不影響 route epoch 隔離。 |
| **P2-4** | `reroutingActive` 下 `routeRevision == null` 且新路線簽章相同時會被誤拒。 | 改用單調時間＋live 序號＋通知版本邊界取代純簽章阻擋，允許真正新 live 版本立即恢復。 |

## 3. 嚴格抵達與返回邊界

- 通知消失、距離=0、GPS 接近、BLE/網路斷線、偏航或失權**絕不等同抵達**。
- 僅接受同一現行 session/generation 且具備可信前置導航狀態之明確終點訊號。
- 公開 API 無法強行關閉 OS 分割容器；依全屏返回／右窗格待命／通知備援分別驗收，嚴禁恢復有風險之 sender-side BAL setter。
- 實測更新版 Google Maps 端到端資料與本機失效延遲 p95 ≤ 1s 仍待實車／實機驗收（`NOT TESTED`）。
