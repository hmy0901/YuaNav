# YuaNav `v0.1.0-alpha.8` 獨立研究報告｜Task A（T02 公開 Google Maps 路線資料介面與 T08 分割／路名查核）

| 欄位 | 內容 |
| :--- | :--- |
| **任務代號** | Task A：T02 公開 Google Maps 路線資料介面研究（含 T08 分割順序／比例與路名放大簡短查核） |
| **執行代理（Provider / Model / Effort）** | Provider：`Google Antigravity`（`antigravity-cli`） / Model：`Gemini Neon` / Effort：`Extra High` |
| **查閱與撰寫日期** | `2026-12-31`（Asia/Taipei） |
| **程式碼基準 Commit** | `d52e49d`（`headunit/build.gradle.kts` L21–27：`compileSdk = 37`, `minSdk = 29`, `targetSdk = 37`, `versionName = "0.1.0-alpha.7"`） |
| **研究性質** | 純唯讀程式碼審查＋官方文件實證查核（**零原始碼修改、零 Gradle 建置、零 git 異動、零讀取簽章檔、零無障礙／Root／ADB／私有介面測試**） |
| **alpha.8 紅線前提** | **全面禁止使用 `AccessibilityService` 讀取 Google Maps**；禁止 Root／ADB／Shizuku／私人儲存／私有 API／逆向私有協定／繞過 `FLAG_SECURE` 或 TLS／未授權啟用付費 API／以獨立或靜態路線冒充原版 Maps 正在執行的 `active route`；全文舉例均採匿名假名（測試甲路／測試乙路／測試丙路）。 |

---

## 執行摘要（Executive Summary）

### 對 YuaNav `v0.1.0-alpha.8` T02 與 T08 的誠實總評

| 評估項目 | 狀態判定 | 核心技術結論（均附官方 URL 或原始碼實證） |
| :--- | :---: | :--- |
| **T02 整體目標：零無障礙、零付費下取得原版 Google Maps 正在執行的完整 `active route`（逐向步驟清單＋`routeRevision`＋即時進度）** | **`BLOCKED`** | 截至 `2026-12-31`，Google 與 Android 平台在**不使用無障礙服務、不觸碰私有介面、不付費開通商業 SDK** 的前提下，**不存在任何合法公開介面**可讀取原版 Google Maps App（`com.google.android.apps.maps`）正在執行的路線版本（`routeRevision`）、完整逐向步驟清單或路線幾何。 |
| **T02-A（公開 App interop：傳目的地與計畫參數）** | **`PASS`** | `google.navigation:` 與 Universal Maps URLs（`https://www.google.com/maps/dir/?api=1&...`）在 API 29 與 API 37 皆屬免費公開單向啟動介面，可合法傳入目的地、起點、途經點與交通模式，但**零回傳結果（無 `onActivityResult` 步驟資料）**。 |
| **T02-A（公開 App interop：即時導航資訊讀取）** | **`PARTIAL`** | 零無障礙條件下，唯一合法公開可即時取得原版 Maps 導航文字的跨 App 機制僅剩使用者授權之 `NotificationListenerService`（標準公開 extras）；通常僅含第 1 轉彎、距離、剩餘時間／距離／ETA，偶見部分版本／路口附顯式「接著／Then」第 2 轉彎，**絕無完整步驟清單、幾何與 `routeRevision`**。`CarAppService` / `NavigationManager` 方向相反；Android 16–17 `AppFunctions` 屬系統特權呼叫且 Maps 未公開路線讀取函數。 |
| **T02-B（原版 Maps 路線頁「分享路線」`ACTION_SEND`）** | **`BLOCKED`（針對 live active route） / `PARTIAL`（僅靜態行前預覽與網址展開）** | 短網址（`maps.app.goo.gl`）展開後之 `/maps/dir/...` URL **不包含**逐向步驟清單與路線折線幾何，僅含起訖點、途經點、視角中心（`@lat,lng,z`，嚴禁當目的地）與未文件化之內部 `data=` token（嚴禁逆向）。`EXTRA_TEXT` 無官方開發者格式契約（是否仍附編號文字步驟須實機採樣確認），且縱使附有文字步驟亦僅屬**出發前靜態計畫快照（Static Route Preview）**，絕非原版 Maps 即時 `active route`。 |
| **T02-C（官方 Platform：Navigation SDK for Android / Routes API v2）** | **`BLOCKED`** | **雙重硬性阻塞**：(1) **技術上兩者皆無法掛載（attach）至消費版 Google Maps App 已啟動的導航工作階段**（Navigation SDK 係於自有 App 內建獨立 `Navigator`；Routes API 為無狀態雲端規劃，其 `routeToken` 僅支援 Navigation SDK、不支援消費版 Maps App，且嚴禁以獨立路線冒充原版 Maps）；(2) **法務／商務／授權阻塞**：兩者皆須綁定帳單與 API Key；Navigation SDK 限商業應用且專有 AAR 與 `AGPL-3.0-only` 直接衝突；Routes API 受 Google Maps Platform ToS §3.2.3 禁止快取、禁止脫離 Google 地圖顯示、禁止自組替代逐向導航服務。 |
| **T02-D（原生 Maps 導航中「路線」選單步驟清單）** | **`BLOCKED`** | 使用者手動展開可見「朝測試甲路前進 170m」「向右轉進入測試乙路 120m」「向左轉進入測試丙路 950m」等依序步驟，但**僅為原版 Maps 螢幕 UI 呈現**；無公開分享、匯出、Intent、ContentProvider、App Actions、AppFunctions 或 Callback API 供第三方讀取。`alpha.6/7` 曾以選用被動無障礙嘗試讀取，但在 `alpha.8` 零無障礙政策下徹底排除。 |
| **T08-1（程式化強制「左 Maps、右 YuaNav」與 60:40 比例）** | **`BLOCKED`（程式化控制） / `PARTIAL`（使用者 One UI App Pair）** | Android 公開 `FLAG_ACTIVITY_LAUNCH_ADJACENT` 不含左右方向與比例參數；從全螢幕 YuaNav 主動 `LAUNCH_ADJACENT` 啟動 Maps 時，Android 12L–17 / One UI 預設將發起者（YuaNav）放左側、目標（Maps）放右側且 50:50——這正是 Tab S9 實測觀察到左右相反 50:50 的根因。Samsung One UI 未開放程式化建立 App Pair 或設 60:40 的公開 API；但**使用者端可一次性手動排成「左 Maps 60% / 右 YuaNav 40%」並儲存 One UI App Pair** 固定重用。 |
| **T08-2（獨立放大原版 Google Maps 道路名稱字體）** | **`BLOCKED`** | 截至 `2026-12-31` 再次查核，Google Maps Android 與 Maps Intents 仍**無任何新官方 API 或內建獨立路名字體設定**；維持 `BLOCKED`，以 YuaNav 右側原生 100%–200% 大字面板作為誠實輔助。 |

---

## 1. 既有專案原始碼與研究基線盤點（Commit `d52e49d`）

在展開四方向外部查核前，先逐一核對 YuaNav 既有模組在基準 commit `d52e49d` 的真實狀態與合規邊界：

