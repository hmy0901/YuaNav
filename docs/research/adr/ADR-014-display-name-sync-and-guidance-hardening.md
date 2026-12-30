# ADR-014：雙端自訂 YuaNav 顯示名稱同步（免重配）、Wire v2 能力協商與導航資料可信度硬化

- **狀態**：Accepted（`v0.1.0-alpha.7`）
- **日期**：2026-12-31
- **關聯 ADR**：延續 [ADR-005](ADR-005-wire-protocol-v2-permanent-pairing.md)、[ADR-006](ADR-006-persistent-release-signing-and-updater.md)、[ADR-013](ADR-013-native-maps-split-and-guidance-fusion.md)。

---

## 1. 背景與問題

1. **雙端自訂 YuaNav 顯示名稱需求（T06）**：使用者希望自訂車機／手機在 YuaNav 內的藍牙顯示名稱（如「我的車」「Tab S9」），改名後**不須重新配對**且**絕不修改 Android 系統藍牙名稱**，並須相容 `alpha.6 ↔ alpha.7` 混版連線。
2. **導航資料可信度與工作階段隔離風險（T03–T05）**：跨 Provider 靜態審查發現四類 P0 風險——舊通知／無障礙事件可能重標成新 session、偏航後 `routeRevision == null` 跨來源借用或舊步驟可回灌、抵達文字／AA `0 m`／滑掉通知可能誤判抵達、以及舊返回通知可能誤殺新工作階段。
3. **公開模式更新器與 BAL 細節**：雙端設定頁原本呼叫 `loadToken()` 而非 `loadActiveTokenOrNull()`，且 `HeadunitLinkReceiverService` 三處通知 `PendingIntent` 在 API 34+ 誤用建立端 sender-side BAL setter。

---

## 2. 決策內容

### 2.1 雙端自訂 YuaNav 顯示名稱與 Wire v2 向下相容擴充
- **密碼學與身分不變**：`ProtocolCrypto.kt`、`identity_id`、`identityHint6`、`masterPairKey`、SAS、`PAIR_COMMIT`、雙向 HMAC 皆維持原樣（**未納入 `displayName`**）；廣播維持 `setIncludeDeviceName(false)`，全庫**零呼叫 `BluetoothAdapter.setName`**。
- **名稱驗證（`DisplayNameRules`）**：嚴格 UTF-8、先檢查原始輸入再 trim/NFC、grapheme cluster ≤ 24、UTF-8 ≤ 96 bytes；拒絕控制字元／C1／換行／bidi override／零寬濫用／`U+034F`／`U+2063`／孤立 variation selector 與不合法 ZWJ；支援常見 pictograph（含 `U+2B1B`/`U+2B1C`）。
- **向後相容協定擴充（不升 envelope 版本，維持 v2）**：
  - `MessageType` 尾端新增 `PEER_METADATA_UPDATE(16)` 與 `PEER_METADATA_SYNC(17)`；`AckPayload` 新增 `STATUS_METADATA_STALE(5)`、`STATUS_METADATA_CONFLICT(6)`、`STATUS_METADATA_UNAUTHORIZED(7)`，並於 `ReliableEncryptedChannel` 以 pre-ACK callback 驗證／原子套用後才回覆 ACK。
  - **加密能力探測（避免對 `alpha.6` 送未知 opcode）**：會話建立後以既有 `STATUS_PING(6)` 進行有界加密探測（匹配 nonce 與 `CAP_PEER_METADATA_V1` bit0 成立才啟用 code 16/17），且能力旗標／nonce／協商 job 嚴格綁定確切 `ActiveSession` / `LanSession` 物件；握手期間移除選用 `CHAR_INFO_READ` 以防佔用 AOSP GATT busy 佇列。
  - **持久化相容與防回滾**：本機 profile 存於獨立 `yuanav_local_display_profile_v1`（單調 `nameRevision`）；對端中繼資料存於 `peer_meta_v1_<identityId>` sidecar（**不使用 `trusted_peer_` 前綴**），保留 `alpha.6` 嚴格 8 欄記錄，並以 process-wide 共用鎖（依 prefs name）序列化所有讀寫／撤銷。`commit()` 失敗時還原 SharedPreferences 記憶體值至已確認快照，防止後續成功寫入夾帶未確認狀態。
  - **LAN 首配原子性補強**：`onPairingCommitted` 改回傳 `Boolean`，僅於 `PAIR_COMMIT` 驗證通過且 `saveTrustedPeer()` 成功落盤後才回覆 `PAIR_COMMIT_ACK`。

