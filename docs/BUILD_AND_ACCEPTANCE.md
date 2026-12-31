# YuaNav 建置、原地升級與實機驗收指南（`v0.1.0-alpha.8`）

---

## 1. 可重現建置與持久 Release 簽章（沿用 `alpha.2`–`alpha.7` 正式憑證）

```bash
export JAVA_HOME=/data/tools/jdk17
export ANDROID_HOME=/data/tools/android-sdk

# 1. 全 14 模組 99 項測試（25 套件）與雙端 lintVitalRelease
./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease --no-daemon

# 2. 正式簽章建置（讀取倉外 ~/.yuanav-signing/signing.properties，絕不提交至 Git）
./gradlew :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```

- **正式憑證 SHA-256 指紋**：`E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`
- **套件與版本**：`com.yuanav.headunit` / `com.yuanav.mobile`，`versionCode=8`，`versionName="0.1.0-alpha.8"`，直接覆蓋安裝或經公開匿名 OTA 升級，保留 BLE 配對、名稱、語言、主題與導航模式（自動清除舊無障礙偏好鍵）。
- **本版不再使用無障礙服務**：發布 APK 零 `AccessibilityService` 元件，僅需授權「通知存取」。

---

## 2. 停車時匿名通知診斷匯出步驟

1. 安全停車後開啟車機端 **設定 → 通知診斷**（預設關閉）。
2. 手動按 **開始診斷**（最多 5 分鐘，純 RAM 64 筆／32 KiB／15 分鐘留存）。
3. 啟動 Google Maps 測試導航數秒後按 **停止** → **匯出匿名診斷 JSON**（透過系統檔案選擇器存為 `yuanav-notification-diagnostics.json`，不上傳網路、不含真實路名／原始文字／座標／精確時間或距離）。
4. 完成後按 **一鍵清除**。

---

## 3. 實機驗收清單（V01–V13 / HU01–HU03，空白待填）

> **安全紅線**：所有道路實測僅由乘客操作或於安全停車狀態執行。**Tab S9（Android 17）不可替代實體 FYT Android 10 車機驗收。**

| ID | 測項 | 結果 |
| :---: | :--- | :---: |
| **V01** | S25 Ultra / Tab S9 `alpha.7 → alpha.8` 原地更新；配對、名稱、設定保留 | `[ ]` |
| **V02** | 無障礙未開啟／不存在，通知存取開啟，App 不要求無障礙且完成導航啟動 | `[ ]` |
| **V03** | 分享自動送達，不需 AA/OHU；連續 10 次去重／ACK | `[ ]` |
| **V04** | 左 Maps／右 YuaNav（One UI App Pair 一次性設定），首次與後續自動執行及比例 | `[ ]` |
| **V05** | Maps 首步已有指示時，YuaNav 是否取得真實方向、路名與距離，unknown 時匯出診斷 | `[ ]` |
| **V06** | 第一、第二、第三步是否可靠、路段距離與剩餘距離不混、Auto/1/2/3 適應 | `[ ]` |
| **V07** | ETA／目前道路真實，無捏造；「尚未取得轉彎資訊」顯示清楚 | `[ ]` |
| **V08** | 偏航及新目的地清除舊步驟，GPS／BLE／網路失效不誤判 | `[ ]` |
| **V09** | 真實抵達返回（全屏／右窗格／通知分開），下一筆正常 | `[ ]` |
| **V10** | 新 UI 美觀、第一轉彎夠大，日夜 100/150/200%、手機橫直、Tab S9 窄分割無裁切 | `[ ]` |
| **V11** | 雙端改名同步、免重配、離線重連、同名不串、系統名不變 | `[ ]` |
| **V12** | 熄屏／手機飛航、HFP/A2DP、懸浮卡真實更新與清除、冷啟動 | `[ ]` |
| **V13** | 免 PAT OTA 檢查下載安裝（區分匿名 API 下載與 App 內 OTA） | `[ ]` |
| **HU01** | FYT Android 10 BLE/MCU、冷啟動及音訊共存 | `[ ]` |
| **HU02** | FYT Maps 分割／左右／可讀性及新版 Maps 實際支援情況 | `[ ]` |
| **HU03** | FYT 真實路線、偏航、抵達、下一筆、30 分鐘 FPS／CPU／RAM | `[ ]` |
