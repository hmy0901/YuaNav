# YuaNav 測試與驗收矩陣報告（`v0.1.0-alpha.3`）

> **測試日期**：2026-12-27
> **測試環境**：Debian GNU/Linux 13、Temurin JDK 17.0.21.1、Gradle 9.3.1、AGP 9.1.1、Android SDK 37 / 29、Robolectric 4.14.1 (API 29)、Android 10 (API 29) AOSP 模擬器（QEMU TCG + SwiftShader，`com.android.webview 74.0.3729.185`，無 GMS／無原版 Google Maps）。
> **誠實原則**：嚴格區分「Host JVM / Robolectric 自動化測試」、「Android 10 TCG 模擬器實測」、「使用者 S25 Ultra + Tab S9 實機結果」與「實體 Android 10 車機待測項」。絕不將未測項目改為通過，絕不將模擬器或純 CPU 數據冒充實體車機 GPU FPS。

---

## 1. 全 14 模組自動化測試總覽

執行指令：
```bash
JAVA_HOME=/data/tools/jdk17 ANDROID_HOME=/data/tools/android-sdk \
  ./gradlew test :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```
執行結果：**46 / 46 通過（0 失敗、0 錯誤，橫跨 15 個測試套件）**；雙端 `lintVitalRelease` 通過；雙端沿用原 Release Keystore 建置成功。

| 測試套件 | 模組 | 測試數 | 結果 | 驗證重點 |
| :--- | :--- | :---: | :---: | :--- |
| `ProtocolAndReliabilityTest` | `core-protocol` | 5 | PASS | Wire v1/v2 編解碼、CRC-32C、ECDH/HKDF/SAS、AEAD AAD、20-byte 分片重組、ACK/重試/去重/防重放 |
| `PermanentPairingAndReconnectTest` | `core-protocol` | 3 | PASS | 首次一次 SAS + 原子 `PAIR_COMMIT/ACK`、RPA MAC 輪換下連續 10 次靜默重連 0 SAS、Fail-Closed 攻擊防禦、有界待傳佇列 |
| `BlePermissionMatrixTest` | `transport-ble` | 1 | PASS | API 29 與 API 37 BLE 權限矩陣 |
| `BleRadioRecoveryTest` | `transport-ble` | 4 | PASS | **（alpha.3 新增）** 藍牙開關 5 輪循環自動重啟並保留信任免 SAS（每次全新前向保密金鑰）、舊世代延遲回呼（Stale Callback）隔離不污染新連線、HAL 熱身暫時性失敗之有界指數退避復原、缺權限乾淨停於 `PERMISSION_REQUIRED` |
| `LanFallbackIntegrationTest` | `transport-lan` | 1 | PASS | 本機真實 TCP Wire v2 首次配對 + 3 次靜默傳送 + 攻擊者拒收 + API 37 權限 |
| `GoogleMapsLinkResolverTest` | `link-resolver` | 5 | PASS | 短網址展開、`!3d!4d` vs `@lat,lng` 分離、多途經點、SSRF／網域偽造／HTTP 降級防護 |
| `GeoMathAndResilienceTest` | `navigation-core` | 2 | PASS | Haversine／局部投影精度、亂序過期 GPS 忽略 |
| `RouteFilterAndNavigationTest` | `route-filter` | 5 | PASS | 既有拓撲過濾、標籤防碰撞、GPS 遺失／斷網／偏航狀態機、純 CPU 前處理微基準 |
| `BackendAdaptersTest` | `backend-adapter` | 4 | PASS | 官方 Maps Intent、ToS 防護、R3-B 通知輔助繁中／英文解析與 45 秒過期、R1-A 契約映射 |
| `FrameMetricsTrackerTest` | `map-renderer` | 1 | PASS | FPS 與掉幀追蹤 |
| `GoogleMapsWebSecurityPolicyTest` | `navigation-web` | 4 | PASS | **（alpha.3 新增）** 官方 HTTPS 白名單（含台灣區域 `www.google.com.tw/maps*` 與 `consent.google.com`）、攔截 HTTP/`file://`/`content://`/`javascript:`/偽造網域、明確偵測 `intent://`/`google.navigation:` 跳轉、Geolocation 嚴格限官方 origin、官方 `hl=` 語言參數與 `textZoom` 限制 |
| `YuaNavAppearanceStoreTest` | `ui-core` | 1 | PASS | **（alpha.3 新增）** API 29 下獨立語言（含 `localizedContext` 驗證）、深淺主題、UI 字級、車機面板字級、WebView `textZoom`、版面比例持久化與一鍵還原 |
| `GitHubUpdaterAndVerifierTest` | `updater` | 4 | PASS | SemVer 2.0、Stable/Beta、跨主機剝除 Auth、SHA-256／包名／防降級／簽章校驗 |
| `HeadunitMultiResolutionUiTest` | `headunit` | 4 | PASS | **（alpha.3 擴充）** API 29 下驗證 **1024×600（繁中）**、**1280×720（繁中）**、**1280×800 Tab S9（簡中）**、**1920×720（英文）**：預設乾淨待機（零 WebView 實例化）、手動模擬永久紅標、150% 大字與長路名雙行防裁切、可調 65/35 → 60/40 分割比例 |
| `MobileShareIntentTest` | `mobile` | 2 | PASS | **（alpha.3 擴充）** API 29 下原樣保留 Google Maps 分享文字與短網址、獨立語言／主題／字體持久化不丟失待傳佇列 |

