# P0-F / P1 研究與實測報告 04：多尺寸響應式防裁切與大字懸浮卡根因修復（`v0.1.0-alpha.5`）

> **驗證日期**：2026-12-28
> **設計原則**：保留使用者已明確滿意的 `alpha.4` 車機低眩光深色座艙美感，以及完整不動 `alpha.3/alpha.4` 手機端 UI；針對實機回報之「手機執行車機端橫／直向裁切」與「Tab S9 大字懸浮卡失敗」進行根因級修復。

---

## 1. 手機／平板／車機版面裁切根因與響應式修復（P0-F）

### 1.1 `alpha.4` 裁切根因定位
1. **固定單列 8 項頂部控制列**：`alpha.4` 將品牌、狀態膠囊、BLE 狀態、主題、字級、比例、設定全部鎖在同一水平列，於寬度 `<640dp`（如 S25 Ultra 手機直向 `411×914 dp`）時右側按鈕直接裁出螢幕外。
2. **鎖死水平 2 欄待機頁與設定頁**：待機儀表板與設定頁固定左右並排（`60% / 40%` 與 `50% / 50%`），在手機直向導致操作按鈕被壓成單字直排（如 `導/航/控/制/面/板`）。
3. **固定水平分割導航工作區**：`activity_headunit_main.xml` 以垂直 `Guideline` 鎖定左右分割，窄寬度直向時 200% 大字與長繁中路名嚴重擠壓。
4. **未處理系統列／螢幕挖孔 `WindowInsets` 與短高度手機橫向（`heightDp < 460`）**：S25 Ultra 橫向（`914×411 dp`）高度較 `1280×720` 短 300+ dp，固定大 padding 導致下方按鈕被截斷。

### 1.2 `alpha.5` 響應式架構修復（`HeadunitMainActivity` / `HeadunitSettingsActivity`）
- **寬度斷點（`widthDp < 640`）**：
  - 頂部控制列動態切換為 **雙列佈局**（第 1 列：品牌＋模式＋BLE 狀態；第 2 列：主題＋字級＋比例＋設定，全數 `>=48dp` 觸控目標）。
  - 待機儀表板與設定頁動態切換為 **單欄可捲動垂直堆疊**，操作按鈕展開全寬不擠壓。
  - 導航工作區動態切換為 **垂直上下堆疊**，確保 200% 大字轉彎箭頭、距離與 3 行長繁中路名完整呈現。
- **短高度斷點（`heightDp < 460`，如手機橫向 `914×411 dp` 與 `800×480`）**：自動收緊垂直外距與卡片內距，確保所有主要按鈕與狀態資訊無須捲動即位於首屏可視區內。
- **螢幕挖孔與系統列 `WindowInsetsCompat`**：於主畫面與設定頁根容器套用 `WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()`，避免狀態列、導覽列與鏡頭挖孔遮擋內容。
- **四段原生面板字級**：新增 **`SUPER_LARGE (200%)`**，與原有 `100% / 125% / 150%` 共存，皆搭配長路名自動換行（最多 3 行）而非硬塞固定高度。

---

## 2. 多尺寸與多情境驗證矩陣（Robolectric 9 場景 + API 29 實機模擬器 7 張去敏實拍）

### 2.1 自動化 Robolectric 驗證（`HeadunitMultiResolutionUiTest`：**9 / 9 PASS**）

