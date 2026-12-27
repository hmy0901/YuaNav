# YuaNav `v0.1.0-alpha.4` — P0 研究報告 01：Google Maps 車用介面（Android Auto UI）實際依賴與元件實證

- **研究日期**：2026-12-27
- **研究基準**：官方 Android Developers / AOSP / Google Maps Platform 文件、官方 Android SDK Android 10 (API 29) Google APIs x86_64 映像實測（`google/sdk_gphone_x86_64/generic_x86_64:10/QSR1.211112.011/13135432:userdebug/dev-keys`），內建：
  - `com.google.android.apps.maps` `10.16.7`（`versionCode=1016701040`）
  - `com.google.android.projection.gearhead` `4.3.591848-release`（`versionCode=43591848`）
  - `com.google.android.gms`（PrebuiltGmsCore）
  - `com.google.android.webview` `74.0.3729.185`（`versionCode=373018568`）
- **誠實與合規原則**：僅檢視公開文件、公開套件資訊（`dumpsys package`、`aapt2 dump xmltree AndroidManifest.xml`）與允許之本機診斷；**不繞過簽章／權限／認證、不偽造受信任 Host、不修改或散布任何 Google 專有 APK**；未知項目明確標記 `UNKNOWN`。

---

## 1. 官方來源清單

| 編號 | 官方來源與主題 | URL | 查閱日期 | 授權 / 備註 |
| :---: | :--- | :--- | :---: | :--- |
| S1 | Android Developers — Build navigation apps for cars (`CarAppService`, `NavigationTemplate`, `SurfaceCallback`) | `https://developer.android.com/training/cars/apps/navigation` | 2026-12-27 | CC-BY-2.5 / Apache-2.0（文件與範本） |
| S2 | Android Developers — Android for Cars App Library (`HostValidator`, `hosts_allowlist_sample`, Client-Host 模型) | `https://developer.android.com/training/cars/apps` | 2026-12-27 | 同上 |
| S3 | AOSP — Integrate the AOSP Automotive App Host (`packages/apps/Car/Templates/Host`) | `https://source.android.com/docs/core/cars/testing_integration/aosp-host` | 2026-12-27 | Apache-2.0（AOSP 開源 Host 參考實作，僅適用 AAOS `CarAppService`） |
| S4 | Android Developers — Test Android apps for cars (Desktop Head Unit / DHU `extras;google;auto` 2.0 與 Headunit Server `127.0.0.1:5277`) | `https://developer.android.com/training/cars/testing` | 2026-12-27 | Android SDK License（僅開發測試，非車機部署 Host） |
| S5 | Android Developers — `UiModeManager` (`enableCarMode`, `UI_MODE_TYPE_CAR`) | `https://developer.android.com/reference/android/app/UiModeManager` | 2026-12-27 | Apache-2.0（框架 API） |
| S6 | Android Developers — Android Automotive OS (AAOS) 與 Google Automotive Services (GAS) | `https://source.android.com/docs/automotive/start/what_automotive` | 2026-12-27 | AAOS 為 AOSP；GAS（含原生 AAOS Google Maps）屬 Google 專有車廠商業授權 |
| S7 | Google — 停止支援 Android Auto for Phone Screens（Android 12+）與 Google Assistant Driving Mode（儀表板與 Maps 內嵌列陸續停用） | 官方公告與 Android Help / Maps 變更紀錄（2022–2025） | 2026-12-27 | 兩項手機螢幕獨立車用模式均已官方退場 |

---

## 2. 六種車用介面／架構嚴格區分（禁止混淆）

| 技術形態 | 畫面由誰渲染 | 地圖 Surface 來源 | GPS / 路線 / 語音運算 | Google Maps 是否採用 | 第三方非特權 App 可否直接啟動 / 嵌入 |
| :--- | :--- | :--- | :--- | :---: | :--- |
| **1. Android Auto 投影（AAP）** | 發送端 `gearhead`（AA）+ Maps 在虛擬顯示繪製後經 H.264/H.265 編碼串流；接收端（車機）以 `MediaCodec` 解碼上 `Surface` | 發送端 Android Auto 內部投影虛擬顯示器 | 發送端本機（Self-Mode 時即車機本機） | **是（主線 AA 車用 UI）** | 必須經 AAP 協定 + mTLS（Google Automotive Link 憑證鏈）連線至 `gearhead` |
| **2. Android for Cars App Library (`androidx.car.app.CarAppService`)** | 系統受信任 Host（Android Auto / Google Automotive App Host）依 Template 渲染 UI | 第三方導航 App 透過 `SurfaceCallback` 自行繪製地圖 Surface 交由 Host 合成 | 第三方導航 App | **否**（實測 Maps manifest 無 `CarAppService`） | 不可啟動 Google Maps；且第三方 `CarAppService` 會透過 `HostValidator` 校驗 Host 簽章 |
| **3. Google Maps 專有 AA 投影實作 (`GmmCarProjectionService`)** | Google Maps 透過專有 `com.google.android.gms.car` Binder 在 `gearhead` 提供的投影視窗渲染 | GMS Car / `gearhead` 內部投影管道 | Maps App 本機 | **是（實測證實）** | **否**：非公開 Activity，無法以非特權 App 獨立開啟顯示視窗 |
| **4. AAOS 原生 Google Maps（GAS）** | 車機原生 AAOS 系統特權 App 直接渲染（搭配 VHAL） | 車機原生顯示系統 | 車機本機 | **是（僅限簽約車廠 GAS ROM）** | **否**：須車廠 GAS 商業授權與 VHAL/CTS/ATS/DTS 認證，禁止移植專有 APK |
| **5. 舊版 Driving Mode / AA for Phone Screens (Vanagon)** | 舊版手機螢幕車用殼層 | 普通 Maps Activity | 本機 | **已官方退場** | **否**：即使帶 `CATEGORY_NAVIGATION` (Vanagon) 亦僅開啟普通手機版 Maps |
| **6. `UiModeManager` Car Mode (`UI_MODE_TYPE_CAR`)** | 系統設定 `uiMode` 旗標（僅觸發 `-car` 資源限定詞與車用桌面篩選） | 不提供投影顯示 | 本機 | 不觸發 AA 投影 UI | **否**：API 29 下無法將 Google Maps 切換為 AA 車用投影介面 |

