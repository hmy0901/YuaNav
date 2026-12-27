# YuaNav 測試與驗收矩陣報告（`v0.1.0-alpha.4`）

> **測試日期**：2026-12-27
> **測試環境**：Debian GNU/Linux 13、Temurin JDK 17.0.21.1、Gradle 9.3.1、AGP 9.1.1、Android SDK 37 / 29、Robolectric 4.14.1 (API 29)、Android 10 (API 29) Google APIs x86_64 模擬器（`Maps 10.16.7` + `AA 4.3.591848`）與 Android 10 (API 29) AOSP x86_64 模擬器（QEMU TCG + SwiftShader，`com.android.webview 74.0.3729.185`）。
> **誠實原則**：嚴格區分「Host JVM / Robolectric 自動化測試」、「Android 10 API 29 模擬器實測」、「使用者既有 S25 Ultra + Tab S9 實機回報」與「實體裝置未接入本機之待驗收項（`NOT TESTED`）」。絕不以未測充通過、不以模擬或純 CPU 數據充硬體 GPU FPS、不以普通 Google Maps 或本機 Self-Mode 冒充免 AA 獨立車用 UI。

---

## 1. 全 14 模組自動化測試總覽

執行指令：
```bash
JAVA_HOME=/data/tools/jdk17 ANDROID_HOME=/data/tools/android-sdk \
  ./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease \
  :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```
執行結果：**52 / 52 通過（0 失敗、0 錯誤、0 略過，橫跨 16 個測試套件）**；雙端 `lintVitalRelease` 通過；雙端沿用正式 Release Keystore 簽章建置通過。

| 測試套件 | 模組 | 測試數 | 結果 | 驗證重點 |
| :--- | :--- | :---: | :---: | :--- |
| `ProtocolAndReliabilityTest` | `core-protocol` | 5 | PASS | Wire v1/v2 編解碼、CRC-32C、ECDH/HKDF/SAS、AEAD AAD、20-byte 分片重組、ACK/重試/去重/防重放 |
| `PermanentPairingAndReconnectTest` | `core-protocol` | 3 | PASS | 首次 SAS + 原子 `PAIR_COMMIT/ACK`、RPA MAC 輪換下連續 10 次靜默重連 0 SAS、Fail-Closed 攻擊防禦、有界待傳佇列 |
| `BlePermissionMatrixTest` | `transport-ble` | 1 | PASS | API 29 與 API 37 BLE 權限矩陣 |
| `BleRadioRecoveryTest` | `transport-ble` | 4 | PASS | 藍牙開關 5 輪自動重啟保留信任免 SAS、Stale Callback 隔離、HAL 熱身有界退避復原、缺權限停於 `PERMISSION_REQUIRED` |
| `LanFallbackIntegrationTest` | `transport-lan` | 1 | PASS | 本機真實 TCP Wire v2 首次配對 + 3 次靜默傳送 + 攻擊者拒收 + API 37 權限 |
| `GoogleMapsLinkResolverTest` | `link-resolver` | 5 | PASS | 短網址展開、`!3d!4d` vs `@lat,lng` 分離、多途經點、SSRF／網域偽造／HTTP 降級防護 |
| `GeoMathAndResilienceTest` | `navigation-core` | 2 | PASS | Haversine／局部投影精度、亂序過期 GPS 忽略 |
| `RouteFilterAndNavigationTest` | `route-filter` | 5 | PASS | 既有拓撲過濾、標籤防碰撞、GPS 遺失／斷網／偏航狀態機、純 CPU 前處理微基準 |
| `BackendAdaptersTest` | `backend-adapter` | 4 | PASS | 官方 Maps Intent、ToS 防護、通知輔助解析與 45 秒過期、Navigation SDK 契約映射 |
| `HeadunitBridgeAndEnvironmentTest` | `backend-adapter` | 3 | PASS | **（alpha.4 新增）** API 29 四層環境能力分級（無 GMS／無 AA／AA 16.4+ 與 17.4+ `127.0.0.1:5277` 路徑／Chromium <100 警告／HW MediaCodec）、Open Headunit Channel 10 結構化導航欄位解析（含目前道路與 ETA、缺漏 `followingTurn` 絕不偽造）、STOP 與 30 秒過期自動清除 |
| `FrameMetricsTrackerTest` | `map-renderer` | 1 | PASS | FPS 與掉幀追蹤 |
| `GoogleMapsWebSecurityPolicyTest` | `navigation-web` | 4 | PASS | 官方 HTTPS 白名單、攔截非安全協議／偽造網域、外部跳轉偵測、Geolocation 限制 |
| `YuaNavAppearanceStoreTest` | `ui-core` | 1 | PASS | API 29 獨立四語系、深淺主題、UI/面板字級、WebView `textZoom`、版面比例持久化與還原 |
| `GitHubUpdaterAndVerifierTest` | `updater` | 6 | PASS | **（alpha.4 擴充）** 匿名公開 GitHub API 查詢（零 `Authorization` 標頭）、`ALPHA`/`BETA`/`STABLE` 明確選頻（不依賴 `/releases/latest`）、公開 `browser_download_url` 下載、單次 5xx 重試與離線／限流回報、跨主機零 Auth 外洩、SHA-256／套件／防降級／簽章校驗與舊 PAT 安全本機清除 |
| `HeadunitMultiResolutionUiTest` | `headunit` | 5 | PASS | **（alpha.4 擴充）** API 29 下 **1024×600（繁中）**、**1280×720（繁中）**、**1280×800 Tab S9（簡中）**、**1920×720（英文）** 新版橫向座艙待機／環境矩陣／150% 大字與長路名無裁切，以及 **Route D 即時 AA Channel 10 廣播更新與 STOP 清除回等待卡** |
| `MobileShareIntentTest` | `mobile` | 2 | PASS | API 29 下原樣保留 Google Maps 分享文字與短網址、獨立語言／主題／字體持久化與手機端 UI 回歸 |

