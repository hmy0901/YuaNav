# YuaNav — Paseo 多智能體調度能力盤點（Agent Capabilities）

> **盤點時間**：2026-12-31（+08:00）
> **盤點方式**：實際呼叫 Paseo MCP 工具（`list_hosts`、`list_providers`、`list_profiles`、`list_models`、`inspect_provider`、`list_workspaces`、`list_agents`）與 `paseo --version` / `paseo project ls` 核實。
> **誠實聲明**：本輪初始化依停止條件**未實際啟動任何新子智能體**，故各模型之**當下即時剩餘額度／限流狀態標記為「未實測（host 未提供 usage report）」**，僅記錄可用性、支援模型、思考等級、權限模式及 Paseo 既有歷史調度佐證。

---

## 1. Host 與調度基礎環境

| 項目 | 實測結果 |
| :--- | :--- |
| **呼叫端 Daemon（`self`）** | `srv_umui8YanRCgA`（`mikeyuan-debian-server`） |
| **遠端已註冊 Hosts** | `0`（僅本機 daemon） |
| **Paseo CLI** | `~/.local/lib/node/bin/paseo`（版本 `0.23.0`） |
| **預配置 Agent Profiles** | `0`（`list_profiles` 回傳空陣列 `[]`；調度時須直接從 `list_models` 與 `inspect_provider` 組合 `provider/model` 與 `settings`） |
| **YuaNav Project ID** | `prj_0ffc3a8777493fd5`（`/data/Antigravity/YuaNav`，`git`） |
| **主要 MCP 調度原語** | `create_workspace`、`create_agent`、`send_agent_prompt`、`subscribe_agent`、`unsubscribe_agent`、`get_agent_status`、`get_agent_activity`、`update_agent`、`archive_agent`、`kill_agent` |
| **平行隔離機制** | `create_workspace(isolation="worktree", mode="branch-off", branchName=..., baseBranch=...)`（已在同主機之 `YuaCallRecorder` 專案實際運作驗證，見 `list_workspaces`） |

---

## 2. 全部 Provider 可用性總表（10 個，2026-12-31 `alpha.7` 啟動重盤點）

| Provider ID | 名稱 | 啟用 | 實測狀態 | 備註 |
| :--- | :--- | :---: | :---: | :--- |
| **`antigravity`** | Antigravity | `true` | **`available`** | 8 個模型；**同時提供 Gemini 系列與 `claude-opus-5-5` / `claude-sonnet-5-5`** |
| **`codex`** | Codex | `true` | **`available`** | 9 個模型（含 `gpt-6.2-sol`、`gpt-6.3-astra` 等） |
| **`copilot`** | Copilot | `true` | **`available`** | 1 個路由模型（`auto`）；支援 `auto_accept` feature |
| **`opencode`** | OpenCode | `true` | **`available`** | 25 個模型（含 `nvidia/qwen/qwen4-35b-a3b`、`opencode/deepseek-v4.1-flash-free` 等）；支援 `auto_accept` feature |
| **`mistral-vibe`** | Mistral Vibe | `true` | **`available`** | 1 個模型（`mistral-5-0-nano`） |
| **`kiro`** | **Kiro CLI（新增）** | `true` | **`available`** | 8 個模型（`auto` 預設、`claude-sonnet-4.5`、`claude-haiku-4.5`、`deepseek-3.2`、`minimax-m2.5`、`minimax-m2.1`、`glm-5`、`qwen3-coder-next`）；modes：`kiro_default`、`kiro_planner`、`kiro_guide`；feature：`auto_accept`；無 `thinkingOptions` |
| **`claude`** | Claude（獨立） | `true` | **`unavailable`** | 呼叫 `list_models("claude")` 實測回報：`Provider 'claude' is not available`（**無法獨立調度**） |
| `pi` | Pi | `true` | `unavailable` | 未啟用／不可用 |
| `omp` | Oh My Pi | `false` | `unavailable` | 停用 |
| `muse` | Muse Code | `true` | `unavailable` | Plugin provider 目前不可用 |