---

## 3. API 29 官方 Google APIs 模擬器實機 Manifest 實證

於 `yuanav_api29_gms`（Android 10 API 29，含官方 GMS + Maps `10.16.7` + Android Auto `4.3.591848-release`）以唯讀 `dumpsys package` 與 `aapt2 dump xmltree AndroidManifest.xml` 實測（原始檔僅存本機隔離目錄，絕不入倉）：

### 3.1 `com.google.android.apps.maps` (`10.16.7`, `versionCode=1016701040`) 關鍵實證
1. **`androidx.car.app.CarAppService` 存在性**：
   - `adb shell cmd package query-services -a androidx.car.app.CarAppService` → **`No services found`**。
   - 掃描整份 `Maps.apk` `AndroidManifest.xml`：`CarAppService: found=False`、`allowUntrustedActivityEmbedding: found=False`。
   - **結論**：Google Maps **不使用**公開 Jetpack `CarAppService` 範本架構，也不開放跨 App Activity Embedding。
2. **實際承載 Android Auto 車用介面的專有元件**：
   - `service com.google.android.apps.gmm.car.GmmCarProjectionService`（`exported=true`, `foregroundServiceType=0x08 [location]`）：
     - `action=android.intent.action.MAIN` + `category=com.google.android.gms.car.category.CATEGORY_PROJECTION` + `category=com.google.android.gms.car.category.CATEGORY_PROJECTION_NAVIGATION`
     - `action=android.intent.action.VIEW` + 同上投影分類，支援 `google.navigation`、`google.maps`、`https://*/maps*` 等 URI。
   - `service com.google.android.apps.gmm.car.CarNavigationProviderService`（`exported=true`, `foregroundServiceType=0x08`）：
     - `action=android.intent.action.MAIN` + `category=com.google.android.car.category.NAVIGATION_PROVIDER`
   - 兩者均為 **Service（非 Activity）**，必須由持有專有 `com.google.android.gms.car` CarActivity Host Binder 協定之 Google 系統元件（`com.google.android.gms` + `com.google.android.projection.gearhead`）綁定並注入虛擬顯示與輸入通道，無法由一般 App 以 `startActivity` 獨立啟動。
3. **Vanagon 殘留分類**：
   - `activity com.google.android.maps.MapsActivity`（`resizeableActivity=true`, `supportsPictureInPicture=true`）保留舊分類 `com.google.android.gearhead.vanagon.category.CATEGORY_NAVIGATION`；實際僅啟動普通 Google Maps Activity，並非 AA 投影車用 UI。

### 3.2 `com.google.android.projection.gearhead` (`4.3.591848-release`, `versionCode=43591848`) 關鍵實證
1. **`DeveloperHeadUnitNetworkService`**（Headunit Server `127.0.0.1:5277`）：
   - `android:exported="false"` — **外部非特權 App 無法直接透過 `startService()` 啟動 Headunit Server**，必須由使用者於 Android Auto 開發人員設定中手動啟用。
2. **`WirelessStartupActivity`**（`com.google.android.apps.auto.wireless.setup.service.impl.WirelessStartupActivity`）：
   - 在舊版 AA（`4.3.x` 至 `<17.4`，且非 Android 10 + AA `16.4+`）中為 `exported=true`；但依 `open-headunit`（2026-12-25 最新實測原始碼 `SelfLauncherManager.kt` 與已知問題）記錄：
     - **Android 10 (Q) 搭配 AA 16.4+**：Google 已封鎖自動無線投影啟動，無法免手動啟動 Self-Mode，必須改由 AA 內建 Headunit Server（`127.0.0.1:5277`）連線。
     - **所有 Android 版本搭配 AA 17.4+**：Google 移除／封鎖 `WirelessStartupActivity` 迴路自動觸發，統一要求手動啟動 Headunit Server（`127.0.0.1:5277`）。
