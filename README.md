# SnaPlan

把活動海報、傳單或文字整理成可確認、可修改的待辦與行事曆，適用一般活動，沒有課程大綱限制。

Android 最新來源版本 **0.11.0（versionCode 29）**。App 顯示名稱統一為 **SnaPlan**；本次延續已發布的獨立測試渠道 `com.group7.eventtodo.qa`，保留相同簽章與資料庫，以便覆蓋更新。名稱確定不代表所有延伸功能已完成驗收。

- [手機操作與版本說明](android_app/README.md)
- [下載頁與更新方式](https://github.com/wucharlie123-design/syllabus-todo-app/releases)（以 Release 實際已發布版本為準）
- [0.11.0 架構與驗收界線](android_app/docs/RELEASE_0_11_0.md)
- [外部行事曆與單向同步](android_app/docs/EXTERNAL_CALENDAR.md)

手機功能包括圖片／拍照與框選、離線 OCR、草稿核對、單次及重複活動、本地資料、月曆、固定七欄週課表、撞期優先、受限對話操作與提醒。外部日曆採 **SnaPlan → 手機／Google 日曆**的確認式單向同步，另有 `.ics` 儲存與分享。

Python 負責事件解析、日期、驗證、SQLite、重複展開、衝突與對話規則，也負責草稿／月曆／週排程顯示資料、OCR 候選規則與共用圖示指令。Kotlin 負責原生畫面、相機與 OCR 引擎、Canvas、通知、金鑰儲存及 Calendar Provider。

本地語言比例報告：`python3 android_app/tools/language_report.py`。這是估算，包含測試和 Gradle 腳本；GitHub 語言列以預設分支的 Linguist 統計為準。

---

# 歷史桌面原型說明

## Android 手機 MVP

手機版專案位於 [`android_app/`](android_app/README.md)。它會在手機上執行離線 OCR 與 Python 事件解析，提供拍照／選圖、草稿確認、待辦管理及 Android 系統提醒；不需要連接 Mac 或 Ollama。

請以手機版的 [README](android_app/README.md)、[實機驗收](android_app/MOBILE_ACCEPTANCE.md) 與 [展示流程](android_app/MOBILE_DEMO.md) 為交付說明。以下桌面版保留作先前原型與比較，不等同於手機部署。

已驗收的 **Mac 桌面 MVP**：圖片匯入 → 本地模型辨識 → 人工確認草稿 → SQLite 任務清單 → 編輯／完成／刪除 → App 內提醒。

桌面原型本身不包含 Android App 或 App 關閉時的背景系統通知；手機功能請使用上方 android_app 專案。

## 環境

已測環境：Apple Silicon Mac、8 GB RAM、Python 3.12、Ollama `qwen2.5vl:3b`。
Python 程式使用標準函式庫；Python 安裝需包含 Tkinter。

## 啟動

先安裝並開啟 [Ollama](https://ollama.com/download)，下載模型：

```bash
ollama pull qwen2.5vl:3b
```

第一次下載需要網路，模型下載完成後核心辨識可在本機執行。完整斷網情境仍需另行驗證，未列入本次人工驗收。

在專案根目錄執行：

```bash
python3 -m venv .venv
source .venv/bin/activate
python -m tkinter
```

確認 Tkinter 測試視窗可開啟後關閉，再執行：

```bash
python main_ui.py
```

若 `python -m tkinter` 報缺少 `_tkinter`，請使用包含 Tkinter 的 Python 安裝；建立 venv 不會補裝缺少的標準函式庫元件。
亦可使用 `run_desktop.command`（會優先使用開發者原有 AI 專案環境，否則使用 `python3`）。

## 使用

1. 按「匯入圖片」，選擇 PNG／JPG／JPEG。辨識在背景執行。
2. 查看原圖，修正草稿，略過多餘活動。缺少年份的日期只是推定。
3. 勾選確認後儲存；日期不完整時不可存成今天。
4. 多日活動需填結束日期及重複規則，明確勾選展開為單日任務。
5. 選取任務後可編輯、切換完成狀態或刪除。修改時間會取消舊提醒，需重新設定。
6. 按「設定提醒」，或用「10秒後測試提醒」快速展示。
7. 提醒須保持 App 開啟；關閉或休眠期間不會跳出，重開或喚醒後補提醒。

## 驗證

```bash
python -m unittest test_desktop_flow test_desktop_reminders -v
```

25項無介面測試通過。涵蓋欄位驗證、資料持久化、多日任務、交易回復、任務編輯、提醒更新／取消／補顯示；模型回應使用模擬資料，不代表真實模型準確度測試。

使用者已在 Mac 完成人工驗收：圖片辨識、草稿確認儲存、略過多餘活動、重開資料保留、完成狀態切換、任務編輯及10秒提醒彈窗。

## 資料與限制

- 正式資料：專案根目錄 `offline_assistant.db`，含任務與提醒。
- 原始模型輸出：`integration_results/`；程式更新備份：`backups/`。
- 這些本機檔案與虛擬環境已設為 Git 忽略，請勿加入共用版本。
- 一次開啟一個 App，避免同一提醒被不同視窗重複顯示。
- 模型可能多抓活動、漏抓每週規則、讀錯文字；必須人工確認。
- 只有兩張開發圖片，尚無一般準確率、手機部署與效能保證。
- 衝堂偵測、外部日曆同步及手機通知不包含在這版。

詳細操作見 [DESKTOP_FLOW.md](DESKTOP_FLOW.md)，展示流程見 [MVP_DEMO.md](MVP_DEMO.md)。
