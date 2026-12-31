# YuaNav `v0.1.0-alpha.8`｜05. 車機端原創 UI 設計、兩獨立提案與交叉評審索引（T07）

> **嚴格分工證據**：兩份獨立提案與交叉評審及 Task D3 UI 程式實作**全部由非 AGY Provider 主導完成**，未使用任何 `antigravity` 模型。

## 1. 獨立提案與評審索引

| 階段 | 角色 | 真實 Provider / Model | 文件與原型 |
| :--- | :--- | :--- | :--- |
| 提案 A | 儀表式單一平面 | `kiro` / `claude-sonnet-4.5` (`kiro_default`) | [proposal-a-kiro.md](design/proposal-a-kiro.md)<br>`proposal-a-split-night-448x720.svg`、`proposal-a-800x480-day.svg`、`proposal-a-1280x720-night.svg`、`proposal-a-standby-night.svg` |
| 提案 B | 自適應非對稱方向圖示＋大字排版 | `opencode` / `opencode/deepseek-v4.1-flash-free`（請求 `high`，代理自報 `default`） | [proposal-b-opencode.md](design/proposal-b-opencode.md)<br>`proposal-b-split-night-448x720.svg`、`proposal-b-800x480-day.svg`、`proposal-b-1280x720-night.svg`、`proposal-b-standby-night.svg`（另由 D3 增補 `proposal-b-eta-only-448x720.svg`） |
| 交叉評審 | 封存評分比對 | `copilot` / `auto` | [task-d-ui-review-copilot.md](agents/task-d-ui-review-copilot.md) |
| **實作 D3** | **車機端 UI 全面重製** | **`codex` / `gpt-6.2-sol` (`high`)** | 分支 `alpha8/headunit-ui`（非 AGY 主導實作） |

## 2. 評審決議與取捨摘要

| 評分面向（1–10） | 方案 A | 方案 B | 決策 |
| :--- | :---: | :---: | :--- |
| 首步可讀性 | 6 | **9** | 採方案 B 寬版 60/40 與窄版方向柱架構 |
| 後續資訊密度 | 7 | **9** | 採方案 B 緊湊列表＋明確 `*` 路段距離圖例 |
| 低眩光與對比度 | 5 | **9** | 採方案 B 深石板灰 `#0E1519`／暖米白 `#F1EDE3`（≥7.25:1）、日間 `#ECE9E1`／`#1E5B58`（≥6.43:1） |
| 可觸控性 | 4 | **9** | 所有互動元件強制 ≥48×48dp（修正方案 A 32px 小圓鈕） |
| 空間利用率 | 7 | **8** | 消除卡片堆疊、巨大 Logo、重複「導航中」與窄窗底部空白 |
| 多視窗／字級適配 | 5 | **7** | 支援 800×480～1920×1080＋窄分割＋100/150/200% 大字優先退讓 |
| 合規與誠實性 | 1 | **6** | **拒絕**方案 A 保留可選無障礙與「請繼續直行」推測；**清除**方案 B 舊偏好欄位殘留；**採用**方案 A 清晰文案「尚未取得轉彎資訊」 |
| 原生實作／維護 | 6 | **8** | 原生 View/XML/Canvas，零 WebView、零新增 runtime 依賴 |

> **匿名與原創聲明**：所有原型與測試路名均為「測試甲路／乙路／丙路／戊大道」等假名；未抄襲 Volvo、Google Maps 或任何品牌商標或專有介面。手機端 `mobile` UI 依規定保留 `alpha.7` 既有介面。