---

## 2. 完整驗收矩陣（T01–T16）

| ID | 驗收項目 | 狀態 | 測試環境 | 結果摘要與具體證據 |
| :---: | :--- | :---: | :--- | :--- |
| **T01** | 回歸 alpha.2 全數 35/35 測試、雙端 build 與 `lintVital` | **PASS** | Host JVM + Robolectric API 29 | 實際通過 **46 / 46**（35 項既有全過 + 11 項新增），雙端 Release `lintVital` 與 APK 建置全過。 |
| **T02** | 藍牙關閉再開啟免重配與自動重連（單端 5 次／雙端 3 次） | **PARTIAL** | Host JVM 故障注入通過（`BleRadioRecoveryTest` 4/4）；**實體 S25 Ultra + Tab S9 5+5+3 輪待實測** | 根因已修復（`BluetoothRadioLifecycleMonitor` + `BleRadioRecoveryController` + Generation Token + `onServiceAdded` 等待）；實機藍牙開關待使用者於 S25 Ultra + Tab S9 驗收。 |
| **T03** | 初次 SAS 後連續 10 次分享免重配、自動傳送、ACK 去重 | **PARTIAL** | Host JVM 10/10 通過（`PermanentPairingAndReconnectTest`）；使用者 alpha.2 已測自動傳送通過，**10 連發待實機測** | 實機 S25 Ultra + Tab S9 連發 10 次列為優先驗收項目。 |
| **T04** | App 重啟、雙端重開機、離線重連、解除配對與未授權 fail-closed | **PARTIAL** | 使用者 alpha.2 實機「App 重啟免配對」已通過；協定與 Fail-Closed 單元通過；**雙端重開機與解除配對實機待測** | 持久化 `AndroidKeystorePeerStore` 未更動格式，與 alpha.2 向下相容。 |
| **T05** | 分享連結、目的地解析、Intent 移交、待傳佇列與 BAL 回歸 | **PASS**（單元／UI）／**PARTIAL**（實機） | Host JVM + Robolectric + Android 10 Emulator | `GoogleMapsLinkResolverTest` (5)、`MobileShareIntentTest` (2)、`ACTION_SEND` 實機模擬器畫面均通過。 |
| **T06** | A1–A5 本地原版 Google Maps 嵌入 PoC（無特權 APK） | **BLOCKED**（A1/A2/A5 單 App 嵌入）／**PARTIAL**（A3 分割畫面與 A4 大字懸浮輔助就緒待實機測） | Android 10 模擬器實測 `LocalMapsEmbeddingProbe` | 實機 `logcat` 證實 A2 `VirtualDisplay` 僅允許自身 Activity（`ownActivityAllowed=true`），跨 UID 外部 Activity 遭拒（`false`）。A3 分割畫面與 A4 大字懸浮輔助卡片已實作並標示正確模式名稱。 |
| **T07** | B1–B5 網頁版 Google Maps WebView 實驗與安全隔離 | **PARTIAL**（安全預覽模組完成）／**BLOCKED**（即時逐向導航與舊版 Android 10 Chromium 74） | Host JVM (4/4) + Android 10 模擬器實測（`com.android.webview 74.0.3729.185`） | 官方與實測確認 WebView 無法提供原生 GPS 語音逐向導航（`dir_action=navigate` 僅預覽或跳外部 App）；且未更新之 Android 10 Chromium 74 載入 `maps.lite` 發生 JS 錯誤並重導 `support.google.com`（遭白名單安全攔截）。 |
| **T08** | 真實導航目的地、GPS 跟隨、步驟更新、語音、偏航與失效處理 | **BLOCKED**（App 內建真實 Google 導航未成立）／**PASS**（原版 Maps 移交 + 通知輔助 45 秒過期清除） | 2026-12-27 研究 + 單元測試 | 不虛報 App 內建真實導航；真實導航由原版 Google Maps（分割畫面／大字懸浮輔助／跳轉備援）執行。 |
| **T09** | Google 地圖標籤與導航文字放大對照、YuaNav 面板字級 | **PASS**（YuaNav 面板 100/125/150% 實測通過）／**BLOCKED**（Google 圖面 WebGL/原版 App 路名獨立放大） | Android 10 模擬器截圖對照（125% vs 150%） | 已於 Android 10 截圖驗證 150% 特大字與長路名不裁切；誠實記錄並於 UI 註明 WebView `textZoom` 僅影響 HTML UI，不影響 WebGL 道路標籤。 |
| **T10** | 手機端原生 Material 3 UI 全面重製與截圖 | **PASS** | Android 10 模擬器實拍截圖 | 已交付 `before_alpha2_mobile_home.png` vs `after_alpha3_mobile_home.png` / `after_alpha3_mobile_share.png` / `after_alpha3_mobile_settings.png`，視覺層級與留白大幅提升。 |
| **T11** | 車機端原生 Material 3 UI 全面重製、乾淨待命與多解析度 | **PASS** | Robolectric 4 解析度 + Android 10 模擬器實拍 | 已驗證 1024×600 / 1280×720 / 1280×800 / 1920×720，交付英／繁中、淺／深色夜間模式、150% 大字、待命／輔助／模擬／設定全套真實截圖。 |
| **T12** | 兩端獨立四語系、主題、字級與版面持久化（不破壞配對／導航） | **PASS** | Robolectric + Android 10 模擬器實測 | 於英文系統 Android 10 模擬器實測車機端獨立切換至「繁體中文（台灣）」與夜間深色模式 + 150% 字體，經 `am force-stop` 強關重開後完整保留。 |
| **T13** | alpha.2 正式簽章原地升級 alpha.3（保留資料與配對） | **PASS** | `apksigner verify` + Android 10 模擬器實測 `pm install -r` | 雙端均採同把 Release 憑證 `E6:D5:86:...`，於 Android 10 實測 `alpha.2 (v2) → alpha.3 (v3)` 直接 `pm install -r` **Success** 無須卸載。 |
| **T14** | Private GitHub updater 未回歸、簽章與錯包拒絕、無 PAT 備援 | **PASS**（單元整合）／**PARTIAL**（實機連 GitHub 待測） | `GitHubUpdaterAndVerifierTest` (4/4) | 已完整整合進新版手機／車機設定畫面，行駛／導航進行中自動封鎖更新提示。 |
| **T15** | 手機關螢幕、BLE 斷線、通話與媒體共存；實體車機待驗收 | **NOT TESTED**（實機） | 程式碼確認零 HFP/A2DP/AVRCP 介入 | 列入 S25 Ultra + Tab S9 與實體 Android 10 車機專項清單。 |
| **T16** | API 29 記憶體實測與 30 分鐘實體車機 GPU FPS／電耗／熱穩定 | **PARTIAL**（API 29 PSS 已量測）／**NOT TESTED**（實體車機 GPU FPS） | Android 10 TCG 模擬器 `dumpsys meminfo` | API 29 待機 **50.2 MB PSS (`WebViews: 0`)**；開啟 WebView **103.9 MB PSS (`WebViews: 1`)**；純 CPU 過濾基準 `0.253 ms/frame`。以上**均不代表實體車機 GPU 真實 FPS**，真車機 30 分鐘實測保留待測。 |

