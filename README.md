# YuaNav

> **版本狀態（`v0.1.0-alpha.4` Prerelease）**
> - **核心研究誠實結論（無 AA 獨立啟動 Google Maps 車用 UI：`BLOCKED`）**：
>   - 經 2026-12-27 官方 Android 10 (API 29) Google APIs 實機模擬器（`Maps 10.16.7`、`Android Auto 4.3.591848`）與 `andreknieriem/open-headunit`（`dedd4b1eda79`, `AGPL-3.0`）實源核實與無修改建置（[01-aa-ui-dependencies.md](docs/research/alpha.4/01-aa-ui-dependencies.md)、[02-open-source-and-poc.md](docs/research/alpha.4/02-open-source-and-poc.md)、[ADR-011](docs/research/adr/ADR-011-route-d-aa-self-mode-bridge-and-public-updater.md)）：
>     - **路線 A（無 AA 獨立啟動 Maps 車用 UI）**：`BLOCKED`（Maps 無公開獨立車用 Activity，實際車用投影封裝於專有 `GmmCarProjectionService`，外部啟動無視窗並逾時回收）。
>     - **路線 B（最小 `androidx.car.app` Host）**：對 Google Maps `BLOCKED`（Maps 未實作 `CarAppService`）。
>     - **路線 C（YuaNav 內嵌最小 AAP 接收端）**：`BLOCKED`（AAP mTLS 依賴 Google Reference 私鑰 `res/raw/privkey`，禁止散布於 YuaNav 公開倉，且主畫面無法剝除 AA 桌面）。
>     - **路線 E（AAOS 原生 Maps）**：`BLOCKED`（車廠 GAS 商業授權，不可合法移植）。
> - **本版正式交付能力（`v0.1.0-alpha.4`, `versionCode=4`）**：
>   1. **Route D — 本機 Android Auto Self-Mode 外部協作橋接（誠實備案）**：零 Google 私鑰、零專有二進位，自動偵測 GMS / Maps / AA / Open Headunit / 硬體解碼 / WebView 環境矩陣，透過 Open Headunit 公開 `AutomationReceiver`（僅 `127.0.0.1`）與使用者授權之 `NAVIGATION_UPDATE` 廣播接收真實 AA Channel 10 (`ID_NAV`) 結構化導航欄位（下一轉向與距離、目標路名、目前道路、目的地、圓環出口、剩餘距離／時間與 ETA；缺漏欄位絕不偽造，STOP 或 30 秒逾時自動清除），並保留 **Route F1 分割畫面 (`FLAG_ACTIVITY_LAUNCH_ADJACENT`)** 與原版 Maps 跳轉備援。
>   2. **車機橫向座艙 UI 全面重製（保留手機端 alpha.3 UI）**：低眩光深色座艙介面、54dp 精簡頂列、雙區待機儀表板（即時顯示環境矩陣）、2×2 大觸控啟動磚與平靜等待卡／高對比大字導航卡，支援 100/125/150% 大字、65/35・60/40・70/30・100% 版面、深淺主題與四語系獨立設定。
>   3. **公開倉庫免 PAT 匿名自動更新（`:updater`）**：預設匿名 HTTPS 查詢 GitHub Releases（`/releases?per_page=20`，支援 `ALPHA`/`BETA`/`STABLE` 明確選頻）、公開資產下載、SHA-256 + 套件 + `versionCode` + 正式簽章校驗，並提供舊版 Private PAT 安全清除與 Private 期間無縫備援。
>   4. **正式簽章原地升級（`E6:D5:86:...`，`versionCode=4`）**：可直接原地覆蓋 `alpha.3` 正式版保留既有配對與設定。
> - **公開前安全與授權閘門狀態**：全歷史／全 APK／全 Release 掃描確認 **0 筆秘密／金鑰／Token 外洩**，自有碼維持 **`AGPL-3.0-only`**（[LICENSE](LICENSE)），第三方依賴維持寬鬆開源授權（[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)）；因舊歷史 commit 留存 4 處開發機家目錄路徑文字，暫維持 `PRIVATE` 待使用者確認公開方式（見 [04-public-release-security.md](docs/research/alpha.4/04-public-release-security.md)）。

