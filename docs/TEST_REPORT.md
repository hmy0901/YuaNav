# YuaNav 測試與驗收矩陣報告（`v0.1.0-alpha.7`）

> **測試日期**：2026-12-31（+08:00）
> **測試環境**：Debian GNU/Linux 13、Temurin JDK 17、Gradle 9.3.1、AGP 9.1.1、Kotlin 2.2.10、Android SDK 37 / 29、Robolectric 4.14.1 (API 29)。
> **誠實原則**：嚴格區分「Host JVM / Robolectric 單元與整合測試」、「跨 Provider 靜態／安全審查」、「模擬器嘗試結果（本次 API 29 TCG 在 2048MB 下 `system_server` 重啟，**誠實標記 `NOT TESTED`**，不沿用 `alpha.6` 數據冒充）」與「尚未接入實體硬體／道路之待測項（`NOT TESTED`）」。

---

## 1. 全 14 模組自動化測試總覽（98 / 98 PASS）

執行指令：
```bash
./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease \
  :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```
執行結果：**`BUILD SUCCESSFUL in 2m 44s`** — **98 / 98 測試通過（25 測試套件，0 失敗、0 錯誤、0 略過）**（較 `alpha.6` 75 項新增 +23 項）；雙端 `lintVitalRelease` 通過；雙端沿用既有正式 RSA-4096 Release Keystore 簽章建置通過（`versionCode=7`, `versionName="0.1.0-alpha.7"`）。

