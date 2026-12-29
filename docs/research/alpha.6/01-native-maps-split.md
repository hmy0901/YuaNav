# YuaNav `v0.1.0-alpha.6` 研究報告 01：原版 Google Maps 分割畫面架構與 Android 10 / 17 多視窗實證

> **研究日期**：2026-12-29
> **對應模組**：`:navigation-web`（`LocalMapsEmbeddingProbe.kt`）、`:headunit`（`WindowMetricsAndSplitHelper.kt`、`HeadunitMainActivity.kt`、`HeadunitSettingsActivity.kt`）
> **官方來源（檢閱日期 2026-12-29）**：
> - Android Developers — *Multi-window support*: `https://developer.android.com/develop/ui/views/layout/support-multi-window-mode`
> - Android Developers — *Adaptive apps on large screens (Android 16 / 17)*: `https://developer.android.com/about/versions/16/behavior-changes-16#adaptive-layouts`
> - Google Maps Platform — *Google Maps Intents for Android*: `https://developers.google.com/maps/documentation/urls/android-intents`

---

## 1. 平台版本差異：Android 10 (API 29) vs Android 12L–17 (API 32–37)

| 面向 | Android 10 (API 29) 實測與規格 | Android 12L–15 (API 32–35) 規格 | Android 16–17 (API 36–37) 規格 |
| :--- | :--- | :--- | :--- |
| **`FLAG_ACTIVITY_LAUNCH_ADJACENT` 從全螢幕啟動** | **實測確認**：在 `yuanav_api29_gms`（1280×720）從全螢幕發送 `NEW_TASK \| LAUNCH_ADJACENT \| CLEAR_TOP` (`0x14001000`) 啟動 `com.google.android.apps.maps`，系統於 `Stack #3 (mode=fullscreen)` 開啟 Maps，**不會自動從全螢幕進入分割畫面**。須先進入多視窗一次。 | 大螢幕裝置（`sw >= 600dp`）起，`NEW_TASK \| LAUNCH_ADJACENT` 支援由全螢幕向系統請求進入並排分割（依 OEM 實作而定，如 Samsung One UI 支援分割與 App Pair）。 | 大螢幕（`sw >= 600dp`）強制自適應；Android 16 忽略 `resizeableActivity="false"` 與方向鎖定（暫時性相容 opt-out），**Android 17 徹底移除暫時性 opt-out**，確保所有 App 皆可流暢參與分割視窗。 |
| **已在分割畫面下送出第二筆目的地** | **實測 PASS**：在真實分割畫面（左 Maps `Stack id=4, [0,0][635,720]`、右 YuaNav `Stack id=2, [645,0][1280,720]`）下以 `flg=0x14001000`（刻意移除 `FLAG_ACTIVITY_MULTIPLE_TASK`）送出第二筆目的地，**雙方維持分割畫面可見**，且 Maps 乾淨重用原 `taskId=10`，**零重複 Maps Task**。 | 同左；移除 `MULTIPLE_TASK` 避免產生多個重複 Google Maps 任務堆疊。 | 同左。 |
| **指定左右順序（Maps 左 / YuaNav 右）** | **Android 公開 API 不保證**；由系統分割進入順序或使用者拖曳系統分隔線決定。 | 公開 API 同樣不保證固定左右側；Samsung One UI（Tab S9）可透過一次建立 **App Pair（Google Maps 左 + YuaNav 右）** 固定雙開順序。 | 公開 API 仍由系統視窗管理員控管。 |
| **程式化控制分割比例（50:50 / 60:40 / 65:35 / 70:30）** | **Android 公開 API 禁止第三方 App 拖曳系統分割線**；第三方 App 不可假裝控制外部 App 之系統分割比例。 | 同左。 | 同左。 |
| **Window Metrics 取得** | API 29 回退 `DisplayMetrics` + 視圖根容器實測寬高與 `getLocationOnScreen()`。 | API 30+ 使用 `WindowManager.currentWindowMetrics` 與 `maximumWindowMetrics` 精準計算 `isInMultiWindowMode`、實際寬高比及左右窗格位置。 | 同左（支援無縫動態縮放與旋轉）。 |

---

## 2. API 29 GMS 模擬器真實分割畫面實測證據（`yuanav_api29_gms`）

