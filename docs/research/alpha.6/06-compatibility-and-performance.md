# YuaNav `v0.1.0-alpha.6` 研究報告 06：多尺寸相容性、Android 10/17 驗證與效能基準

> **研究日期**：2026-12-29
> **重要聲明**：本報告嚴格區分 **Host JVM / Robolectric 單元測試**、**Android 10 (API 29) QEMU TCG + SwiftShader 模擬器實測** 與 **未接入之實體車機／Tab S9／S25 Ultra 硬體**。**模擬器效能數據絕不冒充實體車機 30 分鐘硬體效能！**

---

## 1. 全 14 模組自動化測試與雙端 Release Lint 驗證

執行指令：
```bash
./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease \
  :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```
執行結果：**75 / 75 通過（20 個測試套件，0 失敗、0 錯誤、0 略過）**，雙端 `lintVitalRelease` 零錯誤通過（較 `alpha.5` 64 項擴增 +11 項新測試）：

| 新增／擴充測試套件 | 模組 | 測試數 | 驗證重點 |
| :--- | :--- | :---: | :--- |
| `NavigationGuidanceFusionEngineTest`（新增） | `:navigation-core` | 3 | Session 隔離、monotonic TTL 過期、1–3 路口序列一致性、偏航立即跨來源清除 2/3 轉彎、方向衝突降級、OCR 禁止單獨產出轉彎與覆蓋原生來源、`currentRoad` 不冒充下一條路 |
| `NavigationCoordinatorTest`（擴充 5→7） | `:navigation-core` | 7 | Maps-first 預設自動啟動、冪等防重送、分割／全螢幕降級、BAL 阻擋發送可操作啟動通知、抵達倒數返回與取消、無明確抵達事件絕不誤判、AA 實驗模式獨立回歸 |
| `MapsGuidanceParsersTest`（新增） | `:backend-adapter` | 2 | 繁中／簡中／英文導航通知（含圓環出口優先於匝道、顯式「接著／Then」第 2 轉彎、ETA、非導航過濾）＋被動無障礙主橫幅／接著副標／停車步驟列表（`FROM_PREVIOUS_TURN`）／目前道路／忽略探索畫面 |
| `HeadunitBridgeAndEnvironmentTest`（更新） | `:backend-adapter` | 3 | Maps-first 主線環境推薦（有 GMS+Maps 即免 AA/OHU）＋獨立 `aaExperimentalAvailable` 旗標＋Channel 10 回歸 |
| `YuaNavAppearanceStoreTest`（擴充 1→2） | `:ui-core` | 2 | `alpha.5 → alpha.6` 一次性 schema v6 遷移（舊 `AA_SELF_MODE` 遷至 `GOOGLE_MAPS_NATIVE`、保留所有其他設定、使用者手動切回 AA 後重啟不再覆蓋） |
| `HeadunitMultiResolutionUiTest`（擴充 9→12） | `:headunit` | 12 | 原 9 項全解析度＋新增 **3 項真實窄分割右窗格場景**（`448×720`、`512×800`、`320×480`）：驗證左側自動隱藏、**第 1 轉彎免捲動完整可見**、3 轉彎呈現與偏航即時清除、設定頁 AA 實驗區預設收合 |

---

## 2. 多解析度與分割視窗防裁切實測（T10）

### 2.1 Robolectric API 29 全尺寸矩陣（12 / 12 PASS）
已於 `HeadunitMultiResolutionUiTest` 實測並透過視窗座標與可見度斷言確認零裁切：
- **車機寬屏**：`800×480`、`1024×600`、`1280×720`、`1280×800`（Tab S9 橫向）、`1920×720`（超寬）、`1920×1080`（1080p）
- **手機雙向（Headunit APK 跑於手機）**：`412×915 dp`（S25 Ultra 直向主畫面＋設定頁）、`915×412 dp`（S25 Ultra 橫向）
- **真實窄分割右窗格（200% 大字＋長繁中路名）**：
  - `448×720 dp`（1280×720 之 35% 右半分割）：`mapContainer = GONE`、第 1 轉彎免捲動完整留於可視高度內、3 轉彎完整呈現、偏航後立即隱藏第 2/3 轉彎；
  - `512×800 dp`（Tab S9 1280×800 之 40% 右半分割）：同上 PASS；
  - `320×480 dp`（800×480 極窄 40% 右半分割）：自動收合次要卡片、優先保留第 1 轉彎免捲動完整可見 PASS。

### 2.2 Android 10 (API 29) GMS 模擬器視覺實拍（`docs/research/alpha.6/screenshots/`）
所有截圖皆採純測試情境且驗證 `meta_chunks=[]`（零 EXIF / 個人定位 / 個人資訊）：

