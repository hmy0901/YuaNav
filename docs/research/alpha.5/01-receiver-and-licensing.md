# YuaNav `v0.1.0-alpha.5` — P0-A 研究報告 01：合法單 APK 接收引擎可行性與授權閘門

- **研究日期**：2026-12-28
- **上游核實基準**：`https://github.com/andreknieriem/open-headunit`（`main` HEAD `dedd4b1eda79e0e7c4e0ef3797543f99c0b4e26`，`v4.2.2` / unreleased `4.2.3`，GNU AGPL-3.0，保留 Michael A. Reid 2011–2015 `AGPL-3.0-or-later` 版權鏈）
- **核心結論（誠實揭露）**：
  - **單一 YuaNav 車機 APK 內建合法真實 Android Auto 接收引擎（路線 A / B，T04）**：**`BLOCKED`**。阻塞原因為 **Google Automotive Link (GAL) mTLS 接收端憑證與商業 OEM 授權邊界**，而非缺少技術函式庫。
  - **YuaNav 前景內單視窗跨 App 嵌入外部 AA 畫面（T05 純單視窗）**：**`PARTIAL`**。Android 10+ 封鎖非特權跨 UID `VirtualDisplay`，且上游 Open Headunit 唯一跨進程視訊輸出（`NetworkStreamOutput`）綁定 `0.0.0.0:5000`（暴露至 LAN）且屬單向無觸控之輔助顯示串流，不符合安全與互動要求。
  - **本輪合規最高階實作（路線 C + E 升級）**：結合上游 `dedd4b1eda79` 公開正式契約：
    1. `ACTION_START_SELF_MODE` / `ACTION_CONNECT`（`127.0.0.1`）搭配 **`no_ui=true`** 避免外部 App 強搶全螢幕；
    2. 利用 `AapProjectionActivity`（`android:exported="true"`, `android:resizeableActivity="true"`）支援 **`FLAG_ACTIVITY_LAUNCH_ADJACENT` 分割並排協作**，讓真實 Google Maps AA 畫面與 YuaNav 大字 Channel 10 面板於支援多視窗之平板／車機同時可見；
    3. 串接上游公開 **`ACTION_GET_SETTINGS` / `ACTION_SET_SETTINGS` / `ACTION_SET_NIGHT_MODE` / `ACTION_QUERY_STATE`**（須使用者於 Open Headunit 開啟 *Allow external configuration*，絕不讀寫他 App 私有儲存）；
    4. 徹底修復備援 `LargeFontNavigationOverlayService`（API 30+ `WindowContext` + Foreground Service + 內建 Channel 10 接收器），但誠實標示仍屬外部協作備案，**絕不宣稱已達單 APK**。

---

## 1. 官方來源與實源核實清單

| 編號 | 來源與核實對象 | URL / 檔案 | 查閱日期 | 關鍵核實結論 |
| :---: | :--- | :--- | :---: | :--- |
| S1 | Android Auto Protocol (AAP) 與 Google Automotive Link (GAL) mTLS 認證架構 | Google Automotive Partner Programs / 公開協定分析（見 `AapSslContext.kt`, `SingleKeyKeyManager.kt`） | 2026-12-28 | AA 發送端（`gearhead`）為 TLS Server、接收端為 TLS Client；`gearhead` 強制要求接收端出示由 **Google Automotive Link Root CA** 簽發之憑證鏈。Google **未提供**公開開發者／開源接收端 SDK 或公開可授權之 mTLS 用戶端憑證，僅限簽約 OEM / Tier-1 經 3PL 認證配發。 |
| S2 | Open Headunit 上游 `SingleKeyKeyManager.kt` & `res/raw/{cert,privkey}` | `https://github.com/andreknieriem/open-headunit` (`dedd4b1eda79`) | 2026-12-28 | `res/raw/cert` + `res/raw/privkey` 實測為 `O=Google-Android-Reference` / `issuer=O=Google Automotive Link`（2014–2044）參考憑證私鑰。依本專案硬性安全與合規紅線，**嚴禁複製、擷取、建置期下載、要求使用者匯入或經外部代理轉送該私鑰**，亦不得以自簽測試憑證冒充真實 Google 互通。 |
| S3 | Open Headunit `:contract` 模組與 `AutomationReceiver.kt` / `AutomationEffectRunner.kt` | `contract/README.md`, `HeadUnitIntent.kt`, `SettingsBackupManager.kt` | 2026-12-28 | 上游已原生提供公開控制命令（`ACTION_START_SELF_MODE`, `ACTION_CONNECT`, `no_ui`, `ACTION_DISCONNECT`, `ACTION_SET_NIGHT_MODE`, `ACTION_QUERY_STATE`, `ACTION_RESTART_AUDIO`）與選用外部組態命令（`ACTION_GET_SETTINGS`, `ACTION_SET_SETTINGS`, `ACTION_RESET_SETTINGS`），且於 `SettingsBackupManager` 明確禁止外部寫入敏感憑證或 `navigation-update-share-packages`。 |
| S4 | Open Headunit `AapProjectionActivity` manifest 屬性 | `app/src/main/AndroidManifest.xml:134-144` | 2026-12-28 | 宣告 `android:exported="true"`, `android:resizeableActivity="true"`, `android:supportsPictureInPicture="true"`, `android:launchMode="singleTask"`；可合法搭配 `no_ui=true` + `FLAG_ACTIVITY_LAUNCH_ADJACENT` 實現與 YuaNav 並排分割顯示。 |
| S5 | Open Headunit 第二螢幕輸出（`SecondScreenHub.kt`, `NetworkStreamOutput.kt`, `AuxDisplayAnnouncement.kt`） | `app/src/main/java/.../secondscreen/` | 2026-12-28 | 雖存在 `Output.NETWORK`（TCP 傳送 `ID_VID2` 原始 Annex-B H.264），但經實源核實有三項硬性不採用理由：(1) `ServerSocket.bind(InetSocketAddress(port))` 綁定 **`0.0.0.0:5000`（暴露至 LAN，違反僅限 loopback 安全原則）**；(2) `AuxDisplayAnnouncement.kt` 明確註記 `ID_INP2` **無任何觸控與按鍵回傳**；(3) 仍需外部安裝 Open Headunit 且設定鍵未納入公開 `SettingsBackupManager`。 |
| S6 | Open Headunit 依賴與授權稽核 | `app/build.gradle.kts`, `app/src/main/jniLibs/`, `LICENSE` | 2026-12-28 | 上游含專有閉源 `com.google.android.gms:play-services-nearby:19.3.0`、預編譯 LGPLv2.1 FFmpeg `.so`、`dev.rikka.shizuku` / `libsu` 與 `res/raw/privkey`。即使上游整體採 `AGPL-3.0`，亦**不可**直接將含 Google 私鑰或閉源二進位之模組併入 YuaNav 公開倉庫。 |

