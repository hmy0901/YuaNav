# YuaNav 建置、簽章遷移、Private 更新與實機驗收指南（`v0.1.0-alpha.2`）

---

## 1. 建置指令與持久 Release 簽章說明

### 1.1 環境與可重現建置
```bash
export JAVA_HOME=/data/tools/jdk17
export ANDROID_HOME=/data/tools/android-sdk

# 1. 執行全部 12 個模組之 35 項自動化單元／整合／Robolectric UI 測試
./gradlew test --no-daemon

# 2. 建置正式持久簽章 APK（會自動讀取 ~/.yuanav-signing/signing.properties 或環境變數 YUANAV_SIGNING_PROPS）
./gradlew :headunit:assembleRelease :mobile:assembleRelease --no-daemon

# 3. 建置開發簽章過渡 APK（僅供與 alpha.1 debug 同簽章測試比對）
./gradlew :headunit:assembleDebug :mobile:assembleDebug --no-daemon
```

### 1.2 簽章憑證指紋與從 `alpha.1` 遷移須知（重要！）

| 套件類型 | 檔案命名 | `applicationId` | `versionCode` | 憑證 SHA-256 指紋 | 適用情境 |
| :--- | :--- | :--- | :---: | :--- | :--- |
| **正式持久簽章包（建議安裝）** | `yuanav-*-v0.1.0-alpha.2-release.apk` | `com.yuanav.headunit` / `com.yuanav.mobile` | `2` | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | **所有未來版本可原地更新並保留配對與設定**。若裝置已安裝 alpha.1 debug 版，因簽章不同需**先手動解除安裝 alpha.1**（舊資料會清除）再安裝此包。 |
| **開發簽章過渡包（僅供比對）** | `yuanav-*-v0.1.0-alpha.2-debug-transition.apk` | 同上 | `2` | `1E:E0:DB:AA:58:26:46:9B:F9:DA:42:18:E7:F4:D6:4E:AB:E4:32:D9:B0:6D:99:2D:63:64:29:17:16:71:FF:B8` | 與 alpha.1 使用同把本機 debug 簽章（`~/.config/.android/debug.keystore`），經 Android 10 模擬器實測可原地覆蓋 `alpha.1`；**不建議作為長期主力版**，未來正式版仍須切換至 Release 簽章。 |

### 1.3 持久 Release Keystore 安全保存與備份指引
- Keystore 位於本機受限目錄 `/home/mikeyuan/.yuanav-signing/yuanav-release.jks`（目錄 `0700`、檔案 `0600`），配套設定為 `/home/mikeyuan/.yuanav-signing/signing.properties`，**絕未提交至 GitHub、絕未打包進 APK、亦未輸出密碼至日誌**。
- **備份建議**：請使用者以離線加密方式（例如加密隨身碟或密碼管理器附件）備份 `/home/mikeyuan/.yuanav-signing/`，並妥善保管存取權限。若遺失此 keystore，未來將無法原地更新已安裝的 Release 簽章版。

---

## 2. Private GitHub App 內更新設定（Mobile & Headunit 共用）

1. 開啟手機端「檢查更新 (GitHub Private)」或車機端「設定與連線 → 檢查 Private GitHub 版本更新」（導航進行中系統會自動封鎖更新提示以保行車安全）。
2. **選擇頻道**：
   - `Beta`：接收 `alpha`、`beta`、`rc` 與 `stable`（畫面會明確標示測試版）。
   - `Stable`：僅接收正式版（自動過濾所有 prerelease）。
3. **Private 倉庫唯讀授權（二選一，絕不公開倉庫）**：
   - **方法 A（App 內驗證下載）**：至 GitHub 建立一把 Fine-grained Personal Access Token，僅限定單一倉庫 `hmy0901/YuaNav` 且只勾選最小權限 `Contents: Read-only`（與自動包含的 `Metadata: Read-only`），貼入 App 後將以 **Android Keystore AES-256-GCM** 加密保存，隨時可一鍵撤銷。
   - **方法 B（免 PAT 手動備援）**：不輸入任何 Token，點「手動開啟 Private Releases 頁面」透過瀏覽器登入 GitHub 下載 APK。
4. App 下載後會自動核對 `SHA256SUMS.txt`、套件名稱、`versionCode` 單調遞增（防降級）及憑證指紋相容性，全數通過後才開啟 Android 官方安裝確認畫面。

