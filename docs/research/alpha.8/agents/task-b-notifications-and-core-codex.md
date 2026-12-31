# YuaNav v0.1.0-alpha.8 Task B 通知與導航核心審查

| 項目 | 審查基準 |
|---|---|
| Provider、Model、Effort | `codex`／`gpt-6.2-sol`／`xhigh`，取自本次 Paseo 執行狀態的 `runtimeInfo` 與 `effectiveThinkingOptionId` |
| 基準 | `d52e49d8c18209dc80b7e44c178d2d6d7d296841`（`d52e49d`），2026-12-31 |
| 方法 | 逐檔靜態追蹤、搜尋呼叫與資源引用、核對 Android 公開 API。裝置條件取自使用者回報。未取得該次通知樣本，未執行建置或裝置重現。下列實作與測試均為規格。 |

**結論。** alpha.7 可從通知摘要取得 ETA，同時漏掉只在 `EXTRA_TEXT_LINES` 或被折疊合併的公開欄位中的首步。它也會把缺失的首步包成 `UNKNOWN`，讓大字面板顯示「未知」。單憑 Tab S9（Android 17）回報，無法確定該次 Maps 是否曾公開首步，以及當時的 ETA 來自明示的抵達時間或剩餘時間換算。alpha.8 應先修欄位分流與呈現，再用本機匿名診斷定位剩餘缺口。Google Maps 原生資料源採使用者授權的通知存取。

## 1. T03　ETA 有而首步未知的追蹤

| 階段 | `d52e49d` 證據與判別方式 |
|---|---|
| ① 未收到 Maps 通知 | `headunit/src/main/AndroidManifest.xml:102–110` 宣告 listener。`GoogleMapsNotificationCompanionService.kt:113–138` 區分連線掃描、斷線、`onNotificationPosted`，先比對 Maps 套件。權限、已綁定、已有 Maps 導航 callback 是三個狀態。另有收到 callback 但 session 尚未開啟的情形，`:173–179` 在取 extras 前即以 `!token.accepting` 返回。`HeadunitSessionStateHolder.kt:75–83,192–247` 顯示起始狀態關閉，由 coordinator 啟動或手動進入面板後才接受。診斷分別計數，畫面上的 ETA 仍可能屬於 session 中先前接受且仍有效的觀測。 |
| ② 收到，首步公開欄位缺失或擷取丟失 | 通知服務 `:178–202,278–283` 先取非空 expanded title／body／subText，每組只保留第一項，故非空摘要能蓋掉 base 首步，反過來也可能遺失有用摘要。`textLines` 每欄最多 200 字、最多 8 筆非空行。只有 `subText`／`infoText` 時會被空內容閘門捨棄。`summaryText`、ticker、custom views、actions、icon、樣式皆未讀。Maps 主畫面能顯示轉彎只證明 Maps 自身掌握該資訊。 |
| ③ 有公開欄位，parser 未取出首步 | `backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleMapsNotificationParser.kt:137–166,283–383` 以整組文字分類，解析時只從 title/text 的非 Then 部分讀首步方向和距離。`textLines` 的非 Then 行會流入摘要，所以同一行集合可使通知通過分類與取得 ETA，卻無法供應第一步。arrival/reroute 亦只看 title/text/subText（`:296–297`）。例 `title=導航中`、`textLines=[「向右轉進入測試甲路」,「ETA 14:20」]`，基準可產生右轉未知且 ETA 有值，無須光靠猜詞即可解釋症狀。`nextRoadOrTitle` 直接取 `primaryTextLine ?: primaryTitleLine`（`:364`），可把摘要誤當路名。 |
| ④ 解析成功，後續閘門或選擇使首步消失 | 分類發生在 parse 前（服務 `:204–215`）。分類先掃非導航詞，類別 `navigation` 才可直接過，其他通常需 ongoing 加導航語義，純 ETA 對未明示導航的卡片不足，詞串落在道路名時也可能造成誤擋（parser `:98–105,137–166`）。服務 `:217–248` 做 wall-clock、舊 session 與重連判定，`:256–275` 先寫 tracking 與 legacy 欄位再 ingest，之後仍呼叫 Activity。Holder `:249–273` 拒絕失效 token，engine `:195–257,271–307,369–445` 再檢查 session、route epoch、同源順序、revision、reroute、TTL。Maps 通知 TTL 35 秒（`GuidanceDataSourceModels.kt:177–199`）。融合 `:480–564` 按首步存在與時間選來源，方向衝突可抑制箭頭，ETA 則另從各新鮮可信來源擇取。重連、替換、撤權與過期的因果必須用決策碼區分。 |
| ⑤ 已融合，UI 消失或顯示未知 | `HeadunitMainActivity.kt:355–383,1925–1966,2057–2103` 在真實模式向融合讀取，卻以非空 maneuver list 進入正常呈現。parser `:392–431` 會保留 index 0 的 `UNKNOWN`，距離空時主卡直接放大「未知」。反之，真正空首步的狀態即使有 ETA，仍進等待卡，或被 `GuidancePanelCapacityPolicy` 的首步高度預留排掉摘要（`GuidanceDataSourceModels.kt:343–389`）。`LargeFontNavigationOverlayService.kt:331–411` 亦將 ETA 置於有首步的分支。`ManeuverArrowView.kt:131–133` 的 UNKNOWN 目前畫圓點。`NavigationGuidanceFusionEngine.kt:571–574,621–624` 的 legacy snapshot 也擋純摘要，且只攜 epoch ETA。基準原生 UI 不走該 snapshot。 |

