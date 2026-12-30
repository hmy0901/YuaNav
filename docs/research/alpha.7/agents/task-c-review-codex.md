# YuaNav v0.1.0-alpha.7 跨 Provider 安全與相容性審查

| 欄位 | 值 |
| --- | --- |
| Provider | `codex` |
| Model | `gpt-6.2-sol` |
| Effort | `high` |
| 日期 | 2026-12-31（臺灣時間） |
| 審查對象 | `copilot/auto` 的 `alpha7/ble-name`，`dc2103b`（`dc2103beb4617e88657e3c15881887baac1ad45e`） |
| 差異基準 | `git diff b60184d..dc2103beb4617e88657e3c15881887baac1ad45e`，共 23 檔 |
| 混版基準 | `v0.1.0-alpha.6` 標籤指向 `eeb4ee6`。相關程式碼與 `b60184d` 相同 |

**建議暫緩合併。** 有 4 項 BLOCKER、5 項 P1、8 項 P2。使用專案鎖定的 Kotlin 2.2.10 直接對既有工作樹中的 `core-protocol` 原始碼與測試做唯讀編譯診斷，確認兩類主程式編譯錯誤及舊測試呼叫不相容。BLE、LAN 與 Android 儲存問題為靜態判定。行號預設以 `dc2103b` 為準，另行標註 alpha.6 的參照。未執行 Gradle、模擬器或測試案例。

## BLOCKER

### B1｜Kotlin 2.2.10 拒絕 `decodeHint()` 的提前回傳