### 2.2 導航資料可信度、偏航防回灌、抵達防誤判與 BAL 合規
- **Session 隔離**：新增 `GuidanceSessionToken`（含 `telemetryEpoch`）與 `HeadunitSessionStateHolder` 序列化鎖；`GoogleMapsNotificationCompanionService` 移除 `CONTEXT_IGNORE_SECURITY` 與跨套件 `RemoteViews.apply()`，改採公開標準 extras 並追蹤 `(key, userHash, postTime)`；`GoogleMapsAccessibilityDataSourceService` 加入精確 `TYPE_APPLICATION` + `event.windowId` 匹配、節點／字元／時限預算與冷卻後 trailing scan。
- **偏航防回灌**：`NavigationGuidanceFusionEngine` 建立統一 `invalidateRouteSequence()`（遞增 `routeEpoch`、清除所有來源舊 `maneuvers`、追蹤退役 `retiredRevisions`）；**當 `routeRevision == null` 時停用跨來源借用與游離快取第 2/3 步**，僅顯示當下同一筆可信觀測的完整序列。
- **抵達與遙測誠實性**：收緊繁簡英抵達文案匹配（拒絕否定／中途站／接近／過往行程）、移除通知移除與近期抵達的捷徑判定、AA 停止／`0 m` 不再單獨觸發抵達；新增 `GpsStatus.Unknown` 與 `NetworkStatus.UNKNOWN`，不再硬填假定位／連線狀態。
- **返回通知與轉彎上限**：`ACTION_RETURN_HOME` 雙重驗證 `(generation, returnEventId)` 防舊通知誤殺新行程；`HeadunitLinkReceiverService` 三處通知移除 API 34+ 建立端 sender-side BAL setter 並檢查 `areNotificationsEnabled()`；新增 `FollowTurnDisplayLimit`（`AUTO / ONE / TWO / THREE`）接通 `PanelBudget` 與右側面板。

### 2.3 更新器政策一致性
- 雙端設定頁改呼叫 `patStore.loadActiveTokenOrNull()`，確保公開模式預設全程匿名；`OkHttpGitHubUpdaterTransport` 將 `User-Agent` 參數化並對齊 `0.1.0-alpha.7`。

---

## 3. 後果與已知限制

- **正面**：全 14 模組測試由 `75/75`（20 套件）提升至 **`98/98`（25 套件，0 失敗）**，雙端維持 `AGPL-3.0-only`、0 新增運行期依賴、沿用正式 RSA-4096 憑證直接覆蓋 `alpha.6`。
- **已知受限（誠實揭露）**：
  - 原版 Maps 獨立路名放大仍為 `BLOCKED`；Android 10 全螢幕自動進分割與 OS 分割容器強制退出仍為平台限制（`PARTIAL`）；
  - 本機 OCR 維持研究狀態（預設關閉）；
  - 既有審查紀錄之 4 項非阻塞 P2（`isPreSessionNotification` 壁鐘邊界、`retiredRevisions` 無上限 LRU、`reroutingActive` 同簽章恢復）及 `DisplayName` 少數碼位（如 `U+2063` 已修）列後續迭代觀察；
  - 所有實體裝置／道路項目（S25 Ultra + Tab S9 + FYT Android 10 車機）維持 `NOT TESTED`，待使用者實機驗收。
