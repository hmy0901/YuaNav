# YuaNav `v0.1.0-alpha.4` — P0 研究報告 02：開源專案核實（Open Headunit / AASDK / AOSP Host / DHU）與路線 A–F 實測矩陣

- **核實日期**：2026-12-27
- **核心目標**：在零修改 Google APK、不偽造受信任 Host 身分、不打包專有私鑰／二進位、嚴守 `AGPL-3.0-only` 之前提下，逐一驗證路線 **A–F**。

---

## 1. 開源參考專案實源核實

### 1.1 Open Headunit（`https://github.com/andreknieriem/open-headunit`）
已於倉外隔離目錄完整複製並建置未修改版本，實測核實如下：

| 項目 | 實源核實結果 |
| :--- | :--- |
| **實際倉庫 / Commit** | `https://github.com/andreknieriem/open-headunit`，HEAD `dedd4b1eda79e0e7c4e0ef3797543f99c0b4e26`（2026-12-25 20:29:42 +0100，`v4.2.2` / unreleased `4.2.3`） |
| **套件名 vs Namespace** | `applicationId = "com.andrerinas.headunitrevived"`；程式與自動化 Action 前綴 `com.andrerinas.openheadunit` |
| **授權與版權鏈** | `LICENSE` 為 **GNU AGPL-3.0**；保留 `COPYRIGHT_MICHAEL_REID_GPLv3AFFERO.txt`（Michael A. Reid 2011–2015 原作 `AGPL-3.0-or-later`）。 |
| **Android 最低 / 目標版本** | `github` flavor：`minSdk = 16`, `targetSdk = 36`, `compileSdk = 36`；`playstore` flavor：`minSdk = 21`；原生 CMake + `ndkVersion = "29.0.14206865"`。 |
| **未修改版本建置實測** | **PASS**：以 JDK 17 + Android SDK + CMake `3.22.1` + NDK `29.0.14206865` 執行 `./gradlew :app:assembleGithubDebug --no-daemon` 成功產出 `com.andrerinas.headunitrevived_4.2.2_debug.apk`（34 MB，66 tasks, `BUILD SUCCESSFUL`）。 |
| **Self-Mode 與 Headunit Server 機制** | 1. **AA < 17.4（Android 11+）**：`SelfLauncherLegacy` 綁定 `127.0.0.1:5288` 並以 `WirelessStartupActivity` 帶 `PARAM_HOST_ADDRESS=127.0.0.1`、`PARAM_SERVICE_PORT=5288`（離線時搭配 Dummy VPN 偽裝 `activeNetwork`）。<br>2. **Android 10 (AA 16.4+) 與全版本 AA 17.4+**：`SelfLauncherV17_4` 直接連線本機 **`127.0.0.1:5277`**（AA 開發人員設定內手動開啟之 `Headunit Server`）。 |
| **影像 / 觸控 / DPI 機制** | 透過 AAP `ServiceDiscoveryResponse` 宣告主顯示器解析度（`800x480` / `1280x720` / `1920x1080` / `2560x1440`）、`margin_width`/`margin_height`、`density`（DPI）與 `pixel_aspect_ratio_e4`；以硬體 `MediaCodec`（H.264/H.265）解碼上 `Surface`，並透過 `ID_INP` 回傳多點觸控與按鍵事件。另有可選 FFmpeg LGPLv2.1 軟解備援。 |
| **導航事件（Channel 10 `ID_NAV`）** | 宣告 `NavigationStatusService`（`ClusterType.ImageCodesOnly`, `minimum_interval_ms=1000`），實際解析 `NavigationClusterStatus` (`0x8003`)、`NextTurnDetail` (`0x8004`)、`NextTurnDistanceEvent` (`0x8005`)、`NavigationState` (`0x8006` 含 `steps[]`、`maneuver`、`road`、`lanes[]`、`destinations[]`) 與 `NavigationCurrentPosition` (`0x8007` 含 `current_road`、`step_distance`、`destination_distances[]` / ETA)。 |
| **公開外部整合契約（`:contract` 模組）** | **重大發現**：Open Headunit 內建公開自動化介面 `AutomationReceiver`（支援 `ACTION_START_SELF_MODE`、`ACTION_CONNECT`、`ACTION_DISCONNECT`、`ACTION_RAISE_PROJECTION`、`ACTION_QUERY_STATE` 與 `headunit://selfmode`），並於 GitHub 版提供使用者於設定勾選之 **Per-Package 導航廣播**（`com.andrerinas.headunitrevived.NAVIGATION_UPDATE`），無須簽章權限繞過即可將結構化轉向、距離、道路、目前道路、目的地、剩餘距離／時間與 ETA 傳遞給指定 App！ |

