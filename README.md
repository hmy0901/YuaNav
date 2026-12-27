# YuaNav

> **版本狀態（`v0.1.0-alpha.2` Private Prerelease）**
> - **本版核心修復**：徹底根治 alpha.1「每次傳送都要重新六位數配對」問題（Wire Protocol v2 永久應用層身分 + 靜默雙向驗證重連 + BLE RPA 抗輪換 + GATT 序列化佇列）、實作 Google Maps 分享後自動傳送與有界待傳佇列、建立持久 Release 簽章（憑證指紋 `E6:D5:86:...`），並新增兩端共享之 Private GitHub 安全更新模組（`:updater`）。
> - **Google 內建真實導航誠實狀態**：**尚未完成（受授權與帳單阻塞）**。經 2026-12-27 官方條款覆核（見 [docs/research/alpha.2/01-google-navigation-integration-routes.md](docs/research/alpha.2/01-google-navigation-integration-routes.md)），Google Navigation SDK 限商業應用且須信用卡帳單與專有授權例外；Maps SDK + Routes API 組合逐向導航為 ToS 明文禁止；Android 10 起禁止非系統 App 於 VirtualDisplay 劫持第三方 App。YuaNav **絕不**擅自替換為 OSM，亦**絕不**以模擬地圖或 Intent 跳轉冒充內建真實 Google 導航。
> - **授權**：YuaNav 自有程式碼維持 **`AGPL-3.0-only`**（[LICENSE](LICENSE)）；第三方相依庫保留原授權（[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)）。

---

## 模組架構（12 個模組：保留 alpha.1 全數 11 模組 + 新增 `:updater`）

| 模組 | 職責 |
| :--- | :--- |
| `core-protocol` | Wire Protocol v1/v2、ECDH P-256 / HKDF-SHA256 / HMAC-SHA256 / AES-256-GCM、永久配對與靜默雙向驗證狀態機、20-byte BLE 分片重組、ACK/重試/去重/防重放、有界待傳佇列 |
| `transport-ble` | BLE GATT v2 Central/Peripheral（零 HFP/A2DP/AVRCP 介入）、6-byte ScanResponse 隱私 hint 抗 RPA 輪換、序列 GATT 佇列、Android Keystore 持久信任庫 |
| `transport-lan` | 可選 LAN TCP v2 備援（複用相同永久認證與加密協定，明確標示「非 BLE 原始需求」、Android 17 `ACCESS_LOCAL_NETWORK`） |
| `link-resolver` | Google Maps 短／長網址與路線安全解析、SSRF/網域/重導防護、嚴格區分 `!3d!4d` 與 `@lat,lng` 視角中心 |
| `navigation-core` | 導航領域模型、道路拓撲圖、GPS 遺失／離線／偏航狀態機與語音播報觸發 |
| `route-filter` | 路段拓撲／高程分層（`zLevel`）route-aware 過濾與 2D 優先級標籤防碰撞求解 |
| `map-renderer` | 原生硬體加速 Canvas 向量地圖 View（零 WebView）、日夜色盤、FPS 追蹤 |
| `backend-adapter` | 可插拔後端：嚴格隔離之模擬 PoC、官方 Google Maps Intent 移交、強化版 R3-B「Google Maps 輔助模式」（45 秒過期清除）、預設停用之 R1-A Google Navigation SDK 契約原型與 BYO-Key Routes 骨架 |
| `test-fixtures` | 嚴格隔離的台北高架/平面模擬道路拓撲與連結測試資料 |
| `updater` | **（alpha.2 新增，ADR-006）** 兩端共用 Private GitHub Release 更新檢查器（Stable/Beta、SemVer 2.0、Keystore 加密 PAT、跨主機剝除 Auth、SHA-256 + `applicationId` + `versionCode` + 簽章憑證驗證） |
| `headunit` | 車機端 Android APK（`com.yuanav.headunit`，API 29–37，`versionCode=2`） |
| `mobile` | 手機端 Android APK（`com.yuanav.mobile`，API 29–37，`versionCode=2`） |

---

## 文件索引

- alpha.2 P0-C Google 整合路線深度研究：[docs/research/alpha.2/01-google-navigation-integration-routes.md](docs/research/alpha.2/01-google-navigation-integration-routes.md)
- alpha.1 P0 授權矩陣與架構研究：[docs/research/](docs/research/)
- 架構決策紀錄（ADR-001 至 ADR-007）：[docs/research/adr/](docs/research/adr/)
- 建置、持久簽章遷移、Private 更新與 S25 Ultra + Tab S9 驗收手冊：[docs/BUILD_AND_ACCEPTANCE.md](docs/BUILD_AND_ACCEPTANCE.md)
- 完整 T01–T15 驗收矩陣與實測報告：[docs/TEST_REPORT.md](docs/TEST_REPORT.md)
- 第三方授權清單：[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)
- 變更日誌：[CHANGELOG.md](CHANGELOG.md)
