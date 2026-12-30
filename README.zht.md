<p align="center"><img src="src/main/resources/META-INF/pluginIcon.svg" width="80" height="80" alt="Bloodwing 標誌"></p>

<h1 align="center">Bloodwing</h1>

<p align="center">在 JetBrains IDE 中為 <a href="https://github.com/anomalyco/blood">Blood</a> 提供程式碼補全、型別提示與格式化功能。</p>

<p align="center"><a href="https://github.com/uniquejava/Bloodwing/releases/latest">下載外掛程式</a> · <a href="CHANGELOG.md">更新紀錄</a> · <a href="CONTRIBUTING.md">參與貢獻</a></p>

<p align="center">
  <a href="README.md">English</a> |
  <a href="README.zh-CN.md">简体中文</a> |
  <a href="README.zht.md">繁體中文</a>
</p>

![IntelliJ IDEA 中 main 左側的綠色執行按鈕、帶有 @derive(std.Show) 的 Item 結構體、型別提示與 sout 補全選單](docs/images/bloodwing.png)

## 安裝

1. 從[最新發行版本](https://github.com/uniquejava/Bloodwing/releases/latest)下載 `Bloodwing-*.zip`，無須解壓縮。
2. 如果已安裝原版 **Blood** 外掛程式，或是沿用相同外掛程式 ID 的早期 Bloodwing 版本，請先解除安裝。
3. 開啟 **Settings → Plugins → ⚙ → Install Plugin from Disk**，選取下載的 ZIP 檔案。

## 編輯 Blood 程式碼

無須安裝 Blood 工具鏈即可使用下列功能。

- 在同一個套件與命名空間中，跨檔案補全名稱與成員。試著在[小店範例](test-project/src/shop_tests.blood)中輸入 `cart[0].`，查看可用的成員。
- 輸入 `(` 或接受函式呼叫的補全建議後，**Parameter Info** 會醒目標示目前的參數。在 `Line.new("tea", 2)` 中，當游標移過逗號，標示就會從 `move sku: str` 切換到 `qty: u64`。選擇 **View → Parameter Info** 可再次開啟提示。在程式碼補全設定中啟用 **Show full method signatures**，還能看到函式名稱、回傳型別，以及明確宣告的 `needs` 和 `fails` 子句。
- 輸入 `Shipment {` 後，按 Tab 接受 **Fill required fields**，一次補齊必填欄位。再按 Tab 即可逐一填入欄位值，系統會略過有預設值的欄位。若只想補全一個欄位，直接輸入欄位名稱的前幾個字元即可。
- 在 `let` 宣告的變數旁查看推斷出的型別。
- 在檔案最外層輸入 `main`，按 Tab 產生進入點函式。在函式內輸入 `sout` 可輸出一行文字，若不想在結尾換行，則用 `soutn`。
- 透過語法上色辨識巢狀字串插值，並使用 **Reformat Code** 格式化選取的程式碼或整份檔案。

若要使用診斷、滑鼠懸停提示與程式碼導覽功能，請安裝 Blood 工具鏈。在支援 LSP 的 IDE 中開啟受信任的專案後，只要開啟 Blood 套件中的 `.blood` 檔案，Bloodwing 就會自動啟動 `blood lsp`。

## 執行 Blood 程式

安裝 Blood 工具鏈並開啟受信任的專案後，在工具列選擇 **Current File**，按一下 **Run** 即可執行目前的檔案。若要執行特定的進入點，請按一下 `main` 左側的綠色三角形，再選擇 **Run**。你可以在 Run 工具視窗中查看輸出、停止程式或重新執行。

綠色三角形預設會沿用 IDE 的執行組態設定。若要讓工具列保留 **Current File** 或手動選取的組態，請在 **Settings → Languages & Frameworks → Blood** 勾選 **Keep toolbar selection when running from the gutter**。這個選項適用於目前 IDE 中的所有專案，且只影響 Blood。

開啟[小店範例](test-project/src/shop.blood)試試看。兩種方式都會在套件目錄中執行 `blood run shop.main`。如果套件中的同一份檔案有多個進入點，請按一下目標函式旁的三角形。執行獨立指令稿時，Bloodwing 會將指令稿路徑傳給 `blood run`。

若要執行單一測試，請按一下套件原始碼中 `test` 左側的綠色三角形。試試 [shop_tests.blood](test-project/src/shop_tests.blood) 的「too many is refused」，Run 工具視窗應顯示 `picked=1`。測試改名後，再按一次綠色三角形即可使用新名稱執行。

在套件原始碼編輯器中按右鍵，選擇 **Run Related Tests**，Blood 會選出與目前檔案相關的測試，包括其他檔案中的測試。可以用 [prices.blood](test-project/src/prices.blood) 試試。選擇 **Run All Package Tests** 只會執行目前檔案所屬套件的全部測試，即使工作區中還有其他套件。

Run 工具視窗依命名空間顯示測試。選取測試可查看輸出、快取狀態或略過原因。按兩下失敗的測試可跳至斷言，按一下 **Rerun Failed Tests** 只會重新執行本次失敗的測試。

## 開發

歡迎提交 Issue 和 PR。你可以[回報問題](https://github.com/uniquejava/Bloodwing/issues/new)、[試用範例專案](CONTRIBUTING.md#try-the-shop-example)，或閱讀簡體中文的[架構指南](docs/architecture.zh-CN.md)和[開發藍圖](docs/roadmap.zh-CN.md)。

GitHub 與 JetBrains Marketplace 的發布流程請參閱[發布指南](CONTRIBUTING.md#releasing)。

## 致謝與授權條款

Bloodwing 以 Mike Hartington 的 [idea-blood](https://github.com/mhartington/idea-blood) 為基礎開發，採用 [MIT 授權條款](LICENSE)。
