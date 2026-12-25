package com.group7.eventtodo

import android.content.*
import android.provider.CalendarContract
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.time.*
import java.util.UUID
import java.security.MessageDigest

internal object CalendarBridge {
    fun namespace(context:Context):String {
        val prefs=context.getSharedPreferences("external_calendar",Context.MODE_PRIVATE)
        return prefs.getString("namespace",null) ?: UUID.randomUUID().toString().also {
            check(prefs.edit().putString("namespace",it).commit())
        }
    }
    fun marker(namespace:String,id:Int)="snaplan://task/$namespace/$id"
    fun taskFromUri(context:Context,uri:Uri?):Int? {
        if(uri?.scheme!="snaplan" || uri.host!="task" || uri.pathSegments.size!=2)return null
        val own=context.getSharedPreferences("external_calendar",Context.MODE_PRIVATE).getString("namespace",null)
        return uri.pathSegments[1].toIntOrNull()?.takeIf { it>0 && own!=null && uri.pathSegments[0]==own }
    }
    fun project(snapshot:JSONObject,zone:ZoneId):JSONObject {
        val result=JSONObject(snapshot.toString());val valid=JSONArray();val issues=result.getJSONArray("issues")
        val events=result.getJSONArray("events")
        fun instant(local:String):Instant {
            val time=LocalDateTime.parse(local);val offsets=zone.rules.getValidOffsets(time)
            require(offsets.size==1) { "此時間在所選時區不存在或出現兩次，請先確認活動時間" }
            return ZonedDateTime.ofLocal(time,zone,offsets.single()).toInstant()
        }
        for(i in 0 until events.length()) {
            val event=events.getJSONObject(i)
            try {
                if(event.getBoolean("all_day")) {
                    event.put("begin_ms",LocalDate.parse(event.getString("start_date")).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                    event.put("end_ms",LocalDate.parse(event.getString("end_date")).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                    event.put("timezone","UTC")
                } else {
                    val begin=instant(event.getString("start_local"))
                    val end=if(event.isNull("end_local"))null else instant(event.getString("end_local"))
                    require(end==null || end>begin) { "結束時間必須晚於開始時間" }
                    event.put("start_utc",begin.toString()).put("end_utc",end?.toString() ?: JSONObject.NULL)
                    event.put("begin_ms",begin.toEpochMilli()).put("end_ms",(end ?: begin).toEpochMilli()).put("timezone",zone.id)
                }
                valid.put(event)
            } catch(e:Exception) { issues.put(JSONObject().put("id",event.getInt("id")).put("title",event.getString("title")).put("message",e.message)) }
        }
        return result.put("events",valid)
    }
    fun payload(context:Context,id:Int=0,all:Boolean=false)=project(
        Core.objectCall(context,"external_calendar_call","payload",id,if(all)1 else 0),ZoneId.systemDefault())
    fun ics(context:Context,snapshot:JSONObject)=Core.call(context,"external_calendar_call","render_ics",snapshot.toString(),namespace(context))
    fun fingerprint(event:JSONObject):String {
        val values=JSONArray()
        listOf("id","title","location","description","begin_ms","end_ms","all_day","completed","timezone").forEach { values.put(event.opt(it) ?: JSONObject.NULL) }
        return MessageDigest.getInstance("SHA-256").digest(values.toString().toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    fun insertIntent(event:JSONObject)=Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE,event.getString("title"))
        .putExtra(CalendarContract.Events.EVENT_LOCATION,if(event.isNull("location"))"" else event.optString("location"))
        .putExtra(CalendarContract.Events.DESCRIPTION,event.getString("description"))
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,event.getLong("begin_ms"))
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME,event.getLong("end_ms"))
        .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY,event.getBoolean("all_day"))

