package com.group7.eventtodo

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.inspector.WindowInspector
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** QA-only controlled UI flow. Never targets the production application. */
class PlannerDeviceProbe:Instrumentation() {
    private val prefix="__PLANNER_UI__ "
    private val checks=JSONObject()
    private lateinit var output:File
    private var cleanupOnly=false
    private var visualOnly=false
    private var startupOnly=false
    private var mediaOnly=false
    private var calendarOnly=false
    private var realCalendarOnly=false
    private var pickerOnly=false
    override fun onCreate(arguments:Bundle?) { super.onCreate(arguments);cleanupOnly=arguments?.getString("mode")=="cleanup";visualOnly=arguments?.getString("mode")=="visual";startupOnly=arguments?.getString("mode")=="startup";mediaOnly=arguments?.getString("mode")=="media";calendarOnly=arguments?.getString("mode")=="calendar";realCalendarOnly=arguments?.getString("mode")=="real-calendar";pickerOnly=arguments?.getString("mode")=="calendar-picker";start() }
    private fun roots():List<View> = WindowInspector.getGlobalWindowViews().reversed()
    private fun allViews():List<View> {
        val result=mutableListOf<View>()
        fun walk(v:View) { if(v.isShown)result.add(v);if(v is ViewGroup)for(i in 0 until v.childCount)walk(v.getChildAt(i)) }
        roots().forEach { walk(it) };return result
    }
    private fun find(predicate:(View)->Boolean):View? {
        var result:View?=null;runOnMainSync { result=allViews().firstOrNull(predicate) };return result
    }
    private fun waitView(description:String,predicate:(View)->Boolean):View {
        val until=SystemClock.elapsedRealtime()+15000
        do { find(predicate)?.let { return it };SystemClock.sleep(150) }while(SystemClock.elapsedRealtime()<until)
        var list="";runOnMainSync { list=allViews().filterIsInstance<TextView>().joinToString(" | ") { it.text.toString() } }
        error("Missing $description; screen=$list")
    }
    private fun tap(v:View) {
        runOnMainSync { v.requestRectangleOnScreen(Rect(0,0,v.width,v.height),true) }
        waitForIdleSync();SystemClock.sleep(100)
        val xy=IntArray(2);var width=0;var height=0
        runOnMainSync { v.getLocationOnScreen(xy);width=v.width;height=v.height }
        check(width>0 && height>0) { "Control has no size" }
        val x=xy[0]+width/2f;val y=xy[1]+height/2f
        val at=SystemClock.uptimeMillis()
        sendPointerSync(MotionEvent.obtain(at,at,MotionEvent.ACTION_DOWN,x,y,0))
        sendPointerSync(MotionEvent.obtain(at,at+50,MotionEvent.ACTION_UP,x,y,0))
        waitForIdleSync();SystemClock.sleep(180)
    }
    private fun cleanIconLabel(label:String)=label.trimStart('✓','▦','✎','♧','★',' ')
    private fun click(label:String) {
        tap(waitView(label) { it is TextView && it !is EditText && it.text.toString()==cleanIconLabel(label) })
    }
    private fun desc(description:String) {
        tap(waitView(description) { it.contentDescription?.toString()==description })
    }
    private fun input(description:String,value:String) {
        val v=waitView(description) { it is EditText && it.contentDescription?.toString()==description } as EditText
        runOnMainSync { v.setText(value) };waitForIdleSync()
    }
    private fun select(description:String,index:Int) {
        val v=waitView(description) { it is Spinner && it.contentDescription?.toString()==description } as Spinner
        runOnMainSync { v.setSelection(index) };waitForIdleSync();SystemClock.sleep(200)
    }
    private fun contains(text:String)=find { it is TextView && it.text.toString().contains(text) }!=null
    private fun rows():List<JSONObject> {
        val a=Core.arrayCall(targetContext,"list_tasks")
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.getString("title").startsWith(prefix) }
    }
    private fun record(key:String,condition:Boolean) { check(condition) { key };checks.put(key,true) }
    private fun shot(name:String) {
        waitForIdleSync();SystemClock.sleep(150)
        val bitmap=uiAutomation.takeScreenshot() ?: error("Screenshot failed")
        File(output,"$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
    }
    private fun send(message:String) { input("行程助手輸入",message);desc("送出") }
    private fun create(name:String,from:String,to:String,priority:String?=null,expectedOptions:Int=0) {
        send("新增2027/04/23 $from–$to $prefix$name 在測試地點")
        click("編輯草稿／確認加入")
        waitView("review") { it is Button && it.text.toString()=="確認加入" }
        if(name=="分享會") {
            shot("review-single")
            tap(waitView("category") { it is Button && it.text.toString().startsWith("加入行事曆：") });click("工作")
            record("calendar_category_review",contains("加入行事曆：工作"))
        }
        click("✓ 確認加入")
        if(priority!=null) {
            waitView("conflicts") { it is Button && it.text.toString()=="確認優先行程" }
            var options=0;runOnMainSync { options=allViews().filterIsInstance<RadioButton>().count { it.contentDescription?.toString()?.startsWith("優先選擇：")==true } }
            record("${name}_all_conflict_options",options==expectedOptions)
            desc("優先選擇：$prefix$priority")
            if(expectedOptions==4)shot("four-way-conflict")
            click("確認優先行程")
        }
        waitView("save complete") { it is TextView && it.text.toString().contains("已確認加入") }
    }
    override fun onStart() {
        try {
            check(targetContext.packageName=="com.group7.eventtodo.qa")
            output=File(targetContext.filesDir,"planner-ui-acceptance").apply { mkdirs() }
            val activity=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            waitForIdleSync()
            waitView("home ready") { it.contentDescription?.toString()=="工具與設定" }
            if(pickerOnly) {
                val ui=ExternalCalendarUi(activity,java.util.concurrent.Executor { Thread(it,"qa-calendar-picker").start() })
                val select=ExternalCalendarUi::class.java.getDeclaredMethod("selectCalendar").apply { isAccessible=true }
                runOnMainSync { select.invoke(ui) }
                val button=waitView("calendar picker confirm") { it is Button && it.text.toString()=="連結並預覽" }
                var single=false;var options=0
                runOnMainSync { allViews().filterIsInstance<ListView>().firstOrNull()?.let { single=it.choiceMode==ListView.CHOICE_MODE_SINGLE;options=it.count } }
                record("calendar_picker_has_single_choice",single && options>0)
                record("calendar_picker_explicit_confirmation",button.isShown)
                shot("calendar-picker-fixed")
                click("取消")
                File(output,"picker-result.json").writeText(JSONObject().put("passed",true).put("checks",checks).put("no_calendar_writes",true).toString(2))
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","Calendar picker checks passed: 2") });return
            }
            if(realCalendarOnly) {
                val count=RealCalendarChecks(this).run()
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","Real calendar checks passed: $count") });return
            }
            if(calendarOnly) {
                val count=CalendarDeviceChecks(this,activity).run()
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","External calendar checks passed: $count") });return
            }
            if(mediaOnly) {
                val count=MediaReminderChecks(this,activity).run()
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","Media/reminder checks passed: $count") });return
            }
            if(startupOnly) {
                val count=StartupChecks(this,activity).run()
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","Startup checks passed: $count") });return
            }
            if(visualOnly) {
                val count=VisualPolishChecks(this,activity).run()
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","Visual polish checks passed: $count") });return
            }
            // Remove only leftovers from this explicitly named QA scenario.
            rows().forEach { ReminderScheduler.cancel(targetContext,Core.objectCall(targetContext,"delete_task",it.getInt("id"))) }
            if(cleanupOnly) {
                runOnMainSync { activity.getPreferences(android.content.Context.MODE_PRIVATE).edit().putString("last_category","個人活動").commit() }
                File(output,"cleanup.json").writeText(JSONObject().put("remaining_test_tasks",rows().size).put("only_prefix",prefix).toString())
                finish(Activity.RESULT_OK,Bundle().apply { putString("result","Only controlled QA activities removed") });return
            }
            desc("對話")
            record("chat_replaces_more",find { it.contentDescription?.toString()=="更多" }==null)
            record("settings_in_header",find { it.contentDescription?.toString()=="工具與設定" }!=null)
            var navCount=0
            runOnMainSync { navCount=allViews().filterIsInstance<NavigationIcon>().count { it.contentDescription?.toString() in listOf("待辦","日曆","每週","新增","對話") && it.text.isEmpty() } }
            record("five_vector_navigation_icons_without_text",navCount==5)
            shot("chat-empty")
            tap(waitView("composer") { it is EditText && it.contentDescription?.toString()=="行程助手輸入" })
            SystemClock.sleep(500)
            val visible=Rect();val inputRect=Rect()
            val composer=waitView("composer") { it is EditText && it.contentDescription?.toString()=="行程助手輸入" }
            runOnMainSync { activity.window.decorView.getWindowVisibleDisplayFrame(visible);composer.getGlobalVisibleRect(inputRect) }
            record("composer_above_keyboard",inputRect.height()>0 && inputRect.bottom<=visible.bottom)
            shot("chat-keyboard")
            val beforeGuided=Core.arrayCall(targetContext,"list_tasks").length()
            send("我想新增一個活動")
            record("generic_create_asks_name",contains("活動名稱是什麼"))
            record("generic_create_no_premature_draft",find { it is Button && it.text.toString()=="編輯草稿／確認加入" }==null)
            shot("guided-create-start")
            send("讀書會");record("guided_asks_date",contains("想安排在哪一天"))
            send("明天");record("guided_asks_time",contains("活動在幾點"))
            send("下午三點到五點");record("guided_asks_location",contains("活動在哪裡"))
            send("圖書館");record("guided_ready_for_confirmation",contains("草稿：讀書會") && contains("圖書館"))
            record("guided_conversation_does_not_save",Core.arrayCall(targetContext,"list_tasks").length()==beforeGuided)
            shot("guided-create-ready")
            click("取消這次操作")
            send("新增2027/04/23 14:00–16:00 ${prefix}分享會 在測試地點")
            record("draft_does_not_write",rows().isEmpty())
            send("取消")
            create("分享會","14:00","16:00")
            record("assistant_create_commits_once",rows().size==1)
            create("讀書會","15:00","17:00","分享會",2)
            record("second_event_hidden",rows().first { it.getString("title")==prefix+"讀書會" }.isNull("hidden_by")==false)
            create("運動","16:00","17:00","運動",2)
            record("chain_keeps_first_and_third",rows().filter { it.isNull("hidden_by") }.map { it.getString("title") }.toSet()==setOf(prefix+"分享會",prefix+"運動"))
            create("聚餐","15:30","16:30","分享會",4)
            record("four_events_no_loss",rows().size==4)
            send("查詢2027/04/23行程")
            record("query_shows_hidden_events",contains(prefix+"讀書會") && contains(prefix+"聚餐"))
            shot("assistant-query")
            send("刪除2027/04/23的${prefix}讀書會")
            record("delete_confirmation_no_mutation",rows().size==4)
            click("確認刪除");record("delete_confirmed",rows().size==3)
            click("復原刪除");record("delete_undo",rows().size==4)
            desc("新增");click("手動新增");click("重複活動")
            input("活動名稱",prefix+"Weekly");input("活動日期","2027-04-01");input("開始時間","14:00");input("結束時間","16:00")
            select("重複頻率",1);desc("星期二");desc("星期四");select("結束條件",1);input("重複次數（1至366）","3")
            shot("repeat-editor")
            click("完成修改")
            click("單次活動");click("完成修改");click("重複活動")
            record("type_switch_preserves_title",(waitView("title") { it is EditText && it.contentDescription?.toString()=="活動名稱" } as EditText).text.toString()==prefix+"Weekly")
            record("type_switch_preserves_weekdays",(waitView("Tue") { it is CheckBox && it.contentDescription?.toString()=="星期二" } as CheckBox).isChecked && (waitView("Thu") { it is CheckBox && it.contentDescription?.toString()=="星期四" } as CheckBox).isChecked)
            click("完成修改");click("✓ 確認加入")
            val weekly=rows().filter { it.getString("title")==prefix+"Weekly" }
            record("weekly_three_occurrences",weekly.map { it.getString("event_date") }==listOf("2027-04-01","2027-04-06","2027-04-08"))
            record("weekly_series_link",weekly.map { it.getString("series_id") }.distinct().size==1)
            desc("日曆");repeat(4) { desc("下一個月") }
            record("calendar_april",contains("2027年4月"))
            record("calendar_priority_marker",contains("優先 ·"))
            shot("calendar")
            // Reopen database through a new process is tested by host after run.
            File(output,"result.json").writeText(JSONObject().put("checks",checks).put("passed",true).put("qa_task_ids",JSONArray(rows().map { it.getInt("id") })).toString(2))
            finish(Activity.RESULT_OK,Bundle().apply { putString("result","Planner UI checks passed: ${checks.length()}") })
        } catch(error:Throwable) {
            if(::output.isInitialized) { runCatching { shot("failure") };File(output,"error.txt").writeText(error.stackTraceToString());File(output,"result.json").writeText(JSONObject().put("checks",checks).put("passed",false).put("error",error.toString()).toString(2)) }
            finish(Activity.RESULT_CANCELED,Bundle().apply { putString("error",error.toString()) })
        }
    }
}
