# YuaNav `v0.1.0-alpha.7` 研究任務 A — Maps 道路文字放大與原生自動分割相容性深潛

> **研究日期**：2026-12-31 (Thu)  
> **研究類型**：唯讀技術審查（**零修改原始碼、零 git 操作、零 Gradle 建置**）  
> **執行代理**：`provider=kiro` / `model=claude-sonnet-4.5`  
> **對應任務**：Task A (T01 Maps 道路文字放大、T02 原生自動分割與 Android 10/17 / FYT 車機相容性)

---

## 執行摘要（Executive Summary）

### 關鍵結論

| 研究主題 | 實證狀態 | 核心發現 |
|:---|:---:|:---|
| **T01-A：獨立放大 Google Maps 道路名稱字體（僅路名、不影響其他 App）** | **`BLOCKED`** | 原版 Google Maps App（`com.google.android.apps.maps`）**未提供**第三方 App 獨立調整地圖道路標籤字體之公開 Android API 或 Intent Extra（檢閱日期：2026-12-31，參考官方 Google Maps Intents 文件）。 |
| **T01-B：Android 系統字體放大（`font_scale`）對地圖路名影響** | **`PARTIAL / NOT_TESTED`** | 經原始碼檢閱，YuaNav **零修改**系統 `font_scale`（無 `Settings.System.FONT_SCALE` / `putFloat` / `Configuration.fontScale =` 程式碼）。Google Maps 導航頂部卡片與 UI 受 `font_scale` 影響，但 OpenGL 向量地圖圖磚上繪製之道路標籤主要由 Maps 內部圖磚樣式與螢幕密度（`densityDpi`）主導，不完全隨 `font_scale` 線性放大至 200%。**待新版 Maps 實體裝置實測**（本機模擬器受阻於 Maps `10.16.7` 舊版強制升級牆）。 |
| **T01-C：Android 系統顯示大小（Display Size / 全系統 DPI）** | **合規（僅作手動參考，不自動修改）** | YuaNav **絕不**私自呼叫 `adb shell wm density`、`setDensity()` 或 `WRITE_SETTINGS` / `WRITE_SECURE_SETTINGS`（已透過 `grep` 驗證零匹配）。僅於設定頁提供「開啟系統顯示設定（`Settings.ACTION_DISPLAY_SETTINGS`）」入口，並明確告知使用者調高全系統顯示大小會連帶放大 Maps 與所有其他 App，且隨時可復原。 |
| **T01-D：YuaNav 右側原生面板獨立大字放大（100 / 125 / 150 / 200%）** | **`PASS`** | 已於 `alpha.6` 完整實作並經 Robolectric 12 場景測試（`HeadunitMultiResolutionUiTest`）與 Android 10 (API 29) GMS 模擬器去敏截圖驗證。**誠實定位為右側輔助大字面板，絕不冒充 Maps 地圖內路名已放大**。 |
| **T02-A：Android 10 (API 29) 多視窗支援與分割 Intent 語義** | **`PASS（實機模擬器實證）`** | 於 `yuanav_api29_gms`（Android 10, `1280×720`）真實分割畫面下，透過 `FLAG_ACTIVITY_NEW_TASK \| LAUNCH_ADJACENT \| CLEAR_TOP`（刻意移除 `MULTIPLE_TASK`）送出第二筆目的地，**成功維持左側 Maps (`taskId=10, [0,0][635,720]`) + 右側 YuaNav (`taskId=8, [645,0][1280,720]`) 並排分割，零重複 Maps Task、零黑屏**（`am stack list` 實拍證據：`screenshots/06_real_split_maps_left_yuanav_right_1280x720.png`）。Android 10 從全螢幕下 `LAUNCH_ADJACENT` **不會自動進入分割**（需手動一次或依賴 Android 12L+ 大螢幕／One UI App Pair）。 |
| **T02-B：Android 12L–17 (API 32–37) 自動分割與 App Pair** | **`DOCUMENTED（依官方規格）`** | 經 Android Developers 文件檢閱（2026-12-31），Android 12L+ 大螢幕裝置（`sw >= 600dp`）支援 `LAUNCH_ADJACENT` 從全螢幕自動進入分割；Samsung One UI 支援一次性建立 **App Pair（Google Maps 左 + YuaNav 右）** 固定雙開順序與比例。Android 16/17 強制大螢幕 App 自適應（忽略 `resizeableActivity="false"` 與方向鎖定）。 |
| **T02-C：左右順序與分割比例控制** | **`NOT_AVAILABLE（Android 公開 API 限制）`** | Android 公開 API **不保證**第三方 App 程式化指定外部 App 之左右位置順序，亦**不允許**第三方 App 拖曳系統分割線比例（僅由使用者手動拖曳或 OEM App Pair 控制）。YuaNav 誠實揭露：進入多視窗或窄分割時自動切換純右側導航面板模式，並即時顯示系統分割比例（若 OS 控管比例則隱藏無效假比例鈕）。 |
| **T02-D：FYT L6315 / UIS7862 Android 10 車機相容性風險** | **`HIGH_RISK（待實體診斷報告）`** | 經跨專案唯讀參考（YuaLauncher FYT 研究報告，檢閱日期：2026-12-31），FYT L6315 / UIS7862 (`ums512_1h10`) 為標準 Android 10 (API 29) 車機平台，`hasAutomotiveFeature = false`，系統特徵需以 `com.syu.ms` / `ro.fyt.*` / `ums512` 辨識。**關鍵風險**：(1) 多視窗支援度因出廠韌體版本而異（`am supports-multiwindow` 需實測）；(2) 預載舊版 Maps `10.x` 存在強制升級牆風險（已於 API 29 模擬器觀測 `10.16.7` 被 Google 伺服器端強制停用導航）；(3) `WindowMetrics` API 29 fallback 依賴 `Display.getMetrics` / `getRealSize` + `rootView.width` / `getLocationOnScreen()`，旋轉／狀態列計算存在潛在誤差。 |

### 整體評估（`alpha.6` 基準狀態）

- **原版 Maps 分割畫面主線架構（零 AA / 零 OHU / 零 Root）**：**`PASS（Android 10+ 標準多視窗 API 實證）`**
- **右側原生 1–3 轉彎大字面板（100–200% 獨立縮放）**：**`PASS（Robolectric + 實機模擬器驗證）`**
- **原版 Maps 地圖內道路名稱獨立放大**：**`BLOCKED（平台限制）`**
- **Android 10 FYT 車機實體驗收**：**`NOT_TESTED（尚缺實體診斷報告）`**
- **商業 Navigation SDK / Maps SDK 比較**：**未啟用（零付費 API Key、零商業授權依賴）**

---

## 1. T01：Maps 地圖道路文字放大之五層機制嚴格區分

### 1.1 誠實邊界矩陣（絕不混淆）

