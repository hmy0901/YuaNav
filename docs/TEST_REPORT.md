# YuaNav 測試與驗收矩陣報告（`v0.1.0-alpha.5`）

> **測試日期**：2026-12-28
> **測試環境**：Debian GNU/Linux 13、Temurin JDK 17、Gradle 9.3.1、AGP 9.1.1、Android SDK 37 / 29、Robolectric 4.14.1 (API 29)、Android 10 (API 29) AOSP 實機模擬器（QEMU TCG + SwiftShader）。
> **誠實原則**：嚴格區分「Host JVM / Robolectric 自動化測試」、「Android 10 API 29 模擬器實測」、「使用者既有 S25 Ultra + Tab S9 實機回報（保留原文不覆蓋）」與「未接入本機實體硬體之待驗收項（`NOT TESTED`）」。依規格第 11 節：**核心完成只在 T04–T07 同時通過時成立**；本版因 T04（單 APK 合法 AA 接收引擎）`BLOCKED` 且 T06（獨立地圖路名放大）`BLOCKED` / AA 整體 DPI 實機量測 `PARTIAL`，誠實宣告核心目標**尚未全數達標**。

---

## 1. 全 14 模組自動化測試總覽

執行指令：
```bash
./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease \
  :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```
執行結果：**64 / 64 通過（0 失敗、0 錯誤、0 略過，橫跨 18 個測試套件）**；雙端 `lintVitalRelease` 通過；雙端沿用正式 RSA-4096 Release Keystore 簽章建置通過（`versionCode=5`）。

