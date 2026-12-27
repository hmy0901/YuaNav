# P0/Section 10：公開前安全、授權與匿名更新閘門重新稽核（`v0.1.0-alpha.5`）

> **稽核日期**：2026-12-28
> **對應基準與目標**：`hmy0901/YuaNav`（`main` 基準 `44c3ea4ba12d8ee962921ae50182ce06d8b1d3be`，目標發布 `v0.1.0-alpha.5` Prerelease）
> **核心原則**：不把既有開發提示詞或口頭同意解讀為「接受舊歷史家目錄路徑公開、改寫歷史或散布第三方私鑰」的額外授權；未獲明確 A/B 決策前嚴守 **`PRIVATE`**，絕不自行 `force-push`、改寫舊 commit、重簽舊 tag 或刪除既有 Release。

---

## 1. 倉庫現況與 GitHub 元資料查核（2026-12-28 實測）

| 檢查項 | 查核結果 | 備註 |
| :--- | :--- | :--- |
| 倉庫可見性 (`visibility` / `isPrivate`) | **`PRIVATE` (`isPrivate: true`)** | 與 `alpha.4` 結束狀態一致，尚未公開 |
| 預設分支 | `main` | 保護與歷史完整保留 |
| 倉庫授權 (`licenseInfo`) | **`GNU AGPLv3` (`agpl-3.0`)** | 與根目錄 `LICENSE`（`AGPL-3.0-only`）一致 |
| Collaborators | 僅 `hmy0901`（擁有者本人） | 無未知外部協作者 |
| Deploy Keys / Webhooks | `0` / `0` | 無殘留金鑰或外部 Hook |
| GitHub Actions Runs / Artifacts / Logs | `0` | 無 CI 公開日誌或殘留產物 |
| Issues / Pull Requests | `0` | 無未去敏討論串 |
| Wiki | 啟用但無內容頁面 | 無敏感紀錄 |
| Git LFS | 未使用（`no-git-lfs`） | 無隱藏大型二進位檔 |
| 既有 Releases | `v0.1.0-alpha.1`、`alpha.2`、`alpha.3`、`alpha.4`（皆 Prerelease） | 全數完整保留不刪改 |
| 實測匿名存取 (`curl https://api.github.com/repos/hmy0901/YuaNav/releases`) | **`HTTP 404`** | 因倉庫目前維持 `PRIVATE`，匿名更新尚不可於真實線上端點成功拉取（誠實標記 `T18: PARTIAL (HOLD PRIVATE)`） |

---

## 2. 全量安全與授權掃描結果（含本輪新增變更與全部 12 支 APK）

### 2.1 掃描範圍與規則
- **工作樹全檔（204 個非建置檔）**：含本輪全部新增／修改之 Kotlin 原始碼、XML 版面、字串資源、Gradle 腳本、`docs/research/alpha.5/*` 與文件。
- **Git 完整歷史物件（全 refs/branches/tags 共 258 個文字 blob）**。
- **全部 12 支已建置 APK（`dist/v0.1.0-alpha.1` 至 `dist/v0.1.0-alpha.5`，含最新正式簽章 `alpha.5` 雙端 APK）**。
- **掃描特徵**：GitHub Token（`ghp_`/`gho_`/`ghu_`/`ghs_`/`ghr_`/`github_pat_<20+ chars>`）、PEM 私鑰（`-----BEGIN * PRIVATE KEY-----`）、Google Reference 憑證／私鑰（`res/raw/privkey`、`Google-Android-Reference`）、硬編碼 keystore 密碼、AWS 金鑰、Linux/macOS 本機使用者家目錄路徑、專有二進位（`play-services-nearby`、FFmpeg `libav*`、Google Navigation SDK AAR）與 PNG 中繼資料區塊（`tEXt`/`iTXt`/`zTXt`/`eXIf`）。

### 2.2 掃描結論總表

| 掃描目標 | 數量 | 秘密 / Token / 私鑰 | Google 參考私鑰 / 專有二進位 | 本機家目錄路徑 | 判定 |
| :--- | :---: | :---: | :---: | :---: | :---: |
| `alpha.5` 工作樹 (`HEAD` 候選) | 204 檔 | **0 筆**（`build.gradle.kts` 僅動態讀取倉外 `releaseSigningProps`，字串檔僅有 UI 提示占位字 `github_pat_...`） | **0 筆**（純 Kotlin IPC 契約，未引入 `open-headunit` 源碼或 `res/raw/privkey`） | **0 筆** | **PASS** |
| 全部發布 APK (`alpha.1`–`alpha.5`) | 12 支 APK | **0 筆** | **0 筆**（零 `privkey`、零 `signing.properties`、零 `.jks`、零 `play-services-nearby`、零 FFmpeg `.so`） | **0 筆** | **PASS** |
| 新增 `alpha.5` 去敏截圖 PNG | 全部截圖 | **0 筆** | N/A | **0 筆**（`meta_chunks=[]`，無 `tEXt`/`eXIf`） | **PASS** |
| Git 歷史全 refs / blobs | 258 文字 blob | **0 筆** | **0 筆** | **3 個歷史 blob 共 4 行**（詳見 §3） | **HOLD PRIVATE（待使用者 A/B 決策）** |

