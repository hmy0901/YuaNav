# ADR-003：車機原生 UI 與硬體加速向量地圖渲染架構選擇

- **狀態**：已核准（Accepted）
- **日期**：2026-12-26

## 背景
硬性與架構需求：
- 嚴禁使用 WebView 包裝充當原生 UI。
- 車機端支援 Android 10 (API 29) 低效能硬體與多 ABI，並適配 Android 17 (API 37) 大螢幕自適應規範及 1024×600、1280×720、1920×720 等橫向尺寸。
- 初期地圖更新目標 15–30 FPS，須能記錄真實 CPU、RAM、掉幀與影格時間數據。
- 支援高對比日夜模式、字體縮放、可調分割比例（預設左 65% 地圖 / 右 35% 導航資訊）及高架/平面拓撲過濾與 2D 標籤防碰撞。

## 決策
1. **UI 框架選擇：原生 Android Views（ConstraintLayout + Guideline 動態比例分割 + VectorDrawable）**：
   - 相較 Jetpack Compose，原生 Android Views 在 Android 10 低階車機（常見 2GB RAM、四核心 Cortex-A53）上具有更低冷啟動記憶體開銷、免除 Compose Runtime 首次著色器編譯卡頓、極小 APK 體積與跨 API 29–37 高度穩定性。
   - 所有佈局採百分比 `Guideline`、自適應 `sp`/`dp` 比例與無鎖定螢幕方向設定，同時滿足 Android 10 多解析度車機與 Android 17 大螢幕強制自適應規範。
2. **地圖渲染引擎選擇：`YuaNavMapView`（自製原生硬體加速 Android `Canvas` 向量渲染器）**：
   - 透過 Android HWUI（Hardware-Accelerated DisplayList / Skia GPU 後端）直接繪製向量道路、高架橋描邊（依 `zLevel` 分層排序）、路線與路況著色、車輛箭頭與經 `LabelCollisionSolver` 防重疊排版後的路名/商家標籤膠囊。
   - 相較手寫 OpenGL ES 2.0/3.0，HWUI Canvas 自動避開低價車機 Mali/PowerVR 驅動的 EGL Context Loss 與字體 SDF 圖集記憶體問題，且於純 Kotlin 即可維持單影格 `< 8 ms`（可達 30–60 FPS）的高穩定性；若未來有 3D 建築需求可於 `map-renderer` 介面下平滑替換為 OpenGL/Vulkan 後端。
3. **純 Kotlin 拓撲過濾與碰撞求解（`route-filter`）**：
   - 將道路圖形拓撲（1-hop 鄰接、高架/平面 `zLevel` 隔離、交流道匝道識別、沿途商家篩選）與 2D 標籤碰撞盒求解獨立於 Android View 之外，使核心算法可達高覆蓋率純 JVM 單元測試與基準測試。

## 後果
- 正面：零 WebView、極低 RAM 佔用、純 Kotlin/Java bytecode 天生相容 `armeabi-v7a`、`arm64-v8a`、`x86`、`x86_64` 全部 ABI（無需打包肥大原生 `.so`）、易於量測與穩定維持 15–30+ FPS。
- 負面：2.5D 透視傾斜目前以動態前視偏移與速度自適應縮放呈現，完整 3D 建築立面投影保留為後續版本擴充點。
