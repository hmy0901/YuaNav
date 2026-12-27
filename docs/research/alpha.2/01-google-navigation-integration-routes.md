# YuaNav alpha.2 — P0-C 真實 Google Maps 導航／前端整合研究報告

> **查閱日期**：2026-12-27
> **研究原則**：以最新官方文件與實際可執行實驗為證據，嚴格區分「文件推論」與「已實測驗證」；不將單純 Intent 跳轉、模擬路線、靜態截圖、OCR 或通知文字重排宣稱為「YuaNav 內建真實 Google 導航」；絕不未經使用者同意替換成 OpenStreetMap 等替代圖資引擎。

---

## 1. 官方來源清單（2026-12-27 查閱）

| 編號 | 官方來源 | URL | 查閱日期 |
| :--- | :--- | :--- | :--- |
| A2-S1 | Navigation SDK for Android — Customizing UI (`setHeaderEnabled`, `setEtaCardEnabled`, `setTripProgressBarEnabled`, `setRecenterButtonEnabled`, `setSpeedLimitIconEnabled`, `NavigationLayoutDelegate`) | https://developers.google.com/maps/documentation/navigation/android-sdk/ui-customization | 2026-12-27 |
| A2-S2 | Navigation SDK for Android — Turn-by-Turn Feed (`Navigator.registerServiceForNavUpdates`, `NavInfo`, `StepInfo`, `getRemainingSteps`, `getManeuver`) | https://developers.google.com/maps/documentation/navigation/android-sdk/turn-by-turn | 2026-12-27 |
| A2-S3 | Navigation SDK for Android — Policies, Commercial-Only Restriction & Billing (1,000 free destinations/mo, requires Cloud Billing) | https://developers.google.com/maps/documentation/navigation/android-sdk/policies | 2026-12-27 |
| A2-S4 | Google Maps Platform Terms of Service — Prohibition on Building Substitute Turn-by-Turn Navigation with Directions/Routes API + Maps SDK | https://cloud.google.com/maps-platform/terms | 2026-12-27 |
| A2-S5 | Google Maps Platform Service Specific Terms — No Non-Google Maps / No Caching (§3.2.3) | https://cloud.google.com/maps-platform/terms/maps-service-terms | 2026-12-27 |
| A2-S6 | Android 10 (API 29) Multi-Display & VirtualDisplay Security (`ActivityManager.isActivityStartAllowedOnDisplay`, `INTERNAL_SYSTEM_WINDOW`, `ACTIVITY_EMBEDDING`) | https://developer.android.com/guide/topics/large-screens/multi-window-support | 2026-12-27 |
| A2-S7 | GitHub REST API — Downloading Private Release Assets (`Accept: application/octet-stream`, `Authorization: Bearer`) | https://docs.github.com/en/rest/releases/assets | 2026-12-27 |

---

## 2. 候選路線綜合比較矩陣（區分文件推論與實際實驗）

| 路線 | 技術方案 | 狀態標記 | 驗證方式（文件 / 實驗） | 是否真正內建 Google 畫布與進度 | 相鄰路名 / 沿途 POI 過濾上限 | 費用 / 帳單 / 授權條件 | 結論與阻塞原因 |
| :--- | :--- | :---: | :--- | :---: | :--- | :--- | :--- |
| **R1-A** | **Google Navigation SDK for Android (v7.x)**：左側 65% 官方 `NavigationView`（關閉預設 Header/ETA Card，保留 Google 署名），右側 35% 由 `NavInfo` + `StepInfo` 驅動 YuaNav 大字面板 | **BLOCKED (商業授權／帳單／AGPL)** / **PROTOTYPE VERIFIED (契約映射)** | 文件 A2-S1~S3 確認 API 能力；本版已完成純 Kotlin 契約與 `NavInfo` 映射原型及單元測試（預設停用） | **是**（若取得合法商業授權與 Key，即可於 YuaNav 前景完成真實 Google 畫布 + 自訂右側大字面板） | **僅部分客製**：僅能透過 Cloud-based Maps Styling 全域開關道路／POI 類別密度，**無法**依導航路段拓撲動態隱藏相隔 2–3 條街的個別路名 | **需商業應用資格**（Policies 明確限 Commercial applications only）、**需綁定信用卡帳單 + API Key**（雖含每月 1,000 目的地免費額度）、**專有 AAR 與 AGPL-3.0-only 衝突**（須授權例外） | **技術上最接近需求，但受商業授權、信用卡帳單與專有授權阻塞**；不擅自開通帳單或內嵌專有二進位檔，已備妥契約原型待使用者決策 |
| **R1-B** | **Google Maps SDK for Android + Routes API v2** 自組即時 Turn-by-Turn 導航 | **BLOCKED (ToS 禁止)** | 文件 A2-S4 查核確認 | 理論可畫折線，但**條款明文禁止** | 同 R1-A（僅全域類別樣式） | 需帳單 + API Key；**ToS 明文禁止**將 Directions/Routes API + Geolocation + Maps SDK 組合為近似 Google Maps App 之即時逐向導航服務 | **法務硬性阻塞**，絕不規避條款實作 |
| **R2-A** | **公開 Map Tiles API (2D) / Maps Embed API** | **BLOCKED** | 文件 A2-S5 + alpha.1 查核 | 否（2D Tiles 為 PNG 光柵、Embed 為 WebView iframe 無轉彎資料） | 無法拓撲過濾；禁止快取；禁止以 WebView 包裝冒充原生導航 | 需 API Key + 帳單 | 不符合原生導航與授權限制 |
| **R2-B** | **Map Tiles API for Automotive（原始向量磚）** | **BLOCKED (企業車廠合約)** | 文件查核 | 理論可達成完全自繪 | **完整支援**（可餵入 YuaNav `route-filter` 與 `map-renderer`） | 僅限車廠／企業銷售簽約，個人開發者無法申請 | 無法免費或個人取得授權 |
| **R3-A** | **原版 Google Maps 官方 Intent 移交**（`google.navigation:` / Maps URLs） | **VERIFIED** | 單元測試 + 使用者於 **Tab S9 實機確認可跳轉導航** | **否**（跳轉原版 Google Maps App，非 YuaNav 內建導航） | 無（完全由原版 Maps 渲染） | **免費、免 API Key、免帳單、合規** | 保留作為穩定免費手動備援，**不宣稱**為內建導航 |
| **R3-B** | **Google Maps 輔助模式**（使用者顯式授權 `NotificationListenerService` + 原版 Google Maps 背景／分割畫面） | **PARTIAL (僅輔助模式)** | 單元測試（含繁中／英文匿名化多語系 fixtures、過期清除、缺漏欄位強制未知）+ Android 10/17 介面實作；**實機行駛待驗收** | **否**（無 Google 地圖畫布嵌入；為外部輔助面板，正式命名為**「Google Maps 輔助模式」**） | 無底圖過濾；僅能擷取通知暴露的有限文字（下一步路名、距離、大致剩餘時間）；**無法取得下下個轉彎、車道拓撲或穩定方向箭頭** | **免費、免 API Key、免 Root、免改 APK**；需使用者手動開啟通知存取權；格式脆弱可能隨 Maps 更新改變 | 作為合規免費輔助備案（支援 Tab S9 / 車機分割畫面並排原版 Maps），**絕不冒充** YuaNav 內建真實導航 |
| **R3-C** | **隱藏原版 Google Maps + VirtualDisplay / MediaProjection / OCR** | **BLOCKED / REJECTED** | 文件 A2-S6 確認 Android 10 安全模型 | 否（畫面像素非結構化資料） | 無法抹除原圖雜亂路名重繪 | Android 10 起禁止非系統 App 將第三方 Activity 啟動至私有 VirtualDisplay；螢幕擷取不可隱藏原 App 且屬像素層非原生自繪 | 明確排除，不實作畫面劫持或 OCR 冒充自繪 |

