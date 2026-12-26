# Google Maps 架構比較、概念管線與互通性研究（P0）

> **查閱日期**：2026-12-26
> **涵蓋範圍**：依任務第 3 節要求，並行比較全部 6 條技術路線，並嚴格區分「原始向量資料」、「已建構場景」、「GPU 指令」與「像素」。

---

## 1. 六大路線並行比較總表

| 路線 | 說明 | 零付費 / 無信用卡 | 免 Root / 免改 APK | 真實 Google 圖資與路況 | 可做路段級 Route-Aware 過濾與自繪 | 授權與法律狀態 | 結論 |
| :--- | :--- | :---: | :---: | :---: | :---: | :--- | :--- |
| **路線 1：官方 SDK / REST API**（Nav SDK / Maps SDK / Routes / Places / Tiles） | 透過 Google Cloud 官方介面取得服務 | 否（皆需帳單與 API Key；Nav SDK 限商業） | 是 | 是 | **受限**：Maps SDK 僅全域類別樣式；公開 Tiles 為 PNG 光柵；Automotive 向量僅企業合約 | 合規（須守 §3.2.3 不混用、不快取、留署名） | 無法零付費自繪；保留合規可選 Adapter 介面與說明 |
| **路線 2：原版 Google Maps 公開介面與黑箱研究** | 分享連結、`ACTION_VIEW` Intent、`google.navigation:`、公開通知 | 是 | 是 | 是（在原版 App 內） | 否（無結構化道路幾何與鄰街拓撲輸出） | 合規（僅使用公開 Android Intent 與連結） | **採用於連結解析與合法移交備案** |
| **路線 3：授權/法定例外範圍內互通性與逆向評估** | 評估私有協議/端點可否重用 | N/A | 否（若繞過驗證/TLS/完整性） | N/A | N/A | **未獲授權禁止**：Google Maps Additional ToS §2 禁止逆向擷取、禁止重用未授權私有端點與憑證 | **嚴格止步於公開資料與黑箱分析**；不實作任何私有端點呼叫 |
| **路線 4：取得渲染前結構化資料並由 YuaNav 自繪** | 評估能否從受支援介面拿到向量路段/拓撲/POI/步驟 | 否 | 是（若用企業介面） | 僅限 Automotive 企業合約 | **是**（YuaNav `route-filter` + `map-renderer` 已實作並以模擬拓撲驗證） | 公開免費管道**阻塞**；僅企業合約或自有/模擬資料可行 | 誠實標記 **BLOCKED**；以嚴格隔離之模擬資料完成原生自繪 PoC |
| **路線 5：無 Root / 無改 APK 之 App 虛擬化與內嵌** | 評估一般權限容器、讀取私密快取/記憶體、無修改注入 | 是 | **技術上不可行** | N/A | 否 | 違反沙盒邊界或觸發 Play Integrity / 簽章驗證與 ToS 禁止修改條款 | **明確排除（INFEASIBLE / BLOCKED）** |
| **路線 6：原版前景 + 資訊面板 / 通知輔助 / MediaProjection+OCR** | 保留原版 Maps 負責渲染，外部輔助顯示或最後手段截圖辨識 | 是 | 是（需使用者手動授權通知或螢幕擷取） | 是（原版 App） | 否（無法重繪原版地圖，僅疊加面板） | Notification API 屬 Android 公開介面（脆弱）；MediaProjection/OCR 不可冒充原生重繪 | **通知輔助列為可選實驗備案**；MediaProjection/OCR 僅記錄為最後備案且不冒充自繪 |

---

## 2. 本機資料解析、場景建構、渲染與 GPU 輸出之概念管線區分

依任務第 3.2 與 3.4 節要求，任何地圖系統皆存在四個**截然不同、不可混為一談**的抽象層級：

```mermaid
flowchart LR
    L1["1. 原始向量與拓撲資料\n(Raw Vector & Topology)\n路段ID、高程zLevel、交會節點、POI、路線步驟"] --> L2["2. 已建構場景圖\n(Built Scene Graph)\n篩選後幾何、圖層順序、文字排版框、碰撞結果"]
    L2 --> L3["3. GPU 繪圖指令串流\n(GPU Command Stream)\nGLES/Vulkan Draw Calls、VBO/IBO、Shader Uniforms"]
    L3 --> L4["4. 像素緩衝區輸出\n(Rasterized Pixels)\nFramebuffer / Surface / Screenshot Bitmap"]
```

