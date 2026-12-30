# YuaNav v0.1.0-alpha.7｜Task C 雙端自訂 YuaNav 藍牙顯示名稱協定與 alpha.6↔alpha.7 混版相容性設計

| 欄位 | 值 |
| --- | --- |
| provider | `opencode` |
| model | `opencode/deepseek-v4.1-flash-free` |
| effort | `high` |
| 日期 | 2026-12-31（Asia/Taipei） |
| 程式碼基準 | `b60184d2678144deb76f67218be2ee9c01fc4cc2` 工作樹；目前雙端皆為 `0.1.0-alpha.6`（`mobile/build.gradle.kts:17–28`、`headunit/build.gradle.kts:17–28`） |
| 任務性質 | **唯讀設計與安全審查**；未修改原始碼、建置檔、設定或既有文件；未執行 Gradle／模擬器／commit／branch／push，亦未讀取 `~/.yuanav-signing/` |

本文所有「已確認」為靜態讀碼可得；「待實機」為 Android GATT／OEM 行為仍需實測。所有設計提案皆以既有程式路徑與行號為依據；新增檔案為建議路徑，不宣稱已存在。

---

## 1. 發版判斷與核心結論

**可行且不需任何金鑰、身分、SAS、配對提交或 OS 藍牙名稱變更。** `displayName` 完全沒有進入長期金鑰衍生、雙向 HMAC、`identityHint6`、配對提交 MAC、SAS 或會話金鑰：

- `computeIdentityHint6` 僅雜湊 `"YuaNav-hint-v2:$identityId"`（`core-protocol/src/main/kotlin/com/yuanav/protocol/ProtocolCrypto.kt:119–123`）。
- `derivePairingMaterial` 只使用 ECDH 共享密鑰、雙方 `identityId`、雙方臨時公鑰與雙方 nonce，沒有 `displayName`（`ProtocolCrypto.kt:184–227`）。
- `computeMobileAuthInitMac`（`ProtocolCrypto.kt:232–247`）、`computeHeadunitAuthRespMac`（`ProtocolCrypto.kt:249–268`）、`computeMobileAuthConfirmMac`（`ProtocolCrypto.kt:270–289`）、`deriveReconnectedSessionKeys`（`ProtocolCrypto.kt:291–316`）均未納入 `displayName`。
- `LocalDeviceIdentityStore` 的 `identity_id` 持久化與 `identityHint6` 只依賴穩定識別碼（`transport-ble/src/main/kotlin/com/yuanav/transport/ble/LocalDeviceIdentityStore.kt:22–36`）。
- `PairCommitPayload` 僅有 `identityId + commitMac`；配對提交驗證只比對 `identityId` 與 MAC（`core-protocol/src/main/kotlin/com/yuanav/protocol/ProtocolModels.kt:354–387`、`SessionAuthenticator.kt:295–326`）。
- 車機廣播明確 `setIncludeDeviceName(false)`，只播 Service UUID 與 6-byte `hint6` 廠商資料（`transport-ble/src/main/kotlin/com/yuanav/transport/ble/BleHeadunitGattServer.kt:286–294`）。全庫未見 `BluetoothAdapter.setName(...)` 呼叫；`BluetoothAdapter` 僅用於能力查詢／監聽電台狀態（`BleCapabilityInspector.kt:65–84`、`BluetoothRadioLifecycleMonitor.kt:48–62`）。

因此 alpha.7 只需把名稱從「建構期寫死字串」改成「動態本機設定檔 + 認證後同步的對端中繼資料」，即可免重新配對；但**不可**直接把新 `MessageType` 無條件送給 alpha.6，也不可把名稱塞入 HMAC 輸入或把 peer store 既有 8 欄格式改成 9 欄。

### 1.1 五個關鍵讀碼確認

1. **`SessionAuthPayload.decode` 会忽略 trailing bytes，不要求嚴格長度。** 依次讀完 5 個長度前綴欄位後立即回傳，沒有任何 `buf.remaining() == 0` 檢查（`ProtocolModels.kt:434–443`）；`readBytes` 只檢查各欄位邊界（`ProtocolModels.kt:445–450`）。故在 `proofMac` 後附加 TLV 不會讓 alpha.6 解碼失敗；但 `proofMac` 不涵蓋 trailing bytes（HMAC 函式輸入固定，見上），**trailing 只能當未認證提示，不能持久化為已驗證名稱**。
2. **`WireEnvelope.decode` 對未知 `MessageType` 嚴格拋 `ProtocolFormatException`。** `MessageType.fromCode` 找不到即拋錯（`ProtocolModels.kt:50–54`），解碼時於 payload/CRC 前即呼叫（`ProtocolModels.kt:174`）。alpha.6 收到未知 code 16/17 時，車機會在 `handleIncomingChunk` 捕獲後丟棄（`BleHeadunitGattServer.kt:416–428`、`:438–441`），手機端於 `scope.launch` 呼叫 `onRawChunkReceived` 未包捕獲（`BleMobileGattClient.kt:656–685`），且發送端會因無 ACK 重試 3 次（`core-protocol/src/main/kotlin/com/yuanav/protocol/ReliableSession.kt:169–183`）。**必須在確認 peer 支援新能力後才送 code 16/17。**
3. **既有 peer 記錄格式嚴格 8 欄。** `saveTrustedPeer` 以 `|` 串 8 欄（`AndroidKeystorePeerStore.kt:109–118`），`parseEntry` 要求 `parts.size == 8`，否則回傳 `null`（`:193–204`）。若直接把新欄位塞進同一字串，alpha.6 會讀不到信任資料。**新增中繼資料必須放獨立 sidecar key，且 key 不可以 `trusted_peer_` 開頭**，以免 alpha.6 `loadAllPeers()` 誤判（`:132–135`）。
4. **`CHAR_INFO_READ` 目前是 4 欄管線字串，且 alpha.6 手機端根本沒有發起讀取。** 車機回應 `"YuaNav|v2|$headunitIdentityId|$headunitDisplayName"`（`BleHeadunitGattServer.kt:345–348`）；alpha.6 手機只在服務發現時保存 `infoChar` 參考（`BleMobileGattClient.kt:102`、`:602`），全庫無 `readCharacteristic` 呼叫。故擴充時保留前 4 欄語意即可讓舊端不崩潰，新端需自行 bounded 解析與切片處理。
5. **`ReliableEncryptedChannel` 在應用層處理前就自動回 ACK。** 解密與重放檢查後，除 `SHARE_LINK` 時間檢查外，立即記錄 `STATUS_OK` 並送 ACK（`ReliableSession.kt:229–254`）。若 `PEER_METADATA_UPDATE` 格式或 revision 不合法卻先回 OK，發送端會誤認成功。**需要在 ACK 前加入中繼資料格式／套用結果驗證，或為新類型提供 pre-ACK hook。**

---

## 2. 現況缺口與改動定位（皆附實際行號）

