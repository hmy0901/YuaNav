# P0 實驗紀錄、依賴授權核對與狀態追蹤表

> **紀錄日期**：2026-12-26
> **環境**：Debian GNU/Linux 13 (trixie), Linux 6.12.117+deb13-amd64, Intel Core i5-8500T (4 vCPU), 11 GiB RAM, `/data` 可用 256 GiB

---

## 1. 實驗紀錄

### 實驗 E-01：開發環境與工具鏈清查
- **指令**：檢查 `JDK`、`Android SDK`、`Gradle`、`Git`、`gh`、`/dev/kvm`、磁碟空間。
- **觀察結果**：
  - JDK：`/data/tools/jdk17`（Temurin OpenJDK `17.0.21.1+2`）
  - Android SDK：`/data/tools/android-sdk`（原有 `platforms;android-36`、`build-tools;34.0.0`、`35.0.0`、`cmdline-tools/latest`、`platform-tools`；本次新增安裝 `platforms;android-37.0`、`build-tools;37.0.0`、`platforms;android-29`、`emulator`、`system-images;android-29;default;x86_64`）
  - Gradle Wrapper 快取：系統已有 Gradle 分發機制，專案將配置標準 Gradle Wrapper 並固定依賴版本。
  - GitHub CLI：`/home/mikeyuan/.local/bin/gh` 已登入帳號 `hmy0901`（token 權限含 `repo`），查詢 `hmy0901/YuaNav` 確認目前尚無既有倉庫（無歷史需保留）。
  - KVM：`/dev/kvm` 權限為 `root:kvm`（`user:lightdm:rw-`），目前使用者 `mikeyuan` 不在 `kvm` 群組，故模擬器須評估無 KVM 軟體加速（TCG）或以單元/Robolectric/儀器化方式驗證並誠實紀錄限制。

### 實驗 E-02：公開 Google Maps URL HTTP/2 重新導向黑箱觀察
- **目的**：在不繞過認證、不呼叫私有端點的前提下，觀察公開 Google Maps 連結的 HTTP 標頭與重導行為，作為 `link-resolver` 設計依據。
- **時間**：2026-12-26T21:00+08:00（UTC 13:00）
- **觀察結果**：
  1. `HEAD https://www.google.com/maps/search/?api=1&query=Taipei+101`
     - 回應：`HTTP/2 200`，`server: gws`，`x-frame-options: SAMEORIGIN`，無重導；可直接於本地解析參數（無需下載網頁內容）。
  2. `HEAD https://maps.google.com/?q=25.033964,121.564468`
     - 回應：`HTTP/2 302`，`location: https://maps.google.com/maps?q=25.033964,121.564468`。確認標準 `302` 保留查詢參數。
  3. `HEAD https://maps.app.goo.gl/`（無 token 根路徑）
     - 回應：`HTTP/2 400`，`server: ESF`，CSP 指向 `/_/DurableDeepLinkUi/`（Google Durable Deep Link 服務）。證明 `maps.app.goo.gl` 必須帶有效路徑 token 才會 302 轉址至完整 `google.com/maps/...` URL；且對無效/異常短網址應安全失敗並回退使用者確認，而非崩潰或盲猜。

### 實驗 E-03：AGPL-3.0-only 依賴授權相容性核對
- **目的**：核對任務規定「自有程式碼採 `AGPL-3.0-only`（先核對依賴相容性），第三方資料及 SDK 保留原授權」。
- **核對結論**：
  - **相容**：Kotlin Standard Library / Coroutines（Apache-2.0）、AndroidX Core / AppCompat / Activity / Fragment / Lifecycle / ConstraintLayout / RecyclerView / Security-Crypto / Material Components（Apache-2.0）、OkHttp（Apache-2.0）、JUnit 4 / Robolectric（EPL-1.0 / MIT，僅測試期依賴不打包入 APK）。依 FSF 官方授權相容性矩陣，Apache-2.0 可單向併入 AGPL-3.0-only 專案（須保留 Apache-2.0 版權聲明與 `NOTICE`）。
  - **衝突（已避免直接打包）**：Google Play Services / Maps SDK for Android / Navigation SDK for Android 皆採專有 Android SDK 授權，若直接編譯連結進未設例外條款之 `AGPL-3.0-only` APK 會造成授權衝突。
  - **處置**：YuaNav 核心 APK **不靜態連結任何專有 Google SDK 二進位檔**；Google 互動透過合法 Android Intent / Maps URLs、公開 Android `NotificationListenerService` 及純 HTTPS REST 介面骨架（預設停用、需使用者自備 Key 並檢核 ToS）實現，確保成品 APK 100% 符合 `AGPL-3.0-only`。

---

## 2. 已驗證 / 未驗證 / 阻塞項目總表

| 類別 | 項目 | 狀態 | 證據與說明 |
| :--- | :--- | :---: | :--- |
| **Google 資料與授權** | 公開官方介面提供免費原始向量道路拓撲供自繪 | **已確認阻塞 (BLOCKED)** | 官方 Map Tiles 2D 為 PNG 光柵；Automotive 向量需企業合約；ToS §3.2.3 禁止脫離 Google 地圖重繪與快取 |
| **Google 資料與授權** | 免 Root / 免改 APK 讀取原版 Google Maps 私有快取或記憶體 | **已確認阻塞 (BLOCKED)** | Android UID/SELinux 沙盒阻擋 + Additional ToS §2 禁止逆向與衍生擷取 |
| **Google 公開互通** | Maps URLs 與 `google.navigation:` / `geo:` Intent 移交 | **已驗證 (VERIFIED)** | 官方文件 S9 + E-02 黑箱標頭驗證；零費用、無 API Key |
| **Android 17 相容性** | `compileSdk = 37` / `targetSdk = 37` / `ACCESS_LOCAL_NETWORK` / 大螢幕自適應 | **已編譯驗證 (VERIFIED BUILD)** | 兩支 APK 均已以 `platforms;android-37.0` 與 `build-tools;37.0.0` 成功編譯與 `aapt2` 驗證；實機 Android 17 權限互動待實體手機驗證 |
| **依賴授權合規** | 核心 APK 採 `AGPL-3.0-only` 搭配 Apache-2.0 依賴 | **已驗證 (VERIFIED)** | 實驗 E-03 核對完成，無專有二進位連結衝突，詳見 `THIRD_PARTY_LICENSES.md` |
| **實機 BLE / 車機 MCU** | 實體 Android 10 車機 BLE Peripheral 廣播能力與 HFP/A2DP/AVRCP 通話共存 | **待實機驗證 (UNVERIFIED — HARDWARE REQUIRED)** | 開發主機無實體 Android 10 車機與手機配對環境；已完成協定層重試/去重/加密與 LAN Loopback 整合測試及實機驗收手冊，不可聲稱已通過實機測試 |
| **Android 10 模擬器** | API 29 模擬器實裝、記憶體/零 WebView、多解析度與效能實測 | **已完成受限環境實測 (VERIFIED WITH TCG CAVEAT)** | 已於 Android 10 (API 29) 模擬器實裝兩支 APK，測得 `52.1 MB PSS`、`0 WebViews`、斷網存活、零崩潰並修復 3 項低階硬體缺陷；因無 KVM 硬體加速，實體 GPU FPS 與電耗仍列為待實機驗證（詳見 `docs/TEST_REPORT.md`） |
