# YuaNav 建置、原地升級與短版實機驗收指南（`v0.1.0-alpha.5`）

---

## 1. 可重現建置與持久 Release 簽章（沿用 `alpha.2`–`alpha.4` 正式憑證）

```bash
export JAVA_HOME=/data/tools/jdk17
export ANDROID_HOME=/data/tools/android-sdk

# 1. 執行全 14 模組 64 項自動化測試（18 測試套件）與雙端 lintVitalRelease
./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease --no-daemon

# 2. 建置正式簽章 APK（自動讀取倉外 ~/.yuanav-signing/signing.properties，絕不提交至 Git）
./gradlew :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```

### 原地升級確認（`alpha.4` 正式版 → `alpha.5` 正式版）
- **正式憑證 SHA-256 指紋**：`E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`（與 `alpha.2` / `alpha.3` / `alpha.4` 完全一致）。
- **套件與版本遞增**：`com.yuanav.headunit` 與 `com.yuanav.mobile` 維持原套件名，`versionCode` 由 `4` 升至 **`5`**（`versionName="0.1.0-alpha.5"`）。
- **安裝方式**：已在 S25 Ultra 與 Tab S9 安裝 `alpha.4` 正式版之使用者，**請直接覆蓋安裝 `alpha.5` 正式版 APK，無須解除安裝**，既有永久 BLE 配對金鑰、語言、主題與設定將完整保留。

---

## 2. S25 Ultra（手機）+ Tab S9（平板）短版實機驗收清單（對應規格 §12.7）

> **安全原則**：所有道路實測僅由乘客操作或於安全停車狀態進行。**Tab S9（Android 17 旗艦平板）之通過結果不能替代實體 Android 10 副廠車機驗收。**
> **核心限制提醒**：單 APK 內建合法 AA 接收端因 Google Automotive Link mTLS 憑證授權限制為 **`BLOCKED`**，故下方 AA 測試仍需另裝開源 Open Headunit；若僅選擇「原版 Google Maps 模式」則無需 Open Headunit。

1. **[ ] 直接覆蓋升級與配對保留**：於 S25 Ultra 與 Tab S9 直接覆蓋安裝 `alpha.5` 雙端 APK，確認無須卸載、無須重新 6 碼 SAS 配對，原有語言／主題／偏好完整保留，手機端 UI 無破壞。
2. **[ ] 單 APK 狀態確認（未安裝或停用 Open Headunit 情境）**：確認 YuaNav 清楚標示「AA Self-Mode 需外部 Open Headunit」且 Open Headunit 設定區塊自動停用並引導設定（零空殼假成功）；切換預設為「原版 Google Maps」時免裝 Open Headunit 即可自動啟動導航。
3. **[ ] 同屏地圖與大字面板（並排分割 + 修復版懸浮卡）**：
   - 於 Open Headunit 開啟「Share navigation with apps → YuaNav」與「Allow external configuration」，並於 AA 開發人員設定啟動 Headunit Server (`127.0.0.1:5277`)。
   - 於 Tab S9 設為「AA Self-Mode（並排分割）」並啟動導航，確認真實 AA Google Maps 與 YuaNav 200% 大字面板於橫向並排可見且皆可正常觸控。
   - 額外測試「大字懸浮卡」：授權「顯示在其他應用程式上層」並開啟，確認 Tab S9（Android 17）不再閃退或無畫面，且即時同步真實轉向、距離、路名與 ETA，結束導航或關閉權限後立即清除。
4. **[ ] 100% / 150% / 200% 地圖字體實測（同路線對照）**：
   - 於 YuaNav 車機設定 →「Open Headunit 連線與顯示設定」先點「讀取目前設定」，依序套用 AA 縮放目標 **100%（720p/160dpi）→ 150%（720p/240dpi）→ 200%（720p/320dpi + 開啟突破 HUIG 上限）**，每次重連 AA 後於同一段市區道路各截圖 1 張，確認地圖道路名稱與視野實際變化（並核對 200% 觸控與版面是否正常）。
5. **[ ] Open Headunit 常用設定實接生效**：在 YuaNav 內切換「僅導航語音（`maps-audio-only`）」、「30 / 60 FPS」、「H.264 / H.265」、「日夜模式即時同步」與「右駕」，點套用並重開 App／重連 AA，確認 Open Headunit 端設定真的同步寫入並生效。
6. **[ ] 預設模式一（AA Self-Mode）自動導航與真實抵達返回**：
   - 設預設模式為「AA Self-Mode」+ 開啟「收到後自動導航」與「抵達後自動返回（3 秒）」。
   - 從 S25 Ultra 原版 Google Maps 分享短程真實目的地（或模擬結束前最後一段），確認 Tab S9 **自動啟動導航不再重複跳選模式視窗**；真實抵達終點後 3 秒自動回 YuaNav 待命頁；再分享下一個目的地確認立即正常啟動且無重複開啟。
   - 驗證中途停紅燈、偏航重算或手動停止（STOP）時**不會誤判抵達**。
