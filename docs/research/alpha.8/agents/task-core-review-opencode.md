# YuaNav `v0.1.0-alpha.8` Task Core 獨立審查報告（OpenCode）

| 項目 | 內容 |
|---|---|
| 審查對象 | `alpha8/core-no-a11y` 分支 commit `a420cc9`（parent `d52e49d`） |
| 審查範圍 | T01 無障礙徹底移除與 schema v6→v8 遷移；T03 通知解析／隱私／繁簡英／ETA／Then／衝突／`firstTurnUnavailable`／`firstStepIsTextOnly`；T03.4 匿名診斷白名單、上限、一鍵清除、SAF JSON；P2-1..P2-4 與 T05/T06 融合引擎、競態、空指標、鎖順序 |
| 方法 | 全程唯讀，僅以 `git show a420cc9:<path>`、`git grep ... a420cc9`、`git diff d52e49d..a420cc9` 靜態核對；未修改原始碼、未執行 Gradle、未存取簽章檔 |
| 注意 | 目前 working tree 停在 `d52e49d`；本報告所有行號均為 `a420cc9` 內容，非工作區舊檔 |
| 規格依據 | `docs/research/alpha.8/02-notification-field-investigation.md`、`docs/research/alpha.8/04-session-fusion-and-arrival.md`、`docs/research/alpha.8/agents/task-b-notifications-and-core-codex.md`、`docs/research/adr/ADR-015-no-accessibility-and-headunit-ui-redesign.md` |

## 總結

**結論：不通過，不可合併／不可發佈。** 目前 `a420cc9` 至少存在 4 個 BLOCKER：T01 刪除無障礙元件後仍保留大量呼叫與資源引用（造成 `headunit` 模組與測試直接編譯失敗，且 UI／三語字串未清除）；T03.4 匿名診斷僅有資料層，完全沒有停車手動啟停、一鍵清除、預覽或 SAF 匯出 UI；T05 的「有 ETA、無首步／純文字操作」呈現契約未被主面板與 overlay 消費，且規格要求的三語 `guidance_turn_unavailable` 字串不存在。另有 3 個 P1 與 10 個 P2 需要在合併前一併修正。

## 已確認正確／部分完成（供對照）

- **通知隱私基線良好**：`backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleMapsNotificationParser.kt:531` 已將 `rawSemanticSummary` 設為 `null`；全 repo grep 無 `CONTEXT_IGNORE_SECURITY`、`RemoteViews.apply`、`Icon` drawable 載入或原始通知文字 Log；`GoogleMapsNotificationCompanionService.kt` 僅使用公開 `Notification.extras.get(...)` 與白名單 metadata。
- **匿名診斷白名單欄位存在**：`headunit/src/main/kotlin/com/yuanav/headunit/NotificationDiagnosticsStore.kt:14-248` 已限制事件 64 筆（`MAX_EVENTS` 行 16）、序列化 32 KiB（行 17）、留存 15 分鐘（行 18）、capture 5 分鐘（行 15），欄位／狀態／type／lengthBucket／hints／ruleIds／category／fusionDecision／messageCode 均為白名單（行 122-169、230-248），未存入原始文字、路名、key/tag/id、精確座標或精確時間。
- **P2-1 主要方向已實作**：移除壁鐘預檢；`versionIndex` 有界 64 筆／10 分鐘（`GoogleMapsNotificationCompanionService.kt:47-48,54,395-412,601-606`）；arrival 連續性檢查存在（行 448-459）。
- **P2-2 已實作**：`onListenerConnected` 重連掃描在 `GoogleMapsNotificationCompanionService.kt:425-427` 提前 return，不寫入 `trackedNotification`／`latestBySource`／TTL／coordinator。
- **P2-3 已實作**：`retiredRevisions` 為 access-order `LinkedHashMap`，上限 32、TTL 120 秒（`navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngine.kt:32-33,48,227,413,854-857`）。
- **v8 遷移核心可運作**：`ui-core/src/main/kotlin/com/yuanav/ui/YuaNavAppearanceStore.kt:124-177` 已把 `runAlpha8UpgradeMigrationIfNeeded()` 串入 v6 遷移入口，`CURRENT_SCHEMA_VERSION = 8`（行 394），會移除兩舊鍵、保留其餘偏好，且對備份帶回舊鍵／schema 已達 8 仍會清除；`resetToDefaults()` 行 373-374 也移除舊鍵；Main／Settings 已在用偏好前呼叫（`HeadunitMainActivity.kt:279`、`HeadunitSettingsActivity.kt:106`）。仍有 P2 原子性與 service-only 缺口，見下文。
- **T06 鎖順序未見反向取得**：`HeadunitSessionStateHolder.kt:275-313` 在 `stateLock` 內呼叫融合引擎並寫診斷；診斷層未回頭取得 holder/engine 鎖，無觀察到 lock inversion。
- **T03 多語解析主體存在**：繁簡英 Then／隨後／接著（`GoogleMapsNotificationParser.kt:66-68`）、`朝…前進`／`前往`／匝道／圓環出口（行 61-64、280-296、398-402）、`.5 km`／全形數字／千分位（行 46、621-635、774-801）皆有實作。

