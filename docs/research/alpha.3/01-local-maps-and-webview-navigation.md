# YuaNav `v0.1.0-alpha.3` 研究報告：本地 Google Maps 嵌入（A1–A5）、網頁版 WebView 導航（B1–B5）與字體放大實測

> **查閱與實測日期**：2026-12-27
> **研究原則**：嚴格區分「官方文件推論」、「非特權自有 Activity 探針」、「Android 10 (API 29) 實機模擬器實測」與「待實體裝置（S25 Ultra + Tab S9 / 實體 Android 10 車機）實測」。不以特權 API、修改 APK、隱藏反射、系統簽章或假資料冒充成功；本輪暫緩原始圖資逆向與路名過濾，全力評估真實導航內嵌與字體放大可行性。

---

## 1. 官方參考來源（查閱日期：2026-12-27）

1. Android Developers — Multi-display & `ActivityManager.isActivityStartAllowedOnDisplay()` (Android 10 / API 29+): `https://developer.android.com/guide/topics/large-screens/multi-window-support`、`https://developer.android.com/reference/android/app/ActivityManager#isActivityStartAllowedOnDisplay`
2. Android Developers — Jetpack WindowManager Cross-App Activity Embedding (`android:allowUntrustedActivityEmbedding`、`android:knownActivityEmbeddingCerts`、`PROPERTY_ACTIVITY_EMBEDDING_ALLOW_SYSTEM_OVERRIDE`): `https://developer.android.com/guide/topics/large-screens/activity-embedding`
3. AOSP / Android SystemApi — `TaskView` / `ActivityView` (`MANAGE_ACTIVITY_TASKS` privileged permission): `https://cs.android.com/` (`ActivityTaskManagerService`)
4. Google Maps Platform — Maps URLs (`dir_action=navigate` 條件與行動 WebView 限制): `https://developers.google.com/maps/documentation/urls/get-started`
5. Google Maps Platform — Maps Embed API (`/v1/directions`、帳單／API Key 需求、無逐向導航): `https://developers.google.com/maps/documentation/embed/get-started`
6. Android Developers — Per-app Language Preferences (`AppCompatDelegate.setApplicationLocales` + `AppLocalesMetadataHolderService` `autoStoreLocales` for API 29–32): `https://developer.android.com/guide/topics/resources/app-languages`
7. Android Developers — `WebView` & `WebSettings.setTextZoom()` vs WebGL `<canvas>` 渲染管線行為。

---

## 2. 完整能力與合規矩陣（A1–A5 本地原版 Maps；B1–B5 網頁版 WebView）