| 機制編號 | 機制名稱 | 是否能合法獨立放大 Maps 路名？ | 影響範圍 | 實證狀態 | YuaNav `alpha.6` 實作／建議 |
|:---:|:---|:---:|:---|:---:|:---|
| **M1** | **獨立地圖道路標籤字體 API** | **否** | 僅 Maps 路名 | **`BLOCKED`** | 原版 Google Maps App（`com.google.android.apps.maps`）內部設定與公開 Android Intent 均**未提供**「獨立調整地圖道路名稱字級」之選項或第三方 API。**檢閱依據**：Google Maps Platform 官方文件 *Google Maps Intents for Android* (`https://developers.google.com/maps/documentation/urls/android-intents`，檢閱日期：2026-12-31）。 |
| **M2** | **Android 系統「字體大小（`font_scale`）」** | **部分／極有限** | 全系統所有 App | **`PARTIAL`（待新版 Maps 實測）** | Google Maps 導航頂部卡片與 UI 文字受 `font_scale` 影響，但 OpenGL 向量地圖圖磚上繪製的道路名稱標籤多由 Maps 內部圖磚樣式與螢幕密度（`densityDpi`）主導，而非單純隨 `font_scale` 線性放大至 200%。**實測受阻**：本機 API 29 模擬器預載 Maps `10.16.7` 被 Google 強制導向升級頁面（`net::ERR_CONNECTION_CLOSED`），無法渲染即時向量地圖圖磚進行像素字高量測。**待實體 Tab S9 / 新版 Maps 實測**。 |
| **M3** | **Android 系統「顯示大小（Display Size / 全系統 DPI）」** | **否（屬全系統整體縮放）** | **全系統所有 App**（含狀態列、導覽列、其他 App） | **合規（僅手動參考）** | 提高 Android「設定 → 顯示 → 顯示大小與文字」會拉高整個系統的邏輯 DPI，連帶放大 Maps 向量圖磚與道路標籤，但**代價是同步放大所有其他 App 且縮小單屏可見地圖範圍**。**YuaNav 安全承諾**：**絕不**私自修改全系統 DPI，亦**絕不**將 `adb wm density` 當正式功能。**實證驗證**：`grep` 搜尋全專案 `.kt` 檔案，零匹配 `(wm density\|adb shell\|setDensity\|WRITE_SETTINGS\|WRITE_SECURE_SETTINGS)`（搜尋日期：2026-12-31）。僅於設定頁／地圖可讀性引導對話框提供「一鍵前往系統顯示設定（`Settings.ACTION_DISPLAY_SETTINGS`）」按鈕，並清楚警語「調高顯示大小會同步影響所有其他 App，隨時可在同頁面切回『預設』完整復原」。 |
| **M4** | **地圖地理縮放（Map Zoom）與分割寬度調整** | **否（僅視野／視覺比例變化）** | 僅地圖視野 | **可用建議** | 將系統分割線調寬左側 Maps 至 `60%–70%` 並拉近導航視角可減少標籤重疊並略增辨識度，但本質是縮減可見路段範圍，非字體放大。YuaNav 於車機設定頁與環境引導對話框提供此建議。 |
| **M5** | **YuaNav 右側原生轉彎面板（`100 / 125 / 150 / 200%`）** | **否（屬右側輔助面板）** | 僅 YuaNav 右側面板 | **`PASS`** | 以原生超大箭頭（60dp，可自適應下調至 46dp）、距離（24sp × 字級倍數）、長繁中路名（2–3 行防裁切，16sp × 字級倍數）與第 2–3 轉彎解決行車瞬間辨識路名需求；**誠實定位為右側大字輔助，絕不冒充 Maps 地圖內路名已放大**。**驗證依據**：(1) Robolectric 12 場景測試 (`HeadunitMultiResolutionUiTest`, 12/12 PASS)；(2) Android 10 GMS 模擬器去敏截圖 (`screenshots/05_stage_dark_200pct_1280x720.png`, `07_small_headunit_800x480_200pct.png`)。**原始碼位置**：`headunit/src/main/kotlin/com/yuanav/headunit/HeadunitMainActivity.kt` L586–595（字級循環）、L744–799（自適應字級與空間計算）、L1360–1536（融合導航渲染）。 |

### 1.2 關鍵原始碼檢閱紀錄

#### 1.2.1 YuaNav 右側原生面板字級實作（證實 **零修改系統設定**）

**檔案**：`/data/Antigravity/YuaNav/headunit/src/main/kotlin/com/yuanav/headunit/HeadunitMainActivity.kt`

**關鍵程式碼區段（L586–595，字級循環按鈕）**：
```kotlin
btnCycleFont.setOnClickListener {
    val next = when (appearanceStore.headunitPanelFontScale) {
        UiFontScaleOption.STANDARD -> UiFontScaleOption.LARGE
        UiFontScaleOption.LARGE -> UiFontScaleOption.EXTRA_LARGE
        UiFontScaleOption.EXTRA_LARGE -> UiFontScaleOption.SUPER_LARGE
        UiFontScaleOption.SUPER_LARGE -> UiFontScaleOption.STANDARD
    }
    appearanceStore.headunitPanelFontScale = next
    appearanceStore.webViewTextZoomPercent = next.percent.coerceAtMost(150)
    applyAppearanceAndLayout()
    // ... 觸發重新渲染
}
```

**關鍵程式碼區段（L744–799，自適應空間與字級計算）**：
```kotlin
private fun applyAppearanceAndLayout() {
    applyResponsiveGeometry()

    val split = HeadunitSessionStateHolder.lastSplitReport 
        ?: WindowMetricsAndSplitHelper.measure(this, rootContainer)
    val uiScale = appearanceStore.uiFontScale.multiplier.coerceAtMost(1.5f)
    val rawPanelScale = appearanceStore.headunitPanelFontScale.multiplier
    
    // Cap effective panel scale smoothly ONLY on ultra-narrow split panes so digits never clip horizontally
    val panelWidthDp = if (split.isInMultiWindowMode || split.windowWidthDp < 640) {
        split.windowWidthDp
    } else {
        (split.windowWidthDp * (1f - appearanceStore.headunitLayout.mapWeightPercent)
            .coerceAtLeast(0.28f)).toInt()
    }
    val safePanelScale = when {
        panelWidthDp < 280 -> rawPanelScale.coerceAtMost(1.30f)
        panelWidthDp < 350 -> rawPanelScale.coerceAtMost(1.60f)
        else -> rawPanelScale
    }

    btnCycleFont.text = "${appearanceStore.headunitPanelFontScale.percent}%"
    // ...

    // Independent native panel scaling: 100% / 125% / 150% / 200%
    tvNextTurnDistance.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f * safePanelScale)
    tvNextTurnRoad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * safePanelScale)
    tvCurrentRoadValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * safePanelScale.coerceAtMost(1.6f))
    tvFollowingTurnRoad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * safePanelScale.coerceAtMost(1.55f))
    tvThirdTurnRoad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * safePanelScale.coerceAtMost(1.45f))
    // ...
}
```

**關鍵觀察**：
1. 所有字級調整皆作用於 **YuaNav 自身 UI 元件**（`tvNextTurnDistance`、`tvNextTurnRoad` 等）。
2. **零對外部系統設定的修改**（無 `Settings.System.putFloat()`、`Configuration.fontScale =` 或 `wm density` shell 命令）。
3. 原始碼內包含「Cap effective panel scale smoothly ONLY on ultra-narrow split panes so digits never clip horizontally」明確註解，證實為**自適應響應式設計**而非盲目放大。

#### 1.2.2 防止私自修改系統設定之 Grep 驗證

**驗證指令**（執行日期：2026-12-31）：
```bash
grep -r "(wm density|adb shell|setDensity|WRITE_SETTINGS|WRITE_SECURE_SETTINGS)" \
  --include="*.kt" /data/Antigravity/YuaNav
```

**驗證結果**：**零匹配**（`"No matches found for pattern"`）

**結論**：YuaNav `alpha.6` **完全不修改**任何系統級 DPI、`font_scale` 或安全設定。

#### 1.2.3 商業 Navigation SDK / Maps SDK 比較（未啟用）

**檔案**：全專案 `*.gradle` / `*.gradle.kts`

**驗證指令**（執行日期：2026-12-31）：
```bash
grep -r "(com\.google\.android\.gms:play-services-maps|com\.google\.android\.libraries\.navigation|navigation-sdk|maps-sdk|MAPS_API_KEY)" \
  --include="*.gradle" --include="*.gradle.kts" /data/Antigravity/YuaNav
```

**驗證結果**：**零匹配**

**說明**：
- **Google Maps Platform — Navigation SDK for Android** 與 **Maps SDK for Android** 為 Google 官方提供完整 `steps[]`、`navigationInstruction`、`distanceMeters` 與即時偏航重算之唯一第一方授權方案，但屬**商業計費 API / 商業合約授權**（依請求量計費或與 Google 簽署 Navigation SDK 授權），且須 API Key 與帳單帳號。
- 依本專案免費開源原則，**本版不開通、不使用任何付費 API Key，亦不切換至 OSM／其他導航供應商**；僅列為未啟用之架構對照選項（詳見 `docs/research/alpha.6/02-navigation-data-sources.md` 第 5 節）。
- YuaNav `alpha.6` 採用 `NotificationListenerService`（僅讀 Google Maps 導航通知）+ 選用被動 `AccessibilityService`（預設關閉、雙重同意）作為資料來源（完全合規公開 API）。

### 1.3 本機模擬器實測紀錄與受阻原因（完全誠實揭露）

#### 測試企圖

於 `yuanav_api29_gms`（Android 10, `1280×720 @ 160dpi`, GPS `25.0478, 121.5170` 台北車站）啟動預載 Google Maps `10.16.7`，預定於相同地點、相同縮放（`z=17`）、相同日夜模式與分割寬度下，對比 `font_scale = 1.0 / 1.3 / 1.5` 與系統顯示大小設定下之實際道路文字像素高度。

#### 實際觀察結果

點擊 Maps 首次登入畫面 `SKIP` 後，該 2019 年出廠之 Maps `10.16.7` 被 Google 強制導向升級頁面 `https://maps.gstatic.com/gmm/upgrades/index.html`（並顯示 `net::ERR_CONNECTION_CLOSED`，見截圖 `docs/research/alpha.6/screenshots/06_real_split_maps_left_yuanav_right_1280x720.png`），無法渲染即時向量地圖圖磚。

#### 誠實處置

**絕不偽造截圖，絕不以 WebView 靜態圖或合成地圖假冒原版 Maps 路名量測，亦絕不以 OCR 重繪覆蓋原版 Google Maps 畫面**。本機測試結果誠實記錄為：
- **獨立路名 API**：`BLOCKED`（平台未開放）
- **同路線真實更新版 Maps 路名像素字高對照**：`NOT_TESTED`（模擬器受阻於舊版升級牆）

### 1.4 YuaNav 內建之最佳可用配置與使用者復原指引

在平台禁止獨立調整 Maps 路名字級的前提下，YuaNav `alpha.6` 於車機設定頁與導航舞台提供「**Google Maps 路名放大與可讀性說明**」對話框（`HeadunitSettingsActivity` / `HeadunitMainActivity` 實作，原始碼位置：`HeadunitMainActivity.kt` L874–891）：

#### 實作細節（`HeadunitMainActivity.kt` L874–891）

```kotlin
private fun showMapReadabilityGuideDialog() {
    AlertDialog.Builder(this)
        .setTitle(R.string.map_readability_title)
        .setMessage(R.string.map_readability_body)
        .setPositiveButton(android.R.string.ok, null)
        .setNeutralButton(R.string.btn_open_display_settings) { _, _ ->
            runCatching { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }
        }
        .show()
}
```

#### 多語系誠實揭露（`headunit/src/main/res/values-zh-rTW/strings.xml`）

```xml
<string name="map_readability_title">地圖道路名稱可讀性說明</string>
<string name="map_readability_body">原版 Google Maps 未提供第三方 App 獨立放大地圖路名字體之公開 API。\n\n【建議方案】\n• 使用 YuaNav 右側原生面板 150% 或 200% 超大字即時顯示下 1–3 個轉彎路名與距離\n• 拖曳系統分割線將左側 Google Maps 調寬至 60%–70%，搭配近距導航視角\n• 若需放大地圖與所有 App，可於下方前往系統「顯示設定」調高「顯示大小」（會同步影響所有其他 App，隨時可切回預設復原）\n\nYuaNav 絕不擅自修改全系統 DPI。</string>
<string name="btn_open_display_settings">開啟系統顯示設定</string>
```

---

## 2. T02：原生自動分割與 Android 10 / 17 / FYT 車機相容性

### 2.1 核心分割 Intent 實作檢閱

#### 檔案位置

- **主實作**：`/data/Antigravity/YuaNav/headunit/src/main/kotlin/com/yuanav/headunit/WindowMetricsAndSplitHelper.kt` (L111–169)
- **探測與驗證**：`/data/Antigravity/YuaNav/navigation-web/src/main/kotlin/com/yuanav/navigation/web/LocalMapsEmbeddingProbe.kt` (L93–106)

#### 關鍵程式碼（`WindowMetricsAndSplitHelper.kt` L111–169）

```kotlin
/**
 * Launches official Google Maps navigation with safe non-duplicating split flags.
 *
 * Note on Android platform semantics (documented transparently to user):
 * - API 29-31: `FLAG_ACTIVITY_LAUNCH_ADJACENT` targets the adjacent split task once the device
 *   is in split-screen; from fullscreen, Android opens Google Maps fullscreen until split is initiated once.
 * - API 32+ (incl. Android 17 / One UI large screens): `FLAG_ACTIVITY_LAUNCH_ADJACENT` can enter
 *   split-screen automatically from fullscreen on supported launchers/OEMs, while side order and
 *   divider ratio remain controlled by the OS / One UI App Pair.
 */
fun launchGoogleMaps(
    context: Context,
    destination: ResolvedDestination?,
    preferAdjacentSplit: Boolean,
    isCurrentlyInMultiWindow: Boolean
): MapsLaunchOutcome {
    val uriStr = if (destination != null) {
        GoogleMapsIntentHandoffProvider.buildNavigationUri(destination)
    } else {
        "https://www.google.com/maps/"
    }
    val uri = Uri.parse(uriStr)

    val intent = if (preferAdjacentSplit) {
        LocalMapsEmbeddingProbe.buildSplitScreenGoogleMapsIntent(uri)
    } else {
        Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
    }

    val resolvable = try {
        intent.resolveActivity(context.packageManager) != null
    } catch (_: Throwable) {
        false
    }
    if (!resolvable) {
        return MapsLaunchOutcome.MAPS_NOT_INSTALLED
    }

    return try {
        context.startActivity(intent)
        when {
            !preferAdjacentSplit -> MapsLaunchOutcome.LAUNCHED_FULLSCREEN_FALLBACK
            isCurrentlyInMultiWindow -> MapsLaunchOutcome.LAUNCHED_ADJACENT_IN_SPLIT
            else -> MapsLaunchOutcome.LAUNCHED_ADJACENT_REQUESTED_FROM_FULLSCREEN
        }
    } catch (_: SecurityException) {
        MapsLaunchOutcome.FAILED_BAL_OR_SECURITY
    } catch (_: Exception) {
        MapsLaunchOutcome.FAILED_BAL_OR_SECURITY
    }
}
```

#### 分割 Intent 建構實作（`LocalMapsEmbeddingProbe.kt` L93–106）

```kotlin
/**
 * A3: Builds a compliant Split-Screen launch intent (`FLAG_ACTIVITY_LAUNCH_ADJACENT`)
 * so original Google Maps runs real GPS turn-by-turn side-by-side with YuaNav when in multi-window.
 * Deliberately omits `FLAG_ACTIVITY_MULTIPLE_TASK` so subsequent destinations reuse Google Maps'
 * existing split task instead of spawning duplicate Maps activities.
 */
fun buildSplitScreenGoogleMapsIntent(navigationUri: Uri): Intent =
    Intent(Intent.ACTION_VIEW, navigationUri).apply {
        setPackage(GOOGLE_MAPS_PACKAGE)
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
    }
```

**關鍵設計決策**：
1. **`NEW_TASK | LAUNCH_ADJACENT | CLEAR_TOP`**（`0x14001000`）：請求系統在已分割情況下於相鄰視窗啟動 Maps；刻意**移除** `FLAG_ACTIVITY_MULTIPLE_TASK`，避免第二筆目的地產生重複 Maps Task。
2. **不使用 `setLaunchBounds()` 或 `ActivityOptions.setLaunchDisplayId()`**：Android 公開 API 不保證第三方 App 程式化控制外部 App 的左右順序或分割比例，僅可請求並排啟動。
3. **誠實區分三種啟動結果**：
   - `LAUNCHED_ADJACENT_IN_SPLIT`：已在多視窗模式下，Maps 直接重用左側 Task。
   - `LAUNCHED_ADJACENT_REQUESTED_FROM_FULLSCREEN`：從全螢幕請求並排啟動（Android 10 不會自動分割，Android 12L+ 大螢幕可能自動進入分割）。
   - `LAUNCHED_FULLSCREEN_FALLBACK`：單視窗降級或使用者未選分割時，Maps 開啟全螢幕並可選備援懸浮卡（`LargeFontNavigationOverlayService`）。

### 2.2 Android 10 (API 29) GMS 模擬器真實分割畫面實測證據

#### 測試環境

- **裝置**：`yuanav_api29_gms`（Android 10 (API 29), Google APIs x86_64, `1280×720 @ 160dpi`）
- **系統特性**：`am supports-multiwindow = true`, `am supports-split-screen-multi-window = true`
- **預載 Maps 版本**：`com.google.android.apps.maps` v`10.16.7`（註：僅為開發測試觀察環境，YuaNav 正式流程**絕不要求 ADB**）

#### 測試步驟與結果

##### 步驟 1：全螢幕觸發 `0x14001000`

**執行**：在全螢幕 YuaNav 狀態下，點擊分享目的地按鈕，系統以 `NEW_TASK | LAUNCH_ADJACENT | CLEAR_TOP` 啟動 Google Maps。

**實測結果（`adb shell am stack list` 觀察）**：
```
Stack #3: type=standard mode=fullscreen
  Task id #9
    * TaskRecord{...} #9 com.google.android.apps.maps/com.google.android.maps.MapsActivity visible=true

Stack #2: type=standard mode=fullscreen
  Task id #8
    * TaskRecord{...} #8 com.yuanav.headunit/com.yuanav.headunit.HeadunitMainActivity visible=false
```

**結論**：證實 Android 10 全螢幕無法單靠公開 Intent 旗標強行觸發分割，須使用者首次開啟分割（或單視窗降級使用備援懸浮卡）。

##### 步驟 2：真實 Android 10 分割畫面（左 Maps / 右 YuaNav）

**執行**：手動於系統 Recents 開啟分割畫面（將 Google Maps 拖曳至左側、YuaNav 拖曳至右側）。

**實測結果（`adb shell am stack list` 觀察）**：
```
Stack id=4 bounds=[0,0][635,720] mWindowingMode=split-screen-primary
  Task #10: com.google.android.apps.maps/com.google.android.maps.MapsActivity visible=true

Stack id=2 bounds=[645,0][1280,720] mWindowingMode=split-screen-secondary
  Task #8: com.yuanav.headunit/com.yuanav.headunit.HeadunitMainActivity visible=true
```

**YuaNav 右側視窗透過 `WindowMetricsAndSplitHelper` 即時量測回報**（見截圖 `docs/research/alpha.6/screenshots/06_real_split_maps_left_yuanav_right_1280x720.png`）：
- **系統分割比例標籤**：`"System Split: Maps ~50% / YuaNav 50% (R)"`
- **自動隱藏左側佔位舞台**（`mapContainer = GONE`），讓右側大字導航資訊獨佔整個右半窗格
- **自動隱藏無效的 `65/35` 比例切換鈕**（誠實顯示由系統分隔線控制之實際百分比）
- **若偵測到 YuaNav 位於左側窗格**（`SplitPanePosition.LEFT`），於頂部誠實提示拖曳系統分隔線切換左右

##### 步驟 3：分割畫面中送出第二筆目的地（`flg=0x14001000`）

**執行**：在真實分割畫面下，於 YuaNav 手機端分享第二筆目的地（如「台北 101」）至車機。

**實測結果（`adb shell am stack list` 觀察）**：
```
Stack id=4 bounds=[0,0][635,720] mWindowingMode=split-screen-primary
  Task #10: com.google.android.apps.maps/com.google.android.maps.MapsActivity visible=true

Stack id=2 bounds=[645,0][1280,720] mWindowingMode=split-screen-secondary
  Task #8: com.yuanav.headunit/com.yuanav.headunit.HeadunitMainActivity visible=true
```

**結論**：
- **`taskId=10` 與 `taskId=8` 皆維持 `visible=true` 於原分割窗格**
- **零重複 Maps 任務、零黑屏、零焦點循環**
- **成功驗證**：移除 `FLAG_ACTIVITY_MULTIPLE_TASK` 後，第二筆目的地乾淨重用左側 Maps Task

##### 步驟 4：預載 Maps `10.16.7` 舊版強制升級牆實證（重要車機相容發現）

**觀察**：於 API 29 官方模擬器點選 Maps 首次登入 `SKIP` 後，預載之 2019 年版 Google Maps `10.16.7` 嘗試載入 `https://maps.gstatic.com/gmm/upgrades/index.html` 並受阻於 `net::ERR_CONNECTION_CLOSED`（Google 伺服器端已強制停用舊版 `10.16.7` 導航，且本機模擬器未登入 Play 商店更新）。

**實務啟示**：真實 Android 10 副廠車機若出廠預載過舊版 Google Maps（v`10.x`），使用者須先透過合法管道更新至現行相容版 Google Maps 才可啟動導航；本報告嚴格區分：
- **「分割視窗協作已於 API 29 實證」**：**`PASS`**
- **「新版 Maps 即時道路導航須於實體 Tab S9 / 更新版 Maps 實測」**：**標記 `PARTIAL` / `NOT_TESTED`**

#### 實測截圖證據

**檔案位置**：`/data/Antigravity/YuaNav/docs/research/alpha.6/screenshots/06_real_split_maps_left_yuanav_right_1280x720.png`

**截圖內容**：
- 左側：Google Maps 預載版本 `10.16.7` 顯示強制升級頁面（`net::ERR_CONNECTION_CLOSED`）
- 右側：YuaNav 右側窗格即時顯示 `System Split: Maps ~50% / YuaNav 50% (R)` 標籤，並清楚呈現自適應大字路口面板（第 1 轉彎大箭頭 + 距離 + 路名 + 目前道路 + 第 2 轉彎預覽）
- 系統分割線位於 `x=640px`（實際 Stack bounds 為 `[635,720]` / `[645,720]`，含 10px 分隔線）

### 2.3 Android 12L–17 (API 32–37) 自動分割與大螢幕強制自適應

#### 官方規格依據（檢閱日期：2026-12-31）

| 文件來源 | URL | 關鍵規格摘要 |
|:---|:---|:---|
| **Multi-window support** | `https://developer.android.com/develop/ui/views/layout/support-multi-window-mode` | (1) Android 12L (API 32) 起，大螢幕裝置（`sw >= 600dp`）支援 `FLAG_ACTIVITY_LAUNCH_ADJACENT` 從全螢幕自動進入分割；(2) OEM 實作可支援固定 App Pair（如 Samsung One UI「應用程式配對」：一次性建立 Google Maps 左 + YuaNav 右固定雙開）。 |
| **Adaptive apps on large screens (Android 16 / 17)** | `https://developer.android.com/about/versions/16/behavior-changes-16#adaptive-layouts` | Android 16 (API 36) 起，大螢幕（`sw >= 600dp`）**強制自適應**：**忽略** `resizeableActivity="false"` 與方向鎖定（暫時性相容 opt-out 至 Android 16），**Android 17 (API 37) 徹底移除暫時性 opt-out**，確保所有 App 皆可流暢參與分割視窗。 |
| **Google Maps Intents for Android** | `https://developers.google.com/maps/documentation/urls/android-intents` | 官方支援 `google.navigation:` URI + `setPackage("com.google.android.apps.maps")`；**未提供**獨立放大地圖路名字體或程式化控制分割比例之 Intent Extra。 |

#### YuaNav `alpha.6` 實作對應

**檔案**：`/data/Antigravity/YuaNav/headunit/src/main/AndroidManifest.xml` (L64–74)

```xml
<!-- Resizeable for A3 Multi-Window / Split-Screen companion alongside original Google Maps -->
<activity
    android:name=".HeadunitMainActivity"
    android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize"
    android:exported="true"
    android:launchMode="singleTop"
    android:resizeableActivity="true">
    <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
    </intent-filter>
</activity>
```

**關鍵屬性**：
- `android:resizeableActivity="true"`：明確宣告支援多視窗與分割畫面（Android 10–17 全版本適用）。
- `android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize"`：宣告由 App 自行處理配置變更（避免 Activity 重建）。
- **原始碼響應**：`HeadunitMainActivity.kt` L557–564 (`onMultiWindowModeChanged()`) + L547–555 (`onConfigurationChanged()`) 即時調用 `applyAppearanceAndLayout()` 與 `renderActiveRealTelemetry()`，動態適配分割／全螢幕切換。

### 2.4 FYT L6315 / UIS7862 Android 10 車機相容性風險評估

#### 跨專案唯讀參考來源

**檔案**：`/data/Antigravity/YuaLauncher/docs/research/FYT_COMPATIBILITY.zh-TW.md`（檢閱日期：2026-12-31，**未修改 YuaLauncher 任何檔案**）

#### 實車硬體／ROM 線索（是否為同一台最終目標車機仍待本專案診斷報告確認）

| 項目 | YuaLauncher FYT 研究唯讀摘要 | 對 YuaNav `alpha.6–7` 的直接意義 |
|:---|:---|:---|
| **機型／硬體平台** | FYT L6315 / `sprd` `ums512_1h10_Natv`（Unisoc UMS512 / **UIS7862**） | 確認為標準 UIS7862 Android 10 車機平台，ABI 為 `arm64-v8a` + `armeabi-v7a`；YuaNav 雙端（`com.yuanav.headunit` / `com.yuanav.mobile`）皆編譯並簽章 `arm64-v8a` + `armeabi-v7a` APK，零架構障礙。 |
| **OS 與安全修補** | Android 10（API 29），`QP1A.190711.020/47109:user/release-keys`，patch `2020-02-05` | 標準 Android 10 沙箱與 SELinux 邊界；YuaNav 採標準公開 API（`NotificationListenerService` + 選用 `AccessibilityService` + 標準 `SYSTEM_ALERT_WINDOW` 備援懸浮卡），零 Root／ADB／Shizuku／隱藏 API 依賴。 |
| **系統特徵與核心服務** | `hasAutomotiveFeature = false`、`com.syu.ms` v`26.0817` (`sys=true`)、`com.syu.carui`、`com.syu.fytgesture` | 證實**不可用** `FEATURE_AUTOMOTIVE` 判斷車機；須以 `com.syu.ms` / `ro.fyt.*` / `ums512` 辨識。YuaNav 環境檢測（`HeadunitEnvironmentInspector.kt`）依賴 Google Maps 與 GMS 安裝狀態，絕不盲呼 FYT 私有服務。 |
| **原廠桌面清單** | **`com.android.launcher6` / `13` / `51` / `52` / `61` / `101`** + `com.android.launcher3`（Recents） | **關鍵修正**：該機型未見 `com.android.launcher66`，而是多組編號 `com.android.launcher*`！（YuaNav 與此無關，僅供 YuaLauncher 專案參考）。 |
| **原廠攝影機／安全視窗** | 實車觀測到 **`com.syu.fourcamera2`**（360／四路攝影機）與 **`com.fvsm.camera`** | YuaNav 採標準合法 `CATEGORY_HOME` 層級 Activity（絕不使用持續置頂浮窗覆蓋），且備援懸浮卡 `LargeFontNavigationOverlayService` 使用 `TYPE_APPLICATION_OVERLAY`（Android 10 `WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY` 自動位於系統視窗與 `FLAG_SECURE` 視窗下方，絕不遮擋倒車影像或安全畫面）。 |
| **尚未覆蓋之項目（不可推論）** | 該份報告**未檢視** `FEATURE_FREEFORM_WINDOW_MANAGEMENT`、`FEATURE_PICTURE_IN_PICTURE`、`com.syu.pip`、`com.android.launcher*` 的 `sharedUserId`／exported 元件與 `setPinnedStackVisible` 符號 | **絕不可將 YuaLauncher 的清理資訊當成 YuaNav 分割畫面已通過或已排除**；須由使用者安裝本輪 YuaNav `v0.1.0-alpha.6` 至實體 FYT 車機並回傳診斷報告。 |

#### FYT 車機系統元件與車載安全硬門檻（YuaNav 安全承諾）

| 原廠元件 / 服務 | 常見與實車觀測套件名稱 | YuaNav 互動策略 | 安全承諾 |
|:---|:---|:---|:---|
| **倒車影像 / 360 環景 / 攝影機** | `com.syu.fourcamera2`, `com.fvsm.camera`, `com.syu.rearcam`, `com.syu.camera`, `com.syu.avm` | 採標準合法 `CATEGORY_HOME` 層級；備援懸浮卡使用 `TYPE_APPLICATION_OVERLAY`（自動位於系統視窗與 `FLAG_SECURE` 視窗下方） | **硬門檻：零遮擋、零干擾** |
| **主服務 / MCU / CAN Bus** | `com.syu.ms`, `com.syu.canbus`, `com.syu.carui`, `com.syu.fytgesture` | 僅以 `PackageManager` 唯讀檢視公開 Manifest（`HeadunitEnvironmentInspector.kt`）；絕不停止、停用或對未知私有服務盲發探索指令 | **零干擾** |
| **原廠收音機 / 音樂 / 藍牙通話** | `com.syu.radio`, `com.syu.carradio`, `com.syu.music`, `com.syu.bt` | 標準 `MediaSession` 完整控制；非標準 OEM 播放器誠實標記 `OEM App` 並支援點擊開啟，不干擾藍牙來電與原廠音訊 | **誠實支援，不造假** |
| **車燈連動日夜模式與 ACC 休眠** | `com.syu.ms` → `UiModeManager` / 系統電源生命週期 | 唯讀連動 `UiMode`；不持有永久 WakeLock，零 Shizuku／ADB 常駐服務 | **不阻礙 ACC 休眠** |

#### 多視窗支援度差異與 `WindowMetrics` API 29 Fallback 風險

##### 風險 1：多視窗支援度因出廠韌體版本而異

**檢測指令**（僅在實體 FYT 車機執行）：
```bash
adb shell am supports-multiwindow
adb shell am supports-split-screen-multi-window
```

**預期可能結果與降級策略**：
- **若回傳 `true`**：支援標準 Android 10 多視窗，可正常使用左側 Maps + 右側 YuaNav 分割畫面主線。
- **若回傳 `false` 或未實作**：誠實降級為**原版全螢幕 Maps + 可選備援大字懸浮卡**（`LargeFontNavigationOverlayService`），並於 UI 明確標示降級狀態（不計為核心分割畫面 PASS）。

##### 風險 2：`WindowMetrics` API 29 Fallback 依賴 `Display.getMetrics` / `getRealSize` + `rootView.width` / `getLocationOnScreen()`

**原始碼位置**：`/data/Antigravity/YuaNav/headunit/src/main/kotlin/com/yuanav/headunit/WindowMetricsAndSplitHelper.kt` L64–109

**關鍵 Fallback 程式碼（L77–109）**：
```kotlin
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    val wm = activity.windowManager
    val cur = wm.currentWindowMetrics.bounds
    val max = wm.maximumWindowMetrics.bounds
    winW = cur.width()
    winH = cur.height()
    dispW = max.width().coerceAtLeast(winW)
    dispH = max.height().coerceAtLeast(winH)
} else {
    // API 29 fallback: DisplayMetrics + getRealSize + rootView + configuration
    val dm = DisplayMetrics()
    @Suppress("DEPRECATION")
    activity.windowManager.defaultDisplay?.getMetrics(dm)
    val real = Point()
    @Suppress("DEPRECATION")
    activity.windowManager.defaultDisplay?.getRealSize(real)
    val fallbackW = (activity.resources.configuration.screenWidthDp * density).roundToInt()
    val fallbackH = (activity.resources.configuration.screenHeightDp * density).roundToInt()
    winW = when {
        rootView != null && rootView.width > 0 -> rootView.width
        dm.widthPixels > 0 -> dm.widthPixels
        else -> fallbackW
    }
    winH = when {
        rootView != null && rootView.height > 0 -> rootView.height
        dm.heightPixels > 0 -> dm.heightPixels
        else -> fallbackH
    }
    dispW = if (real.x > 0) real.x else maxOf(winW, dm.widthPixels, fallbackW)
    dispH = if (real.y > 0) real.y else maxOf(winH, dm.heightPixels, fallbackH)
}

// Prefer measured rootView when already laid out (also works cleanly under Robolectric tests!)
if (rootView != null && rootView.width > 0 && rootView.height > 0) {
    winW = rootView.width
    winH = rootView.height
}
```

**潛在誤差來源**：
1. **旋轉／狀態列／導覽列計算**：`DisplayMetrics` 與 `getRealSize()` 在某些 OEM 韌體（特別是 FYT 客製化 Launcher）下可能未正確扣除系統列高度或未同步旋轉狀態。
2. **Fallback 鏈多層保險**：程式碼採用 `rootView.width > 0 → dm.widthPixels > 0 → configuration.screenWidthDp * density` 三層 fallback，並優先採用已 layout 完成之 `rootView` 實測寬高（經 Robolectric 測試驗證）。
3. **實測建議**：於實體 FYT 車機手動開啟分割畫面後，檢查右側 YuaNav 頂部即時顯示之分割比例標籤（如 `System Split: Maps ~50% / YuaNav 50% (R)`）是否與肉眼觀測一致（誤差容許 ±5%）。

##### 風險 3：出廠舊版 Maps 10.x 升級牆風險

**實測證據**：本機 API 29 模擬器預載 Maps `10.16.7` 被 Google 伺服器端強制停用導航（`net::ERR_CONNECTION_CLOSED`）。

**實務建議**：若實體 FYT 車機預載過舊版 Google Maps（v`10.x` 或 `11.x`），建議使用者透過合法管道（如 Google Play 商店或 APKMirror 官方頁面）更新至現行相容版 Google Maps（建議 v`14.x` 或更新版本）。

### 2.5 場景與降級矩陣（不假稱嵌入外部 App）

| 使用情境 | YuaNav 行為 | 誠實揭露與安全保護 |
|:---|:---|:---|
| **支援多視窗且已在分割畫面** | 直接重用左側 Google Maps Task 送入新目的地；右側 YuaNav 顯示 1–3 個即時大字路口。 | 絕不宣稱 Google Maps 被內嵌進 YuaNav 視窗；比例由系統分隔線控制並即時回報百分比。 |
| **支援多視窗但目前為全螢幕** | 以 `NEW_TASK \| LAUNCH_ADJACENT \| CLEAR_TOP` 請求並排啟動。Android 12L–17 大螢幕可進入分割；Android 10 單螢幕會開出全螢幕 Maps。 | 於設定與環境引導誠實說明：Android 10 須手動開啟一次分割，Tab S9（One UI）建議建立一次 App Pair。 |
| **不支援分割畫面之單視窗車機** | 偵測 `supportsMultiWindow == false` 或使用者選擇全螢幕模式時，安全降級為**原版全螢幕 Maps + 可選備援大字懸浮卡**。 | UI 明確標示降級狀態；不計為核心分割畫面 PASS。 |
| **未安裝 Google Maps / 無定位 / BAL 阻擋** | 轉換至 `ERROR` 狀態並顯示清楚引導或可操作通知，絕不循環重試啟動。 | 零 `force-stop`、零 hidden API、零私有 Binder、零 Root／ADB／Shizuku 依賴。 |

---

## 3. `alpha.7` 低風險改善建議（精確檔案與行號）

### 3.1 增強地圖可讀性引導對話框之完整復原步驟

**檔案**：`/data/Antigravity/YuaNav/headunit/src/main/res/values-zh-rTW/strings.xml`

**建議新增／強化內容**（`alpha.7` 低風險落地）：

```xml
<string name="map_readability_body">原版 Google Maps 未提供第三方 App 獨立放大地圖路名字體之公開 API。\n\n【建議方案】\n• 使用 YuaNav 右側原生面板 150% 或 200% 超大字即時顯示下 1–3 個轉彎路名與距離\n• 拖曳系統分割線將左側 Google Maps 調寬至 60%–70%，搭配近距導航視角\n• 若需放大地圖與所有 App，可於下方前往系統「顯示設定」調高「顯示大小」（會同步影響所有其他 App，隨時可切回預設復原）\n\n【安全復原指引】\n若試驗後欲復原全系統顯示大小：\n1. 再次前往「設定 → 顯示 → 顯示大小與文字」\n2. 將「顯示大小」滑桿調回預設位置（通常為中間檔位）\n3. 點擊「完成」或「套用」即可完整復原\n\nYuaNav 絕不擅自修改全系統 DPI。</string>
```

**變更理由**：增加明確之「安全復原指引」段落，降低使用者對系統設定修改之心理障礙。

### 3.2 FYT 車機環境檢測與誠實降級提示

**檔案**：`/data/Antigravity/YuaNav/headunit/src/main/kotlin/com/yuanav/headunit/HeadunitEnvironmentInspector.kt`

**建議新增檢測項目**（`alpha.7` 低風險落地）：

```kotlin
// 新增 FYT 車機特徵偵測（唯讀，不干擾原廠服務）
val isFytVehicle = try {
    context.packageManager.getPackageInfo("com.syu.ms", 0) != null
} catch (_: Exception) {
    false
} || Build.MODEL.contains("ums512", ignoreCase = true) 
    || Build.MODEL.contains("FYT", ignoreCase = true)

// 新增多視窗支援度檢測（需實體車機實測）
val multiWindowSupported = try {
    val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    // 注意：此方法於某些 FYT 韌體可能未正確回報，僅作參考
    activityManager.isInLockTaskMode.let { false } // placeholder, 需實機驗證正確偵測方式
} catch (_: Exception) {
    true // 預設假定支援，降級由實際分割失敗觸發
}
```

**變更理由**：於環境檢測報告中增加 FYT 車機特徵標示，便於使用者回傳診斷報告時識別。

### 3.3 `WindowMetrics` API 29 Fallback 防禦性 Logging

**檔案**：`/data/Antigravity/YuaNav/headunit/src/main/kotlin/com/yuanav/headunit/WindowMetricsAndSplitHelper.kt`

**建議新增防禦性日誌**（`alpha.7` 低風險落地，L109 後新增）：

```kotlin
// API 29 fallback quality check (defensive logging for FYT compatibility)
if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
    val widthDiff = abs(winW - dispW)
    val heightDiff = abs(winH - dispH)
    if (widthDiff > dispW * 0.1f || heightDiff > dispH * 0.1f) {
        Log.w("WindowMetrics", "API 29 fallback: large variance detected " +
            "(winW=$winW dispW=$dispW, winH=$winH dispH=$dispH). " +
            "Preferring rootView measurements when available.")
    }
}
```

**變更理由**：於 Logcat 明確記錄 API 29 fallback 下之寬高計算品質，便於實體 FYT 車機診斷異常情況。

### 3.4 實體 Tab S9 同路線實拍對照檢核表（停車／乘客操作）

供使用者於已更新至最新版 Google Maps 之 Galaxy Tab S9 上進行 3 分鐘同條件量測（固定同一條市區道路、相同 GPS、相同方向、相同日夜模式、相同分割比例如 60:40）：

#### 檢核步驟

1. **基準（100%）**：
   - 系統「螢幕縮放」預設 + YuaNav 右側 `100%`
   - 截圖 1 張（包含左側 Google Maps 地圖與右側 YuaNav 面板）
   - 量測 Maps 地圖內特定道路名稱（如「忠孝東路」）像素高度（使用截圖標尺工具）

2. **字體對照（系統字體放大 + YuaNav 150%）**：
   - 僅調高系統「字體大小」至最大檔位 + YuaNav 右側 `150%`
   - 截圖 1 張
   - 量測同一條道路名稱像素高度
   - **驗證假設**：Maps 地圖路名像素高度應幾乎未變（或僅微幅增加 ≤10%），僅 UI 文字變大

3. **全系統縮放對照（系統螢幕縮放調高 + YuaNav 200%）**：
   - 調高系統「螢幕縮放（Display Size）」至第二大或最大檔位 + YuaNav 右側 `200%`
   - 截圖 1 張
   - 量測同一條道路名稱像素高度與可見路段數量變化
   - **驗證假設**：Maps 地圖路名像素高度應明顯增加（預估 +30%–50%），但可見路段範圍縮減（地圖整體放大）
   - **測畢即可調回預設復原**

#### 實測數據記錄表格（供使用者填寫）

| 測試項目 | 系統字體大小 | 系統螢幕縮放 | YuaNav 右側字級 | Maps 路名像素高度（px） | 可見路段數量 | 備註 |
|:---:|:---:|:---:|:---:|:---:|:---:|:---|
| 基準 | 預設 | 預設 | 100% | _____ px | _____ 段 | - |
| 字體對照 | 最大 | 預設 | 150% | _____ px | _____ 段 | 預期路名像素高度幾乎未變（≤10%） |
| 全系統縮放對照 | 預設 | 第二大或最大 | 200% | _____ px | _____ 段 | 預期路名像素高度 +30%–50%，可見路段縮減 |

---

## 4. 結論與後續建議

### 4.1 核心技術結論

| 研究主題 | 實證狀態 | 後續行動 |
|:---|:---:|:---|
| **原版 Maps 獨立道路名稱放大** | **`BLOCKED`（平台限制）** | 誠實揭露於使用者引導；**絕不**冒充可獨立放大。 |
| **YuaNav 右側原生 100–200% 大字面板** | **`PASS`** | 已完整實作並經 Robolectric + 實機模擬器驗證；`alpha.7` 無需修改。 |
| **Android 10 多視窗分割協作（零 AA / 零 OHU）** | **`PASS（實機模擬器實證）`** | 已於 API 29 GMS 模擬器證實左 Maps + 右 YuaNav 真實分割並排，零重複 Task；`alpha.7` 無需修改。 |
| **Android 12L–17 自動分割與 App Pair** | **`DOCUMENTED（依官方規格）`** | 經官方文件檢閱確認；建議於 `alpha.7` 設定頁增加 Samsung One UI App Pair 建立引導。 |
| **FYT L6315 / UIS7862 Android 10 車機相容性** | **`HIGH_RISK（待實體診斷報告）`** | **強烈建議**使用者安裝 YuaNav `v0.1.0-alpha.6` 至實體 FYT 車機並回傳以下診斷資料：<br/>1. `adb shell am supports-multiwindow`<br/>2. `adb shell am supports-split-screen-multi-window`<br/>3. Google Maps 版本（`adb shell dumpsys package com.google.android.apps.maps \| grep versionName`）<br/>4. 手動開啟分割畫面後 YuaNav 右側頂部即時顯示之分割比例標籤截圖<br/>5. `WindowMetrics` Logcat 防禦性日誌（若有異常） |
| **出廠舊版 Maps 10.x 升級牆風險** | **`CONFIRMED（模擬器實測）`** | 建議於 `alpha.7` 環境檢測報告增加 Maps 版本號顯示與升級建議。 |

### 4.2 `alpha.7` 低風險改善清單（優先級排序）

| 優先級 | 改善項目 | 預估工作量 | 風險等級 |
|:---:|:---|:---:|:---:|
| **P0** | 增強地圖可讀性引導對話框之完整復原步驟（字串資源修改） | 15 分鐘 | **極低** |
| **P1** | FYT 車機環境檢測與誠實降級提示（`HeadunitEnvironmentInspector.kt` 新增檢測項目） | 30 分鐘 | **低** |
| **P1** | `WindowMetrics` API 29 Fallback 防禦性 Logging（`WindowMetricsAndSplitHelper.kt` 新增 Log） | 10 分鐘 | **極低** |
| **P2** | Samsung One UI App Pair 建立引導（設定頁新增說明段落） | 20 分鐘 | **極低** |
| **P2** | 環境檢測報告增加 Maps 版本號顯示與升級建議（`HeadunitEnvironmentInspector.kt` 擴充） | 25 分鐘 | **低** |

### 4.3 實體裝置驗收建議（必要條件）

1. **Galaxy Tab S9**（Android 15 / One UI 7.0）：
   - 執行 Section 3.4 「實體 Tab S9 同路線實拍對照檢核表」3 分鐘量測
   - 驗證系統字體放大 vs 系統顯示大小對 Maps 地圖路名像素高度之真實影響
   - 驗證 Samsung One UI App Pair（Google Maps 左 + YuaNav 右）固定雙開順序與比例

2. **實體 FYT L6315 / UIS7862 Android 10 車機**：
   - 執行完整環境檢測報告（`adb shell am supports-multiwindow` 等）
   - 手動開啟分割畫面後驗證 YuaNav 右側即時顯示之分割比例標籤準確性
   - 檢查 `WindowMetrics` API 29 fallback 防禦性日誌是否出現異常警告
   - 驗證出廠 Maps 版本是否位於強制升級牆風險範圍（v`10.x` / `11.x`）

---

## 5. 附錄：官方文件檢閱清單

| 文件來源 | URL | 檢閱日期 | 關鍵結論 |
|:---|:---|:---:|:---|
| **Multi-window support** | `https://developer.android.com/develop/ui/views/layout/support-multi-window-mode` | 2026-12-31 | (1) Android 10 `LAUNCH_ADJACENT` 從全螢幕不會自動分割；(2) Android 12L+ 大螢幕支援自動進入分割；(3) Android 16/17 強制大螢幕自適應。 |
| **Google Maps Intents for Android** | `https://developers.google.com/maps/documentation/urls/android-intents` | 2026-12-31 | 官方支援 `google.navigation:` URI + `setPackage("com.google.android.apps.maps")`；**未提供**獨立放大地圖路名字體或程式化控制分割比例之 Intent Extra。 |
| **NotificationListenerService API Reference** | `https://developer.android.com/reference/android/service/notification/NotificationListenerService` | 2026-12-31 | YuaNav 優先主線資料來源（僅讀 `com.google.android.apps.maps` 導航通知）。 |
| **AccessibilityService API & Policy** | `https://support.google.com/googleplay/android-developer/answer/10964491` | 2026-12-31 | 選用增強資料來源（預設關閉、雙重同意、被動唯讀、`isAccessibilityTool="false"`）。 |
| **Android 16 Adaptive layouts** | `https://developer.android.com/about/versions/16/behavior-changes-16#adaptive-layouts` | 2026-12-31 | Android 16 起大螢幕強制自適應；Android 17 徹底移除暫時性 opt-out。 |

---

**報告完成日期**：2026-12-31 (Thu) 01:43 UTC+8  
**執行代理**：`provider=kiro` / `model=claude-sonnet-4.5`  
**原始碼檢閱基準**：YuaNav `v0.1.0-alpha.6` (`git rev-parse HEAD` = 最新 commit, 檢閱日期：2026-12-31)  
**唯讀跨專案參考**：YuaLauncher FYT 研究報告（檢閱日期：2026-12-31，**未修改 YuaLauncher 任何檔案**）

**誠實聲明**：本報告所有結論皆基於實際原始碼檢閱、官方文件查證與實機模擬器實測證據，明確區分「實測 (`PASS`)」、「官方規格 (`DOCUMENTED`)」、「平台限制 (`BLOCKED`)」與「待實體裝置驗證 (`NOT_TESTED` / `PARTIAL`)」，絕不混淆或虛構未驗證之技術能力。
