package com.group7.eventtodo

import com.googlecode.tesseract.android.TessBaseAPI
import android.app.Instrumentation
import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.graphics.*
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Only packaged in the test APK; never an exported API of the actual app. */
class OcrProbe : Instrumentation() {
    private var mode="probe"
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); mode=arguments?.getString("mode") ?: "probe"; start() }
    override fun onStart() {
        val rect=RectF(0f,0f,300f,40f)
        check(OfflineOcr.choose(listOf(
            OfflineOcr.Candidate("時間:19:00-2000",rect,0.74f,62f,1f,"test"),
            OfflineOcr.Candidate("時間:19:00-20:00",rect,0.67f,32f,0.5f,"test")
        )).text=="時間:19:00-20:00")
        check(OfflineOcr.choose(listOf(
            OfflineOcr.Candidate("Readable",rect,0.8f,30f,1f,"test"),
            OfflineOcr.Candidate("TinyError",rect,0.9f,10f,0.3f,"test")
        )).text=="Readable")
        val consensus=listOf(
            OfflineOcr.Candidate("地點甲乙大飯店",rect,0.60f,46f,1f,"chinese"),
            OfflineOcr.Candidate("地點 | 甲乙大飯店",rect,0.61f,14f,0.3f,"chinese"))
        check(!OfflineOcr.acceptTraditional(consensus,
            OfflineOcr.Candidate("地點 | 丙乙大飯店",rect,0.89f,49f,1f,"traditional_lstm")))
        val complete=listOf(
            OfflineOcr.Candidate("電影分享會",rect,0.63f,46f,1f,"chinese"),
            OfflineOcr.Candidate("電影分享會",rect,0.65f,23f,0.5f,"chinese"))
        check(!OfflineOcr.acceptTraditional(complete,
            OfflineOcr.Candidate("電影分享",rect,0.99f,46f,1f,"traditional_lstm")))
        check(OfflineOcr.acceptTraditional(listOf(
            OfflineOcr.Candidate("親子利學工作坊",rect,0.54f,46f,1f,"chinese"),
            OfflineOcr.Candidate("親子利學工作坊",rect,0.48f,23f,0.5f,"chinese")),
            OfflineOcr.Candidate("親子科學工作坊",rect,0.96f,46f,1f,"traditional_lstm")))
        val results = JSONArray()
        val root = File(targetContext.filesDir,"ocr-probe").apply { mkdirs() }
        if(mode=="replay") {
            val old=JSONObject(File(targetContext.filesDir,"last_image_ocr.json").readText())
            val source=old.getJSONObject("ocr").getJSONArray("lines")
            val selected=mutableListOf<String>()
            for(i in 0 until source.length()) {
                val alternatives=source.getJSONObject(i).getJSONArray("alternatives")
                val candidates=(0 until alternatives.length()).map { index ->
                    val c=alternatives.getJSONObject(index)
                    OfflineOcr.Candidate(c.getString("text"),rect,c.getDouble("confidence").toFloat(),
                        c.getDouble("height_px").toFloat(),c.getDouble("scale").toFloat(),c.getString("method"))
                }
                val primary=candidates.filter { it.method!="traditional_lstm" }.toMutableList()
                for(c in candidates.filter { it.method=="traditional_lstm" })if(OfflineOcr.acceptTraditional(primary,c))primary.add(c)
                selected.add(OfflineOcr.choose(primary).text)
            }
            val text=selected.joinToString("\n")
            val parsed=Core.extract(text,old.getJSONObject("metrics").getString("reference_date"))
            File(root,"replay.json").writeText(JSONObject().put("text",text).put("parsed",parsed).toString(2))
            finish(Activity.RESULT_OK,Bundle().apply { putString("result","Replay and selector checks completed") })
            return
        }
        if(mode=="replay") {
            try {
                val record=JSONObject(File(targetContext.filesDir,"last_image_ocr.json").readText())
                val observed=record.getJSONObject("ocr").getJSONArray("lines")
                val selected=mutableListOf<String>()
                for(i in 0 until observed.length()) {
                    val row=observed.getJSONObject(i)
                    val values=row.getJSONArray("alternatives")
                    val candidates=(0 until values.length()).map { index ->
                        val c=values.getJSONObject(index)
                        OfflineOcr.Candidate(c.getString("text"),rect,c.getDouble("confidence").toFloat(),
                            c.getDouble("height_px").toFloat(),c.getDouble("scale").toFloat(),c.getString("method"))
                    }
                    val group=candidates.filter { it.method!="traditional_lstm" }.toMutableList()
                    if(group.isEmpty())continue
                    candidates.filter { it.method=="traditional_lstm" }.forEach { if(OfflineOcr.acceptTraditional(group,it))group.add(it) }
                    selected.add(OfflineOcr.choose(group).text)
                }
                val text=selected.joinToString("\n")
                val parsed=Core.extract(text,record.getJSONObject("metrics").getString("reference_date"))
                File(root,"replay.json").writeText(JSONObject().put("text",text).put("parsed",parsed).toString(2))
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","Stored OCR evidence replay completed; no image rerun") })
            } catch(error:Exception) {
                finish(Activity.RESULT_CANCELED,Bundle().apply { putString("error",error.toString()) })
            }
            return
        }
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        var tess:TessBaseAPI?=null
        if(mode=="tess") {
            val data=File(targetContext.filesDir,"tesseract/tessdata").apply { mkdirs() }
            for(name in listOf("chi_tra","eng")) {
                targetContext.assets.open("tessdata/$name.traineddata").use { input -> File(data,"$name.traineddata").outputStream().use { input.copyTo(it) } }
            }
            tess=TessBaseAPI()
            check(tess.init(data.parentFile!!.absolutePath,"chi_tra+eng",TessBaseAPI.OEM_LSTM_ONLY))
        }
        try {
            for (file in root.listFiles().orEmpty().filter { it.extension == "png" }.sortedBy { it.name }) {
                val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: continue
                if(mode=="tess") {
                    for(psm in listOf(3,6,11)) {
                        val begin=SystemClock.elapsedRealtime()
                        tess!!.pageSegMode=psm
                        tess.setImage(bitmap)
                        val text=tess.utF8Text
                        val details=JSONArray()
                        tess.resultIterator?.let { iterator ->
                            iterator.begin()
                            do {
                                val level=TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
                                val rect=iterator.getBoundingRect(level)
                                details.put(JSONObject().put("text",iterator.getUTF8Text(level)).put("confidence",iterator.confidence(level))
                                    .put("left",rect.left).put("top",rect.top).put("right",rect.right).put("bottom",rect.bottom))
                            } while(iterator.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE))
                            iterator.delete()
                        }
                        results.put(JSONObject().put("image",file.name).put("variant","tess_$psm").put("text",text)
                            .put("confidence",tess.meanConfidence()).put("lines",details).put("ms",SystemClock.elapsedRealtime()-begin))
                        tess.clear()
                    }
                    bitmap.recycle()
                    continue
                }
                if(mode=="final") {
                    val begin=SystemClock.elapsedRealtime()
                    val result=OfflineOcr.recognize(bitmap,targetContext)
                    var baseline=result.evidence.getString("raw_original")
                    if(baseline.none { it in '\u3400'..'\u9fff' }) {
                        val all=result.evidence.getJSONArray("passes")
                        for (i in 0 until all.length()) {
                            val pass=all.getJSONObject(i)
                            if(pass.optString("method")=="latin" && pass.optString("text").length>baseline.length)baseline=pass.getString("text")
                        }
                    }
                    results.put(JSONObject().put("image",file.name).put("variant","final").put("text",result.text)
                        .put("baseline",baseline).put("evidence",result.evidence).put("ms",SystemClock.elapsedRealtime()-begin))
                    bitmap.recycle()
                    continue
                }
                val variants = linkedMapOf<String,Bitmap>("original" to bitmap)
                for (ratio in listOf(0.5f,0.3f,1.5f)) variants["scale_$ratio"] = Bitmap.createScaledBitmap(bitmap,(bitmap.width*ratio).toInt(),(bitmap.height*ratio).toInt(),true)
                val gray = Bitmap.createBitmap(bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888)
                Canvas(gray).drawBitmap(bitmap,0f,0f,Paint().apply { colorFilter=ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) })
                variants["gray"] = gray
                for ((name, image) in variants) {
                    val begin = SystemClock.elapsedRealtime()
                    val r = Tasks.await(recognizer.process(InputImage.fromBitmap(image,0)),30,TimeUnit.SECONDS)
                    val lines=JSONArray()
                    r.textBlocks.flatMap { it.lines }.forEach { l ->
                        lines.put(JSONObject().put("text",l.text).put("height",l.boundingBox?.height()).put("top",l.boundingBox?.top).put("confidence",l.confidence))
                    }
                    results.put(JSONObject().put("image",file.name).put("variant",name).put("text",r.text).put("ms",SystemClock.elapsedRealtime()-begin).put("lines",lines))
                }
                variants.values.distinct().forEach { it.recycle() }
            }
            File(root,"probe.json").writeText(results.toString(2))
            finish(Activity.RESULT_OK,Bundle().apply { putString("result","OCR probe completed") })
        } catch (error:Exception) {
            File(root,"error.txt").writeText(error.stackTraceToString())
            finish(Activity.RESULT_CANCELED,Bundle().apply { putString("error",error.toString()) })
        } finally { recognizer.close(); tess?.recycle() }
    }
}
