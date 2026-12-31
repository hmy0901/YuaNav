# YuaNav `v0.1.0-alpha.8`｜06. 分割畫面順序、比例與地圖可讀性（T08）

> 彙整自：[task-a-public-route-data-neon.md](agents/task-a-public-route-data-neon.md) §7 與既有 `alpha.6`/`alpha.7` 實證。

## 1. Tab S9（Android 17 / One UI）左右相反 50:50 根因

- `alpha.7` 使用者實拍確認分割畫面顯示 `PASS`，但順序為 **YuaNav 在左、Maps 在右（約 50:50）**，與期望（左 Maps 60% / 右 YuaNav 40%）相反。
- **技術根因**：當全螢幕 YuaNav 主動以 `Intent.FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_LAUNCH_ADJACENT | FLAG_ACTIVITY_CLEAR_TOP` 啟動 Google Maps 時，Android 12L–17 / One UI 預設將發起者置於左側（主分割區）、目標置於右側（次分割區）且為 50:50。
- **公開 API 限制（`BLOCKED`）**：`FLAG_ACTIVITY_LAUNCH_ADJACENT` 不含左右或比例參數；`setLaunchBounds()` 在標準分割模式被忽略；`ActivityEmbedding` 需目標 App 授權（Maps 未開放）；One UI 無公開程式化建立 App Pair API。

## 2. 合規緩解：一次性 One UI App Pair 短指引

- 在停車安全前提下，使用者可在 Tab S9 手動對調為「**左 Google Maps（約 60%）／右 YuaNav（約 40%）**」並儲存為 One UI **App Pair** 捷徑。
- 後續雙開後再收到新目的地時，YuaNav 以 `NEW_TASK | LAUNCH_ADJACENT | CLEAR_TOP`（不含 `MULTIPLE_TASK`）重用左側既有 Maps Task，避免重複視窗（待實機 E4 複驗）。
- UI 不提供假比例 slider、不呈現假 Maps 畫布、不模擬系統點擊或使用無障礙手勢。

## 3. 獨立放大原版 Google Maps 道路名稱字體

- 截至 `2026-12-31` 再次查核 Google Maps Help 與 Intents 官方文件，**無任何新公開 API 或獨立設定**；維持 **`BLOCKED`**。
- 區分概念：Maps 獨立路名字級（無 API）≠ 全系統顯示縮放（影響所有 App 且縮小地圖視野，YuaNav 絕不自動修改）≠ YuaNav 右側原生 100/150/200% 大字面板（已實作）。
- 同路線像素字高實拍對照待 Tab S9／FYT 車機實測（`NOT TESTED`）。
