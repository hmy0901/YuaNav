# YuaNav 測試與效能實測報告（`v0.1.0-alpha.1`）

> **測試日期**：2026-12-26
> **測試環境**：Debian GNU/Linux 13 (trixie)、Temurin JDK 17.0.21.1、Gradle 9.3.1、AGP 9.1.1、Android SDK Platform 37 (Android 17) & Platform 29 (Android 10)、Android Emulator 37.3.10（無 `/dev/kvm` 存取權，採 QEMU TCG 軟體模擬 + SwiftShader 軟體 GPU）。
> **誠實原則**：僅紀錄實際執行與量測之數據；凡受限於軟體模擬或缺少實體硬體而無法驗證的項目，皆明確標示為「待實機驗證（Pending Real Hardware Verification）」。

---

## 1. 自動化單元、整合與多解析度 UI 測試總覽

執行指令：`./gradlew test :headunit:assembleDebug :mobile:assembleDebug --no-daemon`
結果：**27 / 27 通過（0 失敗、0 錯誤）**

| 測試套件 | 模組 | 測試數 | 結果 | 驗證重點 |
| :--- | :--- | :---: | :---: | :--- |
| `ProtocolAndReliabilityTest` | `core-protocol` | 5 | PASS | WireEnvelope 編解碼與 CRC-32C 毀損偵測、版本拒收、ECDH P-256 + HKDF-SHA256 雙端金鑰與 6 位數 SAS 一致性、MITM 竄改導致 SAS 不符、AES-256-GCM AAD 竄改拒收、20-byte 最小 BLE ATT MTU 分片與亂序/重複重組、逾時清理、丟包自動重試 ACK、LRU 訊息去重、防重放計數器與過期時間戳記拒收 |
| `GoogleMapsLinkResolverTest` | `link-resolver` | 5 | PASS | `maps.app.goo.gl` 短網址重導展開、精準 `!3d!4d` 座標與 `@lat,lng,z` 視角中心嚴格分離、通用 `/maps/dir/?api=1` 路線與途經點（含未編碼 `|`）解析、僅含視角中心連結拒絕猜測座標並要求確認、SSRF（`127.0.0.1` / `192.168.1.1` / `localhost`）、網域偽造（`maps.google.com.evil.example`）、HTTP 降級、重導迴圈（>5 次）、超長輸入阻擋、斷網回退安全確認 |
| `RouteFilterAndNavigationTest` | `route-filter` | 5 | PASS | 台北高架/平面拓撲過濾（市民大道高架橋 `zLevel=+1`、交流道匝道 1-hop 顯示、高架下方新生南路平面 `zLevel=0` 不誤判為相鄰且隱藏路名、相隔 2–3 條街路名預設隱藏並保留輪廓、沿途商家顯示與非沿途商家隱藏）、不完整拓撲自動進入 `DEGRADED_CORRIDOR_ONLY`、2D 優先級標籤碰撞求解與重複路名去重、GPS 逾時遺失降級、斷網續航、偏航偵測重規劃、下下個轉彎距離基準（`FROM_NEXT_TURN`）、1,000 影格管線效能基準測試 |
| `GeoMathAndResilienceTest` | `navigation-core` | 2 | PASS | Haversine 與局部公尺投影精度（台北車站至台北 101 約 5.03 km）、亂序過期 GPS 時間戳記安全忽略 |
| `BackendAdaptersTest` | `backend-adapter` | 3 | PASS | 官方 `google.navigation:` 與多途經點 Maps URLs 產生、無 API Key 或無合規 Google 地圖宿主時依 ToS §3.2.3 阻擋 Routes API、標準 Encoded Polyline 解碼、通知輔助解析不捏造缺漏欄位（`currentRoadName=null`、`followingTurn=null`） |
| `FrameMetricsTrackerTest` | `map-renderer` | 1 | PASS | FPS 滑動視窗計算、平均與峰值繪製耗時、掉幀（>33.3ms）統計 |
| `BlePermissionMatrixTest` | `transport-ble` | 1 | PASS | Android 10 (API 29) 與 Android 17 (API 37) BLE Central / Peripheral 權限矩陣精確對應 |
| `LanFallbackIntegrationTest` | `transport-lan` | 1 | PASS | 真實本機 TCP Loopback 端對端整合：ECDH P-256 配對（驗證雙端 SAS 一致）+ AES-256-GCM 加密原樣 `ShareLinkPayload` 傳輸 + 加密 ACK 確認 + Android 17 `ACCESS_LOCAL_NETWORK` 權限檢核 |
| `HeadunitMultiResolutionUiTest` | `headunit` (Robolectric API 29) | 3 | PASS | Android 10 (API 29) 下驗證 **1024×600（繁中 `zh-rTW`）**、**1280×720（繁中 `zh-rTW`）**、**1920×720 超寬螢幕（英文 `en`）**：零 WebView、預設 65/35 分割與比例切換、永久「模擬導航 / SIMULATED NAVIGATION」標示、右側四段嚴格排序（目前道路 -> 下一個轉彎 -> 下下個轉彎 -> 剩餘時間/距離/ETA）、實繪 `YuaNavMapView` Canvas 影格計數 |
| `MobileShareIntentTest` | `mobile` (Robolectric API 29) | 1 | PASS | Android 10 (API 29) 接收 `Intent.ACTION_SEND` (`text/plain`) 原樣保留繁中地點文字與原始 `maps.app.goo.gl` URL、未改寫連結 |

---

## 2. Android 10 (API 29) 模擬器實測與發現修復

