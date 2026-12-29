# YuaNav 測試與驗收矩陣報告（`v0.1.0-alpha.6`）

> **測試日期**：2026-12-29
> **測試環境**：Debian GNU/Linux 13、Temurin JDK 17.0.21.1、Gradle 9.3.1、AGP 9.1.1、Android SDK 37 / 29、Robolectric 4.14.1 (API 29)、Android 10 (API 29) Google APIs 模擬器（`yuanav_api29_gms`, QEMU TCG + SwiftShader, 3.5 GB RAM, `1280×720 @ 160dpi`, 預載 Google Maps `10.16.7`）。
> **誠實原則**：嚴格區分「Host JVM / Robolectric 單元測試」、「Fixture / Parser 驗證」、「Android 10 API 29 模擬器實測」、「使用者既有 `alpha.5` S25 Ultra + Tab S9 實機回報（保留原文不覆蓋）」與「未接入本機實體硬體／實體道路之待驗收項（`NOT TESTED`）」。**絕不以單元測試、模擬器或合成資料冒充真實道路導航或實車效能！**

---

## 1. 全 14 模組自動化測試總覽

執行指令：
```bash
./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease \
  :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```
執行結果：**75 / 75 通過（20 個測試套件，0 失敗、0 錯誤、0 略過）**；雙端 `lintVitalRelease` 通過（0 錯誤、0 資源格式警告）；雙端沿用既有正式 RSA-4096 Release Keystore 簽章建置通過（`versionCode=6`, `versionName="0.1.0-alpha.6"`）。

| 測試套件 | 模組 | 測試數 | 結果 | 驗證重點 |
| :--- | :--- | :---: | :---: | :--- |
| `ProtocolAndReliabilityTest` | `core-protocol` | 5 | PASS | Wire v1/v2、CRC-32C、ECDH/HKDF/SAS、AES-GCM AAD、20-byte 分片、ACK/重試/去重/防重放 |
| `PermanentPairingAndReconnectTest` | `core-protocol` | 3 | PASS | 首次 SAS + `PAIR_COMMIT/ACK`、RPA MAC 輪換下連續 10 次靜默重連 0 SAS、Fail-Closed 攻擊防禦 |
| `BlePermissionMatrixTest` | `transport-ble` | 1 | PASS | API 29 與 API 37 BLE 權限矩陣 |
| `BleRadioRecoveryTest` | `transport-ble` | 4 | PASS | 藍牙 off/on 5 輪自動重啟保留信任免 SAS、Stale Callback 隔離、HAL 熱身有界退避 |
| `LanFallbackIntegrationTest` | `transport-lan` | 1 | PASS | 本機真實 TCP Wire v2 配對 + 3 次靜默傳送 + 攻擊者拒收 + API 37 權限 |
| `GoogleMapsLinkResolverTest` | `link-resolver` | 5 | PASS | 短網址展開、`!3d!4d` vs `@lat,lng` 分離、多途經點、SSRF／網域偽造防護 |
| `GeoMathAndResilienceTest` | `navigation-core` | 2 | PASS | Haversine／局部投影精度、亂序過期 GPS 忽略 |
| `NavigationCoordinatorTest` | `navigation-core` | 7 | PASS | **（alpha.6 擴充 5→7）** Maps-first 預設啟動與冪等、BAL 啟動失敗通知、分割返回與抵達防誤判、AA 實驗回歸 |
| `NavigationGuidanceFusionEngineTest` | `navigation-core` | 3 | PASS | **（alpha.6 新增）** Session/routeRevision 隔離、monotonic TTL、1–3 路口序列、偏航跨來源清除、方向衝突降級、OCR 禁單獨輸出、`currentRoad` 不冒充下一條路 |
| `RouteFilterAndNavigationTest` | `route-filter` | 5 | PASS | 拓撲過濾、標籤防碰撞、GPS 遺失／斷網／偏航狀態機 |
| `BackendAdaptersTest` | `backend-adapter` | 4 | PASS | 官方 Maps Intent、ToS 防護、通知輔助與過期、SDK 契約 |
| `HeadunitBridgeAndEnvironmentTest` | `backend-adapter` | 3 | PASS | **（alpha.6 更新）** Maps-first 主線能力推薦（免 AA/OHU）+ 獨立 `aaExperimentalAvailable` + Channel 10 回歸 |
| `MapsGuidanceParsersTest` | `backend-adapter` | 2 | PASS | **（alpha.6 新增）** 繁中／簡中／英文導航通知（圓環出口優先、顯式「接著／Then」第 2 轉彎、ETA）與被動無障礙（主橫幅、接著副標、停車步驟 `FROM_PREVIOUS_TURN`、忽略探索頁） |
| `OpenHeadunitSettingsContractTest` | `backend-adapter` | 3 | PASS | 21 項白名單設定 JSON 往返、100/150/200% DPI 規劃器與 Ordered Broadcast 解碼（AA 實驗保留） |
| `FrameMetricsTrackerTest` | `map-renderer` | 1 | PASS | FPS 與掉幀追蹤 |
| `GoogleMapsWebSecurityPolicyTest` | `navigation-web` | 4 | PASS | 官方 HTTPS 白名單、攔截非安全協議／偽造網域、外部跳轉偵測 |
| `YuaNavAppearanceStoreTest` | `ui-core` | 2 | PASS | **（alpha.6 擴充 1→2）** 偏好持久化 + **`alpha.5 → alpha.6` 一次性 schema v6 遷移**（保留既有設定且尊重使用者手動切回 AA） |
| `GitHubUpdaterAndVerifierTest` | `updater` | 6 | PASS | 匿名公開 API、選頻下載、跨主機零 Auth 外洩、SHA-256／包名／防降級／簽章驗證與舊 PAT 清除 |
| `HeadunitMultiResolutionUiTest` | `headunit` | 12 | PASS | **（alpha.6 擴充 9→12）** 全解析度（800×480–1920×1080、S25 Ultra 橫直向）＋ **3 項窄分割右窗格（448×720 / 512×800 / 320×480）**免捲動第 1 轉彎、3 轉彎呈現、偏航清除與收合 AA 實驗設定 |
| `MobileShareIntentTest` | `mobile` | 2 | PASS | API 29 保留原樣分享文字與短網址、手機端 UI 零破壞回歸 |