    data class Target(val id:Long,val name:String,val account:String,val accountType:String="")
    fun targetLabel(target:Target):String {
        val google=target.accountType=="com.google"
        val local=target.accountType.equals("LOCAL",true)
        val name=target.name.trim();val account=target.account.trim()
        val generic=name.isEmpty() || name.equals(account,true) || name.equals("My calendar",true)
        val title=if(generic) { if(google)"Google 日曆" else if(local)"手機日曆" else "外部日曆" } else name
        val secondary=if(google && account.isNotBlank())account else if(local)"儲存在這支手機" else account.takeIf { it.isNotBlank() && !it.equals(name,true) }.orEmpty()
        return if(secondary.isBlank())title else "$title\n$secondary"
    }
    fun targets(context:Context):List<Target> {
        val result=mutableListOf<Target>()
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID,CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,CalendarContract.Calendars.ACCOUNT_NAME,CalendarContract.Calendars.ACCOUNT_TYPE),
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL}>=? AND ${CalendarContract.Calendars.VISIBLE}=1",
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)?.use { c ->
            while(c.moveToNext())result.add(Target(c.getLong(0),c.getString(1).orEmpty(),c.getString(2).orEmpty(),c.getString(3).orEmpty()))
        }
        return result
    }
}

internal interface CalendarDestination {
    fun find(calendar:Long,marker:String):Long?
    fun owned(eventId:Long,calendar:Long,marker:String):Boolean
    fun create(calendar:Long,marker:String,event:JSONObject):Long
    fun update(eventId:Long,calendar:Long,marker:String,event:JSONObject)
    fun delete(eventId:Long,calendar:Long,marker:String)
}

internal class ProviderCalendarDestination(private val context:Context):CalendarDestination {
    private val resolver=context.contentResolver
    override fun find(calendar:Long,marker:String):Long? = resolver.query(CalendarContract.Events.CONTENT_URI,
        arrayOf(CalendarContract.Events._ID),"${CalendarContract.Events.CALENDAR_ID}=? AND ${CalendarContract.Events.CUSTOM_APP_URI}=? AND ${CalendarContract.Events.DELETED}=0",
        arrayOf(calendar.toString(),marker),null)?.use { if(it.moveToFirst())it.getLong(0) else null }
    override fun owned(eventId:Long,calendar:Long,marker:String):Boolean = resolver.query(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,eventId),
        arrayOf(CalendarContract.Events.CALENDAR_ID,CalendarContract.Events.CUSTOM_APP_URI,CalendarContract.Events.DELETED),null,null,null)?.use {
        it.moveToFirst() && it.getLong(0)==calendar && it.getString(1)==marker && it.getInt(2)==0
    } ?: false
    private fun values(calendar:Long,marker:String,event:JSONObject)=ContentValues().apply {
        put(CalendarContract.Events.CALENDAR_ID,calendar);put(CalendarContract.Events.TITLE,event.getString("title"))
        put(CalendarContract.Events.EVENT_LOCATION,if(event.isNull("location"))"" else event.optString("location"))
        put(CalendarContract.Events.DESCRIPTION,event.getString("description"))
        put(CalendarContract.Events.DTSTART,event.getLong("begin_ms"));put(CalendarContract.Events.DTEND,event.getLong("end_ms"))
        put(CalendarContract.Events.EVENT_TIMEZONE,event.getString("timezone"));put(CalendarContract.Events.ALL_DAY,if(event.getBoolean("all_day"))1 else 0)
        put(CalendarContract.Events.STATUS,CalendarContract.Events.STATUS_CONFIRMED)
        put(CalendarContract.Events.AVAILABILITY,if(event.getInt("completed")==1)CalendarContract.Events.AVAILABILITY_FREE else CalendarContract.Events.AVAILABILITY_BUSY)
        put(CalendarContract.Events.CUSTOM_APP_PACKAGE,context.packageName);put(CalendarContract.Events.CUSTOM_APP_URI,marker)
    }
    override fun create(calendar:Long,marker:String,event:JSONObject):Long =
        resolver.insert(CalendarContract.Events.CONTENT_URI,values(calendar,marker,event))?.let(ContentUris::parseId) ?: error("外部日曆未接受新增")
    override fun update(eventId:Long,calendar:Long,marker:String,event:JSONObject) {
        check(owned(eventId,calendar,marker)) { "外部活動來源已變動，已略過" }
        check(resolver.update(CalendarContract.Events.CONTENT_URI,values(calendar,marker,event),
            "${CalendarContract.Events._ID}=? AND ${CalendarContract.Events.CALENDAR_ID}=? AND ${CalendarContract.Events.CUSTOM_APP_URI}=? AND ${CalendarContract.Events.DELETED}=0",arrayOf(eventId.toString(),calendar.toString(),marker))>0) { "外部活動未更新" }
    }
    override fun delete(eventId:Long,calendar:Long,marker:String) {
        if(owned(eventId,calendar,marker))resolver.delete(CalendarContract.Events.CONTENT_URI,
            "${CalendarContract.Events._ID}=? AND ${CalendarContract.Events.CALENDAR_ID}=? AND ${CalendarContract.Events.CUSTOM_APP_URI}=? AND ${CalendarContract.Events.DELETED}=0",arrayOf(eventId.toString(),calendar.toString(),marker))
    }
}

