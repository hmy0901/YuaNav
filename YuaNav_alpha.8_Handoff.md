# YuaNav `v0.1.0-alpha.8` 獨立自包含交接報告（Handoff Report）

> **報告日期**：2026-12-31（+08:00）
> **本版核心結論（誠實、不粉飾）**：
> - **T01 完全禁用並移除 Google Maps 無障礙服務**：**PASS（原始碼／Manifest／APK／單元測試）**；雙端發布 APK 均確認零 `AccessibilityService`、零 `BIND_ACCESSIBILITY_SERVICE`；升級遷移（schema v6→v8）單次原子清除舊偏好鍵並保留 BLE／顯示名稱／語言／主題／導航模式；**保留 YuaNav 自身 UI 之 TalkBack `contentDescription`**。
> - **T07 車機端原創 UI 全面重製（嚴格由非 AGY Provider 主導）**：**PASS（兩獨立非 AGY 提案＋非 AGY 評審＋Codex `gpt-6.2-sol` 主導實作＋Robolectric 12 項多解析度／字級／三語測試）**；手機端 `mobile` 完整保留 `alpha.7` UI；實體 S25 Ultra / Tab S9 / FYT 車機觀感待實測（`NOT TESTED`）。
> - **T02 公開 Maps 路線資料／T03 通知完整欄位與診斷**：T02 即時 `active route` 與完整「路線」選單在零無障礙條件下為 **`BLOCKED`**（僅標準公開通知 extras 為 **`PARTIAL`**）。已修復 `EXTRA_TEXT_LINES` 首步解析缺口、`bestInstructionLine`/`nextDistM` bug、ETA-only 呈現契約（顯示真實 ETA＋「尚未取得轉彎資訊」、隱藏假箭頭）並新增預設關閉、純 RAM、SAF 匯出匿名 JSON 之 `NotificationDiagnosticsStore`。
> - **T04 本機 OCR**：維持 **`RESEARCH ONLY`**（無 `MediaProjection`／`FOREGROUND_SERVICE_MEDIA_PROJECTION`，明確拒用專有 ML Kit）。
> - **T08 分割順序與路名放大**：Tab S9 左右相反 50:50 根因已定位（由全螢幕 YuaNav 發起 `LAUNCH_ADJACENT` 時系統預設放左側），提供一次性 One UI App Pair 短指引（左 Maps 60% / 右 YuaNav 40%）；獨立放大 Maps 路名維持 **`BLOCKED`**。

---

## 1. 版本、Git、簽章、模組與產物

