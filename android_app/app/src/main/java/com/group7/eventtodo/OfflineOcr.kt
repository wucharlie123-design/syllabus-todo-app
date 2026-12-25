package com.group7.eventtodo

import android.content.Context
import android.os.SystemClock
import android.graphics.Bitmap
import android.graphics.RectF
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import kotlin.math.*

/** Offline, bounded multi-scale OCR. Chooses observed lines, never rewrites characters. */
object OfflineOcr {
    data class Candidate(val text: String, val rect: RectF, val confidence: Float,
                         val pixelHeight: Float, val scale: Float, val method: String)
    data class Result(val text: String, val evidence: JSONObject)
    private fun encode(c:Candidate)=JSONObject().put("text",c.text).put("confidence",c.confidence)
        .put("height_px",c.pixelHeight).put("scale",c.scale).put("method",c.method)
        .put("rect",JSONArray(listOf(c.rect.left,c.rect.top,c.rect.right,c.rect.bottom)))
    private fun encode(group:List<Candidate>)=JSONArray(group.map { encode(it) })
    private fun encodeGroups(groups:List<List<Candidate>>)=JSONArray(groups.map { encode(it) })
    private fun decode(c:JSONObject):Candidate {
        val r=c.getJSONArray("rect")
        return Candidate(c.getString("text"),RectF(r.getDouble(0).toFloat(),r.getDouble(1).toFloat(),r.getDouble(2).toFloat(),r.getDouble(3).toFloat()),c.getDouble("confidence").toFloat(),c.getDouble("height_px").toFloat(),c.getDouble("scale").toFloat(),c.getString("method"))
    }
    private fun policy(operation:String,value:JSONObject)=com.chaquo.python.Python.getInstance().getModule("ocr_candidates").callAttr("call",operation,value.toString()).toString()
    private fun key(text:String)=java.text.Normalizer.normalize(text,java.text.Normalizer.Form.NFKC).replace(Regex("\\s+"),"")
    private fun overlap(a:RectF,b:RectF)=max(0f,min(a.bottom,b.bottom)-max(a.top,b.top))>=min(a.height(),b.height())*.55f && max(0f,min(a.right,b.right)-max(a.left,b.left))>=min(a.width(),b.width())*.5f
    fun choose(candidates:List<Candidate>)=candidates[policy("choose",JSONObject().put("candidates",encode(candidates))).toInt()]
    fun acceptTraditional(group:List<Candidate>,line:Candidate)=policy("accept",JSONObject().put("group",encode(group)).put("line",encode(line))).toBoolean()
    fun lineConsensus(group:List<Candidate>,options:List<Candidate>):Candidate? {
        val index=policy("consensus",JSONObject().put("group",encode(group)).put("options",encode(options))).toInt()
        return options.getOrNull(index)
    }

    private fun recognizeLines(recognizer:TextRecognizer,bitmap:Bitmap,scale:Float,method:String):Pair<String,List<Candidate>> {
        val result=Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap,0)),30,TimeUnit.SECONDS)
        return result.text to result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val rect=line.boundingBox ?: return@mapNotNull null
            if(line.text.isBlank()) return@mapNotNull null
            Candidate(line.text,RectF(rect.left/scale,rect.top/scale,rect.right/scale,rect.bottom/scale),
                line.confidence.takeIf { it.isFinite() } ?: 0f,rect.height().toFloat(),scale,method)
        }
    }
    /** Must run off the UI thread. At most three Chinese passes plus one Latin pass. */
    fun recognize(bitmap:Bitmap, context:Context? = null, progress:(Int,Int)->Unit = {_,_->}):Result {
        val chinese=TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        val groups=mutableListOf<MutableList<Candidate>>()
        val passes=JSONArray()
        val scales=listOf(1f,0.5f,0.3f).filter { it==1f || min(bitmap.width,bitmap.height)*it>=240 }
        var rawOriginal=""
        var successes=0
        try {
            for((index,scale) in scales.withIndex()) {
                progress(index+1,scales.size)
                val input=if(scale==1f)bitmap else Bitmap.createScaledBitmap(bitmap,max(1,(bitmap.width*scale).toInt()),max(1,(bitmap.height*scale).toInt()),true)
                val passStarted=SystemClock.elapsedRealtime()
                try {
                    val (text,lines)=recognizeLines(chinese,input,scale,"chinese")
                    if(index==0) rawOriginal=text
                    passes.put(JSONObject().put("scale",scale).put("method","chinese").put("text",text).put("ms",SystemClock.elapsedRealtime()-passStarted))
                    add(groups,lines)
                    successes++
                } catch (error:Exception) {
                    passes.put(JSONObject().put("scale",scale).put("error",error.javaClass.simpleName))
                    if(index==scales.lastIndex && successes==0) throw error
                } finally { if(input!==bitmap)input.recycle() }
            }
            if(rawOriginal.none { it in '\u3400'..'\u9fff' }) {
                val latin=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                val passStarted=SystemClock.elapsedRealtime()
                try {
                    val (text,lines)=recognizeLines(latin,bitmap,1f,"latin")
                    passes.put(JSONObject().put("scale",1f).put("method","latin").put("text",text))
                    add(groups,lines)
                } catch (_:Exception) { /* Keep already successful local Chinese passes. */ }
                finally { latin.close() }
            }
        } finally { chinese.close() }
        // Native whole-page layout recognition can ignore cancellation on dense posters.
        // Limit the optional second engine to small, already observed text-line crops.
        if(context!=null) {
            val uncertainIds=JSONArray(policy("uncertain",JSONObject().put("groups",encodeGroups(groups))))
            val uncertain=(0 until uncertainIds.length()).map { groups[uncertainIds.getInt(it)] }
            if(uncertain.isNotEmpty()) {
                val started=SystemClock.elapsedRealtime()
                try {
                    val alternatives=TraditionalOcr.recognizeRegions(context,bitmap,uncertain.map { it.first().rect })
                    var accepted=0
                    for(group in uncertain) {
                        val candidates=alternatives.filter { overlap(group.first().rect,it.rect) }
                        val selected=lineConsensus(group,candidates)
                        if(selected!=null) {
                            // Preserve both agreeing observations for review/export.
                            group.addAll(candidates.filter { key(it.text)==key(selected.text) })
                            accepted++
                        }
                    }
                    passes.put(JSONObject().put("method","traditional_line_consensus").put("regions",uncertain.size)
                        .put("accepted",accepted).put("ms",SystemClock.elapsedRealtime()-started))
                } catch(error:Exception) {
                    passes.put(JSONObject().put("method","traditional_line_consensus").put("error",error.javaClass.simpleName)
                        .put("ms",SystemClock.elapsedRealtime()-started))
                }
            }
        }
        val result=JSONObject(policy("evidence",JSONObject().put("groups",encodeGroups(groups)).put("raw_original",rawOriginal).put("passes",passes)))
        return Result(result.getString("text"),result.getJSONObject("evidence"))
    }
    private fun add(groups:MutableList<MutableList<Candidate>>,lines:List<Candidate>) {
        val merged=JSONArray(policy("merge",JSONObject().put("groups",encodeGroups(groups)).put("lines",encode(lines))))
        groups.clear()
        for(i in 0 until merged.length()) {
            val group=merged.getJSONArray(i)
            groups.add((0 until group.length()).map { decode(group.getJSONObject(it)) }.toMutableList())
        }
    }
}