---

## 3. S25 Ultra（手機）+ Tab S9（平板）簡短實機驗收清單

> **安全提醒**：任何道路實測皆須由乘客操作或停車後進行，避免駕駛分心。此階段驗收**僅代表 S25 Ultra + Tab S9 實機結果，不冒充實體 Android 10 車機驗收**。

1. **[ ] 步驟 1 — 一次性簽章遷移安裝**：
   - 於 S25 Ultra 與 Tab S9 手動解除安裝 `alpha.1`（已知會清除舊測試設定），改安裝 `yuanav-mobile-v0.1.0-alpha.2-release.apk`（手機）與 `yuanav-headunit-v0.1.0-alpha.2-release.apk`（平板）。
   - 核對兩端啟動正常、平板預設進入「待命模式」（未自動啟動模擬導航）。
2. **[ ] 步驟 2 — 首次永久配對（僅此一次六位數）**：
   - 平板授予藍牙與位置權限並確認頂部顯示 `BLE v2 待命`。
   - 手機點「首次掃描 BLE 車機配對」→ 選擇 Tab S9 → 雙端核對相同 6 位數 SAS 後均點「確認授權」→ 手機清單顯示 `★預設 [BLE GATT v2]`。
3. **[ ] 步驟 3 — 連續分享 10 次免重配對與自動傳送**：
   - 開啟手機原版 Google Maps，連續選取 **10 個不同地點／路線** →「分享」→「傳送到 YuaNav 車機」。
   - 預期：每次皆自動靜默驗證並於數秒內顯示「傳送成功！已收到車機加密 ACK（無須重新配對）」，**0 次再跳出六位數 SAS**，每筆只彈出一次車機確認對話框。
4. **[ ] 步驟 4 — 強關 App、藍牙開關與雙端重開機持久化**：
   - 分別滑掉並強制停止兩端 App、關閉再開啟藍牙、以及雙端重開機後重新開啟平板 YuaNav。
   - 再次從手機 Google Maps 分享地點 → 預期**無須重新配對**即可靜默自動送達並收到 ACK。
5. **[ ] 步驟 5 — 解除配對與安全 Fail-Closed 驗證**：
   - 在平板「設定 → 管理已永久配對手機」解除 S25 Ultra 配對 → 手機再分享一次 → 預期手機立即收到「車機信任憑證已失效，需重新配對」提示（不會靜默繞過）。完成後重新配對一次恢復。
6. **[ ] 步驟 6 — 導航移交、Google Maps 輔助模式與關螢幕／通話共存**：
   - 平板點「以原版 Google Maps 導航（官方備案）」確認順利導航；關閉手機螢幕 3 分鐘並撥打一通電話，確認平板持續獨立導航且通話／媒體音訊正常無干擾。
   - （選測）於平板開啟系統「通知存取權」，以分割畫面並排原版 Google Maps 與 YuaNav，確認 YuaNav 顯示橘色「Google Maps 輔助模式」橫幅、即時顯示通知提供之距離／下一步且不捏造缺失欄位，結束導航後自動清除。
7. **[ ] 步驟 7 — 模擬導航 PoC 與 Private 更新檢查**：
   - 平板手動點「啟動模擬」確認永久紅底「模擬導航」標示、65/35 分割、日夜切換、大字體不裁切。
   - 兩端點「檢查更新 (GitHub Private)」確認無 PAT 時顯示手動備援提示（或輸入唯讀 PAT 驗證顯示已是最新版）。

---

## 4. 實體 Android 10 車機專項待驗收清單（不可用 Tab S9 替代）

- [ ] **HU-01**：Android 10 (API 29) 車機 MCU 原生 BLE Peripheral 廣播能力（含 ScanResponse 6-byte hint 支援度；若不支援則驗證 LAN 備援標示與自動重連）。
- [ ] **HU-02**：實體車機藍牙通話（HFP）與藍牙音樂（A2DP / AVRCP）同時連線下與 BLE GATT 共存零干擾（不依賴 Android Auto）。
- [ ] **HU-03**：實體車機硬體 GPU 連續 30 分鐘導航之真實 FPS（15–30 FPS 目標）、掉幀率、CPU／RAM 曲線與熄火斷電重啟恢復。
