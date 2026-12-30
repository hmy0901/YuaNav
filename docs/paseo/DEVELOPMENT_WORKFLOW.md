# YuaNav — Paseo 多智能體協作、隔離與整合規範（Development Workflow）

> **適用範圍**：所有由 YuaNav 主控智能體（`antigravity/gemini-helium`）調度之研究、開發、測試、審查與文件子任務。
> **生效狀態**：**已於 2026-12-31 隨 `v0.1.0-alpha.7` 正式生效**（同步納入新增 `kiro` CLI Provider 與多 Provider 平行配額策略）。
> **平行上限（2026-12-31 補充規範）**：一般平行階段 **3～5 個**子智能體；重大技術研究階段視主機資源允許最多 **6 個**；**Gradle 建置與 Android 模擬器受本機 RAM（~2.2 GiB 可用）限制，維持單一序列執行**。優先分散至不同 Provider（含 `kiro`、`opencode`、`copilot`、`mistral-vibe`、`codex`、`antigravity`），免費／低成本模型承擔可勝任工作，避免過度集中消耗 Antigravity 與 Codex。

---

## 1. 核心治理原則

1. **單一主控權**：主控統一負責需求拆分、技術決策、檔案所有權分配、分支整合、最終品質驗收與版本發布；子智能體僅執行明確指派範圍內的工作。
2. **禁止並行寫入同檔**：任何時刻**不允許多個智能體同時修改同一個檔案**。派工前主控必須明列每個子任務「允許寫入的模組／檔案清單」與「禁觸區」。
3. **跨模型獨立研究**：針對複雜或平台受限的技術問題（如自動分割畫面、Maps 轉彎來源、Android 10 車機相容、藍牙名稱熱更新），由**不同 Provider／模型獨立研究**（互相不看彼此初稿，避免先入為主），再由主控交叉比對證據；遇重大技術瓶頸或結論衝突時，交由 `codex/gpt-6.3-astra`（`xhigh`）仲裁。
4. **嚴格證據標準**：所有技術結論必須附有**原始碼路徑與行號、官方文件 URL 與檢閱日期，或實際執行輸出／日誌**。禁止憑記憶猜測 Android API 行為或上游開源專案契約。
5. **真實性紅線**：不得將模擬器、Robolectric、合成測試資料（`test-fixtures`）或 UI 原型冒充實體道路導航成果或實車效能。
6. **合規與安全紅線**：
   - 優先免 Root、免 ADB、免 Shizuku、免付費 API；
   - 保留正式 APK 簽章（`E6:D5:86:...`）、永久 BLE 配對（Wire v2）與匿名 OTA 更新機制；
   - 不得擅自修改授權（`AGPL-3.0-only`）、Repository 公開狀態、`applicationId` 或簽章；
   - 不得擅自執行 `git push`、打 Tag、升版號或發布 APK（須使用者明確授權）；
   - 不得修改或刪除歷史對話資料庫。

---

## 2. 平行隔離機制（Git Worktree）

### 2.1 何時必須使用獨立 Worktree

- **純唯讀研究／審查／盤點任務**：可使用 `plan`（或只讀指示）於既有 `/data/Antigravity/YuaNav` 工作區執行，避免不必要的磁碟複製。
- **任何需要修改檔案的平行開發任務**：**必須**透過 Paseo 建立獨立 Git worktree：

```json
{
  "isolation": "worktree",
  "mode": "branch-off",
  "projectId": "prj_0ffc3a8777493fd5",
  "branchName": "feat/a7-<short-task-slug>",
  "baseBranch": "refs/heads/main"
}
```

- 單一任務分支命名：`feat/<release>-<module-or-topic>` 或 `fix/<release>-<topic>`。
- 絕不直接派多個寫入型子智能體進入主工作目錄 `/data/Antigravity/YuaNav`（`main`）。
- 絕不覆蓋或刪除既有歷史分支 `feat/v0.1.0-alpha.2`、`feat/v0.1.0-alpha.3`。

### 2.2 派工與訂閱生命週期

1. 主控呼叫 `create_agent`（預設 `detached: false`, `subscribe: true`），將子智能體綁定至對應 worktree `workspaceId`，於 `initialPrompt` 明示：
   - 任務目標與完成定義（Definition of Done）
   - 允許寫入的檔案／模組與禁觸區
   - 必須回傳的證據（diff 摘要、測試指令與結果、風險／未測項）
   - 「全程繁體中文；不得升版、提交 push 或發布」
2. 派工後確認 `get_agent_status` → `snapshot.labels["paseo.parent-agent-id"]` 與主控 ID 一致。
3. **禁止輪詢迴圈**：結束該輪等待系統自動推送子智能體完成／需輸入／錯誤通知。
4. 收到回覆後，主控親自查閱關鍵 diff，**不盲信子智能體自評**。

