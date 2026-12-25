package com.group7.eventtodo

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.provider.CalendarContract
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.*
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.ZoneId

/** Native clock/intent/ownership checks; never accesses or writes real calendars. */
class CalendarDeviceChecks(private val test:Instrumentation,private val activity:Activity) {
    private val checks=JSONObject()
    private val out=File(test.targetContext.filesDir,"external-calendar-acceptance").apply { mkdirs() }
    private fun record(key:String,ok:Boolean) { check(ok) { key };checks.put(key,true) }
    private fun main(action:()->Unit)=test.runOnMainSync { action() }
    private fun views():List<View> {
        val result=mutableListOf<View>()
        fun walk(v:View) { if(v.isShown)result.add(v);if(v is ViewGroup)for(i in 0 until v.childCount)walk(v.getChildAt(i)) }
        WindowInspector.getGlobalWindowViews().reversed().forEach { walk(it) };return result
    }
    private fun find(predicate:(View)->Boolean):View {
        repeat(120) { var v:View?=null;main { v=views().firstOrNull(predicate) };if(v!=null)return v!!;SystemClock.sleep(100) }
        error("Calendar control missing")
    }
    private fun text(s:String)=find { it is TextView && it.text.toString()==s }
    private fun click(v:View) {
        main {
            var p=v.parent;var list:AdapterView<*>?=null
            while(p!=null) { if(p is AdapterView<*>) { list=p;break };p=p.parent }
            if(list==null)v.performClick() else { val i=list.getPositionForView(v);list.performItemClick(v,i,list.adapter.getItemId(i)) }
        };test.waitForIdleSync()
    }
    private fun shot(name:String) {
        test.waitForIdleSync();SystemClock.sleep(500)
        val image=test.uiAutomation.takeScreenshot()!!
        File(out,"$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) };image.recycle()
    }
    private fun event(id:Int,day:String="2027-04-23",start:String="10:00:00",end:String?="11:00:00")=JSONObject()
        .put("id",id).put("title","行事曆測試$id").put("location","測試教室").put("description","來自 SnaPlan")
        .put("completed",0).put("updated_at",1800000000000L).put("all_day",false).put("point_event",end==null)
        .put("start_local","${day}T$start").put("end_local",end?.let { "${day}T$it" } ?: JSONObject.NULL)
    private fun snapshot(vararg events:JSONObject)=JSONObject().put("events",JSONArray(events.toList()))
        .put("issues",JSONArray()).put("live_task_ids",JSONArray(events.map { it.getInt("id") }))
    private class FakeCalendar:CalendarDestination {
        data class Row(val calendar:Long,val marker:String,var event:JSONObject)
        val rows=mutableMapOf<Long,Row>();var next=100L;var created=0;var updated=0;var deleted=0
        override fun find(calendar:Long,marker:String)=rows.entries.firstOrNull { it.value.calendar==calendar && it.value.marker==marker }?.key
        override fun owned(eventId:Long,calendar:Long,marker:String)=rows[eventId]?.let { it.calendar==calendar && it.marker==marker } ?: false
        override fun create(calendar:Long,marker:String,event:JSONObject):Long {
            val id=next++;rows[id]=Row(calendar,marker,JSONObject(event.toString()));created++;return id
        }
        override fun update(eventId:Long,calendar:Long,marker:String,event:JSONObject) {
            check(owned(eventId,calendar,marker));rows[eventId]!!.event=JSONObject(event.toString());updated++
        }
        override fun delete(eventId:Long,calendar:Long,marker:String) { if(owned(eventId,calendar,marker)) { rows.remove(eventId);deleted++ } }
    }
    fun run():Int {
        check(test.targetContext.packageName=="com.group7.eventtodo.qa")
        record("google_picker_label_has_no_duplicate_account",CalendarBridge.targetLabel(CalendarBridge.Target(1,"test@example.com","test@example.com","com.google"))=="Google 日曆\ntest@example.com")
        record("local_picker_label_is_clear",CalendarBridge.targetLabel(CalendarBridge.Target(2,"My calendar","My calendar","LOCAL"))=="手機日曆\n儲存在這支手機")
        val zone=ZoneId.of("Asia/Taipei")
        val projected=CalendarBridge.project(snapshot(event(1),event(2)),zone)
        val first=projected.getJSONArray("events").getJSONObject(0)
        record("timed_projection_uses_real_utc",first.getString("start_utc")=="2027-04-23T02:00:00Z")
        val point=CalendarBridge.project(snapshot(event(5,end=null)),zone).getJSONArray("events").getJSONObject(0)
        record("point_projection_does_not_invent_duration",point.getLong("end_ms")==point.getLong("begin_ms") && point.isNull("end_utc"))
        val allDay=JSONObject().put("id",6).put("title","全天").put("all_day",true).put("start_date","2027-04-23").put("end_date","2027-04-24")
        val dateOnly=CalendarBridge.project(snapshot(allDay),zone).getJSONArray("events").getJSONObject(0)
        record("all_day_uses_utc_date_boundary",dateOnly.getString("timezone")=="UTC" && dateOnly.getLong("end_ms")-dateOnly.getLong("begin_ms")==86400000L)
        val gap=CalendarBridge.project(snapshot(event(7,"2027-03-28","02:30:00","03:30:00")),ZoneId.of("Europe/Amsterdam"))
        record("dst_gap_is_reported_not_silently_shifted",gap.getJSONArray("events").length()==0 && gap.getJSONArray("issues").length()==1)
        val intent=CalendarBridge.insertIntent(first)
        record("calendar_intent_requires_external_user_save",intent.action==Intent.ACTION_INSERT && intent.data==CalendarContract.Events.CONTENT_URI)
        record("calendar_intent_preserves_title_and_start",intent.getStringExtra(CalendarContract.Events.TITLE)==first.getString("title") && intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,0)==first.getLong("begin_ms"))
        val namespace=CalendarBridge.namespace(test.targetContext)
        record("own_calendar_deep_link_resolves",CalendarBridge.taskFromUri(test.targetContext,Uri.parse(CalendarBridge.marker(namespace,5)))==5)
        record("foreign_calendar_deep_link_rejected",CalendarBridge.taskFromUri(test.targetContext,Uri.parse("snaplan://task/another-installation/5"))==null)

        val target=FakeCalendar();val engine=CalendarSync(target,"fixture-installation")
        val mappings=mutableMapOf<Int,JSONObject>()
        fun links()=JSONArray(mappings.values.toList())
        fun remember(item:JSONObject) { mappings[item.getInt("task_id")]=JSONObject(item.toString()) }
        fun forget(id:Int) { mappings.remove(id) }
        val plan=engine.plan(projected,links(),42)
        record("sync_previews_new_events",plan.size==2 && plan.all { it.kind=="新增" } && target.rows.isEmpty())
        val result=engine.apply(plan,42,projected,::remember,::forget)
        record("confirmed_sync_records_two_links",result.getInt("done")==2 && target.created==2 && mappings.size==2)
        record("repeat_sync_does_not_duplicate",engine.plan(projected,links(),42).isEmpty() && target.created==2)
        val changed=JSONObject(projected.toString()).apply { getJSONArray("events").getJSONObject(0).put("title","已修改名稱") }
        val update=engine.plan(changed,links(),42)
        engine.apply(update,42,changed,::remember,::forget)
        record("source_edit_updates_existing_external_event",update.size==1 && update.single().kind=="更新" && target.created==2 && target.updated==1)
        val externallyRemoved=mappings[1]!!.getLong("event_id");target.rows.remove(externallyRemoved)
        engine.apply(engine.plan(changed,links(),42),42,changed,::remember,::forget)
        record("deleted_external_copy_is_recreated_without_duplicate",target.created==3 && target.rows.size==2)
        val removed=JSONObject(changed.toString()).put("events",JSONArray().put(changed.getJSONArray("events").getJSONObject(0))).put("live_task_ids",JSONArray(listOf(1)))
        val deletes=engine.plan(removed,links(),42);engine.apply(deletes,42,removed,::remember,::forget)
        record("source_deletion_removes_only_linked_copy",deletes.size==1 && deletes.single().kind=="刪除" && target.rows.size==1)
        target.rows[99]=FakeCalendar.Row(42,"another-owner",first)
        mappings[88]=JSONObject().put("task_id",88).put("calendar_id",42).put("event_id",99).put("fingerprint","a".repeat(64))
        engine.apply(engine.plan(removed,links(),42),42,removed,::remember,::forget)
        record("foreign_external_event_is_never_deleted",target.rows.containsKey(99L))
        val invalid=JSONObject().put("events",JSONArray()).put("issues",JSONArray().put(JSONObject().put("id",1))).put("live_task_ids",JSONArray(listOf(1)))
        record("incomplete_live_source_does_not_delete_existing_copy",engine.plan(invalid,links(),42).isEmpty())
        val newSource=CalendarBridge.project(snapshot(event(3)),zone)
        val next=engine.plan(newSource,JSONArray(),42)
        val failed=engine.apply(next,42,newSource,{ error("disk failure") },::forget)
        record("link_write_failure_cleans_new_external_copy",failed.getJSONArray("errors").length()==1 && target.find(42,CalendarBridge.marker("fixture-installation",3))==null)
        val stale=JSONObject(newSource.toString()).apply { getJSONArray("events").getJSONObject(0).put("title","剛剛又修改") }
        val refused=engine.apply(next,42,stale,::remember,::forget)
        record("stale_sync_plan_requires_new_preview",refused.getInt("done")==0 && refused.getJSONArray("errors").length()==1)

        var fixture=0
        val oldOrientation=activity.requestedOrientation
        try {
            main { activity.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT };SystemClock.sleep(600)
            val seed=JSONObject().put("title","外部行事曆測試").put("date","2027-04-23").put("start_time","10:00").put("end_time","11:00")
                .put("location","測試教室").put("source_text","__EXTERNAL_CALENDAR_QA__").put("confirmed",true).put("activity_type","single")
            fixture=Core.objectCall(test.targetContext,"planner_call","save_event",seed.toString(),0).getJSONArray("task_ids").getInt(0)
            val exported=CalendarBridge.payload(test.targetContext,fixture,true)
            val ics=CalendarBridge.ics(test.targetContext,exported)
            record("python_bridge_builds_real_ics",ics.contains("BEGIN:VCALENDAR\r\n") && ics.contains("SUMMARY:外部行事曆測試"))
            val file=File(File(test.targetContext.cacheDir,"calendar_exports").apply { mkdirs() },"qa-fixture.ics").apply { writeText(ics) }
            try {
                val uri=FileProvider.getUriForFile(test.targetContext,"${test.targetContext.packageName}.files",file)
                record("ics_file_provider_scope_is_readable",test.targetContext.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }==ics)
            } finally { file.delete() }
            click(find { it.contentDescription?.toString()=="工具與設定" });click(text("外部行事曆與匯出"))
            record("calendar_tools_available_without_granting_permissions",text("另存 .ics 行事曆").isShown && find { it is TextView && it.text.toString() in listOf("連結手機／Google 日曆","預覽並同步") }.isShown)
            shot("calendar-tools");click(find { it.contentDescription?.toString()=="退出外部行事曆" })
            val task=Core.objectCall(test.targetContext,"get_task",fixture)
            val details=MainActivity::class.java.getDeclaredMethod("showTaskDetails",JSONObject::class.java).apply { isAccessible=true }
            main { details.invoke(activity,task) };test.waitForIdleSync()
            click(text("外部行事曆"));click(text("另存這筆活動 .ics"))
            record("export_requires_data_review",text("確認日曆資料").isShown && text("確認繼續").isShown)
            shot("export-review");click(text("返回"))
        } finally {
            if(fixture>0)Core.call(test.targetContext,"delete_task",fixture)
            main { activity.requestedOrientation=oldOrientation }
        }
        File(out,"result.json").writeText(JSONObject().put("passed",true).put("checks",checks).put("real_calendar_access",false).toString(2))
        return checks.length()
    }
}
