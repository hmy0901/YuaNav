# YuaNav 測試、驗收矩陣與實測報告（`v0.1.0-alpha.2`）

> **測試日期**：2026-12-27
> **測試環境**：Debian GNU/Linux 13 (trixie)、Temurin JDK 17.0.21.1、Gradle 9.3.1、AGP 9.1.1、Android SDK Platform 37 (Android 17) & Platform 29 (Android 10)、Robolectric 4.14.1 (API 29)、Android Emulator 37.3.10（無 `/dev/kvm` 存取權，採 QEMU TCG 軟體模擬 + SwiftShader 軟體 GPU）。
> **誠實原則**：嚴格區分「Host JVM / Robolectric 自動化測試」、「Android 10 TCG 軟體模擬器實測」與「待實體硬體驗證（S25 Ultra + Tab S9 / 實體 Android 10 車機）」。絕不將模擬器數據或 CPU microbenchmark 冒充車機 GPU FPS，絕不以模擬模式、原版 Maps Intent 跳轉或通知輔助模式冒充「內建真實 Google 導航」。

---

## 1. 自動化單元、整合、UI 測試與 Release Lint 總覽

執行指令：
```bash
JAVA_HOME=/data/tools/jdk17 ANDROID_HOME=/data/tools/android-sdk \
  ./gradlew test :headunit:assembleRelease :mobile:assembleRelease :headunit:assembleDebug :mobile:assembleDebug --no-daemon
```
執行結果：**35 / 35 自動化測試通過（0 失敗、0 錯誤）**；`lintVitalRelease` 雙端 **PASS**；Release（持久簽章）與 Debug 雙端 APK 全部建置成功。

