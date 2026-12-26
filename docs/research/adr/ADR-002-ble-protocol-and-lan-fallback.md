# ADR-002：手機與車機 BLE GATT 加密通訊協定及 LAN 備援策略

- **狀態**：已核准（Accepted）
- **日期**：2026-12-26

## 背景
硬性需求要求：
- 手機端接收 `ACTION_SEND` (`text/plain`) 原樣傳送給車機，由車機自行解析並導航。
- BLE GATT 優先，**絕不**接管 HFP、A2DP、AVRCP 或改變既有通話/媒體音訊路由。
- 須包含版本、訊息 ID、長度、分片、ACK、逾時、重試、去重、配對驗證與防重放，採標準密碼學與 Android Keystore，不自創密碼學。
- 考量 Android 10 車機 MCU 可能不支援 BLE Peripheral 廣播，需提供可選 LAN 備援並明確標記不符合 BLE 原始需求。

## 決策
1. **純 BLE GATT 資料通道（零音訊 Profile 介入）**：
   - 僅使用 Android `BluetoothLeScanner`（手機 Central）與 `BluetoothGattServer` + `BluetoothLeAdvertiser`（車機 Peripheral），自訂專屬 Service UUID 與 `RX`（Write）、`TX`（Notify）、`INFO`（Read）三個 Characteristic。
   - 程式碼完全不引用 `BluetoothHeadset`、`BluetoothA2dp`、`AudioManager.startBluetoothSco` 等音訊路由介面，確保通話與音樂零干擾。
2. **YuaNav Wire Protocol v1（`core-protocol`）**：
   - **封包標頭**：Magic (`"YN"`), Version (`1`), Flags, MessageType, MessageId (64-bit), FragmentIndex (16-bit), FragmentCount (16-bit), PayloadLength (16-bit), CRC-32C 校驗。
   - **分片與重組**：依協商後 ATT MTU（保底 20 bytes，支援至 512 bytes）自動分片與重組，逾時自動清除不完整緩衝。
   - **可靠性與防重放**：停止等待 / 單訊號 ACK + 指數退避重試 + 有界 LRU 去重表 + 單調遞增序號（嚴格拒收過期/重複序號）+ 時間戳記漂移檢查。
3. **標準密碼學與 Android Keystore**：
   - 配對金鑰協商：**ECDH (secp256r1 / P-256)** + **HKDF-SHA256 (RFC 5869)** 衍生雙向會話金鑰與 **6 位數 SAS（Short Authentication String）** 核對碼，由使用者於手機與車機雙端目視確認以防中間人攻擊（MITM）。
   - 傳輸加密：**AES-256-GCM**（12-byte 鹽值+計數器 IV，128-bit 驗證標籤，Frame Header 作為 AAD）。
   - 金鑰保存：使用 `AndroidKeyStore` 硬體/系統保護主金鑰封裝已授權配對金鑰（不以明文寫入檔案或 log）。
4. **背景啟動限制與 LAN 備援**：
   - 車機收到新連結時若於背景，遵守 Android 10+ 與 Android 17 背景啟動限制（BAL），透過前台服務與高優先確認通知提示使用者點擊開啟，絕不嘗試繞過系統限制。
   - 內建 `BleCapabilityInspector` 探測車機 BLE Peripheral 能力；若硬體不支援，開放可選 `transport-lan`（複用同一套 ECDH + AES-256-GCM 加密協定，Android 17 宣告並請求 `ACCESS_LOCAL_NETWORK`），UI 永久標記為「LAN 備援模式（不符合 BLE 原始需求）」。

## 後果
- 正面：完整端對端機密性、完整性、防重放與音訊零干擾；核心協定為純 Kotlin/JVM 模組，可 100% 透過自動化單元測試驗證分片、丟包重傳、亂序、去重與防重放。
- 負面：部分低階車機藍牙模組由獨立 MCU 掌控而未暴露給 Android BLE Peripheral HAL，仍需實機驗證並視需要切換至 LAN 備援。