#### Open Headunit 逐項授權與合規稽核（決定是否能直接搬入 YuaNav 程式碼庫）

| 依賴 / 素材 | 實際內容 / 授權 | 直接內嵌進 YuaNav 公開倉風險評估 |
| :--- | :--- | :--- |
| **`app/src/main/res/raw/cert` + `privkey`** | 實測 `openssl x509`：`subject=C=US, ST=CA, L=Mountain View, O=Google-Android-Reference`，`issuer=O=Google Automotive Link`（2014–2044，SHA-256 `E3:23:CC:6D:D5:2D:1F:2A:...`） | **硬性合規阻塞（禁止搬入 YuaNav）**：此為 Google Reference Headunit/DHU TLS 憑證與**私鑰**。將 Google 專有私鑰直接散布於 YuaNav 公開倉庫違反本專案「不偽造受信任 Host 身分、不散布 Google 專有協定私鑰素材、不繞過認證」原則。 |
| **`com.google.android.gms:play-services-nearby:19.3.0`** | Google Android SDK 專有授權（閉源二進位） | **與嚴格 `AGPL-3.0-only` 衝突**（須刪除或另設例外，YuaNav 不引入）。 |
| **`org.conscrypt:conscrypt-android`** | Apache-2.0 | 與 AGPL-3.0 相容。 |
| **`com.google.protobuf:protobuf-java:3.25.5`** | BSD-3-Clause | 與 AGPL-3.0 相容。 |
| **`org.bouncycastle:bcprov-jdk18on:1.79`** | MIT | 與 AGPL-3.0 相容（僅 CarPlay 需要）。 |
| **`dev.rikka.shizuku` / `libsu`** | MIT / Apache-2.0 | 授權相容，但 YuaNav 不應依賴 Root/Shizuku。 |
| **`FFmpeg` prebuilt `.so` (`app/src/main/jniLibs`)** | LGPLv2.1（含 `COPYING.LGPLv2.1`） | 若引入須提供對應編譯組態與原始碼；YuaNav 優先用 Android 內建硬體 `MediaCodec`，不打包 FFmpeg。 |
| **`:contract` Intent 規格（文字協定／動作常數）** | AGPL-3.0，純公開 Android Intent Action 與 Extra 鍵名，**不含任何私鑰、Google 二進位或 NDK** | **100% 合規可串接**：YuaNav 可在不複製 Open Headunit 核心與私鑰下，透過公開 Intent 契約與使用者自行安裝之外部 Open Headunit 協作！ |

### 1.2 其他公開參考實作核實

| 專案 / 工具 | 來源與授權 | 核實結論 |
| :--- | :--- | :--- |
| **AASDK / OpenAuto** | `f1xpl/aasdk`, `f1xpl/openauto`（GPL-3.0，C++/Qt/Linux） | 實作相同 AAP Protobuf + Channel 0 mTLS 協定；同樣依賴 Google Automotive Link 參考憑證與完整 Android Auto 投影發送端，針對 Raspberry Pi / Linux，不具免 AA 獨立啟動能力。 |
| **Android SDK Desktop Head Unit (DHU 2.0)** | 本機已透過 `sdkmanager "extras;google;auto"` 合法安裝於 `/data/tools/android-sdk/extras/google/auto/`（Android SDK License） | 檢視 `config/*.ini` 確認官方支援 `resolution`、`dpi`、`instrumentcluster = true`（導航儀表板通道）、`playbackstatus`、`location`/`night_mode`/`driving_status` 感測器。Linux 執行檔相依 `libc++.so.1` 且僅供桌機開發測試，**不可作為車機部署 Host**。 |
| **AOSP Automotive App Host** | `packages/apps/Car/Templates/Host`（Apache-2.0，AAOS） | 僅供 AAOS 系統託管公開 `androidx.car.app.CarAppService` 第三方導航 App；因 Google Maps 未實作 `CarAppService`，**無法託管 Google Maps**。 |

