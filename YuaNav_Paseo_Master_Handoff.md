# YuaNav — Paseo 主控接管與完整專案交接（Master Handoff）

> **文件建立日期**：2026-12-31（+08:00）
> **主控狀態**：**已完成初始化接管，進入待機（HOLD）**——`v0.1.0-alpha.6` 尚未完成使用者實機測試，本階段未修改任何 App 功能、未增加版本號、未提交、未推送、未發布 APK，亦未啟動 `alpha.7` 開發。
> **關聯文件**：
> - 調度能力盤點：[docs/paseo/AGENT_CAPABILITIES.md](docs/paseo/AGENT_CAPABILITIES.md)
> - 多智能體開發與隔離規範：[docs/paseo/DEVELOPMENT_WORKFLOW.md](docs/paseo/DEVELOPMENT_WORKFLOW.md)
> - 待辦事項與技術阻礙清單：[docs/paseo/BACKLOG.md](docs/paseo/BACKLOG.md)

---

## 1. 專案基本識別與 Git 現況

| 項目 | 核實結果 |
| :--- | :--- |
| **GitHub 倉庫** | `https://github.com/hmy0901/YuaNav`（`origin`） |
| **工作目錄** | `/data/Antigravity/YuaNav`（未搬移、未複製、未刪除） |
| **公開狀態** | **`PUBLIC`**（2026-12-30 依使用者明確授權採選項 A 轉公開；完整保留 Git 歷史，未執行 `git filter-repo` 或 force-push） |
| **主授權** | **`AGPL-3.0-only`**（根目錄 [LICENSE](LICENSE)、[NOTICE](NOTICE)、[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)） |
| **目前分支與工作樹** | `main` 與 `origin/main` 同步（接管時工作樹乾淨，無未提交異動） |
| **HEAD 提交（公開化文件）** | `b60184d2678144deb76f67218be2ee9c01fc4cc2`（短碼 `b60184d`：`docs: publish Option A public release audit report, NOTICE, and PROGRESS update`） |
| **最新發布版本／Tag** | **`v0.1.0-alpha.6`**（Prerelease，`versionCode=6`） |
| **`alpha.6` Commit** | `eeb4ee6c8ea056ba07c2d0d182611b3b1157c8ae` |
| **既有 Tags（6 個）** | `v0.1.0-alpha.1`、`v0.1.0-alpha.2`、`v0.1.0-alpha.3`、`v0.1.0-alpha.4`、`v0.1.0-alpha.5`、`v0.1.0-alpha.6` |
| **本機分支** | `main`、`feat/v0.1.0-alpha.2`（`5b066fc`）、`feat/v0.1.0-alpha.3`（`f1aac99`） |
| **Paseo Project ID** | `prj_0ffc3a8777493fd5`（`YuaNav`，`git`） |

### 1.1 已導入 Paseo 之原有 AGY 歷史對話（唯讀保留，未修改任何資料庫）

| Agent ID | Workspace ID | Provider / Model | 狀態 | 標題／備註 |
| :--- | :--- | :--- | :---: | :--- |
| `a363b359-6053-4c35-81b0-a2036f0445ac` | `wks_a3b894d168f3c30d` | `antigravity/gemini-4-neon` | `idle` | （空白標題，`main`） |
| `109e13f7-4228-486e-b3ed-8e4410e80228` | `wks_ab8a7f43b972e9a9` | `antigravity/gemini-4-neon` | `idle` | `請完整讀取附件中的開發提示詞，接手目前 YuaNav 專案並自主執行所有研究、開發、測試及發布任務。` |
| `7ced5335-d82d-4d94-8bfd-033122b105f9` | `wks_ef607b38d5b7f695` | `antigravity/gemini-4-neon` | `idle` | `我正式授權將 "hmy0901/YuaNav" GitHub Repository 由 Private 轉為 Publi` |