---

## 2. 本版強制驗收矩陣（T01–T20，對應規格第 9 節）

| ID | 驗收項目 | 狀態 | 環境 / Maps / Android 版本 | 實際步驟、證據與誠實限制 |
| :---: | :--- | :---: | :--- | :--- |
| **T01** | 基準與升級（原簽章覆蓋 `alpha.5`，配對及設定保留，遷移正確） | **PASS（API 29 模擬器 + 單元）** / **NOT TESTED（實體 S25 Ultra + Tab S9）** | `apksigner` + `YuaNavAppearanceStoreTest` + `yuanav_api29_gms` (API 29) | 雙端憑證 V2 SHA-256 `E6:D5:86:...` 100% 吻合；API 29 模擬器實測 `alpha.5 (v5)` → `pm install -r -g` `alpha.6 (v6)`：`com.yuanav.headunit` `userId=10147` 保留（`firstInstallTime=13:33:46`, `lastUpdateTime=13:47:27`），`com.yuanav.mobile` `userId=10146` 保留（`firstInstallTime=14:43:16`, `lastUpdateTime=14:46:33`）；單元驗證一次性 `AA_SELF_MODE → GOOGLE_MAPS_NATIVE` 遷移保留全部設定與手動切回能力。 |
| **T02** | 免 AA 依賴（未安裝 OHU、未啟動 AA 開發娛樂主機，Maps 主模式可運作） | **PASS（API 29 模擬器 + 單元）** / **NOT TESTED（實體 Tab S9）** | `yuanav_api29_gms`（無 OHU、未啟 AA）+ `HeadunitBridgeAndEnvironmentTest` | 截圖 `01_standby_maps_first_1280x720.png`、`02_settings_maps_first_1280x720.png` 與 `03_stage_companion_1280x720.png` 證實主線零 AA/OHU 依賴、AA 實驗區預設收合且 Maps 啟動路徑絕不啟動 AA/OHU。 |
| **T03** | 自動接收（手機分享一次，車機正確接收並解析，不重複啟動） | **PARTIAL（單元 PASS）** / **NOT TESTED（實體 BLE 雙機）** | `NavigationCoordinatorTest` (7/7), `GoogleMapsLinkResolverTest` (5/5), `MobileShareIntentTest` (2/2) | 驗證 `(messageId, sessionGeneration)` 冪等防重送、精確座標 vs `@lat,lng` 分離與自動啟動 Maps 動作；實體 S25 Ultra → Tab S9 端對端 BLE 分享待實機驗收。 |
| **T04** | 自動分割（Maps 左、YuaNav 右，無每次手動選擇，實際視窗證據） | **PARTIAL** | `yuanav_api29_gms` (API 29, `1280×720`, Maps `10.16.7`) | **已實證**：真實 Android 10 分割視窗（`Stack id=4 [0,0][635,720]` Maps 左 + `Stack id=2 [645,0][1280,720]` YuaNav 右，截圖 `06_real_split_maps_left_yuanav_right_1280x720.png`），YuaNav 自動切純右窗格並顯示 `System Split: Maps ~50% / YuaNav 50% (R)`；第二筆目的地（`0x14001000`）維持分割且零重複 Task。<br>**誠實限制**：API 29 全螢幕發送 `LAUNCH_ADJACENT` 不會自動進入分割（須首次開啟一次多視窗）；Android 公開 API 不保證固定左右順序或程式控管比例；Android 17 Tab S9（One UI App Pair）實機行為待測。 |
| **T05** | 第一轉彎（真實導航箭頭、道路、距離即時更新，與 Maps 一致） | **PARTIAL（單元／Parser／UI 通過）** / **NOT TESTED（更新版真實 Maps 道路導航）** | `MapsGuidanceParsersTest`, `NavigationGuidanceFusionEngineTest`, `HeadunitMultiResolutionUiTest`；API 29 Maps `10.16.7` | 通知解析（繁中／簡中／英文、圓環出口優先、冷啟動掃描）與右側大字首卡驗證 PASS；**誠實限制**：API 29 模擬器預載 Maps `10.16.7` 受阻於 Google 強制升級牆（`maps.gstatic.com/gmm/upgrades/index.html`, `ERR_CONNECTION_CLOSED`），故更新版真實 Maps 即時通知串流須於實體 Tab S9 實測。 |
| **T06** | 第二／第三轉彎（有真實序列時正確顯示，順序與距離基準可證實；無來源不算 PASS） | **PARTIAL（融合／Parser／UI 驗證通過）** / **NOT TESTED（實車更新版 Maps）** | `NavigationGuidanceFusionEngineTest`, `MapsGuidanceParsersTest`, `HeadunitMultiResolutionUiTest` (3 窄分割場景) | 已實作 `ManeuverDistanceBasis`（`FROM_CURRENT_POSITION` / `FROM_PREVIOUS_TURN` / `UNKNOWN`）、通知「接著／Then」第 2 轉彎與選用被動無障礙第 2–3 轉彎；無來源時僅顯示 1 筆或等待卡，絕不捏造。因純通知來源多數路況僅提供 1 筆、第 3 筆須使用者停車手動展開步驟搭配無障礙，且實車新版 Maps 尚未實測，誠實標記 `PARTIAL` / `NOT TESTED`。 |
| **T07** | 偏航／重規劃（清除舊序列，不顯示過期轉向） | **PARTIAL（單元＋UI 驗證 PASS）** / **NOT TESTED（實車偏航）** | `NavigationGuidanceFusionEngineTest`, `HeadunitMultiResolutionUiTest` (3 窄分割重規劃清除斷言) | 驗證 `isRerouting=true` 立即跨所有來源清空第 2/3 轉彎與快取、無 `routeRevision` 錨點不一致即作廢舊序列、TTL 逾時自動清除；實車道路偏航待實測。 |
| **T08** | 目前道路與 ETA（真實可驗證欄位，不猜測；缺欄位明示） | **PARTIAL（單元＋UI 驗證 PASS）** / **NOT TESTED（實車新版 Maps）** | `NavigationGuidanceFusionEngineTest`, `MapsGuidanceParsersTest` | 強制過濾與第 1 轉彎路名相同之未證實 `currentRoad`；各欄位具獨立 `TimedField` TTL，缺漏維持 `null` 隱藏或顯示「—」不猜測；實車新版 Maps 欄位觀察待實機驗收。 |
| **T09** | 字體可讀性（同路線對照，分別驗證 Maps 路名與右側 100/150/200%） | **BLOCKED（Maps 獨立路名 API）** / **PASS（右側 100–200% 面板）** / **NOT TESTED（新版 Maps 同路線像素字高實拍）** | `04-map-readability.md` + `HeadunitMultiResolutionUiTest` + API 29 截圖 `05`–`09` | 原版 Maps 無第三方獨立路名字級 API（`BLOCKED`）；右側原生面板 100/125/150/200% 已驗證 PASS；同路線實拍因模擬器 Maps `10.16.7` 升級牆無法渲染圖磚，已列 Tab S9 3 分鐘對照步驟（絕不偽造截圖）。 |
| **T10** | 響應式（全尺寸及分割視窗、長路名、大字無重要裁切） | **PASS（Robolectric 12 場景 + API 29 模擬器 9 張實拍）** / **NOT TESTED（實體 S25 Ultra 挖孔複測）** | `HeadunitMultiResolutionUiTest` (12/12) + `screenshots/01`–`09` (`meta_chunks=[]`) | 涵蓋 `800×480`、`1024×600`、`1280×720`、`1280×800`、`1920×720`、`1920×1080`、S25 Ultra 橫直向與 `448×720`/`512×800`/`320×480` 窄分割右窗格，確認第 1 轉彎免捲動完整可見且零重要裁切（誠實記錄 `800×480` 左側底部 2 條輔助連結位於 `ScrollView` 底部）。 |
| **T11** | 抵達返回（真實抵達事件後自動回 YuaNav 主畫面，不需操作） | **PARTIAL（狀態機驗證 PASS；分割強制退出平台受限）** / **NOT TESTED（實車抵達）** | `NavigationCoordinatorTest` (7/7), `05-arrival-and-bal.md` | 單元驗證明確終點抵達後 3 秒倒數自動回待機並清場；誠實標記 Android 公開 API 無法強制關閉 OS 分割容器或把左側 Maps 退出分割（僅右側 YuaNav 回待機；全螢幕遭 BAL 阻擋時發送合規通知）。實車抵達待測。 |
| **T12** | 誤判防護（經過目的地、紅燈、偏航、斷線不誤判抵達） | **PASS（狀態機單元）** / **NOT TESTED（實車道路）** | `NavigationCoordinatorTest` (7/7) | 嚴格驗證通知消失轉 `INTERRUPTED`、偏航轉 `REROUTING`、途經點／停紅燈／GPS 接近／AA STOP／斷線皆絕不誤觸 `ARRIVED`；實車道路待測。 |
| **T13** | 下一目的地（返回後可自動開始下一次導航，無舊回呼干擾） | **PARTIAL（狀態機＋API 29 任務重用 PASS）** / **NOT TESTED（實體雙機連續導航）** | `NavigationCoordinatorTest` + API 29 `am stack list` (`taskId=10` 重用) | 驗證返回後遞增 `sessionGeneration`、倒數期間新目的地立刻取消舊回呼，且 API 29 分割第二筆目的地零重複 Maps Task；實體雙機連續導航待測。 |
| **T14** | BLE 回歸（雙端藍牙 off/on、重啟、重送、10 次分享與去重） | **PARTIAL（單元 14/14 PASS）** / **NOT TESTED（alpha.6 實體雙機回歸）** | `ProtocolAndReliabilityTest` (5), `PermanentPairingAndReconnectTest` (3), `BleRadioRecoveryTest` (4), `BlePermissionMatrixTest` (1), `LanFallbackIntegrationTest` (1) | BLE v2 協定、加密、Keystore、重放防護與藍牙復原程式碼零妥協全數通過單元測試；實體 S25 Ultra + Tab S9 10 次分享與藍牙開關回歸待實機複測。 |
| **T15** | 權限與 BAL（Android 10/17 拒絕、撤回、鎖屏、背景限制安全降級） | **PARTIAL（單元＋API 29 驗證）** / **NOT TESTED（實體 Android 17 Tab S9）** | `NavigationCoordinatorTest`, `GoogleMapsNotificationCompanionService`, `GoogleMapsAccessibilityDataSourceService`, `05-arrival-and-bal.md` | 通知／無障礙斷線或撤回即時清場不殘留；BAL 被拒發送合規可操作通知（零 `USE_FULL_SCREEN_INTENT`／無障礙繞過）；Android 17 Tab S9 實機鎖屏與 BAL 行為待測。 |
| **T16** | 懸浮備援（真實資料渲染、逾時清除、不遮擋重要導航資訊） | **PASS（API 29 模擬器實證）** / **NOT TESTED（實體 Tab S9 Android 17）** | `yuanav_api29_gms` `dumpsys window windows` + `04_backup_overlay_live_1280x720.png` | 實證 `appop=SYSTEM_ALERT_WINDOW` (`ty=APPLICATION_OVERLAY`, `NOT_FOCUSABLE`) 活體渲染融合狀態（無資料顯示等待＋過期清除提示），關閉後驗證 `OVERLAY_CLEANLY_REMOVED`；不註冊 AA 廣播於 Maps 主線。Tab S9 Android 17 實機待測。 |
| **T17** | AA 實驗模式（原功能保留，Maps 主模式不啟動 AA/OHU） | **PASS（單元＋UI 驗證）** / **NOT TESTED（實體 OHU 切換測試）** | `NavigationCoordinatorTest`, `OpenHeadunitSettingsContractTest`, `YuaNavAppearanceStoreTest`, `02_settings_maps_first_1280x720.png` | 原有 21 項 OHU IPC 與 AA 生命週期完整保留並收折於「進階／實驗模式」區，預設停用；Maps 主線絕不呼叫 AA/OHU。 |
| **T18** | 音訊與獨立性（手機離線後車機導航繼續，不干擾原車通話音樂） | **NOT TESTED（實體車機／雙機飛航測試）** | 程式碼確認零 HFP/A2DP/AVRCP 介入、絕不 `force-stop` Maps/AA、車機僅需自身 GPS/網路 | 尚未接入實體車機通話與飛航實測，誠實標記 `NOT TESTED`，列入實機驗收清單。 |
| **T19** | 效能（實測 CPU/PSS/更新延遲/卡頓/ANR；模擬器不冒充實車） | **PARTIAL（僅 API 29 模擬器待機基準）** / **NOT TESTED（實體硬體 30 分鐘）** | `yuanav_api29_gms` `dumpsys meminfo com.yuanav.headunit` | API 29 模擬器待機 **`TOTAL PSS = 54,840 KB (~53.6 MB)`**、`SWAP = 0 KB`、**`WebViews = 0`**、`Views = 158`（嚴格標示：僅代表 QEMU TCG 模擬器基準，不代表實體 Android 10 車機 GPU 30 分鐘散熱／FPS／更新延遲）。 |
| **T20** | 發布與公開閘門（雙 APK、簽章、checksum、版本一致；匿名更新依公開狀態驗證） | **PARTIAL（HOLD PRIVATE，安全掃描全 PASS）** | `apksigner`, `sha256sum`, `07-release-security.md`, `curl` | 雙 APK `versionCode=6`、V2 簽章指紋 `E6:D5:86:...`、`SHA256SUMS.txt`、0 新增依賴、全 14 支 APK 與工作樹 0 秘密外洩、9 張 PNG `meta_chunks=[]` 全 PASS；倉庫因舊歷史 4 行路徑待 A/B 決策維持 `PRIVATE`（匿名 API 實測 `HTTP 404`）。 |

