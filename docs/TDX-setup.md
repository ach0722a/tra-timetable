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

實測這個帳號的回應標頭是 `X-RateLimit-Limit-Minute: 5`：**每分鐘只能呼叫 5 次**（取 token 不算在內的話也很緊）。App 因此：

- token 快取到過期前 10 分鐘（TDX token 有效 24 小時）；API 回 401 時重新取 token 並只重試一次；
- 車站、每日時刻表存在本機資料庫，一天只更新一次；車站看板、轉乘規劃都用本機時刻表計算，不另外呼叫；
- 即時誤點（TrainLiveBoard 一次取回全台）快取 90 秒；
- 票價每組起訖站只打一次 ODFare，寫進本機 30 天快取；查時刻表時只讀快取、立即顯示班次，快取沒有時票價欄先顯示「查價中」，
  在背景補查（本機限流器願意排隊等到下一個一分鐘視窗；被限流或伺服器回 429 時再依 20／40／60 秒排隊重試，不直接放棄），查到後自動更新；
  同一組起訖站同時有多個查詢也只會打一次。常用路線的票價在啟動後背景預先查好。轉乘方案以起訖站票價估算（畫面標「約」），不逐段查價；
- App 內建限流器（每分鐘最多 5 次），一般查詢超過時最多等 20 秒，否則顯示「呼叫次數已達上限，請稍後再試」，查詢會改用快取（票價例外，見上一點）。
- 冷啟動（剛安裝或清除資料）會先用掉車站、今天、明天時刻表、即時動態約 4～5 次，所以第一次查詢的票價大約要 40～60 秒才會補上。

## 會用到的 TDX API

| 功能 | API |
| --- | --- |
| 取得 token | `POST https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token`（client_credentials） |
| 車站 | `GET /api/basic/v3/Rail/TRA/Station` |
| 每日時刻表（全部車次） | `GET /api/basic/v3/Rail/TRA/DailyTrainTimetable/TrainDate/{yyyy-MM-dd}` |
| 即時位置／誤點 | `GET /api/basic/v3/Rail/TRA/TrainLiveBoard` |
| 起訖站票價 | `GET /api/basic/v3/Rail/TRA/ODFare/{起站}/to/{迄站}` |

車站看板、即時地圖分別使用本機時刻表與 TrainLiveBoard，不額外呼叫其他 API。
