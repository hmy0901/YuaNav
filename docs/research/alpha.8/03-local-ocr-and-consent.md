# YuaNav `v0.1.0-alpha.8`｜03. 免無障礙本機 OCR、MediaProjection 與授權合規評估（T04）

> 彙整自：[task-c-ocr-consent-license-mistral.md](agents/task-c-ocr-consent-license-mistral.md)（`mistral-vibe/mistral-5-0-nano`, `high`）。
> 基準 commit：`d52e49d`｜查閱日期：`2026-12-31`。

## 判定：**`RESEARCH ONLY`（`alpha.8` 不引入任何螢幕擷取／MediaProjection 執行路徑）**

## 1. Android 10 / 14 / 17 `MediaProjection` 規範核對

- **API 29（Android 10）**：須 `MediaProjectionManager` 使用者同意，僅支援整幕擷取（無單 App 分享，存在誤擷取其他 App 風險）。
- **API 34+（Android 14–17）**：每次 `createVirtualDisplay()` 須重新使用者同意（token 單次使用，重用拋 `SecurityException`）、強制宣告 `FOREGROUND_SERVICE_MEDIA_PROJECTION` 與 `mediaProjection` FGS 類型、可選 single-app sharing。
- **共通限制**：`FLAG_SECURE` 不可繞過（黑幕）；不可背景靜默啟動；旋轉／多視窗變動與撤權須立即停止。
- **現行基線**：`headunit`／`mobile` Manifest 均無 `FOREGROUND_SERVICE_MEDIA_PROJECTION`，`alpha.8` 維持不新增。

## 2. 三種 OCR 能力分級

| 等級 | 能力描述 | `alpha.8` 狀態 | 理由 |
| :---: | :--- | :---: | :--- |
| **(a)** | 停車時使用者主動透過系統分享挑選單張靜態路線清單截圖 | 可選研究候選（未實作） | 無需 MediaProjection／FGS，結果僅標「路線預覽（非即時）」，完全隔離主導航。 |
| **(b)** | 停車時手動展開路線清單＋明示授權擷取可見區 | **`BLOCKED`（本版）** | 需每 session MediaProjection＋FGS；禁用無障礙下無法自動操作 Maps。 |
| **(c)** | 局部即時擷取（ROI） | **`BLOCKED`（本版）** | MediaProjection 本質仍需整幕/單 App 同意，風險高、誤識別防護難保證、低階車機負荷過重。 |

## 3. 引擎授權與 `AGPL-3.0-only` 相容性

| 引擎 | 授權 | 與 `AGPL-3.0-only` 相容 | 備註 |
| :--- | :--- | :---: | :--- |
| **Google ML Kit Text Recognition** | 專有／封閉二進位／GMS | **不相容（明確拒用）** | 違反 `NOTICE` 零專有 GMS 二進位約束及 AGPLv3 第 6 條。 |
| **Tesseract / Tesseract4Android** | Apache-2.0（`chi_tra` 亦同） | 單向相容 | CPU 密集，UIS7862 效能待測；原上游維護趨緩。 |
| **PaddleOCR + Paddle Lite** | Apache-2.0 | 單向相容 | 辨識較快但整合複雜度與體積較高。 |
| **Android 系統內建** | — | 不可行 | 無公開 OCR API。 |

## 4. 隱私最小化與隔離紅線

- 若未來實作 (a) 靜態預覽：純 RAM 處理、預設不留圖、不上傳、不建路線資料庫、撤權／休眠即清空；方向或距離衝突絕不輸出即時轉彎；絕不以 OCR 判定偏航／抵達或覆蓋可信原生通知。
- 目前 `YuaNavAppearanceStore.localOcrExperimental` 預設 `false`，`LOCAL_OCR_EXPERIMENTAL` 在融合層被嚴格隔離。