| 缺口 | 現況證據 | alpha.7 設計定位 |
| --- | --- | --- |
| 本機名稱寫死建構期 | 車機服務 `headunitDisplayName = "YuaNav (${Build.MODEL})"`（`headunit/src/main/kotlin/com/yuanav/headunit/HeadunitLinkReceiverService.kt:221`、`:249`）；手機 `Build.MODEL`（`mobile/src/main/kotlin/com/yuanav/mobile/MobileTransferStateHolder.kt:41`、`:51`） | 新增本機顯示名稱設定儲存（本機 profile），以 `() -> LocalDisplayProfile` 動態提供 |
| Auth 物件鎖住名稱 | `MobilePairingAndAuthClient`、`HeadunitPairingAndAuthServer` 以建構參數 `localDisplayName` 固定（`SessionAuthenticator.kt:57–60`、`:250–254`），每次送 `HandshakePayload`／`SessionAuthPayload` 都用它（`:84`、`:147`、`:290`、`:395`） | 改為動態 provider；既有 payload 欄位順序完全不改，保留 alpha.6 解碼 |
| 名稱無法即時反映在 GATT 特徵 | `BleHeadunitGattServer` 建構參數 `headunitDisplayName`（`BleHeadunitGattServer.kt:61–64`），認證器初始化即捕獲（`:77–81`），`CHAR_INFO_READ` 直接拼字串（`:346`） | 特徵讀取時查動態 profile；不重啟廣播、不碰 `BluetoothAdapter` |
| 對端改名未同步 | `AndroidKeystorePeerStore.updateLastKnownAddress()` 只更新位址與連線時間（`AndroidKeystorePeerStore.kt:172–180`）；`saveTrustedPeer()` 會覆寫整筆 8 欄記錄（`:103–126`） | 新增 sidecar 中繼資料與原子 `updatePeerMetadata()`；保留既有 8 欄記錄可被 alpha.6 讀取 |
| 目前只在傳送分享時建立會話 | 手機端靜默認證入口在 `sendShareLinkToTrustedPeer`（`BleMobileGattClient.kt:342–454`）；LAN 在 `sendShareLinkOverLan`（`transport-lan/src/main/kotlin/com/yuanav/transport/lan/LanFallbackTransport.kt:227–294`） | 在每次成功靜默認證建立 channel 後自動觸發能力探測與名稱同步；改名時若有連線立即推送，離線則等下次重連自動同步 |
| 設定 UI 缺欄位 | 手機設定只有語言／主題／字型／自動傳送／診斷／更新（`mobile/src/main/kotlin/com/yuanav/mobile/MobileSettingsActivity.kt:55–88`）；車機設定只有對端清單／撤銷（`headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSettingsActivity.kt:829–851`） | 兩端設定頁新增「YuaNav 顯示名稱」編輯與驗證；明確標示非系統藍牙名稱 |
| 名稱顯示只靠 peerStore 的 `displayName` | 手機清單取 `peer.displayName`（`MobileMainActivity.kt:320–360`、`:364–389`）；車機對端清單同名顯示（`HeadunitSettingsActivity.kt:829–851`） | 所有查詢仍以 `peerIdentityId` 為鍵；同名多 peer 以 `[ID:hint]` 區分，不以名稱回查 |
| LAN 也帶同一組 auth payload | `LanHeadunitFallbackServer`／`LanMobileFallbackClient` 持有 `headunitDisplayName`／`mobileDisplayName`（`LanFallbackTransport.kt:39`、`:47`、`:173–175`），經 `SessionAuthPayload` 傳遞（`:200–204`） | 同樣改動態 profile；中繼資料走同一 `ReliableEncryptedChannel`，LAN 迴圈需新增分派（`:130–136`、`:275–288`） |

---

## 3. 本機名稱模型、驗證與原子持久化

### 3.1 本機 profile 儲存（不改 identity）

建議新增 `LocalDisplayNameStore`（置於 `transport-ble`，與 `LocalDeviceIdentityStore` 並列），使用**獨立 prefs 檔**（例如 `"yuanav_local_display_profile_v1"`），欄位：

- `display_name`：UTF-8 正規化後字串（預設依機型）
- `name_revision`：`Long`，從 1 起算，每次成功改名單調 +1；`Long.MAX_VALUE` 時拒絕再改，不回繞
- `updated_at_epoch_ms`：`Long`，僅供顯示／診斷，不參與排序
- `schema_version = 1`

**不改** `LocalDeviceIdentityStore` 的 `identity_id`／`identityHint6`（`LocalDeviceIdentityStore.kt:22–36`）；不重新產生 UUID；不寫入任何新金鑰欄位。

**alpha.6 升級遷移**：若本機 profile 不存在，初始化為現行寫死預設（車機 `YuaNav (${Build.MODEL})`、手機 `Build.MODEL`，即 `HeadunitLinkReceiverService.kt:221`、`MobileTransferStateHolder.kt:41`），先套用同一名稱驗證／安全截斷，再以 `name_revision = 1`、`updated_at = now` 一次 `SharedPreferences.Editor.commit()` 寫入。若 `Build.MODEL` 無效或超長，回退常數（車機 `"YuaNav Headunit"`、手機 `"YuaNav Phone"`）。

**改名流程（單一同步區塊）**：
1. 原始輸入先 trim、NFC 正規化，依 3.2 驗證；空值或全空白視為「重設為預設」，套用預設字串（也要驗證）。
2. 若與現有 normalized 名稱相同：不遞增 revision、回傳成功 no-op。
3. 否則 `newRevision = oldRevision + 1`（溢位拒絕），以**同一個 `editor.putString(name).putLong(revision).putLong(updatedAt).commit()`** 原子落盤；`commit()` 回傳 false 時不可更新記憶體快取、不可推播。
4. 落盤成功才通知記憶體 provider、UI 與傳輸層；若目前有已認證會話且 peer 能力已確認，立即送 `PEER_METADATA_UPDATE`；否則不需另存 dirty flag——下次重連的 `PEER_METADATA_SYNC` 永遠以本機目前 revision 對帳（見 5.4）。
5. 行程在 `commit()` 後、推播前被殺：下次重連 `SYNC` 會帶著新 revision，對端仍能收斂。

### 3.2 名稱驗證與 Unicode 安全規則

建議在 `core-protocol` 實作純 Kotlin／JVM `DisplayNameRules`（core-protocol 目前為 `kotlin("jvm")`，見 `core-protocol/build.gradle.kts`），確保 Android 與 JVM 單元測試完全一致，避免依賴 Android ICU 造成裝置差異。

**正規化與基本限制**
- 輸入以**嚴格 UTF-8** 解碼（`CharsetDecoder` + `CodingErrorAction.REPORT`）接受網路／儲存資料， malformed UTF-8 直接拒絕；禁止替代字元 `U+FFFD`。
- 先 trim 前後 Unicode 空白（`Character.isWhitespace`／`Character.isSpaceChar`），再 NFC 正規化；不以 trim 以外的空白摺疊改變內容。
- **Grapheme cluster 數 ≤ 24**，且**正規化後 UTF-8 位元組 ≤ 96**。兩者同時檢查；超過時拒絕使用者輸入，不靜默截斷。UI 預覽需要縮短時使用 grapheme-aware `truncateToGraphemes()`，不可用 `String.take(n)`（可能切開 surrogate pair 或 ZWJ 序列）。
- Grapheme 分段需正確處理：surrogate pair 為 1 個 code point；合併附加符（Extend/SpacingMark）黏附前字；variation selector、膚色修飾符、keycap、regional indicator 國旗成對、Extended_Pictographic + ZWJ 鏈為 1 個 cluster。不得因 `length` 以 UTF-16 code unit 計而誤判 emoji 過長。
- 空字串、全部空白、或 trim 後為空：**回退預設名稱**（本機改名視同重設預設並遞增 revision；遠端空名稱視為非法中繼資料，不覆蓋既有名稱）。

