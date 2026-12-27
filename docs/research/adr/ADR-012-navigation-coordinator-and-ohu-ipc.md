# ADR-012：集中式 `NavigationCoordinator`、Open Headunit 公開設定 IPC 與響應式座艙／懸浮卡根因修復

- **日期**：2026-12-28
- **狀態**：已採納（`v0.1.0-alpha.5`）

## 1. 背景與實機回報
`v0.1.0-alpha.4` 於實體 S25 Ultra + Tab S9 驗證確認：覆蓋升級、配對保留、雙端新版視覺風格、BLE 分享與 Open Headunit Self-Mode 啟動皆通過，但同時暴露四大產品級缺口：
1. **單 APK 接收端與同屏顯示**：外部 Open Headunit 接管全螢幕蓋住 YuaNav 面板；經本輪再次核實 Google Automotive Link mTLS 授權模型與上游 `open-headunit` (`dedd4b1eda79`)，無公開合法接收端憑證可讓 YuaNav 單 APK 獨立通過真實 `gearhead` mTLS 握手（路線 A/B 維持 `BLOCKED`）。
2. **地圖道路名稱太小**：Google 未開放獨立地圖道路名稱縮放 API；上游實際可透過 AAP `ServiceDiscoveryResponse` 之 `resolutionId` + `dpi-pixel-density` + `dpi-floor-override` 調整整體 AA 顯示倍率。
3. **操作摩擦與生命週期缺口**：每次收到 BLE 分享仍須手動選模式，且抵達後無法自動回 YuaNav 待命頁。
4. **實機 UI 與懸浮卡缺陷**：(a) 車機固定橫向 2 欄與 8 鍵單列頂列在手機橫直向嚴重裁切；(b) `LargeFontNavigationOverlayService` 缺 API 30+ `WindowContext`、非 Foreground Service、未自帶 Channel 10 接收器且吞掉例外導致 Tab S9 失敗。

## 2. 架構決策
1. **新增集中式 `NavigationCoordinator` 狀態機（`:navigation-core`）與持久化偏好（`:ui-core`）**：
   - 管理 `IDLE / RECEIVED / RESOLVING / STARTING / NAVIGATING / REROUTING / TEMPORARILY_DISCONNECTED / ARRIVED / RETURNING / CANCELLED / ENDED_WITHOUT_CONFIRMED_ARRIVAL / ERROR`。
   - 支援預設導航模式（`AA_SELF_MODE` / `GOOGLE_MAPS_NATIVE` / `ASK_EACH_TIME`）、收到 BLE 自動啟動、冪等 `(messageId, sessionGeneration)` 去重、防誤判之雙模式抵達判斷與延遲倒數自動回主畫面（嚴守 Android 10–17 BAL 規範，絕不殺死 Maps/AA）。
2. **正式串接 Open Headunit 上游公開 IPC（`:backend-adapter` + `:headunit`）**：
   - 以 `OpenHeadunitSettingsContract` + `OpenHeadunitSettingsClient` 透過 Ordered Broadcast 呼叫官方 `ACTION_QUERY_STATE`、`ACTION_SET_NIGHT_MODE`、`ACTION_GET_SETTINGS`、`ACTION_SET_SETTINGS`、`ACTION_RESTART_AUDIO`（白名單安全鍵 + 範圍校驗，未授權外部組態時誠實禁用並引導），讓使用者直接在 YuaNav 調整解析度、AA 邏輯 DPI 縮放（100%/150%/200% 目標）、FPS、Codec、僅導航語音（保留車機藍牙通話/音樂）與日夜主題。
   - 以 `no_ui=true` + `FLAG_ACTIVITY_LAUNCH_ADJACENT` 並排啟動 `AapProjectionActivity`，於支援多視窗之平板／車機實現真實 AA Google Maps 與 YuaNav 最高 200% 大字面板同屏可見（誠實標示為外部協作路線 C，非單 APK）。
3. **響應式車機版面重構（保留 alpha.4 視覺風格）**：
   - 導入 `WindowInsets` (`systemBars | displayCutout`)、寬度/高度斷點自適應（`<640dp` 切換單欄與上下堆疊、短高度 `<460dp` 緊湊間距與可捲動卡片）與 `100/125/150/200%` 原生面板字級，覆蓋 800×480 至 1920×1080 及 S25 Ultra 橫直向零裁切。
4. **根治 `LargeFontNavigationOverlayService` 與 `GoogleMapsNotificationCompanionService`**：
   - 升級為 `specialUse` Foreground Service + API 30+ `createWindowContext(TYPE_APPLICATION_OVERLAY)` + 內建 Channel 10 接收器與過期計時 + dp 座標換算 + 錯誤可視化回報；並強化 Maps 通知過濾避免非導航通知覆蓋或誤清除，且誠實定位為備援而非主線。
