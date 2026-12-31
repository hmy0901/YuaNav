# YuaNav v0.1.0-alpha.8 車機 UI/UX 設計提案 B
## 依窗格自適應的方向圖示＋大字排版（非 AGY 獨立設計）

- **提案代號**：Task D2／方案 B（獨立設計提案）
- **撰寫角色**：非 AGY 獨立車機 UI/UX 設計提案 B 作者
- **真實 Provider**：`opencode`
- **真實 Model**：`deepseek-v4.1-flash-free`（介面顯示名稱：DeepSeek V4.1 Flash 1214 Free）
- **Effort**：`default`（本工作階段未另行指定 reasoning effort）
- **基準 commit**：`d52e49d`
- **日期**：2026-12-31
- **獨立性聲明**：本提案未讀取任何 `proposal-a*` 或其他 alpha.8 UI 提案檔案；由本作者獨立完成。
- **範圍與驗證聲明**：本文件與 4 張 SVG 原型僅為設計提案，**未進行真實車機、Android Auto、Google Maps 或任何實體裝置驗證**；未修改任何 App 原始碼、XML、Gradle，亦未讀取 `~/.yuanav-signing/`。SVG 中所有路名、目的地、時間、距離、版本與狀態均為**匿名測試示意資料**，非真實導航資料。
- **交付檔案**：
  1. `docs/research/alpha.8/design/proposal-b-opencode.md`
  2. `docs/research/alpha.8/design/proposal-b-split-night-448x720.svg`
  3. `docs/research/alpha.8/design/proposal-b-800x480-day.svg`
  4. `docs/research/alpha.8/design/proposal-b-1280x720-night.svg`
  5. `docs/research/alpha.8/design/proposal-b-standby-night.svg`

---

## 1. 設計主張

### 1.1 擺脫舊版 AGY 圓角卡片堆疊

舊有 alpha 系列以 MaterialCardView 為主要容器：多層圓角卡片、卡片內再放卡片、高亮藍色主視覺卡（舊 `yn_nav_hero_bg` 為高飽和藍）與密集的 12–16dp 圓角與陰影，容易造成：

- 視覺上像「手機 App 放大版」而非原廠車機；
- 夜間大面積高亮藍造成眩光與瞳孔反覆調節；
- 多張卡片同時競爭注意力，行駛中無法在 1 秒內抓到「下一個轉彎／多遠／哪條路」；
- 固定垂直堆疊浪費寬螢幕的橫向空間，窄分割窗又讓主視覺被壓扁。

**方案 B 的原創設計語彙：**

1. **平面分區、細線分隔、零陰影**：以整面背景色塊與 1dp 細線劃分功能區，主容器圓角 0dp；只有可點擊控制項使用 2–4dp 微圓角。
2. **非對稱方向主視覺**：窄直式左側是方向柱、右側是大字距離與路名；寬橫向是左 60% 主方向舞台、右 40% 後續路口與行程帶。不把相同卡片左右複製。
3. **大字級、低字數、強對比**：距離與路名為第一層；後續路口為第二層；來源、圖例、頁尾為第三層。所有關鍵資訊不使用低於 4.5:1 的對比。
4. **低眩光夜間色**：深石板灰 `#0E1519`／`#172126`，不是純黑 `#000000`，也不使用高亮寶藍卡片；文字用暖米白 `#F1EDE3`。
5. **日間暖灰紙感**：中性暖灰底 `#ECE9E1`、深墨字 `#1B2325`，避免冷白刺眼。
6. **誠實資料介面**：未知轉彎不畫假箭頭；重算時清空舊路口與 ETA；只有真實來源資料才顯示數字與路名。
7. **完全移除無障礙服務 UI**：UI 上不出現任何「開啟無障礙」、「A11y:OFF」、「無障礙輔助」按鈕、入口或狀態；不依賴 Android 無障礙服務取得導航資料。
8. **原生 Android View/XML 可落地**：零 WebView、零新增 runtime 依賴；沿用既有 `ConstraintLayout`、`MaterialButton`、自訂 `Canvas` View 與既有 Activity 綁定流程。

> 原創性聲明：本提案的配色、分區比例、方向圖示幾何與版面均為原創設計語言，不複製 Volvo、Google Maps 或其他專有品牌的商標、圖示或逐像素版面。

---

## 2. 既有功能盤點與保留策略

本提案先檢視以下既有資源，確認所有非無障礙功能均保留或重新分組，不刪除功能：

- `headunit/src/main/res/layout/activity_headunit_main.xml`
- `headunit/src/main/res/layout/activity_headunit_settings.xml`
- `ui-core/src/main/kotlin/com/yuanav/ui/YuaNavAppearanceStore.kt`
- `headunit/src/main/res/values/strings.xml`
- 既有方向模型 `ManeuverType`（11 種轉向＋`MERGE`、`ROUNDABOUT`、`ARRIVE`、`UNKNOWN`）與 `ManeuverArrowView`

### 2.1 主畫面功能保留對照