**禁止字元（拒絕，不刪除後放行）**
- 控制字元：C0 `U+0000–001F`（含 `\n`、`\r`、`\t`）、DEL `U+007F`、C1 `U+0080–009F`。
- 行／段落分隔：`U+2028`、`U+2029`。
- 雙向覆寫與隔離：`U+202A–202E`（LRE/RLE/PDF/LRO/RLO）、`U+2066–2069`（LRI/RLI/FSI/PDI）、`U+200E–200F`（LRM/RLM）、另加 `U+061C`（ALM）。
- 零寬／格式濫用：`U+200B`（ZWSP）、`U+200C`（ZWNJ）、`U+2060`（Word Joiner）、`U+FEFF`（BOM）、`U+180E`、`U+00AD`（soft hyphen）；`U+200D`（ZWJ）**僅允許**出現在已驗證的 Extended_Pictographic ZWJ emoji cluster 內，禁止獨立、開頭、結尾、連續多個或與非 emoji 相鄰；每個 cluster 的組合字元／修飾符數量設上限（例如 8）避免濫用。
- 其他：未配對 surrogate（嚴格 UTF-8 已排除，仍防禦檢查）、Unicode noncharacter（`U+FDD0–FDEF` 及各平面 `xFFFE/xFFFF`）。
- **`|` 與 `%` 可允許作為顯示名稱內容**，但在 `CHAR_INFO_READ` 欄位中以 percent-encode 處理（見 4），避免破壞管線格式。

同一驗證器用於：本機改名、遠端 `PEER_METADATA_*` 解碼、`CHAR_INFO_READ` 提示名稱、第一次配對與 `SESSION_AUTH` 顯示。任何驗證失敗都不得崩潰或截斷成另一個合法名稱；遠端非法名稱保留舊值。

---

## 4. `CHAR_INFO_READ` 向後相容格式擴充

### 4.1 既有行為與相容原則

- 既有車機回應：`"YuaNav|v2|$headunitIdentityId|$headunitDisplayName"`，依 offset 切片（`BleHeadunitGattServer.kt:345–348`）。
- alpha.6 手機端實際從未讀取此特徵（`BleMobileGattClient.kt:102`、`:602`；全庫無 `readCharacteristic`）。因此 alpha.6 不會因內容擴充而解析崩潰；仍保留前 4 欄語意，讓任何想像中的舊解析器以 index 2/3 取得 identity／名稱而不受尾碼影響。
- 名稱可含 `|`，故第 4 欄改以 percent-encode 保護分隔符：`%` → `%25`，`|` → `%7C`（其餘 UTF-8 原樣）。對一般名稱（如 `YuaNav (SM-X710)`）與舊格式位元組完全相同；alpha.7 解碼器反解並再過 `DisplayNameRules`。

### 4.2 alpha.7 建議格式

```
YuaNav|v2|<identityId>|<percentEncodedDisplayName>|x=1;rev=<nameRevision>;caps=<8hex>;upd=<updatedAtEpochMs>;fmt=2;end
```

- 前 4 欄保持 legacy 語意；第 5 欄 `x=1;...;end` 為可選延伸。舊端只取前段仍安全；新端看到 `end` 才視為完整延伸。
- `caps` 是能力位元遮罩（見 5.1），`rev` 是本機 `nameRevision`，`upd` 僅供顯示。
- 內容由 `onCharacteristicReadRequest` 即時呼叫本機 profile provider 產生，改名後下一次讀取立即反映，**不需重啟 GATT server、廣播或 `BluetoothAdapter.setName`**。
- 長度有界：名稱 ≤96 UTF-8 bytes，escape 後最壞約 3 倍、總長仍遠低於 GATT 長讀上限；伺服器保留 offset 切片語意，offset 超過長度回空陣列（維持 `BleHeadunitGattServer.kt:347–348`）。

### 4.3 alpha.7 新 client 安全解析規則

1. 以 bounded 方式讀取（例如最多 4 次／512 bytes；API 33+ 可用 offset 讀取續傳；若因 MTU 或舊 API 僅得片段，不可無限重試）。任何 GATT 例外、逾時、空值、非 UTF-8 都捕捉後回退。
2. 以嚴格 UTF-8 解碼整段或已知完整延伸；必須以 `YuaNav|v2|` 開頭，使用 `split('|', limit = 5)` 取得至少 4 欄；缺欄／超長／未知 magic 直接忽略。
3. 不反解多餘未知 `x=` key；`rev`、`caps`、`upd` 解析失敗只忽略該欄，不影響名稱解析；名稱 percent-decode 失敗則整個名稱視為不可用。
4. 名稱再過 `DisplayNameRules`；identityId 若與已配對 peer 不符，標示不符並中止自動更新，所有內容皆為**未驗證提示**。
5. **未完成 `SESSION_AUTH` 驗證前，`CHAR_INFO_READ` 名稱一律標示「待驗證提示」**（例如 UI 顯示「候選裝置：<name>（待驗證）」或僅顯示 `identityHint6` + 待驗證），不可寫入 `TrustedPeerRecord.displayName`、不可作為「已驗證身分」、不可用於自動選定預設車機或免 SAS 配對。只有 5.4 經 AEAD 會話同步的名稱才可更新已配對 peer 的已驗證顯示名稱（見 5.6）。

---

## 5. Wire v2 向後相容擴充設計

### 5.1 版本、能力位與新 `MessageType`

- **維持 `PROTOCOL_VERSION_V2 = 2`**，不升 envelope 版本；alpha.6 `WireEnvelope.decode` 只接受 1/2（`ProtocolModels.kt:168–170`）。保留 header reserved byte 為 0（`ProtocolModels.kt:117`、`:175`）。
- `MessageType` 僅在尾端新增兩個 code（保留既有 1–15 不變，`ProtocolModels.kt:32–48`）：

| code | 名稱 | 用途 | 何時可送 |
| --- | --- | --- | --- |
| 16 | `PEER_METADATA_UPDATE` | 本機改名即時推送 | **僅** peer 已透過加密能力探測確認支援時 |
| 17 | `PEER_METADATA_SYNC` | 每次會話建立後完整狀態對帳 | **僅** peer 已透過加密能力探測確認支援時 |

- 能力位元（`capabilityMask: UInt32`）：
  - bit 0 `CAP_PEER_METADATA_V1 = 0x00000001`
  - bit 1 `CAP_SESSION_AUTH_EXT_V1 = 0x00000002`
  - bit 2..31 保留，送出時填 0，接收時忽略未知位（不可因未知位失敗或開啟未定義行為）。

### 5.2 `PeerMetadataPayload` 格式

`PEER_METADATA_UPDATE` 與 `PEER_METADATA_SYNC` 共用同一二進位 layout（Big Endian，長度有界）：

