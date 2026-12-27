# ADR-010：兩端原生 Material 3 UI 全面重製與獨立多語系／主題／字級架構（`:ui-core`）

- **日期**：2026-12-27
- **狀態**：已採納（`v0.1.0-alpha.3`）

## 背景
alpha.2 實機回饋指出手機與車機介面過於陽春且缺乏獨立語言切換；同時需在低效能 Android 10 (API 29) 車機上保持穩定與輕量記憶體占用。

## 決策
1. **維持成熟原生 Android Views + Material 3 設計系統（新增 `:ui-core` 共享零 WebView 模組）**：
   - 不為追框架而引入 Compose runtime 增加 Android 10 冷啟動與記憶體負擔；以 Material 3 `Theme.Material3.DayNight.NoActionBar`、`MaterialCardView`、`MaterialButton`、統一設計 Token（`colors.xml` / `values-night/colors.xml` / `dimens.xml` / 向量圖示）重建資訊架構。
   - **手機端（S25 Ultra）**：首頁改為「品牌頁首 + 預設車機連線英雄卡 + 簡潔裝置管理 + 待傳佇列卡」，設定分組移至獨立 `MobileSettingsActivity`（一般／連線／更新與關於），Google Maps 分享進入採輕量自動傳送卡片並於 ACK 後一鍵返回 Google Maps。
   - **車機端（Tab S9 / Android 10）**：乾淨待命儀表板（無假地圖）、清晰目的地接收卡、橫向可調分割比例（`65/35`、`60/40`、`70/30`、`100%`）、大字導航面板（100%/125%/150%）、大觸控目標（>=54dp）與清楚區隔之模式標示。
2. **兩端獨立 Per-App 語言切換（Android 10–17 全相容）**：
   - 支援「跟隨系統 / 繁體中文（台灣）/ 簡體中文 / English」四選項，使用 `AppCompatDelegate.setApplicationLocales()` 搭配 `AppLocalesMetadataHolderService` (`autoStoreLocales=true`)，並透過 `YuaNavAppearanceStore.localizedContext()` 確保 Android 10–12 背景 Service 通知同步切換語系。
   - 透過程序級狀態保留（`HeadunitSessionState` / `MobilePendingQueueHolder`）確保切換語言或深淺主題觸發 Activity 重建時，**不中斷配對、不清除待傳佇列、不停止導航服務或重複傳送目的地**。