| 測試套件 | 模組 | 測試數 | 結果 | 驗證重點 |
| :--- | :--- | :---: | :---: | :--- |
| `ProtocolAndReliabilityTest` | `core-protocol` | 5 | PASS | Wire v1/v2、CRC-32C、ECDH/HKDF/SAS、AES-GCM、分片、ACK／重試／去重／防重放 |
| `PermanentPairingAndReconnectTest` | `core-protocol` | 3 | PASS | 首次 SAS + `PAIR_COMMIT/ACK`、RPA MAC 輪換下靜默重連 0 SAS、Fail-Closed |
| `DisplayNameAndPeerMetadataTest` | `core-protocol` | 6 | PASS | **（alpha.7 新增）** `DisplayNameRules` Unicode/grapheme/UTF-8/控制/bidi/ZWJ/`U+2063`/`U+2B1C`、trailing 相容、`STATUS_PING`、`PeerMetadataPayload`、pre-ACK 驗證與預設拒絕 |
| `BlePermissionMatrixTest` | `transport-ble` | 1 | PASS | API 29 / 37 BLE 權限矩陣 |
| `BleRadioRecoveryTest` | `transport-ble` | 4 | PASS | 藍牙 off/on 自動重啟免 SAS、Stale Callback 隔離 |
| `CharInfoReadCodecTest` | `transport-ble` | 1 | PASS | **（alpha.7 新增）** legacy `%` 保留、完整 v2 擴充 percent-decode、超長／殘缺 fail-closed |
| `LocalDisplayNameStoreTest` | `transport-ble` | 3 | PASS | **（alpha.7 新增）** 原子改名、revision 單調遞增、no-op、空白重設、`commit()` 失敗還原、sidecar 8 欄相容、同名多 peer 隔離 |
| `LanFallbackIntegrationTest` | `transport-lan` | 2 | PASS | **（alpha.7 擴充 1→2）** LAN v2 配對＋3 次靜默傳送（捕獲並修復 `acceptJob` 取消 bug）＋**信任落盤失敗拒絕 `PAIR_COMMIT_ACK`** |
| `LanMetadataSyncIntegrationTest` | `transport-lan` | 1 | PASS | **（alpha.7 新增）** 雙端 LAN 改名同步、離線重連同步、模擬 `alpha.6` 不送 code 16/17 |
| `GoogleMapsLinkResolverTest` | `link-resolver` | 5 | PASS | 短網址展開、`!3d!4d` vs `@lat,lng` 分離、SSRF 防護 |
| `GeoMathAndResilienceTest` | `navigation-core` | 2 | PASS | Haversine／局部投影精度、亂序過期 GPS 忽略 |
| `NavigationCoordinatorTest` | `navigation-core` | 8 | PASS | **（alpha.7 擴充 7→8）** Maps-first 自動啟動、`resolveGeneration` 替換競態、嚴格抵達防誤判（更新 AA 0m／接近後 generic stop 規則）、返回 `(generation, returnEventId)` 防誤殺 |
| `NavigationGuidanceFusionEngineTest` | `navigation-core` | 5 | PASS | **（alpha.7 擴充 3→5）** `routeEpoch` 偏航防舊無障礙重播回灌、`retiredRevisions`（A→B→延遲 A）、`routeRevision == null` 停用跨來源借用、三來源衝突、局部 vs 全部過期分離、OCR 禁單獨輸出 |
| `RouteFilterAndNavigationTest` | `route-filter` | 5 | PASS | 拓撲過濾、標籤防碰撞、狀態機 |
| `BackendAdaptersTest` | `backend-adapter` | 4 | PASS | 官方 Maps Intent、ToS 防護、契約 |
| `HeadunitBridgeAndEnvironmentTest` | `backend-adapter` | 3 | PASS | Maps-first 主線能力推薦 + `aaExperimentalAvailable` + Channel 10 回歸 |
| `MapsGuidanceParsersTest` | `backend-adapter` | 3 | PASS | **（alpha.7 擴充 2→3）** 繁簡英解析硬化：距離優先權、`Then` 單字邊界（`Thenard Road`）、`靠右上匝道`、未知側向匝道/迴轉、`1,200 m`/`-50 m`/`0.3 m`/`1 hr`/`12:99`、抵達否定／中途站／過往行程反例 |
| `OpenHeadunitSettingsContractTest` | `backend-adapter` | 3 | PASS | 21 項 OHU 白名單 JSON 往返、100/150/200% DPI 規劃器 |
| `FrameMetricsTrackerTest` | `map-renderer` | 1 | PASS | FPS 與掉幀追蹤 |
| `GoogleMapsWebSecurityPolicyTest` | `navigation-web` | 4 | PASS | 官方 HTTPS 白名單與外部跳轉 |
| `YuaNavAppearanceStoreTest` | `ui-core` | 3 | PASS | **（alpha.7 擴充 2→3）** 偏好持久化、schema v6 遷移、`FollowTurnDisplayLimit`（`AUTO/ONE/TWO/THREE`）舊布林遷移與損毀回退 |
| `GitHubUpdaterAndVerifierTest` | `updater` | 8 | PASS | **（alpha.7 擴充 6→8）** 匿名公開 API、選頻、跨主機零 Auth 外洩、校驗／防降級／簽章、`User-Agent` 預設 `0.1.0-alpha.7` 與自訂參數化驗證 |
| `HeadunitGuidanceReliabilityTest` | `headunit` | 4 | PASS | **（alpha.7 新增）** `GuidanceSessionToken` 重標隔離、舊返回通知不誤殺新行程、Auto/1/2/3 容量上限、統一融合狀態渲染 |
| `HeadunitMultiResolutionUiTest` | `headunit` | 12 | PASS | 全解析度（800×480–1920×1080、S25U 橫直向）＋3 窄分割窗格（448×720 / 512×800 / 320×480）免捲動第 1 轉彎 |
| `MobileShareIntentTest` | `mobile` | 2 | PASS | API 29 原樣分享文字／短網址與手機端 UI 回歸 |

---

## 2. 任務閘門矩陣（T01–T08 / Dispatch / Safety / Release）

