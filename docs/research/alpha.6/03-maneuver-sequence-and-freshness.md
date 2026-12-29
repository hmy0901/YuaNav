# YuaNav `v0.1.0-alpha.6` 研究報告 03：路線步驟序列、融合與資料新鮮度生命週期

> **研究日期**：2026-12-29
> **對應模組**：`:navigation-core`（`GuidanceDataSourceModels.kt`、`NavigationGuidanceFusionEngine.kt`）、`:backend-adapter`（`GoogleMapsNotificationParser.kt`、`GoogleMapsAccessibilityParser.kt`）
> **測試驗證**：`NavigationGuidanceFusionEngineTest`（3/3 PASS）、`MapsGuidanceParsersTest`（2/2 PASS）、`HeadunitMultiResolutionUiTest`（12/12 PASS）

---

## 1. 問題定義與誠實原則

在原版 Google Maps 分割畫面架構（左原版 Maps / 右 YuaNav 原生大字面板）中，右側面板呈現 **第 1 個即將轉彎路口（永遠最大）**，並在空間與**真實來源確實提供**時顯示 **第 2、第 3 個後續路口**。本專案嚴格遵守以下資料安全紅線：

1. **禁止無證據捏造序列**：若目前合法資料來源僅提供第 1 個路口，右側面板**只顯示 1 個路口**；絕不將分享 URL 的目的地或地圖中心點（`@lat,lng`）偽裝為路線步驟，亦不以靜態道路拓撲或猜測湊齊 3 個路口。
2. **嚴格區分距離基準（`ManeuverDistanceBasis`）**：
   - `FROM_CURRENT_POSITION`：距車輛目前位置之即時距離（僅在來源明確提供目前距離時標示，例如第 1 轉彎即時倒數）。
   - `FROM_PREVIOUS_TURN`：距前一個轉彎路口之路段長度（例如 Google Maps 路線步驟列表中第 2、第 3 步所顯示之「前段轉彎後再直行 X 公尺」）。**嚴禁將路段間距離當成距目前位置，亦嚴禁無證據自行累加。**
   - `UNKNOWN`：來源僅提供「接著右轉／Then turn left」方向或路名而無距離時，距離欄位維持 `null` 並標註「接著」。
3. **禁止用下一條目標道路冒充目前道路**：在 `NavigationGuidanceFusionEngine.ingest()` 中，若來自 `GOOGLE_MAPS_NOTIFICATION` 的 `currentRoad` 與第 1 轉彎目標道路相同或無獨立欄位佐證，強制濾除為 `null`，避免 UI 誤顯示「目前道路＝即將轉入之道路」。

---

## 2. 統一資料模型（`GuidanceDataSourceModels.kt`）

每筆觀測（`GuidanceObservation`）皆帶有不可偽造的來源與時間語意：

| 欄位 | 型別 | 語意與保護機制 |
| :--- | :--- | :--- |
| `sessionId` | `String` | 對應 `NavigationCoordinator` 單調遞增世代（`gen-<N>`）；舊會話觀測一律丟棄 |
| `routeRevision` | `String?` | 來源若可識別路線版本才填；未取得時為 `null`，絕不捏造 |
| `source` | `GuidanceSourceKind` | `GOOGLE_MAPS_NOTIFICATION` / `GOOGLE_MAPS_ACCESSIBILITY` / `ANDROID_AUTO_CHANNEL_10` / `LOCAL_OCR_EXPERIMENTAL` |
| `observedMonotonicMs` | `Long` | 使用 `SystemClock.elapsedRealtime()` 單調時鐘，不受系統時間校正或時區切換影響 |
| `ttlMs` | `Long` | 依來源實測特性設定獨立有效期（見下表）；過期即清除，不把舊距離當即時 |
| `trustState` | `GuidanceTrustState` | `TRUSTED_LIVE` / `PARTIAL_LIVE` / `DEGRADED_LOW_CONFIDENCE` / `CONFLICTED` / `STALE` / `UNAVAILABLE` |
| `maneuvers` | `List<UpcomingManeuver>` | 嚴格排序 `sequenceIndex = 0..2`（最多 3 筆），各筆含 `maneuver`、`roadName`、`distanceMeters`、`distanceBasis`、`roundaboutExitNumber`、`stepId` |
| `currentRoad` / `etaText` / `remainingDistanceMeters` / `remainingDurationSeconds` | 獨立 `TimedField<T>` | 每個額外欄位各自保有 `source`、`observedMonotonicMs` 與 `ttlMs`，過期獨立失效而不污染主轉彎 |

---

## 3. 各來源 TTL、優先權與衝突解決策略