---

## 3. 唯一殘留之公開前阻塞項（需使用者明確 A/B 決策）

經本次重新稽核，Git 歷史中**沒有任何新增風險**，唯一的公開前阻塞項與 `alpha.4` 完全相同：
- 舊 commit `c239e67` 與 `5b066fc`（`alpha.1` / `alpha.2` 時期）中的 3 個歷史 blob（`dab797e1`、`ce15ede2`、`6b9112e7`）仍留存 4 行開發機 Linux 家目錄路徑文字（簽章檔目錄與 `gh` CLI 路徑，**不含任何密碼、私鑰或 Token**，`HEAD` 已於 `alpha.4` 全部去敏為 `~/`）。

因 GitHub 倉庫一旦切換 Public 即可能被外部永久鏡像，且本規範禁止在未獲明確指示前擅自改寫歷史或切換公開，**本輪嚴格維持 `hmy0901/YuaNav` 為 `PRIVATE`**，請使用者擇一明確授權：
- **選項 A（建議，零歷史改寫）**：確認接受舊歷史中該 4 行不含密碼之 Linux 路徑字樣，直接於 GitHub（或授權代理執行 `gh repo edit hmy0901/YuaNav --visibility public`）將倉庫切換為 Public，隨即可使用雙端 `:updater` 進行免 PAT 匿名檢查與下載更新。
- **選項 B（清除歷史後公開）**：明確授權以 `git filter-repo` 僅針對該 4 行路徑重寫歷史、更新對應 tag 並強制推送後再切換 Public（注意：將改變舊 commit hash，需同步重新確認既有 Release 綁定）。

---

## 4. 本輪依賴與授權合規核查（`v0.1.0-alpha.5`）

1. **運行期 APK 依賴無新增**：`:headunit` 與 `:mobile` 打包進入正式 APK 的所有第三方依賴與 `alpha.4` 完全相同（全為 Apache-2.0，與 `AGPL-3.0-only` 單向相容）。
2. **測試期新增 1 項寬鬆依賴**：僅於 `:backend-adapter` 的 `testImplementation` 新增 `org.robolectric:robolectric:4.14.1`（MIT 授權，**不打包進入 APK**）以驗證 `OpenHeadunitSettingsContract` 之 Android `Bundle` / JSON 編解碼。
3. **Open Headunit 協作邊界合規**：`:backend-adapter` 與 `:headunit` 僅透過標準公開 Android Intent（`AutomationReceiver` 與 `AapProjectionActivity`）與使用者自行安裝之外部 Open Headunit 溝通，零複製其原始碼、零引入 `res/raw/privkey`、零靜默安裝或包裹第三方 APK。
4. **正式簽章一致**：`alpha.5` 雙端 APK 沿用倉外 RSA-4096 Release Keystore（憑證 SHA-256 `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`），未提交任何 `.jks` 或 `signing.properties` 至 Git。

---

## 5. 匿名更新器（`:updater`）與 Private 備援狀態

- **單元與整合驗證（PASS）**：`GitHubUpdaterAndVerifierTest`（6/6 PASS）已驗證匿名 HTTPS 查詢（零 `Authorization` 標頭）、`ALPHA`/`BETA`/`STABLE` 明確選頻（不依賴 `/releases/latest`）、公開資產下載、跨網域零 Auth 外洩、SHA-256 + 套件名 + `versionCode` 防降級 + 正式簽章校驗與舊 PAT 本機清除。
- **真實線上匿名端對端驗證（BLOCKED BY PRIVATE / NOT TESTED ON PUBLIC）**：因 `hmy0901/YuaNav` 仍為 `PRIVATE`（`curl` 實測回傳 `HTTP 404`），待使用者拍板 A/B 並轉為 Public 後，方能於實機無 PAT 狀態完成端對端線上更新驗收；在此之前雙端更新器仍安全保留選用加密 PAT 備援與清楚之私有倉提示。