| 功能區 | 既有 ID／資源 | 方案 B 處理方式 |
|---|---|---|
| 頂部品牌、模式、傳輸狀態 | `tvTopBrand`、`tvModePill`、`tvTransportBadge` | 改為 48–56dp 扁平狀態條；狀態以「圖示＋文字」呈現，不以顏色單獨表意。窄寬時品牌只留原創折徑標記 |
| 日夜主題、字體、分割比例、設定 | `btnDayNight`、`btnCycleFont`、`btnSplitRatio`、`btnSettings` | 全部保留，皆為 48×48dp 以上觸控區；扁平描邊/文字按鈕，不用 Material 大圓角藥丸 |
| 抵達自動返回橫幅 | `arrivalReturnBanner`、`tvArrivalBannerText`、`btnArrivalCancelReturn`、`btnArrivalReturnNow` | 保留，改為頂部狀態條下方的細長扁平通知帶＋倒數進度細線 |
| 升級遷移通知 | `migrationNoticeBanner`、`tvMigrationNoticeText`、`btnMigrationSwitchAa`、`btnMigrationDismiss` | 保留，改為扁平通知帶；可收合，不遮擋主方向 |
| 待命頁主要/次要啟動 | `idleDashboardContainer`、`btnIdlePrimaryLaunch`、`btnIdleOpenCompanion`、`btnIdleNativeMaps`、`tvIdleDestinationChip` | 保留；改為左側大字待命舞台＋右側扁平環境清單，不用卡片堆疊 |
| 待命頁連線/環境/快捷 | `tvIdlePairedSummary`、`tvIdleTransportDetail`、`tvIdleIdentityShort`、`tvEnvGmsMaps`、`tvEnvAaStatus`、`tvEnvReceiverStatus`、`btnEnvSetupGuide`、`btnQuickLanguage`、`btnQuickSettings`、`btnSimToggle` | 全部保留；以列表列＋細線取代三張卡片；`tvEnvAaStatus` 的 AA 指 Android Auto，不是無障礙 |
| 模擬模式揭露 | `tvSimulationBanner`、`simulation_banner` | 保留永久不可關閉的警示帶，使用琥珀色圖示＋文字 |
| 真實資料來源標記 | `tvTelemetrySourceBadge` | 保留；只顯示真實來源（Google Maps 通知／AA Channel 10／模擬測試），移除任何無障礙來源字樣 |
| 等待真實資料 | `cardTelemetryWaiting`、`btnWaitingGrantNotif`、`tvStatusBanner` | 保留，改為平面等待狀態；不捏造箭頭、距離或 ETA |
| 主方向（下一個轉彎） | `cardNextTurn`、`ivNextTurnArrow`、`tvNextTurnLabel`、`tvNextTurnDistance`、`tvNextTurnRoad` | 保留 ID 作為綁定根（即使不再是 MaterialCardView），改為平面主視覺舞台；方向圖示使用原創幾何系統 |
| 行程摘要 | `cardTripSummary`、`tvRemainingTime`、`tvRemainingDistance`、`tvEta` | 保留；窄版置於底部行程帶，寬版置於右側行程區 |
| 目前道路 | `cardCurrentRoad`、`tvCurrentRoadValue` | 保留；作為主視覺中較低層資訊；空間不足時最後才隱藏 |
| 第 2／第 3 路口 | `cardFollowingTurn`、`ivFollowingTurnArrow`、`tvFollowingDistanceBasis`、`tvFollowingTurnRoad`、`cardThirdTurn`、`ivThirdTurnArrow`、`tvThirdDistanceBasis`、`tvThirdTurnRoad` | 保留；僅在真實資料存在且 `FollowTurnDisplayLimit` 與高度允許時顯示；路段距離加 `*` 並附圖例 |
| 面板操作 | `btnPanelSplitMaps`、`btnPanelOverlay`、`btnSimPauseResume`、`btnEndNavigation` | 保留；底部操作列，48dp 觸控高度；結束導航使用低眩光危險色 |
| 控制面板導航動作 | `btnLaunchSplitMaps`、`btnLaunchMapsHandoff`、`btnToggleOverlay`、`btnEnableNotifAccess`、`btnMapReadabilityGuide`、`btnStageAaSelfMode`、`btnStageAaSettings` | 保留所有非無障礙功能；`btnEnableA11yAssist` 及任何無障礙入口永久移除 |
| 模擬／網頁預覽實驗區 | `mapContainer`、`mapView`、`webPreviewContainer`、`companionHostContainer`、`googleMapsWebHostView`、`simMapControls` | 原功能不變；本提案不新增 WebView、不擴大網頁預覽 |
| 車機設定 | `activity_headunit_settings.xml` 全部非無障礙設定列／按鈕 | 全部保留，重新分組；詳見第 6 節 |

### 2.2 無障礙服務相關 UI／設定全移除清單

下列項目在方案 B 的資訊架構、文案、狀態與設定中**完全不出現**：

- 主畫面或控制面板的「無障礙輔助（選用）」按鈕（既有 `btnEnableA11yAssist`／`btn_enable_a11y_assist`）。
- 設定頁「Google Maps 無障礙被動讀取」列（`rowHuA11ySource`、`tvHuA11ySourceStatus`、`pref_a11y_source`、`pref_a11y_source_desc`）。
- 任何無障礙啟用／關閉狀態（例如「A11y:OFF」、`env_a11y_off`、`env_a11y_ok`、`telemetry_source_a11y`、`telemetry_source_fused_maps` 中提及無障礙的字樣）。
- 無障礙告知／同意對話框（`a11y_consent_title`、`a11y_consent_body`、`btn_a11y_consent_agree`）。
- 系統無障礙設定的跳轉入口與服務狀態列。

實作建議（不在本文件修改原始碼）：保留既有 `YuaNavAppearanceStore` 欄位以避免舊版 SharedPreferences 解析失敗，但 UI 不再讀取、顯示或觸發；若未來清理，再移除相關 service 宣告與字串。**本提案只交付設計與原型，不動原始碼。**

---

## 3. 自適應斷點規則（Aspect Ratio ＋ smallestWidthDp ＋ fontScale）

### 3.1 量測基準

- 以 `WindowMetrics.bounds`（API 30+；API 29 用 `DisplayMetrics` 相容）取得**實際視窗內容區** `widthDp`、`heightDp`；多視窗分割時使用分割後的窗格尺寸，不取整台裝置螢幕尺寸。
- `smallestWidthDp` 取 `Configuration.smallestScreenWidthDp`，用於密度分級與保護最小邊距。
- 尺寸矩陣以 **160dpi（1dp = 1px）參考**撰寫；實際裝置以 dp 換算為準。原型 SVG 的 px 等值於此參考密度下的 dp。
- 預留 `WindowInsets`（狀態列、導航列、挖孔、圓角）之後，再以「可用內容寬高」計算版型；不可用硬編碼避開系統列。

### 3.2 兩種母版

```
ratio = widthDp / heightDp

if (widthDp < 600dp || ratio < 1.20) {
    template = PORTRAIT   // 窄直式分割窗格
} else {
    template = LANDSCAPE  // 寬橫向螢幕
}
```

- **PORTRAIT（窄直式／近方形）**：上方緊湊狀態條（48–56dp）→ 左側高對比方向柱（寬約 40%）＋右側大字距離與路名（約 60%）→ 有真實資料才顯示的後續列（最多 2 列，帶 `*` 路段距離）→ 底部行程帶 → 底部操作列。無卡片堆疊。
- **LANDSCAPE（寬橫向）**：左區約 60% 寬為主方向＋巨幅距離＋路名；右區約 40% 寬垂直排 2 列後續路口（含下一轉彎共 3 個路口）＋行程摘要＋操作列；以細線分隔，不用大圓角卡片。

### 3.3 密度層級與高度保護

| 層級 | 條件（dp） | 對應主要尺寸 | 行為 |
|---|---|---|---|
| P-XS | `template=PORTRAIT` 且 `widthDp < 380` 或 `sw < 380` | 320×480 | 品牌只留標記；狀態條 48dp；後續列最多 0–1 列；行程帶壓縮 |
| P-S | `380 ≤ widthDp < 480` | 448×720 | 完整窄直式母版；後續列最多 2 列 |
| P-M | `480 ≤ widthDp < 600` | 512×800 | 放大方向柱與字級；其餘同 P-S |
| L-S | `600 ≤ widthDp < 900` | 800×480 | 左 60%／右 40%；後續列最多 2 列 |
| L-M | `900 ≤ widthDp < 1200` | 1024×600 | 放大主視覺；空間足夠時可顯示第 3 個後續路口 |
| L-L | `1200 ≤ widthDp < 1600` | 1280×720 | 完整寬橫向母版；箭頭與距離加大 |
| L-XL | `widthDp ≥ 1600` | 1920×720、1920×1080 | 最大字級上限；文字區最大行寬 760–860dp，避免超寬閱讀線 |
| 低高度保護 | `heightDp < 520`（例如 1920×720、800×480） | L-S／L-XL-short | 垂直節奏使用緊湊值；優先保留主方向、行程帶、結束導航；後續列最多 2 列 |