> **註**：`alpha.7` 開發期間將實際調度不同 Provider（包含 `kiro`、`codex`、`opencode`、`copilot`、`mistral-vibe`、`antigravity`），避免過度集中消耗單一 Provider 額度。各 Provider 實際剩餘額度仍無法由 host usage report 讀取，統一記錄為 `unknown`。

> **關鍵差異提醒（Claude 模型調度路徑）**：
> - 獨立的 `claude` provider 目前**不可用（`unavailable`）**。
> - 但 **`antigravity` provider 內實際列出 `antigravity/claude-opus-5-5` 與 `antigravity/claude-sonnet-5-5`**（思考等級：`low`、`medium`、`high`，預設 `medium`）。實際可用性與額度須於獲得開發／審查指令後實測確認，不可預先假定有額度或與獨立 Claude provider 等同。

---

## 3. 候選分工模型核實對照表

| 預定角色 | 候選名稱 | 實際可調度 `provider/model` | 可用 `thinkingOptions` | 預設等級 | 狀態與備註 |
| :--- | :--- | :--- | :--- | :---: | :--- |
| **主控／需求／整合** | Antigravity Gemini Helium High | `antigravity/gemini-helium` | `low`, `medium`, `high`, `xhigh` | `high` | **可用**（當前主控會話正以此模型執行） |
| **核心技術攻關** | Antigravity Gemini Neon Extra High | `antigravity/gemini-4-neon` | `low`, `medium`, `high`, `xhigh` | `high` | **可用**（`antigravity` 預設模型；須顯式傳 `thinkingOptionId: "xhigh"` 才會用 Extra High） |
| **輔助任務** | Antigravity Gemini Carbon | `antigravity/gemini-4-carbon` | `low`, `medium`, `high` | `high` | **可用**（注意：**不支援 `xhigh`**） |
| **輔助任務** | Antigravity Gemini Hydrogen | `antigravity/gemini-4-hydrogen` | `low`, `medium`, `high`, `xhigh` | `high` | **可用** |
| **獨立研究／審查** | Codex GPT-6.2-Sol Extra High | `codex/gpt-6.2-sol` | `low`, `medium`, `high`, `xhigh`, `max`, `ultra` | `high` | **可用**（須顯式傳 `thinkingOptionId: "xhigh"`；同主機歷史紀錄已驗證可調度） |
| **重大瓶頸／爭議仲裁** | Codex GPT-6.3-Astra Extra High | `codex/gpt-6.3-astra` | `low`, `medium`, `high`, `xhigh`, `max`, `ultra`, `persistent` | `high` | **可用**（須顯式傳 `thinkingOptionId: "xhigh"`；支援 `persistent` 長任務模式） |
| **一般功能開發** | Copilot Auto | `copilot/auto` | 無（由 Copilot 自動選模型） | — | **可用**（同主機歷史紀錄已驗證可調度） |
| **輔助研究／開發／測試** | OpenCode Qwen4 35B-A3B | `opencode/nvidia/qwen/qwen4-35b-a3b` | `default`, `none`, `thinking` | `default` | **可用**（context `1,048,576` tokens，支援工具呼叫與附件） |
| **輔助研究／開發／測試** | OpenCode DeepSeek V4.1 Flash 1214 Free | `opencode/opencode/deepseek-v4.1-flash-free` | `default`, `low`, `high`, `max` | `default` | **可用**（context `200,000` tokens，支援工具呼叫與附件） |
| **簡單腳本／文件處理** | Mistral Vibe Mistral 5 Nano | `mistral-vibe/mistral-5-0-nano` | `low`, `high`, `max` | `high` | **可用**（注意：**無 `medium`／`xhigh`**） |
| **視需要獨立審查** | Claude Opus 5.5 | `antigravity/claude-opus-5-5` | `low`, `medium`, `high` | `medium` | **僅經 `antigravity` 列出**；獨立 `claude` provider 不可用；額度待實測 |
| **視需要獨立審查** | Claude Sonnet 5.5 | `antigravity/claude-sonnet-5-5` | `low`, `medium`, `high` | `medium` | **僅經 `antigravity` 列出**；獨立 `claude` provider 不可用；額度待實測 |

