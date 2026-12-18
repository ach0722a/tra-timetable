# TDX 金鑰申請與設定（主人要做的步驟）

App 的正式時刻、票價、即時誤點都來自交通部「TDX 運輸資料流通服務平臺」台鐵 v3 API。
**TDX 不開放免金鑰呼叫**（2026-12-18 實測：未帶 token 的 v2、v3 台鐵 API 都回 `401 Valid API Key Required`），
所以沒填金鑰時 App 會自動改用「示範資料」（站名真實、時刻與誤點為模擬，畫面上會有黃色提示）。

## 1. 註冊 TDX 會員（免費）

1. 用瀏覽器開 <https://tdx.transportdata.tw/>，右上角「註冊」。
2. 選「一般會員」，填 Email、密碼與基本資料，送出。
3. 到信箱點驗證信連結完成啟用（有時要等幾分鐘，記得看垃圾信件匣）。

## 2. 取得 Client ID / Client Secret

1. 登入 TDX 後，進「會員中心」→「資料服務」→「API 金鑰」。
2. 系統通常已經建好一組預設金鑰；沒有的話按「新增金鑰」。
3. 會看到兩個值：
   - **Client Id**（像 `xxxxxxxx-xxxxxxxx-xxxx-xxxx`）
   - **Client Secret**（一串英數字，按「顯示」或複製圖示取得）

> 這兩個值等同帳號密碼，不要貼到聊天、截圖或上傳到任何地方。

## 3. 把金鑰交給 App（兩種方式擇一）

### A. 開發機建置時注入（目前使用的方式）

1. 在 Windows「認證管理員」→「Windows 認證」→「新增一般認證」：
   - 網際網路或網路位址：`tdx/api`
   - 使用者名稱：TDX 的 **Client Id**
   - 密碼：TDX 的 **Client Secret**
2. 在專案根目錄執行（腳本只寫檔、不會印出任何金鑰內容）：
   ```
   powershell -ExecutionPolicy Bypass -File scripts\tdx-local-properties.ps1
   ```
   會在 `local.properties` 寫入 `TDX_CLIENT_ID`、`TDX_CLIENT_SECRET`（此檔在 `.gitignore`，不會進 git）。
3. `./gradlew assembleDebug -Ptdx.embed=true`（預設即為 true）時由 Gradle 讀 `local.properties`，以 `BuildConfig` 注入 App（內建金鑰）。
4. 主人已決定交付的 APK 內建金鑰，檔名標示 `keyed`（例如 `火車_台鐵時刻表-keyed-2026-12-18.apk`），
   **只能放在主人的私人雲端資料夾**，不能放 GitHub 或任何公開地方（APK 解開就看得到 BuildConfig 內容）。
   需要不含金鑰的 APK 時用 `./gradlew assembleDebug -Ptdx.embed=false`。

### B. 在手機 App 內輸入

1. 開「火車_台鐵時刻表」→ 首頁右上角 ⚙「設定」。
2. 在「TDX API 金鑰」貼上 Client ID 與 Client Secret → 按「儲存」。
3. App 用 Android Keystore 的 AES-256-GCM 金鑰加密後存在本機（DataStore），不寫 log、不進雲端備份；
   之後立刻下載車站與今天／明天的時刻表，並每天背景自動更新一次（離線也能查）。
4. 設定頁輸入的金鑰優先於建置時注入的金鑰；按「刪除設定頁金鑰」可移除。

App 頂端會顯示目前來源：「TDX（建置內建金鑰）」、「TDX（設定頁金鑰）」或「示範資料」。

## 呼叫額度（重要）

實測這個帳號的回應標頭是 `X-RateLimit-Limit-Minute: 5`：**每分鐘只能呼叫 5 次**（開發機、模擬器、主人手機共用同一把金鑰）。App 透過內建資料與優先佇列大幅降低 API 消耗：

- **Token 快取**：TDX token 有效 24 小時，快取到過期前 10 分鐘；API 回 401 時重新取 token 並只重試一次。
- **優先佇列（`RequestQueue`）**：所有 TDX 請求共用每分鐘 5 次限流器，依優先度排隊：`LIVE`（即時動態）＞ `TIMETABLE`（使用者觸發的當日時刻表）＞ `FARE`（票價補查）＞ `BACKGROUND`（背景預抓／同步）。遇到 429 時依退避策略延後重試，畫面不中斷。
- **冷啟動零等待**：APK 內建車站清單（245 站）、定期時刻表與全網票價表（詳見下方「內建靜態資料」），首次開啟立刻可選站與查車，背景再排隊抓當日實際時刻表，不搶額度、絕不因 429 顯示錯誤或「今日已無班次」。
- **車站看板、轉乘規劃**全部使用本機時刻表計算，不額外呼叫 API。