### 3.4 字體縮放

- `S_panel = clamp(headunitPanelFontScale × systemFontScale, 1.0, 2.0)`：用於導航面板字級（100% / 125% / 150% / 200%）。
- `S_ui = clamp(uiFontScale × systemFontScale, 0.85, 2.0)`：用於設定頁、頂部列等一般 UI。
- 避免雙重縮放：同一 TextView 只能套用一組 `baseSp × S`；使用 `COMPLEX_UNIT_SP` 時 `systemFontScale` 已由 Android 轉換，不可再手動乘一次。
- `S_panel > 1.5` 或 `S_ui > 1.5` 時啟用第 5 節的防裁切退讓規則；任何情況下**觸控目標不得小於 48×48dp**。

### 3.5 視窗尺寸矩陣

| 尺寸（px@160dpi ≒ dp） | 比例 | 版型／層級 | 邊距 | 主方向圖示 | 距離字級 | 路名字級 | 後續列 | 行程帶／操作 | 特別規則 |
|---|---:|---|---|---|---|---|---|---|---|
| 800×480 | 1.67 | LANDSCAPE／L-S | 20–28dp | 150–160dp | 68sp | 28sp | 最多 2 列（含下一轉彎共 3 個） | 右側 3 欄行程摘要（21sp）＋3 個 48dp 操作 | 高度 <520dp，垂直間距緊湊；狀態條 48dp |
| 1024×600 | 1.71 | LANDSCAPE／L-M | 24–32dp | 184dp | 84sp | 34sp | 最多 2 列；真實資料與高度足夠時可 3 列 | 右側行程摘要（24sp）＋48dp 操作 | 右欄寬約 400dp；避免文字超寬 |
| 1280×720 | 1.78 | LANDSCAPE／L-L | 左 64dp、右 40dp | 230dp | 120sp | 46sp | 2 列後續（總計 3 個路口） | 右側 3 欄行程摘要（30sp）＋52dp 操作 | 左區 60%＝768dp；右區 512dp |
| 1920×720 | 2.67 | LANDSCAPE／L-XL-short | 40dp | 240dp | 128sp | 48sp | 最多 2 列 | 3 欄行程摘要（32sp）＋52dp 操作 | 超寬短高：限制文字行寬 760dp，左區 58%／右區 42% |
| 1920×1080 | 1.78 | LANDSCAPE／L-XL | 48dp | 300dp | 168sp | 58sp | 最多 3 列（受設定與資料限制） | 3 欄行程摘要（36sp）＋56dp 操作 | 左右 58/42；最大內容寬 1680dp 居中，外側留白 |
| 320×480 | 0.67 | PORTRAIT／P-XS | 12dp | 96dp | 44sp | 22sp（最多 2 行） | 0–1 列（優先只顯示下一轉彎） | 底部 48dp 精簡行程帶＋單列操作 | 品牌文字隱藏只留標記；4 個頂部控制維持 48×48dp；次要資訊可收合 |
| 448×720 | 0.62 | PORTRAIT／P-S | 14–20dp | 128dp | 74sp | 27sp | 2 列（總計 3 個路口） | 底部 56dp 行程帶＋48dp 操作 | 對應 `proposal-b-split-night-448x720.svg` |
| 512×800 | 0.64 | PORTRAIT／P-M | 20dp | 148dp | 84sp | 32sp | 最多 2 列 | 底部 64dp 行程帶＋52dp 操作 | 比 P-S 增加方向柱寬度，不增加卡片 |

> 所有尺寸的「後續列數」皆為上限，實際顯示必須同時滿足：① 真實資料存在；② `FollowTurnDisplayLimit` 允許（AUTO／1／2／3）；③ 高度預算足夠。資料不存在時隱藏整個列，不顯示佔位卡片。

---

## 4. Design Tokens

### 4.1 色彩 Token（夜間低眩光／日間暖灰）

| Token | 夜間 Night | 日間 Day | 主要用途 |
|---|---|---|---|
| `bg` | `#0E1519` | `#ECE9E1` | 主背景（夜間非純黑） |
| `surface` | `#172126` | `#F6F4EE` | 狀態條、右側/底部功能區 |
| `surfaceAlt` | `#1E2A30` | `#E2DED4` | 次級面板、控制項底色 |
| `divider` | `#2C3A41` | `#C6C1B5` | 1dp 細線分隔 |
| `textPrimary` | `#F1EDE3` | `#1B2325` | 主文字、距離、路名、箭頭 |
| `textSecondary` | `#C4CBC7` | `#3E4A4E` | 次要文字、目前道路 |
| `textTertiary` | `#98A5A5` | `#556164` | 標籤、圖例、頁尾（僅用於已驗證對比背景） |
| `accentCool` | `#8CC7C1` | `#1E5B58` | 沉穩青灰：導航中、ETA、方向輔助標籤 |
| `accentAmber` | `#E8BC6D` | `#7A4E0E` | 琥珀：等待、BLE 中斷、注意事項（必搭配圖示＋文字） |
| `danger` | `#F0A08F` | `#9E3C2D` | 低眩光警示：結束導航、錯誤提示 |
| `accentFill` | `#2F5F5B` | `#1E5B58` | 主要填色按鈕底 |
| `onAccentFill` | `#F1EDE3` | `#F6F4EE` | 主要填色按鈕文字 |
| `accentCoolBg` | `#1E3B3B`（示意） | `#D6E4E0` | 輕量提示底色；夜間不作為大面積高亮 |

色彩使用原則：

- **禁止**大面積高飽和藍、純黑 `#000000`、純白 `#FFFFFF` 夜間大面積使用。
- 狀態不得只靠顏色：必須「圖示＋文字＋顏色」三重編碼。
- 夜間 `textTertiary` 不用於 `surfaceAlt` 以外的低對比混用；日間 `textTertiary` 已調深至 `#556164`，確保在 `surfaceAlt` 仍 ≥ 4.5:1。

### 4.2 對比度計算（WCAG 2.1 相對亮度）

