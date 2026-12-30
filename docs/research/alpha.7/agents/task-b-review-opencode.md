# YuaNav v0.1.0-alpha.7 跨 Provider 程式碼與邏輯唯讀審查（Task B）

- **真實 Provider**：`opencode`
- **Model**：`opencode/deepseek-v4.1-flash-free`
- **Effort**：`high`
- **審查目標 Commit**：`9c2208fb1e611a99d9c3963f0d5790a9fe63a67d`（`9c2208f`）
- **Diff 基準 Commit**：`b60184d`
- **審查日期**：2026-12-31
- **審查性質**：唯讀靜態審查（未修改任何原始碼、未執行 Gradle／模擬器、未存取 `~/.yuanav-signing/`、未執行任何 git 寫入操作；僅建立本報告檔）。
- **讀取方式**：因本地 `HEAD` 仍位於 `b60184d`，所有檔案內容均以 `git show 9c2208f:<path>` 讀取；diff 以 `git diff b60184d..9c2208f` 為準。

---

## 一、總結

| 分類 | 數量 | 說明 |
|---|---:|---|
| **BLOCKER** | 0 | 未發現阻擋合併／發佈的缺陷 |
| **P1** | 0 | 未發現高風險功能或安全缺口 |
| **P2** | 4 | 非阻塞邊界風險與可強化點，建議後續收斂 |
| **OK** | 9 大項 | 編譯相容性、P0-1~P0-4 核心防線、三語字串等均已驗證通過 |

**結論**：本次 alpha.7 guidance 變更整體品質良好，P0-1/P0-2/P0-3/P0-4 四道核心防線皆有到位，編譯與簽章相容性無虞，三語字串資源格式與佔位符完全一致。可通過本輪審查；下列 P2 項目不阻擋發佈，但建議列為後續修正／補測試項目。

---

## 二、BLOCKER

無。

---

## 三、P1

無。

---

## 四、P2（非阻塞，建議後續處理）

### P2-1：`isPreSessionNotification` 以壁鐘比較，系統時間調整可能誤判 live 通知為 session 前通知

- **檔案／行號**：
  - `headunit/src/main/kotlin/com/yuanav/headunit/GoogleMapsNotificationCompanionService.kt:101-107`（`isPreSessionNotification`：`postTimeMs < (token.startedWallClockMs - RECONNECT_STALE_MARGIN_MS)`）
  - 同檔 `:219-221`（取 `sbn.postTime` 與 `token`）、`:239-248`（`treatedAsReplay = isReconnectScan || preSession`，並抑制 arrival）
  - `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSessionStateHolder.kt:200-207`、`:237-238`（`startedWallClockMs = System.currentTimeMillis()`）
  - `navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngine.kt:337-338`（`isReplayedOnReconnect` 抑制 arrival）
- **說明**：`postTime` 與 `startedWallClockMs` 皆為 wall clock（`System.currentTimeMillis()`），一旦使用者在 session 開始前後調整系統時間（或 NTP 校正超過 1.5 秒），可能使 live 通知被判定為 `preSession = true`，進而被標記 `isReplayedOnReconnect = true` 並在 fusion 層抑制 arrival；亦可能反向把舊 arrival 判定為 session 後通知（若時間往前跳）。此外，若某 App 重用相同 `when` 更新同一通知而不刷新 `postTime`，長時間導航中可能持續落入 pre-session 判定。
- **影響**：僅特定時鐘異動或通知重用 `when` 情境；不影響一般 live 導航與 SESSION B 保護主路徑。
- **建議**：加入「首次於本 session 內收到之 live callback（`isReconnectScan == false`）」豁免 pre-session 判定，或改用 session 內首次觀測的單調時間作為主要依據，壁鐘僅作輔助；補一條時鐘前後跳的單元測試。

### P2-2：Reconnect 掃描對 `postTime >= startedWallClockMs - 1500` 的非 arrival 舊通知仍會以「replay」身分寫入 live 狀態

