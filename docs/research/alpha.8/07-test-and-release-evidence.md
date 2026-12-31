# YuaNav `v0.1.0-alpha.8`｜07. 測試、簽章、安全掃描與發布證據

- **版本**：`v0.1.0-alpha.8`（`versionCode = 8`，`minSdk = 29`，`targetSdk = 37`）
- **基線**：`d52e49d`（Tag `v0.1.0-alpha.7` → `788d7a8` 維持不變）
- **套件**：`com.yuanav.headunit` / `com.yuanav.mobile`（不變）
- **授權**：`AGPL-3.0-only`（保留 `LICENSE`、`NOTICE`、`THIRD_PARTY_LICENSES.md`；**0 新增運行期依賴**）

## 1. 全 14 模組自動化測試與雙端建置

```bash
JAVA_HOME=/data/tools/jdk17 ANDROID_HOME=/data/tools/android-sdk \
  ./gradlew test :headunit:lintVitalRelease :mobile:lintVitalRelease \
  :headunit:assembleRelease :mobile:assembleRelease --no-daemon
```

- **結果**：**`BUILD SUCCESSFUL in 2m 1s`**
- **測試統計**：**`99 / 99` PASS（25 測試套件，0 失敗、0 錯誤、0 略過）**
- **靜態分析**：`:headunit:lintVitalRelease` PASS、`:mobile:lintVitalRelease` PASS
- **測試期間捕獲並修復之真實問題**：
  1. `NavigationGuidanceFusionEngineTest.kt` 巢狀 `@Test` 與重複區域變數 `aaLeft`。
  2. `GoogleMapsNotificationParser.kt` 的 `bestInstructionLine` 誤以非指令摘要「導航中」蓋掉「前往測試目的地甲」，以及 `nextDistM` 未回退同組無衝突主行距離。
  3. `HeadunitGuidanceScroll.onMeasure` 的 `wide` 判定改依實際量測寬高（修 `onConfigurationChanged` 與視窗縮放時序）、`compact` 閾值由 `460dp` 調整為 `520dp` 並加入極窄視窗防裁切壓縮 pass（保 `320×480` @ 200% 字級下箭頭、ETA 與 `btnEndNavigation` 不裁切）。
  4. `HeadunitMainActivity.renderFusedGuidance()` 未比對 `coordinator.snapshot().sessionGeneration == token.coordinatorGeneration`，導致前行程遺留 `ARRIVED` 劫持新行程並隱藏第 2/3 轉彎。
  5. OpenCode 審查 `a420cc9` 揭露之真實 P1/P2 缺陷（`P1-1` 摘要欄位排除、`P1-2` 逐欄 8 行/200 字截斷與獨立 `textLinesTruncated`、`P1-3` 重複 reroute/無 `liveSequence` 邊界、`P2-1` 嚴格 ETA 標籤、`P2-2` `toSnapshot` 指令欄、`P2-3` 排除 `CallStyle` 與移除診斷 `CALL` 類別、`P2-4` 多 key 連續性表保留、`P2-6` 清除 `lastObservedMonotonicBySource`、`P2-7` 同毫秒 arrival tie-break、`P2-8` overlay 執行當下重算、`P2-9` v6→v8 單次原子 `commit()` 與 service-only 啟動遷移）。

## 2. 正式簽章與 Manifest / 安全終檢

| 產物 | 大小 | SHA-256 | V2 簽章憑證 SHA-256 |
| :--- | :---: | :--- | :--- |
| `dist/v0.1.0-alpha.8/yuanav-headunit-v0.1.0-alpha.8-release.apk` | `13,612,449 B` | `ca5e29e4e2b8d1c8f7098afad636500cb200c89f2cef446d0752b00643cdc602` | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` |
| `dist/v0.1.0-alpha.8/yuanav-mobile-v0.1.0-alpha.8-release.apk` | `12,849,254 B` | `a813cbe8bd547b55b8939374a993a33c273f9f55efb4dd0d860ee92c80dd3997` | `E6:D5:86:E1:0A:6D:AE:95:63:8C:57:BD:DB:CB:3A:61:B5:3B:31:0D:EC:77:DA:23:8D:9B:AC:E3:01:28:E9:BD` |
| `dist/v0.1.0-alpha.8/SHA256SUMS.txt` | `216 B` | 上述雙 APK SHA-256 清單 | — |

- **`aapt2 dump xmltree` 權限與元件檢查**：
  - `yuanav-headunit-v0.1.0-alpha.8-release.apk`：僅保留 `NotificationListenerService`；**無 `AccessibilityService`、無 `BIND_ACCESSIBILITY_SERVICE`、無 `mediaProjection`**。
  - `yuanav-mobile-v0.1.0-alpha.8-release.apk`：**無 `AccessibilityService`、無 `mediaProjection`**。
- **APK ZIP 條目掃描**：雙端 `entries=883/881`，`bad=[]`（零 `accessibility`/`keystore`/`signing.properties`/`mlkit`/`tesseract`/`paddle`）。
- **工作樹與文件掃描**：零真實秘密（僅 UI 佔位提示 `github_pat_...` 與 keystore alias 字串）、零真實私密路名（`PRIVATE_STREET_HITS=0`）、零 `/home/` 本機路徑於 `docs/research/alpha.8/`。

## 3. 模擬器、實機與公開匿名下載狀態（誠實區分）

- **API 29 / Android 17 模擬器**：本輪受限於本機無 KVM ACL 與可用 RAM（~3.2 GiB），未重開 TCG 模擬器（避免重演 `alpha.7` 2048MB `system_server` OOM 重啟）；`alpha.8` 模擬器原地升級與截圖誠實標記 **`NOT TESTED`**。
- **Robolectric 多解析度驗證（PASS）**：已實測 `320×480`、`448×720`、`512×800`、`800×480`、`1024×600`、`1280×720`、`1920×720`、`1920×1080` × `100/150/200%` 字級、日夜色票、繁中/簡中/英文、`firstTurnUnavailable` ETA-only、`firstStepIsTextOnly`、≥48dp 觸控目標與 `UNKNOWN` 無假箭頭。
- **使用者實體裝置與道路驗收**：V01–V13 與 HU01–HU03 維持空白 **`NOT TESTED`**。
- **公開 GitHub Prerelease 匿名下載驗證（PASS）**：
  - Release commit：`31ed22fe9d5200dbd08d8cb4a191a0693cf32b02`｜Tag：`v0.1.0-alpha.8`
  - URL：`https://github.com/hmy0901/YuaNav/releases/tag/v0.1.0-alpha.8`（`prerelease=true`, `draft=false`）
  - `env -i curl`（`x-ratelimit-limit: 60`）：Repo API `HTTP 200`、Release API `HTTP 200`、3 資產下載皆 `HTTP 200`、`BYTE_IDENTICAL=YES`、`sha256sum -c` 通過、雙 APK V2 憑證 SHA-256 `e6d586e10a6dae95638c57bddbcb3a61b53b310dec77da238d9bace30128e9bd`。
  - 註：匿名 API/下載驗證不等同實機 App 內 OTA。
