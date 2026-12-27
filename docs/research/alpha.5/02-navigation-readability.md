# YuaNav `v0.1.0-alpha.5` — P0-B 研究報告 02：地圖道路名稱放大（100% / 150% / 200%）與轉彎路口可辨識性

- **研究日期**：2026-12-28
- **實證結論（嚴格區分四種概念，絕不混為一談）**：
  1. **Google 地圖獨立道路名稱放大（僅放大地圖路名、不改視野與其他 UI）**：**`BLOCKED`（平台未開放）**。不論 Android Auto 投影或原版 Google Maps App，Google 均未對第三方提供獨立調整地圖道路標籤字體倍率之公開 API。
  2. **AA 協商邏輯 DPI 縮放（透過 Open Headunit `dpi-pixel-density` + `dpi-floor-override` 實際寫入 AAP `ServiceDiscoveryResponse`）**：**`PARTIAL`（本版實作控制與預設檔，待實體 Tab S9 / 車機同路線實拍量測）**。提高 AAP 宣告 DPI 會讓 Google Maps 依更高 `px/dp` 比例繪製**較大的地圖道路名稱與原版導航提示卡**，但**同時等比放大整套 AA 介面並縮減可見地圖 dp 視野**，屬「AA 整體顯示縮放」，**絕非**「獨立地圖標籤放大」。
  3. **YuaNav 原生導航面板字級（`100% / 125% / 150% / 200%`）**：**`PASS`（本版擴充至 200% 並實測全尺寸無裁切）**。獨立放大下一轉向箭頭、距離、目標道路、目前道路、剩餘距離／時間與 ETA，但**原生面板通過不代表地圖道路標籤目標通過**。
  4. **本機 OCR 文字辨識／重繪原版地圖標籤**：**不納入正式駕駛模式**。實時截圖／OCR 具定位延遲、視角移動偏移、中文字形誤判風險，且不得遮蓋或修補原版地圖標籤或以 OCR 充當可信行車指令。

---

## 1. 上游 Open Headunit / Android Auto 顯示與 DPI 協商實源核實

核實 `open-headunit` (`dedd4b1eda79`) 之 `ServiceDiscoveryResponse.kt`、`HeadUnitScreenConfig.kt`、`AnnouncedDensityPolicy.kt` 與 `DisplayLayoutPolicy.kt`：

### 1.1 AAP 協商公式與真實限制
- Android Auto 依接收端在 `ServiceDiscoveryResponse` 宣告之 `(codecResolution, marginWidth, marginHeight, pixelAspectRatioE4, density)` 計算邏輯畫布：
  $$\text{canvasWidthDp} = \left\lfloor \text{visibleWidthPx} \times \frac{160}{\text{densityDpi}} \right\rfloor,\quad \text{canvasHeightDp} = \left\lfloor \text{visibleHeightPx} \times \frac{160}{\text{densityDpi}} \right\rfloor$$
- **縮放方向（以實源為準）**：在相同輸出像素解析度（如 `1280×720`）下，**提高宣告之 `densityDpi` → 每個 `dp` 佔用更多實體像素（`densityDpi / 160` 倍）→ Google Maps 道路名稱與 AA 原版轉彎卡片之像素字高成比例放大**；代價是可見邏輯畫布（`dp` 視野）成反比縮小。
- **Google HUIG 最小畫布下限（`AnnouncedDensityPolicy.kt:11-12`）**：
  - 橫向 HUIG 下限：`748 × 450 dp`（`huigMaxDpi(w, h) = min(w * 160 / 748, h * 160 / 450)`）。
  - 以 `1280×720` 為例：`huigMaxDpi(1280, 720) = min(273, 256) = 256 dpi`。若 `dpi-floor-override = false`，Open Headunit 會將使用者輸入高於 `256` 之 DPI 箝制在 `256 dpi`（約 **160%**）。
  - 開啟 `dpi-floor-override = true` 後，Open Headunit 允許將更高 DPI（如 `320 dpi` = **200% 目標**）直接寫入 AAP 協商；但若畫布跌破 `748×450 dp`，部分版本 Android Auto 會切換緊湊版面或縮小側邊工具列，**直向模式下 `PORTRAIT_FLOOR`（`narrowW = 730 dp`）不可覆寫，超過上限會導致 Maps 觸控失效**（`AnnouncedDensityPolicy.kt:132`）。

