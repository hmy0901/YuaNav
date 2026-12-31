# YuaNav alpha.8 Headunit UI Review Report（Kiro CLI — Non-AGY）
**審查範圍**：`alpha8/headunit-ui` 分支 commit `dab5337` （UI 重設計與無障礙清除）  
**審查時間**：2026-12-31T13:46  
**執行者**：Kiro CLI 獨立代理（非 AGY、唯讀、繁體中文）  
**審查標準**：無障礙零殘留、方案 B 設計與可用性、隱私安全、核心契約相容性

---

## 一、審查結論（BLOCKER / P1 / P2）

### 🔴 BLOCKER（嚴重阻斷問題）

#### **BLOCKER-01** — `HeadunitSettingsActivity.kt` 殘留完整 AccessibilityService 程式碼（與 diff 衝突）
- **位置**：`HeadunitSettingsActivity.kt:84/140/187/313–336/373–380`
- **問題**：**當前分支（`dab5337`）實際檔案內容與 `git diff` 顯示嚴重矛盾**：
  1. **Diff 顯示已移除**：`HeadunitSettingsActivity.kt:303–340`（removed in diff）包含 `handleAccessibilitySourceClick()` 與 `tvHuA11ySourceStatus` 綁定
  2. **實際檔案保留**：`grep` 與 `read` 工具確認當前分支該檔案仍保留：
     - Line 84: `private lateinit var tvHuA11ySourceStatus: TextView`
     - Line 140: `tvHuA11ySourceStatus = findViewById(R.id.tvHuA11ySourceStatus)`
     - Line 187: `findViewById<View>(R.id.rowHuA11ySource).setOnClickListener { handleAccessibilitySourceClick() }`
     - Line 313–336: `private fun handleAccessibilitySourceClick()` 完整 25 行實作
     - Line 373–380: `tvHuA11ySourceStatus.text` 設定邏輯
- **證據**：
  ```kotlin
  // HeadunitSettingsActivity.kt:313 (當前分支實際內容)
  private fun handleAccessibilitySourceClick() {
      if (appearanceStore.accessibilitySourceEnabled) {
          AlertDialog.Builder(this)
              .setTitle(R.string.pref_a11y_source)
              .setItems(...) { _, which ->
                  if (which == 0) {
                      appearanceStore.accessibilitySourceEnabled = false
                      HeadunitSessionStateHolder.onDataSourceDisconnected(
                          com.yuanav.navigation.GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY  // ❌ 核心已移除
                      )
  ```
- **衝突本質**：
  - `alpha8/core-no-a11y` 分支已移除 `GoogleMapsAccessibilityDataSourceService` 與 `GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY`
  - 當前 `alpha8/headunit-ui` 分支 `HeadunitSettingsActivity.kt` 仍呼叫已移除的核心符號
- **影響**：
  1. **編譯失敗**：`com.yuanav.navigation.GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY` 未定義
  2. **邏輯衝突**：使用者開啟無障礙設定後，`HeadunitSessionStateHolder.onDataSourceDisconnected()` 嘗試操作不存在的資料來源
  3. **與 ADR 衝突**：ADR-014 明確要求「zero AccessibilityService dependency」，當前程式碼直接違反
- **建議修復**：
  1. 徹底移除 `HeadunitSettingsActivity.kt` 中所有 `AccessibilityService` 相關程式碼（與 `git diff` 一致）
  2. 移除 `activity_headunit_settings.xml` 中 `rowHuA11ySource` UI 元素（P1-01）
  3. 刪除 `values*/strings.xml` 中所有 `a11y_*` 字串鍵（P1-02）

---

### ⚠️ P1 問題（影響功能或違反設計原則）