| 組合 | 對比度 | 判定 |
|---|---:|---|
| Night `textPrimary` on `bg` | **15.76:1** | AAA |
| Night `textPrimary` on `surface` | **14.01:1** | AAA |
| Night `textSecondary` on `bg` | **11.15:1** | AAA |
| Night `textSecondary` on `surface` | **9.92:1** | AAA |
| Night `textTertiary` on `bg` | **7.25:1** | AAA |
| Night `textTertiary` on `surface` | **6.44:1** | AA+ |
| Night `accentCool` on `bg` | **9.70:1** | AAA |
| Night `accentCool` on `surface` | **8.62:1** | AAA |
| Night `accentAmber` on `bg` | **10.39:1** | AAA |
| Night `accentAmber` on `surface` | **9.24:1** | AAA |
| Night `danger` on `bg` | **8.89:1** | AAA |
| Night `onAccentFill` on `accentFill` | **6.18:1** | AA+ |
| Night `textTertiary` on `surfaceAlt` | **5.78:1** | AA |
| Day `textPrimary` on `bg` | **13.18:1** | AAA |
| Day `textPrimary` on `surface` | **14.53:1** | AAA |
| Day `textSecondary` on `bg` | **7.54:1** | AAA |
| Day `textSecondary` on `surface` | **8.32:1** | AAA |
| Day `textTertiary` on `bg` | **5.28:1** | AA |
| Day `textTertiary` on `surface` | **5.82:1** | AA |
| Day `textTertiary` on `surfaceAlt` | **4.77:1** | AA |
| Day `accentCool` on `bg` | **6.43:1** | AA+ |
| Day `accentCool` on `surface` | **7.09:1** | AAA |
| Day `accentAmber` on `bg` | **5.92:1** | AA+ |
| Day `danger` on `bg` | **5.52:1** | AA+ |
| Day `onAccentFill` on `accentFill` | **7.09:1** | AAA |
| Day `textPrimary` on `surfaceAlt` | **11.90:1** | AAA |

> 大字（≥ 18.66sp 粗體或 ≥ 24sp 一般）最低要求 3:1；本設計所有關鍵文字仍以 ≥ 4.5:1 為目標。

### 4.3 字體與字級

- **字族**：系統無襯線／Noto Sans CJK TC fallback（`sans-serif`、`sans-serif-medium`、`sans-serif-bold` 或 `TextAppearance` 指定），不打包額外字型檔。SVG 使用 `Noto Sans TC` → `Noto Sans CJK TC` → `PingFang TC` → `Microsoft JhengHei` → `Source Han Sans TC` → `sans-serif`。
- **數字**：距離、時間、ETA 使用等寬數字（`fontFeatureSettings="tnum"`），避免跳動。
- **行高**：大字 1.12–1.18；路名 1.22；正文 1.4；標籤 1.25。Android 關閉多餘字體 padding（`includeFontPadding=false`）。
- **字重**：主數字與路名 Bold 700；狀態與按鈕 SemiBold 600；標籤 Medium 500；避免 Thin/Light（車內低對比易糊）。

| Token | 尺寸（sp，100% 基準） | 權重 | 用途 |
|---|---|---|---|
| `displayXL` | 120–168 | 700 | L-L/L-XL 巨幅距離（1280→120、1920×1080→168） |
| `displayL` | 68–84 | 700 | 800×480 距離 68；1024×600 距離 84 |
| `displayM` | 44–74 | 700 | 448×720 距離 74；320×480 距離 44 |
| `titleRoadXL` | 46–58 | 700 | 大螢幕路名 |
| `titleRoadL` | 28–34 | 700 | 800／1024 路名 |
| `titleRoadM` | 22–27 | 700 | 窄版路名 |
| `titleL` | 30–32 | 700 | 後續路口路名、待命大字輔助 |
| `headline` | 24–68 | 700 | 待命主標、BLE 狀態 |
| `bodyL` | 18–20 | 400–500 | 自訂說明、目前道路 |
| `body` | 14–16 | 400–500 | 清單、次要資訊 |
| `label` | 12–14 | 500–600 | 小標、方向文字、按鈕 |
| `meta` | 10.5–11.5 | 400 | 圖例、頁尾、匿名標示（不得承載唯一關鍵資訊） |

### 4.4 間距、邊框、圓角、動態

- **間距階梯**：4／8／12／16／20／24／32／40／48／64dp。
- **主分區邊距**：320→12dp；448→14–20dp；800→20–28dp；1280→左 64dp／右 40dp；1920→40–48dp。
- **圓角**：主舞台與分區 `0dp`；按鈕／控制項 `2–4dp`；不使用 12–24dp 大圓角卡片。
- **陰影／高度**：`elevation = 0`；不使用模糊、發光、漸層疊亮。
- **觸控目標**：所有可點擊元素至少 **48×48dp**；主要啟動按鈕 52–64dp 高；控制項間距 ≥ 8dp（320 寬時允許相鄰但仍保持 48×48dp）。
- **焦點樣式**：D-pad／方向鍵聚焦使用 2dp `accentCool` 外框＋偏移 2dp，不以底色變化單獨表示。
- **動態**：版面切換 120–180ms 淡入／位移；抵達倒數以 2dp 線性進度條呈現；尊重系統動畫縮放（Animator duration scale 0 時無動畫）；不閃爍、不脈動。
- **分隔線**：1dp `divider`，只在資訊區之間使用，不包成卡片外框。

---

## 5. 原創幾何箭頭系統：方脊切角方向圖示

### 5.1 幾何規格

- **設計網格**：48×48 單位正方形；以 `min(width, height)` 等比縮放至 48／96／128／164／220／240／300dp 等尺寸。
- **骨幹（spine）**：7u 寬單線路徑，`butt` 端點、`miter` 尖角，保持方正切削感；不使用圓頭、不使用立體斜角。
- **轉角**：採 45° 切角（chamfer）而非大圓弧；90° 轉向於轉角前後各 5u 斜切，例如左轉骨幹 `M31 45 V32 L26 27 H16`。
- **箭頭頭部**：實心直角三角形，長 15u、底寬 30u、垂直於進入方向；以路徑末端方向旋轉，不自創非幾何弧形。
- **填色**：夜間 `textPrimary` `#F1EDE3`（對 `bg` 15.76:1）；日間 `textPrimary` `#1B2325`（對 `surface` 14.53:1）。主方向使用 100% 不透明；次要路口使用 `textSecondary`。
- **原創辨識點**：方脊、45° 切角、無圓角、無外框、單一實心幾何頭；同一套網格延伸所有方向，非任何品牌圖示翻版。
- **未知狀態禁用假箭頭**：`ManeuverType.UNKNOWN` 不畫任何方向箭頭、不畫直行箭頭、不畫問號箭頭。改畫「中性等待環」：18u 外環（2u 描邊）＋中央 8u 水平短線，`textTertiary` 或 `accentAmber`，並搭配文字「尚未取得轉彎資訊」。

### 5.2 方向對應表（ManeuverType → 幾何）