裝置上應先看權限與連線狀態，再依 `callback → hasDirectionField → accepted → rendered` 判別。若同一個新鮮 `GOOGLE_MAPS_NOTIFICATION` 觀測確有 ETA，已可排除該筆完全無 callback，仍須區分公開 payload、擷取與解析三者。若 `parsed.firstPresent=true` 且 `fused.firstPresent=false`，看融合決策。若 `fused.firstPresent=true` 且 `shown.firstPresent=false`，看畫面模式、版面與繪製狀態。新一則 ETA-only 通知也可能已取代同來源先前的首步。官方 listener 記載工作設定檔、裝置政策與回呼範圍，Android 15 也會遮蔽若干敏感通知內容。這些是可能的交付邊界，沒有這台 Tab S9 的資料可確認其適用。 [NotificationListenerService](https://developer.android.com/reference/android/service/notification/NotificationListenerService)、[Android 15 通知敏感內容變更](https://developer.android.com/about/versions/15/behavior-changes-all#otp-redaction)

### 公開欄位與採用順序

| 公開資料 | alpha.8 擷取與用途 |
|---|---|
| `EXTRA_TITLE`、`EXTRA_TITLE_BIG`、`EXTRA_TEXT`、`EXTRA_BIG_TEXT` | 各自以 `getCharSequence` 取值，保留 provenance，base 與 expanded 同時保留。允許 `Spanned` 作去格式文字。對資訊等價的行去重且保留欄位來源，各行保留原本順序。先辨識行角色，再對同角色候選取證。expanded 能補足 base，但無固定優先權。同筆明示首步方向衝突時只保留共通可證實欄位。 |
| `EXTRA_TEXT_LINES` | API 19 即為 `CharSequence[]` 的公開鍵，新版仍有效。以 `getCharSequenceArray` 逐行讀取，保留欄位及陣列索引。每行皆可成為首步、Then 或摘要候選。BigText/Text 的換行同樣拆行，先標記 Then 關係再分類。保留 8 行與每行 200 字的界限，截斷列出 `truncated`，動詞／方向或數字若在截斷邊界不據以認定。 |
| `EXTRA_SUB_TEXT`、`EXTRA_INFO_TEXT`、`EXTRA_SUMMARY_TEXT` | 分別讀取，預設摘要候選，若整行明示獨立操作才可補首步或 Then。允許只有這組文字的卡片進分類，但仍需 Maps 套件及導航證據。ETA 明示優先，其次已分類的摘要位置中的合法獨立時刻。 |
| `tickerText`、`getShortCriticalText()` | ticker 為公開 `CharSequence`，在已確定為導航時可作低優先補候選，只有清楚導航句才供首步。API 36+ 的 short critical text 亦可讀，通常是緊湊摘要，不單獨認定首步、arrival 或新路線。兩者皆允許缺失。 |
| `category`、`FLAG_ONGOING_EVENT`、群組與樣式 | 用 `Notification.CATEGORY_NAVIGATION`（API 28），複核非導航模板與群組摘要。可用公開 `EXTRA_TEMPLATE` 做樣式分類。群組摘要只做診斷，排除下載、評分、位置分享、停車與歷史行程標題。非導航類別或無 ongoing 的弱候選維持嚴格門檻，避免放寬後誤把其他 Maps 卡片當導航。API 36+ promoted ongoing flag 僅記布林，仍需導航語義。 |
| `contentView`、`bigContentView`、`headsUpContentView` | 三者為公開但已棄用、可能為 null 的 `RemoteViews` 欄位，只記有無。公開 `getPackage()`、`getLayoutId()` 可辨識模板來源與是否有 layout，診斷僅保留 Maps 套件吻合與 layout 存在布林。視圖模板與 System UI 外觀沒有穩定文字／路口契約。禁止跨套件 `CONTEXT_IGNORE_SECURITY`、`RemoteViews.apply()`、反射與私有 parcel 讀取。 |
| `actions` | `Notification.actions`、`Action.title`、`getIcon()`、`getSemanticAction()` 可用於白名單中繼資料。只收數量、標籤長度區間與公開種類列舉，語義通常是操作按鈕，例如停止導航，無法當當前轉彎。程式不存取動作參數內容、觸發或轉送 Maps 的 `PendingIntent`，也不代按通知。 |
| `ProgressStyle` | API 36+ 支援進度、segment、point 與 tracker／起終點 icon。公開 `EXTRA_PROGRESS`、`EXTRA_PROGRESS_MAX`、`EXTRA_PROGRESS_INDETERMINATE` 診斷只記型別和有無。公開模板或可選 `Notification.Builder.recoverBuilder(...).getStyle()`（API 24／28）可做樣式識別，若恢復失敗或沒有樣式則記 unknown。style 的公開 getters 能讀已恢復物件的進度元件，沒有 listener 保證能取得完整樣式，也沒有把每個元件定義成轉彎／ETA 的公開契約。正式解析僅以公開欄位和文字為準。 |
| `CallStyle` | API 31 起，公開 `EXTRA_CALL_PERSON`、`EXTRA_CALL_IS_VIDEO`、verification text/icon，以及 API 34+ `EXTRA_CALL_TYPE`。用 `CATEGORY_CALL`／已知 CallStyle 模板排除，無須取 `Person`、通話驗證文字、圖示內容、號碼或通話動作。這些鍵不進診斷事件。 |
| `Icon` | `Notification.getSmallIcon()`／`getLargeIcon()` 與 `Action.getIcon()` 為 API 23，`Icon.getType()`／適用類型的 `getResPackage()`、`getResId()` 為 API 28。`Icon.loadDrawable(context)`／非同步版能載入部分 drawable，但資源可能變動、URI 授權可能不足，且像素、資源 ID、應用標誌、著色或 tracker 都缺乏穩定方向語義。alpha.8 只記 presence／允許的 type；不載入圖像、不解 URI、不打開資源或映射轉彎，沒有文字或結構化可信語義就維持缺失。 |

公開 SDK 允許對收到的 `Notification` 讀取語義欄位。系統或 App 可能用不同欄位組合，也可能只附自訂模板。用具型別 getter，個別處理錯型、缺失或解碼失敗，後續欄位仍可採用。若無 extras 也能使用合格 ticker／short critical text。`publicVersion` 是 Android 用於受限呈現情境的替代通知，不用於繞過平台遮蔽。 [Notification 欄位與 extras](https://developer.android.com/reference/android/app/Notification)、[Bundle](https://developer.android.com/reference/android/os/Bundle)、[Notification.Builder](https://developer.android.com/reference/android/app/Notification.Builder)、[RemoteViews](https://developer.android.com/reference/android/widget/RemoteViews)、[Notification.Action](https://developer.android.com/reference/android/app/Notification.Action)、[ProgressStyle](https://developer.android.com/reference/android/app/Notification.ProgressStyle)、[CallStyle](https://developer.android.com/reference/android/app/Notification.CallStyle)、[Icon](https://developer.android.com/reference/android/graphics/drawable/Icon)

### 解析規則與最低測試輸入

維持同一個純 Kotlin parser，將輸入收斂為有來源的行集合。先分辨摘要、明示第 1 步、續步、reroute 與最終 arrival，再以同一分類結果進過濾與轉換。對同欄相鄰行，只在可證明為同一指令的距離／動詞／道路時結合。具名路段或距離須屬已辨識導航指令，禁止從整張卡任取一段文字當下一條道路。沒有真實首步時 `maneuvers=[]`，ETA 等欄位可獨立存在。`instructionText` 只取該步切分後的子句，避免目前 `rawTitle` 帶著下一步一起顯示（parser `:392–405`）。當前記憶體可交付指令給畫面，診斷只看到規則 ID。

| 樣例或風險 | 基準行號與 alpha.8 預期 |
|---|---|
| 「朝測試甲路前進」／「朝测试甲路前进」／`Head toward Test Alpha Rd`；「前往測試甲路」 | `:270–279` 有英文 `Head` 方位和中英文直行關鍵字，缺中語的「朝…前進」及「前往…」。前者可認定前進，後者只作文字性指令，因其未明示直行或轉向。若獨立出現在摘要或目的地標籤，連首步也不成立。`Head Test Alpha Rd` 或含動詞片段的路名不可中規則。 |
| 「向右轉進入測試甲路」／「向右转进入测试甲路」／`Turn right onto Test Alpha Rd` | `:249–255` 的右轉檢測已涵蓋這三種。新增的是欄位覆蓋與位置約束，從指令擷取右轉及路名，並以鏡像左轉測試。`Do not turn right`、路名、目的地或 action label 對方向均無投票權。 |
| 「靠右行駛」／「靠右行驶」／`Keep right`；「靠右行駛，並上匝道」與裸「上匝道」 | `:219–247,265–268` 已能辨「靠右」與部分相鄰匝道樣式。以局部語法建立匝道與方向關係，明示靠右上匝道才 `RAMP_RIGHT`，可辨識「上匝道／下匝道／Take exit 7」為無方向文字指令。無方向迴轉同理，保留可證實的文字。補 `并入／併入` 等已驗證句型，不能把匯入車流的一般字眼當車道結構。 |
| 「進入圓環，從第 2 個出口駛出」／「进入环岛，从第 2 个出口驶出」／`At the roundabout, take the 2nd exit` | `:61–64,249–268,343–345` 已有圓環和阿拉伯數字出口，但圓環字樣在道路名也會命中，普通左右轉優先，且出口數字可從非圓環取到。先看局部指令是進圓環或描述出口，再附正整數出口，可補繁簡「第二個／二号出口」的有限白名單。沒有圓環語境的出口號不標成圓環，沒有出口號不補預設。 |
| 「使用右側兩條車道右轉」／「使用右侧两条车道」／`Use the two right lanes` | `:200–280` 的 `when` 沒有車道意圖，現有資料模型 `GuidanceDataSourceModels.kt:91–103` 也無 lane structure。只保留明示文字，若另有明示右轉可配右轉箭頭。純車道選擇不映射成右轉或靠右箭頭。alpha.8 不從文字、icon 或畫面重建車道圖。 |
| 全形／小數 `０．５ 公里`、`1,2 km`、`1,200 m`、`0.3 m`；帶「後／后」與英文 `In` | `:45–60,546–579,667–694` 已有常見單位、正規化、逗點、千分位、範圍及防溢位。可補 `.5 km`／`0.5 千米` 等確定語料。保留 `1,200 m` 千分語義，遇小數／千分歧義不猜。補 U+2212、全形負號、空白分隔負號、截斷、溢位與錯誤時間 `12:99` 的反例；`ETA` 要有詞界和合法 12/24 小時格式，禁止誤取 `123:15` 的後綴、路號中的 `14:20` 或矛盾 AM/PM。首步距離和行程距離各自從對應區段取值。 |
| `Then`／「接著／接着／然後／然后／隨後／随后」與跨行 | `:65–69,299–336,601–665` 已支援多種標記並截斷 chained Then，缺「隨後」，未對所有公開欄位處理，且先挑到的 UNKNOWN＋像路名可蓋掉後面較可信候選。按同一卡的來源、次序與明示銜接選最近可信續步；不接受 `Thenard Test Alpha Rd`、標記在路名的中文片段、只有 Then 而無首步的升格、否定指令與泛文字。標記獨占一行時只允許吞同欄下一個明示導航子句；續步距離僅明示相對上一轉彎時標該基準，歧義保留未知。通知以真正「接著」為上限，第三步維持缺失。 |

`KNOWN_DIRECTION`、`TEXT_ONLY_INSTRUCTION`、`NO_FIRST` 是解析／呈現的語義，現有 `UpcomingManeuver` 可用可選、具來源的指令文字表示第二種。只有距離、ETA、道路名或落在背景文字的「左／右」不能認作完整首步。新增已解析欄位、選中來源和規則 ID 的測試，尤其是 expanded/base 非空衝突、合法 `textLines` 首步、僅 `summaryText` ETA、只有 ticker、錯型 extras、CallStyle／下載偽陽性、摘要中類似距離、否定與 waypoint。arrival 採獨立終點白名單與時序門檻；跟隨子句中的 `Then you will arrive` 要當未來動作。

## 2. 本機匿名診斷

- 設定頁提供「通知診斷」，每次手動開始最多 5 分鐘，預設關閉，程序重啟後關閉。僅在停車時由使用者打開檢視、啟動及匯出。測試途中可在背景留有限的中繼結果，無即時行車互動；一段擷取逾時即停止。只用程序內 ring buffer，上限 64 筆且序列化不超過 32 KiB，滿額丟最舊，資料最長保留 15 分鐘。一鍵清除同時停收、清空並取消待匯出快照，關閉或撤權同樣清除。預設關閉時無資料列、磁碟、Logcat 或分析事件。
- 輸入先比較 `com.google.android.apps.maps`，其他套件連診斷計數也不記。已識別 Maps 導航才建立事件列。尚無可分類欄位的 Maps callback，只記無內容的彙總計數 `mapsCallbackWithoutNavEvidence`，避免看不到「收到但欄位不足」，下載／評分等明確非導航直接丟棄。連線、權限、session 開啟等本機狀態可獨立診斷，用 `NotificationManager.isNotificationListenerAccessGranted(ComponentName)` 區分使用者授權與 listener 連線。掃描只取 Maps active 來源的計數或去敏結構，避免把 snapshot 誤當 live。 [NotificationManager](https://developer.android.com/reference/android/app/NotificationManager#isNotificationListenerAccessGranted(android.content.ComponentName))、[NotificationListenerService](https://developer.android.com/reference/android/service/notification/NotificationListenerService)
- 以單一白名單結構就地資料最小化。每筆保存 `POSTED/SCAN/REMOVED`、已知公開鍵名、`missing/blank/wrongType/present/failed/truncated`、型別列舉、文字或行數長度區間、樣式與 icon 類別、是否 ongoing、分類與命中規則 ID、session／generation 是否符合、是否重規劃、route epoch 是否相等、revision 是否存在、年齡區間、融合接受／拒絕原因與是否仍有效、主面板／overlay 實際可見的欄位與箭頭／短句。`hasEtaTime`、`hasExplicitInstruction`、`thenDetected` 為去敏特徵，禁止保留命中的原字串、值、例外訊息、未列入白名單的鍵名、完整 bundle 或物件 `toString()`。數字欄位只記有無與區間（字數、行數、粗粒度事件年齡），不記到達時間、操作距離或出口數本身。
- 不保留精確時間、位置、行程起終點、真實道路名、帳號、座標、導航連結、通知 key/tag/id、system user、裝置／配對識別碼、原始 route revision、轉彎序列 或可跨次追蹤的雜湊。事件以一次性序號與 `matchesActiveSession`、`routeEpochRelation` 等狀態相聯，輸出不攜實際 session 值。Maps 版本只查該套件的 `versionName`（限版本字元及長度）／`longVersionCode`，OS 僅 Android 主版及 SDK 數字，缺失填 `null`。Manifest 既有 Maps `<queries>`（`:30–33`）足夠，無需擴大套件可見度。 [套件可見度](https://developer.android.com/training/package-visibility/declaring)、[PackageInfo](https://developer.android.com/reference/android/content/pm/PackageInfo)
- `parsedHasFirst` 與 `fusedHasFirst` 取實際決策，`display` 取套用 View visibility 後的結果，避免只記理論 planner。待機、無 callback、缺公開欄位、未命中、被拒與未顯示各有固定代碼。`rawTitle`、`rawText`、`rawSubText`、`rawSemanticSummary` 與 `TrackedNotificationMeta` 全部排除於輸出型別。後端現有 `rawSemanticSummary` 包含原始文字（parser `:456`），可移除 Maps 的該賦值，既有服務的 Logcat 去除 `postTime`、session、generation（`:163,242`）。舊環境報告只保留原本非通知功能，匿名匯出不可串接該報告。
- 匯出 UTF-8 JSON，預覽白名單後按「匯出匿名診斷」，用 `ACTION_CREATE_DOCUMENT` 和 `application/json`，由使用者選本機目的地。檔名固定 `yuanav-notification-diagnostics.json`，僅在確認後從 RAM 寫出。程式不自動選雲端、不送網路、不使用分享 chooser；頁面說明已由使用者存出的副本由其自行管理。 [Android Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files)

下列匿名匯出使用測試版本值。

```json
{
  "schema": 1,
  "platform": {"androidMajor": 17, "sdk": 37, "mapsVersionName": "0.0-test", "mapsVersionCode": 1},
  "listener": {"permissionGranted": true, "connected": true, "mapsCallbackWithoutNavEvidence": 0},
  "events": [{
    "event": 1, "kind": "POSTED", "category": "NAVIGATION", "ongoing": true,
    "fields": {"android.textLines": {"state": "present", "type": "CharSequence[]", "lengthBucket": "2-4", "hints": ["ETA"]}},
    "parse": {"ruleIds": ["ETA_LABEL"], "firstPresent": false},
    "session": {"matchesActiveSession": true, "routeEpochRelation": "CURRENT", "revisionPresent": false, "rerouting": false},
    "fusion": {"decision": "ACCEPTED_PARTIAL", "etaPresent": true, "firstPresent": false},
    "display": {"surface": "PANEL", "etaVisible": true, "firstArrowVisible": false, "message": "TURN_UNAVAILABLE"}
  }]
}
```

驗收以 `測試甲路`、假座標、假帳號、假 action title、異常自訂鍵等作污染注入，檢查所有 JSON 值與序列化前的資料物件均無輸入原文。其他 App 應零紀錄，Maps 非導航應零詳細事件，斷線及權限狀態須可判別。驗證滿額／逾時／一鍵清除／重啟的邊界，以及停用後的競態 callback 無法補寫。匯出失敗應無自動重試或本機暫存副本。

## 3. T01　移除 Maps 無障礙來源

| 檔案（模組內基準位置） | 實作清單 |
|---|---|
| `headunit/src/main/AndroidManifest.xml:112–124`、`headunit/src/main/res/xml/yuanav_maps_accessibility_config.xml:1–11` | 刪除 `GoogleMapsAccessibilityDataSourceService` 的整段 service、`BIND_ACCESSIBILITY_SERVICE`、intent-filter 和 meta-data，以及獨用設定 XML。合併後 Manifest 及實際 APK 均不得出現此 component。通知 listener 繼續宣告（Manifest `:102–110`）。 |
| `headunit/src/main/kotlin/com/yuanav/headunit/GoogleMapsAccessibilityDataSourceService.kt`、`backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleMapsAccessibilityParser.kt` | 刪兩檔。前者包括 owner 回呼、連線旗標、授權讀取、trailing scan、節流、節點／視窗與快照讀取和 lifecycle cleanup（`:37–78,93–235,241–347`）。後者刪除 node DTO、畫面 top banner、目前道路 pill、公開步驟表／底部摘要及其來源觀測（`:27–86,96–296,299–428`）。共用通知 parser 留在 backend-adapter，移除畫面方才使用的字詞或分支時以實際呼叫確認。 |
| `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitMainActivity.kt:355–418,464–483,531,713–715,788–803,1324–1331,1391,1412–1427,2016–2027,2221–2223` | 刪無障礙 listener 註冊與所有權清理、啟用按鈕和同意對話框、`ACTION_ACCESSIBILITY_SETTINGS`、`accessibilityAssistEnabled`、環境欄 `tvEnvReceiverStatus` 的無障礙用途與 `A11y:ON/OFF`，刪 Maps 通知＋無障礙及無障礙來源 badge。保留通知入口、回呼 ownership、AA 模式和既有 BLE 入口。 |
| `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSettingsActivity.kt:84,140,187,313–341,373–379,1032`、`headunit/src/main/res/layout/activity_headunit_settings.xml:356–385`、`headunit/src/main/res/layout/activity_headunit_main.xml:522,891–898` | 刪 `rowHuA11ySource`、`tvHuA11ySourceStatus`、`btnEnableA11yAssist` 與獨用 `tvEnvReceiverStatus`，清除相鄰獨用標題、分隔與約束 reference，移除狀態刷新、設定切換、同意與撤權選單及環境報告欄；維持通知存取按鈕與設定中的 BLE、顯示名稱、語言和主題。 |
| `headunit/src/main/kotlin/com/yuanav/headunit/LargeFontNavigationOverlayService.kt:348–355`；`headunit/src/main/res/values/strings.xml:250–253,265–266,280–284,297,305`，`values-zh-rCN/strings.xml` 與 `values-en/strings.xml` 同名鍵 | 刪 overlay 來源分支及 `a11y_service_label`、`a11y_service_description`、`telemetry_source_a11y`、`telemetry_source_fused_maps`、`env_a11y_ok/off`、`pref_a11y_source(_desc)`、`a11y_consent_title/body`、`btn_a11y_consent_agree`、`btn_enable_a11y_assist` 的三語鍵。改 `ocr_disclosure_body` 與剩餘說明中仍宣傳該選配的文字。公告與現行使用說明同步以通知存取為 Maps 工作流程，歷史審查文獻保留其版本脈絡。 |
| `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSessionStateHolder.kt:40–48,192–247,249–345` | 本檔無無障礙專用持久欄位。有關撤權／session 重設均走通用 per-source 融合清除。刪無障礙呼叫端後保留通知／AA 斷線清理、token、所有權和返回倒數；前版無障礙 `latestBySource`、簽章／序列皆為程序記憶體，升級重啟即消失。此處額外依第 4 節集中通知接納和 epoch。 |
| `navigation-core/src/main/kotlin/com/yuanav/navigation/NavigationCoordinator.kt:112–120,534–631` | 刪 `EnvironmentCapabilities.accessibilityAssistEnabled`，文件和原生來源事件合為通知專用入口。原生 Maps 模式只有通知 live 來源，刪 `hasOtherLiveSource` 參數與 Activity 查詢，避免其他模式阻擋通知移除的狀態轉移。保留 generation/provider 閘門、明示終點與 waypoint 防線、reroute 取消倒數和移除只可因真實追蹤而進 `ENDED_WITHOUT_CONFIRMED_ARRIVAL`。 |
| `navigation-core/src/main/kotlin/com/yuanav/navigation/GuidanceDataSourceModels.kt:13–31,177–219,278–284`、`NavigationGuidanceFusionEngine.kt:12–25,66,271–294,582–587,775–791` | 刪 `GOOGLE_MAPS_ACCESSIBILITY`、`ACCESSIBILITY_TTL_MS`、`googleMapsAccessibility`、能力列和來源顯示名稱、可信來源 case。快取 TTL 初值／重設為 `0L`，已驗證序列寫入時取該觀測自己的 TTL。刪對重讀畫面簽章假設，依 P2-4 驗證觀測時序。OCR 仍為獨立實驗性來源，其信任限制保留。 |
| `ui-core/src/main/kotlin/com/yuanav/ui/YuaNavAppearanceStore.kt:98–159,273–292,346–372,387–415` | 刪公開 `accessibilitySourceConsented/Enabled` 存取器，舊鍵 `pref_a11y_source_consented`、`pref_a11y_source_enabled` 僅留於遷移移除及 reset 的 remove 操作。把既有 Headunit `runAlpha6UpgradeMigrationIfNeeded` 入口改為依序升級。v6 的既有行為用固定版本 `6` 當門檻，接著依新 schema `8` 只移除兩鍵並提交版本。對帶回舊鍵的還原狀態，即使版本已達 8 也精準移除；schema 大於 8 不降版。v6 動作及 v8 刪鍵在單一同步提交下完成，提交失敗下次啟動重試；reset 不再寫 `false` 鍵。Headunit Main/Settings 在使用偏好前走遷移（`:277–279`／`:105–106`），service-only 啟動也應在初始化 Headunit 共用偏好時跑同一冪等刪鍵。舊版 parser/service 未寫節點或行程到持久層，清理舊資料以此兩鍵及程序狀態為限。 |

遷移精準更新 `yuanav_appearance_prefs_v1` 中的兩鍵與 schema。已達 v6 的裝置包含自行改回 AA 的選擇；保留該模式、回家設定、語言、主題、字級、BLE 配對／信任對象及本機顯示名稱。BLE/名稱由 `HeadunitLinkReceiverService.kt:180,280` 所接的獨立存放路徑持有，配對 prefs 例見 `transport-ble/src/main/kotlin/com/yuanav/transport/ble/AndroidKeystorePeerStore.kt:79–85`；不要使用 `prefs.clear()`、全 App 重設或清系統無障礙設定。舊 component 升級後以 APK 結構與系統無法綁定驗收。

**YuaNav 自身 TalkBack 必留。** 保留 `activity_headunit_main.xml:36,101,117,132,146,311`、`activity_headunit_settings.xml:25`、`overlay_large_font_guidance.xml:59` 等 `android:contentDescription` 與連動字串，以及現有焦點順序及可讀標籤。新增 ETA／「尚未取得轉彎資訊」由自身 UI 的文字元件提供語意，箭頭與文字避免重複播報。服務刪除驗收需同時跑 TalkBack 操作與朗讀驗收。 [Android Views 無障礙指引](https://developer.android.com/guide/topics/ui/accessibility/views/apps-views)、[AccessibilityService 元件宣告](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService)

### 舊測試調整與替代驗收

| 既有測試 | 替代測項 |
|---|---|
| `backend-adapter/src/test/kotlin/com/yuanav/backend/MapsGuidanceParsersTest.kt:180` | 刪已移除的節點取樣測試，保留通知 parser 測試（`:22,105`）。改用 `Notification.Builder` 或純 payload 測公開 extras、Then 與缺欄的解析契約，三語一律匿名道路。 |
| `headunit/src/test/kotlin/com/yuanav/headunit/HeadunitGuidanceReliabilityTest.kt:48–93,168–237,243–291` | 把 wall-clock helper 斷言改為第 4 節的 live/scan 與 session 隔離，刪無障礙 listener ownership 斷言，保留通知／融合 listener 與重建、返回倒數及舊 callback 隔離。通知 fixture 自帶最多真實第 2 步，第 3 步在純融合／版面 fixture 測，不在 Maps UI fixture 造一筆假的通知第三步。 |
| `headunit/src/test/kotlin/com/yuanav/headunit/HeadunitMultiResolutionUiTest.kt:154–162,261–276` | 以匿名 Maps 通知實際路徑驗證分割面板的首步、Then、ETA-only 與容量。在保留三張卡的通用版面單元測試中使用測試結構化 observation，並另外斷言原生通知最多兩步。改掉既有相關真實道路字面量。 |
| `navigation-core/src/test/kotlin/com/yuanav/navigation/NavigationGuidanceFusionEngineTest.kt:17–120,123–204,207–318,321–410` | 把無障礙 source fixture 替換為純引擎測試的 AA／模擬資料，保持衝突偵測、TTL、revision、同源 Then、部分／全部過期與容量覆蓋。以 Headunit 整合測試另驗原生 Maps 不接受 AA 或模擬來源。保留通用三步測試，以便驗證可提供可證實序列的來源。 |
| `navigation-core/src/test/kotlin/com/yuanav/navigation/NavigationCoordinatorTest.kt:62–141,333–408`、`ui-core/src/test/kotlin/com/yuanav/ui/YuaNavAppearanceStoreTest.kt:22–111,113–148` | 拿掉被刪的 capability／`hasOtherLiveSource` 參數，保留明示終點、同 generation、通知移除≠抵達、取消／替換和回家事件。測 v5→v8、v6→v8、全新安裝、重跑、舊鍵被備份帶回與提交失敗重試。用固定匿名偏好與 BLE／名稱 fixture 逐值確認遷移範圍。 |

最終驗收檢查所有 build variant 的合併 Manifest、APK、可執行碼與三套資源，舊 component、XML 或觸發設定入口皆查無。用前版曾同意與從未同意兩種升級路徑測試。Tab S9 只開通知存取即可開始新導航與得到 Maps 真實指令或 ETA-only 狀態，關權限後資料撤銷。YuaNav 自身按鈕可用 TalkBack 聚焦／啟閉且朗讀 ETA 與短句，語言切換和 BLE 已配對對象照常可操作。

## 4. T05／T06　融合與 P2 修復規格

前版缺陷定義見 [alpha.7 Task B 審查 §四](../../alpha.7/agents/task-b-review-opencode.md) `:39–82`。下列數值與政策為 alpha.8 實作提案。基準行號均指 `d52e49d`。

### 接納、路線狀態與使用端

1. **事件邊界。** `GoogleMapsNotificationCompanionService.kt:113–138,173–275` 先過套件閘門，接著於 callback 入口取同一份 `sessionId + coordinatorGeneration + telemetryEpoch + provider + accepting`、當下 `routeEpoch`、listener 連線代號、`elapsedRealtime` 與遞增 live 序號。`HeadunitSessionStateHolder.kt:190–247,249–273` 在 `stateLock` 內取 token＋route epoch，並以同樣鎖驗證及提交。`routeEpoch` 是擷取當時的既有路線世代，由接納的 reroute／revision 切換推進；不能在解析完才補成最新。AA 廣播擷取亦用同一單調時間基準，來源必須吻合其 Headunit 模式。手動純觀察 session 可顯示資料，沒有對應活動 coordinator generation/provider 時禁止觸發返回動作。
2. **同一接納結果。** 讓引擎回傳 `Accepted(fused, event, acceptedRouteEpoch)` 或 `Dropped(fused, reason)`。可保留回傳 `FusedGuidanceState` 的既有 `ingest` 作薄相容入口，通知走具決策的路徑。先驗證 session、來源、當前 route epoch、`0 <= age <= ttlMs`、同源順序與 replay，再修改每源狀態、retired revision、reroute 或 arrival。相同毫秒以 live 序號判先後，用於通知及 reroute 邊界。跨來源無序號可比時，邊界毫秒相同視為未證明較新。通知追蹤、UI／overlay 發佈和 `onNativeMapsNotificationUpdate` 取同一個接納事件。移除沒有正式讀取者的 `latestCompanionGuidance` 原文快取與無 token legacy callbacks（Holder `:107,218,286,309,341`；Service `:68–73,168–170,272–275`），測試改驗接納結果。Activity 目前的 raw parse 平行路徑（`HeadunitMainActivity.kt:364–403`）只接已驗證的事件意圖。渲染以最新融合狀態為準，已排入主執行緒的 callback 在生效前複核連線、session、epoch 與 owner 當前值；較舊的畫面更新直接略過。
3. **來源與欄位生命週期。** Headunit 原生 Maps 入口只接受通知，AA 入口只接受 Channel 10 模式，模擬仍僅 dev 路徑。引擎以候選的 `VERIFIED_LIVE` 或 `PARTIAL_LIVE`、TTL、provider 與 route epoch 識別可用欄位。無可驗證相同路線時，禁跨來源首步補值、續步借用與 detached cache；基準已禁 null revision 借續步（Engine `:719–726`），但 `:653–709` 仍可能對 null revision 補首步。須同 session、相同非空 revision、同 epoch、時差 ≤ 10 秒且可證明同一步，才可跨源補值。相反方向或同張通知中互斥指令，抑制箭頭及續步，仍可有來源相符且新鮮的 ETA。通知最多輸出同張卡的第 2 步；只保留明示的距離基準。原生模式 ETA／剩餘距時從同來源有效觀測取值，優先同一觀測的 `etaText` 再取其 `etaEpochMs`，避免比對到不同來源的兩個獨立值（基準 `:545–559,759–772`）。
4. **態更新一致性。** 同來源的新鮮 ETA-only 卡可以替換上筆狀態，清除上筆轉彎、距離與 `Then`，也不能被當成 reroute 完成。嚴格分類後可分辨「完整導航更新」「僅摘要」「重規劃」「最終抵達」「移除」；一般摘要可讓 `LAUNCHING` 進 `NAVIGATING`，不能把 `REROUTING` 當完成或沖掉已確認到達的倒數。`NavigationCoordinator.kt:551–631,768–774,881–895` 的終點／返回仍限匹配 generation、可接受狀態、收到可信明示終點及 waypoint 閘門。`HealthWatcher` 的全來源過期判定也複核觀測 generation。撤權、刪除匹配卡、取消、開始替代路線時清掉該來源的過期畫面，無移除推定到達。部分過期只收回過期來源，全過期清首步、續步及 ETA。

### P2-1　wall-clock 邊界與 live 採信

基準 `GoogleMapsNotificationCompanionService.kt:43–45,101–107,217–248` 用 `sbn.postTime < startedWallClockMs - 1_500` 定義 pre-session，連 live 都會帶 replay 並壓掉 arrival。`HeadunitSessionStateHolder.kt:198–207,232–239` 顯示 start wall-clock 的來源。`postTime` 是系統的發佈壁鐘，與 `Notification.when` 所表達的時間不同。只變更 `Notification.when` 不能在規格上推論會同時改變 `postTime`，連 timestamp 相同的更新也保留可行性。 `elapsedRealtime` 是包含休眠的單調時間，適用 session 與 TTL。 [StatusBarNotification.getPostTime](https://developer.android.com/reference/android/service/notification/StatusBarNotification#getPostTime())、[SystemClock.elapsedRealtime](https://developer.android.com/reference/android/os/SystemClock#elapsedRealtime())

- 移除 `isPreSessionNotification` 的壁鐘門檻。收到 `POSTED` 當下時間須在 session 起點或其後，連線/session/route 上下文仍有效，且為該 key/user 的新通知版本。以 callback 單調序認定新到達順序。`sbn.postTime` 只作版本等值比對或本機粗略時鐘異動診斷，禁止與 session 壁鐘互相比大小；`Notification.when` 不參與。可移除 token 的 `startedWallClockMs`，保留接收壁鐘僅供合法剩餘時間換算 ETA（parser `:433`）。直接送入核心的過期或未來單調時間在狀態異動前丟棄。
- 執行期版本至少取 `(sbn.key, UserHandle, sbn.postTime, 公開內容等值標記)`，同 key 時正規化相關文字欄、分類及狀態的等值摘要可區分相同 `postTime` 但內容已變的更新。保留程序內有界索引（例如最多 64 個版本、10 分鐘，以單調時間淘汰），跨 session 保留最低必要的舊版本 tombstone，並在 listener 重建時保留同程序索引。等值標記純供隔離，不進匿名資料。重複 callback 不刷新 TTL。若只變 `when` 且其他版本材料相同，仍是重複。若真正新發佈的可見內容相同但 `postTime` 不同，版本可算新；壁鐘回撥至相同數值且內容相同時視為無法辨認的重複。
- **最終 arrival 另需上下文。** 要有當前連線、同 key/user 至少一則已接納且仍具時效的非 arrival 導航狀態（同 session/current route epoch），再由新 live 版本的白名單終點訊息確認。過期、replay、首筆孤立 arrival 或新 key 未建立連續性時不排倒數。arrival 仍由融合與 coordinator 驗權，去重以 generation/event identity。這使允許壁鐘回撥的 live 到達，不會同時放行未知來源的孤立 arrival。首次收到的非 arrival 可以引導；平台未提供 Maps 內部 route id，回呼順序加內容證據仍不能證明未知卡從發布端屬於哪條舊路線。

### P2-2　重連掃描不寫 live

基準 `GoogleMapsNotificationCompanionService.kt:113–124,219–274` 的 `activeNotifications` 掃描可以把未見過、或落在開始前 1.5 秒內的非 arrival 轉彎送入引擎，並以掃描當下的單調時間重新給 TTL。掃描是 outstanding snapshot，API 提供自然排序，沒有新貼文事件或新 route 的保證。 [NotificationListenerService.getActiveNotifications](https://developer.android.com/reference/android/service/notification/NotificationListenerService#getActiveNotifications())

- `onListenerConnected` 僅做 Maps 卡片的 snapshot/version 比對與去敏診斷。建立小型 `scannedSnapshot`，同一快照的精確版本不得因後續重複 callback 被誤認新事件。掃描全部非 live，含正常轉彎、ETA-only、reroute 和 arrival。它不能更新 `trackedNotification`、`activeNavNotificationKey`、`latestBySource`、TTL、route epoch、返回倒數或 coordinator。即使該版本上次屬同 session 也同樣處理。斷線清當前 Maps live 快照與追蹤並使連線代號失效；沒有新 `POSTED` 時等待下一次 Maps 更新。`isReplayedOnReconnect` 保留作防禦，若遺留呼叫端送到 engine，在任何狀態變更前拒絕整筆。
- 移除事件需匹配已接納的 live tracking 的 key/user、事件版本及當前 holder token／連線代號，再原子清該來源。若輕量移除事件缺重欄，靠 `postTime` 和 `StatusBarNotification` identity，必要時以同 key 的 active snapshot 確認現有 live 版本是否仍活著；無法區分的舊 remove 不清新卡，讓 TTL 正常收回。`NotificationListenerService` 文件說明移除回呼的重欄可能省略。掃描失敗以固定碼診斷，仍接受之後的新 live。 [NotificationListenerService.onNotificationRemoved](https://developer.android.com/reference/android/service/notification/NotificationListenerService)

### P2-3　有界 retired revision

`NavigationGuidanceFusionEngine.kt:45–47,82–134,214–217,296–307` 使用 `LinkedHashSet`，只在 session lifecycle 清空。現有 Maps parser 與 AA 通用契約仍給 `null`（通知 parser `:437`；`backend-adapter/src/main/kotlin/com/yuanav/backend/OpenHeadunitNavContract.kt:296,330`），保留 alpha.8 的判斷條件，不創造 Maps revision。

- 用 session scoped `LinkedHashMap<String, Long>`（access order），最多 32 筆，退役後保留 120 秒。只在真正接納 revision 切換或 reroute 失效化時寫入 `retiredAtMono`，用接納時的 monotonic clock。`ingest`／`evaluate` 在鎖內清 `elapsed >= 120_000` 的項目，新寫入後刪除最少使用項目至 32。拒絕命中可以更新 LRU 順序，但不得延後 `retiredAtMono`。`startNewSession`／`closeSession`／`clearAll` 清 map，舊事件仍透過不同 token、route epoch 和來源順序拒絕。
- `A → B → delayed A` 先做 TTL 與 route epoch 閘門，再檢查 retired，拒絕時不更新主要來源、路線或同源時鐘。超時／淘汰只移除 tombstone。非空 revision 來源若要切換路線，須提供擷取時同一當前 route epoch、發行端單調的新路線版本／轉換證據，以及嚴格新於引擎最後一次路線轉換的事件；缺任一證據不可因淘汰重新啟用。現有沒有 revision 的來源維持走 P2-4 的 live 欄位路徑。未來 provider 優先在 session 內用不重複的 revision token，若上游重用字串則將其 monotonic generation 納入 adapter 的有效 revision identity。真正新路線的同名上游字串可以恢復，舊事件跨 TTL 或 LRU 仍被 epoch／producer order 擋下。避免把 retention 宣告成無限期黑名單。

### P2-4　rerouting 同簽章的新路線

Engine `:154–181,239–257,271–294,797–801` 只用「方向＋路名」算舊簽章，同一路段重規劃後可得到完全相同的第一步或前兩步。簽章永遠不能證明來源更新。先完成 T01 與 P2-2，再用版本證據解開這個僵局。

- 首次接納可信 live reroute 時，記錄來源、單調時間＋live 序號與通知版本，推進 route epoch，退役已設定舊 revision，清除舊路線的首步、續步、摘要、arrival 與跨源序列快取。旗標保持到有足夠的更新證據；重複 reroute 同版本直接忽略。同一 reroute 期間若收到確實更新的 reroute 狀態，只推進其接受邊界與最新版本，不反覆建立新 epoch。`onReroutingDetected(sessionId)` 若沒有來源事件，記單調時間邊界後等待可確定較新的 live provider 更新。
- 新 guidance 必須在邊界之後擷取、同一接受中的 session/route epoch、來源可信且正確，`POSTED` 版本不同於 pre-reroute、reroute marker 與 reconnect scan 歷史，且提供明示首步（可辨認的方向或確實的文字性操作）。在這些條件下，同方向、道路、距離或前兩步完全相同也接納，一次清除 reroute 旗標／邊界並以新觀測顯示。對未有有效 live 印記的遺留回呼，禁止靠改時戳或等候固定秒數解除。既有 `preRerouteSequenceSignatures`／`preReroutePrimarySignatures` 可移除；同一步的 anchor signature 留作特定非空 revision 的快取比對。
- 只有 ETA 或剩餘資訊的 live 更新，可以存當前 epoch 的新鮮摘要，保留 `reroutingActive`、維持無箭頭。等於邊界但同 listener 序號更新可接受，等於邊界且順序缺失拒絕。fusion 和 coordinator 由同一筆有明示首步的接納轉回 `NAVIGATING`；到達在重規劃中仍不得跳過 end-of-trip 條件。切換修復不能讓前一來源殘留的 reroute marker 在 `evaluate` 裡壓過已接納的新路線。

### 負面測試與解除條件

| 目標 | 輸入、狀態與預期 |
|---|---|
| P2-1 | 採假雙時鐘，同一 session 的 live 通知後壁鐘前後跳 ±1 小時，`when` 變化或重用、`postTime` 同值而 payload 更換，真正方位與合格終點仍接納；舊 A 非 arrival／arrival 在 B 才交付、壁鐘前跳偽裝 fresh、舊 telemetry epoch、wrong provider、孤立首筆 arrival 與同版本重送均不觸發返回。expiry 在 35,000 ms 仍有效、35,001 ms 清除，future timestamp／過期 reroute 不得突變路線。 |
| P2-2 | 掃到開始前 1 ms、1,499 ms、開始後壁鐘時間、無效 postTime、同 session 已見及未見卡，逐一用方向／ETA／reroute／arrival 測四類，全部 `SCAN` 無 live 側效；掃描先到、同版本 delayed `POSTED`、舊 A removal 晚到、匹配 raw key 但錯 UserHandle 或錯版本、重連中 revoke、冷啟動掃描失敗，均無法清 B 或恢復 A。真正 B 的下一個 `POSTED` 更新即恢復。 |
| P2-3 | `A→B→late A`；在 TTL 前、TTL 邊界、33 次以上切換、LRU 再命中、跨 session、clearAll、reroute、僅調整壁鐘與錯 route epoch 測 map 行為及狀態。每次 active revision／每源快取只隨合格事件變動，容量始終 ≤ 32。被淘汰的舊 A 仍拒絕；同名 A 用新 producer generation 和新 epoch 證據可通過。`null` 不形成 tombstone。 |
| P2-4 | 先送正規「向右轉進入測試甲路」，reroute，再送同簽章或前兩步都相同的真 live 新版本，立即恢復。以相同每毫秒時間＋新序號作邊界測。反例涵蓋邊界前 capture、同毫秒缺順序、相同版本重送、重連重掃、invalid TTL、舊 epoch、錯 mode、未知補位、只有 Then、only-ETA、source disconnected 及 repeated reroute marker，皆不得恢復舊箭頭。第二次 reroute 只接受其後的新觀測。 |
| T05/T06 | 先送真實右轉＋ETA，再送 ETA-only，舊箭頭、距離與 Then 消失，ETA 繼續；fresh 但被 parser 認定兩方向衝突時保留真實摘要；來源衝突、partial expiry、all expiry、revoked、idle、清 telemetry、旋轉、語言切換、overlay 及 ABI 相容入口均遵循同一畫面契約。`Action.ClearSessionTelemetry` 後已排隊的舊渲染不覆蓋新畫面。 |

## 5. T05　有 ETA、缺少首步的畫面契約

主面板與 overlay 共用從有效 `FusedGuidanceState` 推導的狀態。正常導航的純摘要是可渲染狀態。`HeadunitMainActivity.kt:1946–1966,1984–2115` 與 `LargeFontNavigationOverlayService.kt:331–411` 應先算 `etaDisplay` 及是否有可展示首步，再選畫面。首步清單是否非空與 `primarySource` 不再是 ETA 的顯示閘門。

| 輸入 | 畫面與 TalkBack 輸出 |
|---|---|
| 新鮮 Maps ETA，沒有第 1 步 | 顯示實際 `ETA 14:20`（此處為測試值）及短句「尚未取得轉彎資訊」。省略首步箭頭／UNKNOWN 圓點、距離及道路槽位，隱藏第二／第三步以及缺失的摘要欄位。以小字角色呈現短句，讀屏能按視覺順序讀出 ETA 與短句。 |
| 新鮮 ETA ＋可信文字性操作，方向未公開 | 顯示真實文字與 ETA，不顯示方向箭頭或大字未知。距離與基準僅在已有真實且明確屬該步的欄位時顯示。文字性操作例如「上匝道」，有真操作資訊，不能被純摘要取代。 |
| 新鮮 ETA ＋明示首步 | 正常顯示方向（可有無距離或路名）與 ETA，第二步只從同一通知的明示 Then 取得，並遵守容量設定。缺距離省略該欄，真實直行或右轉仍可顯示。 |
| 重規劃、衝突、過期或完全缺資料 | 重規劃優先用其短句，若已收到當前 epoch 的新鮮 ETA，可並列 ETA 與「尚未取得轉彎資訊」，仍無箭頭。衝突可加狀態提示並保留同次合格 ETA。過期、撤權或空資料回一般等待卡，清掉舊 ETA 與全部步驟。終點只能由接納的明示到達決定。 |

繁中資源新增 `guidance_turn_unavailable`＝「尚未取得轉彎資訊」，簡中「尚未获取转弯信息」，英文 `Turn guidance unavailable`。ETA 明示時優先顯示所給時刻；只有可信剩餘秒數時，可顯示以該筆採集壁鐘一次換算的「預計抵達」，TTL 由單調時鐘管控。重繪不以 `now + remainingDuration` 持續順延 ETA。缺時刻與可信剩餘時間就隱藏 ETA。縮到分割畫面最窄或 200% 字級時，以一個緊湊區塊保留 ETA 和短句，不為不存在的首步預留 hero 高度。`toNavigationSnapshot` 若仍有真實模式呼叫者，也要允許含有效摘要且 `nextTurn=null` 的 snapshot，並保留顯示用的明示 ETA；原生面板／overlay 直接吃融合結果。

交付驗收以 Tab S9 Android 17 的通知存取單一路徑重測，另外在 API 29 與 API 36 驗公開欄位版本分支。每次測試記錄匿名階段結果。有可讀首步時看到真實指令，有 ETA 但缺首步時看到「尚未取得轉彎資訊」。Tab S9 若仍缺欄位，即可定位至平台 payload、擷取、parser、融合或 UI。此報告內的容量、TTL、重連等待和版本閘門皆為具體設計決策，需由實作與上述測項驗證。
