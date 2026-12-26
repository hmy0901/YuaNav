# Google Maps Platform 技術與授權矩陣（P0 研究報告）

> **查閱日期**：2026-12-26（系統與線上官方文件驗證日）
> **研究原則**：以官方文件與公開黑箱觀察為依據，不預設私有介面可用，不規避計費或授權條款，不將替代圖資（如 OpenStreetMap）偽裝為 Google Maps 整合。

---

## 1. 官方來源清單

| 編號 | 官方文件 | 參考 URL | 查閱日期 |
| :--- | :--- | :--- | :--- |
| S1 | Google Maps Platform Terms of Service（含 §3.2.3） | https://cloud.google.com/maps-platform/terms | 2026-12-26 |
| S2 | Google Maps Platform Service Specific Terms | https://cloud.google.com/maps-platform/terms/maps-service-terms | 2026-12-26 |
| S3 | Google Maps / Google Earth Additional Terms of Service（含 §2 Prohibited Conduct） | https://www.google.com/help/terms_maps/ | 2026-12-26 |
| S4 | Navigation SDK for Android（Overview / Setup / Pricing / Policies / TurnByTurn） | https://developers.google.com/maps/documentation/navigation/android-sdk | 2026-12-26 |
| S5 | Maps SDK for Android（含 Cloud-based Maps Styling） | https://developers.google.com/maps/documentation/android-sdk | 2026-12-26 |
| S6 | Routes API（Compute Routes / Pricing / FieldMask） | https://developers.google.com/maps/documentation/routes | 2026-12-26 |
| S7 | Places API (New)（Pricing / FieldMask / Caching） | https://developers.google.com/maps/documentation/places/web-service | 2026-12-26 |
| S8 | Map Tiles API（2D Tiles / Photorealistic 3D / Automotive Vector） | https://developers.google.com/maps/documentation/tile | 2026-12-26 |
| S9 | Maps URLs & Android Intents（`google.navigation:` / `geo:` / Universal URLs） | https://developers.google.com/maps/documentation/urls/get-started | 2026-12-26 |
| S10 | Android 17 (API 37) Behavior Changes & `ACCESS_LOCAL_NETWORK` | https://developer.android.com/about/versions/17 | 2026-12-26 |

---

## 2. 官方介面能力、Android 10 相容性、授權與計費矩陣

| 官方方案 | 提供資料粒度 | Android 10 (API 29) 相容性 | 帳單 / API Key / 授權門檻 | 免費額度 | 客製化與重繪上限 | 關鍵限制（ToS §3.2.3 / 混用） |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Navigation SDK for Android** (v7.x) | 完整 Google Turn-by-Turn 導航、即時路況、語音、`TurnByTurn` 結構化 `NavInfo` | **相容**（`minSdk = 24`，但需 Google Play Services + ≥2GB RAM + OpenGL ES 2.0） | **必須**綁定帳單帳號 + 專屬專案授權；**僅限商業應用**（Commercial only） | 每月每 SKU 約 1,000 次免費目的地事件（Navigation Request SKU） | 可調整 viewport、疊加自訂 UI、讀取 `NavInfo` 顯示即時面板；**不可取得底層原始道路拓撲向量進行完全自繪**；不可與 Maps SDK 共存 | 禁止大型/重型車輛路由（除非企業合約）；禁止擷取/快取道路名稱與速限供會話外使用；強制保留 Google Maps Logo 與署名；專有二進位 SDK 與 AGPL-3.0-only 直接連結衝突 |
| **Maps SDK for Android** | Google 官方地圖檢視（向雲端取樣渲染）、標記、多邊形、雲端樣式 | **相容**（需 Google Play Services） | **必須** API Key + 綁定帳單帳號 | 依各 SKU 每月免費門檻（2025 起改為按 SKU 免費額度，取代舊 $200 通用抵免） | Cloud-based Maps Styling 可依**類別**開關道路標籤與 POI 密度，但**無法依當前導航路線拓撲動態隱藏「相隔 2–3 條街」的個別路段標籤** | 不可移除或裁切 Google Logo 與版權署名；無內建 Turn-by-Turn 導航；專有 SDK |
| **Routes API (v2)** | 路線折線（encoded polyline）、步驟指令、距離、ETA、即時路況速度區間 | **相容**（純 HTTPS REST，無需 Play Services） | **必須** API Key + 綁定帳單帳號（依 Essentials / Pro / Enterprise 計費） | 每 SKU 每月有限免費呼叫額度 | 僅回傳路線折線與轉彎步驟；**不包含周圍相鄰街道的完整道路拓撲圖（Road Graph）與高架/平面交叉拓撲** | **ToS §3.2.3**：禁止爬蟲、禁止永久快取（僅 `place_id` 與極窄例外）、**禁止將 Google Routes 結果繪製於非 Google 地圖上（No Use With Non-Google Maps）**；禁止搭配未授權 TTS 濫用 |
| **Places API (New)** | 商家名稱、座標、`place_id`、分類、評分、營業時間（依 `FieldMask`） | **相容**（純 HTTPS REST） | **必須** API Key + 綁定帳單帳號 | 依 Essentials / Pro / Enterprise SKU 每月有限免費門檻 | 僅單點/附近查詢，非完整街道拓撲 | **ToS §3.2.3**：**禁止在非 Google 地圖上顯示 Places 結果**；僅 `place_id` 可長期快取，商家名稱/地址/評分不得建立自建資料庫 |
| **Map Tiles API（公開 2D）** | 預先算繪之 **2D 光柵圖片磚（PNG）**（含道路、標籤、建築已烘培進影像） | **相容**（HTTPS） | **必須** API Key + 綁定帳單帳號 | 有限免費額度 | **極低**：圖磚已是像素（raster PNG），無法拆出結構化道路幾何或動態過濾個別路名與商家標籤 | 禁止離線批次快取/再託管；不可當作原始向量資料使用 |
| **Map Tiles API for Automotive（向量）** | 原始向量幾何圖磚與即時交通串流 | 視車廠整合規格 | **企業/車廠專屬合作合約（Partner-Gated Enterprise）**，不開放個人或一般開發者自助開通 | 無公開免費層 | 理論上最接近自訂向量渲染需求 | 需與 Google Maps Platform 企業銷售簽訂專屬車用合約，個人開源專案無法取得授權 |
| **Maps URLs / Android Intents**（`google.navigation:`、`geo:`、`https://www.google.com/maps/dir/?api=1`） | 單向啟動參數（目的地座標/名稱/路線），無回傳結構化導航資料 | **相容**（需原版 Google Maps App 或瀏覽器） | **無需 API Key、無需信用卡、無需付費** | 完全免費 | 無自訂渲染能力；交由原版 Google Maps App 前景接手 | 完全合規；但僅為啟動原版 App（備案），不等於獨立第三方自繪客戶端 |