### 2.1 測試環境與發現的實務缺陷（已修復）
在啟動真實 Android 10 (`x86_64`, API 29) 模擬器安裝並執行兩支 APK 時，實測抓出並修復了以下三個僅在慢速/真實 Android 10 系統下浮現的問題：
1. **Android 10 `startForegroundService()` 5 秒逾時競態（`RemoteServiceException`）**：低效能冷啟動期間主執行緒忙碌導致服務啟動延遲。已改於 `HeadunitLinkReceiverService` 的 `onCreate()` 與 `onStartCommand()` 雙重呼叫 `ensureForegroundNotification()`，且於前景 Activity 啟動改採 `startService()` 平滑升級。
2. **每影格重設 `TextView.setTextSize()` 觸發全佈局重算與未快取過濾**：已改為字體與文字差量更新（diffing），並於 `YuaNavMapView` 依路段切換快取 `RouteAwareMapFilter` 結果。
3. **背景未停止模擬迴圈與主執行緒計算過重**：已將路線進度計算移至 `Dispatchers.Default`，並於 `onStop()` 自動停止背景刷新、每循環保底讓出主執行緒，避免低階車機發生 ANR 並降低背景電耗。

### 2.2 Android 10 (API 29) 實測數據紀錄
- **APK 資訊驗證（`aapt2 dump badging`）**：
  - `com.yuanav.headunit`：`minSdkVersion=29`, `targetSdkVersion=37`, `compileSdkVersion=37`, 無原生 `.so` 檔（全 ABI 通用）
  - `com.yuanav.mobile`：`minSdkVersion=29`, `targetSdkVersion=37`, `compileSdkVersion=37`, `BLUETOOTH_SCAN neverForLocation`, `ACCESS_LOCAL_NETWORK`, 無原生 `.so` 檔（全 ABI 通用）
- **記憶體與視圖階層（Android 10 `dumpsys meminfo com.yuanav.headunit`）**：
  - **TOTAL PSS**：`53,391 KB`（約 **52.1 MB**）
  - **Native Heap**：`17,015 KB`（約 16.6 MB）
  - **Dalvik Heap**：`3,771 KB`（約 3.7 MB）
  - **Views**：`60`、`ViewRootImpl`：`1`、**`WebViews: 0`**（由作業系統證實零 WebView）
- **純 CPU 渲染前管線基準（Host JVM，1,000 影格）**：
  - `RouteAwareMapFilter` + `LabelCollisionSolver` 連續 1,000 影格耗時 **`253.07 ms`**（平均 **`0.2531 ms/frame`**，僅佔 30 FPS 預算 `33.3 ms` 的 0.76%）。
- **網路中斷與手機 `ACTION_SEND` 實測**：
  - 關閉模擬器 Wi-Fi 與行動數據後，`com.yuanav.headunit` 程序維持存活（`HEADUNIT_ALIVE_OFFLINE=YES`），零崩潰。
  - 透過 `adb shell am start -a android.intent.action.SEND -t text/plain` 啟動 `com.yuanav.mobile`，程序正常啟動且無 Fatal Exception。
- **GPU FPS / 掉幀 / 電耗實測限制（誠實說明）**：
  - 本開發主機 `/dev/kvm` 僅授權 `root:kvm`（當前使用者無權存取），故 Android 10 模擬器係以 QEMU TCG 純軟體模擬 CPU 搭配 SwiftShader 軟體 GPU 運行（連系統自帶 `com.android.systemui` 皆因軟體模擬緩慢而出現 ANR）。因此模擬器中 `gfxinfo` 影格耗時（>4,000 ms）與虛擬電池數據**無法代表實體車機硬體 GPU 的真實 15–30 FPS 與電耗表現**，特此誠實列為待實機量測項目，絕不虛報達標。

---

## 3. 待實機驗證項目清單（Pending Real Hardware Verification）

以下項目受限於無實體 Android 10 車機與 Android 17 手機硬體配對環境，明確標示為**尚未於實體硬體通過**（驗收步驟詳見 [docs/BUILD_AND_ACCEPTANCE.md](BUILD_AND_ACCEPTANCE.md)）：
1. 實體 Android 10 車機 MCU 的 BLE Peripheral 廣播支援度與實際 MTU 協商。
2. 實體手機與車機藍牙通話（HFP）、媒體播放（A2DP）與控制（AVRCP）同步運作下之 BLE GATT 零干擾共存測試。
3. 實體車機硬體 GPU 上連續導航 30 分鐘之真實 FPS、掉幀率、CPU/RAM 曲線與發熱/電耗實測。
4. 實體 Android 17 (API 37) 手機之 `ACCESS_LOCAL_NETWORK` 權限對話框與 Google Maps App 原生分享選單實機聯調。

---

## 4. 最終交付 APK 與 SHA-256 校驗碼

| 交付產物 | 路徑 | 大小 | 簽章類型 | SHA-256 |
| :--- | :--- | :---: | :--- | :--- |
| 車機端 APK | `headunit/build/outputs/apk/debug/headunit-debug.apk` | 15 MB | 開發簽章（Debug Signing，不可直接升級未來正式版） | `7f3050ce9a3a128933fa684a1a5cea28b9e5e6639c974ad0d972b75e36b944ec` |
| 手機端 APK | `mobile/build/outputs/apk/debug/mobile-debug.apk` | 15 MB | 開發簽章（Debug Signing，不可直接升級未來正式版） | `15019890e9c2fc733cf380f26de7e6847dacb76c488fa40ea96ffbab1dcadbfa` |
