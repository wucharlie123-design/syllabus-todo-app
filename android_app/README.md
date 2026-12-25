# SnaPlan 0.11.0

本輪將 App 名稱統一為 **SnaPlan**，整理 Python 共用核心，保留既有介面與操作方式，並交付先前的相機退出、提醒設定、啟動畫面、固定週課表及外部日曆更新。

手機新增操作仍須確認草稿；多模態雲端 AI 依使用者要求暫緩，既有自備金鑰的選用入口未新增付費呼叫。即時連續掃描不納入本輪。新版不是所有延伸目標已完工的聲明。

## 安裝與更新

延續公開預覽版的 `com.group7.eventtodo.qa` 套件及簽章，versionCode 提高為 29。安裝新版 APK 可保留原有資料；**不要先解除安裝**。正式渠道 `com.group7.eventtodo` 是另一個套件，不會與測試渠道合併資料。兩種建置的顯示名稱均為 SnaPlan。

下載以 [GitHub Releases](https://github.com/wucharlie123-design/syllabus-todo-app/releases) 中實際發布的附件為準。完整更新說明見 [RELEASE_0_11_0](docs/RELEASE_0_11_0.md)。

## 驗證

```bash
python3 -m unittest discover -s android_app/tests
python3 android_app/tools/language_report.py
```

手機建置在 `android_app` 目錄執行 `./gradlew -PqaApp assembleDebug lintDebug`；原生介面驗收另加 `-PplannerUiTest` 建置測試套件。簽章檔、資料庫、金鑰及使用者圖片均不應提交。

下方為歷史版本紀錄，舊測試結果不等同本版完整驗收。

---

# SnaPlan 0.6.1：Final Demo 驗收版（2026-12-17）

沿用0.6.0操作與版面，修正上午活動結束於中午的時間解析；取消不穩定的第二套整頁 OCR，保留主要多尺寸 OCR 與最多3個小區域的繁體補強。這是效能與穩定性取捨，品質仍以實測紀錄為準。

- 真實海報評估與限制：[evaluation/real_posters/README.md](evaluation/real_posters/README.md)。完整數字見 [docs/TIMELINE_ACCEPTANCE.md](docs/TIMELINE_ACCEPTANCE.md)。
- 五分鐘報告與陌生人試用紀錄：[docs/FINAL_DEMO.md](docs/FINAL_DEMO.md)。
- 架構、費用與分工說明：[docs/TECH_QA.md](docs/TECH_QA.md)。
- `-PqaApp` 建置獨立 QA 套件與測試用 Activity；正式建置不含 QA 入口，請不要把測試包當正式版散布。
- 雲端實際推論與真人易用性測試仍未驗證，不得宣稱全部 timeline 已完成。

以下為歷史版本紀錄。

---

# SnaPlan 0.6.0：離線 OCR＋自備金鑰的選用雲端多模態 AI

拍照或選圖並裁切後，使用者選擇離線OCR或雲端AI。雲端目前串接OpenAI Responses API的圖片輸入及結構化輸出；沒有團隊共用金鑰或App代收費。
使用者需有自己的API金鑰、可使用的看圖模型與API額度。尚未填入真實金鑰做雲端推論驗收；不能把模擬格式測試當作模型準確率。

操作與驗收界線見 BYOK_USAGE.txt。以下保留先前版本說明，歷史測試成果不等於0.6.0的實機驗收。

# SnaPlan 0.5.0 介面更新（2026-11-23）

手機名稱及首頁統一為SnaPlan。新增活動先顯示五個基本欄位，多日／重複與辨識證據收在進階選項；加入待辦後可直接設定提醒。首頁提供待辦／完成篩選及清楚的提醒狀態。沒有新增新手教學流程。

沿用原套件識別及資料格式，可直接更新既有版本並保留活動。核心OCR與解析流程沿用0.4.2。71項測試、編譯、lint與vivo實機主要操作及通知驗證通過，細節和範圍見UI_REFRESH.txt。以下為歷史紀錄。

---

# 0.4.2 地點擷取與選字修正版（2026-11-23）

已更新安裝到vivo。修正「地點 | 名稱」、無冒號、分行地點與地址格式。
新增跨尺寸一致性保護，避免單一補強結果覆寫較一致的中文或刪除中文字。
71項Python測試、手機選字檢查、實際OCR紀錄解析重播、受控圖片回歸通過。
使用者原截圖重新匯入後，地點已自動填入且在草稿畫面確認，詳見LOCATION_FIX.txt。下方版本是歷史紀錄。

---

# 0.4.1 地點擷取修正版（2026-11-23）

補強無冒號／分行地點、場館與教室、分行地址與樓層擷取。
未更換OCR模型，修正的是讀字後的欄位解析。推定與不明地點會顯示核對提示。
69項測試、APK編譯與lint通過。使用者的實際失敗圖片及本版手機操作尚未驗證。
詳見LOCATION_FIX.txt。下方0.4.0及0.3.0是歷史紀錄。

---

# 0.4.0 圖片辨識改善版（2026-11-23）

新增多尺寸ML Kit辨識、Tesseract繁體中文LSTM補強、數字衝突保護與可取消的逾時退回。
離線OCR模型隨APK打包，核心辨識可離線執行。0.6.0為選用雲端辨識新增網路權限。
六張受控合成圖片欄位正確數25/30→29/30，整筆完全正確2/6→5/6；不是一般真實照片準確率。
詳細限制與測試方法見OCR_IMPROVEMENTS.txt，重播工具見evaluation/ocr_benchmark/HOW_TO_RUN.txt。
本版原圖與候選證據記在last_image_ocr.json；人工改字不能算原始OCR成功。

新增依賴：Tesseract4Android4.9.0（JitPack）、tessdata_fast4.1.0的chi_tra及eng模型。
原始碼內含模型與授權，第一次建置需要網路下載套件；手機辨識不需要下載模型。
下方0.3.0與MOBILE_ACCEPTANCE是歷史紀錄，不表示本版重測了所有通知情境。

---

# 0.3.0 評分項目改善版（2026-11-23）

本版以圖片辨識30%、活動資訊15%、待辦修改刪除30%、指定時間通知25%為優先。

- 圖片匯入後可框選辨識區域、旋轉90度；中英文OCR仍使用隨APK打包的ML Kit，沒有宣稱更換模型或訓練。
- 可查看／修正最近一次辨識文字，再重新擷取；此動作不會覆寫已存任務，避免重複儲存。
- 草稿支援日期、時間選擇器與來源文字檢視。
- 改善中文「下午2點半」與AM/PM時間、括號星期辨識；在有明確活動日期時，標示並排除同一行的報名截止日期。
- 清單提供編輯、提醒、刪除按鈕，以及待辦／完成數量；詳細頁顯示來源文字。
- 指定提醒時間提供確認畫面與時區；缺少精準權限時提供設定入口，不會默默把一般排程說成準時排程。
- 通知可點開對應任務；刪除任務時也清除已顯示的相關通知。
- 增加裝置時間／時區改變後重新登記原有提醒（提醒按已選定的絕對時刻保存，不自動跟隨新時區的同一鐘面時間）。

目前驗證：43項Python測試通過；assembleDebug與lintDebug通過（有非阻擋警告）。
既有四個開發案例已重播，並非獨立圖片測試；歷史海報標題OCR誤字仍存在。
本版已完成vivo V2514實機更新、圖片流程、編輯刪除與指定時間通知驗收；標題仍有OCR錯字。詳見GRADING_ACCEPTANCE.txt，下方舊紀錄屬先前版本。

---

# 活動待辦助理：Android 手機 MVP

此資料夾是可獨立開啟、編譯及安裝的 Android 專案；不是桌面程式的網頁或遠端控制畫面。

## 架構

- Kotlin：手機畫面、相簿與相機、內建 ML Kit OCR、Android 鬧鐘與通知。
- Python 3.12（Chaquopy）：OCR文字轉事件草稿、日期／民國換算／年份推定、欄位驗證、SQLite待辦及提醒資料。
- 中英文 OCR 模型與 Python 執行環境隨 APK 打包。執行時不需要 Mac、Ollama 或雲端 API。
- 0.6.0包含網際網路權限供選用雲端AI使用；離線OCR仍可不連網執行。
- 事件理解目前採規則解析，並非將桌面的 Qwen VLM 移植到手機。複雜排版或多活動資訊需人工確認。

## 功能

1. 新增、編輯、完成、刪除與篩選任務。
2. 相簿選圖、呼叫手機相機拍照、貼上活動文字。
3. 圖片OCR後擷取事件、日期、時間與地點，確認後才儲存。
4. 缺少年份依日期與星期推定，明確提示人工確認。
5. 多日活動可限定每週規則，展開成最多366天內的單日任務。
6. 提醒寫入SQLite，再交由Android AlarmManager排程；通知不依賴畫面保持開啟。
7. 通知權限及精準鬧鐘權限設定入口；缺少精準權限時明確提示可能延遲。
8. 支援重開手機、更新App、重開App後恢復未觸發提醒。
9. 修改任務時間或完成／刪除任務會取消舊提醒。

## 裝置與安裝

Android 9（API28）以上，arm64-v8a 或 x86_64。已驗收裝置：vivo X300 Pro V2514、Android16。
以團隊提供的測試APK安裝即可；不必安裝Python或登入帳號。

提醒測試需允許通知，並建議允許「鬧鐘與提醒」的精準權限。系統強制停止App會暫停其鬧鐘，需重新開啟App；清除資料、解除安裝也會刪除任務。此測試版不依賴長駐前景服務。

## 從原始碼建置

使用 Android Studio 開啟本資料夾，不是上層的 Tkinter 桌面專案。

- Android Gradle Plugin 9.5.0，Gradle Wrapper 9.6.0。
- compile SDK37.0，Build Tools36，minSDK28，targetSDK35。
- Chaquopy17.2.0，手機Python3.12。建置電腦也需可用的Python3.12。
- Android Studio內建JDK可用於建置；Java與Kotlin程式碼目標為17。

Mac上可執行：

```bash
python3.12 build_apk.py
```

或在 Android Studio 選 Build APK。若命令列有多個Python版本，可用環境變數 EVENT_TODO_BUILD_PYTHON 指定Python3.12執行檔。

```bash
./gradlew assembleDebug lintDebug
```

輸出：`app/build/outputs/apk/debug/app-debug.apk`。`local.properties`、Gradle快取、APK和簽章檔不應加入Git。

## Python測試

從共用專案根目錄：

```bash
python3 -m unittest discover -s android_app/tests -v
```

這些測試驗證日期擷取、確認後儲存、資料持久化、任務編輯及提醒生命週期，不等於已完成所有手機硬體測試。實機驗收結果另見 MOBILE_ACCEPTANCE.md。

## 辨識品質評估

評估工具與資料收集方法見 [evaluation/README.md](evaluation/README.md)。目前一張既有海報的手機OCR紀錄加上三個人工文字案例，只供開發定位問題，不能作為一般準確率。
0.2.1加入手機辨識耗時紀錄，並修正多活動共用第一筆時間與地點的問題；這些改善不等於已換OCR模型或完成模型訓練。

## 限制

OCR與規則解析可能漏抓、讀錯或多抓活動；需要使用者確認。沒有明確日期時維持空白，不能直接儲存。重複活動編輯以單筆已展開任務為單位。跨日時間須拆成單日任務或手動調整。本版未加入社交共享、日曆同步與自動衝堂分析。
