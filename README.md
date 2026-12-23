# 火車_台鐵時刻表（台鐵時刻查詢，自用、無廣告）

本機 repo，未經主人同意不推遠端。

Android（Kotlin + Jetpack Compose + Material 3 + Glance）。無廣告、無付費牆、無追蹤或 analytics SDK。圖示、配色、名稱皆為自行設計。

## 功能
- 首頁：淺色青綠主題（並支援系統深色／手動切換）；出發／抵達大按鈕＋對調、日期時間＋「現在」、三個切換（出發／抵達時間、車種：全部／對號／區間、直達／含轉乘）、查詢鈕；
  下方「查詢車次」「查詢車站」（到離站看板）「即時地圖」「我的最愛」；常用路線（預設 新竹 → 花壇）即時顯示下一班；搜尋歷史（保留 100 筆，可單筆刪除或全部清除）
- 兩欄選站畫面：左側縣市／「★ 常用」分組，右側該區車站清單（可釘選常用車站，預設 新竹、花壇、彰化）並支援搜尋
- 我的最愛：分為「路線」與「車次」兩個區塊；路線支援拖曳排序與桌面 Widget 顯示規則設定，車次顯示今日發車／誤點（當天未開行顯示「今日未行駛」）；結果頁與詳情頁皆可一鍵收藏路線或特定車次
- 結果頁：標題「起站 → 迄站」，右上即時地圖／加入最愛／篩選；每列車種＋車次、出發 → 抵達、行駛時間、即時狀態（準點（綠字）、晚 N 分（紅字）、已過站／已開出（整列灰色））、票價（內建全網票價表＋本機快取即時顯示）、每列可一鍵加入最愛車次；
  自動捲到最接近現在的班次、已開出的灰掉；右下分享鈕分享班次文字
- 轉乘：沒有直達或直達明顯較慢時給一次／兩次轉乘（RAPTOR 演算法，含轉乘站與等待時間；最短轉乘 5 分，大站 6–7 分，可調）
- 班次詳情：停靠站、表定與推估時刻、列車目前位置、可收藏特定車次；誤點可能趕不上轉乘時提醒
- 車站看板：該站今日所有到離站班次＋即時誤點；即時地圖：依車站座標畫全台示意圖，標出行駛中列車與誤點程度
- 桌面 Widget（Glance）：內建 2026–2027 政府辦公日曆表（含補班日、連假與跨年邊界，不含臨時颱風假），支援依「放假前一天／放假最後一天／上班日／總是」規則與自動學習切換路線，同路線優先顯示尚未發車的最愛車次；每日 00:00 與放假狀態改變時以本機資料自動刷新（0 額外 TDX 呼叫），每 15 分鐘最多 1 次即時動態（桌面無 Widget 時 0 呼叫）
- 搭車紀錄：搭乘中到站、或已付款車票過了抵達時間就自動記一筆（設定可關）；看本月／今年／全部總結、手動新增修改刪除、做成直式回顧圖、匯出／匯入 JSON 備份。只存在手機上，不存訂票代碼與定位，0 額外 TDX 呼叫
- 訂票：開官方「台鐵e訂通」（`tw.gov.tra.twtraffic`），未安裝則開臺鐵官網訂票頁
- 摺疊機：窄螢幕單欄；展開（寬度 ≥ 600dp）時左列表、右詳情雙欄

## 資料與限流保護
- 交通部 TDX 台鐵 v3 API。金鑰設定、額度（每分鐘 5 次）、優先佇列、輪詢頻率與開發測試守則見 [docs/TDX-setup.md](docs/TDX-setup.md)
- APK 內建靜態資料（`app/src/main/assets/tdx/`）：全台 **245 站**、定期時刻表、全網 **57,841 組起訖站票價表**（約 978 KB），冷啟動無需等待網路即可選站、查詢與看票價；背景排程每日更新今天＋明天時刻表、每週更新靜態資料、每月更新常用路線票價
- 可用 `powershell -ExecutionPolicy Bypass -File scripts\fetch-tdx-assets.ps1` 重新抓取並壓縮公開內建資料（共 5 次 API 呼叫，不含金鑰）
- 即時動態僅在前景 live 頁面每 90 秒更新，背景 0 呼叫；沒金鑰時自動改用示範資料（`MockDataSource`）

## 建置與測試
```
powershell -ExecutionPolicy Bypass -File scripts\tdx-local-properties.ps1   # 從認證管理員 tdx/api 寫入 local.properties
./gradlew test                                  # 單元測試（MockWebServer，不消耗 TDX 配額）
./gradlew connectedDebugAndroidTest -Ptdx.embed=false -Ptdx.mock=true  # 接模擬器：把各尺寸小工具畫出來，檢查座位等文字沒被切掉
./gradlew assembleDebug -Ptdx.embed=true        # 內建金鑰（預設即為 true；APK 只放私人雲端資料夾，不上 GitHub 或任何公開處）
./gradlew assembleDebug -Ptdx.embed=false       # 不含金鑰
./gradlew assembleDebug -Ptdx.fake=429 -Ptdx.embed=false     # 模擬器測試：假 429 限流（不連網）
./gradlew assembleDebug -Ptdx.fake=replay -Ptdx.embed=false  # 模擬器測試：假回放（不連網，logcat TdxCalls 計數）
./gradlew assembleDebug -Ptdx.mock=true -Ptdx.embed=false    # 模擬器測試：離線示範資料
```