| 測試套件 | 模組 | 測試數 | 結果 | 驗證重點（既有回歸 + alpha.2 新增） |
| :--- | :--- | :---: | :---: | :--- |
| `ProtocolAndReliabilityTest` | `core-protocol` | 5 | PASS | WireEnvelope v1/v2 編解碼與 CRC-32C 毀損偵測、版本拒收、ECDH P-256 + HKDF-SHA256 SAS 一致性、MITM 竄改、AES-256-GCM AAD 拒收、20-byte 最小 BLE MTU 分片與亂序重組、ACK/重試/LRU 去重/防重放 |
| `PermanentPairingAndReconnectTest` | `core-protocol` | 3 | PASS | **（alpha.2 新增）** Wire Protocol v2 首次一次 SAS + 雙端原子 `PAIR_COMMIT/ACK` 後，同一裝置於 BLE RPA MAC 每次輪換下**連續 10 次靜默重連與加密傳送零 SAS** 且每次會話金鑰不同；未授權／同名冒充／金鑰變更／單端解除配對／竄改 MAC／重放全部 **Fail-Closed**；`BoundedPendingShareQueue` 上限 5 筆、10 分鐘 TTL、重複內容去重 |
| `GoogleMapsLinkResolverTest` | `link-resolver` | 5 | PASS | `maps.app.goo.gl` 展開、`!3d!4d` 精準座標與 `@lat,lng,z` 視角中心嚴格分離、多途經點路線解析、SSRF／網域偽造／HTTP 降級／重導迴圈／超長輸入防護、斷網安全確認 |
| `RouteFilterAndNavigationTest` | `route-filter` | 5 | PASS | 台北市民大道高架橋 `zLevel=+1` / 平面 `zLevel=0` 拓撲過濾（1-hop 顯示、下方平面不誤判相鄰、隔 2–3 街路名隱藏、沿途商家顯示）、不完整拓撲降級、2D 標籤防碰撞、GPS 遺失／斷網續航／偏航重規劃、下下個轉彎距離基準（`FROM_NEXT_TURN`）、1,000 影格純 CPU 管線微基準 |
| `GeoMathAndResilienceTest` | `navigation-core` | 2 | PASS | Haversine 與局部公尺投影精度、亂序過期 GPS 時間戳記忽略 |
| `BackendAdaptersTest` | `backend-adapter` | 4 | PASS | 官方 `google.navigation:` 與 Maps URLs Intent 產生、ToS §3.2.3 Routes API 防護、Polyline 解碼、**（alpha.2 強化）** R3-B「Google Maps 輔助模式」繁中（`350 公尺左轉`）/英文解析、45 秒過期判定與不捏造缺漏欄位、**（alpha.2 新增）** R1-A `GoogleNavigationSdkMapper` `NavInfo` -> `NavigationSnapshot` 映射契約 |
| `FrameMetricsTrackerTest` | `map-renderer` | 1 | PASS | FPS 滑動視窗計算、平均／峰值耗時、掉幀統計 |
| `BlePermissionMatrixTest` | `transport-ble` | 1 | PASS | Android 10 (API 29) 與 Android 17 (API 37) BLE Central / Peripheral 權限矩陣 |
| `LanFallbackIntegrationTest` | `transport-lan` | 1 | PASS | **（alpha.2 升級）** 本機真實 TCP Loopback：Wire v2 首次一次 SAS 配對 + **連續 3 次靜默自動重連加密傳送** + 未授權攻擊者連線拒絕 + Android 17 `ACCESS_LOCAL_NETWORK` 權限檢核 |
| `GitHubUpdaterAndVerifierTest` | `updater` | 4 | PASS | **（alpha.2 新增）** SemVer 2.0 prerelease 排序與 Stable/Beta 頻道過濾、Private Release API 檢查與 401/403 錯誤處理、跨主機重導剝除 `Authorization` 標頭、SHA-256 損毀檔拒絕、APK `applicationId` / 降級 `versionCode` / 跨簽章憑證不符全部拒絕 |
| `HeadunitMultiResolutionUiTest` | `headunit` (Robolectric API 29) | 3 | PASS | Android 10 下驗證 **1024×600（繁中）**、**1280×720（繁中）**、**1920×720（英文）**：零 WebView、**預設啟動乾淨 `IDLE` 待命（非模擬）**、使用者明確啟動模擬後顯示永久「模擬導航 / SIMULATED NAVIGATION」標示、65/35 分割、右側四段順序、繁中／英文長道路名雙行防裁切與大字體驗證 |
| `MobileShareIntentTest` | `mobile` (Robolectric API 29) | 1 | PASS | Android 10 接收 `Intent.ACTION_SEND` 原樣保留繁中文字與原始 `maps.app.goo.gl` URL、自動傳送開關與預設車機狀態檢核 |

---

## 2. 完整驗收矩陣（T01–T15）

狀態定義：`PASS`（於本機／模擬器完整通過）、`PARTIAL`（本機協定／單元或模擬器通過，但仍須實體裝置驗證最後一哩）、`BLOCKED`（受官方條款、商業授權、帳單或作業系統限制阻塞）、`NOT TESTED`（無對應實體硬體，保留待實機驗收）。

