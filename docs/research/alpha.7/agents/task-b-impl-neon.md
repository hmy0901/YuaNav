# YuaNav v0.1.0-alpha.7｜Task B（T03/T04/T05）實作摘要報告

- **分支 / Worktree**：`alpha7/guidance`（`/home/mikeyuan/.paseo/worktrees/0utk5mao/alpha7-guidance`）
- **對齊審查基準**：`/data/Antigravity/YuaNav/docs/research/alpha.7/agents/task-b-guidance-codex.md`
- **建置／模擬器狀態**：依工作規範未於本 worktree 執行 Gradle 建置或模擬器，待主控整合後統一建置與驗證；已執行 XML 良構檢查、Kotlin 括號平衡檢查、SPDX 檔頭檢查、禁止檔案邊界核對與靜態型別人工覆核。

## 實作項目總覽

### 1. P0-1 事件歸戶與工作階段隔離
- **`headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSessionStateHolder.kt`**
  - 新增 `GuidanceSessionToken`（含 `sessionId`、`coordinatorGeneration`、`telemetryEpoch`、`startedMonotonicMs`、`startedWallClockMs`、`activeProvider`、`accepting`）與內部同步鎖 `stateLock`，序列化所有寫入與清除流程。
  - `clearSessionTelemetry()` 遞增 `telemetryEpoch`、清空引擎與 `latestCompanionGuidance` / `latestAaTelemetry`，拒絕任何舊 token 的延遲回呼。
  - `resetToIdle()` 遞增 `telemetryEpoch` 並呼叫 `fusionEngine.closeSession()` 關閉引擎接收入口；手動檢視模式透過 `ensureManualObservationSession()` 顯式開啟觀察 session。
  - 新增所有權綁定之 `setFusedGuidanceListener(owner, ...)` / `clearFusedGuidanceListener(owner)`，防止舊 Activity 銷毀時誤清重建後的新 listener。
- **`headunit/src/main/kotlin/com/yuanav/headunit/GoogleMapsNotificationCompanionService.kt`**
  - 事件入口先捕獲 `GuidanceSessionToken`，並追蹤 `TrackedNotificationMeta`（`key`、`userHash`、`postTime`、`sessionId`、`coordinatorGeneration`、`telemetryEpoch`）。
  - 冷啟動／重連掃描（`onListenerConnected`）檢查 `isPreSessionNotification(postTime, token)` 與既有通知鍵去重，絕不將舊 session A 的通知重標成新 session B 並觸發抵達。
  - **P1-1**：完全移除 `CONTEXT_IGNORE_SECURITY` 與跨套件 `RemoteViews.apply()` 備援路徑；改為僅讀標準公開 extras 並優先取非空白值（防止空白 big extras 遮蔽基本欄位），修正 KDoc 不再虛稱支援 MessagingStyle 或 RemoteViews。
- **`headunit/src/main/kotlin/com/yuanav/headunit/GoogleMapsAccessibilityDataSourceService.kt`**
  - 入口即捕獲 `GuidanceSessionToken` 與 `event.windowId`。
  - **P1-3**：`findMapsRootNode(targetWindowId)` 優先匹配 `TYPE_APPLICATION` 且 `w.id == event.windowId` 之 Maps 視窗；加入 `TraversalBudget` 限制總走訪節點數（`MAX_VISITED_NODES = 240`）、快照數（160）、總字元數（4096）、單節點字長（160）、掃描時限（120 ms），過濾不可見與非 Maps 子節點，達 `MAX_DEPTH` 即停取 child；冷卻節流改為合併最新事件並於冷卻後補一次 trailing scan（執行前重驗同意與 session token），避免遺失最終偏航／抵達畫面。
- **`navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationCoordinator.kt`**
  - 導航中多筆替換分享各自配發獨立遞增 `resolveGeneration` 並記錄 `pendingReplacementShareId`；`onDestinationResolved()` 與 `onReplaceConfirmationDecision()` 雙重驗證 `resolveGeneration` 與 `shareId`，防止較慢的舊替換解析覆蓋較新目的地。
  - `HeadunitMainActivity.kt` 所有手動開啟 Maps 按鈕收斂經由 `startOrFocusNativeMapsViaCoordinator()` 進入協調器建立正式 session；AA 廣播接收限定於 AA 模式啟用時才消費，並以 `isAaReceiverOwnedByMainActivity` 避免與 `LargeFontNavigationOverlayService` 重複寫入。