| offset | 型別 | 欄位 | 規則 |
| --- | --- | --- | --- |
| 0..3 | 4 bytes | magic `"YNM1"` (`0x59 0x4E 0x4D 0x31`) | 不符合即 `ProtocolFormatException` |
| 4 | UInt8 | schemaVersion = 1 | 非 1 拒絕 |
| 5 | UInt8 | flags = 0 | 非 0 保留位忽略（或拒絕，建議忽略已知外位元） |
| 6..7 | UInt16 | nameByteLength | 必須 0 < len ≤ 96，且實際 bytes 足夠 |
| 8..(8+len-1) | UTF-8 bytes | `displayName` | 嚴格 UTF-8 + `DisplayNameRules` 驗證；空值非法 |
| 後續 8 | Int64 | `nameRevision` | 必須 ≥ 0；`Long.MAX_VALUE` 可接受但不再遞增 |
| 後續 8 | Int64 | `updatedAtEpochMs` | 必須 ≥ 0；僅顯示／診斷，**不用於排序** |
| 最後 4 | UInt32 | `capabilityMask` | 送出端能力位；接收忽略未知位 |

- 解碼必須先檢查總長與各欄位邊界，拒絕負長度、截斷、trailing 未定義位元組（schemaVersion 1 嚴格長度；未來版本再擴充）。
- 最大合法大小約 8 + 96 + 8 + 8 + 4 = 124 bytes，遠低於 `MAX_PAYLOAD_BYTES = 16_384`（`ProtocolModels.kt:19`），無記憶體放大風險。
- 不把 `identityId` 放進 payload；**對端身分一律取自已驗證會話綁定的 `peerIdentityId`**，避免 payload 自稱身分造成跨 peer 注入或同名混淆。

### 5.3 `SESSION_AUTH_INIT` / `SESSION_AUTH_RESP` 的 trailing extension

**現況確認**：`SessionAuthPayload.encode` 固定輸出 5 個長度前綴欄位（`identityId`、`displayName`、`ephemeralPublicKeyDer`、`nonce`、`proofMac`）（`ProtocolModels.kt:394–413`）；`decode` 讀完 5 欄即結束，**忽略 trailing bytes**（`:435–443`）。

設計：

1. **既有 5 欄編碼位元組完全不變**；`HandshakePayload`、`PairCommitPayload`、`SessionAuthPayload` 既有欄位順序與長度前綴不改，`ProtocolCrypto` 不改，故 HMAC 輸入與金鑰衍生逐位元組相容。
2. alpha.7 可選在 `proofMac` 後附加 trailing extension（經 `SessionAuthPayload.encodeWithExtension`，不改原 `encode()`）：

```
magic "YNM1" (4) | extVersion 1 (1) | flags (1) | caps UInt32 | nameRevision Int64 | updatedAt Int64 | nameLen UInt16 | displayName UTF-8 | end marker 0x00
```

3. **安全性質**：因為不改 HMAC 輸入，trailing extension **不被 `proofMac` 認證**，且這些控制 envelope 未加密（`SessionAuthenticator.kt:152–159`、`:387–400`）。因此 alpha.7 解碼時必須：
   - 先完整驗證 base fields 的 `identityId` 與 HMAC（沿用 `SessionAuthenticator.kt:188–212`、`:341–354`）；
   - trailing extension 解析失敗只忽略，不可使認證失敗或崩潰；
   - trailing 內的 `displayName`／`nameRevision`／`caps` **只當 prefilter／未驗證提示**，不可持久化、不可顯示為已驗證名稱、不可單憑它決定送出 code 16/17。
4. alpha.6 收到 alpha.7 附 trailing 的 `SESSION_AUTH_*`：只讀 5 欄（`ProtocolModels.kt:435–443`），HMAC 與金鑰相同，完全相容；alpha.6 送來沒有 trailing，alpha.7 視為 legacy capability=0。
5. 真正權威的名稱／revision 同步改由**認證加密會話**內的 `PEER_METADATA_*` 完成（5.4）；技術上 `SESSION_AUTH_CONFIRM` 後立即送能力探測＋`PEER_METADATA_SYNC`，符合「緊接同步」且 alpha.6 可安全忽略。

### 5.4 能力協商：用既有 `STATUS_PING` 加密探測，避免對 alpha.6 送未知 opcode

僅靠 `CHAR_INFO_READ` 或 `SESSION_AUTH` trailing 的能力宣稱不夠，因為兩者都未經加密／HMAC 認證，主動中間人可篡改宣稱讓 alpha.7 誤送 code 16/17 給 alpha.6。因此做二階段：

**階段 A（認證後、加密通道內，使用既有類型 `STATUS_PING` code 6）**
- code 6 已存在於 alpha.6 `MessageType`（`ProtocolModels.kt:38`），alpha.6 不會 `ProtocolFormatException`。
- `ReliableEncryptedChannel` 會正常解密、重放檢查並自動 ACK 任何 `ACK_REQUIRED` 訊息（`ReliableSession.kt:229–254`）；alpha.6 應用層只對 `SHARE_LINK` 做後續動作（車機 `BleHeadunitGattServer.kt:416–423`、手機 `BleMobileGattClient.kt:684` 忽略回傳、LAN `LanFallbackTransport.kt:130–136`、`:275–288` 只處理 `SHARE_LINK`），所以 `STATUS_PING` payload 會被忽略，安全降級。
- alpha.7 在 `SESSION_AUTH_CONFIRM` 完成、雙方 `activeChannel` 建立後，以 `sendEncryptedReliable(MessageType.STATUS_PING, ...)` 發送有界探測：
  - Request：magic `"YNM1"` + subtype `0x01` + 4-byte 隨機 `nonce` + caps UInt32
  - 同會話 nonce 去重，避免重播造成 ping-pong。
- alpha.7 收到 subtype `0x01` 且 nonce 合法時，回傳加密 `STATUS_PING`：
  - Response：magic `"YNM1"` + subtype `0x02` + 原 `nonce` + 協商 caps UInt32
- 發起端在限定時間（例如 2 秒、最多 2 次，不得阻塞 `SHARE_LINK` 主流程）內收到匹配 nonce 且 bit0 成立的回應，才把此次會話標為 `peerSupportsMetadata = true`。
- alpha.6 只會自動回一般 `AckPayload(STATUS_OK, "ok")`（`ReliableSession.kt:249–253`），不會回 magic response；發起端逾時即判定 legacy，**之後永不送 code 16/17**，因此不會觸發 alpha.6 解碼例外或 3 次無效重試。
- 即使雙向同時發起探測也只需各自回非請求封包，不會無窮迴圈；探測封包別於資料流程，最佳努力（best-effort），失敗只停用名稱同步，不影響分享、配對、SAS 或既有能力。

**階段 B（能力確認後）**
- 每次會話建立：alpha.7 雙方各自送 `PEER_METADATA_SYNC`（攜帶本機目前 profile），收到後依 5.5 對帳。
- 本機改名且已有 `peerSupportsMetadata` 會話：送 `PEER_METADATA_UPDATE`。
- 本機改名但離線／尚未確認能力：無需送未知 opcode，下次重連完成階段 A 後由 `SYNC` 補同步。

### 5.5 中繼資料狀態機、ACK、重試與衝突規則

