# 真實海報實機評估，2026-12-17

六張官方公開海報，人工先標註五欄：標題、日期、開始時間、結束時間、地點。答案依圖片，不以活動頁補入圖片沒有的內容。原始圖片與完整 OCR 文字僅保留本機，不隨專案重發；下載來源與 SHA256 見 sources.json，渲染圖片雜湊與標準答案見 gold-frozen.json。

這是偏難的便利小樣本；不是一般使用族群正確率。原先分為 development/holdout，但本輪已檢視全部失敗紀錄，後續比較一律稱「開發診斷」，不能再當成新的獨立測試集。下次正式估計需重新收集未看過的圖片並雙人覆核答案。

嚴格欄位比較僅做 Unicode NFKC 與空白正規化，不忽略錯字，也不將人工改字算為辨識成功。以一對一活動配對計分，漏抓列入分母，多抓另列；詳見 ../evaluate.py。所有五欄正確才是整筆全對。需另外檢查結束時間未知的空值，不能用很多空欄抬高分數。

實機：vivo X300 Pro V2514，Android16。量測包含手機 OCR，不含人員選圖、裁切或核對時間。每張僅一輪，不能當作穩定延遲分位數。不同解析度／裁切可能改變結果。

## 重現

1. 依 sources.json 取得原檔，核對 SHA256。PDF 第一頁以長邊2400像素渲染；JPEG 長邊最多3200像素轉 PNG。
2. 使用獨立 QA 包，避免 Instrumentation 強制停止正式 App 而取消個人提醒。建置：`./gradlew -PqaApp assembleDebug assembleDebugAndroidTest`。
3. 把六張同名 PNG 放進 QA 的 `files/quality-probe-dec03`。
4. 執行 `adb shell am instrument -w -e mode final -e reference 2026-12-17 com.group7.eventtodo.qa.test/com.group7.eventtodo.QualityProbe`。
5. 以 run-as 讀取該目錄的 final.json，保存在本機；用 score.py 比較凍結答案。

公有海報版權屬各原發布單位；本專案不宣稱擁有，不將原圖再散布。