| `ManeuverType` | 幾何構造（48 網格） | 視覺語意 |
|---|---|---|
| `STRAIGHT` | 骨幹 `M24 45 V18`；頭部朝上，tip `(24,3)`、底 `x=9..39, y=18` | 直行 |
| `MERGE` | 直行骨幹＋右側/左側匯入短斜線（依實際方向；若方向未知以 `UNKNOWN` 處理） | 匯入 |
| `LEFT` | 骨幹 `M31 45 V32 L26 27 H16`；頭部朝左，tip `(3,27)`、底 `x=18, y=12..42` | 左轉 |
| `RIGHT` | 左轉鏡像：骨幹 `M17 45 V32 L22 27 H32`；頭部朝右，tip `(45,27)`、底 `x=30, y=12..42` | 右轉 |
| `SLIGHT_LEFT` | 骨幹由 `(29,45)` 上行至 `(29,32)`，45° 斜向 `(15,18)`；頭部旋轉 -45° | 偏左 |
| `SLIGHT_RIGHT` | `SLIGHT_LEFT` 鏡像；頭部旋轉 +45° | 偏右 |
| `RAMP_LEFT` | 同偏左但斜段較長、骨幹末端加 5u 切角 | 出口匝道左 |
| `RAMP_RIGHT` | `RAMP_LEFT` 鏡像 | 出口匝道右 |
| `SHARP_LEFT` | 骨幹上行後 135° 急折向左下，切角 5u；頭部旋轉 -135° | 急左轉 |
| `SHARP_RIGHT` | `SHARP_LEFT` 鏡像 | 急右轉 |
| `U_TURN_LEFT` | 上方 180° 八邊形切角迴轉（半徑 14u），出口向下；頭部朝下並略偏左 | 左迴轉 |
| `U_TURN_RIGHT` | 鏡像 | 右迴轉 |
| `ROUNDABOUT` | 開放 270° 環形骨幹（半徑 14u）＋出口處一個實心頭；不顯示未提供的出口編號 | 圓環 |
| `ARRIVE` | 不含箭頭；方切角定位標環＋中央方點＋底部短線 | 抵達目的地 |
| `UNKNOWN` | **不畫箭頭**：18u 等待環＋中央水平短線（`stroke-width=2u` 細線） | 尚未取得轉彎資訊 |

### 5.3 原生實作方式

- 在既有 `ManeuverArrowView`（`Canvas` + `Path`）上擴充 `ManeuverType` 幾何，不需新增第三方依賴；使用 48 單位虛擬座標再 `scale = min(w,h)/48` 映射。
- 以 `strokeWidth = 7f * scale`、`Paint.Cap.BUTT`、`Paint.Join.MITER`、`Paint.Style.STROKE` 繪製骨幹；頭部以 `Path` 三角形填色。
- `UNKNOWN` 只畫環與橫線，並由 UI 文字層顯示「尚未取得轉彎資訊」；不可由文字推測方向。
- 使用 `contentDescription` 等 Android 原生語意供系統讀屏（非無障礙服務綁定，也不在 UI 上顯示任何無障礙狀態）。

---

## 6. 全部狀態設計

> 通則：任何狀態都不顯示不存在的資料；沒有真實值時顯示「未知」或等待文案，而不是 0、直行箭頭或假 ETA。狀態帶優先順序（由高到低）：抵達返回 > BLE 斷線提示 > 升級遷移通知（一次性） > 模擬模式永久揭露。堆疊超過可用高度時，先壓縮遷移通知，再壓縮模擬揭露為單行，但抵達與 BLE 提示不可消失。

| 狀態 | 觸發與資料條件 | 版面與視覺 | 操作與誠實規則 |
|---|---|---|---|
| **待命 Standby** | 無導航 session；`mode_idle`；BLE 就緒或異常 | 左側大字「準備接收目的地」＋精簡說明＋最近目的地（若有）＋主要啟動按鈕；右側扁平清單顯示 BLE、已配對數、GMS/Maps、Android Auto、OHU、環境診斷與快捷列。夜間不使用高亮藍大卡。 | 保留「啟動原版 Google Maps 分割導航」「導航控制面板」「原版 Maps」「環境診斷／安裝引導」「語言／設定／模擬導航 PoC」；`proposal-b-standby-night.svg` 示意 |
| **有 ETA 但尚未取得轉彎資訊** | 行程摘要（時間／距離／ETA）有真實值；`ManeuverType.UNKNOWN` 或轉彎欄位為空 | 主視覺顯示中性等待環（無箭頭）＋「尚未取得轉彎資訊」＋「等待下一個路口」；右側/底部行程帶仍顯示真實 ETA／時間／距離；不顯示假的 0 公尺或直行；狀態條以琥珀圖示＋文字「等待轉彎資料」。 | 保留結束導航與面板操作；來源標記顯示真實來源；不推測路名或方向 |
| **單步 One-step** | 僅有下一個轉彎；無第 2／3 路口；或 `FollowTurnDisplayLimit.ONE` | 只顯示主方向舞台＋行程帶；後續路口區整個隱藏，不留空白卡片；主視覺可在高度允許下放大，但受字級上限與行寬限制。 | 不捏造後續路口；「共 N 個路口」只在 N 有真實依據時顯示 |
| **三步 Three-step** | 下一個＋第 2＋第 3 皆有真實資料，且設定/高度允許 | 主方向以最大字級呈現；右側（或窄版下方）顯示 2 列後續：方向圖示、路名、基準備註（`轉彎後`／`距車身`）、路段距離加 `*`；行高與圖示縮一級，不壓縮主方向。 | 必需尊重 `FollowTurnDisplayLimit`：`ONE` 只顯示 1 個、`TWO` 最多 2 個、`THREE` 最多 3 個、`AUTO` 依高度動態取 1–3；第 3 個無資料就不顯示 |
| **長路名 Long road name** | 路名超過欄寬（例如「測試戊大道二段延伸段」） | 主路名最多 2 行；CJK 可在字元間換行、拉丁字詞以詞界換行、不自動加連字號；優先縮字級（46→40→36 或 32→28→26）再省略；距離與轉向圖示位置固定不受推擠；後續列路名最多 1–2 行並以 `…` 結尾。 | 不可裁切字頂／字底；不可把單位（公尺／公里）擠出畫面；200% 時最多 2 行且不低於設計下限 22sp |
| **偏航重算 Rerouting** | `NavigationCoordinator.State.REROUTING`；舊路線已清除 | 主視覺改為中性等待環（無箭頭）＋「重新規劃中…」＋說明「已清除舊路線後續路口，等待新路線」；琥珀色左側細條＋圖示；後續列與行程摘要隱藏（不顯示舊 ETA）。 | 不可沿用重算前距離／路名／箭頭；結束導航仍可用；收到新有效路線後以淡入恢復 |
| **抵達返回 Arrival auto-return** | 已確認抵達；`arrivalReturnBanner` 啟動；延遲 0/3/5/10 秒 | 狀態條下方全寬通知帶（夜間 `surfaceAlt`＋青灰細條，日間 `accentCoolBg`），文字「已確認抵達目的地，3 秒後自動返回待命…」＋2dp 倒數進度細線；主視覺顯示原創 `ARRIVE` 定位標＋「已抵達」＋目的地；按鈕「留在導航畫面」「立即回待命」皆 ≥48dp。 | 取消即停止倒數並停留；立即回待命立即觸發既有返回流程；不閃爍、不遮擋整個畫面 |
| **BLE 斷線 BLE disconnected** | BLE 傳輸中斷但可能仍在 TTL 內；或完全過期 | 頂部傳輸狀態轉琥珀圖示＋文字「BLE 已中斷」／「使用 LAN 備援」；狀態條下顯示扁平提示線「已保留最後有效導航資料，逾時將自動清除」；若資料仍在 TTL 內可保留主方向但將來源標記降權；逾 TTL 立即轉等待狀態並清空舊資料。 | 不阻擋操作、不捏造新資料；重連成功自動移除提示；不使用紅色全螢幕警報 |
| **等待真實導航資料** | 尚無有效導航事件（AA Channel 10／通知皆未取得） | 平面等待區：中性等待環＋「等待真實導航資料」＋說明「僅顯示 AA 導航事件或 Maps 通知提供之真實欄位」；若有通知存取缺口，顯示「前往開啟通知存取」按鈕（48dp）。 | 不顯示箭頭、不捏造 ETA；來源標記可為空或顯示等待中 |
| **模擬模式 Sim** | 使用者明確選用模擬導航 | 狀態條下永久琥珀／低眩光警示帶：「模擬導航（本機合成測試資料，非真實 GPS 導航）」；來源標記顯示「模擬測試（非真實導航）」。 | 警示不可關閉；模擬資料亦使用匿名測試路名 |
| **升級遷移通知** | alpha.5→alpha.6 一次性遷移 banner | 扁平通知帶，文字說明預設已切換原版 Maps 分割並保留配對／設定；按鈕「了解」「切回 AA 實驗」48dp。 | 可關閉；不與抵達通知搶主視覺，堆疊時置於抵達帶下方 |

