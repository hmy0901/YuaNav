# Changelog

All notable changes to YuaNav will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0-alpha.3] - 2026-12-27 (Private Prerelease — 藍牙開關自動重連修復、雙端原生 Material 3 UI 重製、獨立四語系與大字體；App 內建真實 Google 導航受系統與網頁限制仍未完成)

### Fixed (P0-D: 修復 S25 Ultra + Tab S9 藍牙開關後重連失敗)
- **藍牙 Radio OFF/ON 復原狀態機與 Generation Token（ADR-009）**：
  - 定位三大根因：(1) 車機端未監聽 `BluetoothAdapter.ACTION_STATE_CHANGED`，藍牙重開後殘留失效之 `BluetoothGattServer`／`Advertiser`；(2) 手機端缺乏 Generation Token 隔離，舊連線延遲回呼污染新連線且優先連線已輪換舊 RPA MAC；(3) Android 10–17 / Samsung `STATE_ON` 後 HAL 熱身競態與 `addService()` 未等 `onServiceAdded()` 即廣播。
  - 新增 `BluetoothRadioLifecycleMonitor`（API 33+ `RECEIVER_NOT_EXPORTED`，API 29–32 相容系統廣播註冊）與純狀態機 `BleRadioRecoveryController`（有界指數退避 `[300, 650, 1300, 2500, 4000] ms`）。
  - 長期信任（`AndroidKeystorePeerStore`）與短期 GATT 會話徹底分離：藍牙關閉時只清理執行期連線與重組緩衝區，重開後靜默執行 Wire v2 `SESSION_AUTH` 衍生全新前向保密會話金鑰（0 SAS），並自動續傳未過期且未取消之待傳佇列。
  - 新增 `BleRadioRecoveryTest`（4 項故障注入測試驗證 5 輪藍牙開關、舊世代回呼隔離、HAL 熱身重試與缺權限停止）。

### Added (P0-A / P0-B / P0-C / P0-E / P1)
- **P0-E 兩端原生 Material 3 UI 全面重製（`:ui-core`，ADR-010）**：
  - 建立共享 Material 3 設計 Token（淺色乾淨中性、低眩光深色夜間駕駛主題、統一藍色 Accent、向量圖示、>=48dp/54dp 觸控目標）。
  - 手機端重製為品牌頁首 + 預設車機英雄卡 + 真實藍牙狀態膠囊 + 裝置管理 + 輕量分享卡 + 獨立分組設定頁（`MobileSettingsActivity`）。
  - 車機端重製為極簡頂部控制列 + 乾淨雙欄待機儀表板（零假地圖）+ 可調比例橫向工作區（`65/35`、`60/40`、`70/30`、全螢幕）+ 大字導航優先卡片 + 獨立設定頁（`HeadunitSettingsActivity`）。
- **P1 兩端獨立四語系、主題、字體與版面設定**：
  - 支援「跟隨系統 / 繁體中文（台灣）/ 简体中文 / English」，採 `AppCompatDelegate.setApplicationLocales` + `AppLocalesMetadataHolderService` (`autoStoreLocales=true`) 與 Service 本地化 Context，於 Android 10 (API 29) 實機模擬器實測通過且切換不破壞配對、待傳佇列與導航狀態。
  - 獨立字級調整（標準 100% / 大 125% / 特大 150%）、日夜主題與一鍵恢復預設設定。
- **P0-A / P0-B / P0-C 本地 Google Maps 嵌入探針、同畫面輔助與隔離式網頁預覽（`:navigation-web`，ADR-008）**：
  - 新增非特權本地嵌入實測探針 `LocalMapsEmbeddingProbe`（Android 10 實測確認 A2 `VirtualDisplay` 封鎖跨 UID 第三方 Activity：`isActivityStartAllowedOnDisplay => false`）。
  - 新增合法免費之**同畫面導航輔助**：A3 分割畫面並排啟動原版 Maps（`FLAG_ACTIVITY_LAUNCH_ADJACENT`）與 A4 使用者授權大字懸浮輔助卡片（`LargeFontNavigationOverlayService`，100%/125%/150%，45 秒過期清除）。
  - 新增隔離式 `GoogleMapsWebHostView` 選用實驗模式（嚴格官方 HTTPS 網域白名單含台灣 `www.google.com.tw/maps*`、TLS fail-closed、零 JS bridge、外部 `intent://` 跳轉偵測、HTML `textZoom` 100%/125%/150% 與桌面版切換），明確標示為「網頁預覽（非即時逐向導航）」。
- **保留持久正式簽章與 Private 更新器**：
  - `versionCode` 升至 `3`（`0.1.0-alpha.3`），沿用原 `E6:D5:86:...` Release Keystore，經 Android 10 模擬器實測可直接原地覆蓋 `alpha.2` 正式版無須卸載。

### Known Limitations (Honest Disclosure)
- **App 內建真實 Google 導航仍未完成（BLOCKED）**：非特權 App 於 Android 10+ 無法跨 UID 嵌入原版 Google Maps Activity；Google Maps 網頁版於 WebView 中不支援原生 GPS 語音逐向導航（且未更新之 Android 10 出廠 Chromium 74 WebView 不相容新版 Maps JS）。
- Google 地圖 WebGL 道路標籤與原版 Maps App 內路名無法由第三方 App 獨立放大（已於 UI 誠實說明，僅 YuaNav 原生面板／懸浮卡片與網頁 HTML UI 支援 100%/125%/150% 放大）。
- 實體 S25 Ultra + Tab S9 藍牙開關多輪實測與實體 Android 10 車機硬體 GPU／MCU 測試仍保留待實機驗收。

---

## [0.1.0-alpha.2] - 2026-12-27 (Private Prerelease)
- Wire Protocol v2 永久應用層身分與首次配對後靜默重連、分享後自動傳送與待傳佇列、持久 Release Keystore 與共享 `:updater` 模組、P0-C Google Navigation SDK 授權研究。

## [0.1.0-alpha.1] - 2026-12-26 (Initial PoC Private Prerelease)
- 初版 11 模組專案、P0 授權與架構研究（ADR-001~004）、Wire Protocol v1、BLE/LAN、安全連結解析、`route-filter` 拓撲過濾、`YuaNavMapView` 硬體加速 Canvas 渲染器與開發簽章 APK。
