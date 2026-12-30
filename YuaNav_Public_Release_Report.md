# YuaNav 公開發布與匿名更新驗證報告（Public Release Report）

> **執行日期**：2026-12-30（+08:00）
> **授權依據**：使用者正式授權採**選項 A** 將 `https://github.com/hmy0901/YuaNav` 由 `PRIVATE` 轉為 `PUBLIC`——保留完整 Git 歷史，不執行 `git filter-repo`，不強制推送，接受先前報告已揭露之舊歷史 commit（`c239e67` / `5b066fc`）內 4 行不含密碼之家目錄路徑文字。
> **嚴格限制遵守**：本輪**未修改任何 App 功能程式碼、未增加 `versionCode`（維持 `6`）、未重新簽章、未覆蓋或重新發布 `v0.1.0-alpha.6` Tag 與 GitHub Release**。

---

## 1. 執行前基準狀態核實（`main` / Tag / Release / 工作樹）

| 核實項目 | 核實結果 |
| :--- | :--- |
| **本機工作樹** | Clean working tree（執行前 0 未提交異動、0 stash） |
| **分支狀態** | `main` 指向 `eeb4ee6c8ea056ba07c2d0d182611b3b1157c8ae`（與 `origin/main` 同步）；遠端僅有 `main` 分支（本機另有歷史合併指標 `feat/v0.1.0-alpha.2` @ `5b066fc`、`feat/v0.1.0-alpha.3` @ `f1aac99`，未推至遠端） |
| **既有 Tags（6 個）** | `v0.1.0-alpha.1`、`v0.1.0-alpha.2`、`v0.1.0-alpha.3`、`v0.1.0-alpha.4`、`v0.1.0-alpha.5`、`v0.1.0-alpha.6`（`05b3a815...` 指向 `eeb4ee6`）——全程未改動 |
| **既有 GitHub Releases（6 個）** | `v0.1.0-alpha.1` 至 `v0.1.0-alpha.6` 全數存在（均為 Prerelease，非 Draft），共 **22 項資產**；全部 22 項遠端 SHA-256 摘要與本機 `dist/` 及交接報告**逐一 100% 吻合（22 / 22 MATCH）** |

---

## 2. 公開前最終完整安全審查結果（0 筆未揭露敏感資訊）

本次公開前重掃全部 Git 物件、歷史、資產、截圖、文件與 GitHub 倉庫元資料：

| 審查範圍 | 掃描規模與方法 | 審查結果 | 關鍵細項說明 |
| :--- | :--- | :---: | :--- |
| **全部 Git Refs 與歷史 Commit** | `git rev-list --all --objects` 共 **6 個 commits / 385 個不重複 blobs**（含 36 個二進位 blobs）及全部 commit/tag 訊息 | **PASS** | 全數 Commit 作者與提交者均為 `hmy0901 <120909239+hmy0901@users.noreply.github.com>`（零私人 Email）。`PRIVATE_KEY_PEM = 0`、`PEM_CERT = 0`、`GITHUB_PAT = 0`、`GOOGLE_API_KEY = 0`、`AWS_ACCESS_KEY = 0`、`EMAIL_NON_EXAMPLE = 0`、`STANDALONE_MAC = 0`。<br>唯一歷史路徑命中為**先前已完整揭露且獲選項 A 接受之 4 行無密碼家目錄路徑文字**（分布於 `c239e67`/`5b066fc` 時期之 3 個舊 blob：`dab797e153`、`ce15ede211`、`6b9112e7be`；`HEAD` 皆已去敏為 `~/`）。其餘字串檢核結果皆確認為非敏感項目：`build.gradle.kts` 僅呼叫 `releaseSigningProps.getProperty(...)`（0 明文密碼）、`192.168.1.100`/`192.168.1.1` 僅為 UI 範例提示與 SSRF 測試、`YN-HU-*` 僅為合成單元測試字串與已銷毀之 API 29 模擬器暫時 UUID、文件提及 `Google-Android-Reference` 僅為禁止引入之合規聲明（0 憑證或私鑰內容）。 |
| **全部 GitHub Release 資產與說明** | 6 個 Release 本體文字 + 22 項資產摘要核對 | **PASS** | Release 說明文字掃描 `0 hits`；22 / 22 資產 SHA-256 與本機完全一致。 |
| **全部歷代 APK 深度內容掃描** | `dist/v0.1.0-alpha.1`–`alpha.6` 共 **14 支 APK**（逐一掃描 ZIP 條目名稱與所有內部二進位載荷） | **PASS（0 異常）** | 零 `privkey`、零 `signing.properties`、零 `.jks`/`.keystore`、零 `play-services-nearby`、零 FFmpeg (`libav*`)、零 `Google-Android-Reference`、零 PAT/API Key、零家目錄路徑。 |
| **全倉截圖與 PNG 中繼資料** | 全倉非建置期共 **35 張 PNG** 逐張解析 PNG Chunk | **PASS（0 異常）** | **35 / 35 張 PNG** 之 `tEXt` / `iTXt` / `zTXt` / `eXIf` / `tIME` 中繼資料區塊數均為 **`0`（`meta_chunks=[]`）**。 |
| **GitHub Actions / Secrets / Vars / Environments** | `gh api` 查詢 `workflows`、`runs`、`secrets`、`variables`、`environments` | **PASS** | Workflows = `0`、Runs = `0`、Secrets = `0`、Variables = `0`、Environments = `0`。 |
| **GitHub Issues / PR / Wiki / Webhooks / Deploy Keys / Collaborators** | `gh api` + `git ls-remote *.wiki.git` | **PASS** | Issues (all states) = `0`、PRs (all states) = `0`、Wiki 未初始化（`Repository not found`）、Webhooks = `0`、Deploy Keys = `0`、Collaborators 僅擁有者 `["hmy0901"]`。 |

