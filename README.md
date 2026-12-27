# YuaNav

> **版本狀態（`v0.1.0-alpha.3` Private Prerelease）**
> - **本版最低交付已完成**：
>   1. **修復藍牙開關（Radio OFF → ON）免重配自動重連**（`BluetoothRadioLifecycleMonitor` + `BleRadioRecoveryController` + Generation Token 隔離 + `onServiceAdded()` 序列 + 有界退避復原，[ADR-009](docs/research/adr/ADR-009-ble-radio-toggle-recovery-lifecycle.md)）。
>   2. **兩端原生 Material 3 UI 全面重製**（共享 `:ui-core` 設計系統、乾淨待機儀表板、輕量分享卡、分組設定頁與低眩光夜間駕駛深色模式，[ADR-010](docs/research/adr/ADR-010-material3-ui-redesign-and-per-app-locales.md)）。
>   3. **兩端獨立語言／主題／字體與版面設定**（支援跟隨系統／繁體中文（台灣）／简体中文／English，於 Android 10 API 29 實機模擬器驗證通過；車機導航面板獨立 100% / 125% / 150% 特大字與 65/35、60/40、70/30、全螢幕切換）。
>   4. **保留持久正式簽章（`E6:D5:86:...`，`versionCode=3`）**：可直接原地升級覆蓋 `alpha.2` 正式版並保留既有配對與設定。
> - **核心突破目標誠實狀態（App 內建真實 Google 導航：受系統與平台限制未完成）**：
>   - 經 2026-12-27 官方文件與 Android 10 (API 29) 實機模擬器非特權實測（[docs/research/alpha.3/01-local-maps-and-webview-navigation.md](docs/research/alpha.3/01-local-maps-and-webview-navigation.md) 與 [ADR-008](docs/research/adr/ADR-008-isolated-web-host-and-local-maps-embedding.md)）：
>     - **本地 Google Maps 單 App 嵌入（A1/A2）**：Android 10+ 明確封鎖一般非特權 App 在 `VirtualDisplay` 啟動跨 UID 第三方 Activity（實測 `isActivityStartAllowedOnDisplay => false`），且 Google Maps 未開放第三方 Activity Embedding。
>     - **網頁版 Google Maps WebView（B1–B3）**：僅提供互動地圖與路線預覽（不支援網頁內原生 GPS 語音逐向導航，點導航會試圖跳轉原生 Maps App），且未更新之 Android 10 出廠 WebView（Chromium 74）不支援新版 Maps JS。
>   - **本版交付之最高階免費合規方案**：**同畫面導航輔助（A3 分割畫面並排 `FLAG_ACTIVITY_LAUNCH_ADJACENT` + A4 使用者授權之 150% 大字懸浮輔助卡片 + 通知輔助）**、明確標示非逐向導航之**隔離 Google Maps 網頁預覽（選用實驗）**，以及原版 Google Maps 跳轉備援。絕不擅自切換 OSM，絕不以模擬模式冒充真實導航。
> - **授權**：YuaNav 自有程式碼維持 **`AGPL-3.0-only`**（[LICENSE](LICENSE)）；第三方相依庫保留原授權（[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)）。

---

## 模組架構（14 個模組：保留 alpha.2 全部 12 模組 + 新增 `:navigation-web`、`:ui-core`）

| 模組 | 職責 |
| :--- | :--- |
| `core-protocol` | Wire Protocol v1/v2、ECDH P-256 / HKDF / HMAC / AES-256-GCM、永久配對與靜默雙向驗證、20-byte 分片重組、ACK/重試/去重/防重放、有界待傳佇列 |
| `transport-ble` | BLE GATT v2 Central/Peripheral（零 HFP/A2DP/AVRCP 介入）、6-byte ScanResponse hint、**（alpha.3 新增）** `BluetoothRadioLifecycleMonitor` 與 Generation-Guarded `BleRadioRecoveryController`、Android Keystore 持久信任庫 |
| `transport-lan` | 可選 LAN TCP v2 備援（明確標示「非 BLE 原始需求」、Android 17 `ACCESS_LOCAL_NETWORK`） |
| `link-resolver` | Google Maps 分享連結安全解析、SSRF/網域/重導防護、嚴格區分 `!3d!4d` 與 `@lat,lng` |
| `navigation-core` | 導航領域模型與狀態機 |
| `route-filter` | 既有拓撲過濾與標籤防碰撞模組（保留備用，本輪暫緩不作預設） |
| `map-renderer` | 原生硬體加速 Canvas 向量地圖 View（僅用於開發測試模擬模式） |
| `backend-adapter` | 原版 Maps Intent 移交、R3-B 通知輔助（45 秒過期清除）、停用之 R1-A Navigation SDK 契約原型與隔離模擬資料 |
| `test-fixtures` | 嚴格隔離的合成台北模擬資料 |
| `navigation-web` | **（alpha.3 新增，ADR-008）** 隔離式官方 Google Maps WebView 預覽模組（嚴格 HTTPS 網域白名單、TLS fail-closed、零 JS bridge、外部跳轉偵測）與 A1–A4 非特權本地嵌入探針 |
| `ui-core` | **（alpha.3 新增，ADR-010）** 兩端共享原生 Material 3 設計 Token、向量圖示與四語系／主題／字體／版面持久設定庫（零 WebView） |
| `updater` | 兩端共享 Private GitHub Release 更新檢查器（Stable/Beta、Keystore PAT、SHA-256 + 套件 + `versionCode` + 憑證校驗） |
| `headunit` | 車機端 Android APK（`com.yuanav.headunit`，API 29–37，`versionCode=3`） |
| `mobile` | 手機端 Android APK（`com.yuanav.mobile`，API 29–37，`versionCode=3`） |

---

## 文件索引

- alpha.3 本地 Maps 嵌入、WebView 導航與字體放大實測報告：[docs/research/alpha.3/01-local-maps-and-webview-navigation.md](docs/research/alpha.3/01-local-maps-and-webview-navigation.md)
- alpha.3 實機模擬器前後對照截圖：[docs/research/alpha.3/screenshots/](docs/research/alpha.3/screenshots/)
- 架構決策紀錄（ADR-001 至 ADR-010）：[docs/research/adr/](docs/research/adr/)
- 建置、原地升級與 S25 Ultra + Tab S9 驗收清單：[docs/BUILD_AND_ACCEPTANCE.md](docs/BUILD_AND_ACCEPTANCE.md)
- 完整 T01–T16 驗收矩陣與實測報告：[docs/TEST_REPORT.md](docs/TEST_REPORT.md)
- 第三方授權清單：[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)
- 變更日誌：[CHANGELOG.md](CHANGELOG.md)