`PeerMetadata.kt:97–121` 使用 `= try { … }` 表達式函式本體，編譯器在 `:105`、`:107`、`:115`、`:117` 拒絕 `return null`。即使目前正式路徑沒有呼叫 `decodeHint()`，`core-protocol` 依然無法編譯。將函式改為區塊本體，即可保留原有的忽略非法提示行為。版本鎖定見 `gradle/libs.versions.toml:3`。[Kotlin 語言版本說明](https://kotlinlang.org/docs/whatsnew23.html)

### B2｜兩端直接呼叫可為 null 的 metadata provider

`SessionAuthenticator.kt:65`、`:261` 宣告的是可為 null 的函式，`:164`、`:413` 卻直接 `localMetadataProvider()`，兩處均由 Kotlin 2.2.10 診斷確認。先使用 `localMetadataProvider?.invoke()` 取得選用擴充欄位，無值時維持舊版編碼。

### B3｜建構子改動使既有配對與重連測試無法編譯

`SessionAuthenticator.kt:256–262` 在必要的 `lookupTrustedPeer` 後新增兩個函式參數。既有尾隨 lambda 綁到新的最後一個參數，造成必要 lookup 缺少，lambda 簽章也不符。直接編譯確認 `PermanentPairingAndReconnectTest.kt:33`、`:60`、`:123` 均失敗，`BleRadioRecoveryTest.kt:38` 採用相同的不相容呼叫。保留既有三參數呼叫形式，或改以具名 lookup 參數更新所有呼叫端。

### B4｜BLE 選用名稱讀取可能讓必要的 CCCD 訂閱逾時

`BleMobileGattClient.kt:651–685` 發出非同步 `readCharacteristic()` 後立即送 CCCD `writeDescriptor()`。AOSP 的兩項操作共用 GATT busy 狀態。讀取尚未完成時，descriptor 寫入可立即回傳 busy 或 `false`，程式忽略傳回值，也沒有在 `onCharacteristicRead` 後補送。連線就等不到用來完成 `connectedReadyDeferred` 的 `onDescriptorWrite`，最終在 `BleMobileGattClient.kt:309–313` 逾時。alpha.6 車機也提供相同 `CHAR_INFO_READ`（alpha.6 `BleHeadunitGattServer.kt:337–348`），因此 alpha.7 手機的首次配對、靜默重連和分享均可能受影響。先完成必要的 CCCD 訂閱，再於序列化的 GATT 佇列中最佳努力地讀取提示。[AOSP BluetoothGatt 實作](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/framework/java/android/bluetooth/BluetoothGatt.java)

## P1

### P1-1｜LAN 讀取迴圈在等自己必須讀取的 ACK，分享完成又會取消同步

`LanFallbackTransport.kt:169–187`（車機）、`:379–405`（手機）在各自唯一的 socket 讀取迴圈內直接呼叫 `sendEncryptedReliable()` 回覆探測。回覆後會等待 ACK（`ReliableSession.kt:183–198`），但該 ACK 只有同一讀取迴圈能餵入。即使對端已發出 ACK，讀取端仍可能卡到重試逾時，延誤後續 `SHARE_LINK` 或能力回應。雙端同時探測會放大此問題。另在 `LanFallbackTransport.kt:406–437`，手機收到分享 ACK 後立即取消探測和讀取並關閉 socket，即使對端的 `SYNC` 還在路上。`LanMetadataSyncIntegrationTest.kt:73–85` 要求雙向寫入，卻無法保證這個時序。讓讀取端持續消費 ACK，將需等 ACK 的回覆交給會話內的其他工作，並為已啟動的同步保留有界的結束時機。

### P1-2｜BLE／LAN 共用資料但各自加鎖，revision 可被較舊寫入覆蓋

`MobileTransferStateHolder.kt:57–66`、`:72–97` 各自建立 `AndroidKeystorePeerStore`，兩者使用相同 prefs（`AndroidKeystorePeerStore.kt:76–81`）。`updatePeerMetadata()` 的 `@Synchronized` 僅鎖當前實例（`:192–228`）。兩端並行可讀到同一舊 revision，各自判定可寫入，較舊版本最後提交時仍會覆蓋較新版本。`updateLastKnownAddress()` 也用舊快照重寫整筆（`:113–135`、`:181–189`），可覆回舊名並使 sidecar 比對失敗、revision 回到 0（`:255–268`、`:295–305`）。此外，metadata 寫入會帶回原記錄的金鑰欄位，若另一實例在讀取與 commit 間已撤銷配對，原本移除的信任記錄可能被寫回（`:212–239`，撤銷呼叫見 `MobileMainActivity.kt:396–405`、`HeadunitSettingsActivity.kt:829–845`）。修正須涵蓋所有讀取後更新及撤銷，以共用儲存層交易或共用鎖維持一致性。

### P1-3｜寫入失敗後，重試可能收到未落盤的 `STATUS_OK`

`AndroidKeystorePeerStore.kt:206–228` 遇 `commit() == false` 時回 `BAD_FORMAT`，但 Android `SharedPreferences` 在磁碟寫入前已更新記憶體。`ReliableSession.kt:189–194` 為 metadata 重試建立新 messageId，接收端可直接命中同 revision、同名的 `OK`，完全跳過重試落盤。程序重啟後可能恢復舊值。同樣地，`LocalDisplayNameStore.kt:47–64`、`:123–140` 的下一次 `profile()` 會讀到失敗寫入的記憶體值，後續仍可能同步出去。現有 `LocalDisplayNameStoreTest.kt:30–51`、`:63–79` 的 fake 把失敗模擬成記憶體也完全不變，未涵蓋此行為。應讓冪等判斷與 provider 以確認已持久化的快照為準，或使用能提供相應交易保證的儲存層。[AOSP SharedPreferencesImpl 實作](https://android.googlesource.com/platform/frameworks/base/+/HEAD/core/java/android/app/SharedPreferencesImpl.java)

### P1-4｜能力標記未綁定確切會話，重連競態可讓 code 16 跨到未確認的連線

在穩定的單一會話中，alpha.6 的一般 ACK 無法啟用 code 16/17。例外是跨會話狀態混用。LAN 的 `activeChannels` 與 `metadataCapablePeers` 都以 peer ID 當鍵，新的 socket 可先取代 channel，卻沿用舊 socket 的能力，舊 socket 退出時也可能把新會話的能力刪掉（`LanFallbackTransport.kt:67–68`、`:101–109`、`:165–191`、`:217–243`）。BLE 車機按位址、手機按 peer ID，亦有舊工作在新連線建立後寫回標記的窗口，手機還會在發送時讀取全域 `activeGatt`（`BleHeadunitGattServer.kt:340–347`、`:565–575`、`:581–627`，`BleMobileGattClient.kt:487–498`、`:517–542`、`:569–595`、`:794–820`）。新會話若為降級後的 alpha.6，可能收到它無法解碼的 code 16。code 17 的直接發送仍由匹配的 nonce 控制，但舊 BLE channel 的工作也可能在 GATT 更換後送出舊會話資料。應把 nonce、能力旗標、寫入目標和協商工作綁到同一 channel／socket／GATT 世代，並在會話結束時取消。

### P1-5｜既有 LAN 首配在驗證 `PAIR_COMMIT` 前就寫入信任

`HeadunitLinkReceiverService.kt:272–290` 在車機使用者核准 SAS 的 callback 立即保存長期金鑰與名稱。`LanFallbackTransport.kt:126–138` 其後才讀取並驗證對端的 `PAIR_COMMIT`，因此即使最終沒有有效提交，車機也可能保留信任。這是 `b60184d` 已有的行為（基準版 `HeadunitLinkReceiverService.kt:252–271`、`LanFallbackTransport.kt:94–105`）。本次差異保留該路徑，故不能為 LAN 首配的原子性簽核。應在提交驗證成功後才持久化，並把寫入結果納入回覆。

## P2

### P2-1｜收到探測重送時，重複執行回覆工作

`ReliableSession.kt:258–267` 已重送快取 ACK，並將訊息標記 `isDuplicate = true`。BLE 手機、BLE 車機、LAN 雙端仍對每個重複 `Request` 再送一次可靠 `Response`（`BleMobileGattClient.kt:769–780`、`BleHeadunitGattServer.kt:450–458`、`:581–591`、`LanFallbackTransport.kt:170–184`、`:387–401`）。沒有請求／回應無窮迴圈，因為 `Response` 僅完成等待者，但重送會放大工作量。另在 BLE 並行收包下，第一個 metadata callback 若尚未完成，第二份同封包會先收到 `REJECTED_REPLAY`，因為 counter 已登記而 ACK 尚未入快取（`ReliableSession.kt:37–75`、`:258–294`）。對已完成探測去重，對處理中的同 messageId 共用最終驗證結果。

### P2-2｜通道的預設 callback 可對未驗證的 metadata 回 OK

`ReliableSession.kt:120–132` 的預設 metadata callback 直接回 `STATUS_OK`，`:278–294` 不自行解碼。四條正式 BLE／LAN 路徑都有傳入驗證器，但其他呼叫端若沒有安裝 callback，會在既無解碼也無持久化時回成功。預設應回拒絕狀態。`DisplayNameAndPeerMetadataTest.kt:69–94` 只驗證有安裝 callback 時能回衝突。

### P2-3｜取消被吞掉，傳輸抽象也有條件性的 Mutex 互鎖

`ReliableSession.kt:185–205` 在鎖外等協定 ACK，正式 BLE 的鎖順序是通道 `sendMutex` → GATT `writeMutex` → Android 寫入 callback（`BleMobileGattClient.kt:569–595`、`:688–695`），未找到反向取得通道鎖的路徑。LAN 的主要問題是 P1-1 的讀取迴圈自等。不過通道介面允許用同步轉送的 `sendRawChunk`（`ReliableSession.kt:120–139`，`DisplayNameAndPeerMetadataTest.kt:78–90`），雙端若同時在 `sendMutex` 內直呼對方接收器，而接收器又使用對方的 `sendMutex` 送 ACK，會形成鎖等待，且 `ackTimeoutMs` 在其後才啟動（`ReliableSession.kt:183–188`、`:289–326`）。此外，`:201–204`、`:278–285` 把可能的 `CancellationException` 轉成 `Failed` 或 `BAD_FORMAT`，應讓取消傳播並確保等待表清理。傳輸契約須明訂不可同步回呼，或讓出站佇列解除重入。

### P2-4｜Unicode 邊界控制字元被剝除，零寬及 ZWJ 規則未完整

`DisplayName.kt:19–28`、`:53–95` 先 trim 再驗證，會默默移除名稱兩端屬於空白的禁止字元，例如換行、定位字元與行／段落分隔。percent decode 走同一路徑，故同樣接受該類邊界輸入。這些字元未進入輸出，但違反拒絕規則。`:103–167` 的明列清單也允許部分 Unicode 預設可忽略字元，例如 `U+034F` 或單獨的 variation selector，未要求至少有可見基底。`isExtendedPictographic()` 用區間近似 Unicode 屬性，漏掉有效 pictograph，例如 `U+2B1B`。應分開檢查原輸入與正規化結果，並用固定版本的 Unicode 資料驗證不可見字元及 ZWJ 序列。[Unicode UAX #29](https://www.unicode.org/reports/tr29/#Grapheme_Cluster_Boundary_Rules) · [Unicode UAX #44](https://www.unicode.org/reports/tr44/#Property_List)

### P2-5｜`CHAR_INFO_READ` 舊版名稱被誤解碼，讀出的提示未接到畫面

`CharInfoReadCodec.kt:34–62` 在辨識擴充格式前一律 percent-decode 名稱。alpha.6 寫的是原始名稱（alpha.6 `BleHeadunitGattServer.kt:345–348`），因此含字面 `%` 的合法舊名稱可能被捨棄或改寫。辨識完整新版格式後再解碼可保留舊提示。`BleMobileGattClient.kt:697–719`、`:788–792` 只存 `pendingCharInfoHint`，無正式呼叫端讀取。掃描清單用的是 `BluetoothDevice.name`，首配用握手的名稱（`BleMobileGattClient.kt:184–200`、`:323–335`，`MobileMainActivity.kt:659–662`）。若產品要顯示此提示，應直接接到待驗證 UI 並維持和可信記錄隔離。

### P2-6｜手機改名結果及已顯示的對端名稱未繫結同步結果

`BleMobileGattClient.kt:535–546` 無論 `ACK` 狀態、逾時或失敗，`pushLocalDisplayNameIfConnected()` 呼叫發送後皆回 `true`。`MobileTransferStateHolder.kt:53–55` 只有 BLE 即時通知路徑，手機 LAN 連線只在分享期間存在（`LanFallbackTransport.kt:327–437`）。收到對端改名時，`MobileMainActivity.kt:124–134`、`:320–347` 也只有重新整理時會重讀，畫面開著可能保留舊名。手機設定的確認按鈕先拒絕空白（`MobileSettingsActivity.kt:125–145`），與 `LocalDisplayNameStore.kt:55–62` 的空白重設語意不同，只有中立按鈕能重設。可將落盤、遠端同步及畫面更新各自接到對應結果。

### P2-7｜同名隔離在儲存層成立，車機清單仍可能讓使用者選錯

手機主清單有顯示同名項目的 ID 片段，但固定截取六個十六進位字元，碰撞時文字仍相同（`MobileMainActivity.kt:329–347`）。車機清單只顯示名稱與 transport，同名同 transport 無法目視區分，撤銷確認視窗也未顯示 ID（`HeadunitSettingsActivity.kt:829–845`）。此提交的車機改名僅有 service 接線（`HeadunitLinkReceiverService.kt:74–79`、`:177–185`、`:203–206`），車機設定入口由主控另行整合。整合時應讓雙端列表與撤銷確認能辨認相同名稱的對端。

### P2-8｜既有更新 UI 繞過選用 PAT 開關

手機更新檢查／下載呼叫的 `loadToken()` 在 `MobileSettingsActivity.kt:295–302`、`:341–350` 可正確解析為 `String?`，未發現名稱功能導致的編譯錯誤。兩端原有 UI 皆直接讀 PAT（另見 `HeadunitSettingsActivity.kt:1017–1024`、`:1063–1072`），未使用 `KeystorePatStore.kt:81–103` 中尊重選用開關的 `loadActiveTokenOrNull()`，因此遇到 GitHub fallback 條件仍可能使用既有 PAT（`GitHubPrivateUpdater.kt:291–317`、`:360–376`）。檢查版本也仍寫死 `0.1.0-alpha.6`。兩者均為基準版已有的發行整合問題。

## OK

- **身分及密碼學輸入。** `ProtocolCrypto.kt` 在基準與目標的 Git blob 相同（`ee384eb3d9627e56245bef102f3d54293241d4a5`）。身分仍由 `LocalDeviceIdentityStore.kt:15–35` 的持久 UUID 決定，`ProtocolCrypto.kt:119–123` 的 `identityHint6` 僅用 identityId。`ProtocolCrypto.kt:184–227`、`:232–318`、`:379–436` 與 `SessionAuthenticator.kt:102–138`、`:141–165`、`:194–252`、`:278–337`、`:345–445` 顯示 SAS、`masterPairKey`、commit MAC、重連 HMAC 與新會話金鑰的輸入均未納入 `displayName`。目標提交全庫未見 `BluetoothAdapter.setName` 呼叫或 Kotlin adapter `.name` 賦值，車機廣播仍關閉系統裝置名稱（`BleHeadunitGattServer.kt:301–314`）。
- **穩定會話的混版協定。** alpha.6 `ProtocolModels.kt:32–54` 支援 `STATUS_PING` code 6，並拒絕未知 code。alpha.6 `ReliableSession.kt:229–254` 會回一般 ACK，`BleHeadunitGattServer.kt:416–423`、`BleMobileGattClient.kt:656–684` 及 `LanFallbackTransport.kt:130–136`、`:275–288` 都沒有能力回應邏輯。alpha.7 探測須收到精確的 13-byte magic／subtype／nonce 回應且 bit 0 成立，最多兩輪，無回應即安全降級（`PeerMetadata.kt:125–159`、`BleMobileGattClient.kt:794–820`、`BleHeadunitGattServer.kt:595–619`、`LanFallbackTransport.kt:212–245`、`:406–433`）。回應 subtype 只完成 waiter，沒有再次回應。`SessionAuthPayload` 仍以既有五個長度欄位為基礎，alpha.6 `ProtocolModels.kt:434–449` 本來就忽略尾端，alpha.7 亦可讀取無擴充的資料（`ProtocolModels.kt:399–421`、`:442–458`）。混版執行期仍受 B4 和 P1-4 限制。
- **認證及 Pre-ACK 正常路徑。** `ReliableSession.kt:228–294` 先驗證加密旗標與 AEAD，再檢查重放並在發送 metadata ACK 前執行 callback。四條正式路徑都使用已驗證會話的 `peerIdentityId`（`BleMobileGattClient.kt:517–532`、`BleHeadunitGattServer.kt:421–444`、`LanFallbackTransport.kt:148–164`、`:350–376`）。已處理的重送可取回快取狀態。`CHAR_INFO_READ` 僅寫入提示變數（`BleMobileGattClient.kt:788–792`），`SESSION_AUTH` 尾端提示未用於授權或 peerStore 更新（`PeerMetadata.kt:93–121`、`SessionAuthenticator.kt:194–252`、`:425–445`）。
- **封包邊界、版本排序與身分隔離。** `PeerMetadata.kt:44–71` 先檢查 29–124 bytes、magic、schema、名稱長度 1–96、精確剩餘長度及非負 revision／時間，再用嚴格 UTF-8。`AndroidKeystorePeerStore.kt:193–228` 在序列處理時拒絕較小 revision、拒絕同版異名、接受同版同名，保留既有八欄記錄並遮蔽未知能力位。sidecar 前綴為 `peer_meta_v1_`，舊記錄掃描只接受 `trusted_peer_`，兩者都以完整 peer ID 為鍵（`:138–158`、`:231–239`、`:293–318`）。同名不會共用金鑰、revision 或預設裝置；跨執行緒例外見 P1-2、P1-3。
- **Unicode 已有的界線。** `DisplayName.kt:14–47` 使用 `\X` 計算延伸字素簇、NFC 後檢查 24 簇和 96 UTF-8 bytes，並拒絕 malformed UTF-8 與未配對的 surrogate（`:169–182`）。`CharInfoReadCodec.kt:25–44` 先切欄位再做一次解碼，`DisplayName.kt:50–74` 解碼後重跑同一驗證。逸出的管線符只成為名稱內容，未見二次解碼或跨欄注入路徑。全長與內嵌的控制／bidi 檢查均有明確程式碼，邊界例外見 P2-4。[Android Pattern 參考](https://developer.android.com/reference/java/util/regex/Pattern)
- **差異與資源檢查。** `git diff --check` 通過，修改的五個 XML 可解析，四組 `strings.xml` 無重複字串名稱。新增的 `DisplayNameAndPeerMetadataTest.kt:15–94`、`LocalDisplayNameStoreTest.kt:13–60`、`LanMetadataSyncIntegrationTest.kt:23–85` 僅做程式碼審閱，未執行。尚無實機混版、雙向 ACK 遺失、跨 store 競態及 Android 磁碟提交失敗的驗證結果。

## 複審 `fdb6051`｜2026-12-31（臺灣時間）

複審 `git diff dc2103b..fdb6051`，涵蓋 `5845d88` 與 `fdb60514039ffe61322c4ea58365df5cbeed6063`。**仍有 1 項 BLOCKER、4 項 P1，建議暫緩合併。** 下列行號以 `fdb6051` 為準。以 Kotlin 2.2.10 直接檢查 `core-protocol`、`transport-ble` 與 `transport-lan` 的主程式與測試原始碼，編譯器未回報原始碼錯誤，最後在預設為不可寫的輸出路徑停止，未產生 class 檔。`git diff --check` 通過。未執行 Gradle、測試案例或實機驗證。

### 殘留 BLOCKER 與 P1

| 項目 | 複審結果 |
| --- | --- |
| **B4 · BLOCKER** | CCCD 已正確先寫，且立即拒絕會結束初始化（`BleMobileGattClient.kt:709–735`）。但選用的 INFO 讀取若啟動成功、callback 晚到或未到，500 ms 後程式只把應用層標記清空並宣告連線就緒，AOSP 仍可能維持 GATT busy。隨即發出的首配／重連寫入只隔 25 ms 再試一次，仍 busy 就中止握手（`BleMobileGattClient.kt:773–807`、`:598–633`）。選用讀取應與握手隔離，或等 GATT 完成操作後才讓必要寫入前進。[AOSP BluetoothGatt](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/framework/java/android/bluetooth/BluetoothGatt.java) |
| **P1-1** | LAN 雙端已將可靠的探測回應移出讀取迴圈（`LanFallbackTransport.kt:197–214`、`:419–447`）。手機分享 ACK 後仍只等待自己的 `probeJob`，上限 1.5 秒，接著取消接收並關 socket，未等待車機送來的中繼資料。手機送出的 `SYNC` 若丟了 ACK，也可能在 3 秒重試前被取消（`LanFallbackTransport.kt:413–417`、`:449–481`）。單向同步完成或分享成功，仍不足以判定雙向同步完成。 |
| **P1-3** | 同一筆失敗立即重試時，peer 與本機 profile 已使用已確認快照（`AndroidKeystorePeerStore.kt:230–270`、`LocalDisplayNameStore.kt:130–156`）。但 peer store 失敗時只保留舊的應用層快照，未將 SharedPreferences 的記憶體 map 還原。下一筆成功的其他設定寫入或位址更新會序列化整份 map。例如失敗改名後更新位址，可把舊名與先前失敗寫入的新 sidecar 一起落盤，重啟後 sidecar 不符會使已確認的 revision 回到 0（`AndroidKeystorePeerStore.kt:83–95`、`:208–218`、`:245–270`、`:316–318`、`:344–355`）。[AOSP SharedPreferencesImpl](https://android.googlesource.com/platform/frameworks/base/+/HEAD/core/java/android/app/SharedPreferencesImpl.java) |
| **P1-4** | LAN 已按 socket 綁能力，手機 BLE 發送綁定原本的 GATT。車機 BLE 仍用 `it.device === device` 判斷斷線，AOSP 每次 callback 都會重建 `BluetoothDevice`，因此斷線時可能留下舊會話。已啟動的 metadata 發送或重試在送每個 chunk 時只比較 GATT server 世代，通知依位址路由，同址重連仍可能收到上一會話的 code 16／17（`BleHeadunitGattServer.kt:344–369`、`:440–455`、`:650–670`、`:690–702`）。`fdb6051` 移除驗證失敗時的清理，並未修補斷線與寫入的世代檢查。應使用每條連線的識別，在發送時核對當前會話並取消舊工作。[AOSP BluetoothGattServer](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/framework/java/android/bluetooth/BluetoothGattServer.java) · [AOSP BluetoothAdapter](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/framework/java/android/bluetooth/BluetoothAdapter.java) |
| **P1-5** | 有效 commit proof 與使用者核准已先於信任寫入（`LanFallbackTransport.kt:146–164`）。但 `onPairingCommitted` 回傳 `Unit`（`LanFallbackTransport.kt:58–59`），車機丟棄 `saveTrustedPeer()` 的 Boolean（`HeadunitLinkReceiverService.kt:303–318`），即使落盤回 `false` 也會送成功 `PAIR_COMMIT_ACK`。手機會把配對視為成功並保存單邊信任（`LanFallbackTransport.kt:342–359`、`MobileMainActivity.kt:756–775`）。成功 ACK 仍須取決於落盤結果。 |

### 其餘指定項目

| 項目 | 複審結果 |
| --- | --- |
| **B1–B3** | **已閉環。** `decodeHint()` 改為區塊本體，兩端可空 provider 改用安全呼叫，並保留舊三參數建構子。Kotlin 2.2.10 檢查涵蓋既有尾隨 lambda 呼叫（`PeerMetadata.kt:97–123`、`SessionAuthenticator.kt:158–165`、`:256–269`、`:412–420`）。 |
| **P1-2** | **原 P1 競態已閉環。** revision 比較、位址欄位更新與撤銷使用同一把跨實例鎖（`AndroidKeystorePeerStore.kt:82–86`、`:207–289`、`:364–368`）。另有低優先度的預設裝置競態，`setDefaultPeer()` 在取得共用鎖前先查存在性，可能與撤銷交錯並留下失效的預設 ID（同檔 `:197–204`）。 |
| **P2-1** | **部分修復。** BLE 與 LAN 的重複 `STATUS_PING` 已略過。Pre-ACK 處理期間，counter 已登記但 ACK 尚未快取，並行副本仍可能先收到 `REJECTED_REPLAY`（`ReliableSession.kt:38–76`、`:260–298`）。 |
| **P2-2** | **已閉環。** 未安裝 metadata callback 時預設回 `STATUS_METADATA_UNAUTHORIZED`（`ReliableSession.kt:129–132`），有對應測試程式碼（`DisplayNameAndPeerMetadataTest.kt:103–128`）。 |
| **P2-3** | **部分修復。** 核心已重新拋出取消並清理 pending ACK，但同步直送的傳輸仍可讓雙方同時持有自己的 `sendMutex`，再嘗試取得對方的 ACK 寫入鎖。協定 ACK 逾時於釋鎖後才開始（`ReliableSession.kt:184–206`、`:280–298`、`:322–330`）。 |
| **P2-4** | **部分修復。** 原始輸入在 trim 前檢查，且已拒絕 `U+034F` 與獨立 variation selector；仍允許部分預設可忽略字元，如 `U+2063`。pictograph 白名單只補 `U+2B1B`，仍漏掉 `U+2B1C` 等正式資料中的碼位（`DisplayName.kt:19–40`、`:114–187`）。[Unicode Emoji 資料](https://unicode.org/Public/17.0.0/ucd/emoji/emoji-data.txt) |
| **P2-5** | **部分修復。** 一般 legacy 名稱保留字面 `%`，完整新版尾段才解碼（`CharInfoReadCodec.kt:34–77`）。`pendingCharInfoHint` 仍只有寫入，畫面依舊使用掃描或握手的名稱（`BleMobileGattClient.kt:880–884`、`:184–213`、`:335–348`，`MobileMainActivity.kt:656–663`）。 |
| **P2-6** | **部分修復。** BLE 發送結果已檢查 `STATUS_OK`，呼叫者仍丟棄結果（`BleMobileGattClient.kt:553–569`）。手機改名通知仍只接 BLE，已開啟的裝置清單未訂閱名稱更新；空白仍只可用重設按鈕處理（`MobileTransferStateHolder.kt:53–55`、`MobileMainActivity.kt:320–347`、`MobileSettingsActivity.kt:125–145`）。 |
