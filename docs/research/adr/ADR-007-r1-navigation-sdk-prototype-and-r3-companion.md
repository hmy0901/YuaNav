# ADR-007：R1 Google Navigation SDK 契約原型與 R3「Google Maps 輔助模式」強化

- **狀態**：已核准（Accepted）
- **日期**：2026-12-27

## 1. 背景
依 P0-C 研究（`docs/research/alpha.2/01-google-navigation-integration-routes.md`），免費公開介面與一般個人開發者仍受 Google Navigation SDK 商業授權、帳單門檻與 AGPL-3.0-only 專有連結限制阻塞，而 Maps SDK + Routes API 組合即時逐向導航亦為 Google ToS 明文禁止。

## 2. 決策
1. **保留嚴格誠實分類，不混稱真實導航**：
   - 新增明確模式標示：
     - `SIMULATION`：「模擬導航（本機模擬資料，非 Google 即時圖資）」——必須由使用者主動選擇，絕不在真實導航或輔助模式失效時悄悄切換。
     - `GOOGLE_MAPS_HANDOFF`：「原版 Google Maps 官方移交」——經安全連結解析後一鍵啟動原版導航。
     - `GOOGLE_MAPS_COMPANION`：**「Google Maps 輔助模式（非 YuaNav 內建真實導航）」**——使用者顯式授予通知存取權後，搭配分割畫面或背景原版 Google Maps 即時顯示已知欄位，過期自動清除，缺漏欄位顯示「未知」或隱藏。
     - `GOOGLE_NAV_SDK_PROTOTYPE`（預設停用）：實作與官方 Navigation SDK v7.x `NavInfo` / `StepInfo` / `NavigationView`（左 65% 官方畫布關閉預設 Header/ETA + 右 35% YuaNav 大字面板）完全對齊的純 Kotlin 介面契約與資料映射器（`GoogleNavigationSdkContract.kt`），不靜態連結專有 AAR 以維持 `AGPL-3.0-only` 合規，且明白標記需商業授權、帳單 API Key 與授權例外方可啟用。
2. **強化 R3 通知輔助可靠性**：
   - 建立繁體中文（台灣）與英文匿名化通知測試 fixtures（`GoogleMapsNotificationParser`）。
   - 加入 `onNotificationRemoved()` 清除與 **45 秒資料時效逾時（staleness expiry）**：當通知中斷或超過時效未更新時，立即清除過期轉彎指令並標示「資料過期／未收到最新指令」，絕不持續顯示舊指令或推測方向／速限。

## 3. 後果
- 正面：使用者在 Tab S9 或 Android 10 車機上除了穩定的一鍵跳轉原版 Google Maps，亦可選擇分割畫面啟用「Google Maps 輔助模式」；若未來取得商業 Navigation SDK 授權與例外條款，右側大字面板映射層已就緒並通過單元測試。
- 負面：在無商業 Navigation SDK 授權下，alpha.2 仍誠實標記「YuaNav 內建真實 Google 導航未完成（受授權與帳單阻塞）」。
