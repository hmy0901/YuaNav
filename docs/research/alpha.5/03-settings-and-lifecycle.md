# YuaNav `v0.1.0-alpha.5` — P0-C/D/E 研究報告 03：Open Headunit 設定盤點與全自動導航生命週期

- **研究日期**：2026-12-28
- **實源基準**：Open Headunit (`dedd4b1eda79`) `Settings.kt`, `SettingsBackupManager.kt`, `AutomationReceiver.kt`, `AutomationEffectRunner.kt`, `AapNavigation.kt`, `AapNavigationHelper.kt`, `HeadUnitIntent.kt`；Android 10–17 Background Activity Launch (BAL) 與 `NotificationListenerService` 官方規範。

---

## 1. Open Headunit 常用設定完整盤點與 YuaNav 實接對照表（P0-C）

Open Headunit 透過 `com.andrerinas.headunitrevived/com.andrerinas.openheadunit.automation.AutomationReceiver` 提供兩類公開合法介面：
- **立即控制命令（免額外開關）**：`ACTION_QUERY_STATE`、`ACTION_SET_NIGHT_MODE`、`ACTION_RESTART_AUDIO`、`ACTION_REFRESH_SENSORS`、`ACTION_START_SELF_MODE` (`no_ui`)、`ACTION_CONNECT` (`ip=127.0.0.1`, `no_ui`)、`ACTION_DISCONNECT`、`ACTION_STOP_SERVICE`、`ACTION_RAISE_PROJECTION`。
- **外部組態命令（須使用者於 Open Headunit 開啟 *Allow external configuration*）**：`ACTION_GET_SETTINGS`（Ordered Broadcast 回傳 JSON，上游自動剝除憑證欄位）與 `ACTION_SET_SETTINGS`（寫入 `open-headunit-settings` v1 JSON 並回傳 `{ ok, imported, skipped, restartNeeded, error }`）。

YuaNav 嚴格採**白名單 + 範圍校驗**：僅讀寫下表已核實安全駕駛設定，絕不碰觸熱點密碼、Wi-Fi 憑證、`navigation-update-share-packages`（上游亦拒絕外部覆寫）、`insecure-aa-rfcomm-listener`、`auto-kill-oem-apps` 或 `debug-*`。當 Open Headunit 未安裝或未啟用外部組態時，YuaNav 會依實測回報禁用該區塊並清楚提示操作路徑，絕不偽裝「已套用」。