**接收與套用（必須在 ACK 前完成驗證並原子套用）**
1. 解析 `PeerMetadataPayload`；magic／版本／長度／欄位範圍／嚴格 UTF-8／`DisplayNameRules` 任一失敗 → 不套用，回非 OK 狀態（例如 `STATUS_BAD_FORMAT`）。現有 `AckPayload` 狀態常數為 0–4（`ProtocolModels.kt:274–278`）；新增整數狀態（ACK payload 欄位是 `Int`，`ProtocolModels.kt:257–291`，不影響 alpha.6 解碼）：`STATUS_METADATA_STALE = 5`、`STATUS_METADATA_CONFLICT = 6`、`STATUS_METADATA_UNAUTHORIZED = 7`。
2. 身分綁定：以會話驗證後的 `peerIdentityId` 查 `AndroidKeystorePeerStore.findByIdentityId()`（`AndroidKeystorePeerStore.kt:143–147`）。找不到（已解除配對／未配對）→ 不建立信任、回 `STATUS_METADATA_UNAUTHORIZED`。
3. 讀取該 peer 既有 `peerNameRevision`（sidecar，缺省 0 代表 legacy）。比較：
   - `incoming.revision > stored.revision`：檢查名稱合法後，在**同一次 `SharedPreferences.Editor.commit()`** 更新 legacy 8 欄記錄的 `displayName` 與 sidecar 的 revision／updatedAt／caps／name；成功才回 `STATUS_OK`。若 commit 失敗回錯誤，不更新記憶體、不 ACK OK。
   - `incoming.revision == stored.revision` 且名稱相同：冪等重播；不重寫、不更新時間，回 `STATUS_OK`（或 `STATUS_DUPLICATE`，但 `STATUS_OK` 讓重試收斂較簡單）。
   - `incoming.revision == stored.revision` 且名稱不同：衝突，保留舊名稱，回 `STATUS_METADATA_CONFLICT`，記錄診斷事件（不含敏感內容）。
   - `incoming.revision < stored.revision`：防回滾，保留舊值，回 `STATUS_METADATA_STALE`；絕不因舊 revision 覆蓋。
   - `updatedAtEpochMs` 只儲存與顯示，不參與新舊比較，避免裝置時鐘偏差／回撥。
4. **ACK 時序與遺失重試**：現行 `ReliableEncryptedChannel` 在解密／重放檢查後自動 OK ACK，未等應用套用結果（`ReliableSession.kt:229–254`）。必須加入一個僅對 `PEER_METADATA_UPDATE/SYNC` 生效的 pre-ACK 驗證／套用 callback（或讓新類型不自動 ACK，由傳輸層完成驗證與原子 commit 後回傳狀態再送 ACK）；舊類型維持原路徑以免影響 `SHARE_LINK` 時效／測試。套用成功但 ACK 遺失時，發送端以相同 revision/name 重試（或新 messageId 重送），接收端命中相同 revision+name 冪等回 OK；若遺失前接收端已 commit，重試不會重複觸發 UI 事件。
5. **重複與亂序**：加密層 `ReplayAndDedupGuard` 依 messageId 去重並重送快取 ACK（`ReliableSession.kt:229–235`）；跨訊息（新 messageId）由 revision 排序處理：先到 rev7 套用後，晚到 rev6 被 `STALE` 拒絕；同 revision 不同名稱被 `CONFLICT` 拒絕，不因亂序回退。
6. **ACK 狀態處理**：發送端收到 `OK`／`CONFLICT`／`STALE` 都停止該次重試（代表對端已處理並回報）；只有逾時／傳輸失敗或 `BAD_FORMAT` 才依政策重試，且重試同一 revision 內容，不可遞增 revision。

### 5.6 對端顯示名稱的權威來源與驗證狀態

- **已驗證名稱**：僅指透過已認證加密會話（AES-256-GCM，`ReliableSession.kt:145–163`、`:199–257`）傳送的 `PEER_METADATA_UPDATE/SYNC` 且成功套用者，或首次配對提交後使用者確認 SAS 時寫入的初始標籤。
- **未驗證提示**：`CHAR_INFO_READ`、掃描到的名稱（`BleMobileGattClient.kt:165–171`）、`SESSION_AUTH` 的 `displayName`（`ProtocolModels.kt:394–413`、`SessionAuthenticator.kt:244`、`:403`）均未經 HMAC／AEAD 綁定名稱欄位；alpha.7 UI 在未驗證前必須標示「待驗證提示」，不可用它覆寫 peerStore 的已驗證名稱，也不可作為自動信任依據。這比 alpha.6 直接把 `SESSION_AUTH` 名稱當顯示更嚴格，且不影響身分驗證（身分仍靠 `identityId + HMAC`）。
- **混合版本截至**：alpha.6 沒有改名 UI，亦不會送 code 16/17；alpha.7 對 alpha.6 peer 保留初次配對時名稱，不從未驗證欄位覆寫。若 alpha.7 改名而對端是 alpha.6，alpha.6 只能在它願意顯示 `SESSION_AUTH`／`CHAR_INFO_READ` 的當下看到新提示，不會持久同步；升級 alpha.6 後下一次靜默重連會由 `SYNC` 收斂。此限制需在發行說明標明。

### 5.7 alpha.6 ↔ alpha.7 混版行為矩陣

| 情境 | alpha.6 端行為 | alpha.7 端行為 | 協定結果 |
| --- | --- | --- | --- |
| alpha.6 首次配對 alpha.7 | 既有 `HANDSHAKE_INIT/RESP` 5 欄 payload 不變；HMAC／金鑰推導相同（`ProtocolModels.kt:294–349`、`ProtocolCrypto.kt:184–227`） | 送出目前動態名稱；`HandshakePayload` 格式不變 | SAS 一致、PAIR_COMMIT/ACK 相同、免重配 |
| alpha.6 靜默重連 alpha.7 | 只解 5 欄，忽略 trailing（`ProtocolModels.kt:435–443`）；HMAC 驗證通過 | 可附 trailing hint，但只當未驗證提示；能力探測用既有 `STATUS_PING` | 免 SAS 重連成功；alpha.7 不送 code 16/17 |
| alpha.7 靜默重連 alpha.6 | alpha.6 自動 ACK `STATUS_PING` 但不回 magic response | 探測逾時判定 legacy，關閉 metadata 同步；分享流程照常 | 無 `ProtocolFormatException`、無 3 次未知 opcode 重試 |
| alpha.7 分享連結給 alpha.6 | `SHARE_LINK` 格式、AAD、金鑰完全不變 | 能力探測與中繼資料同步不阻塞分享；可並行／背景 | 傳輸成功 ACK 與現行相同 |
| alpha.7 改名、對端 alpha.7 | — | 立即 `UPDATE` 或下次重連 `SYNC`，revision 收斂 | 雙端顯示新名稱 |
| alpha.7 改名、對端 alpha.6 | 不認識 code 16/17（不能送）；不持久同步新名稱 | 保留舊已驗證名稱；可在舊端自願顯示 `CHAR_INFO_READ` 時看提示 | 不崩潰、不重配；功能降級 |
| alpha.7 資料降級 alpha.6 | alpha.6 `parseEntry` 仍讀 8 欄記錄（`AndroidKeystorePeerStore.kt:193–204`）；忽略新增 prefs | sidecar key 不以 `trusted_peer_` 開頭，不干擾 alpha.6 `loadAllPeers`（`:132–135`） | 信任不遺失、不需重配 |
| alpha.6 升級 alpha.7 | — | 本機 profile 以舊預設初始化 rev=1；peer sidecar 缺省 rev=0；identity 不變 | 無縫升級，首次 alpha.7↔alpha.7 會話同步名稱 |

