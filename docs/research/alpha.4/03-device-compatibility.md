# YuaNav `v0.1.0-alpha.4` — P0 研究報告 03：車機環境能力矩陣與從零部署（Android 10–17）

- **日期**：2026-12-27
- **嚴格區分原則**：本報告明確標註每項環境的「實機模擬器實測證據」與「實體裝置待驗收項目」，絕不以模擬器冒充實體車機硬體或 Tab S9 實機表現。

---

## 1. 五大目標環境相容矩陣

| 環境 | 實測方式 / 狀態 | GMS / Maps | Android Auto (`gearhead`) | WebView | 硬體視訊解碼（`MediaCodec`） | 可行導航路線與誠實結論 |
| :--- | :---: | :---: | :---: | :--- | :--- | :--- |
| **1. API 29 AOSP（無 GMS、無 AA）** | **已實測**（`yuanav_api29_aosp` + 單元測試） | 無 / 無 | 無 | `com.android.webview 74.0.3729.185`（**不相容新版網頁 Maps**） | 模擬器僅 Goldfish/軟體解碼；實體車機依 SoC | **無法啟動 Google Maps 與 AA**。`HeadunitEnvironmentInspector` 清楚診斷 `NO_GMS_NO_MAPS` 並引導合法來源（絕不靜默安裝專有 APK）。BLE v2 配對、四語系、座艙 UI、公開更新均正常運作。 |
| **2. API 29 有 GMS、無 AA** | **已驗證策略 + 單元測試**（對照 `yuanav_api29_gms` 移除/停用 AA 條件） | 有 / 有 (`Maps 10.16.7`) | 無 | 出廠多為 `74.x`（若未從 Play 更新仍不相容網頁 Maps） | 依車機 SoC（如 Qualcomm/MTK/Rockchip/Allwinner） | 無法啟動 AA 車用 UI（路線 A/B 皆 `BLOCKED`）。自動推薦 **Route F1（原版 Google Maps 分割畫面／跳轉備援）**，並於環境引導提供官方 Google Play 之 Android Auto 與 Open Headunit 選用安裝指引。 |
| **3. API 29 有 GMS + AA** | **已實測 manifest/服務**（`yuanav_api29_gms`：`Maps 10.16.7`, `AA 4.3.591848`）+ **源碼核實 AA 16.4+** | 有 / 有 | 有（舊版 `4.3` 或 Play 新版 `16.4+`/`17.4+`） | 出廠 `74.0.3729.185`；須透過 Play 更新至 Chromium `100+` 方可用 Web 備援 | `OMX.android.goldfish.h264.decoder`（模擬器）與 `OMX.google.h264/hevc`（軟解） | **Route D（本機 AA Self-Mode 外部橋接）可用**，須使用者另行安裝 Open Headunit。**重要限制**：Android 10 搭配新版 AA `16.4+`（及所有 Android 搭配 AA `17.4+`）無法自動啟動無線迴路，須手動於 AA 開發人員設定開啟 **Headunit Server (`127.0.0.1:5277`)**。 |
| **4. Android 17 Tab S9（實體平板）** | **待使用者實機驗收**（alpha.3 已有部分實測紀錄） | 有 / 有 | 依使用者安裝狀態 | 現代 Chromium WebView（但 alpha.3 實測網頁載入失敗，不作主線） | 旗艦硬體 H.264/HEVC `MediaCodec` | alpha.3 已實測通過：**BLE 藍牙開關免重配（單端/雙端）、Google Maps 分割畫面、獨立四語系**。alpha.4 待實測：**新版座艙 UI、Route D（AA + Open Headunit 本機 Self-Mode + Channel 10 結構化導航事件）、匿名公開更新、大字懸浮卡修復驗證**。 |
| **5. 實體 Android 10 副廠車機** | **待實車驗收（NOT TESTED）** | 視出廠 ROM | 視 ROM／Play 安裝（**ZLink / TLink / CarLink 多為 AA 接收端而非發送端，不可假設可充當 AA 發送端**） | 多數出廠停在 Chromium 74（未更新不可用網頁 Maps） | 視車機 SoC（低階車機多僅有 H.264 硬解、無 HEVC 硬解） | 最終部署目標；待確認車機 BLE Peripheral MCU、HFP/A2DP/AVRCP 音訊共存、冷開機/熄火斷電恢復與 30 分鐘實車 FPS／散熱／PSS。 |