- **檔案／行號**：
  - `headunit/src/main/kotlin/com/yuanav/headunit/GoogleMapsNotificationCompanionService.kt:113-124`（`onListenerConnected` 掃 `activeNotifications`，`isReconnectScan = true`）
  - 同檔 `:224-226`（僅在 `prevSeen != null && prevSeen.first == postTime && prevSeen.second != token.sessionId` 時丟棄）
  - 同檔 `:240-248`（`isReconnectScan` 僅阻擋 `isExplicitFinalArrival` 或 `preSession`；非 arrival 通知會繼續往下）
  - 同檔 `:256-274`（設定 `trackedNotification`、呼叫 `ingestGuidanceObservation`，`isReplayedOnReconnect = true`）
- **說明**：冷啟動／重連掃描到一則「session 開始前 1.5 秒內張貼、且非 arrival」的導航通知時，會通過防線並以 `isReplayedOnReconnect = true` 進入 fusion；fusion 只用該旗標抑制 arrival（`NavigationGuidanceFusionEngine.kt:337-338`），maneuvers 仍會被接受。若該通知是舊路線殘留，可能短暫顯示舊轉彎，直到新通知覆蓋；亦可能在 `reroutingActive` 周圍形成短暫不一致。
- **影響**：低（時間窗僅 1.5 秒且非 arrival），且下一次 live 通知即會覆蓋。
- **建議**：考慮在 reconnect 掃描中對所有 `preSession` 或無法證明為本 session 內新張貼的 `tracked` 前導通知一律只做被動顯示、不寫入 `trackedNotification`／`latestBySource`，或縮小／改用單調時間窗。

### P2-3：`retiredRevisions` 無上限，且同一個 revision 字串在 session 內重用會被永久拒絕

- **檔案／行號**：
  - `navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngine.kt:87`、`:108`、`:127`（僅於 `startNewSession`／`closeSession`／`clearAll` 清空）
  - 同檔 `:214-217`（`observation.routeRevision in retiredRevisions` 直接拒絕）
  - 同檔 `:296-307`（`retiredRevisions.add(prevRev)`）
  - 目前所有內建 parser 皆輸出 `routeRevision = null`：`backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleMapsNotificationParser.kt:437`、`GoogleMapsAccessibilityParser.kt`（結構無 revision）、`OpenHeadunitNavContract.kt:296`、`:330`
- **說明**：`retiredRevisions` 為 `LinkedHashSet`，在單一長 session 中隨著 revision A→B→C… 增長而無上限；若外部未來源（實驗性 OCR／AA 契約）未來開始提供 revision 且序號重用（例如 `"rev-1"` 重新出現），會被永久視為已淘汰而拒絕。
- **影響**：目前內建來源皆為 `null`，實務風險極低；屬未來擴充風險。
- **建議**：改為有界集合（例如保留最近 N 筆或連同時間戳 TTL）並在文件註明 revision 必須單調遞增／不可重用。

### P2-4：`reroutingActive` 下 `routeRevision == null` 且簽章與舊路線相同的新路線會被持續拒絕

- **檔案／行號**：
  - `navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngine.kt:271-294`（`reroutingActive` 區塊：279-287 依 `preRerouteSequenceSignatures`／`preReroutePrimarySignatures` 拒絕，289-293 才清除簽章）
  - 同檔 `:158-168`（`invalidateRouteSequence(markRerouting = true)` 收集 pre-reroute 簽章）
  - 同檔 `:239-257`（`isRerouting` 進入 rerouting）
- **說明**：所有內建 parser 的 `routeRevision` 均為 `null`，reroute 後若新路線的第一個／前兩個 maneuver 與 reroute 前完全相同（例如原路折返、同一個「右轉中正路」），`isPreRerouteReplay` 會將真正的新 guidance 誤判為舊畫面重播而丟棄；由於簽章只在成功接受非空 maneuvers 或 arrival 時才清除（289-293），這種拒絕可能持續到出現不同轉彎為止。`isExplicitArrival` 仍可打破僵局，且下一則不同內容通知也可恢復。
- **影響**：邊界情境（reroute 後 step 簽章完全相同），屬短暫延遲而非永久卡死。
- **建議**：以 reroute 邊界後的「首個可信新來源觀測」或 `isReplayedOnReconnect == false` 且單調時間顯著晚於邊界（例如加入時間窗）取代純簽章比對，並補「reroute 後同簽章新路線」測試。