---

## 3. 模型按難度分級調度策略

> 不要求每次啟用全部模型；依難度、能力與額度節制調度。實際可用 ID 詳見 [AGENT_CAPABILITIES.md](AGENT_CAPABILITIES.md)。

| 任務類型 | 優先調度模型 | 建議權限模式 | 說明 |
| :--- | :--- | :--- | :--- |
| 需求拆解、整合、最終驗收 | `antigravity/gemini-helium` (`high`/`xhigh`) | 主控會話 | 統一決策與對使用者回報 |
| 核心架構攻關／難解 Bug | `antigravity/gemini-4-neon` (`xhigh`) | worktree 內 `accept-edits` / `auto` | 複雜狀態機、多視窗與 BLE 生命週期 |
| 獨立技術研究／Code Review | `codex/gpt-6.2-sol` (`xhigh`) | 唯讀或 `auto-review` | 與 Gemini 主線交叉驗證、抓邊界漏洞 |
| 重大技術瓶頸／方案分歧仲裁 | `codex/gpt-6.3-astra` (`xhigh`) | 唯讀 | 雙方案衝突或卡關超過兩輪時啟動 |
| 一般明確規格功能開發 | `copilot/auto` 或 `antigravity/gemini-4-carbon` / `gemini-4-hydrogen` | worktree 內適度授權 | 獨立模組／UI／設定頁實作 |
| 輔助研究、補單元測試、小工具 | `opencode/opencode/deepseek-v4.1-flash-free`、`opencode/nvidia/qwen/qwen4-35b-a3b` | `plan`（研究）或 worktree `build`（實作） | 節省主力額度，適合平行掃描與測試補充 |
| 簡單腳本、排版、文件整理 | `mistral-vibe/mistral-5-0-nano` (`high`) | `accept-edits` / `smart-approve` | 低風險重複性文件／腳本工作 |
| 高風險變更之第二意見審查 | `antigravity/claude-opus-5-5` 或 `claude-sonnet-5-5`（`high`） | 唯讀（`plan`） | 須先確認額度可用；獨立 `claude` provider 不可用 |

---

## 4. 整合、審查與驗收閘門

1. **獨立分支驗證**：子智能體於自己 worktree 完成後，須執行對應模組測試（例如 `./gradlew :transport-ble:test --no-daemon`），回報真實輸出。
2. **主控整合順序**：由底層共用模組往 App 層整合（`core-protocol` → `transport-ble`/`link-resolver` → `navigation-core`/`backend-adapter` → `ui-core`/`updater` → `headunit`/`mobile`）。
3. **交叉審查**：高風險異動（加密配對、權限／BAL、無障礙／通知隱私、更新器驗證、簽章建置）整合前須經不同模型獨立審查至少一次。
4. **全量回歸閘門**（每次整合到主分支後、提請發布前）：
   - `./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease --no-daemon`
   - 若要產出測試／正式 APK，確認 **0 非預期依賴新增**、**正式憑證指紋一致**、**`versionCode` 與版本號僅在使用者授權發布時更新**。
5. **結果誠實標記**：所有驗收表必須明確區分：
   - **`PASS`**：已於標明層級完成驗證並附證據；
   - **`PARTIAL`**：僅部分層級或受平台限制部分達成；
   - **`BLOCKED`**：受作業系統／授權／第三方未開放 API 明確阻擋；
   - **`NOT TESTED`**：尚未於對應實體硬體或真實道路驗證。
6. **Worktree 清理**：確認分支已安全整合且無未保存變更後，才可歸檔對應 Paseo workspace；若存在未提交變更或警告，先回報使用者，不擅自 `--force` 清除。

---

## 5. 上下文與額度控管規範

1. **長篇內容落檔、對話精簡**：詳細研究、比較矩陣、決策理由與實作索引一律寫入 Markdown（`docs/research/<version>/`、`docs/research/adr/`、`docs/paseo/`），對話僅回報摘要、結論與檔案連結。
2. **精準附帶上下文**：派工 prompt 只提供任務所需之模組路徑與關鍵 ADR／報告連結，不全文貼上整個 repo。
3. **失敗與額度熔斷**：單一模型連續兩次無實質進展、回報 quota 不足或超時錯誤時，停止重試並記錄至進度檔，改評估降級／換模型或向使用者回報。
4. **狀態檢查點**：每完成一個里程碑更新 `PROGRESS.md` 與 `BACKLOG.md`，確保上下文壓縮或更換主控會話時可無損接續。