| 路線 | 機制 | Android 10 (API 29) 無特權 | Android 13–17 無特權 | 成本 / 金鑰 | 單 App 真實內嵌 | 真實 GPS 逐向導航 | 字體放大能力 | 狀態標記 | 證據與阻塞原因 |
| :---: | :--- | :---: | :---: | :---: | :---: | :---: | :--- | :---: | :--- |
| **A1** | Jetpack Activity Embedding / `ActivityView` / `TaskView` | 不支援（跨應用需 API 33+；`TaskView` 屬 `@SystemApi`） | 須目標 App 明確宣告 `allowUntrustedActivityEmbedding` 或簽章白名單 | 免費 | **否** | — | — | **BLOCKED** | 官方文件確認：`TaskView` 需 `MANAGE_ACTIVITY_TASKS` 系統特權；Google Maps 未對未信任第三方開放 `allowUntrustedActivityEmbedding`。 |
| **A2** | `VirtualDisplay` + `ActivityOptions.setLaunchDisplayId()` | **跨 UID 被系統拒絕**（僅允許自身 Activity） | 同左 | 免費 | **否**（無法啟動他廠 App） | — | 無法套用於 Google Maps | **BLOCKED** | **Android 10 實機模擬器實測證實**（見第 3 節 `logcat`）：非特權 `VirtualDisplay (displayId=1)` 上 `ownActivityAllowed=true`，但跨 UID 外部 Activity 回傳 `isActivityStartAllowedOnDisplay => false`。 |
| **A3** | 系統多視窗／分割畫面（`FLAG_ACTIVITY_LAUNCH_ADJACENT`） | 支援（視車機 ROM 多視窗開關） | 支援（Tab S9 原生多視窗流暢） | 免費 / 免金鑰 | **否**（屬**同畫面導航輔助**） | **是**（由原版 Google Maps 執行） | YuaNav 右側面板可調 100/125/150%；原版 Maps 依容器寬度／系統顯示縮放 | **VERIFIED**（程式碼與 Intent 就緒）／**PARTIAL**（Tab S9 與車機多視窗待實機確認） | 已實作 `LocalMapsEmbeddingProbe.buildSplitScreenGoogleMapsIntent()` 與一鍵「並排啟動原版 Google Maps」。 |
| **A4** | 前景原版 Maps + 合法大字懸浮輔助卡片（`SYSTEM_ALERT_WINDOW` + `NotificationListenerService`） | 支援（使用者手動授與兩項公開權限） | 支援 | 免費 / 免金鑰 | **否**（屬**同畫面導航輔助**） | **是**（原版 Maps 執行；卡片讀公開通知） | YuaNav 懸浮卡片可獨立調 **100/125/150%**；絕不遮蔽 Google 署名與按鈕 | **VERIFIED**（實作與 45 秒過期清除通過）／**PARTIAL**（實機 Maps 導航通知待驗收） | 已實作 `LargeFontNavigationOverlayService`，僅顯示公開通知提供之距離／下一步／ETA，逾時 45 秒自動清除不捏造。 |
| **A5** | `MediaProjection` 畫面擷取 | 全螢幕擷取（含遞迴風險，無法背景專擷取隱藏 Maps） | 單 App 擷取始於 Android 14，仍不可冒充嵌入 | 免費 | **否** | — | 僅畫面裁切放大（不符安全與署名規範） | **BLOCKED**（不採納作為嵌入方案） | Android 10 `MediaProjection` 擷取整個顯示器，不可偽裝為 Activity 內嵌或結構化重繪。 |
| **B1** | 隔離 WebView 載入官方行動版 Google Maps | **未更新之 Android 10 WebView (Chromium 74) 相容性阻塞**；需更新 WebView | 可載入互動地圖與路線預覽 | 免費 / 免金鑰 | 僅**地圖／路線預覽** | **否**（點擊開始導航會試圖以 `intent://` 跳轉原版 Maps App） | `textZoom`（100/125/150%）僅放大 HTML DOM 介面，**不影響 WebGL 道路標籤** | **PARTIAL**（現代 WebView 僅作預覽）／**BLOCKED**（逐向導航與舊版 Android 10 Chromium 74） | **Android 10 實測證實**（見第 3 節）：AOSP API 29 內建 `com.android.webview 74.0.3729.185` 載入 `maps.lite` 拋出 `Uncaught Error: R` 並嘗試跳轉 `support.google.com`（遭安全白名單攔截）。 |
| **B2** | 隔離 WebView 切換官方桌面寬螢幕版面 | 同 B1（依賴現代 Chromium WebView） | 橫向視野較寬，仍僅為路線預覽與步驟清單 | 免費 / 免金鑰 | 僅**地圖／路線預覽** | **否**（網頁無原生 GPS 語音逐向導航引擎） | HTML 步驟文字隨 `textZoom` 放大；WebGL 圖面路名不隨 `textZoom` 放大 | **PARTIAL**（僅選用預覽模式） | 已內建安全版面切換按鈕，不偽造認證或繞過限制。 |
| **B3** | 公開 Maps URLs (`dir_action=navigate&hl=...`) | 傳入 WebView 退回路線預覽或觸發外部 App 跳轉 | 同左 | 免費 / 免金鑰 | 否 | **否**（官方文件明示 WebView 不支援原生逐向導航） | 同 B1/B2 | **VERIFIED**（官方行為確認為預覽／跳轉） | 已由 `GoogleMapsWebSecurityPolicy.buildDirectionsUrl()` 實作並測試，並於 `shouldOverrideUrlLoading` 偵測 `intent://` / `google.navigation:` 明確提示使用者。 |
| **B4** | Google Maps Embed API (`/v1/directions`) | 需現代 WebView | 可顯示靜態互動路線圖 | **免費但強制綁定 Cloud 帳單與信用卡 + API Key** | 僅路線圖 | **否**（官方明示無即時 GPS 逐向導航、無語音、無偏航重算） | 受限於 iframe | **BLOCKED**（強制帳單／API Key 且無真實導航） | 不自動申請帳單，不採納作為導航引擎。 |
| **B5** | R1-A Google Navigation SDK（沿用 alpha.2 研究） | 支援 | 支援 | **商業授權 + 帳單 + 專有 AAR 與 AGPL 衝突** | 是（Google 畫布） | 是 | 僅分類樣式與原生卡片 | **BLOCKED**（待使用者授權／商業決策） | 維持 alpha.2 停用契約原型，未重複耗費本輪時間。 |

---

## 3. Android 10 (API 29) 實機模擬器實測紀錄（原始證據）