### 2. P0-2 偏航後防舊第 2/3 轉彎回灌與 P1-4 局部／全部過期分離
- **`navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngine.kt`**
  - 建立統一的路線失效函式 `invalidateRouteSequence(markRerouting, boundaryMonotonicMs)`，遞增本機 `routeEpoch`、清除所有來源舊 `maneuvers` 與抵達旗標、記錄偏航前步驟簽章並標記 `reroutingActive`。
  - `onReroutingDetected()` 經由 `invalidateRouteSequence()` 立即清空所有來源舊步驟並進入重算態。
  - 拒絕早於 `routeEpoch`、早於重算界線、同來源時間倒序、已退役 `retiredRevisions`（`A → B → 延遲 A`）、以及無 revision 下重播偏航前舊畫面序列的觀測。
  - **當 `routeRevision == null` 時停用跨來源借用與游離快取第 2/3 步**，僅採當下同一筆可信觀測的完整序列；僅在明確非空同 `routeRevision` 且同 `routeEpoch` 才啟用快取／跨來源序列融合。
  - 同時方向衝突檢查覆蓋所有新鮮來源配對（含三來源情境）；`enrichFirstManeuver()` 先以 `isProvenSameStepForEnrichment()` 驗證同步驟才補欄位。
  - **P1-4**：於 `FusedGuidanceState` 新增 `routeEpoch` 與 `allTrustedExpired`，區分局部來源過期（`staleCleared = true, allTrustedExpired = false`，持續保留有效第一路口）與所有可信來源皆過期（`allTrustedExpired = true`），且連續 `evaluate()` 結果穩定不被渲染先消耗。
- **`headunit/src/main/kotlin/com/yuanav/headunit/HeadunitMainActivity.kt` & `LargeFontNavigationOverlayService.kt`**
  - 兩處真實導航渲染入口統一只讀權威 `FusedGuidanceState`，移除直接讀取 `latestCompanionGuidance` / `latestAaTelemetry` 繞過融合引擎、偏航清除與上限設定的 legacy snapshot 回退路徑。

### 3. P0-3 抵達防誤判與 P1-2 多語系解析硬化
- **`backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleMapsNotificationParser.kt` & `GoogleMapsAccessibilityParser.kt`**
  - 硬化 `isExplicitArrivalText()`：拒絕否定句（`Not yet arrived`、`尚未抵達`）、中途站／途經點（`您已抵達中途站`、`您已到达第一个途经点`、`stop 1`）、接近詞（`即將抵達`、`Approaching`）與過往行程描述（`Last trip: Arrived at ...`）；無障礙抵達卡不再捏造 `distanceMeters = 0`。
  - 距離優先權改為「標題優先，標題無距離時讀首步正文」；修復繁簡英 `Then` 單字邊界（不誤切 `Thenard Road`）、標題內 `Then` 分離、連續 `Then` 截斷取首段、拒絕非導航尾句；保護 `Onslow Rd` / `後埔路` 原名。
  - 轉向偵測將明確左右匝道（如 `靠右上匝道`、`向左驶入匝道`）置於一般 `靠左`/`靠右` 之前；未指明側向的匝道／迴轉回傳 `UNKNOWN`；過濾否定句（`Do not turn left`）與路名（`Head Road`）。
  - 支援全形數字／NBSP、`1,200 m` / `1,234.5 m` 千分位、`1,2 km` 歐式小數、拒絕 `-50 m`、`0.3 m` 保留為 `1 m`（不截為 `0`）、支援單獨小時 `1 hr` 與 `Long` 溢位檢查、嚴格驗證 ETA 時分範圍（拒絕 `12:99`）。
- **`GoogleMapsNotificationCompanionService.kt` & `NavigationCoordinator.kt` & `OpenHeadunitNavContract.kt`**
  - `trackedNotification == null` 時絕不以移除通知結束導航；覆寫 API 26+ `onNotificationRemoved(sbn, rankingMap, reason)` 記錄移除原因但不推論抵達。
  - 刪除 `lastMapsExplicitArrivalMs`＋通知移除捷徑；重複抵達去重；重算優先於抵達並取消倒數；AA `EVENT_DESTINATION` 不再因 `0 m` 或接近後泛用 `isStopSignal` 誤判抵達。
- **`navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationModels.kt`**
  - 擴充 `GpsStatus.Unknown` 與 `NetworkStatus.UNKNOWN`；`NavigationGuidanceFusionEngine.toNavigationSnapshot()`、`GoogleMapsNotificationParser.toSnapshot()`、`OpenHeadunitNavContract.toSnapshot()` 改為誠實標示未知，不再硬填 `GpsStatus.Locked` / `NetworkStatus.ONLINE`。