## 輪詢與背景排程頻率

所有週期性呼叫都刻意壓低，遠低於每分鐘 5 次上限（合計最高約 **0.50–0.67 次／分鐘**）：

| 項目 | 觸發條件與頻率 | 單次 TDX 呼叫次數 | 備註 |
| --- | --- | --- | --- |
| 即時動態（`TrainLiveBoard`） | **僅前景 live 頁面**（結果頁、班次詳情、車站看板、即時地圖）每 **90 秒** | 1 次（全台一次取回，約 54 KB） | 首頁、設定頁、我的最愛與非搭乘中背景皆為 0 呼叫 |
| 搭乘中模式（`RidingForegroundService`） | 僅上車追蹤期間每 **90 秒** | 1 次（與前景共用 90 秒快取） | 取得新資料後順帶用本機快取更新桌面 Widget（**0 額外呼叫**）；到站／離線／手動結束即完全關閉服務 |
| 桌面 Widget 動態更新（`WidgetRefreshScheduler`） | 平常省電每 **15 分鐘**；下一班車 **25 分鐘內發車**（含誤點尚未開出）自動切換為每 **2 分鐘**；搭乘中由前景服務同步 | 最多 1 次（快開時每 2 分鐘，搭乘中 0 額外呼叫） | 桌面未放置 Widget 時為 0 呼叫；25 分鐘視窗結束立刻降回 15 分鐘；時刻表與票價讀本機 |
| 自動偵測上車（`AutoBoardingMonitorWorker`） | 選配（預設關閉）；僅在候選車次**開車前後 15 分鐘且距出發站 ≤ 500 m** 才短暫每 45 秒取大約位置（最多 4 次） | 偵測到移動 > 30 km/h 時才抓 1 次即時動態 | 使用 `ACCESS_COARSE_LOCATION`（非高精度 GPS）；所有座標僅本機記憶體計算、絕不上傳或寫入 log |
| 每日時刻表同步（`DailySyncWorker`） | 每天 1 次（首次安裝延遲 6 小時） | 2 次（今天＋明天） | 並清除前天以前過期快取 |
| 每週靜態同步（`WeeklySyncWorker`） | 每 7 天 1 次（首次安裝延遲 7 天） | 2 次（車站＋定期時刻表） | 覆寫至 `filesDir/tdx/`，第一週用 APK 內建版 |
| 每月票價同步（`MonthlyFareWorker`） | 每 30 天 1 次（首次安裝延遲 30 天） | 1–6 次（常用路線＋前 5 筆歷史） | 全網票價已內建於 APK，本機快取有效期 1 年 |

### 實際耗電估計（以常見 4,500–5,000 mAh 手機估計）

- **平常未搭車（待機／非發車視窗）**：**約 0% 額外耗電**（無定位監聽、無前景服務，Widget 僅 15 分鐘更新一次或無 Widget 時 0 喚醒）。
- **搭車前 25 分鐘（Widget 快刷模式＋選配自動偵測上車）**：
  - 網路：每 2 分鐘抓 1 次 ~54 KB `TrainLiveBoard`（共約 12 次、總流量 < 0.7 MB），行動網路短喚醒約 **0.15–0.25%** 電量。
  - 大約位置（若開啟自動偵測）：僅在車站 500 m 內短暫取 2–5 次 `COARSE` 基地台／Wi-Fi 粗略定位（不開高精度 GPS），耗電 **< 0.05%**。
- **單趟 1–2 小時搭乘中全程（常駐通知＋Widget 同步）**：
  - 網路：每 90 秒 1 次 ~54 KB `TrainLiveBoard`（1 小時約 40 次、2 小時約 80 次，總流量約 2–4 MB），搭配行動網路射頻尾端耗電，約 **0.6%–1.2%（1 小時）**／**1.2%–2.2%（2 小時）**。
  - 若同時開啟自動偵測的粗略離線監測（每 90 秒 1 次 `COARSE`、非 GPS）：額外增加 **< 0.2%–0.3%**。
  - **總計單趟 1–2 小時搭乘全程約耗電 0.8%–2.5%**（約一般螢幕亮起滑手機 5–10 分鐘的電量），且下車／到站／結束後立刻關閉服務與釋放定位，絕無常駐背景耗電。