3. **Android 13+ (API 33+) CDM 角色權限限制**：
   - `open-headunit` `SelfLaunchRoutePolicy.kt` 指出 API 33+ 上 `gearhead` 須具備 `REQUEST_COMPANION_PROFILE_AUTOMOTIVE_PROJECTION` 與 `REQUEST_COMPANION_SELF_MANAGED`；若未取得 CDM 投影角色，本機 `:5277` 連線可能被拒。

---

## 4. Google Maps 車用 UI 啟動之最小必要依賴（結論表）

| 問題 | 實證答案 | 證據來源 |
| :--- | :--- | :--- |
| 能否在「無 AA 發送端／無接收端／無 Headunit Server」下獨立啟動 Google Maps AA 車用介面？ | **否（BLOCKED）** | Maps manifest 無公開獨立車用 Activity，亦無 `CarAppService`；實際車用 UI 封裝於專有 `GmmCarProjectionService`，僅能由 `gms.car`/`gearhead` 載入。 |
| 最小必要依賴為何？ | **1. GMS (`com.google.android.gms`)**<br>**2. Google Maps (`com.google.android.apps.maps`)**<br>**3. Android Auto (`com.google.android.projection.gearhead`)**<br>**4. 合法且被 AA 信任之 AAP 接收端（Headunit）**（實務上 AAP mTLS 驗證 `Google Automotive Link` 憑證鏈）<br>**5. 於 Android 10 (AA 16.4+) 或 AA 17.4+ 須手動啟動 AA Headunit Server (`127.0.0.1:5277`)** | 本機 API 29 GMS 實證 + `open-headunit` (`dedd4b1eda79`) 原始碼分析 + Android SDK DHU `2.0` 配置檢視。 |
| 若車機連 GMS 都沒有（API 29 AOSP）能否啟動？ | **否（BLOCKED）** | 無 GMS 則 Google Maps 與 Android Auto 皆無法運作；須清楚診斷並引導合法來源或退回相容備援。 |
| 最新版 Google Maps（如 Tab S9 Android 17 上之 2026 版 Maps）是否改採公開 `CarAppService`？ | **UNKNOWN（待實體 Tab S9 `dumpsys` 核對）**；依 Google 2026 官方架構文件，Google Maps 仍維持第一方專有投影架構而非公開第三方 Car App Library。 | 本機僅有 API 29 內建 Maps `10.16.7`，未連接實體 Tab S9。 |

---

## 5. 實機模擬器動態探針實證紀錄（`yuanav_api29_gms`）

1. **啟動 `MapsActivity` 搭配 Vanagon 分類**：
   - 指令：`adb shell am start -a android.intent.action.MAIN -c com.google.android.gearhead.vanagon.category.CATEGORY_NAVIGATION -n com.google.android.apps.maps/com.google.android.maps.MapsActivity`
   - 實測結果：`mFocusedApp=ActivityRecord{... com.google.android.apps.maps/com.google.android.maps.MapsActivity}`；進入一般 Google Maps 應用程式啟動畫面，**未觸發 Android Auto 車用投影介面**。
2. **嘗試由非受信任外部呼叫 `GmmCarProjectionService` 與 `CarNavigationProviderService`**：
   - 指令：
     - `adb shell am startservice -n com.google.android.apps.maps/com.google.android.apps.gmm.car.GmmCarProjectionService`
     - `adb shell am startservice -n com.google.android.apps.maps/com.google.android.apps.gmm.car.CarNavigationProviderService`
   - 實測 `logcat` 與 `dumpsys activity services` 輸出：
     ```text
     ActivityManager: Timeout executing service: ServiceRecord{... com.google.android.apps.maps/com.google.android.apps.gmm.car.GmmCarProjectionService}
     ActivityManager: Stopping service due to app idle: u0a140 -21s847ms com.google.android.apps.maps/com.google.android.apps.gmm.car.CarNavigationProviderService
     ActivityManager: Stopping service due to app idle: u0a140 -38s641ms com.google.android.apps.maps/com.google.android.apps.gmm.car.GmmCarProjectionService
     ```
   - **結論**：無 Google 專有 GMS Car / Gearhead Host Binder 綁定與虛擬投影顯示器注入時，兩項投影 Service 均不產生任何視窗／Surface，隨即逾時並由系統閒置回收，再次證實**路線 A（無 AA 獨立啟動 Google Maps 車用介面）為 `BLOCKED`**。
3. **`UiModeManager` 車用模式**：
   - API 29 `cmd uimode car` 回報 `Unknown command: car`（僅支援夜間模式 `cmd uimode night`）；且官方已停用手機螢幕獨立車用模式，設定 `UI_MODE_TYPE_CAR` 並不會啟用 Google Maps AA 投影介面。