### 1.2 各標準解析度對應 100% / 150% / 200% 目標 AA 邏輯 DPI 對照表

| 協商解析度 (`resolutionId`) | 100% 標準基準 (`160 dpi` 等效) | 150% 大字目標（`1.5× px/dp`） | 200% 特大目標（`2.0× px/dp`，需 `dpi-floor-override`） | 視野與版面影響說明 |
| :--- | :--- | :--- | :--- | :--- |
| **480p (`800×480`, id=1)** | `160 dpi` (`800×480 dp`, CANONICAL) | `170 dpi`（HUIG 上限）或 `240 dpi`（覆寫後 `533×320 dp`） | `320 dpi`（`400×240 dp`，過窄不建議） | 480p 原生像素低，不建議設 200%，建議改 720p + 240 dpi。 |
| **720p (`1280×720`, id=2)** | `160 dpi` (`1280×720 dp`, WIDESCREEN) | **`240 dpi`**（`853×480 dp`，ONE_APP，**合規不破 HUIG 下限**） | **`320 dpi`**（`640×360 dp`，**需開啟 `dpi-floor-override=true`**） | **720p + 240 dpi** 為兼顧字高 1.5× 與穩定觸控／版面的最佳實測起點；320 dpi 須於實機核對 AA 版本是否接受。 |
| **1080p (`1920×1080`, id=3)** | `240 dpi`（`1280×720 dp`, WIDESCREEN） | **`360 dpi`**（`853×480 dp`，**合規不破 HUIG 下限**） | **`480 dpi`**（`640×360 dp`，**需開啟 `dpi-floor-override=true`**） | 高解析度平板（Tab S9）與 1080p 車機使用 1080p + 360 dpi 可在銳利像素下達 1.5× 放大。 |
| **Auto (`0`)** | `dpi-pixel-density=0`（依面板自動計算） | 依裝置螢幕像素比例以 `baseDpi × 1.5` 推算並落入 `[160, 420]` | 依 `baseDpi × 2.0` 推算並提示需 `dpi-floor-override=true` | YuaNav 於設定頁直接顯示「請求 DPI / 預估畫布 dp / 是否需重連生效」，不放無效假滑桿。 |

---

## 2. 三層字體與路口可辨識性之誠實分層設計

| 層級 | 本版實作與真實能力 | 實測驗證狀態 |
| :--- | :--- | :--- |
| **1. Google 地圖道路名稱** | 透過 `OpenHeadunitSettingsContract` 正式寫入 `resolutionId` + `dpi-pixel-density` + `dpi-floor-override` 調整 **AA 整體邏輯顯示比例（100% / 150% / 200% 目標）**，明確標示「同步放大地圖路名與 AA 原生 UI、視野會縮小，非獨立路名縮放」，更改後提示需重連 AA 會話生效。 | **PARTIAL**：JSON 契約與協商計算已單元驗證；**實體同路線 100/150/200% 像素字高實拍對照待 Tab S9 / 實體車機補測（T06）**。 |
| **2. Google 原版導航提示** | 在 AA 模式下同步受上述邏輯 DPI 影響放大；原版非 AA Google Maps App 無法由第三方 App 改變內部字體。 | 同上。 |
| **3. YuaNav 原生轉彎與路口面板** | 擴充為 **`100% / 125% / 150% / 200%`** 四段獨立字級，搭配**大型高對比轉彎箭頭、特大轉彎距離、最多 3 行繁中長路名防裁切、目前道路與圓環出口強調**；在多視窗支援裝置與 AA 並排顯示，單視窗裝置提供修復後之備援大字懸浮卡。絕不在地圖上畫猜測的路口圈或假箭頭。 | **PASS**（API 29 實機模擬器與 Robolectric 驗證 100/125/150/200% 多解析度零裁切）。 |
