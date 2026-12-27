# YuaNav

> **版本狀態（`v0.1.0-alpha.5` Prerelease — `versionCode=5`，核心 T04–T07 誠實標記 `PARTIAL / BLOCKED`）**
> - **核心誠實結論（依 Section 11 準則，不粉飾）**：
>   - **P0-A 單一 YuaNav 車機 APK 內建合法真實 Android Auto 接收引擎（T04）**：**`BLOCKED`**。Android Auto 發送端（`gearhead`）強制要求接收端出示由 **Google Automotive Link Root CA** 簽發之 mTLS 用戶端憑證；Google 未提供公開／開源接收端憑證或 SDK，且本專案嚴守合規紅線，絕不複製、擷取、下載、匯入或代理 Open Headunit 之 `Google-Android-Reference` 參考私鑰（`res/raw/privkey`），亦不夾帶或靜默安裝第三方 APK。
>   - **P0-A YuaNav 前景與真實 Google 地圖同屏（T05）**：**`PARTIAL`**（Route C 外部協作最高階實作）。透過 Open Headunit 公開 `AutomationReceiver` 搭配 `no_ui=true` 與 `AapProjectionActivity`（`exported=true`, `resizeableActivity=true`）之 **`FLAG_ACTIVITY_LAUNCH_ADJACENT` 並排分割協作**，在支援多視窗的平板／車機上可讓真實 AA Google Maps 與 YuaNav 200% 大字面板同屏可見；單視窗裝置提供徹底修復之大字懸浮輔助卡（備援，非主線取代）。
>   - **P0-B 地圖道路名稱放大 100% / 150% / 200%（T06）**：**`PARTIAL`**。Google 未對第三方提供「僅放大地圖道路名稱」的獨立 API（獨立標籤目標 `BLOCKED`）。本版透過 Open Headunit 公開 `ACTION_SET_SETTINGS` 實接 AAP 協商 **`resolutionId` + `dpi-pixel-density` + `dpi-floor-override`**（縮放整體 AA 畫面含路名與原版轉彎卡，但可見 dp 視野隨之縮小，且變更後需重連 AA），並將 YuaNav 原生面板擴充至 **`100% / 125% / 150% / 200%`** 四段獨立字級（實機同路線像素字高對照待 Tab S9／車機量測）。
> - **本版實質交付成果（`v0.1.0-alpha.5`, `versionCode=5`）**：
>   1. **Open Headunit 常用設定整合（P0-C）**：以嚴格白名單 + 範圍校驗實接上游 `AutomationReceiver` 公開契約（`ACTION_QUERY_STATE`、`ACTION_GET_SETTINGS`、`ACTION_SET_SETTINGS`、`ACTION_SET_NIGHT_MODE`、`ACTION_RESTART_AUDIO`），涵蓋解析度、邏輯 DPI / HUIG 覆寫、30/60 FPS、視訊編碼（`Auto`/`H.264`/`H.265`）、強制軟解、僅導航語音（`maps-audio-only`，不搶佔車機藍牙通話／音樂）、日夜模式即時同步與右駕切換；未安裝或未開啟外部組態時誠實停用並引導設定。
>   2. **預設導航模式、BLE 自動執行與安全抵達返回狀態機（P0-D/E：`NavigationCoordinator`）**：支援預設模式（AA Self-Mode / 原版 Google Maps / 每次詢問）、收到手機 BLE 分享後自動啟動免重複選模式、以 `messageId + sessionGeneration` 冪等防重送、行駛中更換目的地確認；兩模式分別實作安全優先抵達判斷（絕不把單純 STOP、斷線、偏航、停紅燈或途經點誤判為抵達），抵達倒數（預設 3 秒）後安全返回 YuaNav 待命（絕不 `force-stop` Maps 或 AA；若遭 Android 10–17 背景啟動限制 BAL 攔截則改以合規通知返回並誠實記錄）。
>   3. **響應式多尺寸車機版面修復（P0-F，保留 alpha.4 視覺與手機端 UI）**：修復手機直向／橫向、800×480–1920×1080 與 200% 大字裁切，新增 `<640dp` 雙列頂列／單欄直向堆疊、`<460dp` 短高度緊湊間距與 `WindowInsets` 狀態列／挖孔避讓；手機端保留既有 `alpha.3/alpha.4` 介面零破壞。
>   4. **大字懸浮卡根因修復（P1）**：改為 `specialUse` Foreground Service + API 30+ `DisplayContext`/`WindowContext(TYPE_APPLICATION_OVERLAY)` + 獨立 Channel 10 監聽與 5 秒權限／過期看門狗 + dp/px 狀態列避讓 + 明確錯誤回報。
>   5. **正式簽章原地升級（`E6:D5:86:...`，`versionCode=5`）**：直接覆蓋 `alpha.4` 保留配對與設定；倉庫依安全閘門暫維持 `PRIVATE`（0 筆秘密外洩，僅待使用者就舊歷史 4 行路徑確認選項 A/B 後公開啟用匿名免 PAT 更新）。