| 項目 | 核實值 |
| :--- | :--- |
| **Repository** | `https://github.com/hmy0901/YuaNav`（`PUBLIC`，`AGPL-3.0-only`） |
| **基準 / 前一版** | `main` @ `d52e49d`（Tag `v0.1.0-alpha.7` → `788d7a8` 保持不變） |
| **目標版本 / Tag** | **`v0.1.0-alpha.8`**（`versionCode = 8`，`versionName = "0.1.0-alpha.8"`，Public Prerelease） |
| **套件與 SDK** | `com.yuanav.headunit` / `com.yuanav.mobile`（`minSdk=29`, `targetSdk=37`, `compileSdk=37`） |
| **正式簽章 V2 SHA-256** | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`（沿用 `alpha.2`–`alpha.7`） |
| **模組與依賴** | 維持既有 **14 個 Gradle 模組**（0 新增運行期依賴、0 新增測試依賴） |
| **車機端正式 APK** | `dist/v0.1.0-alpha.8/yuanav-headunit-v0.1.0-alpha.8-release.apk`（`13,612,449 B`）<br>SHA-256：`ca5e29e4e2b8d1c8f7098afad636500cb200c89f2cef446d0752b00643cdc602` |
| **手機端正式 APK** | `dist/v0.1.0-alpha.8/yuanav-mobile-v0.1.0-alpha.8-release.apk`（`12,849,254 B`）<br>SHA-256：`a813cbe8bd547b55b8939374a993a33c273f9f55efb4dd0d860ee92c80dd3997` |
| **校驗碼清單** | `dist/v0.1.0-alpha.8/SHA256SUMS.txt` |

---

## 2. `alpha.7` Tab S9 實測照片紀錄與本版任務矩陣

### 2.1 新增 `alpha.7` Tab S9 實測證據（使用者提供 3 張照片並明示）

- 分割畫面顯示：`PASS`（僅 Tab S9 分割顯示）；窗格順序：**`FAIL`**（YuaNav 在左、Maps 在右，約 50:50）。
- 通知存取：已開啟；無障礙服務：未開啟且**拒絕使用**。
- ETA：曾顯示 `13:15`；第一導航步驟：YuaNav 顯示未知（Maps 畫面有提示）；第 2/3 步：未顯示／未驗證。
- 原生 Maps「路線」選單：手動可展開看見依序步驟、路段距離與部分匝道／車道資訊（所有公開文件／測試已改匿名假名）。
- UI：使用者要求重新設計；地圖道路字體：無放大證據；其餘（BLE 改名、升級、OTA、偏航、抵達、通話、FYT）維持 `NOT TESTED`。

### 2.2 T01–T09 / Dispatch / Safety / Release 狀態矩陣

| 項目 | 狀態 | 證據與限制 |
| :---: | :---: | :--- |
| **Dispatch** | **PASS** | 真實調度全部 **6 / 6 可用 Provider**；非 AGY 主導 UI 雙提案、交叉評審與實作。 |
| **T01** | **PASS（工程） / NOT TESTED（實機升級）** | 雙端 APK 零 `AccessibilityService` / `BIND_ACCESSIBILITY_SERVICE`；v6→v8 原子遷移清除舊鍵；保留自身 UI TalkBack。 |
| **T02** | **BLOCKED（live active route） / PARTIAL（通知）** | 詳 [01-public-route-data.md](docs/research/alpha.8/01-public-route-data.md)；公開 API／分享／SDK／Routes API／路線選單皆無法讀取原版 Maps 執行中路線。 |
| **T03** | **PARTIAL（工程修復完成） / NOT TESTED（新版 Maps 實車）** | 詳 [02-notification-field-investigation.md](docs/research/alpha.8/02-notification-field-investigation.md)；已修 `EXTRA_TEXT_LINES` 與 ETA-only 契約並提供 SAF 匿名診斷。 |
| **T04** | **RESEARCH ONLY** | 詳 [03-local-ocr-and-consent.md](docs/research/alpha.8/03-local-ocr-and-consent.md)；無 `MediaProjection`、拒用 ML Kit。 |
| **T05** | **PARTIAL（單元＋Robolectric PASS） / NOT TESTED（實車）** | 修復 `firstTurnUnavailable`/`firstStepIsTextOnly`、P2-3 `retiredRevisions` 有界 LRU+TTL、P2-4 `reroutingActive` 同簽章恢復、舊 `ARRIVED` 劫持新行程 bug。 |
| **T06** | **PARTIAL（狀態機＋單元 PASS） / NOT TESTED（實車）** | 保留嚴格抵達判定、返回隔離、P2-1 無壁鐘預檢、P2-2 重連掃描不寫 live、P2-7 同毫秒 tie-break、P2-8 overlay 執行當下重算。 |
| **T07** | **PASS（Robolectric 12 項） / NOT TESTED（實機）** | 詳 [05-headunit-ui-design.md](docs/research/alpha.8/05-headunit-ui-design.md)；方案 B 為主體＋方案 A 未知文案、60/40 寬版與窄窗直式、≥48dp 觸控、日夜對比 ≥4.77:1–15.76:1。 |
| **T08** | **BLOCKED（程式化控序／比例／獨立路名） / PARTIAL（App Pair 指引）** | 詳 [06-split-and-readability.md](docs/research/alpha.8/06-split-and-readability.md)。 |
| **T09** | **PASS（回歸測試 99/99） / NOT TESTED（實機混版／OTA）** | 保留 BLE Wire v2、名稱同步、匿名更新器與 `mobile` `alpha.7` UI；`User-Agent` 對齊 `0.1.0-alpha.8`。 |
| **Safety** | **PASS** | 雙 APK 憑證 V2 指紋一致、ZIP 條目 `bad=[]`、`PRIVATE_STREET_HITS=0`、零真實秘密。 |
| **Release** | **PASS（已公開發布＋匿名核驗）** | `31ed22f` / `v0.1.0-alpha.8` → `https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.8`（`env -i curl` 3/3 資產 `HTTP 200`、`BYTE_IDENTICAL=YES`、`sha256sum -c` PASS）。 |

---

## 3. 真實跨 Provider 多智能體調度表（6 / 6 Provider 真實參與）

| 階段 | 任務 | Provider / Model（Effort） | 分支 / Commit / 產出 | 備註 |
| :--- | :--- | :--- | :--- | :--- |
| Wave 1 | Task A（T02 公開路線＋T08） | `antigravity` / `gemini-4-neon` (`xhigh`) | 唯讀 → [task-a-public-route-data-neon.md](docs/research/alpha.8/agents/task-a-public-route-data-neon.md) | 確認 Tab S9 左右相反根因 |
| Wave 1 | Task B（T03/T01/P2 規格） | `codex` / `gpt-6.2-sol` (`xhigh`) | 唯讀 → [task-b-notifications-and-core-codex.md](docs/research/alpha.8/agents/task-b-notifications-and-core-codex.md) | 抓出 `EXTRA_TEXT_LINES` 與 ETA 被藏缺口 |
| Wave 1 | Task C（T04 OCR/授權稽核） | `mistral-vibe` / `mistral-5-0-nano` (`high`) | 唯讀 → [task-c-ocr-consent-license-mistral.md](docs/research/alpha.8/agents/task-c-ocr-consent-license-mistral.md) | 排除專有 ML Kit、列 14 升版點 |
| Wave 1 | **Task D1（非 AGY UI 提案 A）** | `kiro` / `claude-sonnet-4.5` (`kiro_default`) | 獨立 → [proposal-a-kiro.md](docs/research/alpha.8/design/proposal-a-kiro.md)＋4 SVG | 儀表式單一平面（評審剔除其保留無障礙假設） |
| Wave 1 | **Task D2（非 AGY UI 提案 B）** | `opencode` / `opencode/deepseek-v4.1-flash-free`（請求 `high`，代理自報 `default`） | 獨立 → [proposal-b-opencode.md](docs/research/alpha.8/design/proposal-b-opencode.md)＋4 SVG | **獲選為主體方案** |
| Review | Task D-Review（封存比對 A/B） | `copilot` / `auto` | 唯讀 → [task-d-ui-review-copilot.md](docs/research/alpha.8/agents/task-d-ui-review-copilot.md) | 量化評分決議 B 為主體＋A 未知文案 |
| Wave 2 | Core & No-A11y 實作 | `copilot` / `auto` | `alpha8/core-no-a11y` (`a420cc9`, 17 檔) | 隔離 worktree（無 SDK，由主控跑 Gradle） |
| Wave 2 | **Headunit UI 主導實作（非 AGY）** | **`codex` / `gpt-6.2-sol` (`high`)** | `alpha8/headunit-ui` (`dab5337`, 19 檔＋`proposal-b-eta-only-448x720.svg`) | AAPT2 通過、零 Maps 無障礙、保留 61 既有 ID |
| Review | Core 審查 `a420cc9` | `opencode` / `opencode/deepseek-v4.1-flash-free` (`high`) | 唯讀 → [task-core-review-opencode.md](docs/research/alpha.8/agents/task-core-review-opencode.md) | 抓出 3 真實 P1 + 10 P2（主控已逐項修復） |
| Review | UI 審查 `dab5337` | `kiro` / `claude-sonnet-4.5` (`kiro_default`) | 唯讀 → [task-ui-review-kiro.md](docs/research/alpha.8/agents/task-ui-review-kiro.md) | *註：主控直接驗證其誤 grep `main`（`d52e49d`），`dab5337` 實為 0 無障礙殘留* |
| 整合 | 合併、修 P1/P2/測試、簽章發布 | `antigravity` / `gemini-helium` (`high`) | `main` | 零衝突合併、修 3 測試＋sessionGeneration 劫持 bug、99/99 PASS |

---

## 4. `alpha7/maps-ui` 殘留 worktree 安全處置

- 已比對 3 個修改檔與 `main` SHA-256 **100% 相同**、無未追蹤／staged 檔案。
- 已備份原始 patch 至非公開 scratch（SHA-256：`f1c2d86c54005ca66a0121d46e78b6cdee30a8daae306474a4cd9071b64defe4`），並乾淨歸檔移除 `alpha7/maps-ui`（未使用 `--force`）。
- 本輪兩個已合併的 worktree（`alpha8/core-no-a11y`、`alpha8/headunit-ui`）亦將於發布後安全歸檔。

---

## 5. 匿名通知診斷匯出步驟（供後續定位 Tab S9 首步缺口）

1. **安全停車**後，於 YuaNav 車機端開啟「設定 → 通知診斷」。
2. 確認「通知存取」已開啟（**完全不需要無障礙**）；手動按「開始診斷（最長 5 分鐘）」。
3. 啟動 Google Maps 測試導航，保持數秒後停車按「停止」，再按「匯出匿名診斷 JSON」（透過系統檔案選擇器存為 `yuanav-notification-diagnostics.json`）。
4. 匯出內容不含任何真實路名、座標、原始通知文字、精確 ETA 時間或距離值；確認後可提供該 JSON 給下一輪開發定位缺口，完成後按「一鍵清除」。

---

## 6. 使用者實機驗收表（空白待填，絕不預先勾選）

| ID | 測項 | 結果 |
| :---: | :--- | :---: |
| **V01** | S25 Ultra / Tab S9 `alpha.7 → alpha.8` 原地更新；配對、名稱、設定保留 | `[ ]` |
| **V02** | 無障礙未開啟／不存在，通知存取開啟，App 不要求無障礙且完成導航啟動 | `[ ]` |
| **V03** | 分享自動送達，不需 AA/OHU；連續 10 次去重／ACK | `[ ]` |
| **V04** | 左 Maps／右 YuaNav（One UI App Pair 一次性設定），後續自動執行與比例 | `[ ]` |
| **V05** | Maps 首步已有指示時，YuaNav 是否取得真實方向／路名／距離；unknown 時匯出診斷 | `[ ]` |
| **V06** | 第一、二、三步是否可靠、路段距離與剩餘距離不混、Auto/1/2/3 適應 | `[ ]` |
| **V07** | ETA／目前道路真實，無捏造；「尚未取得轉彎資訊」顯示清楚 | `[ ]` |
| **V08** | 偏航及新目的地清除舊步驟，GPS／BLE／網路失效不誤判 | `[ ]` |
| **V09** | 真實抵達返回（全屏／右窗格／通知分開），下一筆正常 | `[ ]` |
| **V10** | 新 UI 美觀、第一轉彎夠大，日夜 100/150/200%、手機橫直、Tab S9 窄分割無裁切 | `[ ]` |
| **V11** | 雙端改名同步、免重配、離線重連、同名不串、系統名不變 | `[ ]` |
| **V12** | 熄屏／手機飛航、HFP/A2DP、懸浮卡真實更新與清除、冷啟動 | `[ ]` |
| **V13** | 免 PAT OTA 檢查下載安裝（區分匿名 API 下載與 App 內 OTA） | `[ ]` |
| **HU01** | FYT Android 10 BLE/MCU、冷啟動及音訊共存 | `[ ]` |
| **HU02** | FYT Maps 分割／左右／可讀性及新版 Maps 實際支援情況 | `[ ]` |
| **HU03** | FYT 真實路線、偏航、抵達、下一筆、30 分鐘 FPS／CPU／RAM | `[ ]` |