## BLOCKER

### BLOCKER-1：T01 刪除無障礙服務／enum／屬性後，主程式與測試仍大量引用，編譯必然失敗

`a420cc9` 已刪除 `GoogleMapsAccessibilityDataSourceService.kt`、`GoogleMapsAccessibilityParser.kt`、`yuanav_maps_accessibility_config.xml`，並移除 `GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY`、`ACCESSIBILITY_TTL_MS`、`EnvironmentCapabilities.accessibilityAssistEnabled`、`YuaNavAppearanceStore.accessibilitySourceConsented/Enabled` 與 `NavigationCoordinator.onNativeMapsNotificationRemoved` 的 `hasOtherLiveSource` 參數，但下列引用未清理：

- `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitMainActivity.kt`
  - `:393` 仍傳入已不存在之 `hasOtherLiveSource = hasOtherLive`（比對 `navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationCoordinator.kt:609-613` 的簽章已無此參數）
  - `:404`、`:471` 仍呼叫已刪除的 `GoogleMapsAccessibilityDataSourceService.setObservationListener`／`clearObservationListener`
  - `:714` 仍呼叫已刪除的 `showAccessibilityConsentOrOpenSettings()`（函式本體在 `:1412-1422` 又引用已刪除屬性與字串）
  - `:797-799` 仍設定 `accessibilityAssistEnabled` 並讀取 `accessibilitySourceConsented/Enabled`
  - `:1324-1330` 仍使用 `GoogleMapsAccessibilityDataSourceService.isServiceConnected`、已刪除屬性與 `env_a11y_ok/off`
  - `:1391`、`:2019`、`:2023`、`:2222` 仍引用服務、`GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY`／`telemetry_source_a11y`
- `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSettingsActivity.kt`
  - `:187` 仍綁定 `rowHuA11ySource` 到 `handleAccessibilitySourceClick()`；`:313-341` 整個函式仍引用已刪除屬性、已刪除 enum 與 `ACTION_ACCESSIBILITY_SETTINGS`
  - `:373-379` 仍讀取 `GoogleMapsAccessibilityDataSourceService.isServiceConnected`、`accessibilitySourceEnabled`
  - `:1032` 舊診斷對話框仍輸出 `Passive Accessibility Connected` 並存取已刪除符號
- `headunit/src/main/kotlin/com/yuanav/headunit/LargeFontNavigationOverlayService.kt:352` 仍列舉 `GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY`
- 測試仍引用已刪除 API：
  - `headunit/src/test/kotlin/com/yuanav/headunit/HeadunitGuidanceReliabilityTest.kt:299` 引用 `GoogleMapsAccessibilityDataSourceService.onAccessibilityObservationWithSession`
  - `headunit/src/test/kotlin/com/yuanav/headunit/HeadunitMultiResolutionUiTest.kt:154,156,159-161` 引用已刪除 enum 與 `GuidanceCapabilityMatrix.ACCESSIBILITY_TTL_MS`
- 另 `activity_headunit_main.xml:898` 仍保留 `btnEnableA11yAssist`，`HeadunitMainActivity.kt:713-715` 仍為其註冊點擊；`activity_headunit_settings.xml:355-388` 仍保留 `rowHuA11ySource`／`tvHuA11ySourceStatus`。即使移除程式引用，UI 仍屬 T01 要求清除的無障礙入口。

**影響**：`headunit` 主程式與 instrumentation/unit tests 無法編譯，T01「徹底移除」未達成。須完整清除上述呼叫端、佈局、id 與監聽器，並以 `git grep` 確認除遷移鍵與歷史文件外不再出現 `GOOGLE_MAPS_ACCESSIBILITY`／`GoogleMapsAccessibility`／`ACCESSIBILITY_TTL_MS`。

