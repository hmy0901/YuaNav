# ADR-008：隔離式 Google Maps 網頁預覽模組（`:navigation-web`）與本地 Maps 嵌入邊界

- **日期**：2026-12-27
- **狀態**：已採納（`v0.1.0-alpha.3`）
- **取代／修訂**：局部放寬 ADR-001「全 App 零 WebView」限制，**僅限**隔離於 `:navigation-web` 之官方 Google Maps 網頁地圖區域；手機端與車機端其餘全部 UI 維持 100% 原生 Android Material 3 Views。

## 背景
`v0.1.0-alpha.3` 暫緩原始圖資逆向、自主重繪與相鄰路名／POI 過濾，優先驗證兩條免費且免 API Key 的真實導航整合路線：
1. **P0-A（本地已安裝原版 Google Maps App 嵌入）**：A1–A5。
2. **P0-B（官方 Google Maps 網頁版 WebView 嵌入）**：B1–B5。

## 決策
1. **新增獨立隔離模組 `:navigation-web`**（僅由 `:headunit` 相依，`:mobile` 與核心模組維持零 WebView）：
   - `GoogleMapsWebSecurityPolicy`：強制官方 HTTPS 網域白名單（`www.google.com/maps*`、`maps.google.com`、`maps.app.goo.gl`）、拒絕 HTTP／`file://`／`content://`／`javascript:`、TLS 錯誤 fail-closed、零 `@JavascriptInterface`、嚴格限定官方 Google origin 之 Geolocation 同意流程，以及明確偵測並回報 `intent://` / `google.navigation:` 外部跳轉嘗試。
   - `LocalMapsEmbeddingProbe`：僅以 Android 公開 SDK（零隱藏 API、零特權）實測並記錄 A1（Jetpack Activity Embedding 跨應用 opt-in 限制）、A2（`VirtualDisplay` + `ActivityManager.isActivityStartAllowedOnDisplay()` 跨 UID 封鎖）、A3（官方分割畫面 `FLAG_ACTIVITY_LAUNCH_ADJACENT`）與 A4（使用者同意之 `SYSTEM_ALERT_WINDOW` 大字懸浮輔助卡片 + `NotificationListenerService`）。
2. **嚴格模式命名與預設策略（絕不虛報內建真實導航）**：
   - 因官方文件與實測證實 A1/A2 在一般權限下無法跨 UID 嵌入原版 Google Maps，且 B1/B2/B3 網頁版 Google Maps 於 WebView 中僅提供**互動地圖／路線預覽與步驟清單**（點擊「開始導航」會試圖跳轉原生 Maps App，無網頁內原生 GPS 語音逐向導航引擎），故：
     - **預設車機模式**為乾淨 `IDLE` 待命 + 收到目的地後提供最誠實可靠的免費導航選項：
       1. **同畫面導航輔助（A3 分割畫面並排 / A4 合法大字懸浮輔助卡片 + 通知輔助）**：保留原版 Google Maps 完整即時 GPS 逐向導航與語音，並由 YuaNav 提供可調 100% / 125% / 150% 大字導航資訊。
       2. **Google Maps 網頁預覽（選用實驗模式，明確標示「非即時逐向導航」）**：於車機 YuaNav 內嵌隔離 WebView 查看官方地圖與路線，並提供 HTML `textZoom`（100% / 125% / 150%）與桌面／行動版面切換。
       3. **原版 Google Maps 跳轉（備援）**。
       4. **模擬導航（僅限開發測試手動開啟，永久紅底標示）**。

## 後果
- 保全 `AGPL-3.0-only` 授權與零專有 Google SDK 二進位檔打包。
- 不對使用者虛報「已完成 App 內真實逐向導航」，同時交付實際可用的大字同畫面輔助、安全網頁預覽與一鍵分割畫面導航。