### 6.1 字體 100% / 150% / 200% 防裁切退讓規則

1. **先量測再排版**：以 `Paint`/`StaticLayout` 量測實際可用高度，扣掉狀態條、通知帶、行程帶、操作列後再決定主視覺與後續列數；不可用固定高度假設。
2. **100%**：完整顯示；後續列上限依版型（P-XS 0–1、P-S/P-M 2、L-S/L-M 2、L-L 2、L-XL 最多 3；皆受設定限制）。
3. **150%**：
   - 主方向距離保持最大；路名由 2 行降為 1–2 行並縮一級字級（約 -10%）。
   - 後續列最多 2 列（L-XL 最多 2 列）；隱藏目前道路與來源圖例次要文字；行程帶三欄可改為標籤與數值上下更緊湊排列。
   - 頂部狀態條：`widthDp < 400` 時隱藏品牌文字（只留 48dp 標記）；按鈕保持 48×48dp，不縮小。
4. **200%**：
   - 啟用「核心優先」：主方向圖示＋距離＋路名、行程帶（時間／ETA，至少兩項）、結束導航必須完整可見。
   - 後續列最多顯示 1 列（若高度仍不足則 0 列，只顯示主方向）；目前道路、來源圖例、目的地副標與次要說明隱藏。
   - 路名最大 2 行；距離使用 `autoSizeTextType` 在 40–最大字級間自動縮放（下限不可低於可讀門檻，寧可縮短單位為「m/km」但需搭配本地化）。
   - 行程帶由三欄改為 2+1 或單列水平滑動？**不使用滑動隱藏**；改為兩列三欄：第一列「時間／距離」、第二列「ETA」或把次要欄位收合，確保不裁切。
   - 任何文字不得透過負邊距或 clip 裁切；`maxLines + ellipsize` 僅用於路名尾部，數值與單位不得省略。
   - 若 320×480 在 200% 仍不足，允許壓縮裝飾性空白與隱藏目前道路，但**不可縮小 48dp 觸控目標**；必要時設定頁可完整承載所有選項。
5. **通用防裁切**：`includeFontPadding=false`、`lineSpacingMultiplier` 明確設定、`breakStrategy="balanced"`（API 23+）、CJK `hyphenationFrequency="none"`；文字容器使用 `wrap_content` 或 `0dp + weight` 配合 `minHeight`，不得給定小於字高的固定高度。

---

## 7. 重製設定頁資訊架構

### 7.1 版面原則

- 寬版（`widthDp ≥ 900`）雙欄：左欄「導航與自動化＋外觀與版面」、右欄「引導來源＋連線與裝置＋更新與關於＋進階摺疊」；窄版單欄垂直排列，所有列最小高度 56dp、可點區 ≥ 48dp。
- 不使用 MaterialCardView 堆疊；以分區標題＋1dp 細線＋`surface` 整面背景呈現。
- 所有設定列使用「標題 15–16sp SemiBold＋目前值 13sp Secondary」；可展開列有明確展開狀態圖示。
- 標題列保留 `btnHuSettingsBack` 48×48dp 與「車機設定」。

### 7.2 分區與保留項目（全部既有非無障礙設定）

| 分區 | 保留的既有設定／ID | 說明 |
|---|---|---|
| **1. 導航與自動化** | 預設導航模式 `rowHuDefaultNavMode`／`tvHuDefaultNavModeValue`；原版 Maps 顯示方式 `rowHuNativeMapsPresentation`；BLE 自動開始 `rowHuAutoStartBle`；導航途中替換確認 `rowHuConfirmReplace`；抵達自動返回 `rowHuAutoReturnArrival`；抵達提示秒數 `rowHuArrivalDelay`；手動結束返回 `rowHuAutoReturnCancel` | 全部保留；對應 `defaultNavigationModeName`、`nativeMapsPresentationName`、`autoStartOnBleReceive`、`confirmReplaceWhileNavigating`、`autoReturnHomeOnArrival`、`arrivalReturnDelaySeconds`、`autoReturnHomeOnManualCancel` |
| **2. 外觀與版面** | 語言 `rowHuLanguage`；主題 `rowHuTheme`；一般介面字體 `rowHuUiFont`；導航面板字體 `rowHuPanelFont`；橫向比例 `rowHuSplitLayout`（含系統分割限制說明）；Google Maps 路名可讀性說明 `btnHuMapReadabilityGuide` | 對應 `language`、`theme`、`uiFontScale`、`headunitPanelFontScale`、`headunitLayout`；保留深／淺／跟隨系統與 100/125/150/200% |
| **3. 引導資料來源** | 導航通知存取 `rowHuNotifAccessSource`／`tvHuNotifAccessStatus`；後續路口顯示上限 `rowHuMultiManeuvers`；本機離線 OCR 實驗 `rowHuOcrExperimental`（預設關閉）；路名放大說明入口（可與第 2 區共用或放此區） | **刪除** `rowHuA11ySource`／`tvHuA11ySourceStatus` 及所有無障礙字樣；保留 `followTurnDisplayLimit`、`localOcrExperimentalEnabled`；通知存取為優先來源 |
| **4. 連線與裝置** | 藍牙顯示名稱 `rowHuDisplayName`；管理已永久配對手機 `btnHuManagePeers`；LAN 備援 `btnHuLanToggle`；環境能力矩陣 `btnHuEnvMatrix`；系統/BLE/授權診斷 `btnHuDiagnostics`；**新增：匯出本機診斷摘要 `btnHuExportDiagnostics`** | 保留 `api` 原有功能；顯示名稱提示「僅 App 層名稱，非系統藍牙名稱」 |
| **5. 更新與關於** | 檢查公開更新 `btnHuCheckUpdate`；更新頻道／PAT 設定與清除（既有 updater 對話框流程）；版本資訊 `tvHuVersionAbout`；手動開啟 GitHub Releases | 保留所有公開更新與可選 PAT 功能；版本號於實作時更新為 alpha.8 |
| **6. 進階／實驗（最後摺疊，預設收合）** | 展開／收合 `btnToggleExperimentalAa`；AA 啟動顯示方式 `rowHuAaPresentation`；AA 失敗改用原版 Maps `rowHuAaFallbackMaps`；Open Headunit 狀態 `tvOhuIntegrationStatus`、同步 `btnOhuSync`、常用設定 `btnOhuConfigure`、夜間即時同步 `btnOhuNightLive`、開啟 App `btnOhuOpenApp`；AA 顯示比例 `aaDisplayScalePresetName`；網頁文字縮放 `rowHuWebZoom`；嵌入實測探針 `btnHuEmbeddingProbe`；開啟網頁預覽 `btnHuOpenWebBackup`；桌面版版面 `webDesktopLayoutEnabled` | 位於最後且預設收合；保留所有實驗設定與 OHU IPC 功能；AA = Android Auto，與無障礙無關 |
| **頁尾** | 一鍵恢復預設 `btnHuResetDefaults` | 保留，需二次確認對話框；重設後回到預設 Maps-First 與標準字級／65-35 版面 |