| 截圖檔名 | 實測解析度 / 情境 | 視覺查核重點 |
| :--- | :--- | :--- |
| `01_standby_maps_first_1280x720.png` | `1280×720` 待機（淺色） | Maps-first 主 CTA、顯示 `GMS / Maps: 10.16.7`、`Nav Notification Access: Granted (Primary)`、`Passive Accessibility: Off (Optional)`，零 AA/OHU 阻塞提示 |
| `02_settings_maps_first_1280x720.png` | `1280×720` 車機設定頁 | 預設 `Original Google Maps Split-Screen`、資料來源分組、`v0.1.0-alpha.6 (versionCode 6)`、右側 **Advanced / Experimental AA 預設收合並附誠實聲明** |
| `03_stage_companion_1280x720.png` | `1280×720` 導航舞台（淺色） | `Primary · Original Google Maps Split-Screen (No AA / No OHU)`、誠實單視窗提示、右側平靜 `Waiting for Live Guidance`（零偽造路名／距離） |
| `04_backup_overlay_live_1280x720.png` | `1280×720` T16 備援懸浮卡 | 實證 `SYSTEM_ALERT_WINDOW` 活體渲染大字懸浮卡（`YuaNav` 返回鍵＋`×` 關閉鍵＋過期自動清除提示），關閉後驗證 `OVERLAY_CLEANLY_REMOVED` |
| `05_stage_dark_200pct_1280x720.png` | `1280×720` 低眩光深色座艙 200% | 深色配色 `#0B1016` / `#131B24` 與 200% 標示零裁切 |
| `06_real_split_maps_left_yuanav_right_1280x720.png` | `1280×720` **真實 Android 10 分割畫面** | 左側 `Stack id=4 [0,0][635,720]` Google Maps（同時誠實揭露預載 `10.16.7` 舊版強制升級牆），右側 `Stack id=2 [645,0][1280,720]` YuaNav 自動切入純右窗格模式並實時回報 `System Split: Maps ~50% / YuaNav 50% (R)`、自動隱藏假比例鈕 |
| `07_small_headunit_800x480_200pct.png` | `800×480` 小車機 200% 深色 | 4 大主按鈕與右側面板免捲動完整可見；誠實記錄最底兩項文字連結（`Accessibility`/`Road-Label Guide`）於 480dp 高度下位於左側 `ScrollView` 底部可捲動區（不影響任何導航核心資訊） |
| `08_phone_portrait_411x914dp_200pct.png` | `1080×2400 @ 420dpi` (`411×914 dp`) S25 Ultra 直向比例 200% | 雙列頂列＋純右窗格大字面板零裁切 |
| `09_phone_landscape_914x411dp_200pct.png` | `2400×1080 @ 420dpi` (`914×411 dp`) S25 Ultra 橫向比例 200% | 短高度緊湊雙列頂列＋純右窗格面板零裁切 |

---

## 3. Android 10 (API 29) vs Android 17 (API 37) 相容與效能基準

### 3.1 API 29 模擬器實測數據（嚴格標示：僅為 QEMU TCG + SwiftShader 模擬器基準，非實車硬體）
- **待機記憶體（`dumpsys meminfo com.yuanav.headunit`，`yuanav_api29_gms`）**：
  - **`TOTAL PSS = 54,840 KB (~53.6 MB)`**（較 `alpha.5` `54,737 KB` 僅 +103 KB）
  - **`TOTAL SWAP = 0 KB`**
  - **`WebViews = 0`**（零隱藏 WebView 開銷）
  - **`Activities = 1`、`Views = 158`、`ViewRootImpl = 1`**
- **軟體 TCG 限制紀錄**：本機環境無 `/dev/kvm` 存取權（依安全規則不嘗試提權），模擬器以 `QEMU TCG + SwiftShader` 執行；冷啟動首幀受純 CPU 軟體模擬與 GMS 背景服務競爭影響（`gfxinfo` 軟體渲染幀時長不代表實體 GPU），暖機後穩定運行無 OOM、無崩潰。
- **Android 17 (API 37) 測試邊界**：本專案 `compileSdk = 37`、`targetSdk = 37`，已完成 API 37 編譯期與 `lintVitalRelease` 檢查、API 30+ `WindowMetrics`、API 34–37 BAL `PendingIntent` 與 `ACCESS_LOCAL_NETWORK`（`:transport-lan`）相容實作；因本機無 KVM 下載／執行 API 37 重型系統映像不具代表性，**實體 Tab S9（Android 17）運行時行為誠實標記為 `NOT TESTED`**，列入精簡實機驗收清單。

### 3.2 實體硬體仍待實測項（標記 `NOT TESTED`）
- 實體 Android 10 副廠車機 30 分鐘連續導航之硬體 GPU FPS、掉幀率、CPU、PSS、散熱與 ACC 熄火冷開機恢復；
- 實體 Tab S9（Android 17）與 S25 Ultra 真實道路導航下之通知更新延遲（ms）、BLE 10 次分享去重、手機飛航 3 分鐘獨立導航及原車藍牙通話／音樂共存。
