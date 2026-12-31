# YuaNav `v0.1.0-alpha.8`｜02. 通知完整欄位調查與首步未知根因定位（T03）

> 彙整自：[task-b-notifications-and-core-codex.md](agents/task-b-notifications-and-core-codex.md)（`codex/gpt-6.2-sol`, `xhigh`）。
> 基準 commit：`d52e49d`｜查閱日期：`2026-12-31`。

## 1. Tab S9 實測現象：ETA 有值（如 13:15）但第一導航步驟顯示未知

在 `alpha.7` 程式碼靜態追蹤中，定位到**兩個可直接重現的程式碼缺口**：

1. **`EXTRA_TEXT_LINES` 可通過分類與提供 ETA，卻不會成為首步來源**：
   - `GoogleMapsNotificationCompanionService.kt` 會將 `EXTRA_TEXT_LINES` 納入文字列表，但 `GoogleMapsNotificationParser.kt` 只從 `title`/`text` 的非 `Then` 區段讀取首步方向與距離；`textLines` 的非 `Then` 行只流入摘要，導致同一張卡片可通過導航分類並解析出 ETA，卻漏掉首步！
   - 此外 `title`/`text`/`subText` 各只保留 expanded 或 base 之一，可能互相遮蔽。
2. **無首步但有 ETA 時，面板會把有效 ETA 隱藏或顯示大字 UNKNOWN**：
   - `HeadunitMainActivity.kt` 與 `LargeFontNavigationOverlayService.kt` 原本以非空 maneuver 清單作為進入正常呈現的閘門；缺失首步或被包成 `UNKNOWN` 時，畫面直接放大「未知」或退回等待卡。

**誠實邊界**：單憑 Tab S9 照片，仍無法百分之百斷定當時 Google Maps 是否曾於公開通知 extras 中輸出首步文字（也有可能首步僅存在 Maps 自訂視圖或畫面中）。因此 `alpha.8` 同步修復欄位分流＋UI 呈現，並新增本機匿名診斷供後續實機一鍵定位。

## 2. 公開通知欄位擷取規範（零跨套件 RemoteViews、零私有反射）

- 同時保留 base 與 expanded provenance：`EXTRA_TITLE`、`EXTRA_TITLE_BIG`、`EXTRA_TEXT`、`EXTRA_BIG_TEXT`、`EXTRA_TEXT_LINES`（最多 8 行／每行 200 字，標記 `truncated`）、`EXTRA_SUB_TEXT`、`EXTRA_INFO_TEXT`、`EXTRA_SUMMARY_TEXT`、`tickerText`、API 36+ `shortCriticalText`。
- `contentView`/`bigContentView`/`headsUpContentView`：僅記 presence / package 吻合布林，**嚴禁 `CONTEXT_IGNORE_SECURITY` 與 `RemoteViews.apply()`**。
- `actions` / `ProgressStyle` / `Icon`：僅記白名單中繼狀態／數量／type，不觸發 `PendingIntent`、不載入 `Icon` drawable 或猜測方向。
- `CallStyle`：排除且不進診斷。
- 繁簡英解析補強：「朝…前進」、「前往…」（可信文字性操作但無方向箭頭）、「隨後」、「第二個／二号出口」、`.5 km`、`0.5 千米`、全形小數、千分位、嚴格 `ETA` 詞界與合法 12/24h 時間、子句範圍 `instructionText`；清除 `rawSemanticSummary` 中的原始文字。

## 3. 本機匿名可選診斷規格（`NotificationDiagnosticsStore`）

- 預設關閉、僅停車時手動啟動（每次最長 5 分鐘，程序重啟即關）。
- 純 RAM ring buffer：上限 64 筆／32 KiB／15 分鐘留存，一鍵停止並清除。
- 只收 `com.google.android.apps.maps` 白名單 metadata（欄位名稱、型別、狀態、長度區間、hits hints、ruleIds、session/epoch 關係、融合決策、實際 UI 顯示狀態、Android 主版/SDK、Maps `versionName`/`longVersionCode`）。
- **絕不記錄**：其他 App 通知、原始文字、真實路名、精確位置、精確 ETA 時間或距離值、通知 key/tag/id、帳號、配對識別碼。
- 匯出：使用者確認後以 `ACTION_CREATE_DOCUMENT`（SAF）匯出 UTF-8 JSON `yuanav-notification-diagnostics.json`，不上傳網路。

## 4. T05 呈現契約（有 ETA、無首步）

- `firstTurnUnavailable == true`：保留真實 ETA ＋ 顯示短句「**尚未取得轉彎資訊**」（`guidance_turn_unavailable` / `尚未获取转弯信息` / `Turn guidance unavailable`），**隱藏箭頭／UNKNOWN 圓點／距離／第 2、3 步**，絕不捏造「請繼續直行」。
- `firstStepIsTextOnly == true`：顯示可信文字性操作（如「前往測試甲路」「上匝道」）＋ ETA，不畫方向箭頭。
