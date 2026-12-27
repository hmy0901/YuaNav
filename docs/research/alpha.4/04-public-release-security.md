# YuaNav `v0.1.0-alpha.4` — P0 公開 GitHub 前安全與授權閘門報告

- **稽核日期**：2026-12-27
- **目標倉庫**：`hmy0901/YuaNav`（目前維持 **`PRIVATE`**）
- **閘門結論**：**`BLOCKED (HOLD PRIVATE PENDING USER DECISION)`**
  - **秘密 / 金鑰 / Token / 憑證外洩**：**`0` 筆**（全歷史、全標籤、全 Release 說明、全 10 支 APK 與工作樹均無秘密）。
  - **授權合規**：**`PASS`**（自有碼 `AGPL-3.0-only`、零 Google 專有 SDK 二進位、零 Google 私鑰、第三方依賴皆為 Apache-2.0 / MIT / BSD / EPL-1.0）。
  - **唯一待使用者拍板項目（歷史私人本機路徑）**：既有歷史提交 `c239e67`（`v0.1.0-alpha.1`）與 `5b066fc`（`v0.1.0-alpha.2`）中共有 **4 處**紀錄開發主機之 Linux 使用者家目錄路徑（`/home/<redacted>/.yuanav-signing/...` 與 `/home/<redacted>/.local/bin/gh`）。`HEAD` 已全部去敏改為 `~/.yuanav-signing/` 與 `~/.local/bin/gh`，但因規則明確禁止未經授權改寫 Git 歷史、刪舊 tag/Release 或強推，且公開後具不可逆性，故**維持 Private 並報請使用者決策**。

---

## 1. 掃描範圍與不可檢查項目（完整揭露）

| 檢查範圍 | 掃描方法 | 結果 | 備註 |
| :--- | :--- | :---: | :--- |
| **全部 Git Refs / Branches / Tags / Blobs** | `git for-each-ref` + `git rev-list --all --objects`（涵蓋 `main`、`feat/v0.1.0-alpha.2`、`feat/v0.1.0-alpha.3`、`v0.1.0-alpha.1~3`，共 227+ blobs） | **0 秘密**；**4 筆舊歷史本機路徑** | 詳見第 2 節遮罩紀錄 |
| **高熵值秘密啟發掃描（Gitleaks 規則等價）** | 全歷史正則規則（PAT / OAuth / AWS / Google API Key / Private Key PEM / Password 賦值）+ Shannon 熵掃描（長度 >= 28 且熵 >= 4.3 bits） | **0 筆命中** | 本機未預裝 `gitleaks`/`trufflehog` 二進位，改以自寫全物件掃描腳本加人工逐檔核查（已於本欄如實揭露） |
| **Commit Author / Committer / Tag Metadata** | `git log --all` 與 `git cat-file -p <tag>` | **PASS** | 全數使用 GitHub 隱私信箱 `120909239+hmy0901@users.noreply.github.com` |
| **Git LFS** | 檢查 `.gitattributes` 與工作樹 | **無 LFS 物件** | 本機未安裝 `git-lfs`，倉內無 LFS 指標檔 |
| **工作樹與未追蹤／忽略檔** | `git status --ignored` + 全工作樹掃描 | **0 秘密**；`HEAD` 零 `/home/<user>` 路徑 | `local.properties`、`dist/`、`.gradle/`、`build/` 均於 `.gitignore` 排除；簽章 keystore 位於倉外 `~/.yuanav-signing/` |
| **既有 GitHub Releases & 資產 APK** | `gh release view` 核對 `alpha.1~3` 說明文與全數 11 個遠端資產大小（與本機 `dist/` 100% 吻合），並解包掃描 **10 支 APK**（`alpha.1` debug、`alpha.2` debug-transition/release、`alpha.3` release、`alpha.4` release）之全部 `.dex`/`.xml`/`.properties` | **0 秘密 / 0 專有 APK / 0 使用者名稱字串** | 僅含公鑰憑證與正常套件碼，無私鑰／Token／`signing.properties` |
| **截圖 PNG 中繼資料** | 逐檔解析 `docs/research/alpha.3/screenshots/` 與 `alpha.4/screenshots/` PNG Chunks（`eXIf`/`tEXt`/`iTXt`/`zTXt`） | **PASS（0 筆中繼資料）** | 均來自去敏 Android 模擬器合成資料 |
| **GitHub Actions / Workflows / Artifacts / Logs** | `gh api repos/hmy0901/YuaNav/actions/runs` + `.github/` 檢查 | **PASS（0 runs, 無 workflow）** | 無歷史 CI 日誌外洩風險 |
| **GitHub Issues / PRs / Discussions / Wiki** | `gh issue list`、`gh pr list`、`gh repo view`、`git ls-remote *.wiki.git` | **PASS（0 issues, 0 PRs, 無 wiki, discussions 關閉）** | 倉庫 metadata 顯示 `licenseInfo = agpl-3.0` |
| **無法於本機自動檢查之項目** | GitHub 網頁端 Private Deploy Keys / Webhooks / Collaborators 設定頁（超出本輪唯讀檢視範圍） | **需使用者於 GitHub Settings 確認** | 公開前建議快速檢視 Collaborators 與 Deploy Keys |