- **裝置環境**：Android 10 (API 29), Google APIs x86_64, `1280×720 @ 160dpi`, `am supports-multiwindow = true`, `am supports-split-screen-multi-window = true`, 預載 `com.google.android.apps.maps` v10.16.7（註：僅為開發測試觀察環境，YuaNav 正式流程**絕不要求 ADB**）。
- **實測步驟與結果**：
  1. **全螢幕觸發 `0x14001000`**：
     - 系統開出 `Stack #3: type=standard mode=fullscreen` (`TaskRecord #9 com.google.android.apps.maps/com.google.android.maps.MapsActivity`)，YuaNav 留於 `Stack #2 mode=fullscreen`。證實 Android 10 全螢幕無法單靠公開 Intent 旗標強行觸發分割，須使用者首次開啟分割（或單視窗降級使用備援懸浮卡）。
  2. **真實 Android 10 分割畫面（左 Maps / 右 YuaNav）**：
     - `am stack list` 實證：
       - `Stack id=4 bounds=[0,0][635,720] mWindowingMode=split-screen-primary` → `taskId=10: com.google.android.apps.maps/com.google.android.maps.MapsActivity visible=true`
       - `Stack id=2 bounds=[645,0][1280,720] mWindowingMode=split-screen-secondary` → `taskId=8: com.yuanav.headunit/com.yuanav.headunit.HeadunitMainActivity visible=true`
     - YuaNav 右側視窗透過 `WindowMetricsAndSplitHelper` 即時量測回報 **`System Split: Maps ~50% / YuaNav 50% (R)`**（見截圖 `screenshots/06_real_split_maps_left_yuanav_right_1280x720.png`）：
       - 自動隱藏左側佔位舞台（`mapContainer = GONE`），讓右側大字導航資訊獨佔整個右半窗格；
       - 自動隱藏無效的 `65/35` 比例切換鈕（誠實顯示由系統分隔線控制之實際百分比）；
       - 若偵測到 YuaNav 位於左側窗格（`SplitPanePosition.LEFT`），於頂部誠實提示拖曳系統分隔線切換左右。
  3. **分割畫面中送出第二筆目的地（`flg=0x14001000`）**：
     - `am stack list` 實證 `taskId=10` 與 `taskId=8` 皆維持 `visible=true` 於原分割窗格，**零重複 Maps 任務、零黑屏、零焦點循環**。
  4. **預載 Maps `10.16.7` 舊版強制升級牆實證（重要車機相容發現）**：
     - 於 API 29 官方模擬器點選 Maps 首次登入 `SKIP` 後，預載之 2019 年版 Google Maps `10.16.7` 嘗試載入 `https://maps.gstatic.com/gmm/upgrades/index.html` 並受阻於 `net::ERR_CONNECTION_CLOSED`（Google 伺服器端已強制停用舊版 10.16.7 導航，且本機模擬器未登入 Play 商店更新）。
     - **實務啟示**：真實 Android 10 副廠車機若出廠預載過舊版 Google Maps（v10.x），使用者須先透過合法管道更新至現行相容版 Google Maps 才可啟動導航；本報告嚴格區分「分割視窗協作已於 API 29 實證」與「新版 Maps 即時道路導航須於實體 Tab S9 / 更新版 Maps 實測（標記 `PARTIAL` / `NOT TESTED`）」。

---

## 3. 場景與降級矩陣（不假稱嵌入外部 App）

| 使用情境 | YuaNav 行為 | 誠實揭露與安全保護 |
| :--- | :--- | :--- |
| **支援多視窗且已在分割畫面** | 直接重用左側 Google Maps Task 送入新目的地；右側 YuaNav 顯示 1–3 個即時大字路口。 | 絕不宣稱 Google Maps 被內嵌進 YuaNav 視窗；比例由系統分隔線控制並即時回報百分比。 |
| **支援多視窗但目前為全螢幕** | 以 `NEW_TASK \| LAUNCH_ADJACENT \| CLEAR_TOP` 請求並排啟動。Android 12L–17 大螢幕可進入分割；Android 10 單螢幕會開出全螢幕 Maps。 | 於設定與環境引導誠實說明：Android 10 須手動開啟一次分割，Tab S9（One UI）建議建立一次 App Pair。 |
| **不支援分割畫面之單視窗車機** | 偵測 `supportsMultiWindow == false` 或使用者選擇全螢幕模式時，安全降級為**原版全螢幕 Maps + 可選備援大字懸浮卡**。 | UI 明確標示降級狀態；不計為核心分割畫面 PASS。 |
| **未安裝 Google Maps / 無定位 / BAL 阻擋** | 轉換至 `ERROR` 狀態並顯示清楚引導或可操作通知，絕不循環重試啟動。 | 零 `force-stop`、零 hidden API、零私有 Binder、零 Root／ADB／Shizuku 依賴。 |