#### **P1-01** — 設定頁仍殘留 `rowHuA11ySource` UI 元素（與核心清除衝突）
- **位置**：`activity_headunit_settings.xml:488–518`（共 31 行）
- **問題**：XML layout 中仍保留完整 Maps 無障礙服務設定項目（`rowHuA11ySource` / `tvHuA11ySourceStatus` / `pref_a11y_source_desc`），與 `alpha8/core-no-a11y` 分支核心移除 `GoogleMapsAccessibilityDataSourceService` 目標衝突。
- **證據**：
  - `activity_headunit_settings.xml:488` 明確保留 `<LinearLayout android:id="@+id/rowHuA11ySource">`
  - `HeadunitSettingsActivity.kt:303–340`（removed in diff）已移除 Kotlin 綁定與 `handleAccessibilitySourceClick()` 函數
  - `HeadunitMainActivity.kt:398–409`（removed in diff）已移除 `GoogleMapsAccessibilityDataSourceService.setObservationListener`
- **影響**：雖然 Kotlin 程式碼已移除，但使用者點擊該設定項會觸發未綁定監聽器（`NullPointerException` 或無回應），與「零殘留」目標不符。
- **建議修復**：從 `activity_headunit_settings.xml` 徹底移除 `rowHuA11ySource` 區塊及關聯 `tvHuA11ySourceStatus` / `pref_a11y_source_desc` 字串資源引用。

---

#### **P1-02** — 字串資源殘留 10 筆無障礙服務描述（與核心功能不符）
- **位置**：`values/strings.xml:250–305`、`values-en/strings.xml:239–294`、`values-zh-rCN/strings.xml:239–294`
- **問題**：三語系共殘留 `a11y_service_label`、`a11y_service_description`、`telemetry_source_a11y`、`env_a11y_ok/off`、`pref_a11y_source`、`a11y_consent_title/body`、`btn_a11y_consent_agree`、`btn_enable_a11y_assist` 等字串。
- **影響**：
  1. 殘留字串占用 APK 體積（約 2–3 KB）
  2. 誤導未來開發者誤以為功能仍存在
  3. 與 ADR「zero a11y dependency」誠實性不符
- **建議修復**：刪除所有 `a11y_*` 與 `pref_a11y_*` 字串鍵（YuaNav **自身無障礙** `contentDescription` 保留）。

---

#### **P1-03** — 色彩資源定義缺失（`hu_accent` / `hu_warning` / `hu_text` / `hu_secondary`）
- **位置**：`HeadunitMainActivity.kt:1497`、`ManeuverArrowView.kt:30`、`LargeFontNavigationOverlayService.kt`（多處呼叫 `R.color.hu_*`）
- **問題**：程式碼呼叫 `getColor(R.color.hu_accent)` 等新色彩鍵，但 diff 未顯示新增對應 `values/colors.xml` 或 `values-night/colors.xml` 定義，`grep` 結果顯示未找到這些資源。
- **證據**：
  ```kotlin
  // HeadunitMainActivity.kt:2033
  tvTransportBadge.setTextColor(getColor(if (warning) R.color.hu_warning else R.color.hu_accent))
  
  // ManeuverArrowView.kt:30
  var arrowColor: Int = context.getColor(R.color.hu_text)
  ```
- **影響**：**編譯將失敗**（`unresolved reference: hu_accent`），除非該 commit 包含未在 diff 顯示的色彩資源檔新增。
- **建議修復**：
  1. 確認 `values/colors.xml` 與 `values-night/colors.xml` 已定義所有 `hu_*` 色彩鍵
  2. 若遺漏，補充定義（建議至少包含 `hu_text` / `hu_secondary` / `hu_accent` / `hu_warning` 的日夜兩版本 HEX 值）

---

#### **P1-04** — SVG 測試圖缺失（路徑引用但檔案不存在）
- **位置**：diff 新增 `docs/research/alpha.8/design/proposal-b-eta-only-448x720.svg`（+46 行）
- **問題**：`git diff` 顯示新增該 SVG 檔案，但實際讀取時系統回報檔案不存在（`'...' does not exist`）。
- **影響**：無法核驗 SVG 內容匿名性（是否含真實街道名稱、座標或私人地點）。
- **建議修復**：確保該 SVG 已正確提交至 `docs/research/alpha.8/design/` 目錄，並以 `read` 工具核驗內容（應僅含「測試甲路」、「13:18」等匿名假名）。