### BLOCKER-2：T01 三語字串與說明文字未清除／仍宣傳無障礙輔助

- `headunit/src/main/res/values/strings.xml`：`:250-284` 仍保留 `a11y_service_label`、`a11y_service_description`、`env_a11y_ok/off`、`pref_a11y_source(_desc)`、`a11y_consent_title/body`、`btn_a11y_consent_agree`；`:305` 仍有 `btn_enable_a11y_assist`；`:297` 的 `ocr_disclosure_body` 仍寫「優先使用低延遲零錯字之『導航通知＋可選被動無障礙』」，屬殘留宣傳文案。
- `headunit/src/main/res/values-en/strings.xml`：`:239-273`、`:294` 保留同名英文鍵（含 `a11y_service_label`、`pref_a11y_source`、`a11y_consent_body`、`btn_enable_a11y_assist`）。
- `headunit/src/main/res/values-zh-rCN/strings.xml`：`:239-273`、`:294` 保留同名簡體鍵。
- `telemetry_source_a11y`／`telemetry_source_fused_maps` 仍存在於三語資源（隨上述區塊），且被 `HeadunitMainActivity.kt:2017-2024`、`LargeFontNavigationOverlayService.kt:352` 引用；應依規格移除三語鍵並改寫其餘提到無障礙的說明文字。
- `headunit/src/main/res/layout/activity_headunit_main.xml:898` 與 `activity_headunit_settings.xml:355-388` 仍保留無障礙按鈕／設定列，屬 T01 明確要求刪除的 UI。

**影響**：即使修正編譯，車機 UI 與設定頁仍可見已承諾移除的無障礙入口，違反 ADR-015 決議 1 與 T01 驗收（合併 Manifest、APK、可執行程式碼與三套資源均不得出現舊元件／入口）。

### BLOCKER-3：T03.4 匿名診斷只有資料層，沒有 UI、停車手動啟停、一鍵清除與 SAF JSON 匯出

- `headunit/src/main/kotlin/com/yuanav/headunit/NotificationDiagnosticsStore.kt` 已實作 `startCapture()`（`:45`）、`stopCapture()`（`:49`）、`clearAndStop()`（`:53`）、`buildAnonymousExportJson()`（`:89`）、`getStatusSummary()`（`:67`），但全 repo 生產程式只有 `GoogleMapsNotificationCompanionService.kt:142` 在權限撤銷時呼叫 `clearAndStop()`；`startCapture`／`stopCapture`／`buildAnonymousExportJson` 僅被 `HeadunitGuidanceReliabilityTest.kt:92-113` 呼叫，沒有任何 UI 入口、沒有 `ACTION_CREATE_DOCUMENT`、沒有「預覽白名單後匯出匿名診斷」流程、沒有固定檔名 `yuanav-notification-diagnostics.json` 的實作。
- `HeadunitSettingsActivity.kt:1019-1044` 的 `showDiagnosticsDialog()` 只是舊版純文字 `AlertDialog`，完全未讀取 `NotificationDiagnosticsStore`；且 `:1024` 仍硬編碼 `v0.1.0-alpha.7 (versionCode=7)`，`:1032` 仍列印已刪除的無障礙狀態，與 alpha.8 不符。
- 規格要求的「預設關閉、僅停車時手動啟動」沒有停車狀態檢查：`NotificationDiagnosticsStore.startCapture()` 行 45-47 直接接受任何呼叫者的時間戳，無車輛／停車條件約束；且因無 UI，使用者無法手動啟停。
- 規格要求的「一鍵停止並清除」與「待機、無 callback、缺公開欄位、未命中、被拒與未顯示各有固定代碼」在 UI 無呈現；`getStatusSummary()` 行 67-73 亦無任何 UI 消費。
- `recordDisplayState()` 目前只在 `HeadunitSessionStateHolder.kt:293-309` 的「攝入成功」路徑呼叫，並非 UI 實際套用 visibility 後的結果；`surface` 亦硬編碼為 `"HEADUNIT"`（`NotificationDiagnosticsStore.kt:81-83`），與規格「實際 UI 顯示狀態」及 overlay 狀態追蹤有落差。

