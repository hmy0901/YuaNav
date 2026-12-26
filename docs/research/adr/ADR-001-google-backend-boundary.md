# ADR-001：Google Maps 整合邊界、可插拔後端與模擬資料嚴格隔離

- **狀態**：已核准（Accepted）
- **日期**：2026-12-26

## 背景
YuaNav 核心目標是在合法授權範圍內保留 Google Maps 能力並替換為自製車機前端，優先獨立客戶端而非螢幕投影。經 P0 研究（見 `01-google-maps-licensing-matrix.md` 與 `02-architecture-and-interop-analysis.md`）證實：
1. 公開免費管道無法合法取得 Google Maps 原始向量道路拓撲資料供第三方自繪。
2. Google Maps Platform ToS §3.2.3 禁止將 Routes/Places 資料重繪於非 Google 地圖上，亦禁止建立自有快取庫。
3. 未授權逆向私有端點或無 Root 虛擬化攔截皆違反授權條款與平台安全模型。

## 決策
1. **誠實宣告能力邊界**：不將 OpenStreetMap 等替代圖資冒充 Google Maps，亦不將原版 Maps Intent 啟動或模擬地圖宣稱為完整 Google 後端自繪客戶端。
2. **可插拔後端介面（`backend-adapter`）**：定義 `NavigationBackendProvider` 與宣告式 `BackendCapabilities`，每個 Provider 必須明示：
   - 資料來源類型、真實授權限制、是否需 API Key / 帳單、是否需原版 Google Maps、是否具備原始道路拓撲、是否為模擬資料。
3. **四種明確隔離的 Provider**：
   - `SimulatedTaipeiBackendProvider`（`isSimulated = true`）：僅供架構驗證、拓撲過濾驗證與 UI PoC；嚴格隔離於測試/模擬資料來源，畫面**永久**顯示高對比「模擬導航」標示。
   - `GoogleMapsIntentHandoffProvider`（零費用/免 API Key）：以官方 `google.navigation:` / Maps URLs 將解析後目的地交由車機原版 Google Maps 導航。
   - `GoogleMapsNotificationCompanionAdapter`（可選實驗備案）：在獲得使用者授權後讀取公開系統通知，缺漏欄位顯示「未知」或隱藏，不捏造資訊。
   - `GoogleRoutesApiAdapter`（可選 BYO-API-Key 骨架）：預設停用，不內建任何金鑰、不開通帳單；啟用前須使用者自填金鑰並確認 ToS §3.2.3 合規提醒（且不快取 Google 回傳資料）。

## 後果
- 正面：完全合法合規、零付費風險、所有核心工程模組（分享、BLE、解析、拓撲過濾、原生向量繪製、車機 UI）皆可真實建置與測試；未來若取得 Google Map Tiles API for Automotive 企業授權或官方核准資料源，只需新增對應 Provider 即可無縫銜接 `route-filter` 與 `map-renderer`。
- 負面：在取得企業向量授權前，使用者無法於免費環境中對真實 Google 即時圖資執行自製向量重繪。