---

## 2. 路線 A–F 完整實證比較矩陣

| 路線 | 方案說明 | 狀態 | 是否真正取得 Google Maps AA 車用 UI | 需 AA APK | 需 GMS | 需 Host / 接收端 | 需 Headunit Server | 需發送 + 接收端 | 需 Root / ADB / Shizuku | 需外部設備 | 費用 | 重啟後手動操作 | 授權 / 合規風險 |
| :---: | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- | :--- |
| **A** | 無 AA 發送/接收端，直接啟動 Google Maps 公開車用入口（Vanagon / `UiModeManager` / `GmmCarProjectionService`） | **BLOCKED** | 否（無公開獨立入口） | 否 | 是 | 否 | 否 | 否 | 否 | 否 | 免費 | 無 | 低（但目標元件為專有 Service，無法獨立顯示） |
| **B** | 最小合法 `androidx.car.app` Host + Surface | **BLOCKED**（對 Google Maps） | 否（Maps 未實作 `CarAppService`；僅可跑自有 debug sample） | 否 | 是 | 是（自建 Host） | 否 | 否 | 否 | 否 | 免費 | 無 | 第三方正式 App 會以 `HostValidator` 拒絕未受信任 Host |
| **C** | 在 YuaNav 內部拆分 Open Headunit 最小 AAP 通道（嘗試省略 AA 桌面與非導航通道） | **BLOCKED**（合規 + 協定限制） | 無法省略主 AA 桌面（`ID_VID` 必含 AA 桌面；`ID_VID2` 僅輔助無觸控） | 是 | 是 | 是（內建 AAP） | Android 10 (AA 16.4+) / AA 17.4+ 必開 | 是（本機雙端） | 否 | 否 | 免費 | AA 17.4+ 重啟須重開 Server | **高（硬阻塞）**：需內嵌 `Google-Android-Reference` 私鑰通過 mTLS，違反不偽造 Host 與不散布 Google 私鑰規則 |
| **D** | **車機本機 AA Self-Mode / Loopback（外部合法 Open Headunit 協作橋接，非獨立車用 UI）** | **PARTIAL（技術可行、受 AA 版本與外部安裝條件限制）** | **是（透過本機 AA Self-Mode 投影，非免 AA 獨立介面）** | **是** | **是** | **是（使用者另裝 Open Headunit）** | Android 10 (AA 16.4+) / AA 17.4+ 須手動開 `127.0.0.1:5277` | **是（本機發送 + 本機接收）** | **否** | **否（手機離線可獨立導航）** | **免費** | AA <17.4 (Android 11+) 可自動觸發；AA 17.4+ / Android 10 (16.4+) 重啟須手動重啟 Headunit Server | **低（YuaNav 零私鑰、零專有二進位，純公開 Intent 契約）**；需明確揭露需要 AA + 外部 Open Headunit |
| **E** | AAOS 原生 Google Maps（GAS） | **BLOCKED** | 是（僅限出廠 AAOS+GAS 車機） | 否 | 是（GAS） | AAOS 系統 | 否 | 否 | 不合法移植 | 否 | 商業 OEM 合約 | 無 | **高（禁止移植專有 GAS APK 至一般 Android）** |
| **F1** | OEM 多視窗分割畫面（`FLAG_ACTIVITY_LAUNCH_ADJACENT`）+ 原版 Maps 跳轉備援 | **PARTIAL（Tab S9 已實測通過）** | 否（普通 Google Maps 分割畫面） | 否 | 是 | 否 | 否 | 否 | 否 | 否 | 免費 | 無 | **零風險（完全合規免費備援）** |
| **F2** | `scrcpy` / Shizuku `VirtualDisplay` / Freeform | **BLOCKED（無 Root 重啟失效且非 AA UI）** | 否（僅普通手機版 Maps） | 否 | 是 | 是（ADB/Shizuku） | 否 | 否 | **是（ADB/Shizuku）** | Android 10 重啟須接 PC 重授權 | 免費 | **每次斷電重開皆失效須重授權** | 未獲實體設備授權；Android 15+ 受 `ADD_TRUSTED_DISPLAY` 限制 |

---

## 3. 最小通道與音訊共存（HFP / A2DP / AVRCP）分析結論