| 專案路徑與行號 | 現有實作摘要 | 與 `alpha.8` T02／T08 的直接關聯 |
| :--- | :--- | :--- |
| `link-resolver/src/main/kotlin/com/yuanav/linkresolver/UrlSecurityValidator.kt` L13–92 | 強制 HTTPS-only（L46–49）、禁 userinfo（L50–52）、禁非 443 port（L53–55）、阻擋 IPv4／IPv6／`localhost`／`.local`／`.internal` 防 SSRF（L60–62, L85–90）、嚴格 Google Maps 網域白名單（L18–19, L69–77）、5 hop 與 8,192 / 4,096 字元上限（L14–16）、`consent.google.com` 攔截（L64–66）。 | 方向 B 路線分享網址展開時**必須完整保留**之安全守門防線。 |
| `link-resolver/src/main/kotlin/com/yuanav/linkresolver/GoogleMapsLinkResolver.kt` L27–75, L81–446 | `OkHttpRedirectClient` 停用自動重導、採 `HEAD` 搭 `Range: bytes=0-0` 備援不下載全文（L33–74）。`parseGoogleMapsUri` 嚴格區分 `!3d<lat>!4d<lng>` 精準座標與 `@lat,lng,z` 視角提示（L232–241, L359–373），支援 `/maps/dir/?api=1&...` 與路徑式 `/maps/dir/<origin>/<dest>/` 解析起點／終點／途經點／交通模式（L243–318）。 | 證實目前解析器僅抽取起訖點、途經點、精準座標與視角提示，絕不將視角中心當目的地，亦不觸碰未文件化 `data=` 編碼。`GoogleMapsLinkResolverTest.kt` L17–111 驗證 5 項安全與解析測試。 |
| `link-resolver/src/main/kotlin/com/yuanav/linkresolver/LinkResolverModels.kt` L7–73 | 定義 `ResolvedDestination`（含 `origin`、`waypoints`、`travelMode`、`isRouteShare`）、`ResolutionConfidence` 與 `LinkResolutionResult`。 | 若未來實驗性保留路線分享靜態預覽，必須與即時導航模型徹底隔離，不可混寫入 live `GuidanceObservation`。 |
| `backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleMapsIntentHandoffProvider.kt` L21–101 | 零費用、免 API Key 官方移交實作：`isRouteShare && waypoints.isNotEmpty()` 建構 `https://www.google.com/maps/dir/?api=1&destination=...&waypoints=...&travelmode=...`（L54–66）；否則建構 `google.navigation:q=...&mode=d`（L68–74）；透過 `ACTION_VIEW` + `setPackage("com.google.android.apps.maps")` 單向啟動（L77–97）。註：L32 `providesTurnByTurnSteps = true` 係指原版 Maps 自身導航能力，非回傳步驟給 YuaNav。 | 方向 A 單向移交基線；確認無任何結果回傳機制。註：目前多途經點 URL（L65）未附加 `dir_action=navigate` 與 `origin`，開啟時偏向路線預覽而非直接開導航。 |
| `backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleNavigationSdkContract.kt` L20–187 | 純 Kotlin 契約原型（`OfficialNavSdkStepModel`、`OfficialNavSdkNavInfoModel`、`GoogleNavigationSdkMapper`），預設 `BlockedByLicensingOrConfig`（L171–185）；明示商業限定、帳單／API Key、專有 AAR 與 `AGPL-3.0-only` 衝突及無逐街拓撲過濾（L26–31, L165）。 | 方向 C Navigation SDK 既有架構原型；本報告進一步核實 v8.0.0（`targetSdk = 37`）與「無法掛載消費版 Maps App 導航工作階段」。 |
| `backend-adapter/src/main/kotlin/com/yuanav/backend/GoogleRoutesApiAdapter.kt` L19–99 | 可選 BYO-API-Key 骨架，預設 `BlockedByLicensingOrConfig`（L41–59），內建 ToS §3.2.3 守門檢查與公開 Encoded Polyline 解碼演算法（L65–97）。 | 方向 C Routes API 既有合規邊界；本報告補充 `routeToken` 適用範圍與禁止自組替代導航之條款依據。 |
| `mobile/src/main/AndroidManifest.xml` L47–51、`mobile/src/main/kotlin/com/yuanav/mobile/MobileMainActivity.kt` L261–312 | 宣告接收 `ACTION_SEND`（`text/plain`），將 `EXTRA_SUBJECT` 與 `EXTRA_TEXT` 原封合併為 `fullRaw` 並抽取 URL 傳送至車機。 | 方向 B 接收端現況：目前僅對 `fullRaw` 做 URL 與首行標題抽取（`GoogleMapsLinkResolver.kt` L98–110），未對純文字步驟做任何解析（且若不加「靜態預覽」隔離，亦不應解析為即時導航）。 |
| `headunit/src/main/kotlin/com/yuanav/headunit/GoogleMapsNotificationCompanionService.kt` L15–120 | `alpha.7` 已移除 `CONTEXT_IGNORE_SECURITY` 與跨套件 `RemoteViews.apply()`，僅讀取標準公開通知 extras（`EXTRA_TITLE_BIG`、`EXTRA_TITLE`、`EXTRA_BIG_TEXT`、`EXTRA_TEXT`、`EXTRA_SUB_TEXT`、`EXTRA_INFO_TEXT`、`EXTRA_TEXT_LINES`），並以 `GuidanceSessionToken` 與 `postTime` 防止舊工作階段重播。 | 零無障礙政策下目前唯一合規即時文字來源；須搭配實機覆蓋率驗證（見實驗 E2）。 |
| `headunit/src/main/AndroidManifest.xml` L31–48, L117–127 | L31–48 已宣告 API 30+ `<queries>`（`com.google.android.apps.maps`、`google.navigation`、`https`）；L117–127 於 `alpha.7` 仍留有 `GoogleMapsAccessibilityDataSourceService` 宣告。 | **重要政策落差**：`alpha.8` 規則已全面禁止無障礙讀取 Maps；實作階段應於 `alpha.8` 對應任務移除或徹底下線無障礙讀取路徑（本報告唯讀，不修改任何檔案）。 |
| `headunit/src/main/kotlin/com/yuanav/headunit/WindowMetricsAndSplitHelper.kt` L32–284、`navigation-web/src/main/kotlin/com/yuanav/navigation/web/LocalMapsEmbeddingProbe.kt` L44–181 | `canControlSystemSplitDivider = false`（L52, L199）；`buildSplitScreenGoogleMapsIntent` 使用 `NEW_TASK \| LAUNCH_ADJACENT \| CLEAR_TOP`（移除 `MULTIPLE_TASK`）；API 29 採 `rootView`／`Display.getMetrics`／`getRealSize`／`configuration` 分層 fallback，API 30+ 採 `WindowManager.currentWindowMetrics`／`maximumWindowMetrics`。 | T08 分割實作基線；對照 `docs/research/alpha.6/01-native-maps-split.md`、`04-map-readability.md` 與 `docs/research/alpha.7/agents/task-a-maps-split-kiro.md`。 |

---

## 2. 四方向總覽實證矩陣（API 29 與 API 37）

> 下列矩陣嚴格排除 `AccessibilityService`（`alpha.8` 全面禁止）、Root／ADB／Shizuku 及任何私有介面；所有外部官方網址均於 **`2026-12-31`** 查閱核實。