| 測試視窗（px / dp） | 對應目標裝置情境 | 字級 / 語系 | 結果 | 檢核重點 |
| :--- | :--- | :--- | :---: | :--- |
| `800×480` @ 160dpi (`800×480 dp`) | 小型副廠車機 | 200% / 繁中 | **PASS** | 短高度緊湊排版、200% 轉向與長路名無重疊裁切 |
| `1024×600` @ 160dpi (`1024×600 dp`) | 常見 7–9 吋副廠車機 | 150% / 繁中 | **PASS** | 橫向待機與環境矩陣無裁切 |
| `1280×720` @ 160dpi (`1280×720 dp`) | 主流 16:9 車機 | 200% / 繁中 | **PASS** | 雙欄座艙與即時 AA Channel 10 200% 面板 |
| `1280×800` @ 160dpi (`1280×800 dp`) | 16:10 車機 / Tab S9 基準 | 150% / 簡中 | **PASS** | 簡中長字串與環境矩陣正常顯示 |
| `1920×720` @ 160dpi (`1920×720 dp`) | 超寬車機 | 150% / 英文 | **PASS** | 超寬比例控制列與分割比例正確計算 |
| `1920×1080` @ 240dpi (`1280×720 dp`) | 高解析度 1080p 車機 | 200% / 繁中 | **PASS** | 高密度下 dp 換算與字級一致 |
| `915×412 dp` (2400×1080 @ 420dpi) | S25 Ultra 手機橫向測試車機 APK | 200% / 繁中 | **PASS** | 短高度 `<460dp` 自動緊湊，雙欄與底部按鈕無裁切 |
| `412×915 dp` (1080×2400 @ 420dpi) | S25 Ultra 手機直向測試車機 APK（主畫面＋設定頁） | 200% / 繁中 | **PASS** | 雙列頂列、單欄待機／導航／設定零裁切 |
| Channel 10 即時事件 + STOP 清除 | 活事件渲染與過期清理回歸 | 200% / 繁中 | **PASS** | 收到 STOP 立即清除回平靜等待卡 |

### 2.2 Android 10 (API 29) 實機模擬器無遮擋實拍截圖索引（全數驗證 `meta_chunks=[]`）

所有截圖位於 [`docs/research/alpha.5/screenshots/`](screenshots/)，皆於 `yuanav_alpha5_aosp`（API 29）以正式簽章 `v0.1.0-alpha.5` APK 實拍並經逐張目視檢核（零 ANR 彈窗、零空白頁、零 EXIF/文字中繼資料）：

| 檔案名稱 | 實拍像素 | 情境與目視驗證結果 |
| :--- | :---: | :--- |
| [`alpha5_headunit_settings_1280x720.png`](screenshots/alpha5_headunit_settings_1280x720.png) | `1280×720` | 雙欄車機設定頁：左欄完整呈現「預設導航與抵達自動返回」（預設 AA、BLE 自動開始、替換確認、並排分割、抵達 3 秒返回）；右欄完整呈現「Open Headunit 進階設定整合」並於未安裝時誠實停用與揭露 DPI 縮放邊界。 |
| [`alpha5_headunit_1280x720_live_200pct_overlay.png`](screenshots/alpha5_headunit_1280x720_live_200pct_overlay.png) | `1280×720` | 200% 大字即時 Channel 10 導航工作區 + **右上角修復後 `LargeFontNavigationOverlayService` 實機懸浮視窗**（顯示 `260 公尺`、`市民大道高架道路往信義計畫區方向`、`ETA 01:15 · 4.2 公里 · 建國南路一段`、`回 YuaNav` 與 `×` 鍵）。 |
| [`alpha5_headunit_800x480_small_200pct.png`](screenshots/alpha5_headunit_800x480_small_200pct.png) | `800×480` | 小型車機 200% 大字壓力實測：左側 6 項控制鍵零裁切；誠實註記在 `800×480` + `65/35` + `200%` 極限組合下，右側 `280dp` 寬欄使 `260 公尺` 折為兩行、下方指標卡需微捲或改選 `60/40` / `150%` 較從容。 |
| [`alpha5_headunit_phone_portrait_idle_412x915.png`](screenshots/alpha5_headunit_phone_portrait_idle_412x915.png) | `1080×1440` (`420dpi`, `411dp` 寬) | **修改後手機直向待機頁**：雙列頂列（200%、65/35、主題、設定全可見）、單欄待機卡與全寬按鈕完全消除 `alpha.4` 單字直排擠壓。 |
| [`alpha5_headunit_phone_portrait_nav_200pct.png`](screenshots/alpha5_headunit_phone_portrait_nav_200pct.png) | `1080×1440` (`420dpi`, `411dp` 寬) | **修改後手機直向 200% 導航頁**：垂直上下堆疊，`260 公尺` 與 14 字繁中長路名清晰巨幅呈現、零裁切。 |
| [`alpha5_headunit_phone_portrait_settings.png`](screenshots/alpha5_headunit_phone_portrait_settings.png) | `1080×1440` (`420dpi`, `411dp` 寬) | **修改後手機直向設定頁**：自動切換單欄垂直捲動，所有開關與副標文字清晰零裁切。 |
| [`alpha5_headunit_phone_landscape_915x412.png`](screenshots/alpha5_headunit_phone_landscape_915x412.png) | `2400×1080` (`420dpi`, `914×411 dp`) | **修改後手機橫向（S25 Ultra 比例）待機頁**：短高度自動緊湊間距，頂列與左右兩欄（含底部 `語言 / 設定 / 模擬導航 PoC`）100% 完整顯示無裁切。 |

