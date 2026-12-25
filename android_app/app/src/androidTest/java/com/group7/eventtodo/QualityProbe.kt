package com.group7.eventtodo

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import android.graphics.*
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.*

/** Test APK only. Reads only explicitly supplied controlled test fixtures. */
class QualityProbe: Instrumentation() {
    private var mode="crops"
    private var reference="2026-12-03"
    private var cleanupSeries=""
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments);cleanupSeries=arguments?.getString("series") ?: ""; mode=arguments?.getString("mode") ?: "crops"; reference=arguments?.getString("reference") ?: reference; start() }
    override fun onStart() {
        // Serialize with PyApplication.onCreate on the application's main thread.
        runOnMainSync {
            if(!com.chaquo.python.Python.isStarted()) {
                com.chaquo.python.Python.start(com.chaquo.python.android.AndroidPlatform(targetContext))
            }
        }
        val root=File(targetContext.filesDir,"quality-probe-dec03").apply { mkdirs() }
        val results=JSONArray()
        try {
            if(mode=="cleanup-series") {
                check(targetContext.packageName=="com.group7.eventtodo.qa" && cleanupSeries.matches(Regex("[a-f0-9]{24}")))
                val db=android.database.sqlite.SQLiteDatabase.openDatabase(targetContext.getDatabasePath("event_todo.db").absolutePath,null,android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)
                db.use {
                    it.beginTransaction()
                    try {
                        val template=it.rawQuery("SELECT template_json FROM event_series WHERE id=?",arrayOf(cleanupSeries)).use { c -> if(c.moveToFirst())JSONObject(c.getString(0)) else null }
                        if(template!=null) {
                            check(template.optString("title").startsWith("__PLANNER_UI__ "))
                            check(it.rawQuery("SELECT count(*) FROM tasks WHERE series_id=?",arrayOf(cleanupSeries)).use { c->c.moveToFirst();c.getInt(0) }==0)
                            it.delete("event_series","id=?",arrayOf(cleanupSeries))
                        }
                        it.setTransactionSuccessful()
                    } finally { it.endTransaction() }
                }
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","Only the explicitly identified QA recurrence fixture removed") });return
            }
            if(mode=="byok") {
                val body=CloudVision.requestBody("test-image-base64","user-selected-model","2026-12-17")
                check(!body.getBoolean("store"))
                check(body.getJSONObject("text").getJSONObject("format").getBoolean("strict"))
                check(body.getInt("max_output_tokens")==3000)
                val content=body.getJSONArray("input").getJSONObject(0).getJSONArray("content")
                check(content.getJSONObject(1).getString("type")=="input_image")
                check(content.getJSONObject(1).getString("image_url").startsWith("data:image/jpeg;base64,"))
                check(!body.has("api_key") && !body.has("Authorization"))
                val result=JSONObject().put("status","completed").put("output",JSONArray().put(JSONObject().put("type","message")
                    .put("content",JSONArray().put(JSONObject().put("type","output_text").put("text","{\"events\":[]}")))))
                check(CloudVision.outputText(result)=="{\"events\":[]}")
                fun rejects(block:()->Unit) { var failed=false;try { block() } catch(_:IllegalArgumentException) { failed=true };check(failed) }
                rejects { CloudVision.outputText(JSONObject().put("status","incomplete")) }
                rejects { CloudVision.outputText(JSONObject().put("status","completed").put("output",JSONArray())) }
                rejects { CloudVision.outputText(JSONObject().put("status","completed").put("output",JSONArray().put(JSONObject()
                    .put("type","message").put("content",JSONArray().put(JSONObject().put("type","refusal")))))) }
                val bitmap=Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888)
                try { rejects { CloudVision.extract(targetContext,bitmap,"2026-12-17",false) } } finally { bitmap.recycle() }
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","11 BYOK protocol/consent checks passed; no API calls") });return
            }
            val rect=RectF(0f,0f,240f,50f)
            fun candidate(text:String,confidence:Float,scale:Float)=OfflineOcr.Candidate(text,rect,confidence,48f,scale,"traditional_line_consensus")
            val group=listOf(OfflineOcr.Candidate("甲乙丙丁",rect,.55f,48f,1f,"chinese"))
            val agreed=listOf(candidate("甲乙丙戊",.94f,1f),candidate("甲乙丙戊",.93f,2f))
            check(OfflineOcr.lineConsensus(group,agreed)?.text=="甲乙丙戊")
            check(OfflineOcr.lineConsensus(group,listOf(agreed[0]))==null)
            check(OfflineOcr.lineConsensus(group,listOf(agreed[0],agreed[0]))==null)
            check(OfflineOcr.lineConsensus(group,listOf(agreed[0],candidate("甲乙丙己",.95f,2f)))==null)
            check(OfflineOcr.lineConsensus(group,listOf(candidate("甲乙",.99f,1f),candidate("甲乙",.99f,2f)))==null)
            check(OfflineOcr.lineConsensus(group,listOf(candidate("甲乙丙戊",.89f,1f),candidate("甲乙丙戊",.89f,2f)))==null)
            check(OfflineOcr.lineConsensus(listOf(group[0].copy(confidence=.95f)),agreed)==null)
            val numbered=listOf(group[0].copy(text="甲乙丙1"))
            check(OfflineOcr.lineConsensus(numbered,listOf(candidate("甲乙丙2",.99f,1f),candidate("甲乙丙2",.99f,2f)))==null)
            val repeated=listOf(group[0].copy(text="甲乙丙丁",confidence=.65f,scale=1f),group[0].copy(text="甲乙丙丁",confidence=.65f,scale=.5f))
            check(OfflineOcr.lineConsensus(repeated,listOf(candidate("甲乙丙",.99f,1f),candidate("甲乙丙",.99f,2f)))==null)
            if(mode=="checks") {
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","9 line consensus safety checks passed") });return
            }
            val chinese=TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            try {
                for(file in root.listFiles().orEmpty().filter { it.extension=="png" }.sortedBy { it.name }) {
                    val bitmap=BitmapFactory.decodeFile(file.absolutePath) ?: continue
                    val begin=SystemClock.elapsedRealtime()
                    if(mode=="final") {
                        val result=OfflineOcr.recognize(bitmap,targetContext)
                        results.put(JSONObject().put("image",file.name).put("text",result.text).put("evidence",result.evidence)
                            .put("ms",SystemClock.elapsedRealtime()-begin).put("parsed",Core.extract(result.text,reference)))
                    } else {
                        val observed=Tasks.await(chinese.process(InputImage.fromBitmap(bitmap,0)),30,TimeUnit.SECONDS)
                        val lines=observed.textBlocks.flatMap { it.lines }.filter { line ->
                            line.text.count { it in '\u3400'..'\u9fff' }>=3 && line.confidence<0.8f &&
                            !line.text.contains(Regex("\\d|地點|地址|時間|日期"))
                        }.take(3)
                        val attempts=JSONArray()
                        val data=File(targetContext.filesDir,"tesseract/tessdata").apply { mkdirs() }
                        for(name in listOf("chi_tra","eng")) if(!File(data,"$name.traineddata").exists())
                            targetContext.assets.open("tessdata/$name.traineddata").use { input -> File(data,"$name.traineddata").outputStream().use { input.copyTo(it) } }
                        val api=TessBaseAPI()
                        try {
                            check(api.init(data.parentFile!!.absolutePath,"chi_tra+eng",TessBaseAPI.OEM_LSTM_ONLY))
                            for(line in lines) {
                                val box=line.boundingBox ?: continue
                                val pad=max(4,(box.height()*.15).toInt())
                                val left=max(0,box.left-pad);val top=max(0,box.top-pad)
                                val right=min(bitmap.width,box.right+pad);val bottom=min(bitmap.height,box.bottom+pad)
                                val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
                                for(height in listOf(48,80)) {
                                    val ratio=height.toFloat()/box.height()
                                    val scaled=Bitmap.createScaledBitmap(crop,max(1,(crop.width*ratio).toInt()),max(1,(crop.height*ratio).toInt()),true)
                                    val bordered=Bitmap.createBitmap(scaled.width+40,scaled.height+40,Bitmap.Config.ARGB_8888)
                                    Canvas(bordered).apply { drawColor(Color.WHITE);drawBitmap(scaled,20f,20f,null) }
                                    for(psm in listOf(7,13)) {
                                        val started=SystemClock.elapsedRealtime()
                                        api.pageSegMode=psm;api.setImage(bordered)
                                        val text=api.utF8Text.trim().replace(Regex("(?<=[\\u3400-\\u9fff])\\s+(?=[\\u3400-\\u9fff])"),"")
                                        attempts.put(JSONObject().put("original",line.text).put("text",text).put("height",height)
                                            .put("confidence",api.meanConfidence()).put("psm",psm).put("ms",SystemClock.elapsedRealtime()-started))
                                        api.clear()
                                    }
                                    bordered.recycle();if(scaled!==crop)scaled.recycle()
                                }
                                crop.recycle()
                            }
                        } finally { api.recycle() }
                        results.put(JSONObject().put("image",file.name).put("attempts",attempts).put("ms",SystemClock.elapsedRealtime()-begin))
                    }
                    bitmap.recycle()
                    File(root,"$mode.json").writeText(results.toString(2))
                }
            } finally { chinese.close() }
            finish(Activity.RESULT_OK,Bundle().apply { putString("result","Controlled quality probe completed") })
        } catch(error:Exception) {
            File(root,"error.txt").writeText(error.stackTraceToString())
            finish(Activity.RESULT_CANCELED,Bundle().apply { putString("error",error.toString()) })
        }
    }
}