**影響**：T03.4 的驗收主體（停車時本機擷取 → 檢視狀態 → 一鍵清除／SAF 匯出匿名 JSON）完全不可用，使用者無法依規格在 Tab S9 一鍵定位欄位缺口；僅有未接線的資料結構與單元測試。

### BLOCKER-4：T05「有 ETA、無首步／純文字操作」呈現契約未接入主面板與 overlay，且三語短句字串不存在

- 主面板入口 `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitMainActivity.kt:1946-1966` 的 `renderActiveRealTelemetry()`：
  - `:1950-1953` 以 `fused.isRerouting || (fused.primarySource != null && fused.maneuvers.isNotEmpty())` 作為是否渲染的閘門。若僅有新鮮 ETA 而無 maneuver（`firstTurnUnavailable == true`），會落入 `:1955-1966` 的等待卡，把真實 ETA 隱藏，違反 T05 規格「首步清單是否非空與 `primarySource` 不再是 ETA 的顯示閘門」。
  - `renderFusedGuidance()` `:1984-2129` 完全未檢查 `firstTurnUnavailable` 與 `firstStepIsTextOnly`；`:2058-2088` 只要有 `firstManeuver` 就固定顯示 hero 卡，`:2075` 直接畫 `first.maneuver`（純文字操作時為 `ManeuverType.UNKNOWN`），`:2079` 在無距離時顯示大字 `value_unknown`，`:2087` 在無路名時也顯示 `value_unknown`，違反「隱藏箭頭／UNKNOWN 圓點／距離、不捏造方向」及 `firstStepIsTextOnly` 不畫方向箭頭之要求。
  - `:2017-2024` 仍包含 `GOOGLE_MAPS_ACCESSIBILITY` badge 分支（同 BLOCKER-1）。
- Overlay `headunit/src/main/kotlin/com/yuanav/headunit/LargeFontNavigationOverlayService.kt:331-411`：
  - `:349` 同樣以 `fused.primarySource != null && fused.firstManeuver != null` 作為進入正常呈現的閘門，ETA-only 狀態落入 `:405-411` 的等待文案，真實 ETA 消失。
  - `:364-370` 直接以 `first.maneuver` 設定箭頭、以 `value_unknown` 填距離／文字；`firstStepIsTextOnly` 與 `firstTurnUnavailable` 均未處理，`:405-411` 也仍畫 `ManeuverType.UNKNOWN`。
- 規格要求新增的 `guidance_turn_unavailable`（繁中「尚未取得轉彎資訊」、簡中「尚未获取转弯信息」、英文「Turn guidance unavailable」）在 `values/strings.xml`、`values-en/strings.xml`、`values-zh-rCN/strings.xml` 均無命中（`git grep guidance_turn_unavailable ...` 為 0 筆）；`firstTurnUnavailable`／`firstStepIsTextOnly` 僅存在於 `GuidanceDataSourceModels.kt:170-172`、`NavigationGuidanceFusionEngine.kt:521,612-619`、`HeadunitSessionStateHolder.kt:304` 的診斷碼與測試，未被任何 UI 呈現層消費。
- `firstStepIsTextOnly` 狀態下，`renderFusedGuidance` 仍會把 `instructionText` 放入 hero 路名欄並保留箭頭／距離欄，而非規格的「顯示可信文字性操作＋ETA、不畫方向箭頭」；`firstTurnUnavailable` 狀態下（例如僅有 ETA）主面板直接不顯示 ETA。

**影響**：Tab S9「有 ETA 但首步未知」正是本次 alpha.8 的核心使用者痛點；目前實作仍會顯示等待卡或 UNKNOWN 大字，T05 驗收不可通過。

## P1

### P1-1：T03 首步候選未排除摘要／目的地標籤，「前往…」可被誤認為首步

- `backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleMapsNotificationParser.kt:368-379`：
  - `candidateLines` 行 368-373 納入 `primaryTitleLine`、`primaryTextLine`、`cleanSub`、`nonThenExtraLines`；`sourceCandidates` 行 374-375 更把 `fieldLines.map { it.text }` 全部（包含 `android.subText`／`infoText`／`summaryText`／`tickerText`／`shortCriticalText`）加入，再形成 `allCandidates`（行 376）。
  - `instructionLine` 行 377-379 僅憑 `detectManeuver(it) != UNKNOWN || isTextOnlyInstruction(it)` 取第一筆；`isTextOnlyInstruction` 行 719-725 又將任何以「前往」開頭的文字視為可信文字性操作。因此摘要／目的地標籤（例如 `前往台北101`、`前往測試甲路`）會被當成首步，`nextRoad` 行 421-422 被清為 `null`，`instructionText` 行 446 直接帶出標籤文字。違反 T03 規格「摘要／目的地標籤不成立首步」。
