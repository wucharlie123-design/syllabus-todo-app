# SnaPlan 0.11.0：Python 共用核心與安裝更新

App 名稱為 **SnaPlan**，Android versionCode 29。延續公開預覽版的 `com.group7.eventtodo.qa` 與相同簽章；已使用 0.9.0 公開 APK 驗證套件與簽章相容、版本號遞增。覆蓋安裝不需先刪除 App。

## 本次實作

- `planner_views.py`：草稿預設／重複摘要、活動分組與卡片資料、月曆完整日期格、固定週課表的時段與重疊分欄。Kotlin 保留原生視圖、點擊與像素配置。
- `ocr_candidates.py`：保留既有多尺寸候選評分、繁體補強准入、數字保護、區域分組與證據輸出；包含 Android Float 經 JSON 升成 double 後的邊界回歸。沒有更換模型或宣稱提高辨識率。
- `calendar_sync_rules.py`：單向同步預覽與寫入前的來源新鮮度檢查；Calendar Provider 讀寫、所有權比對與實際套件權限仍由 Kotlin 處理。
- `ui_symbols.py`：同一套 24 單位向量圖示指令，Android 快取後以 Canvas 繪製。啟動畫面與桌面圖示資源保留，沒有新增載入延遲。
- 既有雲端請求／回覆格式由 `cloud_events.py` 統一組裝與驗證；金鑰保護、單張圖片同意與 HTTPS 仍留在原生端。這是純格式測試，沒有呼叫付費 API；多模態擴建繼續暫緩。
- 發布工具核對 APK 名稱、套件、簽章、versionCode、SHA-256 與來源提交；遠端附件齊備前維持 Release 草稿。

## 語言比例

`docs/LANGUAGE_REPORT.json` 是本機副檔名／位元組估算，包含測試與 Gradle 啟動腳本。沒有將自寫 Kotlin 標成 generated 或 vendored，也沒有新增排除規則來改變比例。GitHub Languages API 及預設分支的 Linguist 才是遠端結果；網路不可用時不把本機估算冒充 GitHub 數字。

## 驗證

285 項手機 Python 測試、25 項既有桌面回歸通過。Galaxy A51 / Android 13：介面 33 項、主流程 30 項、圖片／提醒 29 項、日曆 24 項、真實日曆 Provider 11 項、啟動 10 項、OCR 規則橋接 9 項、既有雲端格式／同意 11 項通過。

Android APK 與測試套件編譯通過；Lint 0 errors、69 warnings，含既有依賴的 lint API 相容性警告及文字資源警告。部分依賴內建的過期 lint 檢查被工具略過，不代表檢查覆蓋全部 Android 行為。

主流程的活動與重複規則只使用專屬 QA 來源／名稱及指定識別清理。更新前後比對原有 8 筆任務、提醒、外部連結與重複規則，保留原資料；私有資料庫快照不隨來源或 APK 發布。

## 界線

- 單向外部日曆在手機 Provider 的新增、更新、冪等重試、刪除已驗收；Google 伺服器端傳送未獨立驗證。
- 新相機真實拍照、全新安裝權限體驗及最新版背景／重開機提醒的完整人工回歸仍有待驗收；保留先前結果，不冒充本版已重測所有情境。
- 目前沒有新的真實圖片正確率數據，也沒有真人易用性成績。商店上架仍未進行。
- 目前交付的是預覽渠道更新。正式渠道套件與預覽渠道不能互相覆蓋或自動合併資料。

## 維護命令

```bash
python3 -m unittest discover -s android_app/tests
python3 android_app/tools/language_report.py --github wucharlie123-design/syllabus-todo-app
python3 android_app/tools/prepare_release.py --help
```

下載新版 APK 後直接安裝；不要先解除安裝。正式發布狀態以 GitHub Releases 實際附件為準。