### 7.3 無障礙全移除

- 設定頁不出現任何無障礙服務區塊、狀態、授權按鈕、說明或對話框。
- 設定搜尋／索引（若未來加入）不得命中「無障礙／A11y／accessibility」，也不得提供系統無障礙設定捷徑。
- 既有 `YuaNavAppearanceStore` 的 `accessibilitySourceConsented`、`accessibilitySourceEnabled` 不再被任何 UI 讀取或顯示；可保留欄位避免舊版 prefs 衝突，或於後續版本遷移清除。
- 主畫面的模擬、通知、AA 來源文案全部移除「無障礙」字樣；資料來源只呈現真實可用來源。

### 7.4 新增：本機診斷匯出入口

- **位置**：設定 →「連線與裝置」→ 最後一列「匯出本機診斷摘要」；副標「僅含裝置與連線摘要，不含位置、路線或金鑰」。
- **操作**：點擊呼叫 Android 系統文件選擇器 `Intent.ACTION_CREATE_DOCUMENT`（`MIME=application/json`，建議檔名 `yuanav-diagnostics-YYYYMMDD-HHmm.json`）；不需額外儲存權限、不新增函式庫、不自動上傳；完成後以 Toast/Snackbar 顯示已儲存檔名。
- **匯出內容（白名單）**：
  - App 版本／versionCode／schema version；語言、主題、UI/面板字級、橫向比例。
  - 目前視窗寬高 dp、密度、smallestWidthDp、fontScale、當前版型模板（PORTRAIT/LANDSCAPE）與層級。
  - BLE 狀態、已配對手機數量、顯示名稱、LAN 備援狀態；Wire ID 只輸出遮罩後前 4 碼（如 `8F3A…`）。
  - GMS/Maps、Android Auto、Open Headunit 的可用性布林值與版本（若有）；通知存取是否已授權；目前資料來源列舉（NOTIF／AA／SIM／NONE）；是否正在重算、是否過期。
  - 更新頻道與上次檢查結果（不含 PAT）。
- **明確排除**：GPS 座標、目的地、路名、路線歷史、配對金鑰、完整 Wire ID、GitHub PAT、任何無障礙服務狀態、任何帳號或個資。
- **隱私**：純本機產生、由使用者自行決定分享；UI 明示「不含位置與金鑰」。

---

## 8. 操作流與狀態轉換

### 8.1 核心流程

1. **啟動／待命**：開啟 App → 待命頁；頂部狀態條顯示模式、BLE、來源；右側環境摘要即時檢查；主要焦點落在「啟動原版 Google Maps 分割導航」（D-pad 聚焦外框 2dp）。
2. **手機分享目的地**：BLE/LAN 收到連結 → 既有目的地對話框（保留原功能）；若導航中且 `confirmReplaceWhileNavigating=true` → 先詢問替換；使用者選擇 Maps 分割／控制面板／原版 Maps／AA 實驗或保留目前；依 `defaultNavigationModeName` 與自動開始設定執行。
3. **進入導航**：狀態條切為「導航中」；主視覺先進入「等待真實導航資料」或保留等待環；收到有效欄位後漸入填滿；資料來源標記始終可見。
4. **行駛中更新**：下一個轉彎更新 → 主方向與方向圖示更新；第 2／3 路口依真實資料與上限出現；行程摘要更新；未取得轉彎但 ETA 有值時走「有 ETA 但尚未取得轉彎資訊」狀態。
5. **偏航重算**：偵測重算 → 清空舊箭頭／路口／ETA，顯示「重新規劃中…」等待環；新路線到達 → 恢復；不可在重算期間閃回舊資料。
6. **抵達**：確認抵達 → 頂部抵達通知帶＋倒數細線；可取消停留或立即回待命；延遲秒數依 `arrivalReturnDelaySeconds`（0/3/5/10）；計時到 → 回待命；手動結束導航依 `autoReturnHomeOnManualCancel` 決定是否回待命。
7. **BLE 斷線**：狀態條琥珀提示＋扁平提示線；TTL 內保留最後有效資料但標示；逾時清除並進等待；重連自動恢復。
8. **設定變更**：頂部主題／字體／比例按鈕即時套用並持久化；進入設定頁修改語言／主題／字級等立即或關閉後套用；重置需確認；診斷匯出呼叫 SAF；進階 AA 區預設收合，展開後才顯示 OHU 操作。
9. **返回鍵／D-pad**：返回關閉設定或對話框；焦點順序依視覺閱讀順序（狀態條 → 主方向 → 後續 → 行程 → 操作），所有可點元素 48dp 以上。

### 8.2 頂部狀態條在窄寬的自適應

- `widthDp ≥ 400`：品牌標記＋「YuaNav」＋模式＋傳輸狀態＋四個 48×48dp 控制（主題、字體%、分割比例、設定）。
- `320 ≤ widthDp < 400`：隱藏「YuaNav」文字與部分次要間距，只留品牌標記、模式／狀態文字與四個 48×48dp 控制（字體與比例以簡短數值顯示）。
- `fontScale ≥ 150%` 且寬度不足：模式／傳輸文字可縮短為「導航中」＋圖示，「BLE 已連線」簡化為圖示＋「已連線」；功能與觸控區不縮小、不隱藏。

---

## 9. 原生 Android XML／View 實作可行性評估

