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
    private fun key(text: String) = Normalizer.normalize(text,Normalizer.Form.NFKC).replace(Regex("\\s+"),"")
    private fun overlap(a:RectF,b:RectF):Boolean {
        val vertical = max(0f,min(a.bottom,b.bottom)-max(a.top,b.top))
        val horizontal = max(0f,min(a.right,b.right)-max(a.left,b.left))
        return vertical >= min(a.height(),b.height())*0.55f && horizontal >= min(a.width(),b.width())*0.5f
    }
    private fun structuralScore(text:String):Float {
        val times=Regex("(?<!\\d)(?:[01]?\\d|2[0-3]):[0-5]\\d(?!\\d)").findAll(text).count()
        val range=Regex("\\d\\s*[-~～至到]\\s*\\d").containsMatchIn(text)
        return if (range && times>=2) 0.10f else if(range && times==1) -0.10f else 0f
    }
    fun choose(candidates:List<Candidate>):Candidate {
        require(candidates.isNotEmpty())
        return candidates.maxBy { c ->
            val agreement=candidates.count { key(it.text)==key(c.text) }
            val sizeScore=when {
                c.pixelHeight<16 -> -0.12f
                c.pixelHeight<20 -> -0.05f
                c.pixelHeight<=48 -> 0.025f
                c.pixelHeight>64 -> -0.025f
                else -> 0f
            }
            c.confidence.coerceIn(0f,1f)+sizeScore+0.025f*(agreement-1).coerceAtMost(2)+structuralScore(c.text)
        }
    }
    /** Model confidences are not directly comparable. Protect repeated strong observations. */
    fun acceptTraditional(group:List<Candidate>,line:Candidate):Boolean {
        val current=choose(group)
        val digits=Regex("\\d+")
        if(digits.findAll(line.text).map { it.value }.toList()!=digits.findAll(current.text).map { it.value }.toList())return false
        if(line.confidence<0.85f || current.confidence>=0.8f ||
            line.text.count { it in '\u3400'..'\u9fff' }<2 || key(line.text).length<key(current.text).length*0.75f)return false
        fun voteKey(text:String)=key(text).replace(Regex("[|｜:：]"),"")
        val agreed=group.filter { it.method=="chinese" }.groupBy { voteKey(it.text) }.values
            .filter { options -> options.map { it.scale }.distinct().size>=2 && options.map { it.confidence }.average()>=0.58 }
            .maxByOrNull { it.map { c -> c.scale }.distinct().size }
        if(agreed!=null && voteKey(agreed.first().text)!=voteKey(line.text)) {
            val observedCharacters=agreed.first().text.count { it in '\u3400'..'\u9fff' }
            val replacementCharacters=line.text.count { it in '\u3400'..'\u9fff' }
            if(replacementCharacters<observedCharacters || line.confidence<0.90f)return false
        }
        return true
    }

    /** Agreement is an admission guard, not a calibrated accuracy probability. */
    fun lineConsensus(group:List<Candidate>,options:List<Candidate>):Candidate? {
        val current=choose(group)
        val originalCharacters=current.text.count { it in '\u3400'..'\u9fff' }
        return options.groupBy { key(it.text) }.values.filter { votes ->
            votes.map { it.scale }.distinct().size>=2 && votes.all { it.confidence>=.90f } &&
                votes.first().text.count { it in '\u3400'..'\u9fff' }>=originalCharacters
        }.map { choose(it) }.filter { acceptTraditional(group,it) }.maxByOrNull { it.confidence }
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
            val uncertain=groups.filter { group ->
                val best=choose(group)
                best.confidence<.8f && best.text.count { it in '\u3400'..'\u9fff' }>=3 &&
                    best.text.none { it.isDigit() } &&
                    (group.map { key(it.text) }.distinct().size>1 || best.confidence<.58f)
            }.sortedByDescending { it.first().rect.height() }.take(3)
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
        val selected=groups.map { choose(it) }
        val evidence=JSONArray()
        var disagreements=0
        for((index,candidates) in groups.withIndex()) {
            val best=selected[index]
            val distinct=candidates.map { key(it.text) }.distinct().size
            if(distinct>1)disagreements++
            val options=JSONArray()
            candidates.forEach { c -> options.put(JSONObject().put("text",c.text).put("confidence",c.confidence)
                .put("scale",c.scale).put("method",c.method).put("height_px",c.pixelHeight)) }
            evidence.put(JSONObject().put("selected",best.text).put("alternatives",options)
                .put("different_results",distinct>1))
        }
        return Result(selected.joinToString("\n") { it.text },JSONObject()
            .put("engine","bundled_mlkit_multiscale_traditional_line_consensus").put("raw_original",rawOriginal)
            .put("passes",passes).put("lines",evidence).put("disagreement_lines",disagreements)
            .put("confidence_is_accuracy",false))
    }
    private fun add(groups:MutableList<MutableList<Candidate>>,lines:List<Candidate>) {
        for(line in lines) {
            val group=groups.filter { overlap(it.first().rect,line.rect) }
                .minByOrNull { abs(it.first().rect.centerY()-line.rect.centerY()) }
            if(group!=null) {
                // A single pass may split a line. Keep both observations as alternatives;
                // never concatenate unrelated fragments or invent missing characters.
                group.add(line)
            } else {
                val next=groups.indexOfFirst { g ->
                    val r=g.first().rect
                    r.top>line.rect.top && min(r.right,line.rect.right)>max(r.left,line.rect.left)
                }
                if(next>=0)groups.add(next,mutableListOf(line)) else groups.add(mutableListOf(line))
            }
        }
    }
}
