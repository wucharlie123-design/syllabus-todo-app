package com.group7.eventtodo

import android.app.Instrumentation
import android.os.Bundle
import android.graphics.*
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.VectorDrawable
import java.io.File

/** Read-only QA asset rendering; does not create or change planner data. */
class IconDeviceProbe:Instrumentation() {
    override fun onCreate(arguments:Bundle?) { super.onCreate(arguments);start() }
    override fun onStart() {
        try {
            check(targetContext.packageName=="com.group7.eventtodo.qa")
            val ctx=targetContext
            val dir=File(ctx.filesDir,"icon-acceptance").apply { mkdirs() }
            val fg=ctx.getDrawable(R.drawable.ic_launcher_foreground)!!
            check(fg is VectorDrawable)
            val legacy=ctx.getDrawable(R.mipmap.ic_launcher)!!
            check(legacy is AdaptiveIconDrawable)
            val image=Bitmap.createBitmap(1200,560,Bitmap.Config.ARGB_8888)
            val canvas=Canvas(image);canvas.drawColor(Color.WHITE)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.rgb(16,43,82);textSize=24f;typeface=Typeface.DEFAULT_BOLD }
            listOf("Circle","Rounded square","Small (48px)").forEachIndexed { i,label ->
                val x=i*400f
                val save=canvas.save();canvas.translate(x+40,40f)
                val clip=Path()
                if(i==0)clip.addCircle(160f,160f,160f,Path.Direction.CW)
                else clip.addRoundRect(0f,0f,320f,320f,72f,72f,Path.Direction.CW)
                canvas.clipPath(clip);canvas.drawColor(Color.rgb(255,246,232))
                // Adaptive icon displays the middle 72/108 of the full foreground.
                val save2=canvas.save();canvas.translate(-80f,-80f)
                fg.setBounds(0,0,480,480);fg.draw(canvas)
                canvas.restoreToCount(save2);canvas.restoreToCount(save)
                canvas.drawText(label,x+40,410f,paint)
                if(i==2){legacy.setBounds(880,450,928,498);legacy.draw(canvas)}
            }
            File(dir,"launcher-shapes.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
            val full=Bitmap.createBitmap(768,768,Bitmap.Config.ARGB_8888)
            val c=Canvas(full);legacy.setBounds(0,0,768,768);legacy.draw(c)
            File(dir,"launcher-native.png").outputStream().use { full.compress(Bitmap.CompressFormat.PNG,100,it) }
            val result="""{"package":"${ctx.packageName}","foreground":"VectorDrawable","launcher":"AdaptiveIconDrawable","planner_data_changed":false,"rendered_sizes":[48,320,768]}"""
            File(dir,"result.json").writeText(result)
            finish(0,Bundle().apply { putString("result",result) })
        } catch(e:Throwable) { finish(1,Bundle().apply { putString("error",e.stackTraceToString()) }) }
    }
}