---

## 2. 完整驗收矩陣（T01–T16，對應任務規格第 10 節）

| ID | 驗收項目 | 狀態 | 設備與版本環境 | 結果摘要與實測證據 |
| :---: | :--- | :---: | :--- | :--- |
| **T01** | 原 alpha.3 46 項回歸 + 新增單元/整合測試、雙端 `lintVitalRelease` | **PASS** | Host JVM + Robolectric API 29 (`JDK 17`, `AGP 9.1.1`) | **52 / 52 PASS**（46 項既有全過 + 6 項新增，16 套件 0 失敗），`:headunit:lintVitalRelease` 與 `:mobile:lintVitalRelease` 均 PASS。 |
| **T02** | 正式簽章一致、`alpha.3 → alpha.4` 原地升級、配對及設定保留 | **PASS** | `apksigner verify` + Android 10 (API 29) AOSP 模擬器 (`yuanav_api29_aosp`) | 雙端 V2 憑證 SHA-256 皆為 `E6:D5:86:...`（與 alpha.2/3 完全一致）；實機模擬器先裝 `alpha.3 (v3)` 建立 `identity_id` 與偏好檔後以 `adb install -r` 覆蓋 `alpha.4 (v4)`，雙端回傳 `Success`，`versionCode` 升至 `4` 且 `yuanav_device_identity_v2.xml` 與 `yuanav_appearance_prefs_v1.xml` 100% 保留。 |
| **T03** | 藍牙開關（單端 5 次／雙端 3 次）、10 次分享 exactly-once、重啟免重配、解除配對 fail-closed、佇列 TTL/ACK | **PARTIAL**（單元通過）／**NOT TESTED**（alpha.4 實機回歸） | Host JVM (`BleRadioRecoveryTest` 4/4, `PermanentPairingAndReconnectTest` 3/3)；S25 Ultra + Tab S9 未接本機 ADB | 協定與復原狀態機全過；使用者 alpha.3 已驗證 S25 Ultra + Tab S9 單/雙端藍牙開關與免重配通過，alpha.4 實機快速回歸列入短版驗收清單。 |
| **T04** | 真正 Google Maps AA 車用介面獨立啟動（無完整發送/接收端及 Server） | **BLOCKED** | Android 10 (API 29) Google APIs 模擬器 (`Maps 10.16.7`, `AA 4.3.591848`) | 實證 Maps 無公開獨立車用 Activity，實際車用投影位於專有 `GmmCarProjectionService`（`am startservice` 無視窗並逾時閒置回收）；Vanagon `CATEGORY_NAVIGATION` 與 `UiModeManager` 均不觸發 AA 介面。必要依賴已詳記於 `01-aa-ui-dependencies.md`。 |
| **T05** | 最小合法 `androidx.car.app` Host / Surface 啟動真正 Google Maps | **BLOCKED** | Android 10 (API 29) Google APIs 模擬器 + 官方文件 | `cmd package query-services -a androidx.car.app.CarAppService` 回傳 `No services found`，整份 `Maps.apk` manifest `CarAppService=False`；Google Maps 不使用公開 Car App Library，無法以最小 Host 啟動（絕不以自有 sample 冒充 Maps 成功）。 |
| **T06** | 本地 Self-Mode 備案（Route D）與必要通道、無手機投影 | **PARTIAL** | Open Headunit (`dedd4b1eda79`, `AGPL-3.0`) 未修改建置 PASS + 源碼核實 + YuaNav 橋接單元/UI 通過；**實體 Tab S9 / 車機實跑 AA 串流待實機測** | 確認無須手機投影且可透過 Open Headunit 停用 `ID_BTH`/`ID_AUD`/`ID_AU1` 保留車機原生藍牙／音樂；但 YuaNav 不內嵌 Google Reference 私鑰（路線 C `BLOCKED`），改採 Route D 公開 Intent 外部橋接並誠實標示為「本機 AA Self-Mode 備案」。 |
| **T07** | API 29 無 GMS/AA、有 GMS 無 AA、有 GMS/AA，以及 Android 17 相容矩陣 | **PARTIAL**（API 29 三態與單元策略完成；Android 17 Tab S9 與實體車機待實測） | `yuanav_api29_aosp`、`yuanav_api29_gms`、`HeadunitBridgeAndEnvironmentTest` (3/3) | 完整四層偵測與降級策略已實作並驗證（詳見 `03-device-compatibility.md`）；Android 17 Tab S9 與實體 Android 10 車機實機狀態列入驗收清單。 |
| **T08** | BLE 目的地傳入、GPS、轉彎、偏航、ETA、語音、抵達、取消、手機離線 | **PARTIAL**（單元 + 模擬器鏈路驗證）／**NOT TESTED**（實車道路實測） | Host JVM + Robolectric + API 29 模擬器 | 連結解析、確認對話框、Route D / F1 導航啟動與手機離線架構均已完成驗證；真實 GPS 行駛、偏航重算、語音與抵達須由乘客或安全停車於實機道路驗收。 |
| **T09** | 真實結構化導航欄位、更新頻率、過期清除；缺失不捏造 | **PASS**（單元 + API 29 模擬器即時廣播實測）／**NOT TESTED**（實體 Open Headunit 實車串流） | `HeadunitBridgeAndEnvironmentTest` + `HeadunitMultiResolutionUiTest` + `yuanav_api29_aosp` | 驗證 Open Headunit `NAVIGATION_UPDATE`（源自 AA Channel 10 `ID_NAV`）：正確顯示下一轉向、距離、目標道路、**目前道路**、目的地、圓環出口、剩餘距離／時間與 **ETA**；未暴露之 `followingTurn` 與 `laneGuidance` 嚴格為 `null`（絕不捏造）；STOP 與 30 秒逾時立即清除回平靜等待卡。 |
| **T10** | 解析度 / DPI / 地圖路名 / 導航提示 / 原生面板放大及觸控 | **PARTIAL**（YuaNav 原生面板 100/125/150% 與觸控 PASS；AA 投影內 DPI 影響待實體機對照） | Robolectric + API 29 模擬器實拍截圖 | 明確區分三者：(1) YuaNav 原生導航面板實測 100/125/150% 大字與 1024×600/1280×720 長繁中路名零裁切；(2) AA 投影內部地圖標籤與導航提示受 Open Headunit AAP `density` (DPI) 與解析度控制（須於實機驗證，不改全系統 DPI、不裁切 Google 署名）；(3) 原版普通 Maps App 路名不可由第三方單獨放大。 |
| **T11** | 車機 UI 多解析度、150%、四語系、深淺色、手機 UI 回歸 | **PASS**（Robolectric 4 解析度 + API 29 實拍 7 張去敏截圖；Tab S9 實機目視待確認） | Robolectric (`1024×600`, `1280×720`, `1280×800`, `1920×720`) + `yuanav_api29_aosp` 實拍 | 交付 7 張去敏實拍截圖（見 `docs/research/alpha.4/screenshots/`，全數驗證 `meta_chunks=[]`）：新版低眩光深色座艙待機、淺色英文待機、Route D 等待卡、即時 AA Channel 10 150% 大字（1280×720 與 1024×600 長繁中路名零裁切）、車機設定與手機 alpha.4 回歸首頁。 |
| **T12** | 車機冷開機／熄火、服務死亡、斷線、網路恢復、無外部電腦可行性 | **PARTIAL**（架構實證與服務恢復設計完成；實體車機冷開機待測） | 源碼與 manifest 實證 + 單元測試 | 誠實揭露限制：因 AA `DeveloperHeadUnitNetworkService` 為 `exported=false`，Android 10 (AA 16.4+) 與 AA 17.4+ 冷開機後須使用者手動重啟 Headunit Server (`127.0.0.1:5277`)；BLE 永久配對與 Route F1 分割／跳轉可完全無電腦恢復。嚴格僅用 `127.0.0.1` loopback，不暴露至 LAN。 |
| **T13** | HFP / A2DP / AVRCP / 音訊焦點共存、實體車機 MCU | **NOT TESTED**（實機） | 程式碼確認 YuaNav BLE 零音訊 Profile 介入；Open Headunit 源碼確認可停用 `ID_BTH`/`ID_AUD`/`ID_AU1` | 未連接實體車機與通話設備，嚴格標記 `NOT TESTED`，列入實車驗收清單。 |
| **T14** | 真實硬體 30 分鐘導航 FPS / 掉幀 / CPU / PSS / 溫度 / 延遲 | **NOT TESTED**（實體硬體）；**PARTIAL**（僅 API 29 模擬器待機 PSS 量測） | `yuanav_api29_aosp` `dumpsys meminfo` | API 29 模擬器待機 **`51,218 KB (~50.0 MB) TOTAL PSS`**、**`WebViews: 0`**、`Activities: 1`；純 CPU 過濾微基準 `0.253 ms/frame`。**嚴格聲明：此數據絕不代表實體車機硬體 GPU FPS／散熱／延遲**，30 分鐘實車測試保留 `NOT TESTED`。 |
| **T15** | 公開前完整安全／授權掃描、公開狀態與匿名存取驗證 | **PARTIAL（HOLD PRIVATE）** | 全 refs/227+ blobs/tags/Release/10 支 APK/PNG 掃描 + `gh` 倉庫查核 | **0 筆秘密／金鑰／Token 外洩**、`AGPL-3.0-only` 合規、`HEAD` 已全數去敏；惟舊 commit `c239e67`/`5b066fc` 留存 4 處本機家目錄路徑文字，依 Section 8 禁止未授權改寫歷史與公開不可逆原則，**暫維持 `PRIVATE`**，待使用者拍板選項 A 或 B 後執行轉公開與匿名存取實測。 |
| **T16** | 匿名更新檢查、prerelease、下載、hash/簽章驗證、錯誤資產拒絕、原地安裝 | **PASS**（6/6 單元與 Robolectric 整合測試）／**PARTIAL**（倉庫轉 Public 後線上實機端對端待測） | `GitHubUpdaterAndVerifierTest` (6/6) + `apksigner` | 已實測驗證匿名請求零 Auth 標頭、`ALPHA`/`BETA`/`STABLE` 選頻（含 prerelease）、公開資產下載、單次重試、跨網域零 Auth 外洩、SHA-256／包名／防降級／簽章拒絕與舊 PAT 清除；待 `hmy0901/YuaNav` 轉 Public 後執行實機線上點擊驗證。 |

