package com.group7.eventtodo

import android.content.Context
import android.graphics.*
import android.view.ViewGroup
import android.widget.Button
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.*

/** Seven chronological columns. Real overlaps use separate lanes; nothing is suppressed. */
class WeekScheduleView(context:Context,private val monday:LocalDate?,tasks:List<JSONObject>,private val open:(JSONObject)->Unit):ViewGroup(context) {
    data class Placement(val task:JSONObject,val day:Int,val from:Int,val until:Int,var lane:Int=0,var lanes:Int=1)
    val placements:List<Placement>
    private val axis=UiTheme.dp(context,42)
    private val hour=UiTheme.dp(context,64)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    val firstHour:Int
    val lastHour:Int
    init {
        setWillNotDraw(false);setBackgroundColor(Color.WHITE);contentDescription="一週七欄時間表"
        val model=Core.viewObject("weekly_layout",org.json.JSONArray(tasks).toString(),monday?.toString() ?: "")
        val raw=model.getJSONArray("placements")
        placements=(0 until raw.length()).map { raw.getJSONObject(it).let { p ->
            Placement(p.getJSONObject("task"),p.getInt("day"),p.getInt("from"),p.getInt("until"),p.getInt("lane"),p.getInt("lanes"))
        } }
        firstHour=model.getInt("first_hour");lastHour=model.getInt("last_hour")

        for(p in placements) {
            val task=p.task;val title=task.getString("title");val time=task.getString("start_time")+"–"+task.getString("end_time")
            val caption=title+"\n"+time+if(task.optString("location").isNotBlank())"\n"+task.optString("location") else ""
            val block=UiTheme.button(context,caption) { open(task) }.apply {
                tag=p;contentDescription="週行程：${if(monday==null)"每週"+"一二三四五六日"[p.day] else task.getString("event_date")} $time $title";tooltipText="$title $time"
                textSize=10.5f;includeFontPadding=false
                gravity=android.view.Gravity.TOP or android.view.Gravity.START
                setPadding(UiTheme.dp(context,5),UiTheme.dp(context,5),UiTheme.dp(context,3),UiTheme.dp(context,3))
                text=android.text.SpannableString(caption).apply {
                    setSpan(android.text.style.StyleSpan(Typeface.BOLD),0,title.length,0)
                    setSpan(android.text.style.RelativeSizeSpan(.86f),title.length,caption.length,0)
                }
                setLineSpacing(UiTheme.dp(context,1).toFloat(),1f)
                minHeight=0;minimumHeight=0;maxLines=6;ellipsize=android.text.TextUtils.TruncateAt.END
                val fill=UiTheme.eventColor(task)
                val accent=androidx.core.graphics.ColorUtils.blendARGB(fill,UiTheme.ink,.50f)
                val stripe=UiTheme.shape(context,accent,radius=2)
                val layers=android.graphics.drawable.LayerDrawable(arrayOf(UiTheme.shape(context,fill,radius=7),stripe)).apply {
                    setLayerSize(1,UiTheme.dp(context,2),-1)
                    setLayerGravity(1,android.view.Gravity.START or android.view.Gravity.FILL_VERTICAL)
                    setLayerInset(1,UiTheme.dp(context,1),UiTheme.dp(context,5),0,UiTheme.dp(context,5))
                }
                background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FF6252),layers,UiTheme.shape(context,Color.WHITE,radius=7))
                alpha=if(task.optInt("completed")==1).55f else 1f
            }
            addView(block)
        }
    }
    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
        val w=MeasureSpec.getSize(widthMeasureSpec)
        val h=(lastHour-firstHour)*hour+UiTheme.dp(context,20)
        setMeasuredDimension(w,h)
        val col=(w-axis)/7f;val gap=UiTheme.dp(context,2)
        for(i in 0 until childCount) {
            val child=getChildAt(i) as Button;val p=placements[i]
            val cellWidth=max(1,(col/p.lanes).toInt()-gap*2)
            val title=p.task.getString("title")
            val caption=when {
                cellWidth<UiTheme.dp(context,30) -> title
                cellWidth<UiTheme.dp(context,60) -> title+"\n"+p.task.getString("start_time")+"\n"+p.task.getString("end_time")
                else -> title+"\n"+p.task.getString("start_time")+"–"+p.task.getString("end_time")+if(p.task.optString("location").isNotBlank())"\n"+p.task.optString("location") else ""
            }
            if(child.text.toString()!=caption)child.text=android.text.SpannableString(caption).apply {
                setSpan(android.text.style.StyleSpan(Typeface.BOLD),0,title.length,0)
                if(caption.length>title.length)setSpan(android.text.style.RelativeSizeSpan(.86f),title.length,caption.length,0)
            }
            child.maxLines=if(cellWidth<UiTheme.dp(context,30))4 else 6
            child.measure(MeasureSpec.makeMeasureSpec(cellWidth,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(max(UiTheme.dp(context,18),((p.until-p.from)/60f*hour).toInt()-gap),MeasureSpec.EXACTLY))
        }
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int) {
        val col=(width-axis)/7f;val gap=UiTheme.dp(context,2)
        for(i in 0 until childCount) {
            val child=getChildAt(i);val p=placements[i]
            val x=(axis+p.day*col+p.lane*col/p.lanes).toInt()+gap
            val y=((p.from-firstHour*60)/60f*hour).toInt()
            child.layout(x,y,x+child.measuredWidth,y+child.measuredHeight)
        }
    }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val col=(width-axis)/7f
        paint.color=0xFFFAF8F3.toInt()
        canvas.drawRect(0f,0f,axis.toFloat(),height.toFloat(),paint)
        paint.color=0xFFFFFBF6.toInt()
        canvas.drawRect(axis+5*col,0f,width.toFloat(),height.toFloat(),paint)
        val today=if(monday==null)LocalDate.now().dayOfWeek.value-1 else java.time.temporal.ChronoUnit.DAYS.between(monday,LocalDate.now()).toInt()
        if(today in 0..6) { paint.color=0xFFFFF6F0.toInt();canvas.drawRect(axis+today*col,0f,axis+(today+1)*col,height.toFloat(),paint) }
        paint.strokeWidth=resources.displayMetrics.density*.5f
        for(i in 0..7) { paint.color=0xFFECE9E2.toInt();val x=axis+i*col;canvas.drawLine(x,0f,x,height.toFloat(),paint) }
        for(h in firstHour..lastHour) {
            val y=((h-firstHour)*hour).toFloat();paint.color=0xFFECE9E2.toInt();canvas.drawLine(axis.toFloat(),y,width.toFloat(),y,paint)
            if(h<lastHour) { paint.color=0xFFF3F1ED.toInt();canvas.drawLine(axis.toFloat(),y+hour/2,width.toFloat(),y+hour/2,paint) }
            paint.color=UiTheme.muted;paint.typeface=Typeface.DEFAULT;paint.textSize=resources.displayMetrics.scaledDensity*10f
            canvas.drawText(String.format(java.util.Locale.ROOT,"%02d:00",h),UiTheme.dp(context,2).toFloat(),y+UiTheme.dp(context,13),paint)
        }
    }
}
