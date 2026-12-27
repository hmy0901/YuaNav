# YuaNav 第三方授權與依賴清單（Third-Party Licenses）

> **YuaNav 自有程式碼授權**：`AGPL-3.0-only`（見根目錄 [LICENSE](LICENSE)）
> **核對日期**：2026-12-27（`v0.1.0-alpha.4` 新增純 Kotlin Route D 外部協作契約與車機環境能力策略、重製車機座艙 UI 並升級 `:updater` 支援公開免 PAT 更新；未新增任何運行期第三方依賴，亦未引入 Google 專有 SDK 二進位或私鑰）
> **合規原則**：YuaNav 核心編譯與打包 APK 僅相依於與 `AGPL-3.0-only` 單向相容之寬鬆開源程式庫（Apache-2.0 / MIT / BSD）。不靜態連結任何專有 Google Play Services / Maps SDK / Navigation SDK / `play-services-nearby` 二進位檔，亦不散布任何 Google Reference TLS 私鑰或預編譯 FFmpeg 二進位檔；第三方資料與外部軟體維持其原授權。

---

## 1. 編譯與執行期依賴（打包進入 APK）

| 函式庫 | Maven 座標 | 固定版本 | 原授權 | 與 AGPL-3.0-only 相容性 |
| :--- | :--- | :--- | :--- | :--- |
| Kotlin Standard Library | `org.jetbrains.kotlin:kotlin-stdlib` | `2.2.10` | Apache-2.0 | 相容（保留原版權與 Apache-2.0 聲明） |
| Kotlinx Coroutines (Core / Android) | `org.jetbrains.kotlinx:kotlinx-coroutines-{core,android}` | `1.10.1` | Apache-2.0 | 相容 |
| AndroidX Core KTX | `androidx.core:core-ktx` | `1.15.0` | Apache-2.0 | 相容 |
| AndroidX AppCompat | `androidx.appcompat:appcompat` | `1.7.0` | Apache-2.0 | 相容 |
| AndroidX Activity KTX | `androidx.activity:activity-ktx` | `1.10.1` | Apache-2.0 | 相容 |
| AndroidX ConstraintLayout | `androidx.constraintlayout:constraintlayout` | `2.2.1` | Apache-2.0 | 相容 |
| AndroidX RecyclerView | `androidx.recyclerview:recyclerview` | `1.4.0` | Apache-2.0 | 相容 |
| AndroidX Lifecycle Runtime KTX | `androidx.lifecycle:lifecycle-runtime-ktx` | `2.8.7` | Apache-2.0 | 相容 |
| Material Components for Android | `com.google.android.material:material` | `1.12.0` | Apache-2.0 | 相容 |
| Square OkHttp | `com.squareup.okhttp3:okhttp` | `4.12.0` | Apache-2.0 | 相容 |

## 2. 僅限建置與測試期依賴（不打包進入正式 APK）

| 工具 / 函式庫 | 座標 / 版本 | 原授權 | 用途 |
| :--- | :--- | :--- | :--- |
| Gradle Build Tool | `9.3.1` | Apache-2.0 | 可重現建置系統（Gradle Wrapper） |
| Android Gradle Plugin | `com.android.tools.build:gradle:9.1.1` | Apache-2.0 | Android 建置外掛 |
| JUnit 4 | `junit:junit:4.13.2` | EPL-1.0 | 單元測試框架 |
| Kotlinx Coroutines Test | `org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1` | Apache-2.0 | 協程與逾時重試測試 |
| Robolectric | `org.robolectric:robolectric:4.14.1` | MIT | Android 10 多解析度本機 UI 與 `:updater` 測試 |
| AndroidX Test (Core / JUnit / Runner) | `1.6.1` / `1.2.1` / `1.6.2` | Apache-2.0 | 儀器化與元件測試 |

## 3. 外部系統與第三方資料服務授權聲明

- **Google Maps / Android Auto / Navigation SDK / 網頁版預覽**：YuaNav 不打包任何 Google 專有 SDK 二進位檔（`GoogleNavigationSdkContract.kt` 僅為純 Kotlin 介面契約，未連結 `com.google.android.libraries.navigation`），亦不擷取、爬蟲或快取 Google 圖資，且絕不包含或散布任何 Google Automotive Link / Reference Headunit 憑證私鑰。若使用者選擇本機 Android Auto Self-Mode 外部橋接（路線 D）、原版 Google Maps 分割畫面／Intent 移交、通知輔助或隔離式 `:navigation-web` 預覽，相關服務與圖資均受 Google Maps Additional Terms of Service 及 Android Auto 條款規範。
- **Open Headunit（`andreknieriem/open-headunit`，GNU AGPL-3.0）**：YuaNav **未**將 Open Headunit 原始碼、`res/raw/privkey`（Google Reference 憑證私鑰）、`play-services-nearby` 或預編譯 FFmpeg 引入本倉庫。`:backend-adapter` 之 `OpenHeadunitNavContract` 與 `:headunit` 之 `OpenHeadunitBridge` 僅以標準 Android 公開 Intent Action／Extra（`AutomationReceiver` 與使用者於外部 App 主動勾選之 `NAVIGATION_UPDATE` 廣播）與使用者另行安裝之 Open Headunit 協作，所有 YuaNav 端原始碼維持 `AGPL-3.0-only` 公開。
- **GitHub REST API（公開匿名 Release 更新）**：`:updater` 模組預設以**匿名 HTTPS** 存取公開 GitHub Releases API（`/repos/{owner}/{repo}/releases`，含 `ALPHA`/`BETA`/`STABLE` 明確選頻）與 `browser_download_url` 公開資產，不要求個人 Token，不將任何 Token 硬編碼於程式碼中；僅在倉庫為 Private 時於本機提供選用加密 PAT 備援與一鍵本機清除。
- **本機模擬資料（`test-fixtures`）**：為 YuaNav 自製台北道路拓撲合成測試資料，僅供架構與 UI 驗證（畫面永久標示「模擬導航」，僅由使用者手動啟動），與專案同採 `AGPL-3.0-only`。