- 建議：只從「明示指令欄位」候選（title/text/textLines 的指令行）挑選；摘要／subText／infoText 不參與首步判定，或對「前往…」要求同欄位存在操作／目的地分離證據，並補上目的地標籤反例測試。

### P1-2：T03 欄位擷取的全域 8 行上限與 200 字丟棄，會遺失 `EXTRA_TEXT_LINES` 首步並誤標 `truncated`

- `headunit/src/main/kotlin/com/yuanav/headunit/GoogleMapsNotificationCompanionService.kt:49-50`：`MAX_EXTRA_LINES = 8`、`MAX_FIELD_CHARS = 200` 為所有欄位共用。
- `appendField()` 行 250-267：對每個欄位（含 `android.title`、`title.big`、`text`、`bigText`、`subText`、`infoText`、`summaryText`、`tickerText`、`shortCriticalText` 等）逐行加入同一個 `parsedLines`；一旦 `parsedLines.size >= 8`（行 253）即直接跳過後續所有欄位。若 title／text 等多行或 expanded 欄位先佔用額度，`EXTRA_TEXT_LINES` 行 318-331 的指令行會被整批丟棄，直接重現「ETA 有值但首步遺失」的 alpha.7 問題。
- 行 258-262 與 324-327：超過 200 字係直接 `return@forEachIndexed` 丟棄整行，而非截斷至 200 字並保留可解析內容；規格要求「最多 8 行／每行 200 字，標記 `truncated`」，目前可能因一行過長而完全失去該行（特別是長標題或合併通知）。
- `truncated` 變數行 216 為全域旗標；行 332-335 在處理 `android.textLines` 後以全域 `truncated` 判斷是否把 `android.textLines` 標成 `truncated`。若先前 `appendField` 已因 title 等欄位超過上限而設為 true（行 254、259），`textLines` 本身即使完整也會被誤標 `truncated`；`appendField` 內已有 per-field `fieldTruncated`（行 250、268-270），`textLines` 分支應使用獨立旗標。
- 建議：`parsedLines` 依欄位各自限制（或僅對 `textLines` 套用 8 行／每行 200 字截斷上限），保留 expanded/base provenance，不讓其他欄位消耗 textLines 額度；`truncated` 改為 per-field 狀態，並補測試涵蓋 title 多行＋textLines 8 行、超長行截斷、`truncated` 歸屬。

### P1-3：P2-4 `reroutingActive` 的 liveSequence 邊界會永久拒絕無 liveSequence 的來源，且非 Maps 來源繞過版本檢查

- `navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngine.kt:314-327`：
  - 行 315-317：若 `rerouteBoundaryLiveSequence != null`（由 Maps 通知 reroute 建立），任何 `observation.liveSequence == null` 的來源（AA Channel 10、實驗 OCR、模擬或未帶 live 序號的觀測）會使 `sequenceAfterBoundary = false`，即使 `observedMonotonicMs` 已嚴格新於 `rerouteBoundaryMonotonicMs` 仍永久被 `:327` 拒絕，直到邊界被別的事件重設。這使 P2-4 在跨來源重規劃後可能永遠無法恢復顯示新路線，違反 T06「真正新 live 版本立即恢復」及「未有有效 live 印記的遺留回呼不得靠時戳解除，但具有效 live 證據者應可恢復」的設計；至少需區分「邊界來源為通知」與「候選來源是否具備可比序號」，對無序號來源以 `observedMonotonicMs > boundary` 加上來源可信度／版本證據判定，而非一律拒絕。
  - 行 324-326：`newNotificationVersion` 對 `observation.source != GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION` 直接回傳 `true`，未驗證版本是否不同於 pre-reroute／marker／scan 歷史；建議至少要求來源自身版本或序號嚴格前進，並在 `rerouteBoundaryNotificationVersion` 為非 Maps 或 null 時採用明確的拒絕條件。
  - 另 `:273-288` 在 `reroutingActive` 下收到 reroute 觀測時，未比對相同 `notificationVersion`／同源序號即更新 `rerouteBoundaryMonotonicMs`、`rerouteBoundaryLiveSequence`、`rerouteBoundaryNotificationVersion`（行 278-281）；重複同版本 reroute（即使繞過 service 去重或來自其他入口）會推進邊界，且 `boundaryLiveSequence` 直接覆寫而非只允許前進，可能被較低序號／null 重置。應依規格「重複 reroute 同版本直接忽略；確實更新的 reroute 只推進接受邊界與最新版本」處理。

