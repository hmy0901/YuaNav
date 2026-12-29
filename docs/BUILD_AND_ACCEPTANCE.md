# YuaNav 建置、原地升級與精簡實機驗收指南（`v0.1.0-alpha.6`）

---

## 1. 可重現建置與持久 Release 簽章（沿用 `alpha.2`–`alpha.5` 正式憑證）

```bash
export JAVA_HOME=/data/tools/jdk17
export ANDROID_HOME=/data/tools/android-sdk

# 1. 執行全 14 模組 75 項自動化測試（20 測試套件）與雙端 lintVitalRelease
./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease --no-daemon

# 2. 建置正式簽章 APK（自動讀取倉外 ~/.yuanav-signing/signing.properties，絕不提交至 Git）
./gradlew :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```

### 原地升級確認（`alpha.5` 正式版 → `alpha.6` 正式版）
- **正式憑證 SHA-256 指紋**：`E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`（與 `alpha.2`–`alpha.5` 完全一致）。
- **套件與版本遞增**：`com.yuanav.headunit` 與 `com.yuanav.mobile` 維持原套件名，`versionCode` 由 `5` 升至 **`6`**（`versionName="0.1.0-alpha.6"`）。
- **安裝方式**：已在 S25 Ultra 與 Tab S9 安裝 `alpha.5` 之使用者，**請直接覆蓋安裝 `alpha.6` 雙端 APK，無須解除安裝**。既有 BLE 永久配對、語言、主題與 Open Headunit 設定完整保留；系統會執行**一次性遷移**將預設導航模式由舊 AA 切換至「原版 Google Maps 分割畫面」並顯示一次性提示（仍可隨時手動切回 AA 實驗模式）。

---

## 2. 精簡實機驗收清單（S25 Ultra + Tab S9，零 AA 開發娛樂主機）

> **安全紅線**：所有道路實測**僅由乘客操作或於安全停車狀態執行**；絕不在行駛中調整系統設定、展開路線步驟或截圖。**Tab S9（Android 17）不可替代實體 Android 10 副廠車機驗收。**

1. **[ ] T01 / T02 原地覆蓋升級與零 AA 依賴**：直接以 `alpha.6` 覆蓋 S25 Ultra 與 Tab S9 上的 `alpha.5`，確認免重配 SAS、顯示一次性 AA→Maps 遷移橫幅、設定頁 AA 實驗區預設收合，且**無須開啟 AA 開發娛樂主機、無須 Open Headunit**。
2. **[ ] T03 / T04 原版 Google Maps 分割畫面（左 Maps / 右 YuaNav）**：
   - 於 Tab S9 授權 YuaNav「通知存取權」（僅讀 Google Maps）；建議透過 One UI 一次建立「左 Google Maps + 右 YuaNav」App Pair（或從 YuaNav 點「啟動原版 Maps 分割畫面」）。
   - 由 S25 Ultra 分享 1 筆測試目的地，確認 Tab S9 自動開啟左側原版 Maps 導航且右側 YuaNav 自動進入純右窗格大字面板並顯示實際分割比例（`Maps ~50–65% / YuaNav ~35–50% (R)`），不重複啟動。
3. **[ ] T05 / T06 / T08 即時第 1–3 轉彎、目前道路與 ETA**：
   - 真實短程導航中（乘客觀察），核對右側第 1 轉彎箭頭、距離與路名是否與左側 Maps 同步且免捲動完整可見，缺漏欄位不猜測。
   - （選測第 2/3 轉彎）開啟設定內「Google Maps 無障礙被動讀取（選用）」並同意明確告知對話框：觀察 Maps 畫面出現「接著」副標時是否顯示第 2 轉彎；**停車狀態下**手動點開 Maps 步驟清單確認第 2/3 轉彎帶正確距離基準（「前轉後 …」）顯示，且 YuaNav 絕不自動操作介面。
4. **[ ] T07 偏航與重規劃清除**：刻意走替代路段觸發 Google Maps 重新規劃，確認右側立即清空舊第 2/3 轉彎（絕不顯示過期轉向），重算完成後才更新。
5. **[ ] T09 同路線 100 / 150 / 200% 路名可讀性實拍（停車操作）**：
   - 固定同一條市區道路與 60:40 分割比例，依序對照：(a) 系統預設 + 右側 100%；(b) 調高系統字體大小 + 右側 150%；(c) 調高系統「螢幕縮放」 + 右側 200%（記錄 Maps 路名像素字高變化與視野縮減，測畢調回預設復原）。
6. **[ ] T11 / T12 / T13 安全抵達自動返回與誤判防護**：
   - 確認停紅燈、塞車、偏航或關閉通知皆**不會誤判抵達**；
   - 真正抵達終點後觀察右側是否 3 秒倒數回待機清場（不殺 Maps、不中斷音樂）；再從 S25 Ultra 分享第 2 筆目的地，確認立即順暢開跑且零重複 Maps 視窗。
7. **[ ] T14 / T18 BLE 10 次分享、藍牙開關與手機離線續航**：雙端切換藍牙 off/on 後連續分享並去重；開導航後 S25 Ultra 切飛航模式 3 分鐘確認 Tab S9 獨立續航且通話／音樂零干擾。
8. **[ ] T10 / T15 / T16 響應式、Android 17 BAL 與備援懸浮卡**：確認 S25 Ultra 直／橫向與 Tab S9 挖孔 insets 零裁切；測試撤回通知權限、鎖屏與全螢幕下備援懸浮卡顯示與安全清除。
9. **[ ] T20 公開化與匿名免 PAT 更新（待使用者拍板選項 A/B 後執行）**：倉庫切為 Public 後清除舊 PAT，於雙端點「立即檢查更新」確認 `ALPHA` 頻道免 Token 讀取 `v0.1.0-alpha.6`。

---

## 3. 實體 Android 10 副廠車機專項要求（不可由 Tab S9 替代）

- **HU-01 Maps 版本檢查**：確認實體 Android 10 車機已更新至現行 Google Maps（如本版模擬器實證，2019 年出廠 `10.16.7` 會受阻於 Google 強制升級牆）。
- **HU-02 單視窗降級驗證**：於不支援多視窗的 `800×480` / `1024×600` 車機確認自動降級為全螢幕 Maps + 備援大字懸浮卡，不遮擋狀態列或倒車顯影。
- **HU-03 原車 MCU 藍牙通話／音樂共存**：實測 HFP/A2DP/AVRCP 與 YuaNav BLE 同時運行。
- **HU-04 ACC 熄火冷開機恢復**：驗證斷電重啟後 BLE 待命、通知監聽與偏好保留。
- **HU-05 30 分鐘硬體效能**：記錄實體車機 GPU FPS、掉幀、CPU、PSS 與溫度。