---

## 五、OK（已驗證通過項目）

### OK-1：編譯／型別／簽章相容性

- `GpsStatus.Unknown` 與 `NetworkStatus.UNKNOWN` 已定義：
  - `navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationModels.kt:169-174`（`sealed class GpsStatus` + `data object Unknown`）
  - 同檔 `:177-180`（`enum class NetworkStatus` 含 `UNKNOWN`）
- 使用端：`backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleMapsNotificationParser.kt:488-489`、`:528-529`（`expiredSnapshot`）；`NavigationGuidanceFusionEngine.kt:598`。
- 全 repo 以 `git grep` 檢查 `when` 對 `GpsStatus`／`NetworkStatus` 的分支，未發現 exhaustive `when` 缺口（既有邏輯使用 `is GpsStatus.Lost` 等非窮舉判斷，例如 `map-renderer/src/main/kotlin/com/yuanav/renderer/YuaNavMapView.kt:323`、`navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationSessionEngine.kt:112-114`、`:218`）。
- `PanelBudget` 與 `FusedGuidanceState` 新欄位皆具預設值：`navigation-core/src/main/kotlin/com/yuanav/navigation/GuidanceDataSourceModels.kt:133-167`（`routeEpoch`、`isReplayedOnReconnect`、`allTrustedExpired` 預設）、`:297`（`PanelBudget.maxManeuvers` 等預設）；呼叫端 `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitMainActivity.kt:2000` 與測試 `navigation-core/src/test/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngineTest.kt:335`、`:357`、`:374` 參數皆匹配。
- `HeadunitSessionStateHolder.startNewSession(generation, provider = ...)`（`headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSessionStateHolder.kt:192-195`）以預設參數相容既有呼叫端；`ensureManualObservationSession`（`:227-247`）、`ingestGuidanceObservation`（`:249-273`）、`onDataSourceDisconnected`（`:281-297`）與 Activity／Coordinator 呼叫端簽章一致。
- `NavigationCoordinator` 的 `onNativeMapsGuidanceUpdate`／`onDestinationResolved`／`onReplaceConfirmationDecision`／`onReturnHomeActionTapped`（`navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationCoordinator.kt` 相關呼叫點）與 `HeadunitMainActivity.kt:369`、`:406`、`:859-1023` 呼叫參數匹配；`FollowTurnDisplayLimit` 新 API 與 `YuaNavAppearanceStore.kt:293-312`、settings activity、overlay 呼叫一致。
- `NavigationCoordinator` 之 `resolveGeneration`、replace dialog `expectedGeneration`／`shareId` 防交錯覆寫（`NavigationCoordinator.kt:881-895` 周邊與 diff）已接線。

### OK-2：P0-1（Session Token／Epoch／舊事件防串入）

- 通知事件入口於解析前先抓取 token 並以 `token.accepting` 閘門：`GoogleMapsNotificationCompanionService.kt:173-176`。
- `HeadunitSessionStateHolder.ingestGuidanceObservation` 於鎖內比對 `capturedToken.sessionId`／`telemetryEpoch` 與 `!accepting` 狀態後才寫入（`HeadunitSessionStateHolder.kt:249-273`），並於 session 切換／clear 時遞增 `telemetryEpoch`（`:198`、`:231`、`:299-314`）。
- 通知移除嚴格比對 `tracked.key` 與 `userHash`，無追蹤中導航通知時絕不結束導航（`GoogleMapsNotificationCompanionService.kt:152-171`）。
- `onDestroy` 清理 listener／receiver／jobs 具 ownership 檢查（`HeadunitMainActivity.kt:355-418`、`:464-483`）。

### OK-3：P0-2（通知服務與無障礙資料源防線）