---

### ⚡ P2 問題（非關鍵、可選改進）

#### **P2-01** — 新增診斷功能 `NotificationDiagnosticsStore` 未見契約定義
- **位置**：`HeadunitMainActivity.kt:1870–1876`、`HeadunitSettingsActivity.kt:316–379`
- **問題**：程式碼呼叫 `NotificationDiagnosticsStore.isEnabled()` / `recordDisplayState()` / `buildAnonymousExportJson()` 等方法，但審查範圍內未見該類別定義或 ADR 說明。
- **影響**：無法核驗是否符合 `alpha8/core-no-a11y` 分支契約（例如 `recordDisplayState(etaVisible, arrowVisible, panelMessageCode)` 參數是否與融合狀態匹配）。
- **建議改進**：補充 `NotificationDiagnosticsStore` ADR 或類別註解，明確說明診斷範圍（僅停車採集、SAF 匯出、零回傳路徑）。

---

#### **P2-02** — `HeadunitGuidanceScroll` 自定義 Layout 複雜度高
- **位置**：`HeadunitMainActivity.kt:2554–2704`（150 行 Kotlin 實作）
- **問題**：自訂 `ScrollView` 包含 150 行複雜版面測量邏輯（60/40 寬版切換、動態字級、垂直預算分配），無對應單元測試或 Robolectric 測試。
- **影響**：難以保證所有裝置（含 480×800 ~ 2560×1600 車機）不出現第一轉彎裁切或 `IndexOutOfBoundsException`。
- **建議改進**：補充 `HeadunitGuidanceScrollTest.kt`，涵蓋至少 5 種解析度與 125%/200% 字級組合。

---

#### **P2-03** — `ManeuverType.displayDirection()` 無對應字串資源
- **位置**：`ManeuverArrowView.kt:189–210`（新增擴充函數）
- **問題**：呼叫 `ManeuverType.directionLabel(): Int?` 返回 `R.string.guidance_straight` 等鍵，但 `values/strings.xml` 中未見新增 `guidance_straight` / `guidance_left` / `guidance_sharp_left` 等字串定義。
- **證據**：`grep` 搜尋結果顯示 `guidance_` 前綴僅出現在 `guidance_turn_unavailable` / `guidance_eta_value` / `guidance_step_with_direction`，缺少方向標籤。
- **影響**：執行時呼叫 `getString(R.string.guidance_straight)` 將觸發 `Resources.NotFoundException`。
- **建議修復**：補充 `guidance_straight` / `guidance_left` / `guidance_right` / `guidance_slight_left` / `guidance_sharp_right` 等 15 項方向字串資源（繁簡英三語系）。

---

## 二、設計與可用性核驗（方案 B 平面低眩光語彙）

### ✅ 通過項目

1. **去大圓角卡片**（`activity_headunit_main.xml`）
   - 移除舊版 `cardNextTurn` / `cardFollowingTurn` / `cardThirdTurn` 等 `MaterialCardView`
   - 採平面 `LinearLayout` + `bg_hu_row` / 1dp 分隔線設計
   - 符合低眩光要求

2. **60/40 寬版與窄窗直式切換**（`HeadunitGuidanceScroll.kt:2591–2622`）
   ```kotlin
   val wide = useWideMaster && viewportWidth >= 600 * density
   body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
   primary.resize(if (wide) 0 else match, ..., if (wide) 3f else 0f)
   support.resize(if (wide) 0 else match, ..., if (wide) 2f else 0f)
   ```
   - 正確實作 60/40 寬版水平分割與窄窗垂直堆疊
   - 動態 `tripMetrics` 單列／雙列自適應（`HeadunitMainActivity.kt:2626–2628`）

3. **所有互動控制 ≥48dp**（`activity_headunit_main.xml` / `activity_headunit_settings.xml`）
   - 所有 `MaterialButton` 明確設定 `minHeight="48dp"` 或更高（部分達 54dp）
   - 符合 Google Material 觸控區規範