---

## 模組架構（14 個模組）

| 模組 | 職責 |
| :--- | :--- |
| `core-protocol` | Wire Protocol v1/v2、ECDH P-256 / HKDF / HMAC / AES-256-GCM、永久配對與靜默雙向驗證、20-byte 分片重組、ACK/重試/去重/防重放、有界待傳佇列 |
| `transport-ble` | BLE GATT v2 Central/Peripheral（零 HFP/A2DP/AVRCP 介入）、6-byte ScanResponse hint、`BluetoothRadioLifecycleMonitor` + `BleRadioRecoveryController`（藍牙開關自動重連）、Android Keystore 持久信任庫 |
| `transport-lan` | 可選 LAN TCP v2 備援（預設關閉、Android 17 `ACCESS_LOCAL_NETWORK`） |
| `link-resolver` | Google Maps 分享連結安全解析、SSRF/網域/重導防護、嚴格區分 `!3d!4d` 與 `@lat,lng` |
| `navigation-core` | **（alpha.5 擴充）** `NavigationCoordinator` 集中會話狀態機（冪等 `messageId`/`sessionGeneration`、AA/Maps 雙模式安全抵達判斷、BAL 感知返回）與導航領域模型 |
| `route-filter` | 既有拓撲過濾與標籤防碰撞模組（保留備用） |
| `map-renderer` | 原生硬體加速 Canvas 向量地圖 View（僅供手動開發模擬模式） |
| `backend-adapter` | **（alpha.5 擴充）** `OpenHeadunitSettingsContract`（上游白名單設定 JSON／DPI 協商規劃）、`OpenHeadunitNavContract`（Channel 10 + `SESSION_STATE`）、`GoogleMapsNotificationParser` 導航通知過濾、`HeadunitEnvironmentPolicy` |
| `test-fixtures` | 嚴格隔離的合成台北模擬資料 |
| `navigation-web` | 隔離式官方 Google Maps WebView 預覽模組（選用實驗備援，含 Chromium 版本相容警示）與非特權嵌入探針 |
| `ui-core` | **（alpha.5 擴充）** 兩端共享 Material 3 座艙設計 Token、四語系、日夜主題、**100/125/150/200% 字級**、預設導航模式與自動返回持久設定庫 |
| `updater` | 公開免 PAT 匿名 GitHub Release 更新器（`ALPHA`/`BETA`/`STABLE`、SHA-256 + 套件 + `versionCode` + 憑證校驗、Private 期間選用加密 PAT 備援與本機清除） |
| `headunit` | 車機端 Android APK（`com.yuanav.headunit`，API 29–37，`versionCode=5`，響應式無裁切座艙 + OHU 設定實接 + 全自動導航生命週期 + 修復版前景懸浮卡） |
| `mobile` | 手機端 Android APK（`com.yuanav.mobile`，API 29–37，`versionCode=5`，完整保留 alpha.3/4 好評 UI 與更新器） |

---

## 文件索引

- **獨立自包含交接報告**：[YuaNav_alpha.5_Handoff.md](YuaNav_alpha.5_Handoff.md)
- **alpha.5 P0 研究報告（接收引擎授權閘門、地圖路名縮放、設定與生命週期、響應式修復、公開安全重稽核）**：[docs/research/alpha.5/](docs/research/alpha.5/)
- **alpha.5 Android 10 實機模擬器修改前後對照截圖**：[docs/research/alpha.5/screenshots/](docs/research/alpha.5/screenshots/)
- **架構決策紀錄（ADR-001 至 ADR-012）**：[docs/research/adr/](docs/research/adr/)
- **建置、原地升級與短版實機驗收清單**：[docs/BUILD_AND_ACCEPTANCE.md](docs/BUILD_AND_ACCEPTANCE.md)
- **完整 T01–T18 驗收矩陣與實測報告**：[docs/TEST_REPORT.md](docs/TEST_REPORT.md)
- **第三方授權清單**：[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)
- **變更日誌**：[CHANGELOG.md](CHANGELOG.md)