/** Idempotent one-way synchronization, limited to installation-owned external events. */
internal class CalendarSync(private val destination:CalendarDestination,private val namespace:String) {
    data class Change(val kind:String,val task:Int,val external:Long?,val event:JSONObject?,val fingerprint:String)
    private fun policy(operation:String,value:JSONObject)=com.chaquo.python.Python.getInstance().getModule("calendar_sync_rules").callAttr("call",operation,value.toString()).toString()
    private fun versioned(snapshot:JSONObject):JSONObject=JSONObject(snapshot.toString()).apply {
        val events=getJSONArray("events")
        for(i in 0 until events.length())events.getJSONObject(i).let { it.put("_sync_fingerprint",CalendarBridge.fingerprint(it)) }
    }
    fun plan(snapshot:JSONObject,links:JSONArray,calendar:Long):List<Change> {
        val linked=(0 until links.length()).map { links.getJSONObject(it) }.filter { it.getLong("calendar_id")==calendar }.associateBy { it.getInt("task_id") }
        val events=snapshot.getJSONArray("events");val observed=JSONObject()
        for(i in 0 until events.length()) {
            val id=events.getJSONObject(i).getInt("id");val marker=CalendarBridge.marker(namespace,id)
            val external=linked[id]?.getLong("event_id")?.takeIf { destination.owned(it,calendar,marker) } ?: destination.find(calendar,marker)
            observed.put(id.toString(),external ?: JSONObject.NULL)
        }
        val result=JSONArray(policy("plan",JSONObject().put("snapshot",versioned(snapshot)).put("links",links).put("observed",observed).put("calendar",calendar)))
        return (0 until result.length()).map { result.getJSONObject(it).let { c ->
            Change(c.getString("kind"),c.getInt("task"),if(c.isNull("external"))null else c.getLong("external"),c.optJSONObject("event"),c.getString("fingerprint"))
        } }
    }

    fun apply(changes:List<Change>,calendar:Long,fresh:JSONObject,remember:(JSONObject)->Unit,forget:(Int)->Unit):JSONObject {
        val current=fresh.getJSONArray("events");val byId=(0 until current.length()).map { current.getJSONObject(it) }.associateBy { it.getInt("id") }
        val validation=versioned(fresh)
        var done=0;val errors=JSONArray()
        changes.forEach { change ->
            val marker=CalendarBridge.marker(namespace,change.task)
            try {
                policy("validate",JSONObject().put("change",JSONObject().put("kind",change.kind).put("task",change.task).put("fingerprint",change.fingerprint)).put("fresh",validation))
                if(change.kind=="刪除") {
                    change.external?.let { destination.delete(it,calendar,marker) };forget(change.task)
                } else {
                    val event=byId[change.task] ?: error("活動已變動，請重新預覽同步")
                    val old=change.external?.takeIf { destination.owned(it,calendar,marker) } ?: destination.find(calendar,marker)
                    val id=old ?: destination.create(calendar,marker,event)
                    if(old!=null)destination.update(id,calendar,marker,event)
                    try { remember(JSONObject().put("task_id",change.task).put("calendar_id",calendar).put("event_id",id).put("fingerprint",change.fingerprint)) }
                    catch(e:Exception) { if(old==null)destination.delete(id,calendar,marker);throw e }
                }
                done++
            } catch(e:Exception) { errors.put(JSONObject().put("task_id",change.task).put("message",e.message ?: "同步未完成")) }
        }
        return JSONObject().put("done",done).put("errors",errors)
    }
}