- 通知服務未使用 `RemoteViews.apply()`，亦未出現 `CONTEXT_IGNORE_SECURITY`（全檔 285 行審閱）。
- `isPreSessionNotification` 存在（`GoogleMapsNotificationCompanionService.kt:101-107`）；`onListenerConnected` 重連掃描（`:113-124`）；reconnect/pre-session arrival 抑制（`:239-248`）；dedup 表以 32 筆上限淘汰最舊鍵（`:218-226`、`:250-254`）。
- 無障礙服務：
  - trailing 驗證 token／consent／session（`GoogleMapsAccessibilityDataSourceService.kt:101-121`）
  - 事件節流與 trailing 排程（`:129-163`）
  - `performWindowScan` 二次 session 檢查並帶上正確 epoch（`:179-217`）
  - `onInterrupt`／`onUnbind`／`onDestroy` 取消 callback 並通報 disconnected（`:219-235`）
  - 視窗節點中繼與回收（`:241-289`）；上限 `MAX_VISITED_NODES=240`、`MAX_SNAPSHOTS=160`、`MAX_DEPTH=16`、`MAX_TEXT_CHARS=4096/160`、`MAX_SCAN_DURATION_MS=120`
  - 座標換算備註：`:321-324` 中 `boundsTop/Bottom` 相對 `rootRect.top`、`boundsLeft/Right` 為絕對座標，惟 parser 僅以 `top` 判高度帶、`left` 僅作排序，無功能影響。

### OK-4：P0-3（Fusion 引擎 Reroute／Revision／單來源 Then 防線）

- `NavigationGuidanceFusionEngine.kt`：
  - `routeEpoch` 拒絕舊 epoch 觀測（`:203-206`）
  - 同來源單調時間檢查（`:208-212`）
  - `retiredRevisions` 拒絕已淘汰 revision（`:214-217`）
  - reroute 邊界防護（`:271-294`）
  - revision 切換淘汰舊路線（`:296-307`）
  - cache 僅在 `routeRevision != null` 且可信來源 ≥2 maneuvers 時寫入（`:350-363`），避免多來源／舊 revision 汙染
  - `resolveConsistentFollowingTurns` 先回傳來源自身 ≥2 maneuvers（`:711-722`），之後才對 `routeRevision == null` 回傳空清單（`:726`），因此單來源（例如通知含 Then 第 2 轉彎）仍可正常顯示
  - `evaluate` 部分 TTL 過期保留仍有效資料、全部過期才 `allTrustedExpired=true`（`:368-565`；測試 `NavigationGuidanceFusionEngineTest.kt:300-318` 覆蓋）
- 所有內建 parser 輸出的 `routeRevision` 皆為 `null`：`GoogleMapsNotificationParser.kt:437`、`GoogleMapsAccessibilityParser.kt`（`toGuidanceObservation` 各分支）、`OpenHeadunitNavContract.kt:296`、`:330`。
- 通知解析：arrival 排除否定詞／途經點／approaching／已過行程（`GoogleMapsNotificationParser.kt:172-187`）；Then 詞界與 title→text→extraLines 優先序（`:299-336`）；`toGuidanceObservation`（`:392-458`）；`toSnapshot`（`:470-520`）。
- 無障礙解析：Explore 誤判防護（`GoogleMapsAccessibilityParser.kt:96-101`）、reroute／arrival（`:103-152`）、steps list（`:154-176`）、top banner（`:178-296`）、底部里程（`:349-364`）、目前道路 pill（`:366-399`）。
- AA 契約：`OpenHeadunitNavContract.kt:169-228`（parsePayload）、`:287-346`（toGuidanceObservation，含 STOP 清除、rerouting）、`:239-285`（toSnapshot）。

### OK-5：P0-4（返回通知／Generation／onDestroy／轉彎上限）