### 4. P0-4 舊返回動作防誤殺、Activity 重建與 P1-5 BAL 合規
- `NavigationCoordinator` 雙時鐘隔離（壁鐘判分享過期、單調時鐘判倒數 deadline），維護一次性 `returnEventId`、`returnDeadlineMonotonicMs` 與 `onReturnHomeActionTapped(generation, returnEventId)`，並新增 `onCancelReturnCountdown()`。
- `HeadunitMainActivity` 將返回倒數同步寫入 `HeadunitSessionStateHolder`，`onResume()` 自動恢復未到期倒數、不重複觸發返回；`ACTION_RETURN_HOME` 嚴格校驗 `(generation, returnEventId)`，過期 Session A 返回通知點擊時僅維持現況、絕不清除新 Session B；`onDestroy()` 依所有權安全釋放所有靜態回呼。
- 修正可見性判定為 `isActivityStarted && (isActivityResumed || isInMultiWindowMode)`（不再以 `isInMultiWindowMode` 單獨當可見證明），啟動 Maps/AA 前重驗可見性，背景時發送可執行 `ACTION_RESUME_PENDING_LAUNCH` 的 BAL 合規通知（不使用 sender-side 寬鬆 BAL setter，並先檢核 `POST_NOTIFICATIONS` 與通知啟用狀態）。

### 5. T03 右側面板 Auto / 1 / 2 / 3 轉彎上限設定
- `ui-core/src/main/kotlin/com/yuanav/ui/YuaNavAppearanceStore.kt`：新增 `FollowTurnDisplayLimit`（`AUTO`, `ONE`, `TWO`, `THREE`），從舊 `showUpToThreeManeuvers` 無縫遷移（`false → ONE`、`true/缺省 → AUTO`），損毀值回退 `AUTO`，重設寫回 `AUTO`。
- `navigation-core/src/main/kotlin/com/yuanav/navigation/GuidanceDataSourceModels.kt`：`PanelBudget` 尾端新增 `maxManeuvers: Int = 3`，嚴格約束第 2/3 卡顯示條件。
- `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSettingsActivity.kt`、`HeadunitMainActivity.kt` 與三語 `strings.xml`（`values`、`values-zh-rCN`、`values-en`）：將 `rowHuMultiManeuvers` 改為 `Auto / 1 / 2 / 3` 單選並即時套用於 `renderFusedGuidance()`（未觸碰藍牙名稱列，避免與 `alpha7/ble-name` 衝突）。

### 6. 自動化回歸測試補強
- `navigation-core/src/test/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngineTest.kt`
- `navigation-core/src/test/kotlin/com/yuanav/navigation/NavigationCoordinatorTest.kt`
- `backend-adapter/src/test/kotlin/com/yuanav/backend/MapsGuidanceParsersTest.kt`
- `ui-core/src/test/kotlin/com/yuanav/ui/YuaNavAppearanceStoreTest.kt`
- `headunit/src/test/kotlin/com/yuanav/headunit/HeadunitGuidanceReliabilityTest.kt`（新增）

---

## 需由主控於 `HeadunitLinkReceiverService.kt` 同步處理之 BAL PendingIntent 修改點

因本 worktree 禁止修改 `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitLinkReceiverService.kt`，主控整合時請依 Task B 審查報告 P1-5 同步處理以下三處：

1. **`postReturnToYuaNavNotification()`（第 87–114 行）**
   - 移除 `Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE` 分支中建立 `PendingIntent.getActivity(...)` 時傳入的 sender-side `ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()`，改直接使用標準 `PendingIntent.getActivity(context, 2003, returnIntent, piFlags)`。
   - 若仍有呼叫端使用此靜態方法，建議一併補上選用參數 `generation: Long` 與 `returnEventId: Long` 填入 `HeadunitMainActivity.EXTRA_RETURN_GENERATION` / `EXTRA_RETURN_EVENT_ID`，並檢查通知權限（`POST_NOTIFICATIONS` / `areNotificationsEnabled()`）。
2. **`postLaunchActionNotification()`（第 136–157 行）**
   - 移除 API 34+ 建立 `PendingIntent.getActivity(...)` 時傳入的 `setPendingIntentBackgroundActivityStartMode(MODE_BACKGROUND_ACTIVITY_START_ALLOWED)` options，改為 `PendingIntent.getActivity(context, 2005, openIntent, piFlags)`。
   - 建議同步將點擊目標改為 `HeadunitMainActivity.ACTION_RESUME_PENDING_LAUNCH` 並攜帶 `EXTRA_LAUNCH_GENERATION`（已由 `HeadunitMainActivity.postVerifiedLaunchActionNotification` 落地）。
3. **`postIncomingLinkNotification()`（第 308–337 行）**
   - 移除 API 34+ 建立 `PendingIntent.getActivity(...)` 時傳入的 `setPendingIntentBackgroundActivityStartMode(MODE_BACKGROUND_ACTIVITY_START_ALLOWED)` options，改為 `PendingIntent.getActivity(this, 2001, openIntent, piFlags)`；並可選擇移除未再使用的 `import android.app.ActivityOptions`。