> **誠實註記**：以上手機直／橫向截圖為 API 29 模擬器以實際手機寬高與 420dpi 實拍，實體 S25 Ultra（含真實前置鏡頭挖孔與 One UI 系統字體倍率）仍列於實機驗收清單，若實機仍有特定字級裁切將依實拍畫面微調。

---

## 3. Tab S9（Android 17）大字懸浮卡失敗根因診斷與修復（P1 / T14）

### 3.1 `alpha.4` 失敗根因定位
1. **非 Foreground Service 遭高版本系統限制／回收**：Android 14–17 嚴格限制背景服務與覆蓋層維持，當使用者切往 Open Headunit 或原版 Google Maps 時，一般背景 Service 啟動或保活易遭阻擋。
2. **缺少 API 30+ `DisplayContext` + `WindowContext(TYPE_APPLICATION_OVERLAY)`**：`alpha.4` 直接用 `Service` 自身 Context 呼叫 `WindowManager.addView`，在 Android 12–17（含 Samsung One UI / Tab S9）上觸發非 UI Context 限制或主題資源解析異常。
3. **靜默吞錯無使用者回饋**：`addView` 失敗時被 `runCatching` 靜默忽略，使用者完全看不到失敗原因。
4. **未自建獨立 Channel 10 監聽與過期看門狗**：一旦 `HeadunitMainActivity` 退至背景，懸浮卡無法即時收接 `NAVIGATION_UPDATE` 或於 30 秒逾時／權限撤銷時自清。
5. **未換算 dp→px 邊距**：原始 px 偏移量在高密度平板上可能被狀態列遮擋。

### 3.2 `alpha.5` 根因修復與 API 29 實證
- `AndroidManifest.xml` 宣告 `FOREGROUND_SERVICE_SPECIAL_USE`，`LargeFontNavigationOverlayService` 升格為 `foregroundServiceType="specialUse"`（附合法 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`）。
- API 30+ 建立 `createDisplayContext(defaultDisplay).createWindowContext(TYPE_APPLICATION_OVERLAY, null)` 再包覆 `ContextThemeWrapper(..., Theme_YuaNav_Headunit)`，API 29 相容降級。
- 內建獨立 `NAVIGATION_UPDATE` / `NAVIGATION_STOP` / `SESSION_STATE` 動態接收器 + 每 5 秒檢查 `Settings.canDrawOverlays` 與 30 秒資料過期自動清除。
- 支援 dp→px 狀態列避讓、拖曳定位、內建「回 YuaNav」按鈕、200% 大字與失敗時寫入 `HeadunitSessionStateHolder.lastOverlayError` 顯示實際錯誤。
- **API 29 實證（T14）**：
  - 啟動後 `dumpsys window windows` 明確驗證 `Window #2 Window{7c83c1a u0 com.yuanav.headunit} appop=SYSTEM_ALERT_WINDOW` 存在並於 `alpha5_headunit_1280x720_live_200pct_overlay.png` 即時顯示 Channel 10 資訊。
  - 送出 `NAVIGATION_STOP` 與 `OVERLAY_HIDE` 後 `dumpsys window windows` 回報 `OVERLAY_CLEANLY_REMOVED`（零殘留視窗）。
  - **實體 Tab S9（Android 17）實機複測**仍誠實列入短版驗收清單，並再次聲明懸浮卡僅作備援，絕不取代主線同屏導航目標。