---

## 2. 命中項遮罩清單（絕不貼出秘密值）

| 編號 | 類型 | 位置（遮罩） | 影響 Commit / 狀態 | 風險與處置 |
| :---: | :--- | :--- | :--- | :--- |
| F1 | 本機路徑（含 Linux 使用者名） | `docs/research/03-experiments-and-verification-log.md:16`（`/home/<redacted>/.local/bin/gh`） | `c239e67` (`alpha.1`), `5b066fc`, `f1aac99`；**`HEAD` 已去敏為 `~/.local/bin/gh`** | 非秘密／非憑證，但屬歷史私人路徑；須使用者確認是否可接受留存於舊 commit。 |
| F2 | 本機路徑（含 Linux 使用者名與 keystore 目錄名） | `docs/research/adr/ADR-006-persistent-release-signing-and-updater.md:11`（`/home/<redacted>/.yuanav-signing/`） | `5b066fc` (`alpha.2`), `f1aac99`；**`HEAD` 已去敏為 `~/.yuanav-signing/`** | 同上（keystore 本體從未進入 Git，僅路徑文字）。 |
| F3 | 本機路徑（同上） | `docs/BUILD_AND_ACCEPTANCE.md:30-31`（`/home/<redacted>/.yuanav-signing/...`） | `5b066fc` (`alpha.2`)；已於 `f1aac99` 移除 | 仍存在於 `5b066fc` 歷史物件中。 |
| F4 | 公鑰指紋（可公開） | `E6:D5:86:E1:0A:6D:...`（正式 Release 公鑰 SHA-256）、`1E:E0:DB:...`（alpha.1 開發公鑰指紋） | 多份文件 | **可安全公開**（憑證公鑰指紋，非私鑰）。 |

---

## 3. 第三方授權與專有素材合規確認

1. **自有程式碼**：維持 **`AGPL-3.0-only`**（根目錄 [LICENSE](../../../LICENSE) 與全源碼 SPDX 標頭一致）。
2. **第三方依賴（打包進入 APK）**：維持既有 Apache-2.0（Kotlin stdlib/Coroutines、AndroidX、Material 3、OkHttp），本輪未新增任何運行期第三方依賴，亦未引入 `play-services-nearby`、FFmpeg、Google Maps/Navigation SDK 或任何專有二進位檔。
3. **Open Headunit (`andreknieriem/open-headunit`, `AGPL-3.0`) 隔離界線**：
   - 未將 `open-headunit` 內含之 `Google-Android-Reference` TLS 私鑰（`res/raw/privkey`）或 `play-services-nearby` 引入 YuaNav。
   - YuaNav 僅依其公開 `contract` Intent 規格實作外部協作橋接，所有對應原始碼完整公開於本倉。
4. **研究期暫存檔案**：研究中複製之 `open-headunit` 與從模擬器唯讀擷取之 manifest 文字檔均置於倉外暫存目錄，且任何 Google 專有 APK 均已於檢視 manifest 後立即刪除，絕未進入 YuaNav 倉庫或 Release。

---

## 4. 公開前待使用者拍板操作（二選一）

因本安全閘門已確認 **0 筆秘密／金鑰／Token 外洩**，僅餘歷史 commit 中之 `/home/<redacted>` 本機路徑文字（公開後不可逆），請使用者決定：

- **選項 A（直接改公開，保留完整歷史與舊 Tag/Release）**：若可接受舊 commit `c239e67`/`5b066fc` 保留 Linux 使用者路徑文字，授權執行 `gh repo edit hmy0901/YuaNav --visibility public --accept-visibility-change-consequences`；本版 `v0.1.0-alpha.4` 內建之公開匿名更新器將**立即免 PAT 自動運作**。
- **選項 B（先清理歷史再公開）**：授權使用 `git filter-repo` 將歷史 commit 中之 `/home/<redacted>` 替換為 `~/` 並重簽 tag、強推與同步 Release（風險：舊 commit hash 與 tag 指向將變更）。
