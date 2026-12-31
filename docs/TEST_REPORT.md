# YuaNav 測試與驗收矩陣報告（`v0.1.0-alpha.8`）

> **測試日期**：2026-12-31（+08:00）
> **測試環境**：Debian GNU/Linux 13、Temurin JDK 17、Gradle 9.3.1、AGP 9.1.1、Kotlin 2.2.10、Android SDK 37 / 29、Robolectric 4.14.1。
> **誠實原則**：嚴格區分「Host JVM / Robolectric 自動化測試」、「`alpha.7` Tab S9 實拍回報（3 張照片）」、「本輪未重啟模擬器（`NOT TESTED`）」與「實體 S25 Ultra / Tab S9 / FYT Android 10 車機待測項（`NOT TESTED`）」。

---

## 1. 全 14 模組自動化測試總覽（99 / 99 PASS）

```bash
JAVA_HOME=/data/tools/jdk17 ANDROID_HOME=/data/tools/android-sdk \
  ./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease \
  :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```

- **結果**：**`BUILD SUCCESSFUL in 2m 1s`** — **`99 / 99` PASS（25 套件，0 失敗、0 錯誤、0 略過）**
- 雙端 `lintVitalRelease` PASS、0 新增運行期依賴、雙端正式簽章 V2 指紋一致（`E6:D5:86:...`）。

---

## 2. 任務閘門矩陣（T01–T09 / Dispatch / Safety / Release）

| ID | 項目 | 狀態 | 證據層級與誠實限制 |
| :---: | :--- | :---: | :--- |
| **Dispatch** | 跨 Provider 調度（非 AGY 主導 UI） | **PASS** | 6 / 6 Provider 真實參與（`antigravity`、`codex`、`copilot`、`opencode`、`mistral-vibe`、`kiro`）；UI 提案 A/B、評審與實作全為非 AGY。 |
| **T01** | 完全移除 Maps 無障礙服務 | **PASS（工程） / NOT TESTED（實機升級）** | 雙 APK 零 `AccessibilityService` / `BIND_ACCESSIBILITY_SERVICE`；v6→v8 原子遷移清兩舊鍵、保留 BLE/名稱/設定；保留自身 UI TalkBack。 |
| **T02** | 公開 Maps 路線資料介面研究 | **BLOCKED（active route） / PARTIAL（通知）** | 詳 [01-public-route-data.md](research/alpha.8/01-public-route-data.md)。 |
| **T03** | 通知完整欄位、解析與匿名診斷 | **PARTIAL（工程 PASS） / NOT TESTED（實車）** | 修 `EXTRA_TEXT_LINES`、逐欄截斷、`CallStyle` 排除、嚴格 ETA、新增 SAF 匿名診斷；實機缺口待 E2 匯出定位。 |
| **T04** | 免無障礙本機 OCR / MediaProjection | **RESEARCH ONLY** | 零 `MediaProjection`、明確拒用 ML Kit（[03-local-ocr-and-consent.md](research/alpha.8/03-local-ocr-and-consent.md)）。 |
| **T05** | 導航融合、偏航清除與 ETA-only | **PARTIAL（單元＋Robolectric PASS） / NOT TESTED（實車）** | `firstTurnUnavailable` / `firstStepIsTextOnly`、P2-3 LRU+TTL、P2-4 同簽章恢復、修前行程 `ARRIVED` 劫持。 |
| **T06** | 抵達判定、返回與 P2-1..P2-2 | **PARTIAL（單元 PASS） / NOT TESTED（實車）** | 無壁鐘預檢、重連掃描不寫 live、多 key 連續性、同毫秒 tie-break、overlay 執行當下重算。 |
| **T07** | 車機端原創 UI 全面重製 | **PASS（Robolectric 12 項） / NOT TESTED（實機）** | 寬版 60/40、窄直式、8 解析度 × 3 字級、`UNKNOWN` 無假箭頭、≥48dp 觸控、三語 323 keys 全齊；手機端保留 `alpha.7` UI。 |
| **T08** | 分割左右順序、比例與路名放大 | **BLOCKED（程式控序／比例／獨立路名） / PARTIAL（App Pair 指引）** | 詳 [06-split-and-readability.md](research/alpha.8/06-split-and-readability.md)。 |
| **T09** | BLE / 名稱 / 更新 / 相容回歸 | **PASS（單元／建置） / NOT TESTED（實體混版／OTA）** | Wire v2、名稱同步、匿名更新器、`User-Agent` 對齊 `0.1.0-alpha.8`。 |
| **Safety** | 安全、簽章、依賴與隱私掃描 | **PASS** | 雙 APK `bad=[]`、`PRIVATE_STREET_HITS=0`、零真實秘密。 |

---

## 3. 正式交付產物（`dist/v0.1.0-alpha.8/`）

| 產物 | 大小 | 套件 / 版本 / SDK | 檔案 SHA-256 |
| :--- | :---: | :--- | :--- |
| `yuanav-headunit-v0.1.0-alpha.8-release.apk` | `13,612,449 B` | `com.yuanav.headunit` / `v8` (`0.1.0-alpha.8`) / `minSdk=29`, `targetSdk=37` | `ca5e29e4e2b8d1c8f7098afad636500cb200c89f2cef446d0752b00643cdc602` |
| `yuanav-mobile-v0.1.0-alpha.8-release.apk` | `12,849,254 B` | `com.yuanav.mobile` / `v8` (`0.1.0-alpha.8`) / `minSdk=29`, `targetSdk=37` | `a813cbe8bd547b55b8939374a993a33c273f9f55efb4dd0d860ee92c80dd3997` |
| `SHA256SUMS.txt` | `216 B` | — | 上述雙 APK SHA-256 清單 |