| 分類 | Open Headunit 原設定鍵 / 類型 | 用途與上游可用值 | YuaNav 對應設定 | 需重連 AA？ | 驗證方式 |
| :--- | :--- | :--- | :--- | :---: | :--- |
| **顯示** | `resolutionId` (INT) | AA 協商解析度：`0=Auto`, `1=480p`, `2=720p`, `3=1080p`, `4=1440p` | AA 協商解析度 | 是 | 單元 JSON 往返 + `ACTION_SET_SETTINGS` 回覆驗證 |
| **顯示 / 字體** | `dpi-pixel-density` (INT) | AAP 宣告邏輯 DPI（`0=Auto` 或 `80..480`；值越高地圖路名與 AA UI 越大、畫布 dp 越窄） | AA 地圖與介面縮放目標（100% / 150% / 200% 或自訂 DPI） | 是 | `OpenHeadunitSettingsContract` 計算驗證 + 實機待拍對照 |
| **顯示 / 字體** | `dpi-floor-override` (BOOL) | 允許橫向 DPI 突破 Google HUIG `748×450 dp` 下限（用於 200% 目標；直向不破安全下限） | 突破 HUIG 縮放上限（200% 選用） | 是 | 單元驗證 + 實機待測 |
| **顯示** | `video-fit-mode` (INT) | 畫面填滿策略：`0=FILL`, `1=CONTAIN`, `2=COVER` | AA 畫面縮放模式 | 是 | 單元驗證 |
| **顯示** | `fullscreen-mode` (INT) | 全螢幕／系統列模式：`0=NONE`, `1=IMMERSIVE`, `2=STATUS_ONLY`, `3=IMMERSIVE_WITH_NOTCH` | AA 系統列／全螢幕模式（並排分割時建議 `0=NONE`） | 否（視窗生效） | 單元驗證 |
| **顯示** | `hide-clock`, `hide-battery-level`, `hide-phone-signal` (BOOL) | 隱藏 AA 狀態列多餘資訊減少干擾 | 精簡 AA 狀態列 | 是 | 單元驗證 |
| **效能** | `fps-limit` (INT) | AA 幀率上限：`30` / `60` FPS（低階車機建議 `30`） | AA 幀率上限（30 / 60 FPS） | 是 | 單元驗證 |
| **效能** | `video-codec` (STRING) | 視訊編碼偏好：`"Auto"` / `"H.264"` / `"H.265"` | AA 視訊編碼（Auto / H.264 / H.265） | 是 | 單元驗證 |
| **效能** | `force-software-decoding` (BOOL) | 強制軟體解碼（僅硬體解碼異常時啟用） | 強制軟體解碼（備援） | 是 | 單元驗證 |
| **效能** | `show-fps-counter` (BOOL) | 顯示 Open Headunit 內建效能疊加 | 顯示 AA 幀率偵測 | 否 | 單元驗證 |
| **連線** | `auto-start-self-mode` (BOOL) / `reopen-on-reconnection` (BOOL) | 自動啟動本機 Self-Mode / 重連時自動恢復 | Self-Mode 連線輔助 | 否 | 單元驗證 |
| **音訊** | `maps-audio-only` (BOOL) | **僅導航語音模式**：省略 `ID_AUD`（媒體）與 `ID_BTH`（藍牙電話），保留車機原生通話與音樂！ | 僅導航語音（不搶佔車機藍牙通話／音樂） | 是 | 實源確認（`ServiceDiscoveryResponse.kt`）+ 單元驗證 |
| **音訊** | `enable-audio-sink` (BOOL), `use-head-unit-microphone` (BOOL), `static-audio-focus` (BOOL), `use-aac-audio` (BOOL) | 音訊接收、麥克風通道、音訊焦點與 AAC 編碼 | AA 音訊與麥克風進階選項 | 是 | 單元驗證 |
| **外觀** | `night-mode` (INT) + `ACTION_SET_NIGHT_MODE` | AA 日夜模式：`0=AUTO`, `1=DAY`, `2=NIGHT`, `8=SYSTEM`（其中 `day/night/auto` 可直接即時觸發！） | AA 日夜主題同步 | 否（即時生效） | 單元驗證 |
| **操作** | `right-hand-drive` (BOOL) | 右駕／左駕按鈕側配置 | 右駕模式 | 是 | 單元驗證 |

---

## 2. 預設導航模式與 BLE 目的地自動執行（P0-D）

- **車機持久化偏好（`HeadunitNavigationPrefs`）**：
  - `defaultNavigationMode`：`AA_SELF_MODE` / `GOOGLE_MAPS_NATIVE` / `ASK_EACH_TIME`（首次升級若已有環境就緒預設 `AA_SELF_MODE`，否則引導一次設定；升級與冷開機完整保留）。
  - `autoStartOnBleReceive`（預設 `true`）：收到手機 BLE 分享後，依 `defaultNavigationMode` 自動解析並啟動導航，**不再重複彈出模式選擇對話框**（除非導航進行中且開啟替換確認、連結無法解析、或必要前置條件未就緒）。
  - `confirmReplaceWhileNavigating`（預設 `true`，使用者可關閉）：行駛途中收到新目的地時確認是否替換；取消則保留原導航且不污染新會話 generation。
  - `fallbackToNativeMapsOnAaFailure`（預設 `false`，使用者選用）：AA 環境未就緒時不靜默切換，除非使用者明確開啟此選項。
  - `aaLaunchPresentation`：`SPLIT_SCREEN_ADJACENT`（預設：`no_ui=true` + 並排啟動 `AapProjectionActivity`，保留 YuaNav 面板可見）或 `FULLSCREEN_WITH_OVERLAY`。
