# YuaNav 建置、原地升級與實機驗收指南（`v0.1.0-alpha.7`）

---

## 1. 可重現建置與持久 Release 簽章（沿用 `alpha.2`–`alpha.6` 正式憑證）

```bash
export JAVA_HOME=/data/tools/jdk17
export ANDROID_HOME=/data/tools/android-sdk

# 1. 執行全 14 模組 98 項自動化測試（25 測試套件）與雙端 lintVitalRelease
./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease --no-daemon

# 2. 建置正式簽章 APK（自動讀取倉外 ~/.yuanav-signing/signing.properties，絕不提交至 Git）
./gradlew :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```

### 原地升級確認（`alpha.6` 正式版 → `alpha.7` 正式版）
- **正式憑證 SHA-256 指紋**：`E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`（與 `alpha.2`–`alpha.6` 完全一致）。
- **套件與版本遞增**：`com.yuanav.headunit` 與 `com.yuanav.mobile` 維持原套件名，`versionCode` 由 `6` 升至 **`7`**（`versionName="0.1.0-alpha.7"`）。
- **安裝方式**：直接覆蓋安裝或經公開匿名 OTA 升級，無須解除安裝；既有 BLE 永久配對、語言、主題、預設導航模式與設定完整保留。

---

## 2. 實機驗收清單（V01–V13，空白待填，絕不預先勾選）

> **安全紅線**：所有道路實測**僅由乘客操作或於安全停車狀態執行**；絕不在行駛中調整系統設定、展開路線步驟或截圖。**Tab S9（Android 17）不可替代實體 Android 10 FYT 副廠車機驗收。**

| ID | 驗收項目 | 結果 |
| :---: | :--- | :---: |
| **V01** | S25 Ultra 與 Tab S9 從 `alpha.6` 原地 OTA／覆蓋，版本 `7`、配對和設定保留 | `[ ]` |
| **V02** | 兩端各改名後對端立即同步，系統藍牙名稱不變、0 次重新 SAS | `[ ]` |
| **V03** | 離線改名；藍牙關開、App 重開、兩端重開機後名稱／配對正確 | `[ ]` |
| **V04** | 兩台 peer 同名、預設車機選擇正確；連續分享 10 次每筆恰一個接收及 ACK | `[ ]` |
| **V05** | 原版 Google Maps 左側／YuaNav 右側；新 session 自動進分割或一次性設定（記錄操作步數） | `[ ]` |
| **V06** | 不啟動開發娛樂主機、不需 OHU、不用 AA 即可收件自動開始 Google Maps | `[ ]` |
| **V07** | 同場景地圖路名 100/150/200% 實際可讀性、比例、轉彎口清晰（無支援就記錄） | `[ ]` |
| **V08** | 依真實來源顯示 1–3 轉彎（測試 `Auto / 1 / 2 / 3`），第一個最大且距離／路名／ETA 正確；後續未知不填 | `[ ]` |
| **V09** | 偏航／改目的地後舊序列清除且只顯示新指令；GPS／網路／BLE 斷線不誤判抵達 | `[ ]` |
| **V10** | 真正抵達後返回主畫面（全屏／右窗格／通知備援分開），下一筆可自動導航 | `[ ]` |
| **V11** | 手機熄屏／飛航後平板獨立導航；通話／音樂共存不干擾 | `[ ]` |
| **V12** | 手機橫直向、Tab S9 窄分割、高字體／語言／深淺色無裁切，懸浮卡即時與清除 | `[ ]` |
| **V13** | 公開 Repo 免 PAT 檢查更新、下載及合法安裝（區分服務端匿名驗證與裝置 OTA） | `[ ]` |

### 實體 Android 10 FYT 副廠車機專項（HU01–HU03，不可由 Tab S9 替代）

| ID | 驗收項目 | 結果 |
| :---: | :--- | :---: |
| **HU01** | FYT Android 10 真實 BLE Peripheral／MCU、藍牙音訊共存／車機冷啟動恢復 | `[ ]` |
| **HU02** | FYT 真正分割／比例／道路名稱可讀性（並確認 Google Maps 已更新非舊版 `10.16.7`） | `[ ]` |
| **HU03** | FYT 真實導航資料／偏航／抵達／下一任務、30 分鐘 CPU／RAM／GPU FPS／掉幀 | `[ ]` |