7. **[ ] 預設模式二（原版 Google Maps）自動導航與抵達返回**：
   - 設預設模式為「原版 Google Maps」並授權通知存取權限；由 S25 Ultra 分享目的地，確認自動啟動原版 Maps 導航。
   - 觀察抵達終點時：(a) YuaNav 是否正確辨識抵達；(b) Android 17 背景啟動限制（BAL）下是否允許直接回前景，或改以「已抵達 · 點此返回 YuaNav」通知安全備援（確認絕未殺死 Maps 或中斷音樂）。
8. **[ ] S25 Ultra 手機執行 Headunit APK 橫／直向零裁切驗證**：
   - （選測）於 S25 Ultra 安裝 `headunit` APK，檢查直向與橫向下的待機頁、設定頁與 200% 大字導航頁，確認頂列按鈕、文字與挖孔 insets 零裁切；如仍有特定裝置顯示倍率下的裁切，請回傳一張截圖與系統字體／螢幕縮放設定。
9. **[ ] 冷開機、手機離線與通話／音樂共存**：
   - 導航開始後將 S25 Ultra 切飛航模式／關螢幕 3–5 分鐘，確認 Tab S9 獨立持續導航；測試藍牙音樂／通話期間（開啟 `maps-audio-only`）音訊焦點與通話零中斷；重開機後確認 BLE 永久配對與預設模式保留（並核對 AA 17.4+ 冷開機後是否需手動重開 Headunit Server）。
10. **[ ] 公開倉庫免 PAT 匿名更新（待使用者授權轉 Public 後執行）**：
    - 確認 `hmy0901/YuaNav` 轉 Public 後，於雙端設定清除舊 PAT，不填任何 Token 點擊「立即檢查更新」，確認 `ALPHA` 頻道正確讀到 `v0.1.0-alpha.5` 且無 401/403/404。

---

## 3. 實體 Android 10 副廠車機專項要求（不可由 Tab S9 替代）

| 編號 | 實體 Android 10 車機必驗項目 | 為何不可用 Tab S9 替代 |
| :---: | :--- | :--- |
| **HU-01** | **真實系統能力盤點（無 GMS / 有 GMS 無 AA / 有 GMS+AA）**：檢查出廠 WebView Chromium 版本、硬體 H.264/HEVC `MediaCodec` 與是否僅內建 ZLink/TLink/CarLink（非官方 AA 發送端）。 | 副廠 Android 10 車機常缺 GMS/AA、搭載舊 Chromium 74–95 WebView 與客製低階 SoC，與旗艦平板差異極大。 |
| **HU-02** | **小尺寸低解析度實體觸控（800×480 / 1024×600 / 1280×720）**：驗證 150%/200% 字級與單視窗環境下修復版懸浮卡是否正常顯示且不擋系統狀態列或倒車顯影。 | 許多 Android 10 副廠車機不支援多視窗分割畫面，且實體觸控精度與 DPI 與 Tab S9 不同。 |
| **HU-03** | **實體 MCU 藍牙通話（HFP/A2DP/AVRCP）與音訊焦點共存**：實測車機原車藍牙通話、收音機／藍牙音樂與 YuaNav BLE + Open Headunit `maps-audio-only` 同時運作。 | 副廠車機由獨立 MCU 與客製藍牙晶片掌管 HFP/A2DP，與平板單晶片藍牙堆疊截然不同。 |
| **HU-04** | **冷開機／熄火斷電（ACC OFF/ON）與 AA Headunit Server 恢復**：驗證 ACC 斷電重啟後 BLE 待命自動恢復、預設模式保留，以及 Android 10 (AA 16.4+) 手動開啟 Headunit Server 流程。 | 平板無汽車 ACC 電源喚醒與車機休眠殺後台（OEM 白名單）行為。 |
| **HU-05** | **30 分鐘實車硬體效能與熱穩定**：於實體車機硬體 GPU 連續導航 30 分鐘，記錄真實 FPS、掉幀率、CPU、PSS、機身溫度與觸控延遲。 | 模擬器 SwiftShader 與旗艦 Tab S9 數據皆無法代表真實低階 Android 10 車機硬體散熱與解碼極限。 |