- 返回通知帶 `generation` 與 `eventId`：`HeadunitMainActivity.kt:1154-1198`（建構）、`:2350-2408`（`handleIncomingIntent`；`:2360-2373` 驗 generation/eventId、`:2364-2366` manual flag、`:2375-2396` resume pending launch）。
- Coordinator 驗證：`NavigationCoordinator.kt:881-895`（`onReturnHomeActionTapped(generation, eventId)` 僅當前 session 符合才生效，舊通知不誤殺 session B）；`onNativeMapsNotificationRemoved`（`:610-631`）只作用於對應 generation。
- `resolveGeneration` 與 replace dialog 隔離（`NavigationCoordinator`）。
- `onDestroy`：`HeadunitMainActivity.kt:464-483` 取消 jobs、以 ownership 清除 listener、unregister receiver／network／location callback、關閉 TTS。
- 轉彎上限：`YuaNavAppearanceStore.kt:72-83`（`FollowTurnDisplayLimit.AUTO(3)/ONE(1)/TWO(2)/THREE(3)` 與 `fromName`）、`:293-312`（舊布林遷移：false→ONE、true/缺省→AUTO，setter 同步舊 key）、`:370`（reset 預設 AUTO）；`HeadunitMainActivity.kt:1984-2139`（`FollowTurnDisplayLimit` 於 `:1998-2011` 映射 `PanelBudget.maxManeuvers`，依 `plan.showSecondTurn`／`showThirdTurn` 顯示）；`HeadunitSettingsActivity.kt:178-180` 與 `LargeFontNavigationOverlayService` 已接通（ONE 隱藏第 2 轉彎）。

### OK-6：UI 控制與 overlay 次要路徑

- `HeadunitMainActivity.kt:540-830` 已補閱：按鈕事件（`:594-766`）、`buildCoordinatorPolicy`（`:776-786`）、`buildCapabilities`（`:788-803`）、`startOrFocusNativeMapsViaCoordinator`（`:805-830`）與新 coordinator API 一致，未發現回歸。
- overlay 僅讀 `FusedGuidanceState`、AA receiver ownership 防重複註冊、返回通知帶 manual／generation（`LargeFontNavigationOverlayService` diff 已核對）；`AndroidManifest.xml` 於本 diff 無變更（1-140 行核對服務宣告與權限）。

### OK-7：三語 `strings.xml` 格式與佔位符一致性

- 檔案：`headunit/src/main/res/values/strings.xml`、`values-en/strings.xml`、`values-zh-rCN/strings.xml`。
- 以 Python ElementTree 驗證三檔 XML 均良構、各含 283 個 `<string>` 元素、無重複 key、三語 key 集合完全一致、`%s`／`%d`／`%1$s` 等格式化佔位符三語完全一致，無 mismatch。

### OK-8：測試覆蓋

- `headunit/src/test/kotlin/com/yuanav/headunit/HeadunitGuidanceReliabilityTest.kt`（新增 291 行）覆蓋 session token／通知 replay／返回通知等情境。
- `navigation-core/src/test/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngineTest.kt:300-410` 覆蓋 partial expiry／allTrustedExpired 與 AUTO/1/2/3 × 0~3 轉彎矩陣。
- `NavigationCoordinatorTest.kt`、`MapsGuidanceParsersTest.kt`、`YuaNavAppearanceStoreTest.kt` 已檢視 diff，與新 API 一致。

### OK-9：唯讀與敏感路徑合規

- 全程僅以 `git show`／`git diff`／`git grep` 讀取，未修改原始碼、未執行建置、未操作 git 歷史、未讀取 `~/.yuanav-signing/`；僅新增本報告檔（另清除先前暫存 diff 檔 `/tmp/opencode/diff.txt`）。

---

## 六、建議後續追蹤清單

1. （P2-1／P2-2）強化 `isPreSessionNotification` 與 reconnect 掃描：改用 session 內首次觀測單調時間為主、壁鐘為輔，並避免近邊界非 arrival 舊通知以 live 身分寫入。
2. （P2-3）為 `retiredRevisions` 加上界限與 TTL，文件化 revision 不得重用。
3. （P2-4）改善 `reroutingActive` 下同簽章新路線的誤拒，補對應單元測試。