| 資料來源 | 預設 TTL | 可單獨產出第 1 轉彎？ | 可補充第 2 / 第 3 轉彎？ | 衝突與降級規則 |
| :--- | :---: | :---: | :---: | :--- |
| **Android Auto Channel 10**（僅 AA 實驗模式） | `30,000 ms` | 是（結構化欄位） | 否（上游協議僅送下一轉向） | 僅在 AA 實驗模式啟用；STOP 立即清除 |
| **Google Maps 導航通知**（優先主線） | `45,000 ms` | 是（最高優先即時更新） | 僅限通知內確實含「接著／然後／隨後／Then」顯式第二轉彎時（第 2 筆，距離基準為 `UNKNOWN` 或明示值） | 通知未更新不代表車輛未移動；逾 45 秒未更新即清空避免顯示過期距離 |
| **Google Maps 被動無障礙**（選用、預設關閉） | `20,000 ms` | 是（通知暫缺時接手） | 是：Maps 畫面「接著」副標提供第 2 筆；使用者於停車時手動展開步驟列表時提供第 2、第 3 筆（標記 `FROM_PREVIOUS_TURN`） | 若與通知來源對第 1 轉彎**左右方向衝突**（如一左一右），立即清除不確定的第 2、第 3 路口並標示 `conflictNote` 提醒以左側原版 Maps 為準 |
| **本機離線 OCR**（實驗、預設關閉） | `5,000 ms` | **嚴格禁止** | **嚴格禁止** | 絕不可單獨輸出轉向指令，亦絕不可覆蓋任何原生可信來源；低信心／衝突一律丟棄 |

### 3.1 偏航、重新規劃與步驟切換的嚴格清除規則

`NavigationGuidanceFusionEngine` 針對「舊路線殘留第 2、第 3 個路口」風險設計四道防線：

1. **顯式重新規劃（`isRerouting = true`）**：任何可信來源回報重新規劃（如「重新規劃路線… / Rerouting…」）時，立即執行：
   - 清空 `activeRouteRevision` 與 `cachedFollowingTurns`；
   - **同步清除所有其他來源快取中的舊 `maneuvers`**（包含選用無障礙剛讀到的舊步驟列表），避免次要來源的舊 2/3 轉彎在重規劃期間殘留；
   - 右側面板顯示「重新規劃路線中 · 請看左側 Google Maps」。
2. **無 `routeRevision` 時的錨點一致性比對**：當無法取得路線版本號時，引擎以第 1 轉彎的 `(maneuver, normalizedRoadName)` 作為序列錨點（`cachedAnchorSignature`）。一旦最新通知顯示的第 1 轉彎已切換至另一方向或另一道路（無法證實仍與先前第 2、第 3 轉彎屬同一連續序列），**立即清除第 2、第 3 轉彎**，等待新序列驗證，絕不繼續顯示可能已失效的舊後續轉彎。
3. **顯式 `routeRevision` 變更**：若來源提供不同 `routeRevision`，立即作廢舊序列快取。
4. **會話切換／來源斷線／權限撤回**：`startNewSession()`、`onSourceDisconnected(source)` 與 `clearAll()` 皆隔離清除對應來源與快取；若主通知服務斷線，僅清除通知來源，若無其他活體原生來源則立即退回「等待即時導航資料」卡片（絕不殘留舊距離）。

---

## 4. 空間自適應顯示預算（`GuidancePanelCapacityPolicy`）

依規格第 5 節「正式導航畫面不得需要捲動才能看到第 1 路口，極小視窗優先保留第 1 路口與距離，次要資訊自動收合」，右側面板渲染器依真實 `WindowMetrics`（而非整機解析度）計算顯示預算：

- **固定最高優先**：第 1 轉彎大箭頭 + 特大距離 + 路名（最長 2–3 行自動折行，絕不需捲動即可完整看見）。
- **極窄／極矮視窗（如 `800×480` 的 40% 右分割 `320×480 dp` 或 `200%` 超大字）**：自動調降次要元件與字級上限（`effectivePanelFontScale`），優先收合第 3 轉彎、目前道路與第 2 轉彎，確保第 1 轉彎完整留於可視高度內。
- **充足分割空間（如 `1280×720` 之 `448×720 dp` 或 Tab S9 之 `512×800 dp`）**：當真實來源提供已驗證的第 2、第 3 轉彎且高度預算足夠時，依序顯示第 1（最大）、第 2、第 3 轉彎，並於第 2、第 3 轉彎清楚標註距離基準（如「前轉後 180 公尺」或「接著」）。

---

## 5. 官方付費路線 API 評估（未啟用、僅研究紀錄）

若未來產品欲在「完全不展開原版 Maps 步驟列表」下於 100% 場景穩定取得 3 個以上完整路線步驟與精確 `routeRevision`：
- **Google Maps Routes API / Navigation SDK for Android**：為 Google 官方提供完整 `steps[]`、`navigationInstruction`、`distanceMeters` 與即時偏航重算之唯一第一方授權方案，但屬**商業計費 API / 商業合約授權**（依請求量計費或與 Google 簽署 Navigation SDK 授權），且須 API Key 與帳單帳號。
- 依本專案免費開源原則，**本版不開通、不使用任何付費 API Key，亦不切換至 OSM／其他導航供應商**；僅列為未啟用之架構對照選項。