### 3.1 其他已偵測之備選模型（按需選用）

- **Antigravity**：`gemini-pro-orchestrator-neon`、`gemini-pro-orchestrator`（皆無 `thinkingOptions`）
- **Codex**：`gpt-6.2-astra`、`gpt-6.1-terra`（擅長視覺理解／電腦操作）、`gpt-6.1-sol`、`gpt-6-astra`、`gpt-6-sol`（Codex 預設）、`gpt-6-luna`、`gpt-5.6-luna`
- **OpenCode（共 25 項，列代表免費／大視窗模型）**：`opencode/muse-ember-1.1-free`（1M）、`opencode/hy4-flash-free`（1M）、`opencode/nemotron-3.5-super-vl-free`（1M）、`opencode/nemotron-3.5-lightning-free`（262k）、`opencode/mimo-v2.6-flash-free`（200k）、`opencode/flint-v1.1-free`（262k）、`opencode/iceman-free`（262k）、`opencode/big-pickle`（200k）、`nvidia/moonshotai/kimi-k3.1-pro`（1M）、`nvidia/z-ai/glm-5.3-flash`（1M）、`nvidia/nvidia/nemotron-3-ultra-550b-a55b`（1M）等。

---

## 4. 各可用 Provider 權限模式（Modes）與 Features

| Provider | 可用 `modeId`（與權限層級） | Features |
| :--- | :--- | :--- |
| **`antigravity`** | `default` (safe)、`accept-edits` (moderate)、`auto` (dangerous, non-unattended)、`plan` (safe)、`full-access` (dangerous, unattended) | 無 |
| **`codex`** | `auto` (moderate, Default Permissions)、`auto-review` (moderate)、`full-access` (dangerous, unattended) | 無 |
| **`copilot`** | `https://agentclientprotocol.com/protocol/session-modes#agent` (moderate)、`https://agentclientprotocol.com/protocol/session-modes#plan` (planning)、`allow-all` (dangerous, unattended) | `auto_accept` (toggle, default `false`) |
| **`opencode`** | `build` (moderate)、`plan` (planning, read-only) | `auto_accept` (toggle, default `false`) |
| **`mistral-vibe`** | `ask` (safe)、`accept-edits` (moderate)、`smart-approve` (moderate)、`auto-approve` (dangerous, unattended) | 無 |

> **註**：`create_agent` 若需透過 `settings.features` 設定開關，僅可傳入 `inspect_provider` 實際回傳之 feature ID；上表即為實測回傳結果。

---

## 5. 歷史跨 Provider 調度實證與限制

- **同主機既有調度佐證（唯讀查詢 `list_agents`）**：本機 Paseo daemon 先前於 `YuaCallRecorder` 等專案中曾實際執行並完成 `antigravity/gemini-4-neon`、`codex/gpt-6.2-sol`、`codex/gpt-6.3-astra`、`copilot/auto`、`opencode/opencode/deepseek-v4.1-flash-free`、`opencode/nvidia/qwen/qwen4-35b-a3b` 任務，並使用 `worktree` 隔離平行分支。
- **未驗證／限制項（誠實標記）**：
  1. 獨立 `claude` provider **不可用**；若需使用 Claude 5.5，須先於 `antigravity` 管道試跑小任務確認額度與權限。
  2. 本機 daemon 未啟用 usage reporting，無法於事前讀取各 Provider 剩餘配額。
  3. 預設不啟用所有模型；僅依任務難度與風險按需啟動。
  4. `copilot` 與 `opencode` 未提供 `full-access` 之外的自動核准預設，於自動化子任務須視隔離風險決定是否使用 `auto_accept`（僅限獨立 worktree 與非破壞性任務）。
  5. 若未來某 Provider 觸發額度耗盡或不可用，主控須**如實回報**並改派其他已驗證可用模型，**絕不模擬或捏造其他智能體執行結果**。