---

## 3. 最終交付產物與校驗碼（`dist/v0.1.0-alpha.3/`）

| 產物 | 大小 | `applicationId` / 版本 | 簽章憑證 SHA-256（與 alpha.2 相同） | 檔案 SHA-256 | 升級方式 |
| :--- | :---: | :--- | :--- | :--- | :--- |
| `yuanav-headunit-v0.1.0-alpha.3-release.apk` | 13 MB | `com.yuanav.headunit`<br>`versionCode=3` (`0.1.0-alpha.3`) | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `0c0beb25939688437aa88abb341be9e368f351275894e004387327d4ceb8926f` | **直接原地覆蓋 `alpha.2` 正式版**（保留既有配對與設定，無須解除安裝） |
| `yuanav-mobile-v0.1.0-alpha.3-release.apk` | 13 MB | `com.yuanav.mobile`<br>`versionCode=3` (`0.1.0-alpha.3`) | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `5ffc02f9e0e10d192a9f33e91bfe9ca2aca22b7991782230a7c482cf1c3f0e63` | **直接原地覆蓋 `alpha.2` 正式版**（保留既有配對與設定，無須解除安裝） |
| `SHA256SUMS.txt` | 216 B | — | — | 內含雙端 Release APK SHA-256 | 供手動核對與 `:updater` 驗證 |