- **冪等與防重送**：
  - 以 `(messageId, sessionGeneration)` 去重：BLE 重連、重複 ACK、程序恢復時同一筆 `messageId` 絕不重複啟動；過期或取消之待傳目的地直接忽略。
  - 明確區分 **「BLE 已接收 ACK」**（`RECEIVED`）與 **「導航已啟動」**（`STARTING` → `NAVIGATING`）。

---

## 3. 導航生命週期與安全抵達自動回主畫面（P0-E）

### 3.1 集中狀態機（`NavigationCoordinator`）
狀態集合：
`IDLE` → `RECEIVED` → `RESOLVING` → `STARTING` → `NAVIGATING` ↔ `REROUTING` / `TEMPORARILY_DISCONNECTED` → `ARRIVED` → `RETURNING` → `IDLE`
另含獨立終止／異常狀態：`CANCELLED`、`ENDED_WITHOUT_CONFIRMED_ARRIVAL`、`ERROR`。

### 3.2 兩大模式之抵達判斷安全規則（嚴禁誤判！）
1. **Android Auto 模式（Open Headunit `NAVIGATION_UPDATE` + `SESSION_STATE`）**：
   - 核實上游 `AapNavigation.kt`：Channel 10 進入終點步驟時會送出 `next_event_type = 19` (`EVENT_DESTINATION`)；而導航結束（無論抵達、取消、斷線或 `INSTRUMENT_CLUSTER_STOP`）皆送出空載荷 STOP。
   - **安全規則**：
     - **絕不把單純 STOP 視為 `ARRIVED`** → 無前置終點確認之 STOP 一律轉為 `ENDED_WITHOUT_CONFIRMED_ARRIVAL`；`SESSION_STATE` 出現 `disconnected`/`failed`/`link_lost` 一律轉為 `TEMPORARILY_DISCONNECTED`；`reason=user_exit` 一律轉為 `CANCELLED`。
     - **有途經點（`hasIntermediateWaypoints == true`）時絕不觸發最終抵達**。
     - **僅在同時滿足以下條件才進入 `ARRIVED`**：(a) 目前處於 `NAVIGATING` 且匹配最新 `sessionGeneration`；(b) 無未完成途經點；(c) 收到明確 `EVENT_DESTINATION` (`ManeuverType.ARRIVE`) 且距離 `<= 50m`（或剩餘距離 `<= 80m`）並已收到顯式抵達文字（`distance==0` 或「抵達／Arrived」），**或**在收到該最終 `EVENT_DESTINATION (<= 50m)` 後 15 秒內於 AA 連線正常（`projecting/connected`）下收到乾淨導航結束信號。
     - 抵達後依使用者設定倒數（預設 `3s`，可選 `0/3/5/10s`），倒數期間若導航恢復或收到新目的地立即取消返回！
2. **原版 Google Maps 原生模式（`google.navigation:` Intent）**：
   - **官方平台限制誠實揭露**：Google Maps 公開 `google.navigation:` Intent 為單向啟動，**無官方 `onActivityResult` 完成回傳**。
   - **合規辨識途徑**：若使用者已授權 `NotificationListenerService`（通知存取），`GoogleMapsNotificationCompanionService` 嚴格過濾 Google Maps 導航通知（忽略離線地圖下載等非導航通知），僅於收到明確終點抵達字樣（如「您已抵達／已抵達目的地／You have arrived／Arrived at」，不含途經點）且隨後該導航通知移除時辨識為 `ARRIVED`。
   - **Android 10–17 背景啟動限制（BAL）誠實處理**：
     - 若 YuaNav 正在前景（如分割畫面並排）：直接安全切回 YuaNav `IDLE` 待命頁（**絕不 `force-stop` Google Maps 或 AA**，確保音樂與通話零中斷）。
     - 若外部 Google Maps 全螢幕前景覆蓋導致 Android 10–17 BAL 封鎖背景 `startActivity`：絕不濫用無障礙或偽造全螢幕意圖，改為發送含官方 `ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED` `PendingIntent` 之「已抵達 · 點此返回 YuaNav 待命」高優先通知（並於修復後懸浮卡同步顯示「返回 YuaNav」鍵），狀態明確區分 `RETURNED_DIRECTLY` 與 `RETURN_NOTIFICATION_FALLBACK`。