| ID | 驗收項目 | 狀態 | 測試環境 | 測試步驟摘要 | 預期 vs 實際結果 | 證據 |
| :---: | :--- | :---: | :--- | :--- | :--- | :--- |
| **T01** | 回歸原有 27 項與既有手機分享、短網址解析、加密通訊、LAN、渲染器測試 | **PASS** | Host JVM + Robolectric API 29 | 執行 `./gradlew test --no-daemon` | 預期 0 退步；實際 35/35 全過（原有 27 項全數通過且新增 8 項） | Gradle 測試報告（12 套件 0 failures） |
| **T02** | 首次 SAS 一次，之後同一裝置連續分享 10 次無重新配對 | **PARTIAL** | Host JVM 協定測試（PASS）+ 真實本機 TCP（PASS）；**實體 S25 Ultra + Tab S9 BLE 待驗收** | `PermanentPairingAndReconnectTest` 模擬每次輪換 RPA MAC 並連續 10 次靜默重連；`LanFallbackIntegrationTest` 驗證連續 3 次靜默傳送 | 協定與持久化層 10/10 靜默重連成功、0 次重複 SAS、每次衍生全新前向保密會話金鑰；實體 BLE 射頻層待 S25 Ultra + Tab S9 實測 | `core-protocol/.../PermanentPairingAndReconnectTest.kt`、`transport-lan/.../LanFallbackIntegrationTest.kt` |
| **T03** | App 重啟、程序死亡、BLE 斷線／恢復、兩端重開機後可信任配對持久化 | **PARTIAL** | Host JVM（獨立重建 client/server 狀態機讀取持久 store）+ Android Keystore `commit()` 同步寫入；**實體雙端重開機待驗收** | 重建 `MobilePairingAndAuthClient` 與 `HeadunitPairingAndAuthServer` 實例並使用已持久化的 `masterPairKey` + `LocalDeviceIdentityStore` | 狀態機重建後可不經 SAS 完成靜默雙向驗證；實際 Android 強關與重開機後 BLE 重新掃描待 S25 Ultra + Tab S9 實測 | `AndroidKeystorePeerStore.kt`、`LocalDeviceIdentityStore.kt`、`PermanentPairingAndReconnectTest` |
| **T04** | 未授權裝置、同名冒充、重放、竄改、金鑰更換、單端解除配對皆安全處理 | **PASS** | Host JVM + 真實本機 TCP Loopback | 執行冒充同 `peerIdentityId` 但錯金鑰、未授權裝置、重放舊 `SESSION_AUTH_INIT`、竄改 `MAC`/`AAD`、單端刪除信任後重連 | 全部情境皆嚴格 **Fail-Closed** 回傳 `AUTH_REJECTED` 並要求重新執行一次 SAS，無任何靜默繞過 | `PermanentPairingAndReconnectTest`、`ProtocolAndReliabilityTest`、`LanFallbackIntegrationTest` |
| **T05** | 預設車機自動傳送、多車機選擇、ACK、逾時／取消／重送去重 | **PARTIAL** | Host JVM + Robolectric API 29；**實體雙機互動待驗收** | 驗證 `BoundedPendingShareQueue` 上限 5 筆／10 分鐘 TTL／去重、`MobileShareIntentTest` 自動傳送與非預設多車機不猜測、加密 ACK 後才回報成功 | 自動化測試全數通過；實際手機從 Google Maps 分享並等待平板加密 ACK 待 S25 Ultra + Tab S9 實測 | `PendingShareQueue.kt`、`MobileMainActivity.kt`、`MobileShareIntentTest.kt` |
| **T06** | Google Maps 原始分享連結傳輸、精確目的地解析及 Intent 備援回歸 | **PASS** | Host JVM + Robolectric API 29 | `GoogleMapsLinkResolverTest`（5 項）+ `BackendAdaptersTest`（Intent URI 與多途經點）+ `MobileShareIntentTest` 原樣連結保留 | 原始短網址與文字完整無改寫、`!3d!4d` 與 `@lat,lng` 嚴格分離、SSRF 阻擋與官方 `google.navigation:` Intent 正確產生 | `GoogleMapsLinkResolverTest`、`BackendAdaptersTest` |
| **T07** | YuaNav 內實際取得 Google 真實導航資料並顯示導航畫面（第 6.2 節嚴格驗收） | **BLOCKED** | 2026-12-27 官方條款覆核 + R1-A 契約原型 + R3-B 輔助模式 | 依第 6.2 節逐項審查 R1-A（Navigation SDK）、R1-B（Maps SDK + Routes API）、R2（公開 Tiles/Embed）、R3（Intent/通知/VirtualDisplay） | **受授權／帳單阻塞未達標**：R1-A 需商業授權、信用卡帳單與 AGPL 專有連結例外；R1-B 屬 ToS 明文禁止；R3-C 被 Android 10 禁止。已完成 R1-A 停用原型與 R3-B 強化輔助模式，**誠實宣告本版未完成內建真實 Google 導航** | `docs/research/alpha.2/01-google-navigation-integration-routes.md`、`ADR-007`、`GoogleNavigationSdkContract.kt` |
| **T08** | 真實路線進度、下一個及下下個轉彎資料可用性、ETA、偏航重算及導航結束 | **BLOCKED**（真實 Google）／**PASS**（核心模型與 R1-A 映射） | Host JVM | 驗證 `NavigationCore` 狀態機（進度／偏航／結束）與 `GoogleNavigationSdkMapper`（`remainingSteps[0]` -> 下下個轉彎）；R3-B 通知模式對缺漏欄位輸出 `null` | 領域狀態機與契約映射通過；因 T07 阻塞，尚無實車真實 Google 導航串流實測 | `RouteFilterAndNavigationTest`、`BackendAdaptersTest` |
| **T09** | 手機關螢幕、BLE 中斷後車機獨立導航；電話／媒體共存不依賴 AA | **NOT TESTED**（實機）／設計與權限靜態驗證 **PASS** | 程式碼靜態審查（零 HFP/A2DP/AVRCP API、零 AA 依賴） | 確認車機收到連結後完全獨立於手機運作，不綁定 BLE 維持導航；待 S25 Ultra + Tab S9 與實體車機實測關螢幕與通話共存 | 程式碼確認零通話／媒體音訊介入；實體電話／媒體共存列入驗收手冊第 3 節步驟 6 與 HU-02 | `BleHeadunitGattServer.kt`、`docs/BUILD_AND_ACCEPTANCE.md` |
| **T10** | 真實資料失效、GPS／網路中斷、過期命令與導航狀態恢復 | **PASS**（本機與模擬器） | Host JVM + Android 10 Emulator | 驗證 GPS 逾時遺失降級、不完整拓撲降級、R3-B 通知 45 秒過期自動清除與 `onNotificationRemoved()` 清除、啟動乾淨 `IDLE` 不自動退回模擬導航 | 皆誠實顯示未知／失效狀態且絕不悄悄切換模擬導航；Android 10 模擬器斷網不崩潰 | `RouteFilterAndNavigationTest`、`BackendAdaptersTest`、`HeadunitMainActivity.kt` |
| **T11** | API 29 模擬器與 API 37（或現有手機／平板 OS）權限、背景服務、BAL、多解析度 | **PARTIAL** | Android 10 (API 29) 模擬器 + Robolectric API 29；**實體 Android 15–17 裝置待驗收** | 於 Android 10 模擬器實裝 Release 與 Debug APK、啟動車機前景服務與手機 `ACTION_SEND`；Robolectric 驗證 1024×600 / 1280×720 / 1920×720；單元測試驗證 API 29/37 權限矩陣 | API 29 模擬器兩端 APK 零崩潰啟動（車機 PSS 38.6 MB、WebViews: 0），三解析度通過；實體 S25 Ultra / Tab S9 系統權限彈窗待實機確認 | 見下方第 3 節模擬器實測紀錄、`BlePermissionMatrixTest`、`HeadunitMultiResolutionUiTest` |
| **T12** | 原生 UI 日夜、繁中／英文、大字與渲染效能、模擬資料醒目標示 | **PARTIAL** | Robolectric API 29 + Host JVM（純 CPU 管線）；**實體車機硬體 GPU FPS 待驗收** | 驗證繁中／英文長道路名雙行不裁切、特大字體、日夜切換、手動啟用模擬才出現永久紅底「模擬導航」標示 | UI 佈局與狀態誠實標示全數通過；純 CPU 前處理管線 `0.253 ms/frame`，但**絕不冒充車機真實 GPU 15–30 FPS**（見第 3 節） | `HeadunitMultiResolutionUiTest`、`RouteFilterAndNavigationTest` |
| **T13** | APK 版本、簽章、更新相容性、同簽章升級後配對及設定仍保存 | **PASS**（簽章與原地升級機制）／**PARTIAL**（實機配對資料保留待確認） | `apksigner verify` + Android 10 (API 29) 實機模擬器 `pm install` | 驗證 Release 憑證指紋 `E6:D5:86:...`、`versionCode=2`；於 Android 10 實測：(1) 跨簽章（alpha.1 debug -> alpha.2 release）被系統正確拒絕；(2) 同簽章（alpha.1 debug -> alpha.2 debug-transition）雙端 `pm install -r` 成功原地升級至 `versionCode=2` | 跨簽章拒收、同簽章原地覆蓋與 Release 乾淨安裝全數實測通過；從 alpha.2 release 升級至未來 alpha.3 release 保留配對機制就緒 | 見下方第 3、4 節實測輸出 |
| **T14** | GitHub Private updater 權限、Stable/Beta、損毀或錯簽章拒絕、取消及手動備援 | **PASS**（本機整合與安全驗證）／**PARTIAL**（連真實 GitHub Private Release 待實機驗證） | Host JVM + MockWebServer/Unit 測試 | 驗證 SemVer 2.0 排序、Stable/Beta 過濾、跨主機重導剝除 `Authorization` 標頭、SHA-256 損毀檔拒收、錯誤 `applicationId` / 降級 `versionCode` / 錯簽章憑證拒收、無 PAT 顯示手動下載備援、導航進行中封鎖更新提示 | 4/4 自動化測試全數通過；以實體裝置搭配唯讀 Fine-grained PAT 連 `hmy0901/YuaNav` Private Release 列為使用者驗收項目 | `updater/.../GitHubUpdaterAndVerifierTest.kt`、`GitHubPrivateUpdater.kt`、`ApkIntegrityVerifier.kt` |
| **T15** | Android 10 真車機 BLE MCU、HFP/A2DP/AVRCP、30 分鐘 GPS、GPU FPS／記憶體／斷電恢復 | **NOT TESTED** | 無實體 Android 10 車機硬體 | 保留於實體車機專項驗收清單（HU-01 ~ HU-03） | 尚未於實體車機硬體實測，不以 Tab S9 或軟體模擬器結果替代 | `docs/BUILD_AND_ACCEPTANCE.md` 第 4 節 |