---

## 2. 從零部署、冷開機／熄火斷電與安全性分析

### 2.1 ZLink / TLink / CarLink 與副廠車機 ROM 特性
- 副廠 Android 10 車機預載之 **ZLink / TLink / CarLink** 本質上是「**手機投影接收端**」（取代車廠 OEM 主機接收外部手機的 Android Auto / CarPlay），**並非 Android Auto 發送端（`com.google.android.projection.gearhead`）**，也不提供公開的 Google Maps 車用介面 API。
- 若要在車機本機執行 Route D（不靠手機投影、由車機自身 GPS 與網路導航），車機必須具備合法官方 **GMS + Google Maps + Android Auto** 作為本機發送端，再搭配使用者自行安裝之開源 **Open Headunit** 作為本機迴路接收端。

### 2.2 冷開機、熄火斷電、服務死亡與網路中斷恢復
| 場景 | YuaNav BLE 接收與目的地傳送 | Route D（本機 AA Self-Mode 橋接） | Route F1（原版 Maps 分割／跳轉） |
| :--- | :--- | :--- | :--- |
| **冷開機 / 熄火完全斷電** | 保留 Keystore 永久配對金鑰；開啟 App 即恢復 BLE v2 待命免重配。 | **受限（誠實揭露）**：AA `DeveloperHeadUnitNetworkService` 為 `exported=false`，故在 **Android 10 (AA 16.4+) 與 AA 17.4+** 冷開機後，使用者**必須手動**至 AA 開發人員設定重新啟動 Headunit Server（無 Root 無法承諾永久全自動冷啟動）。非 Root Shizuku / ADB 同樣於重開機後失效。 | **完全恢復**：重開機後收到 BLE 目的地即可直接分割畫面或跳轉原版 Google Maps 導航。 |
| **服務死亡 / Activity 重建** | `HeadunitLinkReceiverService` 具 `START_STICKY` + Generation Token 恢復；`HeadunitSessionStateHolder` 跨語言／主題切換保留狀態。 | `OpenHeadunitBridge` 重新查詢 `ACTION_QUERY_STATE`；過期超過 30 秒之 Channel 10 導航欄位自動清除，不顯示殘留轉彎。 | 通知輔助逾時 45 秒自動清除。 |
| **手機離線 / 關機** | 目的地一旦送達車機（加密 ACK），後續不再依賴手機。 | 車機本機 Maps 使用車機自身 GPS 與網路持續導航，手機關機無影響。 | 同左。 |
| **車機暫時斷網** | BLE 接收完全離線可用；連結解析於網路恢復後可重試。 | Google Maps 本機已快取路線與離線地圖繼續追蹤 GPS，網路恢復自動重算。 | 同左。 |

### 2.3 網路監聽與資安邊界（禁止暴露至 LAN）
- Route D 橋接在 YuaNav 端**嚴格僅傳送 `127.0.0.1`（Loopback）** 連線指令（`OpenHeadunitNavContract.LOOPBACK_IP = "127.0.0.1"`，`headunit://connect?ip=127.0.0.1`），**絕不**開啟 ADB over TCP 或將 Headunit Server 暴露至區網（LAN）介面。
- 既有可選 LAN 備援僅用於 BLE 異常時之 Wire v2 加密目的地傳送，預設關閉，且全程採用 ECDH + AES-256-GCM 雙向驗證。
