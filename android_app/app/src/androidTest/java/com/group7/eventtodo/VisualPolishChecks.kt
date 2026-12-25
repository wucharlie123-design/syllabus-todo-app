package com.group7.eventtodo

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.*
import android.view.inspector.WindowInspector
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.DayOfWeek

/** Controlled QA fixtures, always removed in finally; never operates on production. */
class VisualPolishChecks(private val test:Instrumentation,private var activity:Activity) {
    private val ctx=test.targetContext
    private val marker="__VISUAL_POLISH_QA__"
    private val out=File(ctx.filesDir,"visual-polish-acceptance").apply { mkdirs() }
    private val checks=JSONObject()
    private fun main(block:()->Unit)=test.runOnMainSync { block() }
    private fun views():List<View> {
        val result=mutableListOf<View>()
        fun walk(v:View) { if(v.isShown)result.add(v);if(v is ViewGroup)for(i in 0 until v.childCount)walk(v.getChildAt(i)) }
        WindowInspector.getGlobalWindowViews().reversed().forEach { walk(it) };return result
    }
    private fun find(predicate:(View)->Boolean):View {
        repeat(100) { var v:View?=null;main { v=views().firstOrNull(predicate) };if(v!=null)return v!!;SystemClock.sleep(100) }
        error("Visual control missing")
    }
    private fun desc(name:String)=find { it.contentDescription?.toString()==name }
    private fun text(name:String)=find { it is TextView && it.text.toString()==name }
    private fun tap(v:View) {
        main { v.requestRectangleOnScreen(Rect(0,0,v.width,v.height),true) };test.waitForIdleSync();SystemClock.sleep(100)
        val xy=IntArray(2);main { v.getLocationOnScreen(xy) }
        val x=xy[0]+v.width/2f;val y=xy[1]+v.height/2f;val at=SystemClock.uptimeMillis()
        test.sendPointerSync(MotionEvent.obtain(at,at,MotionEvent.ACTION_DOWN,x,y,0))
        test.sendPointerSync(MotionEvent.obtain(at,at+60,MotionEvent.ACTION_UP,x,y,0));test.waitForIdleSync();SystemClock.sleep(150)
    }
    private fun point(v:View):Pair<Int,Int> { val xy=IntArray(2);main { v.getLocationOnScreen(xy) };return xy[0] to xy[1] }
    private fun record(name:String,ok:Boolean) { check(ok) { name };checks.put(name,true) }
    private fun shot(name:String) { test.waitForIdleSync();SystemClock.sleep(150);val b=test.uiAutomation.takeScreenshot()!!;File(out,"$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) };b.recycle() }
    private fun allTasks():List<JSONObject> { val a=Core.arrayCall(ctx,"list_tasks");return (0 until a.length()).map { a.getJSONObject(it) } }
    private fun cleanup() {
        allTasks().filter { it.optString("source_text")==marker }.forEach { ReminderScheduler.cancel(ctx,Core.objectCall(ctx,"delete_task",it.getInt("id"))) }
        val db=android.database.sqlite.SQLiteDatabase.openDatabase(ctx.getDatabasePath("event_todo.db").absolutePath,null,android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)
        try {
            val owned=mutableListOf<String>()
            db.rawQuery("SELECT id,template_json FROM event_series",null).use { cursor ->
                while(cursor.moveToNext())if(JSONObject(cursor.getString(1)).optString("source_text")==marker)owned.add(cursor.getString(0))
            }
            owned.forEach { id ->
                val count=db.rawQuery("SELECT COUNT(*) FROM tasks WHERE series_id=?",arrayOf(id)).use { it.moveToFirst();it.getInt(0) }
                if(count==0)db.delete("event_series","id=?",arrayOf(id))
            }
        } finally { db.close() }
    }
    fun run():Int {
        check(ctx.packageName=="com.group7.eventtodo.qa");cleanup()
        val originalIds=allTasks().map { it.getInt("id") }.toSet()
        val monday=LocalDate.now().with(DayOfWeek.MONDAY)
        val created=mutableListOf<Int>()
        fun save(title:String,day:Int,start:String,end:String,repeat:Boolean=true):List<Int> {
            val seed=JSONObject().put("title",title).put("date",monday.plusDays(day.toLong()).toString()).put("start_time",start).put("end_time",end)
                .put("location","活動中心").put("source_text",marker).put("confirmed",true).put("activity_type",if(repeat)"repeat" else "single").put("category","個人活動")
            if(repeat)seed.put("frequency","weekly").put("weekdays",JSONArray(listOf(day+1))).put("ending","count").put("repeat_count",2)
            val a=Core.objectCall(ctx,"planner_call","save_event",seed.toString(),0).getJSONArray("task_ids")
            val ids=(0 until a.length()).map { a.getInt(it) };created.addAll(ids);return ids
        }
        try {
            save("讀書會",0,"09:00","10:30")
            val series=save("設計討論",1,"10:00","12:00",true)
            val collision=save("社團會議",1,"11:00","12:30").first()
            val unknown=save("活動待確認",2,"","").first()
            save("運動",3,"19:00","20:00")
            save("晨間活動",4,"07:00","08:00")
            save("晚間活動",6,"23:00","23:45")
            val single=save("僅日曆顯示",5,"15:00","16:00",false)
            val collisionSeries=allTasks().first { it.getInt("id")==collision }.getString("series_id")
            val mainSeries=allTasks().first { it.getInt("id")==series.first() }.getString("series_id")
            Core.call(ctx,"planner_call","set_priority",series.first(),"future")
            activity=test.startActivitySync(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK));test.waitForIdleSync()
            val navNames=listOf("待辦","日曆","每週","新增","對話")
            val nav=navNames.map { desc(it) }
            record("navigation_icon_centers_aligned",nav.map { point(it).second+it.height/2 }.distinct().size==1)
            val navigation=find { it.tag=="bottom-navigation" }
            val root=navigation.parent as View
            record("navigation_fills_root_width",point(navigation).first==point(root).first && navigation.width==root.width)
            record("navigation_equal_width_buttons",nav.maxOf { it.width }-nav.minOf { it.width }<=1)
            record("navigation_flush_with_bottom",point(navigation).second+navigation.height==point(root).second+root.height)
            record("navigation_blends_with_page",(navigation.background as? android.graphics.drawable.ColorDrawable)?.color==UiTheme.cream)
            record("navigation_has_one_feedback_layer",nav.all { it.background is RippleDrawable && it.foreground==null })
            val month=nav[1];val background=month.background;tap(month)
            record("tap_keeps_same_feedback_drawable",month.background===background)
            val monthPage=find { it.tag=="month-page" };tap(month)
            record("same_tab_does_not_rebuild_page",find { it.tag=="month-page" }===monthPage)
            shot("month")
            tap(nav[2]);val grid=find { it is WeekScheduleView } as WeekScheduleView
            val weekdayButtons=(0..6).map { desc("查看每週${"一二三四五六日"[it]}行程") as Button }
            record("weekly_seven_columns",weekdayButtons.all { it.isShown })
            record("weekday_labels_have_no_date_numbers",weekdayButtons.map { it.text.toString() }=="一二三四五六日".map { it.toString() })
            record("weekday_labels_share_alignment",weekdayButtons.map { point(it).second+it.height/2 }.distinct().size==1)
            record("weekly_card_has_rounded_clipping",find { it.tag=="weekly-timetable-card" }.clipToOutline)
            record("weekly_early_late_hours_preserved",grid.firstHour<=7 && grid.lastHour==24)
            record("weekly_all_timed_fixtures_visible",grid.placements.count { it.task.getInt("id") in created }==6)
            record("unknown_time_not_given_fake_duration",grid.placements.none { it.task.getInt("id")==unknown })
            val paired=grid.placements.filter { it.task.optString("series_id") in listOf(mainSeries,collisionSeries) }
            record("conflicts_have_separate_lanes",paired.size==2 && paired.all { it.lanes>=2 } && paired.map { it.lane }.distinct().size==2)
            record("weekly_keeps_lower_priority_events",grid.placements.any { it.task.optString("series_id")==collisionSeries })
            record("narrow_overlap_blocks_do_not_break_time_strings",grid.placements.withIndex().filter { it.value.lanes>1 }.all { (index,p)->(grid.getChildAt(index) as Button).text.toString()==p.task.getString("title") })
            val seriesTasks=allTasks().filter { it.getInt("id") in series }
            record("repeat_occurrences_share_color",seriesTasks.map { UiTheme.eventColor(it) }.distinct().size==1)
            val weeklyBackground=nav[2].background;tap(nav[2]);record("weekly_reselect_keeps_view_and_feedback",find { it is WeekScheduleView }===grid && nav[2].background===weeklyBackground)
            var hasWeekControls=false;main { hasWeekControls=views().any { it.contentDescription?.toString() in listOf("上一週","下一週","回到本週") } }
            record("fixed_week_has_no_date_navigation",!hasWeekControls)
            record("single_events_stay_out_of_fixed_week",grid.placements.none { it.task.getInt("id") in single })
            val day=desc("查看每週二行程");val header=point(day)
            val scroll=desc("週課表捲動區") as ScrollView
            main { scroll.isSmoothScrollingEnabled=false;scroll.fullScroll(View.FOCUS_DOWN) };test.waitForIdleSync()
            record("weekday_header_stays_fixed",point(day)==header)
            main { scroll.isFocusableInTouchMode=true;scroll.requestFocus();scroll.scrollTo(0,UiTheme.dp(ctx,64)) };test.waitForIdleSync();shot("weekly")
            tap(day);record("day_header_opens_readable_agenda",text("設計討論\n10:00–12:00 · 活動中心").isShown)
            tap(find { it.contentDescription?.toString()?.startsWith("返回")==true })
            tap(find { it is Button && it.text.toString().startsWith("時間待確認 ·") });record("unknown_activity_is_accessible",text("活動待確認\n時間待確認 · 活動中心").isShown)
            tap(find { it.contentDescription?.toString()?.startsWith("返回")==true })
            tap(text("新增每週重複待辦"));tap(desc("修改重複規則"))
            val pills="一二三四五六日".map { desc("星期$it") as CheckBox }
            record("weekday_pills_share_alignment",pills.map { point(it).second+it.height/2 }.distinct().size==1)
            val pill=pills.first { !it.isChecked };val old=pill.isChecked;val pillBg=pill.background;tap(pill)
            record("weekday_single_tap_toggles_once",pill.isChecked!=old && pill.background===pillBg)
            shot("repeat-editor")
            val name=desc("活動名稱") as EditText
            val nameLabel=text("活動名稱") as TextView
            record("field_label_and_value_share_text_start",kotlin.math.abs(point(nameLabel).first+nameLabel.paddingLeft-point(name).first-name.compoundPaddingLeft)<=1)
            val frequency=desc("重複頻率") as Spinner;val frequencyLabel=text("重複頻率") as TextView
            val selected=frequency.selectedView as TextView
            record("spinner_label_and_value_share_text_start",kotlin.math.abs(point(frequencyLabel).first+frequencyLabel.paddingLeft-point(selected).first-selected.paddingLeft)<=1)
            tap(name);SystemClock.sleep(600)
            var keyboard=0;main { keyboard=ViewCompat.getRootWindowInsets(name)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0 }
            val done=text("完成修改")
            val display=android.util.DisplayMetrics();activity.windowManager.defaultDisplay.getRealMetrics(display)
            File(out,"keyboard-metrics.json").writeText(JSONObject().put("display_height",display.heightPixels).put("ime_bottom",keyboard).put("footer_bottom",point(done).second+done.height).toString())
            record("editor_footer_above_keyboard",keyboard>0 && point(done).second+done.height<=display.heightPixels-keyboard+2)
            shot("editor-keyboard");test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);SystemClock.sleep(300)
            tap(desc("返回修改重複活動"));tap(desc("返回草稿來源"))
            tap(desc("新增"));var panels=0;main { panels=views().count { it.tag=="bottom-panel" } }
            record("single_add_tap_opens_one_panel",panels==1)
            val menuButtons=listOf("匯入圖片","拍照辨識","手動新增").map { text(it) as Button }
            var menuUnclipped=true
            main { menuButtons.forEach { val rect=Rect();if(!it.getGlobalVisibleRect(rect) || rect.height()<it.height-1)menuUnclipped=false } }
            record("menu_text_alignment_and_full_visibility",menuUnclipped && menuButtons.all { (it.gravity and Gravity.VERTICAL_GRAVITY_MASK)==Gravity.CENTER_VERTICAL } && menuButtons.map { point(it).first+it.compoundPaddingLeft }.distinct().size==1)
            shot("add-menu");tap(desc("關閉新增待辦"))
            tap(desc("工具與設定"));shot("settings");tap(desc("關閉工具與設定"))
            tap(nav[0]);shot("tasks")
            tap(nav[4]);shot("chat")
            record("fixture_operations_keep_original_ids",allTasks().filter { it.getInt("id") in originalIds }.size==originalIds.size)
            File(out,"result.json").writeText(JSONObject().put("passed",true).put("checks",checks).put("fixture_ids",JSONArray(created)).toString(2))
        } catch(e:Throwable) {
            runCatching { shot("failure") };File(out,"result.json").writeText(JSONObject().put("passed",false).put("checks",checks).put("error",e.stackTraceToString()).toString(2));throw e
        } finally {
            cleanup();File(out,"cleanup.json").writeText(JSONObject().put("remaining_fixture_tasks",allTasks().count { it.optString("source_text")==marker }).toString())
        }
        return checks.length()
    }
}