---

## 3. Android 10 (API 29) 模擬器實測紀錄

- **硬體／模擬限制誠實說明**：本開發環境無 `/dev/kvm` 權限，Android 10 (`x86_64`, API 29) 模擬器係以 QEMU TCG 純軟體模擬 CPU + SwiftShader 軟體 GPU 執行。因此本報告僅引用其**安裝、簽章相容性、程序啟動穩定度、記憶體（PSS）與零 WebView 階層驗證**，**絕不**以軟體模擬器 `gfxinfo` 或純 CPU microbenchmark 宣稱實體車機達成 15–30 FPS。
- **實測項目與原始結果**：
  1. **跨簽章覆蓋保護驗證（`alpha.1-debug` -> `alpha.2-release`）**：Android 10 `pm install -r` 正確回傳簽章不相容拒絕（`CROSS_SIGNER_REJECTED=PASS`），符合 Android 安全模型，因此文件中明確告知使用者首次遷移至 Release 簽章必須先手動解除安裝 `alpha.1`。
  2. **同簽章原地升級驗證（`alpha.1-debug` -> `alpha.2-debug-transition`）**：
     - `com.yuanav.mobile`：`versionCode=1 (0.1.0-alpha.1)` → `pm install -r` → **`Success`**，`versionCode=2 minSdk=29 targetSdk=37 versionName=0.1.0-alpha.2`。
     - `com.yuanav.headunit`：`versionCode=1 (0.1.0-alpha.1)` → `pm install -r` → **`Success`**，`versionCode=2 minSdk=29 targetSdk=37 versionName=0.1.0-alpha.2`。
  3. **正式 Release 簽章 APK 乾淨安裝與啟動驗證**：
     - `yuanav-headunit-v0.1.0-alpha.2-release.apk`：安裝成功（`versionCode=2`, `minSdk=29`, `targetSdk=37`），啟動 `HeadunitMainActivity` 後程序存活（`pid 3614`），零 Fatal Exception。
     - `dumpsys meminfo com.yuanav.headunit`（乾淨待命狀態 `IDLE`）：
       - **TOTAL PSS**：**`39,506 KB`**（約 **38.6 MB**，較 alpha.1 啟動即跑模擬的 52.1 MB 更輕量）
       - **Native Heap**：`16.2 MB`、`Dalvik Heap`：`2.0 MB`
       - **Views**：`60`、**`WebViews: 0`**（由 Android 作業系統確認零 WebView）
     - `yuanav-mobile-v0.1.0-alpha.2-release.apk`：安裝成功，透過 `am start -a android.intent.action.SEND -t text/plain` 啟動 `MobileMainActivity` 正常存活（`pid 3659`），零 Fatal Exception。

