# ADR-004：自有程式碼 AGPL-3.0-only 與第三方依賴授權合規策略

- **狀態**：已核准（Accepted）
- **日期**：2026-12-26

## 背景
專案規定自有程式碼採 `AGPL-3.0-only`（先核對依賴相容性），第三方資料及 SDK 保留原授權。

## 決策
1. YuaNav 全數自有程式碼採用 **`AGPL-3.0-only`**，於專案根目錄提供完整 GNU AGPLv3 官方授權全文（`LICENSE`），並在原始檔標頭標註 SPDX 識別碼 `SPDX-License-Identifier: AGPL-3.0-only`。
2. **編譯與打包依賴白名單**：所有打包進入 `mobile` 與 `headunit` APK 的第三方程式庫嚴格限於與 AGPL-3.0-only 單向相容之寬鬆開源授權（Apache-2.0、MIT、BSD-2/3-Clause），包含 Kotlin stdlib/coroutines、AndroidX、Material Components 與 OkHttp。
3. **不靜態連結專有二進位 SDK**：核心 APK 不包含 `com.google.android.gms:*`、`maps-sdk` 或 `navigation-sdk` 等專有授權二進位檔，徹底避免 AGPL-3.0-only 與專有程式庫合併散布的授權衝突。與 Google 服務的合法互動透過作業系統公開 Intent、標準 HTTPS（由使用者決定是否填入個人金鑰）與 Android 系統公開介面完成。
4. 產出完整 `THIRD_PARTY_LICENSES.md`，逐項列出所有直接依賴之版本與原授權，並固定版本於 `gradle/libs.versions.toml`。

## 後果
- 正面：授權邊界清晰、零法務模糊地帶、可放心以 `AGPL-3.0-only` 發布。
- 負面：若未來需將專有 Google Navigation SDK 直接編譯進單一 APK，須另建獨立專有外掛模組或由著作權人正式評估 AGPLv3 Section 7 連結例外條款。