---

## 3. Navigation SDK (`R1-A`) 真實欄位能力對照表（依官方文件 A2-S1 / A2-S2）

| YuaNav 右側面板需求欄位 | Navigation SDK `NavInfo` / `StepInfo` 官方對應欄位 | 可取得狀態 | 說明 |
| :--- | :--- | :---: | :--- |
| 目前行駛道路 | `navInfo.currentStep.roadName`（或路段查詢） | **可取得（視圖資）** | 若路段無名須顯示「未知」 |
| 下一個轉彎箭頭 | `currentStep.maneuver` + `currentStep.maneuverBitmap` | **可取得** | 對應 YuaNav `ManeuverType` 並保留官方圖示選項 |
| 下一個轉彎距離／路名 | `navInfo.distanceToCurrentStepMeters`、`currentStep.roadName` | **可取得** | 隨 GPS 即時更新 |
| 下下個轉彎（含距離基準） | `navInfo.remainingSteps[0]`（`roadName`, `maneuver`, `distanceFromPrevStepMeters`） | **可取得（距離基準為 `FROM_NEXT_TURN`）** | 若為最後一步（無下下轉彎）則隱藏，不推測 |
| 剩餘時間／距離／ETA | `navInfo.timeToFinalDestinationSeconds`、`distanceToFinalDestinationMeters` | **可取得** | 即時含路況重算 |
| Google 地圖畫布客製 | `setHeaderEnabled(false)`、`setEtaCardEnabled(false)` + Cloud Maps Styling | **部分客製** | 可保留左側 Google 地圖畫布 + 右側 YuaNav 自製大字面板，但**無法逐條街做 1-hop 拓撲隱藏** |

---

## 4. 誠實結論與待使用者決策選項

截至 2026-12-27，**「零付費、免 API Key、免信用卡、免商業合約、且嚴格合規地於 YuaNav 前景內建真實 Google Maps 導航」仍無任何官方合法通道（BLOCKED）**。alpha.2 依指令不虛報完成、不擅自改用 OSM，先完整解決 P0-A（永久安全配對與自動重連）、P0-B（分享後自動傳送）、強化 R3-B「Google Maps 輔助模式」與 R1-A 契約原型，並提出以下決策供使用者選擇：

1. **決策選項 A（維持零付費純 Google 合規）**：使用 alpha.2 完成的「手機分享自動傳送 → 車機安全解析 → 一鍵跳轉原版 Google Maps 導航／分割畫面搭配 YuaNav Google Maps 輔助模式」。
2. **決策選項 B（啟用 R1-A Google Navigation SDK 原型）**：若使用者具備合規商業資格、願自行於 Google Cloud 開通帳單與 Navigation SDK API Key，並以著作權人身分同意於 `AGPL-3.0-only` 加入專有 Google SDK 連結例外（Section 7），即可將本版已驗證的 `GoogleNavigationSdkAdapter` 契約接上正式 `NavigationView`（達成左側 Google 畫布 + 右側 YuaNav 完整大字面板，但無逐街拓撲隱藏）。
3. **決策選項 C（使用者顯式授權替代開放圖資）**：若使用者明確同意於未來版本**新增可選**的開放向量圖資後端（例如 OSM 向量磚 + 開源路由），YuaNav 已完備的 `RouteAwareMapFilter` 與 `YuaNavMapView` 即可直接執行真實路網的 1-hop 相鄰路名與高架/平面拓撲過濾自繪；但在使用者明示同意前，本專案絕不擅自引入替代引擎。
