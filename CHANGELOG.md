# Changelog

All notable changes to YuaNav will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0-alpha.2] - 2026-12-27 (Private Prerelease — 配對／自動傳送修復、持久簽章與 Private 更新機制；Google 內建真實導航受授權阻塞)

### Fixed (P0-A: 根治「每次傳送都要重新六位數配對」)
- **Wire Protocol v2 永久應用層信任身分（ADR-005）**：
  - 根因定位並修復 alpha.1 五大成因：(1) 以會輪換的 BLE RPA MAC 作為主鍵、(2) 重連重用靜態 AES-GCM 金鑰並重設 `txCounter = 1` 觸發防重放拒收、(3) 未區分首次 SAS 與後續靜默雙向驗證、(4) 首次配對缺少雙端確認提交、(5) BLE GATT `requestMtu`/`discoverServices`/`writeCharacteristic` 未序列佇列化。
  - 新增穩定應用層 `LocalDeviceIdentityStore`（128-bit UUID，跨重啟／強關／重開機保留），車機於 BLE ScanResponse 廣播隱私保護之 6-byte SHA-256 `identityHint`（`0x594E`），抗 BLE RPA MAC 輪換。
  - 首次配對執行一次 6 位數 SAS 核對與雙端原子 `PAIR_COMMIT` / `PAIR_COMMIT_ACK`，以 Android Keystore AES-256-GCM 同步 `commit()` 保存 32-byte 長期 `masterPairKey`。
  - 後續連線全自動執行 `SESSION_AUTH_INIT` / `SESSION_AUTH_RESP` / `SESSION_AUTH_CONFIRM`（全新臨時 ECDH P-256 + 新 16-byte nonce + HMAC-SHA256 雙向身分證明），衍生全新前向保密 AES-256-GCM 會話金鑰，**零重複 SAS 提示**；未授權、同名冒充、金鑰變更或單端清除資料皆嚴格 **Fail-Closed** 拒絕。
  - 修正 Samsung S25 Ultra / Android 13–17 BLE GATT 佇列序列（`requestMtu -> onMtuChanged -> discoverServices -> CCCD` 與 `onCharacteristicWrite` 回呼等待）。
  - LAN 備援同步升級至 Wire Protocol v2（維持「非 BLE 原始需求」明確標示）。

### Added (P0-B / P0-C / P0-D / P1)
- **P0-B 分享後自動傳送與待傳佇列**：
  - 支援設定「預設車機」與「Google Maps 分享後自動傳送」開關（預設開啟；多部車機未指定預設時不靜默猜測）。
  - 僅在收到車機真實加密 ACK 後才顯示成功並提供「返回 Google Maps」按鈕；車機暫時不可達時納入 `BoundedPendingShareQueue`（最多 5 筆、10 分鐘自動過期、同內容去重、可手動重試或取消）。
  - 車機端在導航進行中收到新分享連結時顯示明確「是否替換目的地」確認，不無提示覆蓋既有路線。
- **P0-C 真實 Google 導航整合研究與原型（`docs/research/alpha.2/` + ADR-007）**：
  - 查核 2026-12-27 最新官方文件，明確區分 R1-A（Navigation SDK 技術可行但受商業資格、信用卡帳單與 AGPL 專有連結阻塞）、R1-B（Maps SDK + Routes API 組合即時逐向導航為 ToS 明文禁止）、R2（公開 2D 光柵 / 企業車用向量合約）與 R3（Android 10 禁止第三方 VirtualDisplay 劫持；公開 Intent 移交與通知輔助合規）。
  - 新增預設停用之 R1-A `GoogleNavigationSdkContract` 契約與 `NavInfo` -> `NavigationSnapshot` 映射原型及單元測試。
  - 強化 R3-B **「Google Maps 輔助模式（非 YuaNav 內建真實導航）」**：支援繁中（台灣）與英文匿名化通知格式、45 秒資料時效過期自動清除與 `onNotificationRemoved()` 即時清除，不捏造缺漏欄位或方向。
- **P0-D 車機原生 UI 誠實與可讀性強化**：
  - 啟動進入乾淨待命模式（`IDLE`），僅由使用者明確選擇才進入「模擬導航」，絕不在真實導航或輔助模式失效時悄悄切換為模擬導航。
  - 強化長道路名（繁中／英文）與特大字體雙行換行防裁切，通過 1024×600 / 1280×720 / 1920×720 多解析度回歸測試。
- **P1 正式持久 Release 簽章（ADR-006）**：
  - `versionCode` 升至 `2`、`versionName` 升至 `0.1.0-alpha.2`（保留原有 `com.yuanav.headunit`、`com.yuanav.mobile`）。
  - 建立獨立於倉庫外之持久 RSA-4096 Release Keystore（憑證指紋 `E6:D5:86:...`），同步提供一次性開發簽章過渡包（`*-debug-transition.apk`）並清楚標示遷移與備份指引。
- **P1 新增共享 `:updater` 模組（Private GitHub 版本更新）**：
  - 支援 Stable / Beta 頻道、SemVer 2.0 排序、Android Keystore 加密保存使用者自備唯讀 PAT（無 PAT 則提示手動下載，不改 Public）、跨主機重導自動剝除 `Authorization` 標頭。
  - 強制校驗 `SHA256SUMS.txt`、APK `applicationId`、單調遞增 `versionCode`（擋降級）、`minSdk` 與簽章憑證相容性（擋錯簽章與損毀檔），由 Android 官方安裝器經使用者確認安裝，且行駛／導航中不跳出更新提示。

### Known Limitations (Honest Disclosure)
- **Google 內建真實導航仍未完成（BLOCKED）**：受限於免費／免帳單／非商業授權限制，本版尚未在 YuaNav 前景內建真實 Google 導航；真實免費導航仍由原版 Google Maps Intent 移交或「Google Maps 輔助模式」提供。
- 實體 S25 Ultra + Tab S9 連發 10 次與重開機驗證、以及實體 Android 10 車機 MCU BLE／通話共存／硬體 GPU FPS 皆列於驗收手冊待實機確認。

---

## [0.1.0-alpha.1] - 2026-12-26 (Initial PoC Private Prerelease)
- 初版 11 模組專案、P0 授權與架構研究（ADR-001~004）、Wire Protocol v1、BLE/LAN、安全連結解析、`route-filter` 拓撲過濾、`YuaNavMapView` 硬體加速 Canvas 渲染器與開發簽章 APK。