---

## 2. 路線 A–E 可行性閘門矩陣

| 路線 | 說明 | 狀態 | 單 APK？ | YuaNav 前景同屏？ | 關鍵實證與阻塞理由 |
| :---: | :--- | :---: | :---: | :---: | :--- |
| **A** | 在 YuaNav 內合法整合開源接收引擎 | **`BLOCKED`** | 是（目標） | 是（目標） | 無合法公開之 Google Automotive Link mTLS 接收端憑證；禁止夾帶／擷取／代理 Google 參考私鑰；自簽憑證無法通過真實 `gearhead` mTLS 握手。 |
| **B** | 同 APK 獨立模組／進程隔離接收服務 | **`BLOCKED`** | 是（目標） | 是（目標） | 同路線 A；分進程不改變 mTLS 憑證授權要求，且嚴禁打包或靜默安裝外部 Open Headunit APK 冒充單 APK。 |
| **C** | 上游公開正式 IPC／協作介面（Open Headunit `AutomationReceiver` + `NAVIGATION_UPDATE` + `no_ui` 並排分割） | **`PARTIAL`（本版實作）** | **否**（仍需使用者另裝 Open Headunit） | **部分**（支援多視窗裝置可並排；單視窗裝置需賴修復後大字懸浮卡） | 100% 合法零私鑰；可透過正式 `ACTION_GET_SETTINGS`/`ACTION_SET_SETTINGS` 實接常用設定、以 `no_ui=true` + `FLAG_ACTIVITY_LAUNCH_ADJACENT` 並排啟動，並接收真實 Channel 10 結構化導航事件。 |
| **D** | 其他官方受支援 Google 導航前端（Google Navigation SDK / AAOS GAS） | **`BLOCKED`（免費無商業合約條件下）** | 視合約 | 是（商業 SDK） | Google Navigation SDK 屬付費商業授權（須 API Key / 帳單 / 核准）；AAOS GAS 屬車廠商業授權；皆無法於免費開源條件擅自啟用。 |
| **E** | 現有外部 Self-Mode、系統分割畫面、原版 Google Maps Intent 備援 | **`PASS`（穩定備援）** | 否 | 僅分割畫面／懸浮卡 | 完整保留為零依賴備援，絕不當作單 APK 或同視窗內嵌完成證據。 |

---

## 3. 實際所有外部依賴清單（誠實揭露）

1. **原版 Google Maps 模式（使用者主動選擇）**：僅需車機本機官方 **GMS + Google Maps**（零 Open Headunit、零 AA）；抵達自動辨識選用系統通知存取權限。
2. **Android Auto Self-Mode 模式（路線 C 外部協作）**：需車機本機官方 **GMS + Google Maps + Android Auto (`gearhead`)**，以及使用者另行安裝之開源 **Open Headunit (`com.andrerinas.headunitrevived`, GitHub Release)**；欲接收即時導航事件須於 Open Headunit 開啟「Share navigation with apps → YuaNav」，欲由 YuaNav 同步顯示/DPI/效能/音訊設定須開啟「Allow external configuration」。Android 10 (AA 16.4+) 與全版本 AA 17.4+ 冷開機後須使用者手動於 AA 開發人員設定開啟 Headunit Server (`127.0.0.1:5277`)。