---

## 3. 核心授權阻塞結論（誠實評估）

根據 2026-12-26 查閱之官方文件（S1–S8），**「在不付費、不開通帳單、不簽訂車廠企業合約、且嚴格遵守 Google 授權條款的前提下，直接取得 Google Maps 渲染前原始結構化道路拓撲、路名、沿途商家與即時導航步驟，並由 YuaNav 完全自行向量重繪」目前在法律與技術介面層面屬於【已確認阻塞（BLOCKED）】**：

1. **無公開免費的原始向量道路拓撲介面**：公開 Map Tiles API 僅提供已光柵化的 PNG 影像磚；原始向量圖磚僅限 *Map Tiles API for Automotive* 企業車廠合約。
2. **ToS §3.2.3 禁止脫離 Google 地圖重繪與混用**：即使使用者自備付費 Google Cloud API Key 呼叫 Routes API / Places API，Google Maps Platform Terms of Service 與 Service Specific Terms 明確禁止將 Google 路線或商家資料疊加或重繪於非 Google 地圖畫布上（No Use of Content Without a Google Map / No Use With Non-Google Maps），且禁止建立獨立地圖快取庫。
3. **Navigation SDK 的雙重門檻**：即使取得商業應用授權與帳單，Navigation SDK 仍須由其官方元件渲染地圖且受限於專有 SDK 授權（且不可直接靜態連結進未設例外條款的 AGPL-3.0-only 發行物），仍無法讓 YuaNav 以自製向量引擎對 Google 道路網格執行逐路段拓撲過濾。
4. **消費版 Google Maps App 條款**：Google Maps Additional Terms of Service §2 明確禁止未授權逆向工程、修改、重新打包、自動化擷取與建立衍生資料集。

因此，YuaNav **絕不**擅自將 OpenStreetMap 冒充 Google Maps，也**絕不**繞過驗證或呼叫未授權私有端點；專案採取 **可插拔後端邊界架構（見 ADR-001）**：
- 完整交付不依賴 Google 私有介面的核心基礎設施：**手機原生分享接收 -> BLE GATT 加密傳輸（含 LAN 備援） -> 車機安全連結解析 -> 拓撲感知路線過濾器（`route-filter`） -> 原生硬體加速向量渲染與 65/35 車機導航 UI**。
- 嚴格隔離的 **「模擬導航」PoC 提供者**（永久顯示「模擬導航」標示，完整驗證高架/平面拓撲過濾與原生渲染效能）。
- 合法合規的 Google 互通適配層：**官方原版 Google Maps Intent 移交備案**（零費用/零 API Key）、**可選 Notification Companion 實驗性備案**（清楚標示限制與缺漏欄位顯示「未知」），以及**可選 BYO-API-Key Routes API 介面骨架**（預設停用，啟動前強制授權聲明檢查，不內建金鑰、不開通付費服務）。