| ID | 項目 | 狀態 | 證據層級與誠實限制 |
| :---: | :--- | :---: | :--- |
| **Dispatch** | 真實跨 Provider 多智能體調度 | **PASS（研究＋審查＋實作）** | 實際調度全部 **6 / 6 可用 Provider**（`antigravity`、`codex`、`copilot`、`opencode`、`mistral-vibe`、`kiro`）；`kiro` 複審中途遇限流已依熔斷規範轉交 `opencode`；`qwen4` 耗時長且已完成 3/5 檔，由主控套用其乾淨差異並補齊剩餘 2 項小修。 |
| **T01** | Google Maps 道路文字放大 | **BLOCKED（獨立路名 API）** / **PASS（右面板 100–200%）** | 原版 Maps 無獨立路名 API（`task-a-maps-split-kiro.md` + `04-map-readability.md`）；已強化設定引導復原步驟；同路線新版 Maps 像素字高實拍 **`NOT TESTED`**。 |
| **T02** | 原生自動分割與最少操作 | **PARTIAL** / **NOT TESTED（Tab S9）** | API 29 於 `alpha.6` 已實證真實分割與零重複 Task，但全螢幕不自動進分割；公開 API 不保證固定左右順序與比例；`alpha.7` 改善 `WindowMetricsAndSplitHelper` 邊界說明與例外日誌。 |
| **T03** | 真實即時 1–3 轉彎與資料來源 | **PARTIAL（單元／審查 PASS）** / **NOT TESTED（更新版實車 Maps）** | 移除 `CONTEXT_IGNORE_SECURITY` RemoteViews、強化無障礙視窗精確匹配與資源上限、強化繁簡英解析、新增 `Auto/1/2/3` 上限設定；OCR 維持研究狀態（預設關）。 |
| **T04** | 偏航、重算與資料失效 | **PARTIAL（單元＋審查 PASS）** / **NOT TESTED（實車）** | `routeEpoch`/`retiredRevisions`、`routeRevision == null` 禁跨來源借用與游離快取、統一只讀 `FusedGuidanceState`；4 項非阻塞 P2 留後續收斂。 |
| **T05** | 可靠抵達、返回主畫面與 BAL | **PARTIAL（狀態機＋BAL 審查 PASS）** / **NOT TESTED（實車／OS 退分割）** | 嚴格抵達文案、刪除滑掉捷徑、AA 0m 防誤判、`(generation, returnEventId)` 防誤殺、移除三處建立端 sender-side BAL setter；公開 API 無法強行關閉 OS 分割容器。 |
| **T06** | 雙端自訂 YuaNav 藍牙顯示名稱（免重配） | **PASS（自動化＋2 輪跨 Provider 審查）** / **NOT TESTED（實體 BLE 混版）** | `DisplayNameRules`、`MessageType(16/17)`、`STATUS_PING` 加密協商、sidecar 8 欄相容、共用鎖、`commit()` 失敗還原、雙端設定 UI、同名 hint、LAN 穩定與首配原子性；零呼叫 `BluetoothAdapter.setName`。 |
| **T07** | UI、權限、可讀性與懸浮備援 | **PASS（Robolectric 12＋4 測試）** / **NOT TESTED（實體 S25U / Tab S9）** | 保留 `alpha.4` 認可 UI 與 `alpha.6` 原生佈局；真實導航與懸浮卡統一讀融合狀態；三語 `strings.xml` key 完整對齊。 |
| **T08** | 效能、連線、OTA 政策與 API 29 升級 | **PARTIAL（單元 PASS）** / **NOT TESTED（模擬器本次 OOM / 實體車機）** | 修復 `loadToken() → loadActiveTokenOrNull()` 與 `User-Agent` 參數化；本次 API 29 TCG（`-memory 2048`）啟動後發生 `system_server` 重啟（`Can't find service: package`），未產出新模擬器截圖，誠實標記 `NOT TESTED`（Maps 仍為 `10.16.7`）。 |
| **Safety** | 安全、簽章、依賴與公開授權閘門 | **PASS** | `APK_SCAN_HITS=0`、`WORKTREE_SECRET_HITS=0`、0 新增運行期依賴、雙 APK 憑證 V2 SHA-256 `E6:D5:86:...` 與 `alpha.2`–`alpha.6` 完全一致、`AGPL-3.0-only`／`LICENSE`／`NOTICE`／`THIRD_PARTY_LICENSES.md` 完整一致。 |

---

## 3. 正式交付產物（`dist/v0.1.0-alpha.7/`）

| 產物 | 大小 | 套件 / 版本 / SDK | 正式簽章憑證 V2 SHA-256 | 檔案 SHA-256 |
| :--- | :---: | :--- | :--- | :--- |
| `yuanav-headunit-v0.1.0-alpha.7-release.apk` | `13,547,248 B` | `com.yuanav.headunit`<br>`versionCode=7` (`0.1.0-alpha.7`)<br>`minSdk=29`, `targetSdk=37` | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `0f21a8981d525d4c9875774f4fdbebfd8c865729f6d8f1145a2eb69e3192ff28` |
| `yuanav-mobile-v0.1.0-alpha.7-release.apk` | `12,849,506 B` | `com.yuanav.mobile`<br>`versionCode=7` (`0.1.0-alpha.7`)<br>`minSdk=29`, `targetSdk=37` | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `aab8cc5afd92d1e80936b2915b40bdf4667fbbd909e73add323326cea811ea14` |
| `SHA256SUMS.txt` | `216 B` | — | — | 上述雙 APK SHA-256 清單 |