---

## 6. 需修改／新增的實作檔案清單

### 6.1 新增檔案（建議路徑）
1. `core-protocol/src/main/kotlin/com/yuanav/protocol/DisplayName.kt`：`DisplayNameRules`（嚴格 UTF-8、trim/NFC、grapheme ≤24、UTF-8 ≤96、禁用控制／bidi／零寬濫用）、grapheme-aware truncate、用於 `CHAR_INFO_READ` 的 percent encode/decode。
2. `core-protocol/src/main/kotlin/com/yuanav/protocol/PeerMetadata.kt`：`PeerMetadataPayload` encode/decode、capability bitmask、`SessionAuthTrailingExtension` encode/decode（只讀提示）、`STATUS_PING` 能力探測 payload 常數。
3. `transport-ble/src/main/kotlin/com/yuanav/transport/ble/LocalDisplayNameStore.kt`：本機名稱／revision／updatedAt 原子儲存、升級預設遷移、設定變更回呼。
4. `core-protocol/src/test/kotlin/com/yuanav/protocol/DisplayNameAndPeerMetadataTest.kt`：驗證器／payload／trailing 相容／能力協商／revision／重試測試。
5. `transport-ble/src/test/kotlin/com/yuanav/transport/ble/LocalDisplayNameStoreTest.kt` 及混版模擬測試（可用 fake prefs／fake transport）。
6. `transport-lan/src/test/kotlin/com/yuanav/transport/lan/LanMetadataSyncIntegrationTest.kt`。
7. UI 資源：`mobile/src/main/res/layout/activity_mobile_settings.xml`、`mobile/src/main/res/values*/strings.xml`、`headunit/src/main/res/layout/activity_headunit_settings.xml`、`headunit/src/main/res/values*/strings.xml` 新增顯示名稱列／驗證錯誤文案（需三語：zh-TW、zh-CN、en）。

### 6.2 既有檔案修改
1. `core-protocol/src/main/kotlin/com/yuanav/protocol/ProtocolModels.kt`
   - `MessageType` 新增 `PEER_METADATA_UPDATE(16)`、`PEER_METADATA_SYNC(17)`（`:32–55`）。
   - `AckPayload` 新增 metadata 狀態常數（`:274–278`）；既有 envelope／payload 格式不變。
2. `core-protocol/src/main/kotlin/com/yuanav/protocol/SessionAuthenticator.kt`
   - `MobilePairingAndAuthClient`／`HeadunitPairingAndAuthServer` 的 `localDisplayName` 改動態 provider（`:57–60`、`:250–254`），回傳新本機名稱；`HandshakePayload`／`SessionAuthPayload` 既有欄位不變。
   - `startSilentReconnectAuth`（`:135–161`）與 `handleSilentAuthInit`（`:332–408`）可附 trailing extension（只提示）；認證與金鑰流程（`:167–247`、`:410–437`）不變。
   - `SessionAuthOutcome.Authenticated` 可擴充非 HMAC 的 peer 能力提示欄位（預設 0，不影響既有呼叫）。
3. `core-protocol/src/main/kotlin/com/yuanav/protocol/ReliableSession.kt`
   - 新增針對 `PEER_METADATA_UPDATE/SYNC` 的 pre-ACK 驗證／原子套用 hook，套用後才回 ACK 狀態（`:229–257`）；保留既有 `SHARE_LINK` 行為。
   - 可加 `sendPeerMetadataUpdate()`／`sendPeerMetadataSync()` 便捷方法（基於 `sendEncryptedReliable` `:145–189`）。
4. `transport-ble/src/main/kotlin/com/yuanav/transport/ble/AndroidKeystorePeerStore.kt`
   - `TrustedPeerRecord` 新增非必填 metadata 欄位（revision／updatedAt／caps，預設 legacy 值）；`toCredential()` 不變（`:30–31`）。
   - 新增 `updatePeerMetadata(peerIdentityId, displayName, revision, updatedAt, caps)`：以 sidecar key（如 `peer_meta_v1_<identityId>`，不匹配 `PEER_KEY_PREFIX` `:245`）＋既有 8 欄記錄的 `displayName`，單一 `editor.commit()` 原子更新；`parseEntry` 仍嚴格處理 8 欄（`:193–220`），讀不到 sidecar 時安全回退 legacy。
   - `updateLastKnownAddress`（`:171–180`）保留 sidecar 與 metadata 欄位。
5. `transport-ble/src/main/kotlin/com/yuanav/transport/ble/BleHeadunitGattServer.kt`
   - 建構子改收 local profile provider（取代 `headunitDisplayName` `:61–64`、`:79`）；`onCharacteristicReadRequest` 動態組 legacy 前綴＋extension（`:345–348`）。
   - `handleIncomingChunk`／會話處理（`:412–453`、`:508–537`）加入能力探測 request/response 與 `PEER_METADATA_*` 分派（以 session peerIdentityId 套 peerStore），並在改名／新會話時送 `SYNC/UPDATE`。
   - 廣播維持 `setIncludeDeviceName(false)`（`:286–294`）與 hint6（`:290–293`）。
6. `transport-ble/src/main/kotlin/com/yuanav/transport/ble/BleMobileGattClient.kt`
   - 建構子改收 local profile provider（取代 `mobileDisplayName` `:83–90`）；`authClient` 使用動態 provider（`:90`）。
   - 實作 `CHAR_INFO_READ` bounded 讀取與「待驗證提示」解析（目前僅保存 `infoChar` `:102`、`:602`）。
   - `onNotifyBytes`（`:656–685`）分派解密後的 metadata／ping 訊息；安全捕捉未知 type 的 `ProtocolFormatException`，避免 coroutine 未處理例外。
   - 靜默認證成功後（`:419–451`）及快速路徑（`:354–365`）觸發能力探測＋同步；新增本機改名通知方法，使用既有 `ReliableEncryptedChannel.sendEncryptedReliable` 推送 UPDATE。
   - 配對顯示（`:302–305`）僅標示未驗證提示；首次配對提交仍不變（`:307–333`）。
7. `transport-lan/src/main/kotlin/com/yuanav/transport/lan/LanFallbackTransport.kt`
   - server/client 建構子改動態 profile provider（`:37–47`、`:171–175`）；`handleClient` 與 `sendShareLinkOverLan` 迴圈（`:119–136`、`:261–288`）加入 metadata／ping 分派與 peerStore 更新 hook；首次配對記錄仍保留 8 欄相容。
8. `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitLinkReceiverService.kt`
   - `onCreate` 初始化 `LocalDisplayNameStore`（`:167–174`）；`startBleServer`／`startLanFallback` 用 provider 取代寫死名稱（`:217–222`、`:245–251`）。
   - 新增 `ACTION_LOCAL_DISPLAY_NAME_CHANGED`／`ACTION_REFRESH_DISPLAY_NAME` 處理（沿用 `onStartCommand` `:176–190`），通知執行中的 BLE／LAN server 推播 UPDATE；收到 metadata 更新時更新 peerStore（含 `:254–269` LAN 首次配對流程保持不變）。
