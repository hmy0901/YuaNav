# Changelog

All notable changes to YuaNav will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0-alpha.1] - 2026-12-26 (PoC / Initial Private Prerelease)

### Added
- **P0 Google Maps 授權與架構研究（`docs/research/`）**：
  - 完整官方來源清單（查閱日期 2026-12-26）、授權與計費矩陣、六大技術路線並行比較、渲染管線四層區分（原始向量／已建構場景／GPU 指令／像素）、黑箱 HTTP/2 重導實驗紀錄、已驗證／未驗證／阻塞清單，以及 ADR-001 至 ADR-004。
  - 誠實揭露公開免費管道取得 Google 原始道路拓撲並脫離 Google 地圖自繪之授權阻塞（Google Maps Platform ToS §3.2.3 與 Automotive 企業合約門檻），絕不以 OSM 替代品冒充 Google Maps。
- **核心加密與可靠通訊協定（`core-protocol`）**：
  - YuaNav Wire Protocol v1（版本、訊息 ID、長度、CRC-32C、20-byte BLE 最低 ATT MTU 分片與亂序重組、逾時清理）。
  - 標準密碼學：ECDH P-256 (`secp256r1`) + HKDF-SHA256 (RFC 5869) + 6 位數 SAS 目視核對碼 + AES-256-GCM (AAD 綁定標頭) + 64-bit 防重放滑動視窗 + 有界 LRU 訊息去重 + 時間戳記新鮮度檢查 + ACK/重試機制。
- **BLE GATT 與可選 LAN 備援傳輸（`transport-ble`, `transport-lan`）**：
  - 車機 BLE GATT Peripheral 與手機 BLE GATT Central 實作，零 HFP / A2DP / AVRCP / SCO 音訊路由介入。
  - Android Keystore AES-256-GCM 封裝已授權配對金鑰（`AndroidKeystorePeerStore`）。
  - Android 10–17 BLE 能力探測器（`BleCapabilityInspector`）與權限矩陣（含 Android 17 `ACCESS_LOCAL_NETWORK`）。
  - 可選 LAN TCP 備援（複用相同 ECDH + AES-256-GCM 協定，UI 永久標示「不符合 BLE 原始需求」）。
- **車機安全連結解析器（`link-resolver`）**：
  - 解析 `maps.app.goo.gl`、`goo.gl/maps`、地點連結、座標連結與 `/maps/dir/` 路線分享。
  - 嚴格區分精準座標（`!3d!4d` / `q=` / `destination=`）與視角中心（`@lat,lng,z`），拒絕猜測座標，提供原版 Google Maps 開啟備案。
  - 強制 HTTPS、Google Maps 網域白名單、重導次數上限（5 次）、長度限制與 SSRF / 私有 IP 防護。
- **拓撲感知路線過濾與原生向量渲染（`navigation-core`, `route-filter`, `map-renderer`, `test-fixtures`）**：
  - 基於路段 ID、路口連接圖與高程分層（`zLevel`）的 `RouteAwareMapFilter`，保留道路輪廓、優先顯示目前／即將行駛路段與 1-hop 直接相鄰道路／匝道與沿途商家，預設隱藏相隔 2–3 條街之路名、高架下方未連通平面路名及非沿途商家，並實作優先級 2D 標籤碰撞求解（`LabelCollisionSolver`）。
  - 缺乏完整拓撲時自動進入並清楚標示「降級模式」。
  - `YuaNavMapView` 原生硬體加速 Canvas 向量渲染器（零 WebView），支援日夜高對比色盤、高架橋描邊分層、車速自適應縮放、不可移除地圖署名與永久「模擬導航」標示。
- **可插拔後端與嚴格模擬隔離（`backend-adapter`）**：
  - `SimulatedTaipeiBackendProvider`（嚴格隔離，`isSimulated = true`）、`GoogleMapsIntentHandoffProvider`（零費用官方 Intent 移交）、`GoogleMapsNotificationParser`（可選通知輔助備案，缺漏欄位顯示「未知」）、`GoogleRoutesApiAdapter`（預設停用之 BYO-API-Key 骨架，內建 ToS §3.2.3 檢核）。
- **車機端與手機端原生 Android APK（`headunit`, `mobile`）**：
  - 車機支援 Android 10 (API 29) 至 Android 17 (API 37)，橫向預設 65/35 可調分割，依序顯示目前道路、下一個轉彎、下下個轉彎（含明確距離基準）、剩餘時間／距離／ETA，並支援繁體中文（台灣）優先與英文切換、語音 TTS、字體縮放、背景通知確認（遵守 BAL 限制）。
  - 手機端註冊 `ACTION_SEND` (`text/plain`)，原樣接收 Google Maps 分享文字與連結並加密傳送至已授權車機。

### Known Limitations (PoC)
- 免費與個人開發者環境無法合法取得 Google 原始道路向量拓撲進行自繪（已於 `docs/research/` 詳述）。
- 目前 APK 採開發簽章（Debug Signing），尚未配置正式發行私鑰，不可直接升級未來正式簽章版。
- 實體 Android 10 車機 MCU BLE Peripheral 相容性與藍牙通話（HFP/A2DP/AVRCP）共存尚未在實體車機上實測，已於驗收手冊標為待實機驗證。
