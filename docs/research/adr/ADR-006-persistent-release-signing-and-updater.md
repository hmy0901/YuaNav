# ADR-006：持久 Release 簽章配置與 Private GitHub 共享更新模組（`:updater`）

- **狀態**：已核准（Accepted）
- **日期**：2026-12-27

## 1. 背景
alpha.1 兩支 APK 使用 Android 開發簽章（`~/.android/debug.keystore`），無法作為長期正式升級憑證。alpha.2 需建立由使用者掌控的持久 Release Keystore，並為 `mobile` 與 `headunit` 提供共用的 Private GitHub Release 更新檢查與安全驗證機制（支援 Stable / Beta 頻道，預設不自動安裝）。

## 2. 決策
### 2.1 持久 Release 簽章與一次性遷移
1. 於倉庫外部受限目錄 `/home/mikeyuan/.yuanav-signing/`（目錄權限 `0700`、檔案權限 `0600`）建立持久 RSA-4096（效期 25 年）Release Keystore `yuanav-release.jks` 及不入版控之 `signing.properties`。
2. `headunit/build.gradle.kts` 與 `mobile/build.gradle.kts` 均維持既有 `applicationId`（`com.yuanav.headunit`、`com.yuanav.mobile`），將 `versionCode` 升至 `2`、`versionName` 升至 `"0.1.0-alpha.2"`，並由外部環境變數或 `signing.properties` 載入 Release 簽章；嚴禁將 keystore、密碼或 token 寫入倉庫、APK 或日誌。
3. **一次性過渡誠實揭露**：
   - 因 Android 禁止以不同憑證直接覆蓋已安裝之 alpha.1 debug APK，發布時同時提供：
     - **正式持久簽章包**（`*-release.apk`，日後所有 `alpha.3+ / beta / stable` 皆可原地升級並保留配對與設定；自 alpha.1 debug 升級須先手動解除安裝 alpha.1，並於文件明確告知本地資料會重置）。
     - **開發簽章過渡包**（`*-debug-transition.apk`，沿用同把本機 `debug.keystore` 指紋供測試原地覆蓋，但明確標示非長期正式簽章）。

### 2.2 新增共享模組 `:updater`（Android Library）
依架構規範「如確有需要可增設模組，必須提交 ADR 並維持相容」，新增 `:updater` 模組供 `mobile` 與 `headunit` 共用，保留原有全部 11 個模組不變（共 12 個模組）：
1. **最小權限 Private GitHub 存取**：
   - 支援使用者自備唯讀 Fine-grained PAT（僅 `Contents: Read` 或 `Metadata: Read`），以 **Android Keystore AES-256-GCM** 加密保存、可一鍵撤銷，絕不硬編碼或寫入 log。
   - 無 PAT 時清楚提示使用者手動至 Private GitHub Release 下載，絕不將倉庫改為 Public。
2. **語意版本（SemVer）與頻道篩選**：
   - 支援 **Stable**（僅非 prerelease 正式版）與 **Beta**（包含 `alpha`、`beta`、`rc` 與 `stable`，清楚標示測試版）。
   - 嚴格實作 SemVer 2.0 排序比較，結合本地 `versionCode` 與版本號防降級。
3. **端對端下載與完整性／簽章驗證**：
   - 透過 GitHub REST API `/repos/hmy0901/YuaNav/releases/assets/{id}` 搭配 `Accept: application/octet-stream` 與 `Authorization: Bearer` 下載；實作跨主機重導（例如轉址至 `objects.githubusercontent.com`）時自動剝除 `Authorization` 標頭以防外洩並避免 S3 400 拒絕。
   - 強制 HTTPS/TLS、逾時與使用者可取消下載，支援進度回報與失敗清理。
   - 同時抓取同版本之 `SHA256SUMS.txt` 資產比對下載 APK 的真實 SHA-256（若缺校驗檔或不一致即拒絕安裝）。
   - 使用 Android `PackageManager.getPackageArchiveInfo`（`GET_SIGNING_CERTIFICATES`）檢查下載 APK 的 **`applicationId` 相符、`versionCode` 嚴格大於現裝版、以及憑證 SHA-256 指紋與目前安裝之 App 完全一致**——直接擋下錯誤套件、降級或 debug/release 跨簽章衝突！
4. **安全駕駛與官方安裝**：
   - 導航進行中自動延後／禁止彈出更新提示；僅由使用者主動確認後透過 `FileProvider` + `Intent.ACTION_VIEW`（官方 Android 安裝確認畫面）安裝，免 Root、免 ADB、不繞過未知來源安裝限制。

## 3. 後果
- 正面：自 alpha.2 release 版起，後續全系列版本均可透過 App 內安全驗證並原地升級，完整保留已配對車機與設定。
- 負面：使用者須為 Private 倉庫自行建立一把唯讀 PAT（或改採手動下載），且從 alpha.1 debug 切換到 alpha.2 release 需進行一次手動卸載重裝。