**審查結論**：**未發現任何先前未揭露的敏感資訊**，符合安全公開條件。

---

## 3. 授權、第三方依賴與 NOTICE 文件查核

| 授權檔案 | 路徑／位置 | 狀態 | 核實內容 |
| :--- | :--- | :---: | :--- |
| **主授權（`AGPL-3.0-only`）** | [LICENSE](LICENSE)（34,523 B） | **完整** | GNU Affero General Public License v3.0 原文完整；GitHub API 回報 `license.spdx_id = "AGPL-3.0"`；全部自有源碼具 `SPDX-License-Identifier: AGPL-3.0-only` 標頭。 |
| **第三方授權與相容清單** | [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)（5,793 B） | **完整** | 明確列舉所有編譯／執行期 Apache-2.0 依賴（Kotlin、Coroutines、AndroidX、Material 3、OkHttp）、僅限建置／測試期依賴（Gradle、AGP、JUnit 4、Robolectric、AndroidX Test）及外部服務邊界聲明。 |
| **根目錄 `NOTICE` 與 APK 內部歸屬** | [NOTICE](NOTICE) ＋ 雙端 `alpha.6` APK 內建 `META-INF/androidx/constraintlayout/constraintlayout-core/LICENSE.txt` 與 `okhttp3/internal/publicsuffix/NOTICE` | **完整** | 查核原倉庫根目錄尚缺獨立 `NOTICE` 檔，已於本輪補齊根目錄純文字 `NOTICE`（彙整 YuaNav AGPL-3.0-only 宣告、Apache-2.0 第三方版權歸屬與外部商標聲明；零動及程式碼或 APK）。 |

---

## 4. 公開切換與嚴格匿名存取驗證結果

### 4.1 公開化執行結果
- 執行指令：`gh repo edit hmy0901/YuaNav --visibility public --accept-visibility-change-consequences`
- 核實結果：`hmy0901/YuaNav` 狀態為 **`visibility: "PUBLIC"`**、**`isPrivate: false`**、**`license: "AGPL-3.0"`**，完整 Git 歷史與既有 6 個 Tag / Release 均維持原狀。

### 4.2 完全匿名請求驗證（`env -i`，零 PAT、零 Cookie、零 `Authorization` Header、無 `.netrc`）

| 驗證端點／資產 | 匿名 HTTP 狀態 | 匿名驗證證據 |
| :--- | :---: | :--- |
| Repository 首頁 `https://github.com/hmy0901/YuaNav` | **`HTTP 200`** | 可匿名公開瀏覽 |
| Repository REST API `https://api.github.com/repos/hmy0901/YuaNav` | **`HTTP 200`** | `full_name: "hmy0901/YuaNav"`, `private: false`, `visibility: "public"`, `license.spdx_id: "AGPL-3.0"` |
| Releases REST API `https://api.github.com/repos/hmy0901/YuaNav/releases?per_page=20`（YuaNav 更新器實際呼叫端點） | **`HTTP 200`** | `x-ratelimit-limit: 60`（GitHub 匿名限額標頭，證實未帶任何 Token）、零 `x-oauth-scopes`；回傳全部 **6** 個 Release，包含 `v0.1.0-alpha.6`（`prerelease: true`, `draft: false`）及全部 3 筆 `browser_download_url` |
| 匿名下載 `SHA256SUMS.txt` | **`HTTP 200`** | `216 B`；與本機 `dist/v0.1.0-alpha.6/SHA256SUMS.txt` **位元組完全一致（`BYTE_IDENTICAL`）** |
| 匿名下載 `yuanav-headunit-v0.1.0-alpha.6-release.apk` | **`HTTP 200`** | `13,361,496 B`；`sha256sum -c` **成功**；與本機 `dist/` **位元組完全一致** |
| 匿名下載 `yuanav-mobile-v0.1.0-alpha.6-release.apk` | **`HTTP 200`** | `12,731,662 B`；`sha256sum -c` **成功**；與本機 `dist/` **位元組完全一致** |

