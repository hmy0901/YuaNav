# YuaNav `v0.1.0-alpha.6` 研究報告 05：自動導航、安全抵達判斷與 Android 10–17 背景啟動限制（BAL）

> **研究日期**：2026-12-29
> **對應模組**：`:navigation-core`（`NavigationCoordinator.kt`）、`:headunit`（`HeadunitMainActivity.kt`、`HeadunitLinkReceiverService.kt`、`WindowMetricsAndSplitHelper.kt`）
> **官方來源**：
> - Android Developers — *Restrictions on starting activities from the background*: `https://developer.android.com/guide/components/activities/background-starts`（檢閱日期 2026-12-29，涵蓋 API 29 / 34 / 35 / 36 / 37）
> - Android Developers — *ActivityOptions.setPendingIntentCreatorBackgroundActivityStartMode* (API 35+): `https://developer.android.com/reference/android/app/ActivityOptions`
> - Google Maps Platform — *Google Maps Intents for Android* (`google.navigation:` URI): `https://developers.google.com/maps/documentation/urls/android-intents`

---

## 1. 狀態機設計（`NavigationCoordinator`）

`v0.1.0-alpha.6` 延續並擴充 `:navigation-core/NavigationCoordinator.kt`，建立明確的導航生命週期狀態機：

```
IDLE ──(BLE/LAN share)──▶ RECEIVED ──▶ RESOLVING ──▶ LAUNCHING ──▶ NAVIGATING
                                                        │               │   ▲
                                              (launch fail / BAL)   (reroute)│
                                                        ▼               ▼   │
                                                     ERROR          REROUTING
                                                                        │
              (explicit arrival event, no pending waypoints) ◀──────────┘
                                   │
                                   ▼
                                ARRIVED ──(0/3/5/10s delay)──▶ RETURNING ──▶ IDLE
```

另設獨立終止／中斷狀態，嚴格與 `ARRIVED` 區隔：
- `CANCELLED`：使用者手動結束導航或按下「取消返回」。
- `INTERRUPTED`：來源權限撤回、導航通知在**無明確抵達文字**下消失、或 AA 連線意外中斷（`TEMPORARILY_DISCONNECTED`）。
- `ENDED_WITHOUT_CONFIRMED_ARRIVAL`：收到純 `NAVIGATION_STOP` 卻無明確抵達確認。
- `ERROR`：裝置未安裝 Google Maps、連結安全拒收、或啟動遭 Android BAL 阻擋。

### 1.1 一次性升級遷移（`alpha.5` → `alpha.6`）

- **新安裝預設**：`DefaultNavigationMode.GOOGLE_MAPS_NATIVE` + `NativeMapsPresentation.SPLIT_SCREEN_ADJACENT` + `autoStartOnBleReceive = true` + `autoReturnOnArrival = true`（預設 3 秒）。
- **原地升級一次性遷移（`YuaNavAppearanceStore.runAlpha6UpgradeMigrationIfNeeded()`）**：
  - 偵測 `migration_schema_version < 6` 時僅執行一次：
    - 若原模式為 `AA_SELF_MODE`（或未寫入過預設值），自動切換為 `GOOGLE_MAPS_NATIVE` 並標記 `alpha6MigratedFromAaBannerPending = true`，於車機待機頂部顯示一次性提示橫幅（可關閉或一鍵跳轉設定頁手動切回 AA 實驗模式）。
    - **100% 保留**：BLE 永久身分（`identity_id`）、已配對手機（`AndroidKeystorePeerStore`）、語言、主題、字體倍率、抵達返回延遲、所有既有 Open Headunit 設定偏好。
  - 若使用者日後**手動切回** `AA_SELF_MODE`，因 `migration_schema_version` 已記錄為 `6`，後續重啟絕不再強制覆蓋回 Maps。

---

## 2. 收到目的地之自動啟動與防重送

1. **冪等去重**：`NavigationCoordinator` 維持 `handledMessageIds` 環形快取與單調遞增 `sessionGeneration`。BLE 重連、封包重試或 ACK 遺失導致相同 `messageId` 重送時，回傳空動作集合（絕不重複啟動 Maps）。
2. **導航中更換目的地**：維持 `confirmReplaceWhileNavigating`（預設開啟，可於設定關閉）；使用者確認後遞增 `sessionGeneration`，立刻作廢舊會話的抵達倒數與殘留轉彎序列。
3. **目的語意安全保留**：`:link-resolver` 嚴格區分精確座標（`!3d!4d` / `pinCoordinate`）與僅供參考之視角中心（`@lat,lng` / `viewportHint`），絕不將模糊地圖中心偽造成精確導航座標。
4. **手機端零耦合**：手機端（`com.yuanav.mobile`）只負責安全傳送原始分享文字與 Google Maps URL，無須知道車機端處於原生 Maps 或 AA 實驗模式。

