# 火車_台鐵時刻表（台鐵時刻查詢，自用、無廣告）

本機 repo，未經主人同意不推遠端。

Android（Kotlin + Jetpack Compose + Material 3 + Glance）。無廣告、無付費牆、無追蹤或 analytics SDK。圖示、配色、名稱皆為自行設計。

## 功能
- 首頁：出發／抵達大按鈕＋對調、日期時間＋「現在」、三個切換（出發／抵達時間、車種：全部／對號／區間、直達／含轉乘）、查詢鈕；
  下方「查詢車次」「查詢車站」（到離站看板）「即時地圖」；常用路線（預設釘選 新竹 → 花壇）顯示下一班與誤點；搜尋歷史（保留 100 筆，可單筆刪除或全部清除）
- 結果頁：標題「起站 → 迄站」，右上即時地圖／加入常用路線／篩選；每列車種＋車次、出發 → 抵達、行駛時間、即時狀態（準點（綠字）、晚 N 分（紅字）、已過站／已開出（整列灰色））、票價（快取優先，沒有時顯示「查價中」並在背景補上）；
  自動捲到最接近現在的班次、已開出的灰掉；右下分享鈕分享班次文字
- 轉乘：沒有直達或直達明顯較慢時給一次／兩次轉乘（RAPTOR 演算法，含轉乘站與等待時間；最短轉乘 5 分，大站 6–7 分，可調）
- 班次詳情：停靠站、表定與推估時刻、列車目前位置；誤點可能趕不上轉乘時提醒
- 車站看板：該站今日所有到離站班次＋即時誤點；即時地圖：依車站座標畫全台示意圖，標出行駛中列車與誤點程度
- 桌面 Widget（Glance）：常用路線接下來 3 班與誤點
- 訂票：開官方「台鐵e訂通」（`tw.gov.tra.twtraffic`），未安裝則開臺鐵官網訂票頁
- 摺疊機：窄螢幕單欄；展開（寬度 ≥ 600dp）時左列表、右詳情雙欄

## 資料
- 交通部 TDX 台鐵 v3 API。金鑰設定、額度（每分鐘 5 次）與快取策略見 [docs/TDX-setup.md](docs/TDX-setup.md)
- 沒金鑰時用示範資料（`MockDataSource`，真實站名與座標、模擬時刻），與 TDX 共用 `TraDataSource` 介面
- 時刻表以 Room 快取，WorkManager 每日更新今天＋明天；網路失敗時改用快取

## 建置
```
powershell -ExecutionPolicy Bypass -File scripts\tdx-local-properties.ps1   # 從認證管理員 tdx/api 寫入 local.properties
./gradlew test                                  # 單元測試
./gradlew assembleDebug -Ptdx.embed=true        # 內建金鑰（預設即為 true；APK 只放私人雲端資料夾，不上 GitHub 或任何公開處）
./gradlew assembleDebug -Ptdx.embed=false       # 不含金鑰
```