---

## 3. 最終交付產物與校驗碼（`dist/v0.1.0-alpha.4/`）

| 產物 | 大小 | `applicationId` / 版本 | 正式簽章憑證 SHA-256（沿用 alpha.2/3） | 檔案 SHA-256 | 升級方式 |
| :--- | :---: | :--- | :--- | :--- | :--- |
| `yuanav-headunit-v0.1.0-alpha.4-release.apk` | 13 MB | `com.yuanav.headunit`<br>`versionCode=4` (`0.1.0-alpha.4`) | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `dd688f15fe166a1187939fbe9f1b81d6f63ed8e5894730a13edeeedfab81c845` | **直接原地覆蓋 `alpha.3` 正式版**（保留既有配對與設定） |
| `yuanav-mobile-v0.1.0-alpha.4-release.apk` | 13 MB | `com.yuanav.mobile`<br>`versionCode=4` (`0.1.0-alpha.4`) | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `9c8a2e38917b3f6ef9dac3e796ac00907f5096874cdbb5975743baaaf2b02443` | **直接原地覆蓋 `alpha.3` 正式版**（保留既有配對與設定） |
| `SHA256SUMS.txt` | 216 B | — | — | 內含雙端 Release APK SHA-256 | 供手動核對與 `:updater` 驗證 |