---

## 3. 安全優先之抵達判斷（嚴防誤判）

| 事件情境 | 狀態機判定 | 是否觸發自動返回？ | 理由 |
| :--- | :---: | :---: | :--- |
| 原版 Maps 通知含明確終點抵達字樣（如「已抵達目的地 / 已到达目的地 / You have arrived / Arrived at …」）且**無後續途經點** | `ARRIVED` | **是**（依設定倒數 0/3/5/10s） | 明確第一方抵達訊號 |
| 原版 Maps 通知被滑掉／App 被殺／系統清除（無先前明確抵達字樣） | `INTERRUPTED` | **否** | 通知消失不等於抵達（可能是斷線、手動關閉或系統記憶體回收） |
| GPS 座標接近終點或車速為 0（紅燈、塞車、經過路旁） | 維持 `NAVIGATING` | **否** | 禁止以距離或車速單獨誤判抵達 |
| 偏航／重新規劃路線（`isRerouting = true`） | `REROUTING` | **否** | 僅清除舊第 2/3 轉彎，絕不中斷導航 |
| 含未完成途經點（`hasPendingWaypoints = true`） | 維持 `NAVIGATING` | **否** | 中途停靠點不可誤觸最終返回 |
| 倒數返回期間收到新目的地或偵測到導航恢復 | 取消倒數，進入新會話／`NAVIGATING` | **取消舊返回任務** | 防止舊回呼干擾下一趟導航 |
| AA 實驗模式單純 `NAVIGATION_STOP`（無 `<=50m EVENT_DESTINATION`） | `ENDED_WITHOUT_CONFIRMED_ARRIVAL` | **否** | 保留 `alpha.5` 嚴格防誤判邏輯 |

---

## 4. Android 10 (API 29) vs Android 14–17 (API 34–37) 背景啟動限制（BAL）分析

| Android 版本 | 平台 BAL 規則變化 | YuaNav 合規處置 |
| :--- | :--- | :--- |
| **Android 10 (API 29)** | 首次禁止背景 Service 直接呼叫 `startActivity()`；例外僅限 App 具可見視窗（含分割畫面中可見！）或使用者點擊通知 `PendingIntent`。 | 1. 在分割畫面模式下，YuaNav 右側視窗**始終位於前景可見**，因此抵達返回與收到第二筆目的地皆具備合法可見視窗條件。<br>2. 若 YuaNav 在全螢幕降級模式中被 Google Maps 遮蔽（退居背景），禁止暴力背景啟動，改發送高優先可點通知。 |
| **Android 14 (API 34)** | 發送 `PendingIntent` 端不再預設轉讓 BAL 權限；須明確附帶 `ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED`。 | `HeadunitLinkReceiverService` 建立返回／啟動通知 `PendingIntent` 時合規配置 `ActivityOptions`。 |
| **Android 15–17 (API 35–37)** | `PendingIntent` **建立端**亦不再預設授予 BAL（`setPendingIntentCreatorBackgroundActivityStartMode`），且鼓勵更嚴格之 `MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE`；系統同時要求 `POST_NOTIFICATIONS`（API 33+）才可顯示備援通知。 | 1. 當前景可見（如分割模式）時，直接 `ReturnHomeDirectly` 回到 YuaNav 待機畫面並保留 BLE／配對／音訊。<br>2. 當 YuaNav 處於背景（`isActivityForeground == false`）時，**絕不濫用 `USE_FULL_SCREEN_INTENT` 或 `AccessibilityService` 繞過 BAL**，而是發送使用者可操作的通知（「收到目的地 · 點此啟動導航」／「已抵達 · 點此返回 YuaNav」）。 |

### 4.1 退出分割畫面與保護原車服務

- **絕不 `force-stop` Google Maps 或 AA**：確認抵達後僅清除 YuaNav 自身會話狀態、舊轉彎序列、備援懸浮卡與倒數工作，**完全不干擾**原車藍牙通話（HFP）、音樂（A2DP/AVRCP）或系統服務。
- **退出分割畫面誠實限制（標記 `PARTIAL`）**：Android 公開 API 允許右側 YuaNav Activity 自己回到待機介面（`ReturnHomeDirectly`），但第三方 App **無法以公開 API 強行關閉系統分割容器或把左側 Google Maps 強行退出多視窗**。因此在真實分割畫面抵達後：
  - 右側 YuaNav 面板會於倒數結束後自動清場回到待機待命狀態，並立即準備好接收下一個目的地；
  - 若使用者欲恢復 YuaNav 全螢幕獨佔，須拖曳系統分割線（或於全螢幕備援模式點擊返回通知）。此平台邊界於交接報告中誠實標記為 **`PARTIAL`**。