## P2

### P2-1：T03 `ETA_TIME_REGEX` 的 ETA 前後綴皆可選，裸 `H:MM` 會被誤判為 ETA

- `backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleMapsNotificationParser.kt:57-59`：正規式同時以 `(?:前綴)?` 與 `(?:後綴)?` 包住時間，因此任何合法的 `H:MM`（例如路名、營業時間、門牌或描述中的 `13:15`）都會被 `extractEtaText()`（`:657-676`）命中並回傳為 `etaText`；僅檢查小時／分鐘範圍（行 662-672），未要求明示 ETA 詞界或上下文。規格要求「嚴格 `ETA` 詞界與合法 12/24h 時間」。
- 目前 `metricsBlob` 只含 `cleanSub` 與非 Then extra lines（`:404-409`），縮小部分誤判面，但摘要／目的地含時間仍可能被當 ETA，進而通過導航分類並影響 `firstTurnUnavailable`。建議：裸時間不接受，或僅在 ETA 關鍵字（`ETA`／`預計抵達`／`到達時間` 等）同一子句內接受；補裸時間反例與合法 12h/24h 正例測試。

### P2-2：T03 `toSnapshot()` 的 `instructionText` 取 `rawTitle` 而非已解析指令

- `backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleMapsNotificationParser.kt:571`：`instructionText = parsed.rawTitle`，而同一次解析已在 `:446` 產生 `instructionText = bestInstructionLine?.let(::instructionClause)`。若 `title` 含有 `Then…` 或摘要／目的地文字，legacy `NavigationSnapshot` 會把整段原始標題放入首步指令，與融合觀測的 `instructionText` 不一致；T05 也要求 legacy snapshot 不得捏造或錯置指令。
- 影響目前限於測試／legacy 呼叫端（生產 UI 已直接吃 `FusedGuidanceState`，`toSnapshot` 僅測試呼叫），仍應改為 `parsed.instructionText` 或明確定義 legacy 欄位語意，並補 `Then`／多行 title 的快照測試。

### P2-3：T03 未排除 `Notification.CallStyle`，且診斷白名單允許 `CALL` 類別

- 全 repo `git grep CallStyle a420cc9` 無命中；`GoogleMapsNotificationCompanionService.kt:201-518` 對 Maps 套件通知只做 `isLikelyNavigationNotification` 判斷（`:368-380`），沒有以 `Notification.CallStyle` 或 `isCallStyle` 排除通話樣式通知的檢查。
- `headunit/src/main/kotlin/com/yuanav/headunit/NotificationDiagnosticsStore.kt:244` 的 `ALLOWED_CATEGORIES` 包含 `"CALL"`，與規格「CallStyle：排除且不進診斷」不一致。雖目前 listener 僅處理 `com.google.android.apps.maps`，實際跨 App 通話通知已被套件閘門擋下，仍屬規格明確要求的排除條件缺失；建議檢查 `notif.style` 是否為 `Notification.CallStyle`（或等價 API）並從診斷類別白名單移除 `CALL`（或明文只允許非通話 Maps 通知），補 CallStyle 測試。

### P2-4：P2-1 arrival 連續性表以 `clear()` 清空所有 key，僅保留最後一筆導航通知

- `headunit/src/main/kotlin/com/yuanav/headunit/GoogleMapsNotificationCompanionService.kt:481-493`：每收到一筆非 arrival／非 reroute 的已接納導航通知，先 `acceptedNavigationByKey.clear()` 再只寫入當前 `continuityKey`（`:483-489`）。若 Maps 同時存在不同 key 的導航／通知卡（或使用者切換 Maps 通知 key），先前 key 已建立的新鮮非 arrival 狀態會被清掉，之後該 key 的合法 explicit arrival 會因 `previous == null` 在 `:448-459` 被拒絕，違反 P2-1「同 key/user 至少一則已接納且仍具時效的非 arrival 導航狀態」。
- 表本身已以 `NotificationIdentity` 為 key 且上限 64，無需全域 `clear()`；應只更新／淘汰該 key 的過期項目，並保留其他 key 的新鮮 tombstone。補多 key 交錯與過期測試。

