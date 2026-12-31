# YuaNav `v0.1.0-alpha.8`｜01. 公開 Google Maps 路線資料介面研究（T02）

> 彙整自：[task-a-public-route-data-neon.md](agents/task-a-public-route-data-neon.md)（`antigravity/gemini-4-neon`, `xhigh`）與 [task-b-notifications-and-core-codex.md](agents/task-b-notifications-and-core-codex.md)（`codex/gpt-6.2-sol`, `xhigh`）。
> 基準 commit：`d52e49d`｜查閱日期：`2026-12-31`｜政策前提：**完全禁止使用 `AccessibilityService` 讀取 Maps**。

## 總結判定

| 目標能力 | 判定 | 摘要 |
| :--- | :---: | :--- |
| 取得原版 Maps 正在執行之完整 `active route`（逐向步驟清單＋`routeRevision`＋即時進度） | **`BLOCKED`** | 零無障礙、零付費、零私有介面前提下，Google 與 Android 無任何公開介面可讀取原版 Maps 執行中路線。 |
| 傳目的地／起訖點／途經點（單向） | **`PASS` / `PARTIAL`** | `google.navigation:` 與 Universal Maps URLs 可免費單向啟動（無回傳結果）。 |
| 即時取得原版 Maps 導航文字（唯一合法公開來源） | **`PARTIAL`** | 僅使用者授權之 `NotificationListenerService` 標準公開 extras；通常為第 1 轉彎、距離、ETA，偶見顯式「接著／Then」第 2 轉彎。 |
| 原版 Maps「分享路線」`ACTION_SEND` | **`BLOCKED`（live）** | 短網址展開後 `/maps/dir/...` 僅含起訖／途經點／視角中心（`@lat,lng,z` 禁當目的地）／未文件化 `data=`（禁逆向），不含步驟與幾何。即使 `EXTRA_TEXT` 附編號文字，亦僅屬**靜態行前預覽**。 |
| 官方 Navigation SDK for Android / Routes API v2 | **`BLOCKED`** | 兩者皆**無法掛載**消費版 Maps App 工作階段；Navigation SDK 限商業應用、需帳單與 API Key、專有 AAR 與 `AGPL-3.0-only` 衝突；Routes API `routeToken` 僅支援 Navigation SDK 且受 GMP ToS §3.2.3 限制。 |
| 原版 Maps 導航中「路線」選單步驟清單 | **`BLOCKED`** | 純螢幕 UI 呈現（例：「朝測試甲路前進 170m」「向右轉進入測試乙路 120m」「向左轉進入測試丙路 950m」），無公開匯出、Intent、ContentProvider、AppFunctions 或 Callback API。 |

## 四方向實證對照表

| 來源 | 官方 URL（查閱日：`2026-12-31`） | API 29 / API 37 | 權限／費用 | 能否取得 active route | 可取得欄位 | 留存／顯示合規 | 狀態／阻塞 |
| :--- | :--- | :--- | :--- | :---: | :--- | :--- | :---: |
| Google Maps URLs / Intents | https://developers.google.com/maps/documentation/urls/get-started<br>https://developers.google.com/maps/documentation/urls/android-intents | 皆支援（API 30+ 需 `<queries>`，API 34+ 注意 BAL） | 免費、免 Key | 否 | 僅傳入參數，回傳欄位＝無 | 100% 合規 | `PASS`（移交）／`BLOCKED`（讀路線） |
| `NotificationListenerService`（標準公開 extras） | https://developer.android.com/reference/android/service/notification/NotificationListenerService<br>https://developer.android.com/reference/android/app/Notification.ProgressStyle | 皆支援（API 35 敏感內容保護；API 36–37 `ProgressStyle` 無步驟列表契約） | 通知存取授權、免費 | 部分（無 `routeRevision`） | 第 1 轉彎、偶見第 2 轉彎、距離、剩餘時間／距離、ETA、偏航／抵達字樣 | 僅限 `com.google.android.apps.maps`、禁跨套件 `RemoteViews.apply()`、禁持久化行程 | `PARTIAL`（待實機 E2 診斷） |
| `CarAppService` / `NavigationManager` | https://developer.android.com/reference/androidx/car/app/navigation/NavigationManager | 皆支援但方向相反 | AA Host | 否 | 僅供導航 App 推送至 Host | 不適用讀取 Maps | `BLOCKED` |
| `AppFunctions` / `ContentProvider` | https://developer.android.com/ai/appfunctions<br>https://developer.android.com/reference/android/app/appfunctions/AppFunctionManager | API 29 無 AppFunctions；API 37 需 `EXECUTE_APP_FUNCTIONS` | 系統特權 | 否 | 無公開欄位 | 嚴禁存取私有元件 | `BLOCKED` |
| 路線分享 `ACTION_SEND` + `maps.app.goo.gl` | https://support.google.com/maps/answer/144361 | 皆支援 | `INTERNET`、免費 | 否（僅靜態預覽） | 起訖／途經點／模式／`!3d!4d`；不含步驟或折線 | 保留 HTTPS 白名單／SSRF／5 hop；禁冒充 live | `BLOCKED`（live） |
| Navigation SDK for Android | https://developers.google.com/maps/documentation/navigation/android-sdk/turn-by-turn<br>https://developers.google.com/maps/documentation/navigation/android-sdk/policies | `minSdk=24`；v8.0.0 `targetSdk=37` | 商業資格、帳單、API Key | 否（僅自有 `Navigator`） | `NavInfo`/`StepInfo`（無法接消費版 Maps） | 專有 AAR 與 `AGPL-3.0-only` 衝突 | `BLOCKED` |
| Routes API v2 (`computeRoutes`) | https://developers.google.com/maps/documentation/routes<br>https://developers.google.com/maps/documentation/routes/route_token<br>https://cloud.google.com/maps-platform/terms | 皆支援 REST | 帳單、API Key | 否（無狀態雲端規劃） | 獨立計算之步驟／polyline（`routeToken` 不支援 Maps App） | ToS §3.2.3 禁快取／非 Google 地圖展示／自組替代導航 | `BLOCKED` |
| 原生「路線」選單 | https://support.google.com/maps/answer/3273406<br>https://www.google.com/help/terms_maps/ | 僅 UI 呈現 | 無公開介面 | 否 | 對第三方公開欄位＝零 | 禁無障礙刮取與逆向 | `BLOCKED` |

## 最小實機驗證實驗（停車操作、匿名路線）

- **E1**：在手機最新版 Google Maps 規劃匿名測試路線，點「分享路線」檢視 `EXTRA_TEXT` 與短網址展開結果（確認現行版本是否含靜態編號步驟）。
- **E2**：在 Android 10 與 Tab S9（Android 17）只開通知存取（無障礙完全不存在），以 `alpha.8` 內建「本機匿名通知診斷」匯出 JSON，量化首步／`Then`／ETA／偏航／抵達可得率。
- **E3**：確認最新版 Maps 導航中「路線」選單確無匯出／分享步驟按鈕。
- **E4**：Tab S9 One UI 建立「左 Maps 60% / 右 YuaNav 40%」App Pair 並測試續送第二筆目的地。