> 目前主控會話：`4d7e8581-70fb-4112-a746-c9bf2781d364`（`wks_447fdb0fb196b405`，`antigravity/gemini-helium`）。

---

## 2. 發布產物、正式簽章與本機建置環境

| 項目 | 核實結果 |
| :--- | :--- |
| **車機端 APK** | [yuanav-headunit-v0.1.0-alpha.6-release.apk](dist/v0.1.0-alpha.6/yuanav-headunit-v0.1.0-alpha.6-release.apk)<br>`com.yuanav.headunit`、`versionCode=6`、`versionName="0.1.0-alpha.6"`、`minSdk=29`、`targetSdk=37`<br>大小：`13,361,496 B`｜SHA-256：`f2e82a28ff108473f7d8fdece5c7480dc42f3446918d5e6c186942e9b1ea9fda` |
| **手機端 APK** | [yuanav-mobile-v0.1.0-alpha.6-release.apk](dist/v0.1.0-alpha.6/yuanav-mobile-v0.1.0-alpha.6-release.apk)<br>`com.yuanav.mobile`、`versionCode=6`、`versionName="0.1.0-alpha.6"`、`minSdk=29`、`targetSdk=37`<br>大小：`12,731,662 B`｜SHA-256：`58af83d2cda74479fcf319f69a718e3be2356e26c710f6b00b06746b4f9e30e0` |
| **校驗碼清單** | [dist/v0.1.0-alpha.6/SHA256SUMS.txt](dist/v0.1.0-alpha.6/SHA256SUMS.txt) |
| **正式簽章憑證（V2）** | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`（沿用 `alpha.2`–`alpha.5` 倉外 RSA-4096 Keystore，支援覆蓋原地升級） |
| **本機工具鏈** | `/data/tools/jdk17`（Temurin JDK 17）、`/data/tools/android-sdk`、AGP `9.1.1`、Kotlin `2.2.10`、Gradle `9.3.1`、`compileSdk=37`、`buildToolsVersion=37.0.0` |
| **倉外簽章設定** | `~/.yuanav-signing/signing.properties` **存在**（接管過程未讀取其內容、密碼或私鑰） |
| **打包依賴政策** | 0 項新增運行期依賴（`alpha.6` 相對 `alpha.5`）；打包依賴皆為 Apache-2.0（OkHttp 內含 MPL-2.0 PSL NOTICE），與 `AGPL-3.0-only` 相容；零專有 Google SDK、零 Google Reference TLS 私鑰、零 FFmpeg、零 Open Headunit 源碼／APK 夾帶 |

---

## 3. 版本演進與核心方向

| 版本 | Commit | 核心演進 |
| :--- | :---: | :--- |
| `v0.1.0-alpha.1` | `c239e67` | 初版 11 模組 PoC、授權與架構研究（ADR-001~004）、Wire v1、BLE/LAN、連結解析、開發簽章 APK |
| `v0.1.0-alpha.2` | `5b066fc` | Wire Protocol v2 永久應用層身分與靜默重連（ADR-005）、持久 Release 簽章與 `:updater`（ADR-006） |
| `v0.1.0-alpha.3` | `f1aac99` | 藍牙 Radio OFF/ON 復原狀態機（ADR-009）、雙端原生 Material 3 UI 與四語系（ADR-010）、`:navigation-web`（ADR-008） |
| `v0.1.0-alpha.4` | `44c3ea4` | 路線 A–F 實證（證實無 AA 獨立啟動 Maps 車用 UI 為 `BLOCKED`）、Route D AA Self-Mode 橋接、車機座艙 UI 重製、免 PAT 公開更新器（ADR-011） |
| `v0.1.0-alpha.5` | `13a2d36` | 單 APK 合法 AA 接收引擎實證 `BLOCKED`（GAL mTLS 私鑰紅線）、`NavigationCoordinator`、21 項 OHU IPC、響應式修復與懸浮卡修復（ADR-012） |
| `v0.1.0-alpha.6` | `eeb4ee6` | **方向大轉向**：承接 `alpha.5` S25 Ultra + Tab S9 回饋，主線切換為**原版 Google Maps 分割畫面（左原版 Maps＋右 YuaNav 原生大字 1–3 路口面板）**，免 AA 開發娛樂主機／免 Open Headunit；多來源融合引擎與 AA 實驗降格（ADR-013） |
| 公開化補件 | `b60184d` | 使用者授權選項 A 正式轉為 `PUBLIC`，補齊 `NOTICE` 與 [YuaNav_Public_Release_Report.md](YuaNav_Public_Release_Report.md)，匿名 HTTP 下載／SHA-256／簽章核對全 PASS |

---

## 4. 14 模組架構與關鍵原始碼索引

| 模組 | 職責 | 關鍵檔案 |
| :--- | :--- | :--- |
| `core-protocol` | Wire v1/v2、ECDH P-256 / HKDF / HMAC / AES-256-GCM、永久配對與靜默雙向驗證（**MAC 不綁定顯示名稱**）、分片、ACK／去重／防重放 | `SessionAuthenticator.kt`、`ProtocolCrypto.kt`、`ReliableSession.kt`、`PendingShareQueue.kt` |
| `transport-ble` | BLE GATT v2 Central/Peripheral（零 HFP/A2DP/AVRCP 介入）、6-byte ScanResponse hint、Radio off/on 復原、Keystore 信任庫 | `LocalDeviceIdentityStore.kt`、`AndroidKeystorePeerStore.kt`、`BleHeadunitGattServer.kt`、`BleMobileGattClient.kt`、`BleRadioRecoveryController.kt`、`BluetoothRadioLifecycleMonitor.kt` |
| `transport-lan` | 可選 LAN TCP v2 備援（預設關閉，Android 17 `ACCESS_LOCAL_NETWORK`） | `LanFallbackTransport.kt`、`LanFallbackInfo.kt` |
| `link-resolver` | Google Maps 分享連結解析、SSRF／網域／重導防護、嚴格分離 `!3d!4d` 與 `@lat,lng` | `GoogleMapsLinkResolver.kt`、`UrlSecurityValidator.kt` |
| `navigation-core` | 可替換多來源介面、`NavigationGuidanceFusionEngine`（session/routeRevision 隔離、TTL、偏航跨來源清除、禁 OCR 單獨輸出）、`GuidancePanelCapacityPolicy`、`NavigationCoordinator` | `GuidanceDataSourceModels.kt`、`NavigationGuidanceFusionEngine.kt`、`NavigationCoordinator.kt`、`NavigationSessionEngine.kt` |
| `route-filter` | 既有拓撲過濾與標籤防碰撞（保留備用） | `RouteAwareMapFilter.kt`、`LabelCollisionSolver.kt` |
| `map-renderer` | 原生硬體加速 Canvas 向量地圖 View（僅開發模擬模式） | `YuaNavMapView.kt`、`FrameMetricsTracker.kt` |
| `backend-adapter` | 繁簡英強化 `GoogleMapsNotificationParser`、被動唯讀 `GoogleMapsAccessibilityParser`、Maps-first `HeadunitEnvironmentPolicy`、保留 AA/OHU IPC 契約 | `GoogleMapsNotificationParser.kt`、`GoogleMapsAccessibilityParser.kt`、`HeadunitEnvironmentPolicy.kt`、`OpenHeadunitNavContract.kt`、`OpenHeadunitSettingsContract.kt` |
| `test-fixtures` | 嚴格隔離的合成台北模擬資料 | `TaipeiSimulationFixture.kt`、`LinkTestCorpus.kt` |
| `navigation-web` | 隔離式 WebView 預覽（選用備援）與無 `MULTIPLE_TASK` 之分割啟動 Intent 建構 | `LocalMapsEmbeddingProbe.kt`、`GoogleMapsWebHostView.kt`、`GoogleMapsWebSecurityPolicy.kt` |
| `ui-core` | Material 3 座艙設計 Token、四語系、日夜主題、100/125/150/200% 字級、`SPLIT_50_50`、schema v6 一次性遷移與資料來源偏好 | `YuaNavAppearanceStore.kt` |
| `updater` | 匿名優先 GitHub Release 更新器（`ALPHA`/`BETA`/`STABLE`、`/releases?per_page=20`、網域白名單、SHA-256／包名／`versionCode`／簽章校驗、舊 PAT 清除） | `GitHubPrivateUpdater.kt`、`ApkIntegrityVerifier.kt`、`KeystorePatStore.kt`、`SemVer.kt` |
| `headunit` | 車機端 App：真實 `WindowMetrics` 分割感測、Maps 通知監聽（主線）、被動無障礙（預設關）、自適應 1–3 路口面板、備援懸浮卡、預設收合 AA 實驗區 | `WindowMetricsAndSplitHelper.kt`、`GoogleMapsNotificationCompanionService.kt`、`GoogleMapsAccessibilityDataSourceService.kt`、`HeadunitMainActivity.kt`、`HeadunitSettingsActivity.kt`、`HeadunitLinkReceiverService.kt`、`LargeFontNavigationOverlayService.kt`、`HeadunitSessionStateHolder.kt` |
| `mobile` | 手機端 App：保留 `alpha.3–5` 好評 UI、分享自動傳送、BLE v2 與更新器 | `MobileMainActivity.kt`、`MobileSettingsActivity.kt`、`MobileTransferStateHolder.kt` |

---

## 5. `v0.1.0-alpha.6` 現行驗證狀態（誠實區分層級）

> **總體自動化成績（源自 `docs/TEST_REPORT.md`）**：全 14 模組 **75 / 75 測試 PASS（20 測試套件）**、雙端 `lintVitalRelease` PASS。
> **重要聲明**：`alpha.6` **尚未完成使用者實體裝置測試**；API 29 模擬器數據絕不冒充實車效能或更新版 Maps 真實道路導航。

| 驗收群組 | 項目 | 目前狀態 | 關鍵事實與誠實邊界 |
| :--- | :--- | :---: | :--- |
| **升級與免 AA** | T01 / T02 / T17 | **PASS（模擬器＋單元）** / **NOT TESTED（實體）** | 同憑證 `alpha.5 → alpha.6` 原地升級驗證通過；免 OHU／免 AA 開發娛樂主機；AA 與 21 項 OHU IPC 預設收合保留 |
| **自動接收與分割** | T03 / T04 | **PARTIAL** / **NOT TESTED（實體雙機）** | API 29 實證左 Maps `[0,0][635,720]` + 右 YuaNav `[645,0][1280,720]` 及第二筆重用（零重複 Task）；但 API 29 全螢幕不自動進分割、OS 控管順序與比例 |
| **1–3 轉彎／偏航／ETA** | T05 / T06 / T07 / T08 | **PARTIAL（單元／Parser／UI）** / **NOT TESTED（更新版實車 Maps）** | 融合引擎、偏航跨來源清除、繁簡英解析與距離基準皆已實作並測過；API 29 預載 Maps `10.16.7` 受阻於 Google 強制升級牆（`maps.gstatic.com/gmm/upgrades/index.html`） |
| **路名放大** | T09 | **BLOCKED（獨立 Maps 路名）** / **PASS（右面板 100–200%）** | 原版 Maps 無獨立路名 API；右側原生面板 100–200% 已驗證，同路線實拍待 Tab S9 |
| **響應式與懸浮卡** | T10 / T16 | **PASS（Robolectric 12＋API 29 9 圖）** / **NOT TESTED（實體 Tab S9 / S25U）** | 全解析度與 3 窄分割窗格第 1 轉彎免捲動可見；API 29 `SYSTEM_ALERT_WINDOW` 活體渲染與清除 PASS |
| **抵達返回與誤判防護** | T11 / T12 / T13 | **T12 PASS（單元）**、**T11/T13 PARTIAL** / **NOT TESTED（實車）** | 嚴防通知消失／紅燈／偏航誤判；Android 公開 API 無法強行關閉 OS 分割容器；第二筆任務重用已於 API 29 實證 |
| **BLE／BAL／音訊／效能** | T14 / T15 / T18 / T19 | **T14/T15/T19 PARTIAL**、**T18 NOT TESTED** | BLE v2 單元 14/14 PASS；API 29 待機 `TOTAL PSS = 54,840 KB (~53.6 MB)`、`WebViews = 0`（僅模擬器基準）；實體 Android 10 車機與飛航／通話共存待測 |
| **公開與匿名 OTA** | T20 | **公開與匿名 HTTP PASS** / **實機 OTA NOT TESTED** | `b60184d` 轉公開後 `env -i curl` 匿名下載雙端 APK、`sha256sum` 與簽章 100% 吻合；**App 內實機 OTA 尚未驗證** |

> 另保留使用者於 `alpha.5` 實體裝置（S25 Ultra + Tab S9）回報之既有事實：「Google Maps 與 YuaNav 同屏顯示 PASS」、「預設 AA 模式收到目的地自動導航 PASS」（詳見 [YuaNav_alpha.6_Handoff.md](YuaNav_alpha.6_Handoff.md) 第 2 節）。

---

## 6. 核心文件與 ADR 索引

- **歷代 Handoff**：[YuaNav_alpha.4_Handoff.md](YuaNav_alpha.4_Handoff.md)、[YuaNav_alpha.5_Handoff.md](YuaNav_alpha.5_Handoff.md)、[YuaNav_alpha.6_Handoff.md](YuaNav_alpha.6_Handoff.md)
- **公開化審查報告**：[YuaNav_Public_Release_Report.md](YuaNav_Public_Release_Report.md)
- **進度／變更／測試／建置**：[PROGRESS.md](PROGRESS.md)、[CHANGELOG.md](CHANGELOG.md)、[docs/TEST_REPORT.md](docs/TEST_REPORT.md)、[docs/BUILD_AND_ACCEPTANCE.md](docs/BUILD_AND_ACCEPTANCE.md)
- **研究報告**：`docs/research/alpha.2/` ~ `docs/research/alpha.6/`（含截圖；`alpha.6` 有 `01`–`07` 共 7 份專題）
- **ADR 決策索引（001–013）**：
  - `ADR-001` Google Maps 整合邊界與模擬隔離｜`ADR-002` BLE 加密與 LAN 備援｜`ADR-003` 原生 UI 與向量渲染｜`ADR-004` AGPL-3.0-only 合規
  - `ADR-005` Wire Protocol v2 永久配對｜`ADR-006` 持久簽章與 `:updater`｜`ADR-007` R1 SDK 契約與 R3 輔助｜`ADR-008` 隔離式 WebView 與嵌入邊界
  - `ADR-009` BLE Radio OFF/ON 復原｜`ADR-010` Material 3 與四語系｜`ADR-011` Route D AA 橋接與公開更新器｜`ADR-012` `NavigationCoordinator` 與 OHU IPC｜`ADR-013` 原版 Maps 分割主線與融合引擎

---

## 7. 專案紅線與停止條件

1. **優先免 Root、免 ADB、免 Shizuku、免付費 API**。
2. **保留正式 APK 簽章、永久 BLE 配對與匿名 OTA 更新機制**；嚴禁擅自修改授權、公開狀態、`applicationId` 或簽章設定。
3. **不得擅自發布版本**，不得將模擬器、測試資料或 UI 原型冒充實體道路導航成果。
4. **當前停止狀態**：等待使用者回報 `v0.1.0-alpha.6` 實機測試結果（S25 Ultra + Tab S9／實體 Android 10 車機）並下達下一階段正式開發指令，在此之前不得啟動 `alpha.7` 開發。
