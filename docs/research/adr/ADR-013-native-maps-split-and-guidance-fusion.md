# ADR-013：原版 Google Maps 分割畫面主線架構、多來源導航融合引擎與 AA 實驗降格

- **狀態**：Accepted（`v0.1.0-alpha.6`）
- **日期**：2026-12-29
- **關聯 ADR**：延續並局部取代 [ADR-011](ADR-011-route-d-aa-self-mode-bridge-and-public-updater.md) 與 [ADR-012](ADR-012-navigation-coordinator-and-ohu-ipc.md) 之預設主線選擇；保留 [ADR-001](ADR-001-google-backend-boundary.md)、[ADR-005](ADR-005-wire-protocol-v2-permanent-pairing.md)、[ADR-006](ADR-006-persistent-release-signing-and-updater.md)、[ADR-009](ADR-009-ble-radio-toggle-recovery-lifecycle.md)、[ADR-010](ADR-010-material3-ui-redesign-and-per-app-locales.md)。

---

## 1. 背景與實機驅動原因

使用者於 `v0.1.0-alpha.5` 實體裝置（Samsung Galaxy S25 Ultra + Galaxy Tab S9）實測後提供明確方向修正：
1. **Android Auto Self-Mode 營運門檻過高**：即便 YuaNav 能透過 Open Headunit 自動啟動 AA 投影，仍須先手動進入 Android Auto 開發人員設定開啟「開發娛樂主機（Headunit Server, `127.0.0.1:5277`）」，對實際日常上車使用太麻煩。
2. **單 APK 真實 AA 接收端已證實 `BLOCKED`**：如 `alpha.5` 所實證，真實 `gearhead` 發送端強制 Google Automotive Link Root CA mTLS 憑證，禁止複製／代理 Google 參考私鑰。
3. **新的 P0 產品目標**：
   - 車機僅需 **YuaNav 車機 APK（`com.yuanav.headunit`）＋已安裝的原版 Google Maps（及其正常系統依賴）**，免 Open Headunit、免 AA、免開發娛樂主機、免 Root／ADB／Shizuku／付費 API。
   - 採用 **分割畫面（左原版 Google Maps 原生導航／右 YuaNav 原生大字轉彎面板）**，右側優先顯示**第 1 個即將轉彎路口（永遠最大、免捲動可見）**，當空間與真實資料來源確實提供時顯示第 2、第 3 個後續路口。
   - 手機端（`com.yuanav.mobile`）只安全分享目的地，車機以自身 GPS／網路獨立導航。

---

## 2. 決策內容

### 2.1 主線模式切換與一次性升級遷移
- 新安裝預設導航模式由 `AA_SELF_MODE` 切換為 **`DefaultNavigationMode.GOOGLE_MAPS_NATIVE`**，搭配 **`NativeMapsPresentation.SPLIT_SCREEN_ADJACENT`**（並排分割畫面優先；不支援多視窗之單視窗裝置誠實降級為全螢幕原版 Maps + 可選備援大字懸浮卡，並標記降級）。
- 原地升級（`alpha.5` → `alpha.6`）於 `YuaNavAppearanceStore.runAlpha6UpgradeMigrationIfNeeded()` 執行**一次性 schema v6 遷移**：
  - 將舊版預設 `AA_SELF_MODE` 一次性遷移為 `GOOGLE_MAPS_NATIVE` 並顯示一次性可關閉提示橫幅；
  - **完整保留** BLE 永久身分、已配對手機、語言、主題、字級、抵達返回延遲與既有 21 項 Open Headunit 設定；
  - 若使用者事後手動切回 AA 實驗模式，後續重啟不再強制改回。
- **AA 降格為選用實驗模式**：折疊收納於車機設定頁「進階／實驗模式」區（預設收合停用）；原版 Maps 主線執行路徑**絕不**啟動 AA、Open Headunit、註冊 AA 廣播或要求開發娛樂主機。

### 2.2 合規分割畫面協作（僅採官方公開 API）
- 新增 `WindowMetricsAndSplitHelper`（API 30+ `WindowManager.currentWindowMetrics / maximumWindowMetrics`，API 29 `DisplayMetrics` 相容回退），於所有版面決策一律以**實際視窗尺寸（window metrics）**為準而非整機解析度。
- 啟動原版 Maps 採用 `Intent.ACTION_VIEW` + `google.navigation:` URI + `setPackage("com.google.android.apps.maps")` + `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_LAUNCH_ADJACENT | FLAG_ACTIVITY_CLEAR_TOP`（刻意**移除** `FLAG_ACTIVITY_MULTIPLE_TASK` 以避免第二筆目的地產生重複 Maps Task）。
- **誠實揭露平台邊界**：
  - Android 公開 API 不保證指定外部 App 的左右位置順序，也不允許第三方 App 程式化拖曳系統分割線比例；
  - 進入多視窗模式或寬度 `< 640dp` 時，YuaNav 自動切換為**純右側導航資訊面板模式**（隱藏左側佔位舞台），並於頂部／狀態列誠實顯示實際系統分割比例（若 OS 控管比例則隱藏無效的假比例切換按鈕）；若偵測到 YuaNav 位於左側窗格，僅顯示「拖曳系統分割線切換左右」提示，絕不宣稱外部 Maps 被嵌入 YuaNav。

