# T06 實作摘要

- 新增 `DisplayNameRules`、peer metadata 與 `STATUS_PING` 能力探測；擴充 code 16/17、metadata ACK 狀態及 ACK 前驗證。既有認證欄位與 HMAC 路徑未改。
- 加入本機顯示名稱 profile、peer metadata sidecar（保留 legacy 8 欄記錄）與 revision 防回滾；BLE/LAN 使用動態名稱、加密能力協商及已配對對端同步。未認證 `CHAR_INFO_READ` 僅解析成提示，不寫入 peer store。
- 手機設定新增名稱編輯、重設、驗證文案及同名 peer ID hint；車機 service 提供 profile 與 `notifyLocalDisplayNameChanged(context)` 接線入口。
- 受明確禁改清單限制，未修改車機 Settings Activity、layout 或字串資源；車機設定畫面編輯控制項需由主控整合。
- 新增 core protocol、local profile 與 LAN metadata 測試。未執行 Gradle／模擬器（依任務限制）；已執行 `git diff --check` 與 mobile 字串 XML／重複名稱檢查。

Commit：`dc2103beb4617e88657e3c15881887baac1ad45e`（`alpha7/ble-name`）。

## 跨 Provider 審查修正

- 修復 `decodeHint()` Kotlin 區塊本體、nullable metadata provider 與舊三參數 auth server 建構子相容性；BLE 先完成 CCCD 訂閱，並移除握手期間選用的 `CHAR_INFO_READ`。
- LAN 探測回覆與 metadata 工作改為獨立 coroutine，分享 ACK 後以有界等待收斂 metadata（末輪上限 2.5 秒）；能力、nonce、工作與 BLE/LAN 確切會話綁定，並在 GATT 寫入前驗證 session generation。
- Peer store 改用以 prefs name 共用的 process lock 與已確認落盤快照；地址更新保留名稱 sidecar，metadata 只在信任記錄存在且原子提交成功時套用。Local display profile 同樣只讀取已提交快照。
- LAN 首配改為 `PAIR_COMMIT` 驗證成功後才儲存信任；metadata 預設拒絕、取消例外傳播，重複 `STATUS_PING` 不重複回覆。
- 名稱驗證先拒絕原始控制字元，補強 CGJ／variation selector 與 pictograph；`CHAR_INFO_READ` 僅在確認完整新格式後 percent-decode；BLE 改名推送結果反映實際 ACK。
- 增補名稱負面案例、CHAR_INFO legacy percent 相容與 LAN 首配保存時序測試。依要求未執行 Gradle／模擬器；`git diff --check` 通過。

修正 commits：`5845d88d3fb7bc3bbeda1cf3bbd9064173f9da61`、`fdb60514039ffe61322c4ea58365df5cbeed6063`（`alpha7/ble-name`）。第二個 commit 另確保被拒絕的舊認證不會刪除目前有效的 BLE metadata session。

## Codex 複審末輪修正

- BLE 手機端在 CCCD descriptor write 成功後即標記連線就緒；握手期間不再發起選用的 `CHAR_INFO_READ`，避免與 GATT 操作佇列競爭。
- LAN 分享 ACK 後最多等待 2.5 秒，讓探測工作及已啟動的雙向 metadata SYNC 有界收斂；驗證配對提交後，只有持久化 callback 成功才回覆 `PAIR_COMMIT_ACK`，否則回覆 `AUTH_REJECTED`。
- Peer store 與本機名稱 profile 在 `commit()` 失敗時，於共用鎖內還原 SharedPreferences 記憶體值至已確認快照；`setDefaultPeer()` 的存在檢查亦與寫入共用鎖。
- BLE metadata jobs 綁定具唯一 connection ID 的 ActiveSession，通知／加密傳送核對目前 session，舊連線終止時取消其工作。
- 名稱驗證補拒 U+2063，並將 U+2B1C 加入支援的 pictograph；新增對應測試及 LAN 信任保存失敗拒絕測試。
- 已執行 `git diff --check`；未執行 Gradle／模擬器（依要求）。

修正 commit：`f54d48d69f4b33bbc07065a12cec085b60741dba`（`alpha7/ble-name`）。
