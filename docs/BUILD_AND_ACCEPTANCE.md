# YuaNav 建置、原地升級與短版實機驗收指南（`v0.1.0-alpha.4`）

---

## 1. 可重現建置與持久 Release 簽章（沿用 `alpha.2` / `alpha.3` 正式憑證）

```bash
export JAVA_HOME=/data/tools/jdk17
export ANDROID_HOME=/data/tools/android-sdk

# 1. 執行全 14 模組 52 項自動化測試與雙端 lintVitalRelease
./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease --no-daemon

# 2. 建置正式簽章 APK（自動讀取倉外 ~/.yuanav-signing/signing.properties，絕不提交至 Git）
./gradlew :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```

### 原地升級確認（`alpha.3` 正式版 → `alpha.4` 正式版）
- **正式憑證 SHA-256 指紋**：`E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`（與 `alpha.2` / `alpha.3` 完全相同）。
- **套件與版本遞增**：`com.yuanav.headunit` 與 `com.yuanav.mobile` 維持原套件名，`versionCode` 由 `3` 升至 **`4`**（`versionName="0.1.0-alpha.4"`）。
- **安裝方式**：已在 S25 Ultra 與 Tab S9 安裝 `alpha.3` 正式版之使用者，**請直接覆蓋安裝 `alpha.4` 正式版 APK，無須解除安裝**，既有永久配對金鑰與獨立設定將完整保留。

---

## 2. S25 Ultra（手機）+ Tab S9（平板）短版實機驗收清單

> **安全原則**：道路實測僅由乘客操作或於安全停車狀態進行。此階段結果**僅代表 S25 Ultra + Tab S9，不能替代實體 Android 10 車機驗證**。

### 第一優先：原地升級、全新車機座艙 UI、手機 UI 保留與 BLE 回歸
1. **[ ] 原地覆蓋升級**：以 `yuanav-mobile-v0.1.0-alpha.4-release.apk` 與 `yuanav-headunit-v0.1.0-alpha.4-release.apk` 直接覆蓋 `alpha.3`，確認安裝成功、原 BLE 永久配對無須重新輸入 6 位數 SAS，且各自語言／主題／字級保留。
2. **[ ] 車機全新橫向座艙 UI（對照 alpha.3 回饋）**：
   - 於 Tab S9 檢查待機儀表板：確認低眩光深色座艙層級清晰、環境矩陣（GMS / Maps / AA / OHU）正確回報、無壓迫感或假地圖、54dp 精簡頂列與 2×2 大按鈕在橫向操作流暢。
   - 於 S25 Ultra 確認手機端維持 `alpha.3` 好評介面與分享流程無破壞。
3. **[ ] BLE 連結傳送與藍牙開關快速回歸**：從 S25 Ultra 原版 Google Maps 連續分享 3–5 個地點至 Tab S9，確認自動傳送且每筆只跳一次確認；關閉再開啟單端藍牙一次，確認免重配自動重連。

### 第二優先：Route D（本機 AA Self-Mode 外部橋接）與 Route F1 備援
4. **[ ] 選用 Route D 實機驗證（需 Tab S9 另裝 Android Auto 與 GitHub 版 Open Headunit）**：
   - 安裝 `andreknieriem/open-headunit`（GitHub Release）並於其設定 → Navigation →「Share navigation with apps」勾選 **YuaNav**。
   - 若 Tab S9 上 Android Auto 為 `17.4+`，先於 Android Auto 開發人員設定啟動 **Headunit Server (`127.0.0.1:5277`)**。
   - 於 S25 Ultra 分享 Google Maps 目的地至 Tab S9 → 點選「**本機 AA Self-Mode 啟動**」→ 確認 Tab S9 進入本機 Google Maps AA 車用介面，且切換至 YuaNav 導航工作區時右側面板顯示真實 AA Channel 10 轉向、距離、目標路名、目前道路與 ETA；結束導航後確認卡片自動回到平靜等待態（無殘留假資料）。
   - 將 S25 Ultra 切飛航／關螢幕 3 分鐘，確認 Tab S9 繼續使用自身 GPS 與網路獨立導航。
5. **[ ] Route F1 分割畫面與修復後之備援懸浮卡**：
   - 測試「分割畫面並排原版 Maps」與（選測）150% 大字懸浮輔助卡片（驗證 alpha.3 主題/執行緒崩潰已修復，不遮擋原版署名）。

### 第三優先：公開匿名更新器驗證
6. **[ ] 免 PAT 匿名更新檢查（倉庫轉 Public 後測試）**：
   - 於兩端設定 →「檢查版本更新」→ 先執行「**清除本機舊版 Private PAT**」→ 不輸入任何 Token 直接點「立即檢查更新」→ 預期於 `ALPHA` 頻道正確回報 `v0.1.0-alpha.4` 為最新，且切換 `BETA`/`STABLE` 頻道無 401/403 錯誤。
   - 若倉庫尚未切換 Public，應清楚提示私有倉庫需手動下載或輸入選用 PAT（不當機、不誤報）。

---

## 3. 實體 Android 10 副廠車機專項待驗收清單（不可用 Tab S9 替代）

- [ ] **HU-01（Android 10 環境診斷）**：安裝 `alpha.4` 後開啟設定 →「車機環境能力矩陣」，記錄實機是否具備官方 GMS / Maps / Android Auto（確認 ZLink/TLink 非 AA 發送端）、WebView Chromium 版本與硬體 H.264/HEVC `MediaCodec` 清單。
- [ ] **HU-02（Android 10 + AA 16.4+ 冷開機與熄火斷電）**：若實機具 GMS + AA + Open Headunit，驗證冷開機後手動開啟 Headunit Server (`127.0.0.1:5277`) 並執行 Route D Self-Mode 穩定度；若無 AA 則驗證 Route F1 分割／跳轉備援。
- [ ] **HU-03（BLE Peripheral MCU 與 HFP/A2DP/AVRCP 共存）**：驗證車機原生藍牙通話與藍牙音樂播放期間，YuaNav BLE GATT 傳送目的地零干擾（並確認 Open Headunit 停用 `ID_BTH` 與媒體音訊槽後不搶佔車機原生藍牙）。
- [ ] **HU-04（30 分鐘實車硬體效能與熱穩定）**：於實體車機硬體 GPU 連續導航 30 分鐘，實測真實 FPS、掉幀率、PSS 記憶體、CPU 溫度與熄火重啟恢復。
