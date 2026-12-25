package com.group7.eventtodo

import android.Manifest
import android.app.Instrumentation
import android.content.ContentUris
import android.content.pm.PackageManager
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Explicitly requested acceptance against the user's selected calendar; fixture-only writes. */
class RealCalendarChecks(private val test:Instrumentation) {
    fun run():Int {
        val ctx=test.targetContext
        check(ctx.packageName=="com.group7.eventtodo.qa")
        check(listOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR).all { ctx.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }) { "請先在 App 內允許日曆權限" }
        val calendar=ctx.getSharedPreferences("external_calendar",0).getLong("calendar_id",-1)
        check(calendar>0 && CalendarBridge.targets(ctx).any { it.id==calendar }) { "請先在 App 內選擇可寫入日曆" }
        val destination=ProviderCalendarDestination(ctx)
        val namespace=CalendarBridge.namespace(ctx)
        val engine=CalendarSync(destination,namespace)
        val checks=JSONObject()
        val out=File(ctx.filesDir,"real-calendar-acceptance").apply { mkdirs() }
        fun record(key:String,ok:Boolean) { check(ok) { key };checks.put(key,true) }
        // Recover only controlled fixtures left by an interrupted acceptance attempt.
        val leftovers=Core.arrayCall(ctx,"list_tasks")
        for(i in 0 until leftovers.length()) {
            val task=leftovers.getJSONObject(i)
            if(task.optString("source_text")=="__REAL_CALENDAR_QA__" && task.optString("title").startsWith("SnaPlan 同步驗收")) {
                val id=task.getInt("id");val marker=CalendarBridge.marker(namespace,id)
                destination.find(calendar,marker)?.let { destination.delete(it,calendar,marker) }
                check(destination.find(calendar,marker)==null) { "上次測試副本未清除" }
                Core.call(ctx,"external_calendar_call","forget",id)
                Core.call(ctx,"delete_task",id)
            }
        }
        val baseline=Core.arrayCall(ctx,"list_tasks").toString()
        var fixture=0
        var external:Long?=null
        fun allLinks()=Core.arrayCall(ctx,"external_calendar_call","links")
        fun links():JSONArray {
            val source=allLinks();return JSONArray((0 until source.length()).map { source.getJSONObject(it) }.filter { it.getInt("task_id")==fixture })
        }
        fun snapshot()=CalendarBridge.payload(ctx,fixture,true)
        fun apply(plan:List<CalendarSync.Change>,fresh:JSONObject) {
            val result=engine.apply(plan,calendar,fresh,
                { Core.call(ctx,"external_calendar_call","remember",it.toString()) },
                { Core.call(ctx,"external_calendar_call","forget",it) })
            check(result.getJSONArray("errors").length()==0) { "真實日曆寫入未完成："+result.getJSONArray("errors") }
        }
        fun read(id:Long):JSONObject?=ctx.contentResolver.query(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,id),
            arrayOf(CalendarContract.Events.TITLE,CalendarContract.Events.DTSTART,CalendarContract.Events.DTEND,CalendarContract.Events.DELETED),null,null,null)?.use {
            if(!it.moveToFirst() || it.getInt(3)!=0)null else JSONObject().put("title",it.getString(0)).put("start",it.getLong(1)).put("end",it.getLong(2))
        }
        try {
            val seed=JSONObject().put("title","SnaPlan 同步驗收（測試後自動刪除）").put("date","2027-04-23")
                .put("start_time","10:00").put("end_time","11:00").put("location","驗收用虛擬地點")
                .put("source_text","__REAL_CALENDAR_QA__").put("confirmed",true).put("activity_type","single")
            fixture=Core.objectCall(ctx,"planner_call","save_event",seed.toString(),0).getJSONArray("task_ids").getInt(0)
            var fresh=snapshot()
            val expected=fresh.getJSONArray("events").getJSONObject(0)
            val preview=engine.plan(fresh,links(),calendar)
            record("preview_does_not_write",preview.size==1 && destination.find(calendar,CalendarBridge.marker(namespace,fixture))==null)
            apply(preview,fresh)
            external=links().getJSONObject(0).getLong("event_id")
            val saved=read(external!!)!!
            record("real_provider_create",saved.getString("title")==seed.getString("title"))
            record("real_provider_preserves_time",saved.getLong("start")==expected.getLong("begin_ms") && saved.getLong("end")==expected.getLong("end_ms"))
            record("repeat_sync_is_idempotent",engine.plan(fresh,links(),calendar).isEmpty())
            seed.put("title","SnaPlan 同步驗收（已修改，稍後自動刪除）").put("start_time","12:00").put("end_time","13:00")
            Core.objectCall(ctx,"planner_call","save_event",seed.toString(),fixture)
            fresh=snapshot();val changes=engine.plan(fresh,links(),calendar)
            record("source_edit_previews_update",changes.size==1 && changes.single().kind=="更新")
            apply(changes,fresh)
            record("real_provider_updates_same_copy",links().getJSONObject(0).getLong("event_id")==external && read(external!!)!!.getString("title")==seed.getString("title"))
            record("real_provider_updates_time",read(external!!)!!.getLong("start")==fresh.getJSONArray("events").getJSONObject(0).getLong("begin_ms"))
            Core.call(ctx,"delete_task",fixture)
            val empty=JSONObject().put("events",JSONArray()).put("live_task_ids",JSONArray()).put("issues",JSONArray())
            val deletes=engine.plan(empty,links(),calendar)
            record("source_delete_previews_owned_removal",deletes.size==1 && deletes.single().kind=="刪除")
            apply(deletes,empty)
            record("real_provider_deletes_test_copy",read(external!!)==null && links().length()==0)
        } finally {
            if(fixture>0) {
                val marker=CalendarBridge.marker(namespace,fixture)
                (external ?: destination.find(calendar,marker))?.let { destination.delete(it,calendar,marker) }
                Core.call(ctx,"external_calendar_call","forget",fixture)
                Core.call(ctx,"delete_task",fixture)
            }
            val clean=fixture==0 || destination.find(calendar,CalendarBridge.marker(namespace,fixture))==null
            val preserved=Core.arrayCall(ctx,"list_tasks").toString()==baseline
            checks.put("test_copy_cleaned_up",clean).put("original_tasks_preserved",preserved)
            File(out,"result.json").writeText(JSONObject().put("passed",checks.length()==11 && clean && preserved)
                .put("checks",checks).put("real_calendar_provider",true).put("google_server_sync_verified",false).toString(2))
        }
        check(checks.length()==11 && checks.getBoolean("original_tasks_preserved") && checks.getBoolean("test_copy_cleaned_up"))
        return checks.length()
    }
}