### 9.1 建議架構

- **零 WebView、零新增 runtime 依賴**：沿用專案已存在的 `ConstraintLayout`、AndroidX/AppCompat、MaterialButton 與自訂 `ManeuverArrowView`；本提案的平面版面用 `LinearLayout`／`ConstraintLayout`／`FrameLayout` 即可完成，不需 RecyclerView、Compose 或動畫庫。
- **版型切換**：
  - 方案 1（建議）：兩個原生 XML——`view_guidance_portrait.xml` 與 `view_guidance_landscape.xml`——放入 `AdaptiveGuidanceHost`（FrameLayout）；依 `widthDp/heightDp` 決策只 inflate 一個，切換時重新綁定同一組既有 ID。狀態仍由既有 Activity／Coordinator 持有，不因重綁遺失。
  - 方案 2：單一 ConstraintLayout 以 `ConstraintSet` 切換約束；適合不喜歡雙 XML 的團隊，但 200% 字體時仍需動態顯隱與量測。
- **既有 ID 相容**：保留 `cardNextTurn`、`tvNextTurnDistance`、`tvNextTurnRoad`、`ivNextTurnArrow`、`cardTripSummary`、`tvRemainingTime`、`tvRemainingDistance`、`tvEta`、`cardFollowingTurn`、`tvFollowingTurnRoad`、`tvFollowingDistanceBasis`、`cardThirdTurn` 等 ID 作為綁定節點（即使實體改為 LinearLayout/FrameLayout 而非 MaterialCardView），可大幅降低 Activity 修改量。`HeadunitMainActivity` 目前以 `findViewById` 與條件 visibility/text 綁定，可直接對接新容器。
- **量測與監聽**：`OnLayoutChangeListener`／`OnApplyWindowInsetsListener` 監聽內容區變更；`onConfigurationChanged` 監聽 `fontScale`／`smallestScreenWidthDp`；只有版型層級改變才 `requestLayout`，避免迴圈。API 30+ 用 `WindowMetrics`，API 29 用 `DisplayMetrics` 與 `decorView.rootWindowInsets` 相容。
- **方向圖示**：擴充 `ManeuverArrowView` 以 48 網格 `Path` 繪圖；純 Canvas 低開銷、無點陣圖資產；`UNKNOWN` 只畫等待環。可另提供 vector drawable 供設定頁小圖示使用，但不強制。
- **字體與防裁切**：使用 `AppCompatTextView` + `autoSizeTextType="uniform"`（設定 min/max 與 step）或自訂 `FitTextView` 量測；`maxLines`、`ellipsize`、`breakStrategy`、`hyphenationFrequency` 皆為平台既有 API；不需要下載字型。
- **顏色與主題**：新增 `values/colors.xml` 與 `values-night/colors.xml`（或沿用既有 `ui-core` 色彩資源新增 token 名稱，實作階段再決定）對應第 4 節；以 `TextView.setTextColor`/`backgroundTint` 綁定；跟隨系統由既有 `AppCompatDelegate` 處理。
- **設定頁**：改用 `ScrollView` + 平面 `LinearLayout` 分區（既有 `ScrollView` 已使用）；寬版以水平 `LinearLayout` 雙欄；不新增依賴。摺疊區以既有 `experimentalAaContentContainer` 的 visibility 切換保留。
- **診斷匯出**：Kotlin 端以 `Intent(Intent.ACTION_CREATE_DOCUMENT)` 取得 URI，透過 `contentResolver.openOutputStream(uri)` 寫入 JSON（可用 Android 內建 `org.json.JSONObject`，零依賴）；不需外部儲存權限。

### 9.2 效能與安全

- **低功耗**：無陰影、無模糊、無漸層疊圖、無常駐動畫；只有單一 Canvas 方向圖示與少數 TextView 更新；避免整頁重建。
- **防誤觸**：按鈕間距 ≥ 8dp；主要啟動與結束導航使用不同視覺權重（填色 vs 描邊危險色）；行駛中不彈出遮擋式更新提示（沿用既有 `msg_update_blocked_nav` 原則）。
- **資料誠實**：UI 只綁定 Coordinator 已驗證欄位；保留重算清除、TTL、來源優先權；不因版面改版而改動資料真假判斷。
- **多語言**：繁體中文為主要字串，保留英文／簡中長度測試；預留 30% 文字膨脹空間；所有路名以測試假名呈現。

### 9.3 驗證計畫（本提案尚未執行）

未來實作時應以截圖回歸矩陣檢查：

- 尺寸：800×480、1024×600、1280×720、1920×720、1920×1080、320×480、448×720、512×800。
- 主題：夜間／日間／跟隨系統。
- 字級：100% / 125% / 150% / 200%（含 Android 系統字級）。
- 狀態：待命、等待資料、有 ETA 無轉彎、單步、三步、長路名、偏航重算、抵達返回、BLE 斷線、模擬模式。
- 檢查：無文字裁切、無數字／箭頭重疊、觸控目標 ≥ 48dp、對比度符合第 4 節、無任何無障礙 UI 字樣、所有來源欄位與既有 ID 綁定正常。

---

## 10. 原型檔案說明與已知限制

| 檔案 | 內容 | 尺寸 |
|---|---|---|
| `proposal-b-split-night-448x720.svg` | 夜間、窄直式分割窗格：緊湊狀態條、左方向柱＋右大字距離／路名、後續 2 列、`*` 路段距離圖例、底部行程帶與操作列 | 448×720 |
| `proposal-b-800x480-day.svg` | 日間、寬橫向小螢幕：左 60% 主方向、右 40% 後續路口＋行程＋操作 | 800×480 |
| `proposal-b-1280x720-night.svg` | 夜間、寬橫向大螢幕：放大箭頭與巨幅距離、右側後續與行程摘要、低眩光配色 | 1280×720 |
| `proposal-b-standby-night.svg` | 夜間待命頁：大字待命主視覺、主要啟動按鈕、右側扁平連線／環境清單與快捷入口 | 1280×720 |

**已知限制與待決事項：**

- 未做真實裝置驗證；SVG 文字量測為人工保守配置，實作時仍須以 Android `StaticLayout` 做 100/150/200% 與英文／簡中截圖回歸。
- 實際車機可能有系統列、圓角、分割線遮擋；實作需以 `WindowInsets` 計算內容區後再套用矩陣。
- 既有 `activity_headunit_main.xml` 的 `btnMapReadabilityGuide`、`btnStageAaSelfMode` 等控制面板按鈕在方案 B 主要畫面以既有流程保留；是否在精簡主畫面直接顯示或收進「導航控制面板」需依實作 Story 決定，但功能不可刪除。
- 診斷匯出格式欄位可在實作前與維護者確認（建議 JSON v1，白名單制），但不得包含位置、路線、金鑰或任何無障礙狀態。
- 本提案只新增指定文件與 4 張 SVG，未改動任何 App 原始碼、XML、Gradle 或簽章資料。