依 `open-headunit` (`ServiceDiscoveryResponse.kt`, `AudioSinkAnnouncementPolicy.kt`, `BluetoothAnnouncePolicy.kt`) 原始碼核實：
1. **不可省略之核心通道**：`ID_CTR` (0)、`ID_SEN` (1: `DRIVING_STATUS`, `NIGHT`)、`ID_VID` (2: 主畫面 H.264/H.265)、`ID_INP` (3: 觸控)、`ID_AU2` (5: `SYSTEM` 系統音，省略會遭 AA 斷線)。
2. **可安全停用以避免搶佔車機原生藍牙／音樂之通道**：
   - `ID_BTH`（藍牙通道）：在 Open Headunit 設定「僅地圖語音 / 不宣告藍牙 MAC」時可**完全省略** → AA 停用其電話接管，保留車機原生 **HFP 通話**與 **A2DP/AVRCP 音樂**。
   - `ID_AUD`（媒體音訊通道）與 `ID_AU1`（語音通道）：在 **Self-Mode 迴路**下，`AudioSinkAnnouncementPolicy` 會自動省略兩者，讓 Google Maps 語音直接經 Android 本機音訊混音輸出，避免迴路重複播放與搶佔媒體焦點。
   - `ID_SEN` `LOCATION`：Self-Mode 下省略頭端 GPS 感測器宣告，由車機本機 Android 系統直接提供 GPS 給本機 Google Maps，避免雙重 GPS 回饋迴圈。
   - **限制揭露**：Android 10 以下舊版 AA 若省略 `ID_MIC` 會以 `"No audio/mic"` 中斷連線，且主畫面 `ID_VID` 無法剝除 AA 側邊列／工作列。

---

## 4. 本輪（`v0.1.0-alpha.4`）架構決策

因 **路線 A / B / C / E 均經實證受 Google 專有架構、簽章或 mTLS 憑證合規規則硬性阻塞**，本輪採行最誠實、合規且具備實戰突破價值的 **「分層式導航整合架構」**：
1. **最高階車用 UI 路線（路線 D — 本機 AA Self-Mode 外部協作橋接）**：
   - YuaNav 不夾帶任何 Google 私鑰或專有二進位，透過全新模組化介面 **`HeadunitNavigationBridge`** + **`OpenHeadunitBridge`** 與 **`HeadunitEnvironmentInspector`** 偵測本機 GMS / Maps / AA / Open Headunit / 硬體 `MediaCodec` / WebView 能力。
   - 當手機透過 BLE v2 傳來 Google Maps URL，車機本機解析目的地後，可一鍵以本機 Google Maps 啟動真實導航並自動觸發 Open Headunit Self-Mode（明確標示為「本機 AA Self-Mode 備案，需本機 AA + Open Headunit」，絕不冒充獨立免 AA 車用 UI）。
   - 接收 Open Headunit 公開且經使用者授權之 **`com.andrerinas.headunitrevived.NAVIGATION_UPDATE`**（源自 AA Channel 10 `ID_NAV` 結構化 Protobuf）與 **`SESSION_STATE`** 廣播，將真實結構化導航欄位（下一轉向與距離、目標道路、**目前道路**、目的地、圓環出口編號、總剩餘距離／時間與 **ETA**）即時呈現在車機右側面板，缺漏欄位（如下下轉向、車道引導）誠實標示未知／隱藏，逾時 30 秒或收到 STOP 自動清除。
2. **穩定免費合規備援（路線 F1）**：
   - 保留原版 Google Maps 分割畫面（`FLAG_ACTIVITY_LAUNCH_ADJACENT`）與原版 Maps 跳轉備援；修復 alpha.3 懸浮卡（`ContextThemeWrapper` 與 Main-Looper 執行緒派發缺陷）但不作主線投入；隔離 WebView 預覽僅保留為選用實驗（偵測 Chromium < 100 時主動警告）。
3. **車機橫向 UI 全面重製（P1）**：
   - 針對 alpha.3 車機 UI 失敗回饋，重製為真正低眩光橫向座艙介面：精簡狀態頂列、乾淨待機座艙儀表板（直接呈現環境能力矩陣與單點擊入口）、清晰目的地確認卡、僅顯示真實可用欄位的動態分割面板（全畫面 / 65:35 / 60:40 / 70:30），保留四語系、深淺主題與 100/125/150% 大字。