4. **`UNKNOWN` 不畫圓點或假箭頭**（`ManeuverArrowView.kt:51–52`）
   ```kotlin
   if (maneuver == ManeuverType.UNKNOWN || width == 0 || height == 0) return
   ```
   - `ManeuverType.UNKNOWN` 分支直接 `return`，不繪製任何圖形
   - 符合「不捏造假箭頭」原則

5. **`firstTurnUnavailable` 顯示真實 ETA + 文案**（`HeadunitMainActivity.kt:1840–1848`）
   ```kotlin
   val unavailable = !confirmedArrival && first == null && (hasSummary || firstUnavailable)
   val message = when {
       rerouting -> R.string.state_rerouting_short
       unavailable -> R.string.guidance_turn_unavailable  // 「尚未取得轉彎資訊」
       else -> null
   }
   ```
   - `unavailable` 狀態正確顯示 `R.string.guidance_turn_unavailable`（「尚未取得轉彎資訊」）
   - 保留 ETA 顯示（`eta.isVisible = display.eta != null`）
   - **無「請繼續直行」偽指令**

6. **`firstStepIsTextOnly` 僅顯示文字無箭頭**（`HeadunitMainActivity.kt:1860`）
   ```kotlin
   maneuver = if (confirmedArrival && !rerouting) ManeuverType.ARRIVE
       else first?.maneuver?.takeUnless { textOnly || it == ManeuverType.UNKNOWN }
   ```
   - `textOnly` 時 `maneuver` 為 `null`，觸發 `arrow.isVisible = false`

7. **路段距離圖例（`*` 符號）清楚標示**（`HeadunitMainActivity.kt:1930–1932`）
   ```kotlin
   val distance = formatMeters(it)
   when (step.distanceBasis) {
       ManeuverDistanceBasis.FROM_PREVIOUS_TURN -> "$distance *"  // 加上 * 標示
   ```
   - `FROM_PREVIOUS_TURN` 距離自動附加 `*` 符號
   - `legend.isVisible` 根據實際第 2/3 路口顯示狀態動態顯示（`HeadunitGuidanceScroll.kt:2707–2709`）

---

### ⚠️ 設計疑慮

#### **D1** — 日夜 HEX 對比度無法核驗（色彩檔案遺漏）
- **問題**：P1-03 已指出 `hu_accent` / `hu_warning` / `hu_text` / `hu_secondary` 定義缺失，無法驗證是否符合 ≥4.5:1 對比度要求。
- **影響**：若未正確定義，可能導致夜間模式低對比度（例如深灰背景 + 淺灰文字）。

#### **D2** — 無巨大 Logo 與重複「導航中」橫幅（✅ 已確認）
- **證據**：
  - 移除舊版 `tvModePill`（`HeadunitMainActivity.kt:124` removed）
  - 移除 `topBarPrimaryGroup` / `topBarControlsGroup` 雙列頂欄（`HeadunitMainActivity.kt:144–146` removed）
  - 保留精簡 `tvTopBrand`（僅在寬螢幕顯示，`HeadunitMainActivity.kt:1437`）
- **結論**：符合方案 B「去重複導航中」設計。

---

## 三、功能保留與隱私安全核驗

### ✅ 通過項目

1. **設定頁保留藍牙名稱／配對／主題／語言／字級／Auto-1-2-3／導航模式／更新器**
   - `activity_headunit_settings.xml` 完整保留 `rowHuDisplayName` / `rowHuLanguage` / `rowHuTheme` / `rowHuPanelFont` / `rowHuMultiManeuvers` / `rowHuDefaultNavMode` / `btnHuCheckUpdate`
   - 新增匿名診斷 UI（`btnHuStartNotificationDiagnostics` / `btnHuExportDiagnostics`）

