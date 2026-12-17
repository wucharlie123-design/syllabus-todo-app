package com.group7.eventtodo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.Canvas
import android.graphics.Color
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.*

/** Bundled Traditional Chinese LSTM, used only as a second observation of Chinese lines. */
object TraditionalOcr {
    private val watchdog=Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable,"traditional-ocr-timeout").apply { isDaemon=true }
    }
    private fun prepareModels(context:Context):File {
        val directory=File(context.filesDir,"tesseract/tessdata").apply { mkdirs() }
        for(name in listOf("chi_tra","eng")) {
            val file=File(directory,"$name.traineddata")
            val size=context.assets.openFd("tessdata/$name.traineddata").use { it.length }
            if(!file.exists() || file.length()!=size) {
                val temporary=File(directory,"$name.part")
                context.assets.open("tessdata/$name.traineddata").use { input -> temporary.outputStream().use { input.copyTo(it) } }
                check(temporary.renameTo(file)) { "無法準備離線文字模型" }
            }
        }
        return directory
    }
    /** Bounded secondary pass over observed low-confidence text regions only. */
    @Synchronized
    fun recognizeRegions(context:Context, bitmap:Bitmap, regions:List<RectF>):List<OfflineOcr.Candidate> {
        if(regions.isEmpty())return emptyList()
        val directory=prepareModels(context)
        val api=TessBaseAPI()
        val lifecycle=Any()
        var active=true
        val expired=AtomicBoolean(false)
        var deadline:java.util.concurrent.ScheduledFuture<*>?=null
        val results=mutableListOf<OfflineOcr.Candidate>()
        try {
            check(api.init(directory.parentFile!!.absolutePath,"chi_tra+eng",TessBaseAPI.OEM_LSTM_ONLY))
            api.pageSegMode=TessBaseAPI.PageSegMode.PSM_SINGLE_LINE
            deadline=watchdog.schedule({ synchronized(lifecycle) {
                if(active) { expired.set(true);api.stop() }
            } },1200,TimeUnit.MILLISECONDS)
            for(region in regions.take(3)) {
                if(expired.get())break
                val pad=max(4,(region.height()*.15f).toInt())
                val left=max(0,region.left.toInt()-pad);val top=max(0,region.top.toInt()-pad)
                val right=min(bitmap.width,ceil(region.right).toInt()+pad)
                val bottom=min(bitmap.height,ceil(region.bottom).toInt()+pad)
                if(right<=left || bottom<=top || region.height()<=0)continue
                val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
                try {
                    for(height in listOf(48,80)) {
                        if(expired.get())break
                        val ratio=min(height/region.height(),2048f/crop.width)
                        val scaled=Bitmap.createScaledBitmap(crop,max(1,(crop.width*ratio).toInt()),max(1,(crop.height*ratio).toInt()),true)
                        val bordered=Bitmap.createBitmap(scaled.width+40,scaled.height+40,Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bordered).apply { drawColor(Color.WHITE);drawBitmap(scaled,20f,20f,null) }
                            api.setImage(bordered)
                            api.getHOCRText(0)
                            if(expired.get())break
                            val text=api.utF8Text.trim().replace(Regex("(?<=[\\u3400-\\u9fff])\\s+(?=[\\u3400-\\u9fff])"),"")
                            if(text.isNotBlank())results.add(OfflineOcr.Candidate(text,RectF(region),api.meanConfidence()/100f,
                                height.toFloat(),ratio,"traditional_line_consensus"))
                            api.clear()
                        } finally { bordered.recycle();if(scaled!==crop)scaled.recycle() }
                    }
                } finally { crop.recycle() }
            }
            // An incomplete pair after a timeout cannot satisfy the agreement gate.
            return results
        } finally {
            synchronized(lifecycle) { active=false;deadline?.cancel(false);api.recycle() }
        }
    }
}