| 層級 | 內容型態 | 是否保留路段 ID 與相鄰拓撲 | YuaNav 實作能否基於此層執行 Route-Aware 路名過濾？ | 在非 Root Android 上能否從原版 Google Maps 取得？ |
| :--- | :--- | :--- | :--- | :--- |
| **1. 原始向量資料（Raw Vector Data）** | 結構化經緯度折線、道路等級、路段 ID、路口連接關係、`zLevel`（高架/平面）、商家座標與名稱、交通速度 | **完整保留** | **可以（唯一理想層級）**。可依拓撲鄰接與走廊規則決定顯示/隱藏路名與沿途商家 | **無法**（受控於原版 App 私有資料目錄 `/data/data/com.google.android.apps.maps` 與加密私有連線，無公開介面） |
| **2. 已建構場景（Built Scene）** | 已經過視錐裁切、LOD 簡化、字型排版與標籤置放的渲染物件樹 | 部分遺失（未入選的鄰街可能已被剔除，拓撲關係常已扁平化） | 困難且不完整 | **無法**（存在於原版 App 行程記憶體內，受 Linux UID 與 SELinux 隔離） |
| **3. GPU 指令（GPU Commands）** | 三角形頂點、文字紋理 Atlas UV、著色器參數 | **已遺失語意**（無法可靠還原某組三角形對應哪條路名或屬於第幾層高架） | **不可行**（僅剩幾何圖元，無道路拓撲與語意） | **無法**（無 Root 且不修改 APK/系統驅動時，一般 App 無法攔截他程式之 GLES/Vulkan 指令流） |
| **4. 像素（Pixels）** | 2D RGBA 畫面截圖（`MediaProjection`）或預先算繪之 PNG 圖磚 | **完全遺失** | **不可行**（只能做 OCR 辨識螢幕文字，無法抹除原圖上已烘培的雜亂路名再重畫底圖） | 僅能經使用者明確同意以 `MediaProjection` 擷取像素（屬於最後備案，高延遲、高耗電、絕非原生重繪） |

---

## 3. 路線 5 深入分析：為何無 Root / 無改 APK 無法讀取原版 Google Maps 私密資料或虛擬化攔截

1. **Android 應用程式沙盒（UID / SELinux 強制存取控制）**：
   - 自 Android 10 (API 29) 至 Android 17 (API 37)，每個安裝套件擁有獨立 Linux UID 與 SELinux domain（`untrusted_app`）。普通 App 對 `/data/data/com.google.android.apps.maps/`（含 SQLite、向量磚快取、Protobuf 快取）以及 `/proc/<pid>/mem` 完全無讀取權限（kernel 直接回傳 `EACCES`）。
2. **無 Root App 虛擬化容器（如 VirtualApp 類架構）之法律與技術上限**：
   - 此類容器須將目標 APK 載入宿主行程空間並 Hook `Binder` / `PackageManager` / `ClassLoader`。
   - **技術阻塞**：現代 Google Maps 與 Google Play Services 深度依賴真實系統簽章驗證、Play Integrity、GMS Core 行程通訊與 ABI 原生函式庫校驗；在不修改 APK 且無 Root 的虛擬容器中極易崩潰或被 GMS 拒絕服務。
   - **授權阻塞**：未經 Google 書面授權，將原版 Google Maps 載入第三方容器以攔截內部資料流違反 Google Maps Additional Terms of Service §2（不得修改、逆向、擷取或建立衍生服務）。因此 YuaNav **不實作**任何虛擬化容器或記憶體/快取讀取。

---

## 4. 路線 2 與路線 6 細節：公開分享連結與通知輔助之真實邊界

### 4.1 分享連結黑箱格式觀察
手機端透過 Google Maps 原生「分享」選單送出 `ACTION_SEND` (`text/plain`)，實務上常見格式包含：
- `地點名稱\nhttps://maps.app.goo.gl/<token>`（短網址，經 HTTPS 302 導向 `https://www.google.com/maps/place/...` 或 `https://maps.google.com/...`）
- `https://www.google.com/maps/place/<名稱>/@<camLat>,<camLng>,<zoom>z/data=...!3d<pinLat>!4d<pinLng>...`
  - **關鍵陷阱**：`@<camLat>,<camLng>,<zoom>z` 是**攝影機視角中心**，而非真實目的地！真正目的地座標位於 `!3d<lat>!4d<lng>`（或查詢參數 `q=` / `destination=`）。YuaNav `link-resolver` 嚴格區分二者，避免誤導航至地圖畫面中心。
- `https://www.google.com/maps/dir/<起點>/<終點>/...` 或 `https://www.google.com/maps/dir/?api=1&origin=...&destination=...&waypoints=...&travelmode=driving`
- 僅含攝影機中心（如 `https://www.google.com/maps/@25.033,121.565,15z`）而無精準目的地：YuaNav **拒絕猜測座標**，回報 `NeedsConfirmation` 並提供「以原版 Google Maps 開啟」備案。

### 4.2 通知輔助（`NotificationListenerService`）之真實邊界
- **優點**：使用 Android 公開通知監聽介面、免 Root、免修改 APK、零 API 費用。
- **明確限制**：
  1. 需使用者於系統設定手動授予「通知存取權」。
  2. Google Maps 通知屬展示層（UI `RemoteViews`），無官方穩定 Schema，App 更新可能變更字串格式。
  3. `extras` 僅暴露人類可讀的標題/內文文字，**不提供**原始道路幾何、下下個轉彎完整結構或精準路口拓撲；方向箭頭常包在 `RemoteViews` 內無法直接可靠抽取語意。
  4. 受限於背景通知節流與非同步更新，延遲高於原生導航核心。
- 因此 YuaNav 僅將其作為**可選實驗性輔助適配器**，缺少欄位一律顯示「未知」或隱藏，**絕不捏造指令**，也不冒充原生重繪客戶端。