---

## 3. 最終交付產物與校驗碼（`dist/v0.1.0-alpha.6/`）

| 產物 | 大小 | `applicationId` / 版本 | 正式簽章憑證 SHA-256（沿用 alpha.2–5） | 檔案 SHA-256 | 升級方式 |
| :--- | :---: | :--- | :--- | :--- | :--- |
| `yuanav-headunit-v0.1.0-alpha.6-release.apk` | 13,361,496 B (~12.7 MB) | `com.yuanav.headunit`<br>`versionCode=6` (`0.1.0-alpha.6`) | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `f2e82a28ff108473f7d8fdece5c7480dc42f3446918d5e6c186942e9b1ea9fda` | **直接原地覆蓋 `alpha.5` 正式版**（保留配對與設定，一次性遷移 AA→Maps 預設） |
| `yuanav-mobile-v0.1.0-alpha.6-release.apk` | 12,731,662 B (~12.1 MB) | `com.yuanav.mobile`<br>`versionCode=6` (`0.1.0-alpha.6`) | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `58af83d2cda74479fcf319f69a718e3be2356e26c710f6b00b06746b4f9e30e0` | **直接原地覆蓋 `alpha.5` 正式版**（保留配對、設定與手機端原 UI） |
| `SHA256SUMS.txt` | 216 B | — | — | 內含雙端 Release APK SHA-256 | 供手動核對與 `:updater` 驗證 |