### P2-5：P2-4 `revisionTransition` 對 `liveSequence == null` 的來源同樣可能誤拒

- `navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngine.kt:244-251`：當 `activeRouteRevision` 存在且新觀測 `routeRevision` 不同時，若 `lastRouteTransitionLiveSequence != null`，無 `liveSequence` 的來源（AA／OCR／模擬）會因 `observation.liveSequence == null` 直接回傳 `evaluate(evalNow)` 被拒絕，即使其 `observedMonotonicMs` 已更新、`routeEpoch` 已匹配。
- 若這是刻意要求非空 revision 來源必須帶 producer 序號，應在契約與測試中明確限制來源種類；否則應使用 `routeRevision != null` 的版本證據分支處理，不應以 `liveSequence` 欄位存在與否作為跨來源 universal gate。補 AA／無序號來源在 revision 轉換後的測試。

### P2-6：T06 `clearAll()` 與來源斷線未重置 `lastObservedMonotonicBySource`

- `navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngine.kt:137-149` 的 `clearAll()` 清了 `latestBySource`、快取與 reroute 邊界，但未清 `lastObservedMonotonicBySource`；`onSourceDisconnectedOrRevoked()` `:156-161` 只移除 `latestBySource` 與快取，也未清該來源的最後單調時間戳（對照 `startNewSession()` `:105` 與 `closeSession()` `:127` 都有清）。
- 若同一 session 內執行 `clearSessionTelemetry()`（holder `:340-354` 呼叫 `fusionEngine.clearAll()`）或來源斷線後，來源以較舊／被測試注入的 monotonic 或相同時間戳重新送觀測，會因 `:235-238` 的 `observation.observedMonotonicMs < lastFromSource` 被拒；正常 `elapsedRealtime` 單調遞增時影響較小，但與「clear 後以新 epoch 接受新來源狀態」及測試可注入時鐘契約不一致，且與 `closeSession` 行為不對稱。建議一併清除該來源或全部 `lastObservedMonotonicBySource`，並補 clear 後重新接受之測試。

### P2-7：T06 arrival 的「最新可信來源」在時間戳相同時無決定性 tie-break

- `navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngine.kt:587-591`：`newestTrustedObs = freshObsList.maxBy { it.observedMonotonicMs }`，若兩個來源 `observedMonotonicMs` 相同，`maxBy` 回傳順序取決於 `latestBySource`（LinkedHashMap 插入順序）；可能出現一筆 explicit arrival、一筆 ongoing 同時間戳，結果取決於插入先後而誤判抵達或漏判抵達。規格對跨來源無序號可比時要求「邊界毫秒相同視為未證明較新」，arrival 應保守處理：同時間戳且來源不同時不得以 arrival 覆蓋其他來源的 ongoing 狀態，或需定義一致優先序（同來源 liveSequence）。補同毫秒跨來源衝突測試。

### P2-8：T06 overlay `pushFusedGuidance()` 以呼叫當下快照排程，可能讓舊狀態覆蓋新狀態

- `headunit/src/main/kotlin/com/yuanav/headunit/LargeFontNavigationOverlayService.kt:76-78`：`pushFusedGuidance(fused)` 直接把傳入的 `fused`（或呼叫當下 evaluate 的結果）捕獲進 `mainHandler.post { instance?.renderFusedGuidanceNow(fused ?: ...) }`。若主執行緒短時間排入多個 post，且呼叫端在鎖外呼叫 push（`HeadunitSessionStateHolder.kt:234,260,312,336,352,384` 皆於 `synchronized(stateLock)` 結束後才 push），兩個來源執行緒可能先後反轉 post 順序：舊事件較晚排入，main thread 最後執行舊快照，覆蓋較新的 overlay 畫面，直到 watchdog 5 秒後（`:97-109`）才修正。T06 明確要求「已排隊的舊渲染不覆蓋新畫面」。
- 建議讓 `pushFusedGuidance` 的 main-thread runnable 一律在執行當下呼叫 `HeadunitSessionStateHolder.evaluateFreshGuidance()`（或攜帶 monotonic 版本並在 render 前比對 latest），不要捕獲舊 `FusedGuidanceState`；`pushGuidanceUpdate`／`pushAaTelemetryUpdate` 已是執行當下 evaluate（`:81-87`），可統一。補延遲 post 與清除 telemetry 競態測試。

