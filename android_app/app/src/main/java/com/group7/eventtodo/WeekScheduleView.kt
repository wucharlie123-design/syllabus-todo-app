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
class WeekScheduleView(context:Context,private val monday:LocalDate,tasks:List<JSONObject>,private val open:(JSONObject)->Unit):ViewGroup(context) {
    data class Placement(val task:JSONObject,val day:Int,val from:Int,val until:Int,var lane:Int=0,var lanes:Int=1)
    val placements:List<Placement>
    private val axis=UiTheme.dp(context,42)
    private val hour=UiTheme.dp(context,64)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    val firstHour:Int
    val lastHour:Int
    init {
        setWillNotDraw(false);setBackgroundColor(Color.WHITE);contentDescription="一週七欄時間表"
        placements=tasks.mapNotNull { task ->
            runCatching {
                val day=java.time.temporal.ChronoUnit.DAYS.between(monday,LocalDate.parse(task.getString("event_date"))).toInt()
                val start=LocalTime.parse(task.getString("start_time"));val end=LocalTime.parse(task.getString("end_time"))
                val a=start.hour*60+start.minute;val b=end.hour*60+end.minute
                if(day !in 0..6 || b<=a)null else Placement(task,day,a,b)
            }.getOrNull()
        }
        firstHour=min(8,placements.minOfOrNull { it.from/60 } ?: 8)
        lastHour=max(22,placements.maxOfOrNull { ceil(it.until/60.0).toInt() } ?: 22).coerceAtMost(24)
        for(day in 0..6) {
            val sorted=placements.filter { it.day==day }.sortedWith(compareBy<Placement> { it.from }.thenBy { it.until }.thenBy { it.task.getInt("id") })
            val group=mutableListOf<Placement>();var groupEnd=-1
            fun allocate() {
                val ends=mutableListOf<Int>()
                for(p in group) {
                    var lane=ends.indexOfFirst { it<=p.from }
                    if(lane<0) { lane=ends.size;ends.add(p.until) } else ends[lane]=p.until
                    p.lane=lane
                }
                group.forEach { it.lanes=ends.size };group.clear()
            }
            for(p in sorted) {
                if(group.isNotEmpty() && p.from>=groupEnd) { allocate();groupEnd=-1 }
                group.add(p);groupEnd=max(groupEnd,p.until)
            }
            if(group.isNotEmpty())allocate()
        }
        for(p in placements) {
            val task=p.task;val title=task.getString("title");val time=task.getString("start_time")+"–"+task.getString("end_time")
            val block=UiTheme.button(context,title+"\n"+time+if(task.optString("location").isNotBlank())"\n"+task.optString("location") else "") { open(task) }.apply {
                tag=p;contentDescription="週行程：${task.getString("event_date")} $time $title";tooltipText="$title $time"
                textSize=10f;gravity=android.view.Gravity.TOP or android.view.Gravity.START
                setPadding(UiTheme.dp(context,3),UiTheme.dp(context,4),UiTheme.dp(context,2),UiTheme.dp(context,2))
                minHeight=0;minimumHeight=0;maxLines=6;ellipsize=android.text.TextUtils.TruncateAt.END
                background=UiTheme.press(context,UiTheme.eventColor(task),radius=6)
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
            val child=getChildAt(i);val p=placements[i]
            child.measure(MeasureSpec.makeMeasureSpec(max(1,(col/p.lanes).toInt()-gap*2),MeasureSpec.EXACTLY),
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
        val today=java.time.temporal.ChronoUnit.DAYS.between(monday,LocalDate.now()).toInt()
        if(today in 0..6) { paint.color=0xFFFFF3ED.toInt();canvas.drawRect(axis+today*col,0f,axis+(today+1)*col,height.toFloat(),paint) }
        paint.strokeWidth=resources.displayMetrics.density*.6f
        for(i in 0..7) { paint.color=UiTheme.line;val x=axis+i*col;canvas.drawLine(x,0f,x,height.toFloat(),paint) }
        for(h in firstHour..lastHour) {
            val y=((h-firstHour)*hour).toFloat();paint.color=UiTheme.line;canvas.drawLine(axis.toFloat(),y,width.toFloat(),y,paint)
            if(h<lastHour) { paint.color=0xFFF0F2F6.toInt();canvas.drawLine(axis.toFloat(),y+hour/2,width.toFloat(),y+hour/2,paint) }
            paint.color=UiTheme.muted;paint.typeface=Typeface.DEFAULT;paint.textSize=resources.displayMetrics.scaledDensity*10f
            canvas.drawText(String.format(java.util.Locale.ROOT,"%02d:00",h),UiTheme.dp(context,2).toFloat(),y+UiTheme.dp(context,13),paint)
        }
    }
}