9. `mobile/src/main/kotlin/com/yuanav/mobile/MobileTransferStateHolder.kt`
   - `bleClient`／`lanClient` 改用 `LocalDisplayNameStore` provider（取代 `Build.MODEL` `:39–52`）；新增 singleton 方法取得本機 profile 與通知改名（不重建 client，保留既有會話）。
10. `mobile/src/main/kotlin/com/yuanav/mobile/MobileSettingsActivity.kt`
    - 新增「YuaNav 顯示名稱」設定列／對話框：輸入、trim、錯誤訊息、重設預設；呼叫 `LocalDisplayNameStore.rename()` 後通知 `MobileTransferStateHolder`；需說明此名稱只影響 YuaNav，不是 Android 系統藍牙名稱（現有設定初始化 `:55–88`）。
11. `headunit/src/main/kotlin/com/yuanav/headunit/HeadunitSettingsActivity.kt`
    - 新增同名設定列／對話框，寫入 `LocalDisplayNameStore` 後送 action 給 `HeadunitLinkReceiverService`；對端清單（`:829–851`）顯示以 `peerIdentityId` 為準，必要時加 hint 區分同名。
12. `mobile/src/main/kotlin/com/yuanav/mobile/MobileMainActivity.kt`
    - 顯示名稱更新後刷新 peer 清單／預設車機標題（`:320–432`）；可註冊 metadata 更新回呼或於 `onResume` 重讀 `peerStore`（`:130–137`），不改既有 peer key 邏輯。
13. **不修改清單（設計約束）**：`ProtocolCrypto.kt` 所有函式、`LocalDeviceIdentityStore.kt` 的 `identity_id` 產生與 `identityHint6`、`PairCommitPayload` 及其驗證、`BleHeadunitGattServer` 廣播格式與 `BluetoothAdapter` 名稱（不呼叫 `setName`）。

---

## 7. 安全審查、濫用面與失敗模式

| 風險 | 設計對策 | 依據／驗收 |
| --- | --- | --- |
| 未配對／未認證裝置偽造顯示名稱 | `CHAR_INFO_READ`、掃描名稱、`SESSION_AUTH` 名稱皆只當未驗證提示；不可寫 peerStore、不可自動信任、不可作為預設裝置唯一依據；真正身分靠 `identityId + HMAC`（`SessionAuthenticator.kt:188–212`、`:341–354`） | 負面測試 16、21 |
| MITM 篡改 `SESSION_AUTH` trailing 能力／名稱 | trailing 不在 HMAC 輸入，永不持久化、不單憑它啟用新 opcode；以加密 `STATUS_PING` 探測及 AEAD metadata 為權威 | 負面測試 7、10 |
| 對 alpha.6 發送未知 opcode 造成 `ProtocolFormatException`／重試 | 能力未確認前只送既有 `STATUS_PING` code 6；alpha.6 正常 ACK／忽略；不送 code 16/17 | 模擬 alpha.6 測試 7、8、18 |
| 舊版降級後信任遺失 | 保留 8 欄 `TrustedPeerRecord`；metadata 放獨立 `peer_meta_v1_` sidecar；不匹配 `trusted_peer_` 前綴；`identity_id`／`masterPairKey` 不變 | 降級測試 19 |
| 名稱回滾／重播舊 revision | 嚴格以 `nameRevision` 單調排序；低於 stored 拒絕且不覆寫；同 revision 不同名衝突拒絕；`updatedAt` 不排序；會話 AEAD 防跨會話重播（`ReliableSession.kt:229–239`） | 測試 10–12 |
| 重複封包／ACK 遺失 | messageId 去重快取 ACK（`ReliableSession.kt:231–235`）；revision+名稱冪等；ACK 前完成驗證與原子 commit；retry 不遞增 revision | 測試 11、12 |
| Bidi 偽裝、零寬注入、換行注入、超長／emoji 截斷 | 驗證器禁用控制／bidi／零寬濫用；grapheme 計數與 UTF-8 byte 上限；純文字顯示不解析 HTML；grapheme-aware 截斷 | 測試 1–4 |
| 同名多 peer 串名／覆蓋錯 peer | peerStore 一律以 `peerIdentityId` 為 key（`AndroidKeystorePeerStore.kt:143–147`、`:240–241`）；metadata 更新只套用會話綁定身分；UI 以 ID hint 區分 | 測試 14 |
| 惡意巨大／截斷 payload 造成記憶體或例外 | payload 長度上限（約 124 bytes）、先驗長度再配置、嚴格 UTF-8、未知 capability bit 忽略、trailing 失敗不影響認證；接收端防禦性捕捉 unknown type | 測試 9、17 |
| 改名觸發錯誤配對／SAS／金鑰變動 | 不碰 `derivePairingMaterial`、HMAC、`identityHint6`、`PAIR_COMMIT`；改名前後金鑰與 SAS 不變 | 測試 5、15 |
| 背景／重連流程 race | metadata probe 在會話建立後最佳努力執行；若因確認封包尚未建立 channel 而丟失，重試或下次重連 SYNC 補償；不阻塞 `SHARE_LINK` 主流程 | 測試 15、18、待實機 BLE timing |
| 隱私：未配對掃描／讀取特徵可取得名稱與 identityId | 既有 `CHAR_INFO_READ` 已暴露身份與名稱（`BleHeadunitGattServer.kt:346`）；本次不擴大敏感欄位，只加 caps/rev；UI 明示「待驗證」；不改動既有廣告隱私設計（只播 hint6 `:286–294`） | 安全審查備註、實機驗收 |

**Android 平台注意事項（待實機）**：`CHAR_INFO_READ` 長讀在 API 29–32 沒有 offset 讀取 API，可能只取得前段；新 client 必須把截斷視為不可用提示，不能因此崩潰或顯示殘缺名稱；API 33+ 可用 offset 續讀。另 `ReliableEncryptedChannel` 目前未對同一 channel 的並行 `sendEncryptedReliable` 做整包序列化，metadata 推送需與 `SHARE_LINK` 共用既有序列化策略或於傳輸層排隊，避免 fragment 交錯（現行傳送單元依賴 `writeMutex`／`sendRawChunk`：`BleMobileGattClient.kt:511–539`、`BleHeadunitGattServer.kt:539–547`、`LanFallbackTransport.kt:119–136`）。

---

## 8. 測試案例清單（至少 12；含單元、整合、安全負面）