### P2-9：T01 v6→v8 遷移未單一原子提交，且 service-only 啟動未執行遷移

- `ui-core/src/main/kotlin/com/yuanav/ui/YuaNavAppearanceStore.kt:124-177`：`runAlpha6UpgradeMigrationIfNeeded()` 在 `:140-152` 先以獨立 `editor.commit()` 寫入 schema 6，之後才呼叫 `runAlpha8UpgradeMigrationIfNeeded()`，後者 `:172-176` 又做第二次 `prefs.edit()...commit()`。規格要求「v6 動作及 v8 刪鍵在單一同步提交下完成，提交失敗下次啟動重試」。目前兩次提交若第一次成功、第二次失敗，下次啟動 `prevSchema >= 6` 仍會走 `:126-127` 呼叫 v8 重試，功能上可收斂，但不符合單次原子提交與文件承諾；且若程序在兩次 commit 間被殺，暫時出現 schema 6 但舊鍵仍在的中間態。
- 規格也要求「service-only 啟動也應在初始化 Headunit 共用偏好時跑同一冪等刪鍵」；目前只有 `HeadunitMainActivity.kt:279` 與 `HeadunitSettingsActivity.kt:106` 呼叫，`GoogleMapsNotificationCompanionService`／`LargeFontNavigationOverlayService` 啟動時未呼叫（`git grep runAlpha6UpgradeMigrationIfNeeded` 無 service 命中）。若使用者升級後只由背景 service 啟動而從未開 UI，舊鍵仍在偏好中。建議合併單一 `commit()`（或至少把 v6/v8 寫入整併成同一 edit）並在 service 初始化共用偏好時執行冪等刪鍵。

### P2-10：T03.4 診斷的 display 狀態在「攝入時」而非「實際渲染後」記錄，與規格不符

- `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSessionStateHolder.kt:293-309` 在 `ingestGuidanceObservationWithResult()` 接受觀測時立即 `recordDisplayState(...)`；但實際 `HeadunitMainActivity.renderFusedGuidance()`（`:1984-2129`）與 overlay（`LargeFontNavigationOverlayService.kt:331-411`）後續可能因 T05 未實作、版面容量、語言切換或等待卡而顯示不同內容；`messageCode` 也在 holder 由 `fused.firstTurnUnavailable` 推導，而非由 UI 實際套用 visibility 後回報。`NotificationDiagnosticsStore.recordDisplayState()` `:75-86` 將 `surface` 硬編碼為 `"HEADUNIT"`，無 `PANEL`／`OVERLAY` 區分，無停留時間或實際可見欄位集合。規格要求 `display` 取套用 View visibility 後的結果，避免只記理論 planner；在 B-3/B-4 補 UI 時應由渲染層回報實際顯示狀態，或至少傳入實際 surface 與 visibility 結果。

## 建議修正順序與重審條件

1. 先完成 BLOCKER-1／BLOCKER-2：清除所有已刪除無障礙 API 呼叫端、測試引用、佈局 id、三語字串與說明文字，並確認全 repo（除遷移鍵、歷史文件外）grep 無殘留，讓 `headunit` 與測試恢復編譯。
2. 完成 BLOCKER-4：在 `HeadunitMainActivity` 與 `LargeFontNavigationOverlayService` 實作以 `firstTurnUnavailable`／`firstStepIsTextOnly` 為核心的狀態機，ETA-only 保留 ETA＋「尚未取得轉彎資訊」，text-only 顯示文字操作＋ETA 不畫箭頭，補三語 `guidance_turn_unavailable` 字串與 UI/TalkBack 驗收測試。
3. 完成 BLOCKER-3／P2-10：把 `NotificationDiagnosticsStore` 接到設定頁（預設關閉、停車手動啟停、5 分鐘上限、一鍵停止並清除、白名單預覽、SAF `ACTION_CREATE_DOCUMENT` 匯出 `yuanav-notification-diagnostics.json`），並修正 `showDiagnosticsDialog()` 的 alpha.7 版本字樣與無障礙欄位。
4. 修正 P1-1／P1-2／P1-3 與 P2-1..P2-9（含 CallStyle 排除、per-field 擷取限制、arrival 連續性表保留多 key、reroute/revision 邊界、overlay stale render、遷移原子性與 service 啟動），補齊負面與競態測試後再送審。