| 測試套件 | 模組 | 測試數 | 結果 | 驗證重點 |
| :--- | :--- | :---: | :---: | :--- |
| `ProtocolAndReliabilityTest` | `core-protocol` | 5 | PASS | Wire v1/v2 編解碼、CRC-32C、ECDH/HKDF/SAS、AEAD AAD、20-byte 分片、ACK/重試/去重/防重放 |
| `PermanentPairingAndReconnectTest` | `core-protocol` | 3 | PASS | 首次 SAS + 原子 `PAIR_COMMIT/ACK`、RPA MAC 輪換下連續 10 次靜默重連 0 SAS、Fail-Closed 攻擊防禦、有界佇列 |
| `BlePermissionMatrixTest` | `transport-ble` | 1 | PASS | API 29 與 API 37 BLE 權限矩陣 |
| `BleRadioRecoveryTest` | `transport-ble` | 4 | PASS | 藍牙開關 5 輪自動重啟保留信任免 SAS、Stale Callback 隔離、HAL 熱身有界退避復原、缺權限停於 `PERMISSION_REQUIRED` |
| `LanFallbackIntegrationTest` | `transport-lan` | 1 | PASS | 本機真實 TCP Wire v2 首次配對 + 3 次靜默傳送 + 攻擊者拒收 + API 37 權限 |
| `GoogleMapsLinkResolverTest` | `link-resolver` | 5 | PASS | 短網址展開、`!3d!4d` vs `@lat,lng` 分離、多途經點、SSRF／網域偽造／HTTP 降級防護 |
| `GeoMathAndResilienceTest` | `navigation-core` | 2 | PASS | Haversine／局部投影精度、亂序過期 GPS 忽略 |
| `NavigationCoordinatorTest` | `navigation-core` | 5 | PASS | **（alpha.5 新增）** 預設模式自動啟動與 `messageId` 冪等防重送、AA 真正終點抵達倒數與返回、途經點／單純 STOP／斷線／偏航／過期舊會話絕不誤判抵達、導航中新目的地替換確認與舊事件隔離、原版 Maps 通知抵達與 Android BAL 備援通知區分 |
| `RouteFilterAndNavigationTest` | `route-filter` | 5 | PASS | 既有拓撲過濾、標籤防碰撞、GPS 遺失／斷網／偏航狀態機、純 CPU 前處理微基準 |
| `BackendAdaptersTest` | `backend-adapter` | 4 | PASS | 官方 Maps Intent、ToS 防護、通知輔助解析與 45 秒過期、Navigation SDK 契約映射 |
| `HeadunitBridgeAndEnvironmentTest` | `backend-adapter` | 3 | PASS | API 29 四層環境能力分級、Open Headunit Channel 10 結構化導航欄位解析與缺漏不偽造、STOP 與 30 秒過期自動清除 |
| `OpenHeadunitSettingsContractTest` | `backend-adapter` | 3 | PASS | **（alpha.5 新增）** 21 項白名單設定鍵與上游真實編碼字串（`"Auto"`/`"H.264"`/`"H.265"`）JSON 往返、100/150/200% AA 邏輯 DPI 與 HUIG `748×450 dp` 下限計算、Ordered Broadcast 回覆解碼與敏感欄位隔離 |
| `FrameMetricsTrackerTest` | `map-renderer` | 1 | PASS | FPS 與掉幀追蹤 |
| `GoogleMapsWebSecurityPolicyTest` | `navigation-web` | 4 | PASS | 官方 HTTPS 白名單、攔截非安全協議／偽造網域、外部跳轉偵測、Geolocation 限制 |
| `YuaNavAppearanceStoreTest` | `ui-core` | 1 | PASS | **（alpha.5 擴充）** API 29 四語系、主題、**200% (`SUPER_LARGE`) 字級**、預設導航模式、自動啟動、抵達返回延遲與 AA 縮放偏好持久化及重置 |
| `GitHubUpdaterAndVerifierTest` | `updater` | 6 | PASS | 匿名公開 GitHub API 查詢（零 Auth 標頭）、`ALPHA`/`BETA`/`STABLE` 明確選頻、公開下載、單次重試、跨主機零 Auth 外洩、SHA-256／包名／防降級／簽章校驗與舊 PAT 清除 |
| `HeadunitMultiResolutionUiTest` | `headunit` | 9 | PASS | **（alpha.5 擴充 5→9）** API 29 下 **800×480**、**1024×600**、**1280×720**、**1280×800**、**1920×720**、**1920×1080**、**S25 Ultra 橫向 915×412dp**、**S25 Ultra 直向 412×915dp（主畫面＋設定頁）**、200% 大字與長路名無裁切，以及即時 Channel 10 廣播＋STOP 清除 |
| `MobileShareIntentTest` | `mobile` | 2 | PASS | API 29 下原樣保留 Google Maps 分享文字與短網址、獨立偏好持久化與手機端 UI 零破壞回歸 |

---

## 2. 本版強制驗收矩陣（T01–T18，對應規格第 11 節）