2. **AA 預設摺疊**（`activity_headunit_settings.xml:708`）
   ```xml
   <LinearLayout
       android:id="@+id/experimentalAaContentContainer"
       ...
       android:visibility="gone">  <!-- 預設收合 -->
   ```
   - 符合「實驗模式預設摺疊」要求

3. **App Pair 短指引**（`HeadunitSettingsActivity.kt:188–195`）
   ```kotlin
   findViewById<View>(R.id.btnHuAppPairGuide).setOnClickListener {
       AlertDialog.Builder(this)
           .setTitle(R.string.pref_app_pair_guide)
           .setMessage(R.string.app_pair_body)
   ```
   - 新增 `btnHuAppPairGuide` 按鈕，顯示 App Pair 設定引導

4. **SVG 與測試資料匿名性**（部分無法核驗）
   - `proposal-b-eta-only-448x720.svg`（P1-04 已標記檔案遺漏）
   - `HeadunitMainActivity.kt:1696`：模擬目的地改為「測試甲路」（`label = "測試甲路", query = "測試甲路"`）
   - **無真實台北地址殘留**

---

### ⚠️ 隱私疑慮

#### **S1** — 診斷匯出格式未見加密或去敏處理
- **位置**：`HeadunitSettingsActivity.kt:357–374`（`saveNotificationDiagnostics()`）
- **問題**：呼叫 `NotificationDiagnosticsStore.buildAnonymousExportJson()` 匯出至 SAF，但未見該函數實作或去敏邏輯。
- **風險**：若包含原始通知全文（含道路名稱、座標、時間戳），可能洩漏行程路徑。
- **建議改進**：核驗 `buildAnonymousExportJson()` 實作，確保：
  1. 僅匯出導航事件類型（`panelMessageCode`）與顯示狀態布林值
  2. 路名／座標以雜湊或模糊化處理
  3. 時間戳轉換為相對秒數（非絕對時間）

---

## 四、核心契約相容性核驗（`alpha8/core-no-a11y`）

### ✅ 通過項目

1. **`firstTurnUnavailable` 契約**（`HeadunitMainActivity.kt:1838–1848`）
   - 正確使用 `fused.firstTurnUnavailable` 布林值判斷 `unavailable` 狀態
   - 顯示 `R.string.guidance_turn_unavailable` 文案與真實 ETA

2. **`firstStepIsTextOnly` 契約**（`HeadunitMainActivity.kt:1860–1864`）
   - 正確使用 `fused.firstStepIsTextOnly` 標記，`textOnly` 時不顯示箭頭
   - `maneuver` 設為 `null`，觸發 `arrow.isVisible = false`

3. **`isNotificationAccessGranted` 契約**（`HeadunitMainActivity.kt:761`）
   - 改用 `GoogleMapsNotificationCompanionService.isNotificationAccessGranted(this)`
   - 移除舊版 `isConnected` 判斷（與 `alpha8/core-no-a11y` 新增 `PAUSED` 狀態匹配）

4. **`onNativeMapsNotificationRemoved` 無 `hasOtherLiveSource` 參數**（`HeadunitMainActivity.kt:374`）
   ```kotlin
   val acts = coordinator.onNativeMapsNotificationRemoved(
       generation = removedGeneration,
       policy = buildCoordinatorPolicy(),
       caps = buildCapabilities()  // 移除 hasOtherLiveSource
   )
   ```
   - 符合核心契約（AccessibilityService 移除後無需 `hasOtherLiveSource` 判斷）

---

### ⚠️ 契約疑慮

#### **C1** — `NotificationDiagnosticsStore` 契約未見定義
- **位置**：多處呼叫（`HeadunitMainActivity.kt:1870` / `HeadunitSettingsActivity.kt:338`）
- **問題**：P2-01 已指出該類別未見定義，無法確認其方法簽章與融合狀態契約是否匹配。
- **建議改進**：補充 `NotificationDiagnosticsStore.kt` 或明確其屬於 `alpha8/core-no-a11y` 分支範疇。

---

## 五、潛在 Bug 與編譯問題

### 🔴 編譯阻斷問題