### 3.1 P0-A 非特權 `VirtualDisplay` 跨 UID 實測（A2）
執行指令：`adb shell am start -W -a com.yuanav.headunit.RUN_EMBEDDING_PROBE -n com.yuanav.headunit/.HeadunitMainActivity`
原始 `logcat` 輸出：
```text
12-27 14:09:37.698  3852  3852 I YuaNavHeadunit: EMBEDDING_PROBE_REPORT: sdk=29, mapsInstalled=false, mapsVersion=null, a1Supported=false, a2VdCreated=true, a2OwnAllowed=true, a2ExternalAllowed=false, a2Detail=isActivityStartAllowedOnDisplay(displayId=1, target=com.android.settings (cross-UID fallback)) => false (ownActivityAllowed=true)
```
**實測結論**：
- 非特權 APK 可建立 `VirtualDisplay`（`displayId=1`）並獲准啟動 YuaNav 自己的 Activity（`ownActivityAllowed=true`）— 此結果**絕不**冒充可嵌入 Google Maps。
- Android 10 系統核心對跨 UID 第三方 Activity 明確回傳 **`false`**，證實無系統特權無法透過 `VirtualDisplay` 內嵌原版 Google Maps。

### 3.2 P0-B 隔離 WebView 實測（Android 10 `com.android.webview 74.0.3729.185`）
測試 URL：`https://www.google.com/maps/dir/?api=1&destination=Taipei+101&travelmode=driving&dir_action=navigate&hl=zh-TW`
原始環境與 `logcat` 輸出：
```text
Current WebView package (name, version): (com.android.webview, 74.0.3729.185)
12-27 14:19:11.454  4027  4027 I chromium: [INFO:CONSOLE(301)] "Uncaught Error: R", source: /maps/_/js/k=maps.lite.zh_TW.O3Doh6Ju88U.es5.O/m=bootstrap,app/...
Blocked untrusted navigation (support.google.com)
```
**實測結論與效能影響**：
- 未更新 WebView 的 Android 10 副廠車機（Chromium 74）執行新版 Google Maps 網頁版會觸發 `maps.lite` 腳本例外並嘗試導向 `support.google.com` 提示升級瀏覽器；YuaNav 安全白名單正確攔截且絕不悄悄切換假導航。
- 記憶體實測：車機待機未開啟 WebView 時 **TOTAL PSS `50.2 MB`（`WebViews: 0`）**；開啟隔離 WebView 後升至 **`103.9 MB`（`WebViews: 1`，淨增約 53.7 MB）**，證實隔離懶加載設計可保護待機與輔助模式記憶體不膨脹。

---

## 4. 三層字體放大實測與邊界說明（P0-C）

| 字體層級 | 可控性 | alpha.3 實作與實測結果 |
| :--- | :---: | :--- |
| **1. YuaNav 原生介面與車機導航面板／懸浮卡片** | **100% 完整可控** | 獨立支援 **標準 100% / 大 125% / 特大 150%** 三級，支援即時切換與持久化；Android 10 實機模擬器（繁中／英文）確認 150% 特大字與長道路名（雙行省略防裁切）與三欄指標（單行防換行）均清楚無遮擋。 |
| **2. Google Maps 網頁版 HTML 介面（按鈕／路線步驟清單）** | **受控（僅限 HTML DOM）** | 獨立提供 WebView `textZoom` **100% / 125% / 150%** 設定，並在設定頁與網頁橫幅誠實標示僅放大 HTML UI。 |
| **3. Google Maps 地圖圖面路名與商家標籤（WebGL `<canvas>` / 原版 Maps App）** | **無法由第三方非特權 App 獨立放大** | WebGL 貼圖／SDF 字體不受 `WebSettings.setTextZoom()` 影響；原版 Maps 本地 App 亦不受 YuaNav 的 `fontScale` 影響（不可擅改整台車機系統 DPI）。UI 已明確誠實說明作用範圍，不以假滑桿欺騙使用者。 |

---

## 5. 本版實際前後對照截圖索引（`docs/research/alpha.3/screenshots/`）

- 重製前基準（alpha.2）：`before_alpha2_mobile_home.png`
- 手機端重製後（alpha.3）：`after_alpha3_mobile_home.png`、`after_alpha3_mobile_share.png`、`after_alpha3_mobile_settings.png`
- 車機端重製後（alpha.3，英文淺色 / 繁中獨立切換深色夜間 / 150% 特大字 / 輔助模式 / 網頁預覽實測）：
  - `after_alpha3_headunit_idle_en_1280x720.png`
  - `after_alpha3_headunit_idle_zhTW_dark_1280x720.png`
  - `after_alpha3_headunit_companion_1280x720.png`
  - `after_alpha3_headunit_simulation_1280x720.png`
  - `after_alpha3_headunit_sim_zhTW_dark_150pct_1280x720.png`
  - `after_alpha3_headunit_settings_1280x720.png`
  - `after_alpha3_webview_zoom100_1280x720.png`、`after_alpha3_webview_zoom150_1280x720.png`
