# ADR-005：Wire Protocol v2 — 永久應用層信任身分、靜默雙向驗證重連與 BLE GATT 佇列化

- **狀態**：已核准（Accepted）
- **日期**：2026-12-27
- **關聯問題**：alpha.1 實機回饋（S25 Ultra + Tab S9）「每次傳送都要重新六位數配對」

## 1. 實證根因分析（從 alpha.1 原始碼定位）
逐行檢核 alpha.1 `BleHeadunitGattServer`、`BleMobileGattClient`、`AndroidKeystorePeerStore`、`ReliableSession` 與 `MobileMainActivity`，確認造成每次重配對的五項實質根因：
1. **以動態 BLE RPA MAC 作為唯一主鍵**：兩端皆以 `device.address` 作為 `peerId` 存入 Keystore。Android（特別是 S25 Ultra Android 17 與 Tab S9）會定期或於重啟廣播時輪換 BLE Resolvable Private Address（RPA），導致手機重連舊 MAC 失敗、車機查無新 MAC 對應紀錄。
2. **靜態重複使用同一組 AES-GCM 會話金鑰且重設 `txCounter = 1L`**：重連後重用舊金鑰並由 `counter = 1` 起算，除了違反 AEAD nonce 唯一性原則，更會在車機既有防重放視窗觸發 `SecurityException("Replay detected")`，導致傳送失敗迫使重新配對。
3. **缺少「首次 SAS 配對」與「後續靜默雙向認證」區分**：alpha.1 僅有 `HANDSHAKE_INIT/RESP`，每次皆走首次 SAS 確認流程，未區分長期信任憑證與單次會話金鑰。
4. **首次配對缺少雙端確認提交（`PAIR_COMMIT / PAIR_COMMIT_ACK`）**：若單端取消或逾時，另一端可能寫入半殘信任紀錄。
5. **BLE GATT 指令未序列佇列化與手機分享未自動傳送**：alpha.1 同時呼叫 `requestMtu(247)` 與 `discoverServices()` 且以固定 `delay(15ms)` 取代等待 `onCharacteristicWrite` 回呼，易在 Samsung / Android 13–17 堆疊觸發 GATT busy 丟包；且 `ACTION_SEND` 後未自動掃描重連與送出。

## 2. 決策（YuaNav Wire Protocol v2）
1. **持久化應用層裝置身分（`LocalDeviceIdentity`）**：
   - 兩端各自首次產生隨機 128-bit UUID 作為穩定 `identityId`（保存於私有儲存，不依賴會輪換的 BLE MAC 或可偽造的裝置名稱）。
   - 車機端於 BLE `AdvertiseData` Service Data 內放入 `identityId` 的 6-byte SHA-256 短雜湊（`headunitHint`，不暴露真實名稱或敏感資訊），並於 GATT `INFO` 特徵回傳 `YuaNav|v2|<identityId>|<displayName>` 供連線前精準比對。
2. **分離長期信任金鑰與每次連線之全新前向保密會話金鑰**：
   - **首次配對（需一次 6 位數 SAS）**：
     - 雙方執行臨時 ECDH P-256 交換並帶上各自的穩定 `identityId`、16-byte 隨機 nonce 與裝置名稱（`HANDSHAKE_INIT` / `HANDSHAKE_RESP`）。
     - 透過 HKDF-SHA256 衍生 **32-byte 長期 `masterPairKey`**、**6 位數 SAS 核對碼** 與首次連線之臨時會話金鑰。
     - 雙端使用者核對 SAS 並點擊確認後，交換加密認證的 `PAIR_COMMIT` / `PAIR_COMMIT_ACK`；雙方驗證完成後才將 `(peerIdentityId, displayName, masterPairKey, lastKnownBleAddress, isDefault)` 以 **Android Keystore AES-256-GCM** 封裝並**同步寫入（`commit()`）** 持久化儲存。
   - **後續自動重連（零 SAS、靜默雙向驗證 + 全新前向保密金鑰）**：
     - 手機依 Service UUID 掃描並比對 `headunitHint`（或讀取 `INFO` 核對 `peerIdentityId`），不受 BLE RPA MAC 輪換影響。
     - 雙方執行 `SESSION_AUTH_INIT` / `SESSION_AUTH_RESP` / `SESSION_AUTH_CONFIRM`：交換全新臨時 ECDH P-256 公鑰與全新 16-byte nonces，並各自附上以長期 `masterPairKey` 計算的 **HMAC-SHA256 雙向身分證明（綁定雙方 `identityId`、雙方公鑰與雙方 nonce）**。
     - 任一端驗證失敗（未配對裝置、同名冒充、金鑰被清除或竄改）立即 **Fail-Closed** 回傳 `AUTH_REJECTED` 並中斷連線，絕不降級或自動信任新身分；唯有明確原因（單端資料清除、手動解除配對）才提示使用者重新配對。
     - 驗證通過後，結合 `ecdhSharedSecret || masterPairKey` 與雙端新 nonce 經 HKDF-SHA256 衍生**全新 `SessionKeys`（AES-256-GCM 金鑰與新 IV salt）**，啟用全新 `txCounter = 1L` 與全新防重放視窗，徹底杜絕 nonce 重用與 counter 衝突。
3. **版本相容與 GATT 序列佇列**：
   - 封包標頭支援 `PROTOCOL_VERSION_V1 (1)` 與 `PROTOCOL_VERSION_V2 (2)`，保留既有 20-byte BLE ATT 分片、CRC-32C、ACK／退避重試與 LRU 去重。
   - `BleMobileGattClient` 改為嚴格序列執行：`connect -> requestMtu(247) -> (onMtuChanged 或 1.5s 逾時備援) -> discoverServices() -> enableNotify(CCCD)`，且每次 `writeCharacteristic` 皆以 `CompletableDeferred` 等待 `onCharacteristicWrite()` 完成回呼。
4. **預設車機與有界待傳佇列（P0-B）**：
   - 首次配對自動設為預設車機；支援多車機清單與切換預設項。
   - 手機收到 `ACTION_SEND` 時若預設車機存在且開啟自動傳送，立即執行有界掃描／重連／靜默驗證／傳送；唯收到車機加密 ACK 才顯示成功。若暫時無法連線，存入有界（最多 5 筆、TTL 10 分鐘、依 `messageId` 去重、可手動重試或取消）的待傳佇列。

## 3. 後果
- 正面：徹底消除每次重配對問題，跨 BLE RPA 輪換、App 強關、重開機仍自動靜默重連；具備前向保密與嚴格防冒充／防重放保護；保留與既有 v1 單元測試相容。
- 負面：已安裝 alpha.1 的配對紀錄因缺乏長期 `identityId` 與 `masterPairKey`（且 alpha.2 正式簽章亦為新憑證），升級至 alpha.2 正式簽章版後須執行**一次**首次 SAS 配對，之後即可永久免重複 SAS。