## 內建靜態資料與 ODFare 實測數據

為避免冷啟動與日常查價吃光配額，專案在 `app/src/main/assets/tdx/` 打包了公開靜態資料（不含任何金鑰）：

- `stations.json`：全台 **245 站**（站碼、中英文站名、座標、縣市與所屬路線）。
- `general_timetable.json`：定期時刻表（`GeneralTrainTimetable` 精簡格式，作為當日時刻表尚未抓到時的備援）。
- `fares.json`：全網票價表（約 **978 KB**，收錄 57,841 組起訖站的自強／莒光／區間票價）。
- `meta.json`：資料版本與生效日期中繼檔。

### ODFare 全表實測結果

實測 `GET /api/basic/v3/Rail/TRA/ODFare?$format=JSON` 發現 TDX 端會**忽略 `$top`、`$skip`、`$filter`、`$count`**，一次直接回傳整張全網票價表，**不需要分頁**：

- 回應大小：gzip 壓縮 **17,263,766 B**（約 16.5 MB）、未壓縮 **658,633,152 B**（約 628 MB）
- 資料量：**1,034,100 筆**原始票價紀錄、涵蓋 **241 個起站**、**57,841 組起訖站**
- 資料版本：`SrcVersion = PTX票價檔2026-10-04`
- 經 `scripts/compact-tdx-assets.py` 壓縮為每組起訖站三種車種（自強／莒光／區間）後，打包成 `app/src/main/assets/tdx/fares.json` 僅約 **978 KB**（978,522 B）

### 更新內建資料（`scripts/fetch-tdx-assets.ps1`）

如需重新抓取最新公開靜態資料並更新 APK 內建 assets（共 5 次 API 呼叫，預設每次間隔 15 秒，遇 429 自動等 30 秒重試）：

```powershell
# 執行前請先關掉模擬器上的 App，避免共用額度撞 429
powershell -ExecutionPolicy Bypass -File scripts\fetch-tdx-assets.ps1
```

腳本會從 Windows 認證管理員 `tdx/api` 取用金鑰（不印出金鑰或 token），依序下載 `Station`、`StationOfLine`、`Line`、`GeneralTrainTimetable`、`ODFare`，並自動呼叫 `scripts/compact-tdx-assets.py` 產出精簡檔案至 `app/src/main/assets/tdx/`。

## 開發與測試配額守則

因為開發機、模擬器與主人手機共用每分鐘 5 次的 TDX 額度，開發與測試必須遵守以下規則：

1. **單元測試**：一律使用 `MockWebServer` 與本機測試資料，嚴禁連向真實 TDX API。
2. **模擬器開發／UI 驗證**：預設使用離線建置旗標，不消耗真實配額：
   - `-Ptdx.fake=429`：假 TDX，所有 API 回 429（不連網），用來驗證限流降級與冷啟動零報錯。
   - `-Ptdx.fake=replay`：假 TDX，回放內建／錄製資料（不連網），搭配 `adb logcat -s TdxCalls` 統計 API 呼叫次數。
   - `-Ptdx.mock=true`：強制使用內建 `MockDataSource` 示範資料。
3. **真實金鑰實測**：只在最後驗收時進行 1 次（建置 `-Ptdx.embed=true`、不帶 fake/mock 參數），清資料首開驗證完畢後**立刻執行 `adb shell am force-stop dev.railpal`**，絕不可把連著真實金鑰的 App 留在模擬器背景持續輪詢。

## 會用到的 TDX API

| 功能 | API |
| --- | --- |
| 取得 token | `POST https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token`（client_credentials） |
| 車站（與路線對照） | `GET /api/basic/v3/Rail/TRA/Station`、`StationOfLine`、`Line` |
| 定期時刻表 | `GET /api/basic/v3/Rail/TRA/GeneralTrainTimetable` |
| 每日時刻表（全部車次） | `GET /api/basic/v3/Rail/TRA/DailyTrainTimetable/TrainDate/{yyyy-MM-dd}` |
| 即時位置／誤點 | `GET /api/basic/v3/Rail/TRA/TrainLiveBoard` |
| 起訖站票價（全表／單組） | `GET /api/basic/v3/Rail/TRA/ODFare`、`GET /api/basic/v3/Rail/TRA/ODFare/{起站}/to/{迄站}` |

車站看板、即時地圖分別使用本機時刻表與 `TrainLiveBoard`，不額外呼叫其他 API。
