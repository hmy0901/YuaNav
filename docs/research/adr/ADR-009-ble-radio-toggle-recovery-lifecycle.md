# ADR-009：BLE 藍牙開關（Radio OFF/ON）復原狀態機與 Generation Token 隔離

- **日期**：2026-12-27
- **狀態**：已採納（`v0.1.0-alpha.3`）

## 問題背景（alpha.2 S25 Ultra + Tab S9 實機回報）
alpha.2 於 S25 Ultra + Tab S9 實機測試「App 關閉重啟免配對」已通過，但「關閉再開啟藍牙後免配對」**失敗**。

## 根因定位
1. **車機端未監聽 `BluetoothAdapter.ACTION_STATE_CHANGED`**：藍牙關閉後系統銷毀既有 `BluetoothGattServer` 與 `BluetoothLeAdvertiser`；重開藍牙後 `HeadunitLinkReceiverService` 仍保留已失效之非空 `bleServer` 參考，`if (bleServer != null) return` 導致永不重啟 GATT Server 與廣播。
2. **手機端缺乏 Generation Token 與廣播監聽**：藍牙關閉時未立即清除舊 `BluetoothGatt`、`controlReassembler` 與待處理回呼；重開後舊連線之延遲 `onConnectionStateChange(DISCONNECTED / status=133)` 會污染並摧毀新連線，且重連優先嘗試連線已輪換之舊 RPA MAC 導致 8 秒逾時卡死。
3. **Android 10–17 / Samsung HAL 啟動競態**：`STATE_ON` 剛發出時 `bluetoothLeAdvertiser` 或 `addService()` 尚未完全就緒，未等待 `onServiceAdded()` 即開始廣播或單次失敗即放棄。

## 決策
1. 新增 `BluetoothRadioLifecycleMonitor`（監聽 `BluetoothAdapter.ACTION_STATE_CHANGED`，採 `RECEIVER_NOT_EXPORTED` 安全接收系統廣播）與純狀態機 `BleRadioRecoveryController`。
2. **長期信任與短期會話嚴格分離**：`TURNING_OFF / OFF` 只遞增單調 `generation` 並釋放執行期 GATT／掃描／廣播控制代碼與重組緩衝區，**絕不觸碰或清除** `AndroidKeystorePeerStore` 與 `LocalDeviceIdentityStore`。
3. **Generation Token 全回呼防禦**：`BleHeadunitGattServer` 與 `BleMobileGattClient` 之所有回呼皆驗證當前 `generation`（與 `activeGatt === gatt`），徹底丟棄舊世代延遲事件。
4. **有界指數退避恢復**：車機端於 `STATE_ON` 或暫時性 `onStartFailure` 時採 `[300, 650, 1300, 2500, 4000] ms` 有界退避重啟並等待 `onServiceAdded()` 後才啟動 ScanResponse hint 廣播；手機端優先掃描 6-byte hint，並於 `STATE_ON` 穩定後安全續傳未過期且未取消之待傳佇列。
5. 維持 Wire Protocol v2 雙向驗證與 Fail-Closed 安全模型，不降級信任條件，不碰觸 HFP/A2DP/AVRCP。