### 2.3 可替換多來源導航架構與融合引擎（`NavigationGuidanceFusionEngine`）
- 於 `:navigation-core` 定義 `NavigationDataSource`、`GuidanceObservation`、`UpcomingManeuver`（含 `ManeuverDistanceBasis`：`FROM_CURRENT_POSITION` / `FROM_PREVIOUS_TURN` / `UNKNOWN`）、`TimedField`、`FusedGuidanceState` 與 `GuidancePanelCapacityPolicy`。
- 資料來源優先序與合規邊界：
  1. **優先主線：`GoogleMapsNotificationCompanionService`**（`NotificationListenerService`，僅處理 `com.google.android.apps.maps` 導航通知，TTL 45s，冷啟動讀取 `activeNotifications`，支援繁中／簡中／英文、圓環出口優先判定、顯式「接著／Then」第二轉彎與 ETA）。
  2. **選用增強：`GoogleMapsAccessibilityDataSourceService`**（預設關閉、強制雙重門檻：`isAccessibilityTool="false"`、`canPerformGestures="false"`、App 內明確告知與使用者同意開關 + 系統無障礙授權；嚴格限定 `com.google.android.apps.maps` 被動唯讀，絕不點擊、捲動、展開步驟或搶焦點；TTL 20s）。
  3. **實驗研究（預設停用）：`LOCAL_OCR_EXPERIMENTAL`**（受限於 Android 14–17 `MediaProjection` 單次授權、`foregroundServiceType="mediaProjection"` 與 `FLAG_SECURE`，不得作為無操作主流程，且融合引擎強制禁止 OCR 單獨產出轉向或覆蓋原生可信來源）。
  4. **獨立保留（僅 AA 實驗模式）：`ANDROID_AUTO_CHANNEL_10`**（TTL 30s）。
- **防過期與防錯序列鐵律**：
  - 任何可信來源回報 `isRerouting = true` 時，立即清除快取與**全部來源**之舊轉彎序列；
  - 當 `routeRevision` 不可得且最新第 1 轉彎與先前錨點不一致時，立即作廢舊第 2、第 3 轉彎；
  - `currentRoad` 絕不由第 1 轉彎目標道路冒充；
  - 超過 TTL 立即清除並轉為平靜等待卡，絕不將未更新之過期距離冒充即時距離。

### 2.4 原版 Maps 地圖路名放大誠實邊界
- 經文件與實機模擬器檢驗，原版 Google Maps 未提供第三方獨立放大地圖道路標籤字體之公開 API，故獨立路名放大誠實標記為 **`BLOCKED`**；YuaNav 絕不擅自改寫全系統 DPI 或將 `adb wm density` 當正式功能，改於設定頁提供誠實說明、右側原生面板 100/125/150/200% 放大與系統顯示設定入口（明示會影響所有 App 且隨時可復原）。

---

## 3. 官方參考依據（檢閱日期 2026-12-29）

1. Android Developers — *Multi-window support* (`FLAG_ACTIVITY_LAUNCH_ADJACENT`, Android 16/17 large-screen mandatory resizability): `https://developer.android.com/develop/ui/views/layout/support-multi-window-mode`
2. Android Developers — *Restrictions on starting activities from the background* (API 29 / 34 / 35 / 36 / 37 BAL & `PendingIntentCreatorBackgroundActivityStartMode`): `https://developer.android.com/guide/components/activities/background-starts`
3. Android Developers — *NotificationListenerService* API Reference: `https://developer.android.com/reference/android/service/notification/NotificationListenerService`
4. Google Play Policy Center — *Use of the AccessibilityService API* (`isAccessibilityTool` & in-app prominent disclosure): `https://support.google.com/googleplay/android-developer/answer/10964491`
5. Android Developers — *MediaProjection* (Android 14+ single-use consent, `foregroundServiceType="mediaProjection"`, `FLAG_SECURE`): `https://developer.android.com/media/grow/media-projection`
6. Google Maps Platform — *Google Maps Intents for Android* (`google.navigation:` URI): `https://developers.google.com/maps/documentation/urls/android-intents`

---

## 4. 後果與權衡

- **正面效益**：徹底移除對 AA 開發娛樂主機與 Open Headunit 的主線依賴；雙端仍維持 **0 新增運行期 APK 依賴**、完整 `AGPL-3.0-only` 合規、沿用正式 RSA-4096 簽章直接覆蓋 `alpha.5` 並保留 BLE 永久配對。
- **已知受限（誠實揭露）**：
  - Android 10 (API 29) 單螢幕下 `FLAG_ACTIVITY_LAUNCH_ADJACENT` 無法從全螢幕自動拉起分割畫面（須首次進入多視窗或依賴 Android 12L–17 大螢幕／Samsung One UI App Pair）；
  - 無法以公開 API 強行關閉系統分割線或獨立放大 Maps 路名；
  - 僅靠導航通知在多數路況下僅有第 1 轉彎（偶含「接著」第 2 轉彎）；欲取得第 2/3 轉彎須地圖畫面「接著」副標或使用者停車手動展開步驟搭配選用被動無障礙。
