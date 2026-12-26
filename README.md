# YuaNav

> **定位與授權聲明（必讀）**
> - **授權**：YuaNav 自有程式碼採用 **`AGPL-3.0-only`**（見 [LICENSE](LICENSE)）；第三方相依庫保留原授權（見 [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)），核心 APK 不靜態連結專有 Google SDK 二進位檔。
> - **Google Maps 整合誠實邊界**：經 P0 官方文件與授權矩陣查核（2026-12-26），在無企業車用合約、零付費且嚴格遵守 Google Maps Platform ToS §3.2.3 與 Additional ToS §2 的前提下，**無法合法取得 Google Maps 渲染前原始結構化道路拓撲並於非 Google 畫布上重繪**。YuaNav **絕不**以 OpenStreetMap 冒充 Google Maps，亦**不**繞過驗證或呼叫私有端點。
> - **本版（`v0.1.0-alpha.1` PoC）實際交付內容**：完整的手機原生分享接收 -> BLE GATT 加密傳輸（含可選 LAN 備援） -> 車機安全連結解析 -> 拓撲感知路線過濾器（`route-filter`） -> 原生硬體加速向量渲染與 65/35 車機導航 UI（以嚴格隔離、永久標示「模擬導航」的台北高架/平面拓撲資料展示），並提供合法免 API Key 之原版 Google Maps 官方 Intent 移交與可選通知輔助備案。

---

## 核心特性

1. **雙端原生 Android APK（零 WebView、多 ABI 通用）**：
   - `headunit`（車機端）與 `mobile`（手機端）皆支援 **Android 10 (API 29) 至 Android 17 (API 37)**，純 Kotlin + AndroidX 位元碼（無特定 ABI 原生 `.so` 相依，通用 `armeabi-v7a` / `arm64-v8a` / `x86` / `x86_64`）。
   - 繁體中文（台灣）優先，支援英文。
   - 免 Root、免 Android Auto、免 Shizuku、不修改原版 Google Maps APK、運行期不依賴 ADB。
2. **原生分享與 BLE GATT 加密傳輸（零通話/音樂干擾）**：
   - 手機端註冊 `ACTION_SEND` (`text/plain`)，原樣傳送 Google Maps 分享文字與原始 URL 至已授權車機，由車機自行解析與導航（手機斷線後車機以自身 GPS 與網路繼續運作）。
   - 純 BLE GATT 資料服務，絕不介入 HFP / A2DP / AVRCP 音訊路由。
   - Wire Protocol v1：ECDH P-256 + HKDF-SHA256 + 6 位數 SAS 配對碼 + AES-256-GCM + Android Keystore + 20-byte 最小 ATT MTU 分片重組 + ACK / 逾時重試 / LRU 去重 / 防重放滑動視窗。
   - 若車機 MCU 不支援 BLE Peripheral，提供可選 LAN 備援（UI 明確標記「不符合 BLE 原始需求」，並支援 Android 17 `ACCESS_LOCAL_NETWORK` 權限）。
3. **車機安全連結解析（`link-resolver`）**：
   - 支援 `maps.app.goo.gl`、`goo.gl/maps`、地點、座標與 `/maps/dir/` 路線連結。
   - 嚴格區分精準目的地座標（`!3d!4d` / `q=` / `destination=`）與視角中心（`@lat,lng,z`），遇不確定連結時要求確認或提供原版 Google Maps 開啟備案，絕不猜測座標。
   - HTTPS-only、Google Maps 網域白名單、重導次數上限（5）、長度上限與 SSRF 防護。
4. **拓撲感知路線過濾與原生向量渲染（`route-filter` + `map-renderer`）**：
   - 依路段 ID、路口連接關係與高程分層（`zLevel`）區分高架、平面與交流道匝道，優先顯示目前／即將行駛路段、1-hop 直接相鄰路名與沿途商家，預設隱藏相隔 2–3 條街之路名、高架下方未連通平面道路與非沿途商家，並以 2D 碰撞演算法避免標籤重疊。
   - 橫向預設 65% 左側地圖／35% 右側導航資訊（可調 55/45、65/35、75/25），適配 1024×600、1280×720、1920×720，依序顯示：目前道路 -> 下一個轉彎 -> 下下個轉彎（含明確距離基準） -> 剩餘時間／距離／ETA。

---

## 模組架構

| 模組 | 職責 |
| :--- | :--- |
| `core-protocol` | Wire Protocol v1、ECDH P-256 / HKDF / AES-256-GCM、分片重組、ACK/重試/去重/防重放 |
| `transport-ble` | BLE GATT Central/Peripheral、能力探測器、Android Keystore 配對金鑰封裝 |
| `transport-lan` | 可選 LAN TCP 備援（複用同加密協定，明確標示非 BLE 原始需求、Android 17 權限） |
| `link-resolver` | Google Maps 短／長網址與路線安全解析、SSRF/網域/重導防護、視角中心防誤判 |
| `navigation-core` | 導航領域模型、道路拓撲圖、GPS 遺失／離線／偏航狀態機與語音播報觸發 |
| `route-filter` | 路段拓撲／高程分層 route-aware 過濾與 2D 優先級標籤防碰撞求解 |
| `map-renderer` | 原生硬體加速 Canvas 向量地圖 View（零 WebView）、日夜色盤、FPS 效能追蹤 |
| `backend-adapter` | 可插拔後端介面（模擬 PoC、官方 Google Maps Intent 移交、通知輔助備案、BYO-Key Routes 骨架） |
| `test-fixtures` | 嚴格隔離的台北高架/平面模擬道路拓撲與連結測試資料 |
| `headunit` | 車機端 Android APK（API 29–37） |
| `mobile` | 手機端 Android APK（API 29–37，Google Maps 原生分享目標） |

---

## 文件索引

- P0 研究報告與授權矩陣：[docs/research/01-google-maps-licensing-matrix.md](docs/research/01-google-maps-licensing-matrix.md)
- 六大路線架構比較與概念管線：[docs/research/02-architecture-and-interop-analysis.md](docs/research/02-architecture-and-interop-analysis.md)
- P0 實驗紀錄與狀態表：[docs/research/03-experiments-and-verification-log.md](docs/research/03-experiments-and-verification-log.md)
- 架構決策紀錄（ADR）：[docs/research/adr/](docs/research/adr/)
- 建置、安裝與實機驗收指南：[docs/BUILD_AND_ACCEPTANCE.md](docs/BUILD_AND_ACCEPTANCE.md)
- 測試與效能實測報告：[docs/TEST_REPORT.md](docs/TEST_REPORT.md)
- 第三方授權清單：[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)
- 變更日誌：[CHANGELOG.md](CHANGELOG.md)
