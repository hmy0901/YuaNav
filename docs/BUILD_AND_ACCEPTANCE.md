# YuaNav 建置、原地升級與實機驗收指南（`v0.1.0-alpha.3`）

---

## 1. 可重現建置與持久 Release 簽章（沿用 `alpha.2` 憑證）

```bash
export JAVA_HOME=/data/tools/jdk17
export ANDROID_HOME=/data/tools/android-sdk

# 1. 執行全 14 模組 46 項自動化測試
./gradlew test --no-daemon

# 2. 建置正式簽章 APK（自動讀取倉外 ~/.yuanav-signing/signing.properties，不提交至 Git）
./gradlew :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```

### 原地升級確認（`alpha.2` 正式版 → `alpha.3` 正式版）
- **憑證 SHA-256 指紋**：`E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`（與 `v0.1.0-alpha.2` 正式版**完全一致**）。
- **版本遞增**：`com.yuanav.mobile` 與 `com.yuanav.headunit` 均維持原套件名稱，`versionCode` 由 `2` 升至 **`3`**（`versionName="0.1.0-alpha.3"`）。
- **安裝方式**：已在 S25 Ultra 與 Tab S9 安裝 `alpha.2` 正式版之使用者，**請直接安裝 `alpha.3` 正式版 APK 進行原地覆蓋更新，無須解除安裝**，既有永久配對金鑰與設定將自動保留（已在 Android 10 模擬器實測通過）。

---

## 2. S25 Ultra（手機）+ Tab S9（平板）短版實機驗收清單

> **安全原則**：道路測試僅由乘客操作或於安全停車後進行，避免駕駛分心。此階段結果**僅代表 S25 Ultra + Tab S9，不能替代實體 Android 10 車機驗證**。

### 第一優先：藍牙開關修復、10 次分享、全新 UI 與獨立語言
1. **[ ] 原地升級驗證**：直接以 `yuanav-mobile-v0.1.0-alpha.3-release.apk` 與 `yuanav-headunit-v0.1.0-alpha.3-release.apk` 覆蓋既有 `alpha.2` 正式版，確認安裝成功且既有配對仍存在。
2. **[ ] 藍牙開關自動重連修復（核心修復驗收）**：
   - 關閉再開啟 **S25 Ultra 單端藍牙 5 次** → 每次等待狀態由「藍牙已關閉」恢復為「已配對 · 免重配就緒」後從 Google Maps 分享地點 → 預期 **0 次要求 6 位數重新配對**。
   - 關閉再開啟 **Tab S9 單端藍牙 5 次** → 每次確認平板頂部由「藍牙已關閉」→「藍牙恢復中…」→「BLE v2 待命」後由手機分享 → 預期 **0 次重新配對**。
   - **雙端同時關閉再以不同順序重開藍牙 3 次** → 再次分享 → 預期靜默自動送達並收到加密 ACK。
3. **[ ] 連續 10 次分享與單次接收驗證**：從手機原版 Google Maps 連續分享 10 個不同地點 → 預期每次自動傳送成功、**0 次重配**、平板每筆**恰好只跳一次**確認對話框。
4. **[ ] 雙端全新 Material 3 UI 與獨立語言／主題／字體**：
   - 於手機與平板設定分別獨立切換語言（例如手機設「繁體中文（台灣）」、平板設「English」或「简体中文」）、切換深淺主題與字體大小（100% / 125% / 150%）→ 確認切換後**配對未遺失、BLE 服務不中斷**且介面無裁切。

### 第二優先：同畫面導航輔助、網頁預覽、字體、通話共存與更新
5. **[ ] 同畫面導航輔助（A3 分割畫面／A4 大字懸浮）**：
   - 於 Tab S9 收到目的地後選擇「同畫面輔助／並排原版 Maps」：測試多視窗並排原版 Google Maps，以及（選測）授權「通知存取」與「顯示在其他應用程式上層」開啟 150% 大字懸浮輔助卡片，確認即時反映原版 Maps 轉彎距離且不遮擋原版署名與按鈕。
6. **[ ] Google Maps 網頁預覽（選用實驗）**：
   - 於 Tab S9 開啟「Google Maps 網頁預覽」，驗證路線預覽顯示、HTML `textZoom`（100% vs 150%）與桌面版切換，並觀察點擊「開始導航」時是否出現「偵測到網頁嘗試跳轉至原版 Google Maps」提示（驗證網頁非即時語音逐向導航）。
7. **[ ] 手機關螢幕、通話／音樂共存與解除配對 Fail-Closed**：
   - Tab S9 導航中將 S25 Ultra 關閉螢幕 3 分鐘並撥打一通電話，確認平板持續獨立導航且藍牙通話／媒體無干擾。
   - 雙端重開機後分享一次確認免重配；最後於平板解除配對測試 Fail-Closed 拒收，再重新配對恢復。
8. **[ ] Private GitHub 更新檢查**：於兩端設定 →「檢查 Private GitHub 版本更新」，確認無 PAT 時顯示手動備援（或以唯讀 PAT 驗證 `v0.1.0-alpha.3` 為最新版）。

---

## 3. 實體 Android 10 車機專項待驗收清單（不可用 Tab S9 替代）

- [ ] **HU-01（Android 10 BLE MCU 與藍牙開關）**：實體車機 MCU 是否支援原生 BLE Peripheral + ScanResponse hint 與車機熄火斷電／藍牙重開後自動恢復；若不支援則驗證 LAN v2 備援。
- [ ] **HU-02（HFP / A2DP / AVRCP 音訊共存）**：車機原生藍牙通話與藍牙音樂同時使用下，BLE GATT 零干擾且不依賴 Android Auto。
- [ ] **HU-03（Android 10 舊版 WebView 實況）**：檢查該車機 `Android System WebView` 版本（若停留在出廠 Chromium 74 且無法更新，則使用 A3 分割畫面／A4 大字輔助／原版 Maps 跳轉，避免使用 Web 預覽）。
- [ ] **HU-04（30 分鐘實車硬體效能）**：實體車機硬體 GPU 連續 30 分鐘導航之真實 FPS、掉幀率、CPU／PSS 記憶體、發熱與熄火斷電恢復。