### 4.3 匿名下載 APK 之 SHA-256、版本與正式簽章核對

| 匿名下載檔案 | 套件與版本（`aapt2`） | 檔案 SHA-256（與 `SHA256SUMS.txt` 一致） | `apksigner` V2 正式簽章憑證 SHA-256（與 `alpha.2`–`alpha.6` 一致） |
| :--- | :--- | :--- | :--- |
| `yuanav-headunit-v0.1.0-alpha.6-release.apk` | `com.yuanav.headunit`<br>`versionCode=6`, `versionName="0.1.0-alpha.6"`<br>`minSdk=29`, `targetSdk=37` | `f2e82a28ff108473f7d8fdece5c7480dc42f3446918d5e6c186942e9b1ea9fda` | `Verifies (V2 = true)`<br>`E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` |
| `yuanav-mobile-v0.1.0-alpha.6-release.apk` | `com.yuanav.mobile`<br>`versionCode=6`, `versionName="0.1.0-alpha.6"`<br>`minSdk=29`, `targetSdk=37` | `58af83d2cda74479fcf319f69a718e3be2356e26c710f6b00b06746b4f9e30e0` | `Verifies (V2 = true)`<br>`E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` |

---

## 5. 手機端與車機端既有更新器匿名更新支援確認（誠實區分驗證層級）

經原始碼審查（`updater/GitHubPrivateUpdater.kt`、`updater/KeystorePatStore.kt`、`headunit/HeadunitSettingsActivity.kt`、`mobile/MobileSettingsActivity.kt`）與 `./gradlew :updater:test --rerun-tasks --no-daemon` 重測確認：

1. **匿名優先策略（雙端共享 `GitHubPrivateUpdater(allowAnonymousPublic = true)`）**：
   - 查詢更新一律優先以**無 `Authorization` Header 之匿名 HTTPS** 存取 `https://api.github.com/repos/hmy0901/YuaNav/releases?per_page=20`（絕不使用會略過 prerelease 的 `/releases/latest`）。
   - 下載 `SHA256SUMS.txt` 與目標 `.apk` 一律優先經由 `browser_download_url` 匿名下載，並強制 HTTPS + GitHub 主機白名單（`api.github.com`、`github.com`、`*.githubusercontent.com`），跨主機重導絕不外洩任何 `Authorization` 標頭。
   - 即使裝置上仍留有舊版（`alpha.2`/`alpha.3`）儲存在 Android Keystore 的 PAT，公開查詢與下載預設仍優先走匿名通道，且雙端設定頁皆提供一鍵清除舊版 PAT（`patStore.clearToken()`）。
   - 下載完成後透過 `ApkIntegrityVerifier` 強制校驗 `SHA-256`、`packageName`、單調遞增 `versionCode`、`minSdk` 與簽章憑證一致，再以官方 `FileProvider` 喚起 Android 系統確認安裝介面。
2. **頻道支援**：`KeystorePatStore.channel` 支援 `ALPHA` / `BETA` / `STABLE`（既有測試者預設 `ALPHA`，可正確偵測 `v0.1.0-alpha.*` Prerelease）。
3. **單元測試重跑**：`GitHubUpdaterAndVerifierTest` **6 / 6 PASS**（涵蓋匿名查詢零 Auth、選頻、公開下載、跨主機零 Auth 外洩、單次重試、雜湊／防降級／簽章驗證與舊 PAT 清除）。
4. **誠實邊界聲明（絕不混淆）**：
   - 上述驗證屬於**本機匿名 HTTP API／下載實測 ＋ 原始碼與 `:updater` 單元測試**，**不能替代實體手機（S25 Ultra）與實體車機／平板（Tab S9）上的實機 App 內 OTA 下載與 `FileProvider` 安裝驗收**。
   - 實機 OTA 驗證狀態維持 **`NOT TESTED (On-Device OTA)`**，待使用者於 S25 Ultra 與 Tab S9 上清除舊 PAT（若有）後點擊「檢查更新」，並待下一版（如 `v0.1.0-alpha.7`）釋出時或以既有 `alpha.5` 實機匿名檢出 `v0.1.0-alpha.6` 完成端對端實機確認。

---

## 6. 產物與後續紀錄

- 本輪僅新增公開授權補件 [NOTICE](NOTICE)、本報告 [YuaNav_Public_Release_Report.md](YuaNav_Public_Release_Report.md) 及同步更新 [PROGRESS.md](PROGRESS.md)，**零修改 App 原始碼、零變動 `versionCode`、零重簽 APK、零更動 `v0.1.0-alpha.6` Tag 與 Release**。
- 公開倉庫網址：`https://github.com/hmy0901/YuaNav`
- 公開 `v0.1.0-alpha.6` Release：`https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.6`