| 方向與資料來源 | 官方 URL（查閱日：`2026-12-31`）或專案原始碼 | API 29 (Android 10) | API 37 (Android 17) | 權限 / 費用 / API Key | 能否取得原版 Maps `active route`（含 `routeRevision` 與即時進度） | 可取得欄位 | 留存 / 顯示合規性 | 驗證層級 / 阻塞狀態 |
| :--- | :--- | :--- | :--- | :--- | :---: | :--- | :--- | :---: |
| **A1. Google Maps URLs & Android Intents**（`google.navigation:`、`/maps/dir/?api=1`） | [Maps URLs](https://developers.google.com/maps/documentation/urls/get-started)、[Android Intents](https://developers.google.com/maps/documentation/urls/android-intents)（2026-12-31）；`GoogleMapsIntentHandoffProvider.kt` L52–97 | 支援單向 `ACTION_VIEW`；需原版 Maps（註：模擬器預載 10.16.7 有強制升級牆） | 支援單向 `ACTION_VIEW`；需 Manifest `<queries>`（已宣告）與合規 BAL 啟動 | 零權限（僅 `<queries>`）、**免費、免 Key、免帳單** | **否**（純單向啟動，無 `onActivityResult` 或 extras 回傳） | **僅傳入參數**：起點、終點、途經點（瀏覽器上限 3／App 上限 9）、交通模式、`dir_action=navigate`；**回傳欄位＝無** | 100% 合規；由原版 Maps 前景執行，不可宣稱 YuaNav 內建導航 | **已驗證（文件＋單元測試＋模擬器）**；取步驟／active route 屬 **`BLOCKED`** |
| **A2. Android `NotificationListenerService`**（純標準公開 extras，零 RemoteViews、零無障礙） | [NotificationListenerService](https://developer.android.com/reference/android/service/notification/NotificationListenerService)、[ProgressStyle](https://developer.android.com/reference/android/app/Notification.ProgressStyle)（2026-12-31）；`GoogleMapsNotificationCompanionService.kt` L15–120 | 支援標準公開 extras；須防冷啟動重播與舊工作階段錯綁 | 支援；API 34+ 可滑除部分 ongoing 通知、API 35 敏感通知保護、API 36–37 新增 `ProgressStyle`（僅視覺模板，無步驟表契約） | 使用者手動授予「通知存取權」；**免費、免 Key** | **部分（僅即時文字快照，無 `routeRevision`、無完整路線、無幾何）** | 第 1 轉彎文字／方向／即時距離、剩餘時間／距離／ETA、偏航／抵達字樣；少數版本／路口偶含「接著／Then」第 2 轉彎。缺漏欄位多且隨 Maps 版本／語系變動 | 嚴格限讀 `com.google.android.apps.maps`、不儲存其他 App 通知、不得由移除事件推論抵達、過期即清空 | **已驗證（靜態＋單元測試）；現行 Maps 各語系實得覆蓋率待實機（`PARTIAL`）** |
| **A3. Android for Cars App Library**（`NavigationManager` / `CarAppService`） | [NavigationManager](https://developer.android.com/reference/androidx/car/app/navigation/NavigationManager)（2026-12-31） | 屬 Android Auto / AAOS App 端推播 API（方向相反） | 同左（方向相反） | 需車載 App 權限與 Android Auto Host；免費開源庫 | **否（方向相反）** | 係「第三方導航 App 呼叫 `updateTrip(Trip)` 推送給車機 Host」，**不可用來讀取 Google Maps 導航資料** | 不適用讀取原版 Maps | **文件確認 `BLOCKED`（架構方向不符）** |
| **A4. Android `AppFunctions` / `ContentProvider` / `App Actions`** | [AppFunctions Overview](https://developer.android.com/ai/appfunctions)、[AppFunctionManager](https://developer.android.com/reference/android/app/appfunctions/AppFunctionManager)（2026-12-31） | API 29 無 `AppFunctions`；Google Maps 無公開導航 `ContentProvider` | API 36–37 具 `AppFunctions`，但跨 App 執行需特權 `EXECUTE_APP_FUNCTIONS`（限系統助理），且 Maps 未公開導航讀取函數 | 跨 App 系統特權，一般第三方 App 無法取得 | **否** | 無公開可讀取欄位（任何私有 Provider 受 signature permission 保護，嚴禁存取） | 觸碰私有元件違反安全與條款，全面禁止 | **文件確認 `BLOCKED`** |
| **B. 原版 Google Maps「分享路線」**（`ACTION_SEND` `text/plain`＋`maps.app.goo.gl` 展開） | [Share a map or directions](https://support.google.com/maps/answer/144361)、[Maps URLs](https://developers.google.com/maps/documentation/urls/get-started)（2026-12-31）；`GoogleMapsLinkResolver.kt` L81–446、`UrlSecurityValidator.kt` L13–92 | 支援標準 `ACTION_SEND` `text/plain` 與 HTTPS 302 展開 | 同左（Android 14+ Share Sheet 樣式更新不影響 `EXTRA_TEXT` 機制） | 零額外權限（僅 `INTERNET` 展開短網址）；**免費、免 Key** | **否（僅靜態出發前計畫預覽，無 `routeRevision`、無即時進度、無偏航同步）** | **URL 展開後**：起點、終點、途經點、交通模式、精準 `!3d!4d` 座標、視角提示 `@lat,lng,z`（不含步驟與幾何；`data=` 禁逆向）。**`EXTRA_TEXT` 本文**：無公開穩定格式契約，部分版本曾含摘要／編號步驟文字（現行版本待實機採樣） | 須維持 HTTPS 白名單與 SSRF 防護、嚴禁視角中心當目的地、**嚴禁**將靜態預覽冒充原版 Maps live 導航進度；僅可標為 static preview | **URL 結構已驗證；`EXTRA_TEXT` 現行格式待實機採樣；作 live active route 屬 `BLOCKED`** |
| **C1. Google Navigation SDK for Android**（v7.x / v8.0.0） | [Navigation SDK TurnByTurn](https://developers.google.com/maps/documentation/navigation/android-sdk/turn-by-turn)、[Policies](https://developers.google.com/maps/documentation/navigation/android-sdk/policies)、[Billing](https://developers.google.com/maps/documentation/navigation/android-sdk/billing)、[Release Notes](https://developers.google.com/maps/documentation/navigation/android-sdk/release-notes)（2026-12-31）；`GoogleNavigationSdkContract.kt` L20–187 | 相容（`minSdk = 24`，需 GMS＋≥2GB RAM＋OpenGL ES 2.0） | 相容（v8.0.0 起 `targetSdk = 37`，上架 Play 需 Location Purpose Declaration） | **須商業應用資格＋綁定信用卡帳單＋API Key**（Navigation Request SKU 按目的地計費，每月限量免費額度約 1,000 目的地事件） | **否（無法掛載消費版 Google Maps App 工作階段）**；僅能於自有 App 內啟動獨立 `Navigator` | 自有 `Navigator` 內之 `NavInfo`（`navState`、`currentStep`、`remainingSteps`、剩餘距離／時間）與 `StepInfo`（`maneuver`、`roadName`、`fullInstructionText`、`distanceFromPrevStepMeters`、`lanes`） | 禁非商業用途、禁擷取路名／速限留存於會話外（僅經緯度上限 30 天例外）、禁搭配非 Google 地圖、強制顯示 Google 署名；**專有 AAR 與 `AGPL-3.0-only` 衝突** | **文件確認＋契約單元驗證；因無法接消費版 Maps＋商業／帳單／AGPL 衝突屬 `BLOCKED`** |
| **C2. Google Routes API v2**（`computeRoutes` REST） | [Routes API](https://developers.google.com/maps/documentation/routes)、[Route Token](https://developers.google.com/maps/documentation/routes/route_token)、[Usage & Billing](https://developers.google.com/maps/documentation/routes/usage-and-billing)、[GMP ToS §3.2.3](https://cloud.google.com/maps-platform/terms)、[Service Terms](https://cloud.google.com/maps-platform/terms/maps-service-terms)（2026-12-31）；`GoogleRoutesApiAdapter.kt` L19–99 | 相容（純 HTTPS REST，免 GMS） | 相容（純 HTTPS REST） | **須綁定信用卡帳單＋API Key**（Essentials / Pro / Enterprise SKU 按請求計費，採按 SKU 每月免費門檻） | **否（無狀態雲端規劃，無法讀取消費版 Maps 行程；`routeToken` 僅供 Navigation SDK，消費版 Maps 不接受）** | 請求當下獨立算出之 `legs[].steps[].navigationInstruction`、`distanceMeters`、`staticDuration`、`polyline`、`routeToken`（非原版 Maps active route） | **ToS §3.2.3 嚴格禁止**：永久快取路線／步驟、在非 Google 地圖顯示、將文字時間轉合成語音、結合定位自組近似 Google Maps App 之即時逐向導航服務。REST 呼叫本身無二進位 AGPL 衝突，但條款與收費仍阻塞 | **文件確認；因無法接原版 Maps＋ToS §3.2.3＋帳單阻塞屬 `BLOCKED`** |
| **D. 原版 Maps 導航中「路線」選單**（手動展開步驟清單） | [Use navigation in Google Maps](https://support.google.com/maps/answer/3273406)、[Google Maps Additional ToS §2](https://www.google.com/help/terms_maps/)（2026-12-31） | 僅螢幕 UI 呈現；無公開對外 API | 僅螢幕 UI 呈現；無公開對外 API | 不適用（無公開介面；`alpha.8` 禁止無障礙讀取） | **否** | 螢幕可見依序步驟與路段距離（例：「朝測試甲路前進 170m」「向右轉進入測試乙路 120m」「向左轉進入測試丙路 950m」），**對第三方 App 公開可讀欄位＝零** | 禁止無障礙抓取、禁止自動化擷取／逆向／繞過 `FLAG_SECURE` | **文件確認＋架構查核 `BLOCKED`（附實驗 E3 確認最新版 UI 無新增匯出鈕）** |

---

## 3. 方向 A 深潛：公開 App interop（四能力嚴格切分）

針對 Google Maps URLs、Android Intents 與 Android 平台公開跨 App 機制，嚴格區分任務指定之四項能力，並逐一比對 API 29 與 API 37：

### 3.1 四能力評估矩陣

| 能力編號與名稱 | 結論 | 對應公開機制 | API 29 vs API 37 關鍵差異 | 誠實限制與不可宣稱事項 |
| :--- | :---: | :--- | :--- | :--- |
| **(1) 傳目的地** | **`PASS`** | `google.navigation:q=<lat>,<lng>&mode=d` 或 `https://www.google.com/maps/dir/?api=1&destination=...&dir_action=navigate`（[Android Intents](https://developers.google.com/maps/documentation/urls/android-intents)、[Maps URLs](https://developers.google.com/maps/documentation/urls/get-started)，2026-12-31） | **API 29**：無套件可見性限制；唯模擬器預載 Maps `10.16.7` 遇伺服器強制升級牆（`docs/research/alpha.6/01-native-maps-split.md` L38–40）。<br>**API 37**：需 `<queries>` 宣告（`headunit/src/main/AndroidManifest.xml` L31–48 已備妥），且從背景啟動受 Android 14–17 BAL（Background Activity Launch）限制，須依前景或合規 `PendingIntent` 啟動。 | 僅屬單向移交（handoff）；呼叫 `startActivity()` 後無法得知原版 Maps 是否成功開始導航或使用者是否取消。 |
| **(2) 分享計畫路線（傳入原版 Maps）** | **`PARTIAL`** | Universal Maps URLs `https://www.google.com/maps/dir/?api=1&origin=...&destination=...&waypoints=A\|B&travelmode=driving&dir_action=navigate`（[Maps URLs](https://developers.google.com/maps/documentation/urls/get-started)，2026-12-31） | **API 29 / 37 規格一致**：手機瀏覽器上限 3 個途經點、桌面／App 上限 9 個；若 `origin` 距目前 GPS 過遠或無定位，`dir_action=navigate` 自動退回路線預覽。`GoogleMapsIntentHandoffProvider.kt` L54–66 目前尚未附加 `dir_action=navigate` 與 `origin`。 | 傳入的是「起訖＋途經點＋交通模式」規格，原版 Maps 開啟後會依即時路況重新規劃，**無法保證鎖定特定替代分支路線**，亦無回傳結果。 |
| **(3) 取得逐向步驟** | **`BLOCKED`（Intents／URLs／Provider／AppFunctions）** / **`PARTIAL`（僅通知第 1 步＋偶見第 2 步）** | - **Maps Intents / URLs**：官方僅定義 `ACTION_VIEW` 單向啟動，**無** `startActivityForResult` 回傳值或輸出 extras。<br>- **`NotificationListenerService`**（[官方文件](https://developer.android.com/reference/android/service/notification/NotificationListenerService)，2026-12-31）：僅讀標準公開 extras。<br>- **`CarAppService` / `NavigationManager`**（[官方文件](https://developer.android.com/reference/androidx/car/app/navigation/NavigationManager)，2026-12-31）：為導航 App 推送至車機 Host 之接口，非讀取 Maps 接口。<br>- **`AppFunctions`**（[官方文件](https://developer.android.com/ai/appfunctions)，2026-12-31）：僅 API 36–37，跨 App 呼叫需特權 `EXECUTE_APP_FUNCTIONS` 且 Maps 未提供路線步驟讀取函數。 | **API 29**：無 `AppFunctions`；`NotificationListenerService` 可讀標準公開 extras。<br>**API 37**：Android 14+ 允許使用者滑除部分 ongoing 通知（[Android 14 行為變更](https://developer.android.com/about/versions/14/behavior-changes-all)）；Android 15 引入敏感通知保護（[Android 15 行為變更](https://developer.android.com/about/versions/15/behavior-changes-all)）；Android 16–17 新增 `Notification.ProgressStyle`（[ProgressStyle](https://developer.android.com/reference/android/app/Notification.ProgressStyle)，2026-12-31）用於行程進度條／Live Updates，**未**新增「逐向步驟列表」公開欄位。 | 在 `alpha.8` 全面禁止 `AccessibilityService` 下，**沒有任何公開機制能穩定取得第 3 個以上轉彎或完整逐向步驟表**。通知來源僅能當作當下第 1 轉彎（及通知原文確實含「接著／Then」時之第 2 轉彎）的即時輔助文字。 |
| **(4) 取得原版 Maps 目前執行的 `active route revision` 與即時進度** | **`BLOCKED`**（針對 `routeRevision` 與路線版本同步） | 查閱全套 Android 公開 IPC（Intent、Broadcast、ContentProvider、AppSearch、AppFunctions、NotificationListenerService）及 Google Maps 公開開發者文件，原版消費級 Google Maps App **從未對外暴露** `sessionId`、`routeRevision`、完整剩餘步驟陣列或偏航事件 ID。 | **API 29 與 API 37 均無此介面**。`GoogleMapsNotificationParser.kt` 與 `NavigationGuidanceFusionEngine.kt` 在既有實作中亦因此一律輸出 `routeRevision = null`（見 `docs/research/alpha.7/agents/task-b-guidance-codex.md` L27）。 | 絕不可透過外部自算路線或靜態快照來偽裝取得 `routeRevision`；若通知出現偏航字樣或第 1 轉彎分歧，僅能依既有防線立即清除不確定之後續預覽並提示以左側原版 Maps 為準。 |

---

## 4. 方向 B 深潛：原版 Maps 路線分享（`ACTION_SEND` 與短網址分析）

### 4.1 分享入口與 Android 傳遞介面

依 Google Maps 官方說明 [Share a map or directions](https://support.google.com/maps/answer/144361)（查閱日期：`2026-12-31`），使用者於原版 Google Maps 規劃好路線後，可點選路線頁右上角「更多（三點）」→「分享路線（Share directions）」，由 Android 系統 Share Sheet 透過標準跨 App Intent 送出：
- **Action**：`Intent.ACTION_SEND`
- **MIME Type**：`text/plain`
- **主要 Extras**：`Intent.EXTRA_TEXT`（必有）與選用 `Intent.EXTRA_SUBJECT`
- **既有接收實作**：`mobile/src/main/AndroidManifest.xml` L47–51 已宣告 `ACTION_SEND` + `text/plain`；`mobile/src/main/kotlin/com/yuanav/mobile/MobileMainActivity.kt` L261–269 原封讀取 `EXTRA_TEXT` 與 `EXTRA_SUBJECT`。
- **API 29 vs API 37**：`ACTION_SEND` 屬最基礎之公開跨 App 分享契約，API 29 至 API 37 皆無需額外危險權限即可接收；僅短網址展開須 `INTERNET` 權限與嚴格安全驗證。

### 4.2 分享內容結構實證（嚴格區分「已確認」與「未確認／待實機」）

| 構成部分 | 實際包含欄位 | 是否含逐向步驟？ | 是否含路線折線幾何？ | 安全與合規規則 |
| :--- | :--- | :---: | :---: | :--- |
| **1. 短網址（`https://maps.app.goo.gl/...`）** | 不透明短碼，需經 HTTP 302 展開為 `https://www.google.com/maps/dir/...` | **否**（短網址本身無步驟） | **否** | 必須維持 `UrlSecurityValidator.kt` L13–92 的 HTTPS-only、網域白名單、禁 userinfo／非 443 port、禁私有／IP 字面值防 SSRF、最多 5 hop、`consent.google.com` 轉 `NeedsConfirmation` 規則。 |
| **2. 展開後長網址（`/maps/dir/...`）** | - 路徑段或 query 參數：起點（`origin`）、終點（`destination`）、途經點（`waypoints`）、交通模式（`travelmode`）<br>- 視角中心：`@<lat>,<lng>,<zoom>z`（**僅屬視角提示，絕非精準目的地**）<br>- 精準點位參數：部分連結含 `!3d<lat>!4d<lng>`<br>- `data=` 區段（如 `!4m...!3e0...`） | **否**（Google Maps 開啟後依當下路況由伺服器重新算路，URL 不攜帶 `steps[]`） | **否**（URL 不攜帶完整道路折線 polyline） | **嚴格保留既有雙重紅線**：(a) `GoogleMapsLinkResolver.kt` L232–241, L359–373 絕不把 `@lat,lng,z` 視角中心誤當目的地座標；(b) `data=` 屬未文件化之 Google 內部參數編碼，**嚴禁逆向解析私有 protobuf 結構**，僅能讀取公開文件化之 query/path 參數與既有已驗證之精準座標抽取規則。 |
| **3. `Intent.EXTRA_TEXT` 純文字本文** | 公開紀錄與歷史觀察顯示，Android 版「分享路線」純文字曾採範本如：`已分享的路線 / 從 測試起點 到 測試終點 經由 測試甲路 / 15 分鐘 (5.2 公里) / 1. 朝測試甲路前進... / 2. 向右轉進入測試乙路... / 如要查看目前路況下的最佳路線，請前往 https://maps.app.goo.gl/...`（或僅含起訖摘要＋短網址）。 | **未確認／受限（非公開 API 契約）**——部分舊／特定版本曾附純文字編號步驟，但現行 Maps 版本與不同語系／路線是否仍穩定輸出步驟文字**尚未經實機採樣確認**（見實驗 E1），且無官方結構保證。 | **否**（僅純文字敘述，無任何幾何座標或折線） | 1. 不可假定特定語系文案格式長期不變。<br>2. **即使實機確認含有編號步驟，其本質亦僅是「行前靜態計畫預覽（Static Route Preview）」**，絕非原版 Maps 即時 `active route`！ |

### 4.3 關鍵定性：Preview（靜態行前預覽）絕非 Live（即時導航）

即便使用者手動從「分享路線」把路線文字分享給 YuaNav，該資料與原版 Maps 實際導航存在四項無法跨越的鴻溝：
1. **即時路況重算漂移**：分享文案本身即標明「如要查看目前路況下的最佳路線，請前往短網址」；原版 Maps 開啟連結並點擊開始導航時，伺服器可能直接改走不同於分享瞬間的替代道路。
2. **零 `routeRevision` 與零工作階段綁定**：無法證明原版 Maps 螢幕上正在導航的路線與 3 分鐘前分享出的文字快照屬於同一條路線。
3. **零即時進度與零偏航回報**：行駛中車輛通過路口、遇施工偏航重算或臨時加中途站時，分享文字不會有任何更新。
4. **合規與安全紅線**：若將靜態分享文字配合本機 GPS 強行推進步驟並冒充「原版 Maps 目前正在執行的路線」，直接違反本專案「嚴禁以獨立／靜態路線冒充原版 Maps 正在執行的路線」的紅線，且極易在偏航後與左側原版 Maps 指令矛盾造成駕駛危險。因此，路線分享所含資訊於架構上**必須明確標記為 `STATIC_ROUTE_PREVIEW`（若日後僅作行前參考），絕不進入 live 導航融合主幹**。

---

## 5. 方向 C 深潛：官方 Platform（Navigation SDK for Android vs Routes API v2）

### 5.1 核心核實：能否接到原版 Google Maps App 已啟動的導航工作階段？

**結論：兩者皆明確為「否（`BLOCKED`）」**，原因均獲官方文件直接佐證（查閱日期：`2026-12-31`）：

1. **Google Navigation SDK for Android**：
   - 官方定位為讓商業開發者將 Google 導航**內建於開發者自家 App 內**（`NavigationView` / `SupportNavigationFragment`），由開發者自家程式呼叫 `Navigator.setDestinations()` 或 `Navigator.setDestinationsWithToken()` 建立並驅動導航工作階段（[Navigation SDK Overview / TurnByTurn](https://developers.google.com/maps/documentation/navigation/android-sdk/turn-by-turn)，2026-12-31）。
   - 其 `TurnByTurnManager`（透過 `Messenger` IPC 傳遞 `NavInfo` / `StepInfo` Bundle）**僅訂閱自家 App 內建 `Navigator` 所產出的導航狀態**，**完全不提供**任何公開介面去「掛載、監聽或接管」消費版 Google Maps App（`com.google.android.apps.maps`）已啟動的導航工作階段。
2. **Google Routes API v2（`computeRoutes`）**：
   - 為純無狀態雲端 HTTP REST 規劃介面，根據開發者提交的起訖點與參數計算新路線並回傳 `steps[].navigationInstruction`、`distanceMeters`、`polyline` 與選用 `routeToken`（[Routes API](https://developers.google.com/maps/documentation/routes)，2026-12-31）。
   - 雖然 `computeRoutes` 可產生 `routeToken` 以維持伺服器規劃與導航端一致性，但官方文件 [Get a route token](https://developers.google.com/maps/documentation/routes/route_token)（2026-12-31）明文規定：**`routeToken` 僅用於傳入 Navigation SDK**（Android `Navigator.setDestinationsWithToken()` / iOS `setDestinationsWithToken`），消費版 Google Maps App 與 Maps URLs **不支援接收或匯出 `routeToken`**。
   - 若開發者另以 Routes API 獨立計算一條路線並在旁顯示為「原版 Maps 正在走的路線」，除與左側原版 Maps 偏航／路況路線脫鉤外，亦直接牴觸 Google Maps Platform ToS §3.2.3 及本專案禁止冒充紅線。

### 5.2 Navigation SDK vs Routes API 詳細對照矩陣

| 比較維度 | Google Navigation SDK for Android（v7.x / v8.0.0） | Google Routes API v2（`computeRoutes`） |
| :--- | :--- | :--- |
| **官方來源（查閱日：`2026-12-31`）** | [TurnByTurn](https://developers.google.com/maps/documentation/navigation/android-sdk/turn-by-turn)、[Policies](https://developers.google.com/maps/documentation/navigation/android-sdk/policies)、[Billing](https://developers.google.com/maps/documentation/navigation/android-sdk/billing)、[Release Notes](https://developers.google.com/maps/documentation/navigation/android-sdk/release-notes) | [Routes API](https://developers.google.com/maps/documentation/routes)、[Route Token](https://developers.google.com/maps/documentation/routes/route_token)、[Usage & Billing](https://developers.google.com/maps/documentation/routes/usage-and-billing)、[GMP ToS](https://cloud.google.com/maps-platform/terms)、[Service Terms](https://cloud.google.com/maps-platform/terms/maps-service-terms) |
| **API 29 / API 37 相容性** | **API 29**：支援（`minSdk = 24`，須 GMS＋≥2GB RAM＋OpenGL ES 2.0）。<br>**API 37**：v8.0.0 起將 `targetSdk` 升級至 API 37（v7.0.0 為 API 36）；若上架 Google Play 須填報 Location Purpose Declaration。不可與獨立 Maps SDK 共存。 | **API 29 / API 37 皆完全支援**（標準 HTTPS JSON REST，不依賴 GMS）。 |
| **逐向步驟與即時進度** | **完整支援（限自有 App 內建導航）**：約每秒透過 `TurnByTurnManager` 送出 `NavInfo`（`navState`、`currentStep`、`remainingSteps`、至下一步／終點剩餘距離與時間）與 `StepInfo`（`maneuver`、`roadName`、`fullInstructionText`、`distanceFromPrevStepMeters`、`lanes`、`drivingSide`），支援動態偏航重算。 | **僅靜態規劃結果**：回傳該次請求之 `legs[].steps[].navigationInstruction`（`maneuver`、`instructions`）、`distanceMeters`、`staticDuration`、encoded `polyline`；**無內建即時 GPS 追蹤、無即時進度推進、無偏航引擎**。 |
| **能否掛載原版 Maps App 導航工作階段** | **否（`BLOCKED`）**——只能執行自有 App 內獨立 `Navigator` 工作階段。 | **否（`BLOCKED`）**——無狀態 REST 規劃；`routeToken` 僅限 Navigation SDK，不支援消費版 Maps App。 |
| **費用 / 帳單 / API Key** | 須 Google Cloud 專案＋**信用卡帳單**＋API Key；按 **Navigation Request SKU** 依請求之目的地／途經點計費（每月具限量免費額度，如首 1,000 次目的地事件，不適用舊版通用抵免；開始導航與途中動態重算／偏航不另收費，但伺服器處理之 `NO_ROUTE_FOUND` 仍計費）。 | 須 Google Cloud 專案＋**信用卡帳單**＋API Key；依 **Essentials / Pro（含 `TRAFFIC_AWARE`）/ Enterprise（含兩輪／重車）SKU** 按請求計費；自 2025 起改採按 SKU 每月免費呼叫門檻（取代舊 $200 通用抵免），超額按每千次計費。 |
| **商業資格與使用條款限制** | 1. **僅限商業應用（Commercial applications only）**，非商業／個人開源 App 未獲事前書面同意不得使用（[Policies](https://developers.google.com/maps/documentation/navigation/android-sdk/policies)）。<br>2. 禁止重型／大型車輛路由（除非企業專屬核准）。<br>3. 禁止將路名、速限擷取留存於活躍導航工作階段之外（視為 scraping）。<br>4. 必須保留 Google Logo 與署名；禁止與非 Google 地圖混用。 | **Google Maps Platform ToS §3.2.3 & Service Specific Terms**：<br>1. **No Use With Non-Google Maps**：禁止在非 Google 地圖上顯示或結合使用 Google 路線內容。<br>2. **No Re-Creating Google Products or Features**：明文禁止結合 Directions/Routes API＋定位＋地圖打造近似消費版 Google Maps App 的即時逐向導航功能。<br>3. **No Caching / No Creating Content**：禁止永久快取或離線儲存步驟／折線／路況（僅 `place_id` 與特定服務經緯度 30 天暫存例外），禁止將文字行車時間轉合成語音（TTS）。 |
| **與 `AGPL-3.0-only` 授權相容性** | **不相容（`BLOCKED`）**：SDK 以專有二進位 AAR（`com.google.android.libraries.navigation:navigation`）散布，直接編譯進無 Section 7 連結例外之 `AGPL-3.0-only`（見根目錄 `LICENSE` 與 `ADR-004-agpl-license-compliance.md` L11–17）將違反 AGPLv3 §5(c)／§6／§12（參見 [GNU AGPLv3](https://www.gnu.org/licenses/agpl-3.0.en.html)、[GPL FAQ Incompatible Libs](https://www.gnu.org/licenses/gpl-faq.en.html#GPLIncompatibleLibs)，2026-12-31）。 | **純 REST 呼叫原始碼層面無二進位連結衝突**（不打包專有 AAR）；但因須使用者自備付費 API Key 且受 ToS §3.2.3 嚴格禁止無 Google 地圖展示與替代逐向導航，實際落地仍屬 **`BLOCKED`**（維持 `GoogleRoutesApiAdapter.kt` 停用骨架，絕不擅自開通付費或內嵌金鑰）。 |

---

## 6. 方向 D 深潛：原生 Maps「路線」選單步驟清單（零無障礙審查）

使用者於原版 Google Maps 導航進行中，手動展開原生「路線／步驟（Steps & more）」選單時，可在原版 Maps 螢幕畫面上看到依序步驟與各路段距離，例如（依規定使用匿名假名）：
- `朝測試甲路前進 170m`
- `向右轉進入測試乙路 120m`
- `向左轉進入測試丙路 950m`

### 6.1 公開對外介面逐項核實（API 29 與 API 37）

| 檢查通道 | 是否存在合法公開對外介面？ | 官方依據（查閱日：`2026-12-31`）與限制說明 | API 29 / API 37 差異 |
| :--- | :---: | :--- | :--- |
| **選單內建分享／匯出功能** | **否（未確認存在任何導航中結構化匯出）** | [Use navigation in Google Maps](https://support.google.com/maps/answer/3273406) 與 [Share a map or directions](https://support.google.com/maps/answer/144361) 僅記錄導航中檢視步驟與出發前「分享路線」；Google Takeout 與本機 `Timeline.json` 匯出皆為歷史紀錄／已儲存地點，與即時導航步驟無關。建議以實驗 E3 於現行 Maps 版本實機確認該選單畫面確無公開匯出按鈕。 | API 29 與 API 37 一致（皆取決於 Maps App UI，無系統級差異）。 |
| **公開 Intent / Return Result** | **否** | [Google Maps Intents for Android](https://developers.google.com/maps/documentation/urls/android-intents) 僅涵蓋啟動地圖／搜尋／導航／街景之單向 `ACTION_VIEW`，無任何查詢或回傳目前導航步驟列表之 Intent action。 | API 29 與 API 37 一致。 |
| **公開 `ContentProvider`** | **否** | Google Maps 未對外公開任何路線／步驟 `ContentProvider`。系統內若存在 Maps 私有 Provider（如早期版本觀察到之內部狀態 Provider），皆受 signature permission 封鎖且未公開文件，依規則嚴禁探測或存取。 | API 29 與 API 37 一致（API 30+ 套件可見性更進一步收斂）。 |
| **App Actions / `AppFunctions`** | **否** | 舊版 App Actions 僅限 Google Assistant 觸發應用內動作；Android 16–17 `AppFunctions`（[Overview](https://developer.android.com/ai/appfunctions)、[AppFunctionManager](https://developer.android.com/reference/android/app/appfunctions/AppFunctionManager)）跨 App 呼叫須特權 `EXECUTE_APP_FUNCTIONS`（限系統助理／受控代理），且 Google Maps 並未公開任何導航步驟查詢函數。 | API 29 無此框架；API 37 具框架但對一般第三方 App 封閉且無 Maps 公開端點。 |
| **公開 Callback / Broadcast / AIDL / Binder** | **否** | 消費版 Google Maps App 未發送公開第三方導航廣播，亦未提供公開 AIDL／Messenger 訂閱介面（Android Auto Channel 10 僅存在於 AA 投影協定與 Open Headunit 實驗路徑，非原生 Maps 單機公開介面）。 | API 29 與 API 37 一致。 |
| **被動無障礙節點讀取（`alpha.6/7` 舊選配）** | **於 `alpha.8` 全面禁止** | 雖 `alpha.6/7` 曾於 `GoogleMapsAccessibilityDataSourceService.kt` 實作預設關閉的被動節點讀取以擷取使用者手動展開的步驟表，但 **`alpha.8` 嚴格規則已完全禁止使用 `AccessibilityService` 讀取 Maps**；且無障礙讀取原就屬 UI 節點刮取而非官方資料介面。 | API 34+ 另新增 `ACCESSIBILITY_DATA_SENSITIVE_YES` 限制非無障礙工具存取敏感視圖；無論 API 版本，`alpha.8` 一律停用禁止。 |

**方向 D 結論**：原版 Google Maps 導航中的「路線」選單在零無障礙前提下**純屬螢幕 UI 呈現，無任何合法公開對外資料介面（`BLOCKED`）**。依據 [Google Maps / Google Earth Additional Terms of Service §2](https://www.google.com/help/terms_maps/)（2026-12-31），亦禁止透過逆向、修改 APK 或未授權自動化擷取方式取得該清單。

---

## 7. 額外查核：T08（One UI App Pair / `LAUNCH_ADJACENT` 順序與 60:40 比例＋獨立 Maps 路名放大）

### 7.1 T08-1：為何 Tab S9（Android 17 / One UI）實測出現「左右相反（50:50）」？公開 API 能否控制左 Maps／右 YuaNav 與 60:40？

1. **根因解析（對齊 Tab S9 實測現象）**：
   - 當裝置處於全螢幕 YuaNav 狀態，由 YuaNav 呼叫 `startActivity()` 帶入 `Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT | Intent.FLAG_ACTIVITY_CLEAR_TOP`（`LocalMapsEmbeddingProbe.kt` L164–172、`WindowMetricsAndSplitHelper.kt` L224–226）以啟動 Google Maps 時，依 Android 12L–17 大螢幕多視窗行為（[Multi-window support](https://developer.android.com/develop/ui/views/layout/support-multi-window-mode)、[Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT](https://developer.android.com/reference/android/content/Intent#FLAG_ACTIVITY_LAUNCH_ADJACENT)，2026-12-31），系統會將**發起者（YuaNav）固定於主分割區（橫向預設左側）**、將**相鄰啟動的目標（Google Maps）置於次分割區（右側）**，並套用系統預設的 **50:50** 分割線。
   - 這與 Tab S9（Android 17 / One UI）實測觀察到「左右相反（YuaNav 在左、Maps 在右）且 50:50」完全吻合。
2. **Android 公開 SDK（API 29 與 API 37）與 One UI 能力邊界**：

| 機制 | 能否控制「左 Maps / 右 YuaNav」？ | 能否控制 60:40 分割比例？ | 官方依據（2026-12-31）與限制說明 |
| :--- | :---: | :---: | :--- |
| **`FLAG_ACTIVITY_LAUNCH_ADJACENT`** | **否** | **否** | [Intent](https://developer.android.com/reference/android/content/Intent#FLAG_ACTIVITY_LAUNCH_ADJACENT)：旗標僅語意化請求「開啟於相鄰視窗」，無左右方向參數與百分比參數；API 29 從全螢幕甚至不會自動進分割，API 32–37 大螢幕可自動進分割但方向與比例全由系統決定（預設發起者在左、50:50）。 |
| **`ActivityOptions.setLaunchBounds(Rect)`** | **否（分割畫面無效）** | **否（分割畫面無效）** | [ActivityOptions.setLaunchBounds](https://developer.android.com/reference/android/app/ActivityOptions#setLaunchBounds(android.graphics.Rect))：僅於 freeform／桌面視窗模式生效，在標準 split-screen 模式下被系統忽略；亦無法移動系統 split divider（`WindowMetricsAndSplitHelper.kt` L52, L199）。 |
| **Jetpack `ActivityEmbedding`（`SplitAttributes`）** | **對原版 Maps 不可用（`BLOCKED`）** | **對原版 Maps 不可用（`BLOCKED`）** | [Activity Embedding](https://developer.android.com/guide/topics/large-screens/activity-embedding)：`SplitType.ratio()` 與 `LayoutDirection` 雖可程式化控管比例與左右，但跨 App 嵌入自 API 33 起強制要求目標 App 宣告 `android:allowUntrustedActivityEmbedding="true"` 或 `knownActivityEmbeddingCerts`；原版 Google Maps 未對第三方開放此宣告（`LocalMapsEmbeddingProbe.kt` L60–65）。 |
| **Android 16–17 大螢幕強制自適應** | **否** | **否** | [Android 16 Behavior Changes](https://developer.android.com/about/versions/16/behavior-changes-16#adaptive-layouts) / [Android 17 Behavior Changes](https://developer.android.com/about/versions/17/behavior-changes-17)：API 36–37 強制 `sw >= 600dp` 忽略不可縮放與方向鎖定（API 37 移除暫時 opt-out），確保所有 App 可順暢參與分割，但**未開放**第三方 App 程式化操控外部 App 左右順序或系統分隔線比例。 |
| **Samsung One UI App Pair（程式化 API）** | **否（無公開 API）** | **否（無公開 API）** | Samsung 未公開任何開發者 Intent Extra 或 SDK API 讓第三方 App 程式化建立 App Pair 或傳入 60:40 分割比例。 |
| **Samsung One UI App Pair（使用者手動建立一次）** | **是（使用者端）** | **是（使用者端，待實機複驗）** | 使用者在 Tab S9 上手動調整為「左 Google Maps（~60%）／右 YuaNav（~40%）」，點中線三點 → 星號儲存為 **App Pair**（主畫面或側螢幕面板），One UI 可記住該組左右順序與自訂分割比例；後續點擊 App Pair 雙開後，YuaNav 再送 `NEW_TASK \| LAUNCH_ADJACENT \| CLEAR_TOP`（無 `MULTIPLE_TASK`）即重用左側既有 Maps Task（見實驗 E4 驗證）。 |

- **T08-1 誠實結論**：程式化強制「左 Maps、右 YuaNav」與 60:40 比例為 **`BLOCKED`**。`alpha.8` 應於 UI 誠實說明：(1) 從全螢幕直接一鍵開 Maps 時系統預設會把 YuaNav 放左側 50:50，可點擊 One UI 分隔線雙向箭頭快速對調左右並拖曳至 60:40；(2) 引導 Tab S9 使用者一次性建立「左 Maps 60% / 右 YuaNav 40%」之 One UI App Pair 捷徑，之後即可一鍵以正確順序與比例啟動。

### 7.2 T08-2：獨立放大原版 Google Maps 道路名稱字體（無新官方依據查核）

- 截至 `2026-12-31` 再次查核 Google Maps Help（[Google Maps Help](https://support.google.com/maps/)）與 Google Maps Intents 官方文件（[Android Intents](https://developers.google.com/maps/documentation/urls/android-intents)），**無任何新官方 API、Intent Extra 或原版 Maps 內建「獨立調整道路名稱標籤字體大小」設定**。
- 原版 Maps 仍僅隨 Android 全系統「字體大小（主要影響 UI 卡片）」與「顯示大小／螢幕縮放（連帶放大所有 App 與縮減地圖視野）」變化；YuaNav 嚴守絕不修改系統 DPI／`font_scale` 承諾（對齊 `docs/research/alpha.6/04-map-readability.md` 與 `docs/research/alpha.7/agents/task-a-maps-split-kiro.md` 第 1 節）。
- **T08-2 誠實結論**：維持 **`BLOCKED`**（無任何新官方依據）。

---

## 8. 建議最小驗證實驗（零無障礙、零 Root／ADB、匿名測試路線）

為將本報告中僅餘之「現行版本實機待確認項」收斂為 100% 實證資料，建議於停車安全環境執行以下 4 項最小實機實驗（全程使用匿名假想測試路線「測試起點 → 測試終點」，公開紀錄嚴禁留存真實住址或私密路名）：

| 實驗編號 | 驗證目標 | 目標裝置 | 最小操作步驟 | 判定標準與預期產出 |
| :---: | :--- | :--- | :--- | :--- |
| **E1** | 核實方向 B：現行原版 Maps「分享路線」`ACTION_SEND` 的真實 `EXTRA_TEXT` 與短網址展開格式 | 手機（S25 Ultra）最新版 Google Maps + YuaNav Mobile | 1. 在原版 Maps 規劃一條含至少 3 個轉彎與 1 個途經點之公開測試路線。<br>2. 點右上三點 →「分享路線」→ 分享至 YuaNav Mobile（或檢視純文字）。<br>3. 記錄 `EXTRA_SUBJECT`、`EXTRA_TEXT` 欄位結構（去敏替換為測試甲／乙／丙路）與 `maps.app.goo.gl` 展開後長網址格式。 | 1. 實機確認現行版本 `EXTRA_TEXT` 是否含靜態編號步驟文字或僅含摘要＋短網址。<br>2. 確認展開 URL 僅含起訖／途經點／`@lat,lng,z`／`data=`，不含 `steps[]` 與幾何。<br>3. 若含步驟，明確標記僅限「靜態行前預覽（非 live）」。 |
| **E2** | 核實方向 A：`NotificationListenerService` 純公開 extras 在零無障礙下的真實欄位覆蓋率（API 29 vs API 37） | Android 10 車機（已更新新版 Maps）＋ Tab S9（Android 17） | 1. 確認系統無障礙設定中 YuaNav 完全關閉／移除，僅開啟通知存取權。<br>2. 啟動原版 Maps 導航，依序觀察：直行、一般轉彎、圓環、緊鄰雙轉彎（觀察有無「接著／Then」）、刻意偏航重算、抵達終點。<br>3. 僅記錄標準公開 extras 鍵值存在與否及去敏樣本。 | 量化零無障礙條件下「第 1 轉彎、第 2 轉彎、剩餘時間／距離、ETA、偏航、抵達」於繁中／英文之真實可得率，並核實 Android 16/17 `ProgressStyle` 是否改變 Maps 通知公開 extras 內容。 |
| **E3** | 核實方向 D：現行最新版原版 Maps 導航中「路線」選單確無公開匯出／分享入口 | Tab S9（Android 17）或手機最新版 Google Maps | 1. 啟動測試路線導航後於停車狀態展開原生「路線／步驟」選單。<br>2. 逐一檢視步驟清單頁與其所有選單按鈕，確認是否存在任何「分享步驟」或「匯出」功能。 | 取得實機檢核紀錄（去敏截圖或操作日誌），最終確認方向 D 為純螢幕 UI 呈現（`BLOCKED`）。 |
| **E4** | 核實 T08-1：Tab S9（Android 17 / One UI）App Pair 記憶 60:40 比例與續送目的地穩定性 | Galaxy Tab S9（Android 17 / One UI） | 1. 先從全螢幕 YuaNav 觸發 `LAUNCH_ADJACENT` 復現「左 YuaNav / 右 Maps 50:50」。<br>2. 手動對調為「左 Maps / 右 YuaNav」並拖曳分隔線至約 60:40，點中線三點 → 星號建立 App Pair 至主畫面。<br>3. 關閉雙 App 後由 App Pair 重開，再由手機送出第二筆測試目的地。 | 確認：(a) App Pair 是否精準還原「左 Maps ~60% / 右 YuaNav ~40%」；(b) 續送第二筆目的地時左側 Maps 是否原地更新路線且維持左右順序與 60:40 比例、零重複 Task。 |

---

## 9. 官方參考來源彙整（全部查閱日期：`2026-12-31`）

1. Google Maps Platform — *Maps URLs Get Started*: `https://developers.google.com/maps/documentation/urls/get-started`（查閱日：`2026-12-31`）
2. Google Maps Platform — *Google Maps Intents for Android*: `https://developers.google.com/maps/documentation/urls/android-intents`（查閱日：`2026-12-31`）
3. Google Maps Platform — *Navigation SDK for Android — Turn-by-Turn Feed*: `https://developers.google.com/maps/documentation/navigation/android-sdk/turn-by-turn`（查閱日：`2026-12-31`）
4. Google Maps Platform — *Navigation SDK for Android — Policies*: `https://developers.google.com/maps/documentation/navigation/android-sdk/policies`（查閱日：`2026-12-31`）
5. Google Maps Platform — *Navigation SDK for Android — Usage and Billing*: `https://developers.google.com/maps/documentation/navigation/android-sdk/billing`（查閱日：`2026-12-31`）
6. Google Maps Platform — *Navigation SDK for Android — Release Notes*: `https://developers.google.com/maps/documentation/navigation/android-sdk/release-notes`（查閱日：`2026-12-31`）
7. Google Maps Platform — *Routes API Overview*: `https://developers.google.com/maps/documentation/routes`（查閱日：`2026-12-31`）
8. Google Maps Platform — *Routes API — Get a Route Token*: `https://developers.google.com/maps/documentation/routes/route_token`（查閱日：`2026-12-31`）
9. Google Maps Platform — *Routes API — Usage and Billing*: `https://developers.google.com/maps/documentation/routes/usage-and-billing`（查閱日：`2026-12-31`）
10. Google Cloud — *Google Maps Platform Terms of Service（含 §3.2.3）*: `https://cloud.google.com/maps-platform/terms`（查閱日：`2026-12-31`）
11. Google Cloud — *Google Maps Platform Service Specific Terms*: `https://cloud.google.com/maps-platform/terms/maps-service-terms`（查閱日：`2026-12-31`）
12. Google — *Google Maps / Google Earth Additional Terms of Service（含 §2）*: `https://www.google.com/help/terms_maps/`（查閱日：`2026-12-31`）
13. Google Maps Help — *Share a map or directions with others*: `https://support.google.com/maps/answer/144361`（查閱日：`2026-12-31`）
14. Google Maps Help — *Use navigation in Google Maps*: `https://support.google.com/maps/answer/3273406`（查閱日：`2026-12-31`）
15. Android Developers — *NotificationListenerService*: `https://developer.android.com/reference/android/service/notification/NotificationListenerService`（查閱日：`2026-12-31`）
16. Android Developers — *Notification.ProgressStyle*: `https://developer.android.com/reference/android/app/Notification.ProgressStyle`（查閱日：`2026-12-31`）
17. Android Developers — *Android for Cars App Library — NavigationManager*: `https://developer.android.com/reference/androidx/car/app/navigation/NavigationManager`（查閱日：`2026-12-31`）
18. Android Developers — *Overview of AppFunctions & AppFunctionManager*: `https://developer.android.com/ai/appfunctions`、`https://developer.android.com/reference/android/app/appfunctions/AppFunctionManager`（查閱日：`2026-12-31`）
19. Android Developers — *Support multi-window mode*: `https://developer.android.com/develop/ui/views/layout/support-multi-window-mode`（查閱日：`2026-12-31`）
20. Android Developers — *Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT*: `https://developer.android.com/reference/android/content/Intent#FLAG_ACTIVITY_LAUNCH_ADJACENT`（查閱日：`2026-12-31`）
21. Android Developers — *ActivityOptions.setLaunchBounds*: `https://developer.android.com/reference/android/app/ActivityOptions#setLaunchBounds(android.graphics.Rect)`（查閱日：`2026-12-31`）
22. Android Developers — *Activity Embedding*: `https://developer.android.com/guide/topics/large-screens/activity-embedding`（查閱日：`2026-12-31`）
23. Android Developers — *Behavior changes: Android 14 / 15 / 16 / 17*: `https://developer.android.com/about/versions/14/behavior-changes-all`、`https://developer.android.com/about/versions/15/behavior-changes-all`、`https://developer.android.com/about/versions/16/behavior-changes-16#adaptive-layouts`、`https://developer.android.com/about/versions/17/behavior-changes-17`（查閱日：`2026-12-31`）
24. Free Software Foundation — *GNU Affero General Public License v3.0 & GPL FAQ*: `https://www.gnu.org/licenses/agpl-3.0.en.html`、`https://www.gnu.org/licenses/gpl-faq.en.html#GPLIncompatibleLibs`（查閱日：`2026-12-31`）