| # | 類型 | 測項 | 預期 |
| --- | --- | --- | --- |
| 1 | 單元 | 驗證器邊界：24 個中文／emoji grapheme 接受；25 grapheme 拒絕；UTF-8 96 bytes 接受／97 bytes 拒絕 | 不靜默截斷；surrogate pair、膚色修飾、家庭 ZWJ emoji、國旗皆計 1 cluster |
| 2 | 單元 | Grapheme 截斷：長 emoji／ZWJ 鏈／組合字在 UI 截短 | 不切開 surrogate、variation selector、ZWJ 或合併字；截斷結果仍合法 |
| 3 | 安全負面 | 注入 `\n`、`\r`、`\u0000`、C1、U+2028/2029、bidi U+202A–202E／U+2066–2069／U+200E–200F／U+061C、ZWSP U+200B／FEFF／2060、ZWJ 出現在非 emoji、合併字濫用 | 全部拒絕；合法 ZWJ emoji 接受 |
| 4 | 單元 | Trim／空值／預設回退；改名 revision 單調遞增；寫入失敗模擬（commit false／行程中斷） | 空白→預設名稱並 bump rev；commit 失敗不改記憶體／不推播；name 與 revision 不會只更新一半 |
| 5 | 安全／回歸 | 改名前後對照 `computeIdentityHint6`、`masterPairKey`、SAS、commit MAC、`SessionKeys` 與 HMAC | 全部位元組相同；首次配對與靜默重連仍可通過既有 `PermanentPairingAndReconnectTest` |
| 6 | 相容單元 | alpha.6 `SessionAuthPayload.decode` 解 alpha.7 帶 trailing extension 的 payload；base 欄位與 proofMac 驗證；malformed trailing | alpha.6 decoder 不拋錯、欄位相同、HMAC 通過；alpha.7 忽略 malformed trailing，不持久化 |
| 7 | 整合／安全 | alpha.7↔模擬 alpha.6：alpha.6 對 `STATUS_PING` 只自動 ACK 不回 magic；驗證 alpha.7 不送 code16/17 | 無 `ProtocolFormatException`、無 3 次未知 opcode 重試；分享照常成功 |
| 8 | 安全負面 | alpha.7 接收未知 MessageType／超長 payload 經手機 `onNotifyBytes` 與車機路徑 | 捕獲處理、行程不崩潰、不洩漏 stack；不會以此建立信任 |
| 9 | 單元負面 | `PeerMetadataPayload`：magic 錯、schemaVersion 非1、nameLen 0／>96／截斷、非 UTF-8、負 revision／負 updatedAt、尾端垃圾 | 全部拒絕並回 `BAD_FORMAT`；無超大配置 |
| 10 | 單元 | Revision 防回滾：rev5 A→rev6 B 接受；rev5 C／rev4 拒絕；rev6 B 冪等；rev6 C 衝突；updatedAt 倒序不影響 | 只套用較高 revision；回 `STALE`／`CONFLICT`／`OK` 正確 |
| 11 | 整合 | ACK 遺失重試：接收端 commit rev6 後丟 ACK；另一側重試；亦測 commit 後崩潰 | 接收端冪等不重複寫／不重複 UI 事件；發送端最終取得 ACK；狀態收斂 |
| 12 | 整合 | 重複／亂序：rev7 先於 rev6；同 messageId 重播；不同 messageId 同 revision | rev7 先套用、rev6 stale；重播回快取 ACK；無回退 |
| 13 | 整合 | 雙端同時改名（手機 mob rev2、車機 hu rev3）於同一會話交錯送 UPDATE | 兩方向獨立更新，各自 peerStore 名稱／revision 正確，無互相衝突 |
| 14 | 整合／安全 | 兩個已配對 peer 同名「YuaNav」；只更新 peer A 的 metadata；B 送舊資訊／偽造名稱；A 被撤銷後 B 仍存在 | 只有 identityId=A 的記錄更新；B 不受影響；同名不聚合；已撤銷者不能回寫 |
| 15 | 整合 | 離線改名 → 下次靜默重連（BLE 與 LAN）：免 SAS、fresh session keys、自動 `SYNC` | 對端名稱／revision 更新；`masterPairKey`／SAS 不變；revision 未重置 |
| 16 | 安全／UI | 未認證前 `CHAR_INFO_READ` 顯示偽造名稱／已知 identity | UI 標「待驗證提示」；不寫 peerStore、不自動選預設、不把提示當已驗證身分；認證後 AEAD metadata 才更新已驗證名稱 |
| 17 | 單元 | `CHAR_INFO_READ` 解析：legacy 4 欄、alpha.7 延伸、截斷切片、缺分隔、非法 UTF-8、超長、未知 key、錯誤 caps、percent decode 錯 | 都不崩潰；可解析者正確；不可信者回退 generic 待驗證，不影響已配對名稱 |
| 18 | 整合 | alpha.6↔alpha.7 首次配對、SAS 一致性、PAIR_COMMIT/ACK、十次靜默重連與分享（BLE 模擬 20-byte MTU 與 LAN） | 全數成功；alpha.6 不需讀 INFO、不遇未知 opcode；alpha.7 不破壞既有流程 |
| 19 | 相容／持久化 | alpha.7 寫入 8 欄 legacy 記錄＋sidecar；以 alpha.6 `parseEntry`／`loadAllPeers` 讀取；再升級回 alpha.7；sidecar 損毀 | alpha.6 仍得完整 8 欄信任、不需重配；alpha.7 回復 metadata 或安全回退 legacy 名稱 rev0、金鑰不遺失 |
| 20 | 安全／整合 | 惡意 peer 在未配對／已撤銷會話送 `PEER_METADATA_*`；偽造 payload identityId；嘗試改他人記錄 | `UNAUTHORIZED` 拒絕，不建立紀錄、不改動其他 peer |
| 21 | 安全單元 | ACK 前驗證：格式錯／名稱非法／衝突／stale 不得回 `STATUS_OK`；成功 commit 才回 OK | `ReliableEncryptedChannel` hook 回傳正確非 OK 狀態；既有 `SHARE_LINK` ACK 行為不回歸 |
| 22 | 靜態／UI | 改名後 `CHAR_INFO_READ` 即時變更、設定驗證錯誤顯示、重設預設 bump revision；全庫確認無 `BluetoothAdapter.setName` 呼叫 | 不需重啟廣播／不需重新配對；OS 系統藍牙名稱未被更動 |

---

## 9. 建議實作順序與驗收閘門

1. **P0 核心／相容**：`DisplayNameRules`、`PeerMetadataPayload`、`SessionAuthTrailingExtension`、`MessageType` 擴充與單元測試（案例 1–10、17、21）。先確保不改任何既有 wire 位元組與 HMAC。
2. **P0 儲存／降級**：`LocalDisplayNameStore`、`AndroidKeystorePeerStore` sidecar 與原子更新、alpha.6 8 欄相容測試（案例 4、5、19）。確認 `identity_id`、`identityHint6`、`masterPairKey` 不變。
3. **P0 傳輸／協商**：BLE／LAN 動態 provider、`CHAR_INFO_READ` 動態格式、`STATUS_PING` 加密能力探測、pre-ACK metadata 套用、靜默重連 SYNC（案例 6–8、10–16、18、20–21）。
4. **P1 UI 與體驗**：手機／車機設定頁、三語字串、對端清單同名區分、待驗證提示標示、改名即時推播（案例 16、22）。
5. **P1 實機**：Galaxy S25 Ultra ↔ Galaxy Tab S9 混版（alpha.6 APK ↔ alpha.7 APK）驗證首次配對、靜默重連、分享、改名同步、藍牙開關切換後重連、API 29 實體車機 `CHAR_INFO_READ` 截斷降級；確認不影響 OS 藍牙音訊設定與 HFP/A2DP/AVRCP。

**發版結論**：alpha.7 可在不改金鑰衍生、`identityId`、`identityHint6`、pair commit 與 `BluetoothAdapter.setName` 的前提下完成雙端自訂 YuaNav 顯示名稱；前提是採用「trailing 只提示、加密 `STATUS_PING` 能力探測後才送 code 16/17、AEAD metadata 以 revision 防回滾、peer 記錄 8 欄格式不變＋sidecar 原子持久化、未認證 `CHAR_INFO_READ` 一律標示待驗證」五項設計約束。