---

## 4. 交付產物、憑證指紋與 SHA-256 校驗碼

所有 APK 均經 Android SDK `apksigner verify --print-certs` 驗證簽章有效，並經 `sha256sum -c SHA256SUMS.txt` 全數核對一致：

| 交付產物 | 本機暫存路徑（不納入 Git） | 大小 | `applicationId` / 版本 | 簽章憑證 SHA-256 指紋 | 檔案 SHA-256 | 適用升級方式 |
| :--- | :--- | :---: | :--- | :--- | :--- | :--- |
| **車機端正式簽章包（主力）** | `dist/v0.1.0-alpha.2/yuanav-headunit-v0.1.0-alpha.2-release.apk` | 13 MB | `com.yuanav.headunit` (`versionCode=2`, `0.1.0-alpha.2`) | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `47392284a2cd2562e9200526241c3576c9eb97e38ef126179e6b8b474acfeb7d` | 首次由 `alpha.1` 升級須先手動解除安裝 `alpha.1`；之後所有正式版皆可**原地更新保留配對** |
| **手機端正式簽章包（主力）** | `dist/v0.1.0-alpha.2/yuanav-mobile-v0.1.0-alpha.2-release.apk` | 12 MB | `com.yuanav.mobile` (`versionCode=2`, `0.1.0-alpha.2`) | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` | `5c97fb651c9a8b50481d51dd3bd10af269282e3006440218321c89e3e5563564` | 同上（首次由 `alpha.1` 升級須先解除安裝 `alpha.1`；之後可原地更新） |
| **車機端開發過渡包（比對用）** | `dist/v0.1.0-alpha.2/yuanav-headunit-v0.1.0-alpha.2-debug-transition.apk` | 15 MB | `com.yuanav.headunit` (`versionCode=2`, `0.1.0-alpha.2`) | `1E:E0:DB:AA:58:26:46:9B:F9:DA:42:18:E7:F4:D6:4E:AB:E4:32:D9:B0:6D:99:2D:63:64:29:17:16:71:FF:B8` | `9b41ea0740e258184e03a282a0b81f2d6983e7ef0ab1ed33c7d59cb3362722ac` | 與 `alpha.1` 同本機 debug 簽章，可直接覆蓋 `alpha.1`（已於 API 29 實測通過）；非長期主力包 |
| **手機端開發過渡包（比對用）** | `dist/v0.1.0-alpha.2/yuanav-mobile-v0.1.0-alpha.2-debug-transition.apk` | 15 MB | `com.yuanav.mobile` (`versionCode=2`, `0.1.0-alpha.2`) | `1E:E0:DB:AA:58:26:46:9B:F9:DA:42:18:E7:F4:D6:4E:AB:E4:32:D9:B0:6D:99:2D:63:64:29:17:16:71:FF:B8` | `e4e62970131a52d03d112bc997a2d7c1d3dee3a521889288c37325a88da80c0f` | 同上（與 `alpha.1` 同簽章原地覆蓋測試用） |
| **校驗清單** | `dist/v0.1.0-alpha.2/SHA256SUMS.txt` | 450 B | — | — | 內含上述 4 支 APK SHA-256 | 供手動核對與 `:updater` 驗證 |
