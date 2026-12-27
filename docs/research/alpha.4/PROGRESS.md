# YuaNav `v0.1.0-alpha.4` 進度追蹤（PROGRESS）

- **開始時間**：2026-12-27
- **基準 Commit**：`f1aac99f0d5425624bb8b10ca201e8564898ee01`（`v0.1.0-alpha.3`，`main` 分支）
- **目標版本**：`v0.1.0-alpha.4`（`versionCode=4`），正式簽章沿用 `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD`
- **當前倉庫狀態**：`PRIVATE`（安全掃描確認 0 筆秘密外洩，但因舊歷史 commit 留存 4 處開發機家目錄路徑文字，依 Section 8 公開閘門規範暫維持 Private 待使用者決定公開方式）

## 里程碑進度

| 階段 | 狀態 | 證據與摘要 |
| :--- | :---: | :--- |
| M0 環境與基線稽核 | DONE | `main` 位於 `f1aac99`，JDK 17 (`/data/tools/jdk17`)、Android SDK (`/data/tools/android-sdk`)、`gh` 已登入 `hmy0901`、正式簽章檔 `~/.yuanav-signing/yuanav-release.jks` 完整存在；安裝 API 29 Google APIs 映像、DHU 2.0、CMake 3.22.1 與 NDK 29.0.14206865；無實體 ADB 設備連線。 |
| M1 P0 Google Maps 車用 UI 依賴研究 | DONE | 啟動官方 API 29 Google APIs 映像（`Maps 10.16.7` + `AA 4.3.591848`），實證 `CarAppService: No services found`、`allowUntrustedActivityEmbedding=false`，實際車用投影位於專有 `GmmCarProjectionService`（外部呼叫無視窗並逾時回收）。完成 `01-aa-ui-dependencies.md`。 |
| M2 P0 Open Headunit 與路線 A–F 實測 | DONE | 於倉外複製並成功建置未修改 `andreknieriem/open-headunit`（`dedd4b1eda79`, `AGPL-3.0`, `v4.2.2`, 34 MB APK）；核實其 `res/raw/privkey` 為 `Google-Android-Reference` 私鑰且含 `play-services-nearby`，確認路線 A/B/C/E `BLOCKED`、路線 D（外部橋接）與 F1（分割畫面）`PARTIAL`。完成 `02-open-source-and-poc.md` 與 `ADR-011`。 |
| M3 P0 車機環境矩陣（API 29 三態 + Android 17 / 實體車機） | DONE | 完成四層環境能力判定引擎（`HeadunitEnvironmentPolicy` + `HeadunitEnvironmentInspector`）與 Android 10 (AA 16.4+) / AA 17.4+ `127.0.0.1:5277` Headunit Server 路徑規則，並誠實記錄實體裝置待測項。完成 `03-device-compatibility.md`。 |
| M4 P0/P1 Route D 外部橋接與車機橫向座艙 UI 重製 | DONE | 實作零私鑰、零專有二進位之 `OpenHeadunitNavContract` + `OpenHeadunitBridge`（AA Channel 10 結構化導航欄位 + 30 秒過期清除）；重製車機橫向低眩光座艙 UI（54dp 精簡頂列、雙區待機環境矩陣、2×2 大按鈕、平靜等待卡 / 高對比大字導航卡）；修復備援懸浮卡主題與主執行緒缺陷；完整保留手機端 alpha.3 UI。 |
| M5 P0 公開免 PAT 匿名 Release 更新器 | DONE | 改寫 `:updater` 預設以匿名 HTTPS 查詢 `/releases?per_page=20`（支援 `ALPHA`/`BETA`/`STABLE` 明確選頻、公開 `browser_download_url` 下載、嚴格網域白名單與跨網域零 Auth 外洩、單次退避重試、舊 Private PAT 本機一鍵清除與 Private 選用備援）；新增 Robolectric 整合測試 6/6 通過。 |
| M6 P0 公開前完整安全與授權閘門 | DONE（HOLD PRIVATE） | 全 refs/commits/227+ blobs/tags/Release/10 支 APK/PNG 中繼資料掃描確認 **0 筆秘密／Token／私鑰外洩**，`AGPL-3.0-only` 合規；`HEAD` 已去敏，因舊歷史 `c239e67`/`5b066fc` 殘留 4 處本機路徑文字，依規定維持 `PRIVATE` 並於 `04-public-release-security.md` 提出二選一方案待使用者拍板。 |
| M7 P0 簽章建置、全測試、原地升級與多解析度截圖 | DONE | `./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease :headunit:assembleRelease :mobile:assembleRelease` 全過（**52/52 測試、16 套件 0 失敗**）；`apksigner verify` 確認正式憑證 `E6:D5:86:...`；API 29 實機模擬器實測 `alpha.3 (v3) → alpha.4 (v4)` 原地覆蓋 `Success` 且保留身分與設定、待機 `50.0 MB PSS (WebViews: 0)`，並產出 7 張去敏截圖。 |
| M8 交付報告、`YuaNav_alpha.4_Handoff.md` 與 GitHub Prerelease | DONE | 完成 README、CHANGELOG、THIRD_PARTY_LICENSES、TEST_REPORT、BUILD_AND_ACCEPTANCE 與獨立交接報告 `YuaNav_alpha.4_Handoff.md`，建立 `v0.1.0-alpha.4` 標籤並發布 GitHub Prerelease。 |

## 阻塞 / 待使用者決策項目
1. **倉庫轉 Public 決策（1 步確認）**：全歷史 0 筆秘密外洩，僅舊歷史 commit `c239e67`/`5b066fc` 留有 4 處 Linux 家目錄路徑文字（`HEAD` 已全清）。請選擇直接改 Public（選項 A）或授權 `git filter-repo` 重寫歷史後再改 Public（選項 B）。
2. **無 AA 獨立啟動 Google Maps 車用 UI（核心研究結果：`BLOCKED`）**：Google Maps 車用投影封裝於專有 `GmmCarProjectionService` 且未實作 `CarAppService`；目前合法可行最高階車用介面為 **Route D（本機 AA Self-Mode 外部橋接 Open Headunit）**，穩定備援為 **Route F1（分割畫面 + 原版 Maps 跳轉）**。
3. **實體裝置未接入本機 ADB**：S25 Ultra、Tab S9 與實體 Android 10 車機專項（藍牙開關實機多輪、Route D 實機、HFP/A2DP 共存、30 分鐘硬體 GPU FPS）誠實標記 `NOT TESTED`，已整理短版驗收清單於 `docs/BUILD_AND_ACCEPTANCE.md` 與 `YuaNav_alpha.4_Handoff.md`。