| ID | 驗收項目 | 狀態 | 設備與版本環境 | 結果摘要與實測證據 |
| :---: | :--- | :---: | :--- | :--- |
| **T01** | 原 52 項基準及新增測試，雙端 build/`lintVitalRelease`；保留既有模組及功能 | **PASS** | Host JVM + Robolectric API 29 (`JDK 17`, `AGP 9.1.1`) | **64 / 64 PASS**（原 52 項全過 + 新增 12 項，18 套件 0 失敗）；`:headunit:lintVitalRelease`、`:mobile:lintVitalRelease` 與雙端正式簽章 `assembleRelease` 全過。 |
| **T02** | `alpha.4 → alpha.5` 同正式簽章原地升級；全設定與配對保留 | **PASS** | `apksigner verify` + API 29 AOSP 模擬器 (`yuanav_alpha5_aosp`) | 雙端 V2 憑證 SHA-256 維持 `E6:D5:86:...`；先裝 `alpha.4 (v4)` 產生 `YN-HU-8ff1e0da-47a9-4fed-83f7-8740e9123594` 與偏好檔，再以 `pm install -r -g` 覆蓋 `alpha.5 (v5)` 雙端回傳 `Success`，`versionCode=5`、`T02_IDENTITY_MATCH=TRUE` 且設定 100% 保留。 |
| **T03** | 手機／車機單端及雙端 BLE off/on、10 次分享 exactly-once、重啟、待傳與安全解除配對 | **PARTIAL**（單元通過）／**NOT TESTED**（alpha.5 實機回歸） | Host JVM (`BleRadioRecoveryTest` 4/4, `PermanentPairingAndReconnectTest` 3/3)；未接實體 S25 Ultra / Tab S9 | Wire v2 與藍牙復原狀態機全數回歸通過；使用者既有 `alpha.3/alpha.4` 實機已驗證配對保留與分享穩定，alpha.5 實機複測列入短版清單。 |
| **T04** | 無另裝 Open Headunit 的普通 APK 實際接收真實 Google Maps AA 導航；檢查必要依賴與授權 | **BLOCKED** | 上游 `andreknieriem/open-headunit` (`dedd4b1eda79`) 實源核實與 GAL mTLS 規格稽核 | 真實 AA 發送端（`gearhead`）強制要求由 Google Automotive Link Root CA 簽發之 mTLS 用戶端憑證；Google 無公開／開源接收端憑證，且嚴禁複製／擷取／代理 `res/raw/privkey` 或包裹第三方 APK（詳見 `01-receiver-and-licensing.md`）。 |
| **T05** | YuaNav 前景內真實地圖＋原生大字面板同時可見、實際觸控、同步真實事件；外部 App 不接管畫面 | **PARTIAL** | 上游實源核實 + `OpenHeadunitBridge` 實作；**實體 Tab S9 並排實測 `NOT TESTED`** | 非特權跨 UID `VirtualDisplay` 遭系統封鎖且上游 `NetworkStreamOutput` 暴露 LAN (`0.0.0.0:5000`) 且無觸控輸入而排除。本版透過 `no_ui=true` + `AapProjectionActivity`（`exported=true`, `resizeableActivity=true`）之 `FLAG_ACTIVITY_LAUNCH_ADJACENT` 並排分割協作達成合規最高解（仍須外部 Open Headunit 與多視窗支援）。 |
| **T06** | 同一路線 100/150/200% 地圖道路名稱實際量測及截圖，區分整體縮放／地理縮放／獨立文字 | **PARTIAL**（獨立路名 `BLOCKED`；AA 整體 DPI 控制已實作；實機像素量測 `NOT TESTED`） | `OpenHeadunitSettingsContractTest` (3/3) + 上游 `AnnouncedDensityPolicy.kt` 核實；無實體 Tab S9 / 車機接入 | 獨立僅放大 Google 地圖路名為平台未開放（`BLOCKED`）。本版已實接 Open Headunit `resolutionId` + `dpi-pixel-density` + `dpi-floor-override`（同步縮放路名與 AA UI、會縮小 dp 視野，標示 HUIG `748×450 dp` 下限），並將 YuaNav 原生面板擴充至 200%；同路線 100/150/200% 實機像素字高截圖待實機補測。 |
| **T07** | 轉彎路口可辨識，導航步驟、距離、道路名稱、ETA 等有可信即時來源，過期清除 | **PARTIAL**（模擬器＋單元通過；實體 Open Headunit 實車串流 `NOT TESTED`） | `HeadunitBridgeAndEnvironmentTest` + `HeadunitMultiResolutionUiTest` + API 29 模擬器實拍 | 實測驗證 Channel 10 結構化欄位（下一轉向、200% 距離、3 行長路名、目前道路、目的地、圓環出口、剩餘時間／距離與 ETA），缺漏欄位不偽造，STOP 與 30 秒逾時自動清除；真實道路 AA 串流待 Tab S9 實機確認（alpha.4 實機尚未測即時遙測）。 |
| **T08** | Open Headunit 對應常用設定真的作用於協商／渲染／解碼／音訊，重啟或續接後保留 | **PARTIAL**（JSON／IPC 契約與 UI 狀態驗證 PASS；實體安裝 Open Headunit 端對端生效 `NOT TESTED`） | `OpenHeadunitSettingsContractTest` (3/3) + API 29 設定頁實拍 | 21 項安全白名單鍵與真實上游編碼字串（`"Auto"`/`"H.264"`/`"H.265"`）、`maps-audio-only`、日夜即時同步及未安裝時誠實停用均已驗證；實際寫入已啟用 *Allow external configuration* 之實體 Open Headunit 生效待實機驗收。 |
| **T09** | AA 預設模式接 BLE 目的地自動啟動；無重複模式選擇、不重送導航 | **PARTIAL**（狀態機與冪等單元 PASS；實體 BLE→AA 實測 `NOT TESTED`） | `NavigationCoordinatorTest` (5/5) + `YuaNavAppearanceStoreTest` | 已驗證預設 `AA_SELF_MODE` 收到 BLE 後直接啟動免選模式、`messageId` 冪等去重、新目的地替換確認與舊世代隔離；實機 BLE→Open Headunit 自動啟動待實機驗收。 |
| **T10** | Google Maps 原生模式同樣自動啟動；替換確認、失敗備援、每次詢問選項符合設定 | **PARTIAL**（狀態機與設定單元 PASS；實機 Google Maps 啟動 `NOT TESTED`） | `NavigationCoordinatorTest` (5/5) + `HeadunitSettingsActivity` | 完整實作 `GOOGLE_MAPS_NATIVE`、`ASK_EACH_TIME`、替換確認與選用 `fallbackToNativeMapsOnAaFailure`（預設關閉，不靜默切換）；實機驗證待補。 |
| **T11** | AA 真實抵達事件、自動返回、下一筆分享正常；取消、STOP、斷線、偏航、途經點不誤判 | **PARTIAL**（完整邊界單元 PASS；實車真實抵達 `NOT TESTED`） | `NavigationCoordinatorTest` (5/5) | 單元嚴格驗證真正終點（`EVENT_DESTINATION <= 50m` + 終點確認）觸發 3 秒倒數並返回，而單純 STOP、斷線、偏航、途經點、過期舊會話皆絕不誤判；真實道路抵達待實車（乘客／停車）驗收。 |
| **T12** | 原版 Maps 真實抵達判斷、自動返回與 Android 背景限制驗證；無可靠事件或權限則標記阻塞 | **PARTIAL**（狀態機＋通知解析強化 PASS；Android 17 Tab S9 BAL 實機行為 `NOT TESTED`） | `NavigationCoordinatorTest` + `GoogleMapsNotificationCompanionService` | 誠實揭露 `google.navigation:` Intent 無官方完成回傳；改以使用者授權 `NotificationListenerService` 嚴格過濾導航通知辨識終點抵達，並區分前景直接返回 vs BAL 阻擋時發送合規 `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` 通知（絕不 `force-stop` Maps）；Android 17 實機返回行為待實測。 |
| **T13** | 多解析度、手機橫直向、平板、超寬、insets、不同 density/fontScale、長路名、大字及四語系無裁切 | **PASS**（Robolectric 9 場景 + API 29 7 張無 ANR 實拍；實體 S25 Ultra 挖孔實機複測待確認） | `HeadunitMultiResolutionUiTest` (9/9) + `yuanav_alpha5_aosp` 7 張實拍（`meta_chunks=[]`） | 實證修復手機直向（`411dp` 雙列頂列／單欄垂直堆疊）、手機橫向（`914×411 dp` 短高度緊湊）、`800×480`–`1920×1080` 與 200% 大字長路名（誠實註記 `800×480` + `65/35` + `200%` 下距離折兩行、建議改 `60/40` 或 `150%`）。 |
| **T14** | 懸浮卡如可用實測顯示與可信資料，授權撤銷／逾時／結束安全清除 | **PASS**（API 29 模擬器實測顯示＋即時資料＋安全清除）／**NOT TESTED**（實體 Tab S9 Android 17 複測） | `yuanav_alpha5_aosp` `dumpsys window windows` + 實拍截圖 | 根因修復（`specialUse` FGS + API 30+ `WindowContext` + 內建 Channel 10 + 5s 看門狗）；實測驗證 `Window #2 appop=SYSTEM_ALERT_WINDOW` 實際渲染即時導航資訊，且 STOP/HIDE 後 `OVERLAY_CLEANLY_REMOVED`。 |
| **T15** | 手機離線後車機繼續真實導航；HFP/A2DP/AVRCP、導航語音及音訊焦點共存 | **NOT TESTED**（實體車機／通話環境） | 程式碼確認 YuaNav BLE 零音訊 Profile 介入並實接 Open Headunit `maps-audio-only` | 尚無實體車機與通話設備接入本機，誠實標記 `NOT TESTED`，列入實車驗收清單。 |
| **T16** | API 29 與較新 Android 相容、冷開機、後台、斷線、服務恢復；無 Root、無手機投影 | **PARTIAL**（API 29 實機模擬器與相容架構驗證 PASS；Android 17 Tab S9 與實體 Android 10 車機冷開機 `NOT TESTED`） | API 29 模擬器 + manifest/單元稽核 | 零 Root、零手機投影、零無障礙繞過；誠實提示 AA 16.4+/17.4+ 冷開機後須手動啟用 Headunit Server (`127.0.0.1:5277`)。 |
| **T17** | 真實硬體 30 分鐘導航 FPS / 掉幀 / 延遲 / CPU / PSS / 溫度，模擬器測試另標 | **NOT TESTED**（實體硬體）；**PARTIAL（僅 API 29 模擬器待機基準）** | `yuanav_alpha5_aosp` `dumpsys meminfo com.yuanav.headunit` | API 29 模擬器待機 **`54,737 KB (~53.5 MB) TOTAL PSS`**、**`WebViews: 0`**、`Activities: 1`、`Views: 136`（嚴格聲明：絕不代表實體車機硬體 GPU 30 分鐘 FPS／散熱／延遲）。 |
| **T18** | 公開安全及授權掃描、匿名 GitHub 查詢／下載／校驗／更新；仍 Private 則誠實標記 | **PARTIAL（HOLD PRIVATE）** | 全工作樹 204 檔 / Git 258 文字 blob / 12 支 APK / 7 張 PNG / GitHub 元資料 + `curl` 實測 | **0 筆真實秘密／Token／私鑰／Google 參考私鑰外洩**、`AGPL-3.0-only` 合規；因舊 commit `c239e67`/`5b066fc` 4 行路徑尚待使用者明確 A/B 決策，本版維持 **`PRIVATE`**（實測匿名 API `HTTP 404`），`:updater` 單元 6/6 PASS 待轉 Public 後實機驗收。 |

