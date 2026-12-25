package com.group7.eventtodo

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** QA-only preview and navigation checks. No preview is ever confirmed or saved. */
class ReviewDeviceProbe:Instrumentation() {
    private lateinit var out:File
    private val checks=JSONObject()
    override fun onCreate(arguments:Bundle?) { super.onCreate(arguments);start() }
    private fun views():List<View> {
        val result=mutableListOf<View>()
        fun walk(v:View) { if(v.isShown)result.add(v);if(v is ViewGroup)for(i in 0 until v.childCount)walk(v.getChildAt(i)) }
        WindowInspector.getGlobalWindowViews().reversed().forEach { walk(it) };return result
    }
    private fun find(test:(View)->Boolean):View {
        repeat(60) {
            var v:View?=null;runOnMainSync { v=views().firstOrNull(test) }
            if(v!=null)return v!!;SystemClock.sleep(100)
        };error("Missing review control")
    }
    private fun click(test:(View)->Boolean) { val v=find(test);runOnMainSync { v.performClick() };waitForIdleSync();SystemClock.sleep(150) }
    private fun text(caption:String)=find { it is TextView && it.text.toString()==caption }
    private fun desc(caption:String)=find { it.contentDescription?.toString()==caption }
    private fun record(name:String,ok:Boolean) { check(ok) { name };checks.put(name,true) }
    private fun shot(name:String) {
        waitForIdleSync();SystemClock.sleep(200)
        val bmp=uiAutomation.takeScreenshot()!!
        File(out,"$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) };bmp.recycle()
    }
    private fun position(view:View):Pair<Int,Int> { val xy=IntArray(2);runOnMainSync { view.getLocationOnScreen(xy) };return xy[0] to xy[1] }
    override fun onStart() {
        try {
            check(targetContext.packageName=="com.group7.eventtodo.qa")
            out=File(targetContext.filesDir,"review-page-acceptance").apply { mkdirs() }
            val activity=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            waitForIdleSync()
            val before=Core.call(activity,"list_tasks")
            val poster=context.assets.open("review-poster.png").use { BitmapFactory.decodeStream(it) }
            var backCount=0;var originalCount=0
            lateinit var planner:PlannerUi
            runOnMainSync { planner=PlannerUi(activity,{}, {}, { originalCount++ }, { true }, { poster }) }
            val seed=JSONObject().put("title","社區讀書分享會").put("date","2026-12-05").put("start_time","14:00").put("end_time","16:00")
                .put("location","社區活動中心201室").put("category","個人活動").put("_progress","第 1 筆，共 2 筆")
            runOnMainSync { planner.review(seed,onCancel={ backCount++ }) }
            val page=find { it.tag=="review-page" }
            record("full_width_review_page",page.width==activity.resources.displayMetrics.widthPixels)
            record("friendly_date_and_weekday",text("2026年12月5日 星期六").isShown)
            record("source_thumbnail",desc("辨識來源縮圖，點選查看原圖").isShown)
            record("separate_field_edit_controls",desc("修改活動日期").isShown && desc("修改活動時間").isShown && desc("修改活動地點").isShown)
            click { it is Button && it.text.toString()=="查看原圖" };record("view_original_action",originalCount==1)
            shot("review-source-card")
            click { it.contentDescription?.toString()=="修改活動地點" }
            val location=desc("地點") as EditText
            runOnMainSync { location.setText("社區活動中心202室") }
            click { it is Button && it.text.toString()=="完成修改" }
            record("inline_location_edit_returns_to_preview",text("社區活動中心202室").isShown && find { it.tag=="review-page" }.isShown)
            record("inline_edit_preserves_date_and_time",text("2026年12月5日 星期六").isShown && text("14:00–16:00").isShown)
            record("editing_draft_does_not_save",Core.call(activity,"list_tasks")==before)
            click { it.contentDescription?.toString()=="返回草稿來源" }
            record("back_callback_once",backCount==1)
            val notes=JSONArray((1..40).map { "長備註測試 $it：請核對活動日期、時間與地點。" })
            runOnMainSync { planner.review(JSONObject(seed.toString()).put("year_inferred",true).put("notes",notes),onCancel={ backCount++ }) }
            val confirm=text("確認加入");val initial=position(confirm)
            val scroll=desc("活動資訊預覽") as ScrollView
            runOnMainSync { scroll.fullScroll(View.FOCUS_DOWN) };waitForIdleSync()
            record("confirm_stays_fixed_while_scrolling",position(confirm)==initial)
            val visible=Rect();var isVisible=false
            runOnMainSync { isVisible=confirm.getGlobalVisibleRect(visible) }
            record("confirm_visible_with_long_notes",isVisible && visible.height()>0)
            click { it.contentDescription?.toString()=="返回草稿來源" }
            record("back_and_long_notes_do_not_save",backCount==2 && Core.call(activity,"list_tasks")==before)
            File(out,"result.json").writeText(JSONObject().put("passed",true).put("checks",checks).put("fixture","UI-only preview; no OCR request or event save").toString(2))
            finish(Activity.RESULT_OK,Bundle().apply { putString("result","Review page checks passed: ${checks.length()}") })
        } catch(e:Throwable) {
            if(::out.isInitialized) { runCatching { shot("failure") };File(out,"result.json").writeText(JSONObject().put("passed",false).put("checks",checks).put("error",e.stackTraceToString()).toString(2)) }
            finish(Activity.RESULT_CANCELED,Bundle().apply { putString("error",e.toString()) })
        }
    }
}