---

## 模組架構（14 個模組）

| 模組 | 職責 |
| :--- | :--- |
| `core-protocol` | Wire Protocol v1/v2、ECDH P-256 / HKDF / HMAC / AES-256-GCM、永久配對與靜默雙向驗證、20-byte 分片重組、ACK/重試/去重/防重放、有界待傳佇列 |
| `transport-ble` | BLE GATT v2 Central/Peripheral（零 HFP/A2DP/AVRCP 介入）、6-byte ScanResponse hint、`BluetoothRadioLifecycleMonitor` + `BleRadioRecoveryController`（藍牙開關自動重連）、Android Keystore 持久信任庫 |
| `transport-lan` | 可選 LAN TCP v2 備援（預設關閉、Android 17 `ACCESS_LOCAL_NETWORK`） |
| `link-resolver` | Google Maps 分享連結安全解析、SSRF/網域/重導防護、嚴格區分 `!3d!4d` 與 `@lat,lng` |
| `navigation-core` | 導航領域模型（含 `ANDROID_AUTO_SELF_MODE_BRIDGE`）與狀態機 |
| `route-filter` | 既有拓撲過濾與標籤防碰撞模組（保留備用） |
| `map-renderer` | 原生硬體加速 Canvas 向量地圖 View（僅供手動開發模擬模式） |
| `backend-adapter` | **（alpha.4 新增）** `HeadunitEnvironmentPolicy` 四層環境分級、`OpenHeadunitNavContract`（純 Kotlin AA Channel 10 結構化遙測解析器），以及原版 Maps Intent 移交、通知輔助與隔離模擬資料 |
| `test-fixtures` | 嚴格隔離的合成台北模擬資料 |
| `navigation-web` | 隔離式官方 Google Maps WebView 預覽模組（選用實驗備援，含 Chromium 版本相容警示）與非特權嵌入探針 |
| `ui-core` | 兩端共享原生 Material 3 座艙設計 Token、低眩光深色配色、向量圖示與四語系／主題／字體／版面持久設定庫 |
| `updater` | **（alpha.4 升級）** 公開免 PAT 匿名 GitHub Release 更新器（`ALPHA`/`BETA`/`STABLE`、SHA-256 + 套件 + `versionCode` + 憑證校驗、舊 PAT 安全本機清除與 Private 選用備援） |
| `headunit` | 車機端 Android APK（`com.yuanav.headunit`，API 29–37，`versionCode=4`，橫向座艙重製 + Route D 橋接） |
| `mobile` | 手機端 Android APK（`com.yuanav.mobile`，API 29–37，`versionCode=4`，完整保留 alpha.3 UI + 公開更新器） |

---

## 文件索引

- 獨立交接報告：[YuaNav_alpha.4_Handoff.md](YuaNav_alpha.4_Handoff.md)
- alpha.4 P0 研究報告（Maps 車用依賴、Open Headunit / A–F 實測、環境矩陣、公開前安全閘門）：[docs/research/alpha.4/](docs/research/alpha.4/)
- alpha.4 Android 10 實機模擬器座艙截圖：[docs/research/alpha.4/screenshots/](docs/research/alpha.4/screenshots/)
- 架構決策紀錄（ADR-001 至 ADR-011）：[docs/research/adr/](docs/research/adr/)
- 建置、原地升級與短版實機驗收清單：[docs/BUILD_AND_ACCEPTANCE.md](docs/BUILD_AND_ACCEPTANCE.md)
- 完整 T01–T16 驗收矩陣與實測報告：[docs/TEST_REPORT.md](docs/TEST_REPORT.md)
- 第三方授權清單：[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)
- 變更日誌：[CHANGELOG.md](CHANGELOG.md)