---

## 3. 最終交付產物與校驗碼（`dist/v0.1.0-alpha.5/`）

| 產物 | 大小 | `applicationId` / 版本 | 正式簽章憑證 SHA-256（沿用 alpha.2–4） | 檔案 SHA-256 | 升級方式 |
| :--- | :---: | :--- | :--- | :--- | :--- |
| `yuanav-headunit-v0.1.0-alpha.5-release.apk` | 13,173,564 B (~12.6 MB) | `com.yuanav.headunit`<br>`versionCode=5` (`0.1.0-alpha.5`) | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `01a025992cf0ec173d1210f97fccff816490185fbe8fffd15e896889868fcffc` | **直接原地覆蓋 `alpha.4` 正式版**（保留既有配對與設定） |
| `yuanav-mobile-v0.1.0-alpha.5-release.apk` | 12,727,134 B (~12.1 MB) | `com.yuanav.mobile`<br>`versionCode=5` (`0.1.0-alpha.5`) | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `13dd859ea15bdd78fb2ab1953ff5577ff4696b17d7c9ceb3727d27fdddf6cb` | **直接原地覆蓋 `alpha.4` 正式版**（保留既有配對與設定） |
| `SHA256SUMS.txt` | 216 B | — | — | 內含雙端 Release APK SHA-256 | 供手動核對與 `:updater` 驗證 |