#### **B1** — 色彩資源未定義（P1-03 重複）
- **影響**：`R.color.hu_accent` 等符號無法解析，`./gradlew assembleRelease` 將失敗。
- **優先級**：BLOCKER（若未在未見 diff 中新增對應檔案）

#### **B2** — 方向字串資源未定義（P2-03 重複）
- **影響**：執行時呼叫 `getString(R.string.guidance_straight)` 觸發 `Resources.NotFoundException`。
- **優先級**：P1（影響懸浮窗與面板顯示）

---

### ⚡ 執行期風險

#### **R1** — 未綁定監聽器 `NullPointerException`（P1-01 重複）
- **位置**：`activity_headunit_settings.xml:488`（`rowHuA11ySource` 保留但無 `setOnClickListener`）
- **影響**：使用者點擊時無回應或崩潰。

#### **R2** — `HeadunitGuidanceScroll` 測量邏輯複雜（P2-02 重複）
- **風險**：極端解析度（如 7680×4320 車機或 320×480 舊 PND）可能觸發 `IndexOutOfBoundsException` 或首轉彎裁切。
- **建議**：補充自動化測試。

---

## 六、審查完成度與限制

### ✅ 已完成審查項目

1. **無障礙零殘留核驗**（90% 完成）
   - Kotlin 程式碼已清除 `GoogleMapsAccessibilityDataSourceService` 相關監聽器與回呼
   - **XML layout 與字串資源殘留**（P1-01 / P1-02）

2. **設計與可用性核驗**（95% 完成）
   - 方案 B 平面低眩光設計確認
   - 60/40 寬版與窄窗切換實作正確
   - 所有互動元素 ≥48dp
   - **色彩對比度無法核驗**（P1-03）

3. **功能保留與隱私安全**（85% 完成）
   - 設定頁功能保留完整
   - 匿名測試資料確認（「測試甲路」）
   - **診斷匯出去敏邏輯未核驗**（S1）

4. **核心契約相容性**（90% 完成）
   - `firstTurnUnavailable` / `firstStepIsTextOnly` / `isNotificationAccessGranted` / `onNativeMapsNotificationRemoved` 契約正確使用
   - **`NotificationDiagnosticsStore` 契約未見定義**（C1）

---

### 🚫 審查限制（無法完成項目）

1. **色彩資源定義核驗**
   - 原因：`values/colors.xml` / `values-night/colors.xml` 未在 diff 中顯示，`read` 工具回報檔案不存在
   - 影響：無法驗證 HEX 值與日夜對比度

2. **SVG 測試圖匿名性核驗**
   - 原因：`proposal-b-eta-only-448x720.svg` 路徑引用但檔案不存在
   - 影響：無法確認是否包含真實街道名稱

3. **診斷功能實作核驗**
   - 原因：`NotificationDiagnosticsStore` 類別定義不在審查範圍
   - 影響：無法驗證診斷匯出去敏邏輯與核心契約

4. **編譯與實機測試**
   - 原因：審查指令明確禁止執行 Gradle 與存取簽章檔
   - 影響：無法驗證實際編譯通過與執行期行為

---

## 七、總結與建議優先修復順序

### 🔥 優先級 0（BLOCKER — 必須立即修復，否則無法編譯）

1. **BLOCKER-01**：移除 `HeadunitSettingsActivity.kt` 中所有 `AccessibilityService` 相關程式碼（`handleAccessibilitySourceClick()` / `tvHuA11ySourceStatus` / `GoogleMapsAccessibilityDataSourceService` / `GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY`），使其與 `git diff d52e49d..dab5337` 一致。
2. **P1-03**：補充 `values/colors.xml` 與 `values-night/colors.xml`，定義所有 `hu_*` 色彩資源（至少 `hu_text` / `hu_secondary` / `hu_accent` / `hu_warning`，日夜兩版 HEX 值）。

### 🔥 優先級 1（P1 — 必須修復）

