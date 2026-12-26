# YuaNav 建置說明、安裝與實機驗收指南

## 1. 環境需求

- **作業系統**：Debian GNU/Linux 13 (trixie) 或相容 Linux / macOS / Windows
- **JDK**：OpenJDK 17（例如 Temurin 17）
- **Android SDK**：
  - `platforms;android-37.0`（Android 17）
  - `build-tools;37.0.0`
  - `platforms;android-29`（Android 10 目標相容與測試）
- **建置工具**：內建 Gradle Wrapper (`./gradlew`，固定 Gradle `9.3.1`、AGP `9.1.1`、Kotlin `2.2.10`）

## 2. 可重現建置指令

```bash
export JAVA_HOME=/data/tools/jdk17
export ANDROID_HOME=/data/tools/android-sdk

# 1. 執行所有模組單元測試與 Robolectric 多解析度 UI 測試
./gradlew test --no-daemon

# 2. 建置車機端與手機端 APK（目前採開發簽章，見下方說明）
./gradlew :headunit:assembleDebug :mobile:assembleDebug --no-daemon

# 3. 計算 APK SHA-256 校驗碼
sha256sum headunit/build/outputs/apk/debug/headunit-debug.apk \
          mobile/build/outputs/apk/debug/mobile-debug.apk
```

> **簽章說明**：本 `v0.1.0-alpha.1` 預覽版因未配置正式發行私鑰（Release Keystore），採用開發簽章（Debug Signing）。請勿假設可直接覆蓋升級未來正式簽章版本；安裝正式簽章版前需先移除開發簽章版。

## 3. 安裝步驟（ADB 僅用於開發安裝，非運行依賴）

1. **車機端（Android 10 / API 29 以上）**：
   - 安裝 `yuanav-headunit-v0.1.0-alpha.1-debug.apk`（可由 USB 隨身碟透過車機檔案管理員直接安裝，或開發期以 `adb install -r` 安裝）。
   - 開啟「YuaNav 車機導航」，依提示授予位置（GPS）與藍牙權限。
2. **手機端（Android 10 至 Android 17 / API 29–37）**：
   - 安裝 `yuanav-mobile-v0.1.0-alpha.1-debug.apk`。
   - 依提示授予 BLE 掃描與連線權限（Android 12+ 為 `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT`，Android 10–11 為位置與藍牙權限；若使用 LAN 備援且為 Android 17，則需允許「區域網路存取權限 `ACCESS_LOCAL_NETWORK`」）。

## 4. 實機驗收檢核表（需實體 Android 10 車機 + Android 手機）

> **誠實聲明**：以下實體硬體與通話共存項目於無實體車機的 Linux 開發環境中**標記為待實機驗證（Pending Real Hardware Verification）**，請依序執行並勾選：

- [ ] **V-01 BLE GATT 配對與 SAS 核對**：於手機端點「掃描 BLE 車機並配對」，核對手機與車機顯示相同 6 位數 SAS 安全碼後點擊授權；重啟 App 後確認已授權裝置仍保存於清單（Android Keystore 加密保存）。
- [ ] **V-02 通話與音樂零干擾（HFP / A2DP / AVRCP 共存）**：於手機連線車機藍牙播音樂與撥打藍牙通話期間，從 Google Maps 分享地點至 YuaNav 並送往車機，確認音樂與通話路由完全不中斷、不切音訊通道。
- [ ] **V-03 Google Maps 原生分享原樣傳輸**：於手機原版 Google Maps 選取任一地點或路線 ->「分享」->「傳送到 YuaNav 車機」-> 確認車機收到後能展開 `maps.app.goo.gl` 並顯示正確目的地名稱/座標（未誤判為地圖中心）。
- [ ] **V-04 車機獨立運作與手機斷線容錯**：於導航啟動後關閉手機藍牙或將手機帶離車室，確認車機仍可使用自身 GPS 與網路繼續導航。
- [ ] **V-05 背景接收通知確認（BAL 合規）**：將車機端 YuaNav 退到背景，從手機送出新連結，確認車機收到高優先系統通知且點擊後彈出確認對話框（不觸發 Android 10+ 背景啟動例外崩潰）。
- [ ] **V-06 車機 MCU 不支援 BLE Peripheral 之 LAN 備援**：若車機設定診斷頁回報「不支援 BLE Peripheral 廣播」，改啟用 LAN 備援模式（UI 明確標示非 BLE 原始需求），以同區域網 IP 完成 ECDH 配對與加密傳送。
- [ ] **V-07 實體車機螢幕比例與夜間可讀性**：確認 65/35 預設分割與 55/45、75/25 切換正常，日夜模式高對比清晰，且模擬導航模式下「模擬導航」橫幅與地圖署名皆不可被裁切移除。
