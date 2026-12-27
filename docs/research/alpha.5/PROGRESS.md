# YuaNav `v0.1.0-alpha.5` 進度追蹤（PROGRESS）

- **開始時間**：2026-12-28
- **基準 Commit / Tag**：`44c3ea4ba12d8ee962921ae50182ce06d8b1d3be`（`v0.1.0-alpha.4`，`main` 分支）
- **目標版本**：`v0.1.0-alpha.5`（`versionCode=5`，Prerelease，沿用正式 RSA-4096 簽章 `E6:D5:86:...`）
- **當前倉庫狀態**：`PRIVATE`（公開前安全重稽核確認 `HEAD` 與全部 12 支 APK 為 0 筆秘密／私鑰／路徑外洩；因舊歷史 `c239e67`/`5b066fc` 4 行路徑尚未獲使用者明確 A/B 授權，嚴守規範暫維持 `PRIVATE`）
- **實體裝置狀態**：無實體 ADB 設備連線（本機具 API 29 AOSP/GMS 模擬器、Robolectric 4.14.1 與上游 `andreknieriem/open-headunit` 實源核實環境；所有實機專屬項目誠實標記 `NOT TESTED`）

## 里程碑進度

| 階段 | 狀態 | 證據與摘要 |
| :--- | :---: | :--- |
| M0 基準核對、實機回報分析與缺陷根因定位 | **DONE** | 核對 `main`=`44c3ea4`、正式簽章檔、repo=`PRIVATE`；定位 Tab S9 懸浮卡、手機頭機端裁切、自動導航／抵達返回與單 APK 授權邊界根因。 |
| M1 P0-A 合法單 APK 接收引擎與上游 Open Headunit IPC/授權閘門 | **DONE** | 完成 [01-receiver-and-licensing.md](01-receiver-and-licensing.md) 與 [ADR-012](../adr/ADR-012-navigation-coordinator-and-ohu-ipc.md)：實證 T04 單 APK 合法 AA 接收引擎為 **`BLOCKED`**（Google Automotive Link mTLS 憑證授權限制，嚴禁引入 `res/raw/privkey`）；審查排除暴露 LAN 且無觸控之 `NetworkStreamOutput`；實作合規最高階路線 C（`no_ui=true` + `AapProjectionActivity` `FLAG_ACTIVITY_LAUNCH_ADJACENT` 並排分割 + 官方 `AutomationReceiver` IPC）。 |
| M2 P0-B 地圖道路名稱放大（100/150/200%）與路口可辨識研究 | **DONE** | 完成 [02-navigation-readability.md](02-navigation-readability.md)：誠實區分獨立地圖標籤（`BLOCKED`）、AA 整體邏輯 DPI 協商（`PARTIAL`，透過 `resolutionId` + `dpi-pixel-density` + `dpi-floor-override` 並計算 HUIG `748×450 dp` 下限）與 YuaNav 原生面板（擴充至 **`100/125/150/200%`**，PASS）。 |
| M3 P0-C Open Headunit 常用設定盤點與 YuaNav 實接整合 | **DONE** | 完成 [03-settings-and-lifecycle.md](03-settings-and-lifecycle.md)、`OpenHeadunitSettingsContract`（白名單 21 項安全鍵 + 上游真實編碼 `"Auto"`/`"H.264"`/`"H.265"`）、`OpenHeadunitBridge` 與 `HeadunitSettingsActivity` 實接介面（未安裝或未開外部組態時自動停用，絕不空殼假套用）。 |
| M4 P0-D/E `NavigationCoordinator`：預設模式、BLE 自動啟動與抵達自動回主畫面 | **DONE** | 實作 `NavigationCoordinator` 完整狀態機、`messageId + sessionGeneration` 冪等去重、AA + Google Maps Native 雙模式安全抵達規則（不誤判 STOP／斷線／偏航／紅燈／途經點）、抵達倒數與 BAL 合規返回通知；新增 `NavigationCoordinatorTest`（5/5 PASS）並強化 `GoogleMapsNotificationCompanionService`。 |
| M5 P0-F + P1 響應式裁切修復（含手機橫直向、insets、800×480–1920×1080）與懸浮卡修復 | **DONE** | 完成 [04-responsive-ui.md](04-responsive-ui.md)：重構車機主畫面／設定響應式斷點（`<640dp` 雙列頂列／單欄垂直堆疊、`<460dp` 短高度緊湊、`WindowInsets` 挖孔避讓），保留 `alpha.4` 美感與手機端 UI；根因修復 `LargeFontNavigationOverlayService`（`specialUse` FGS + API 30+ `WindowContext` + 內建 Channel 10 + 5s 看門狗）。 |
| M6 P0 全測試、正式簽章 `versionCode=5`、原地升級與多解析度實拍驗證 | **DONE** | **64 / 64 自動化測試 PASS（18 測試套件）**、雙端 `lintVitalRelease` PASS、正式簽章 `versionCode=5` 產物驗證 PASS、API 29 `alpha.4 → alpha.5` 原地升級 PASS（`T02_IDENTITY_MATCH=TRUE`）、待機 PSS `54,737 KB`（`WebViews: 0`）、T14 懸浮視窗實機存在與乾淨清除驗證 PASS、交付 7 張無 ANR 去敏實拍截圖（`meta_chunks=[]`）。 |
| M7 公開前安全閘門重新掃描、`YuaNav_alpha.5_Handoff.md` 與 GitHub Prerelease | **DONE** | 完成 [05-public-release-audit.md](05-public-release-audit.md)、全量文件更新、自包含交接報告 `YuaNav_alpha.5_Handoff.md` 與 `v0.1.0-alpha.5` GitHub Prerelease 發布（維持 `PRIVATE` 待使用者拍板 A/B）。 |

## 阻塞 / 待使用者決策
1. **倉庫公開 A/B 決策**：安全閘門已確認 0 筆秘密／私鑰外洩，僅餘舊 commit `c239e67`/`5b066fc` 4 行無密碼 Linux 路徑字樣；請使用者明確授權 **選項 A（直接轉 Public 啟用免 PAT 更新）** 或 **選項 B（授權 `git filter-repo` 清理該 4 行後轉 Public）**。
2. **單 APK 接收引擎（T04）**：受限於 Google Automotive Link mTLS 憑證授權為 `BLOCKED`，免費開源條件下無法在單 APK 內合法連線官方 `gearhead`。
3. **實機道路與硬體驗收**：本機無實體 S25 Ultra、Tab S9 與實體 Android 10 副廠車機連線，對應項目已詳列於 `docs/BUILD_AND_ACCEPTANCE.md` 與 `YuaNav_alpha.5_Handoff.md`。