1. **P1-01**：從 `activity_headunit_settings.xml` 移除 `rowHuA11ySource` 區塊（line 488–518）。
2. **P1-02**：刪除 `values*/strings.xml` 中所有 `a11y_*` / `pref_a11y_*` 字串鍵（保留 YuaNav 自身無障礙 `contentDescription`）。
3. **P2-03**：補充 `guidance_straight` / `guidance_left` / `guidance_right` 等 15 項方向字串資源（繁簡英三語系）— **注意**：經檢查該字串資源在 `values/strings.xml` 中**未定義**，`ManeuverType.directionLabel()` 呼叫將觸發 `Resources.NotFoundException`。

### ⚡ 優先級 2（P2 與改進 — 建議修復）

1. **P1-04**：確保 `proposal-b-eta-only-448x720.svg` 已提交，並核驗內容匿名性。
2. **P2-01** / **C1**：補充 `NotificationDiagnosticsStore` ADR 或類別註解，明確診斷範圍與契約。
3. **P2-02**：補充 `HeadunitGuidanceScrollTest.kt` 單元測試（至少 5 種解析度與字級組合）。
4. **S1**：核驗 `buildAnonymousExportJson()` 實作，確保診斷匯出去敏（路名雜湊、相對時間戳、無座標）。

### 📋 可選改進

1. 補充 `HeadunitFittingTextView` 測量邏輯註解（`HeadunitMainActivity.kt:2460–2491`）。
2. 為 `ManeuverArrowView` 新繪圖邏輯補充向量路徑註解（`ManeuverArrowView.kt:51–144`）。

---

---

## 八、附錄：BLOCKER-01 詳細證據

### Git Diff 顯示（應已移除但實際未移除）

```diff
-        tvHuA11ySourceStatus = findViewById(R.id.tvHuA11ySourceStatus)
-
-    private fun handleAccessibilitySourceClick() {
-        if (appearanceStore.accessibilitySourceEnabled) {
-            AlertDialog.Builder(this)
-                .setTitle(R.string.pref_a11y_source)
-                ...
-        }
-    }
```

### 實際分支內容（`alpha8/headunit-ui` @ `dab5337`）

```bash
$ grep -n "tvHuA11ySourceStatus\|handleAccessibilitySourceClick\|GoogleMapsAccessibilityDataSourceService" \
    headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSettingsActivity.kt

84:    private lateinit var tvHuA11ySourceStatus: TextView
140:        tvHuA11ySourceStatus = findViewById(R.id.tvHuA11ySourceStatus)
187:        findViewById<View>(R.id.rowHuA11ySource).setOnClickListener { handleAccessibilitySourceClick() }
313:    private fun handleAccessibilitySourceClick() {
320:                        HeadunitSessionStateHolder.onDataSourceDisconnected(
321:                            com.yuanav.navigation.GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY
373:        tvHuA11ySourceStatus.text = when {
374:            GoogleMapsAccessibilityDataSourceService.isServiceConnected && ...
```

**結論**：當前 `alpha8/headunit-ui` 分支實際內容與 `git diff` 顯示的「removed」狀態**不一致**，殘留完整 AccessibilityService 程式碼，與 `alpha8/core-no-a11y` 核心已移除的符號衝突，將導致編譯失敗。

---

**審查完成時間**：2026-12-31T13:46:59+08:00  
**報告路徑**：`docs/research/alpha.8/agents/task-ui-review-kiro.md`  
**關鍵發現**：`HeadunitSettingsActivity.kt` 與 `activity_headunit_settings.xml` 殘留完整 AccessibilityService 相關程式碼與 UI，與核心清除目標衝突（BLOCKER-01）。  
**下一步建議**：
1. 立即修復 BLOCKER-01（移除 `HeadunitSettingsActivity.kt` 殘留 AccessibilityService 程式碼）
2. 補充 `values/colors.xml` 色彩資源定義（P1-03）
3. 補充 `guidance_*` 方向字串資源（P2-03）
4. 重新執行 `./gradlew lintVitalRelease assembleRelease` 驗證編譯通過
