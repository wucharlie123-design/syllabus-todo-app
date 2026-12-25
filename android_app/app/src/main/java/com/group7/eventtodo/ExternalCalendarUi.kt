package com.group7.eventtodo

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executor

internal class ExternalCalendarUi(private val activity:Activity,private val executor:Executor) {
    companion object { const val PERMISSION=411;const val SAVE_FILE=412 }
    private val prefs=activity.getSharedPreferences("external_calendar",Activity.MODE_PRIVATE)
    private val pending=File(activity.cacheDir,"pending-calendar.ics")
    private var afterPermission:(()->Unit)?=null
    private var working=false
    private fun dp(n:Int)=UiTheme.dp(activity,n)
    private fun text(s:String,size:Int=14,bold:Boolean=false)=TextView(activity).apply {
        text=s;textSize=size.toFloat();setTextColor(UiTheme.ink);includeFontPadding=false
        if(bold)setTypeface(null,android.graphics.Typeface.BOLD)
    }
    private fun alive()=!activity.isFinishing && !activity.isDestroyed
    private fun toast(s:String) { if(alive())Toast.makeText(activity,s,Toast.LENGTH_LONG).show() }
    private fun background(title:String,work:()->JSONObject,done:(JSONObject)->Unit) {
        if(working) { toast("日曆處理中，請稍候");return };working=true
        toast(title)
        executor.execute {
            try { val result=work();activity.runOnUiThread { working=false;if(alive())done(result) } }
            catch(e:Exception) { activity.runOnUiThread {
                working=false
                if(alive())AlertDialog.Builder(activity).setTitle("日曆操作未完成").setMessage(if(e is SecurityException)"日曆權限不足，請重新開啟權限後再試。" else (e.message ?: "請稍後重試").substringAfter("ValueError: ").take(400))
                    .setPositiveButton("返回",null).show()
            } }
        }
    }
    fun tools() {
        val form=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(12),dp(20),dp(16)) }
        val linked=prefs.getLong("calendar_id",-1)>0
        val status=LinearLayout(activity).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(18),dp(18),dp(18));background=UiTheme.shape(activity,android.graphics.Color.WHITE,UiTheme.line,18)
        }
        status.addView(text(if(linked)"已連結："+prefs.getString("calendar_name","") else "讓行程接上你的日曆",20,true))
        status.addView(text("可匯出 .ics，或連結手機已設定的 Google／其他日曆。連動方向為 SnaPlan → 外部日曆。",13).apply { setPadding(0,dp(10),0,0) })
        form.addView(status,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(18) })
        fun action(title:String,description:String,run:()->Unit) {
            form.addView(UiTheme.button(activity,title,action=run),LinearLayout.LayoutParams(-1,dp(52)).apply { topMargin=dp(8) })
            form.addView(text(description,12).apply { setTextColor(UiTheme.muted);setPadding(dp(12),dp(6),dp(12),dp(8)) })
        }
        action("另存 .ics 行事曆","將未完成活動存成檔案，可匯入支援 .ics 的日曆。") { export(0,false,false) }
        action("分享 .ics 行事曆","由你選擇接收 App；不會自動傳送給任何人。") { export(0,false,true) }
        action(if(linked)"預覽並同步" else "連結手機／Google 日曆","選擇可寫入的日曆，確認變更後才會新增、更新或刪除本 App 的外部副本。") { if(linked)sync() else selectCalendar() }
        if(linked)action("解除日曆連動","停止連動並保留外部副本，不刪除 SnaPlan 活動。") { disconnect() }
        form.addView(text("重複活動以目前已產生的各次場次匯出。外部日曆的修改不會回寫 SnaPlan；通知仍由本 App 管理。",12).apply { setTextColor(UiTheme.muted);setPadding(dp(6),dp(16),dp(6),0) })
        lateinit var dialog:MediaScreen
        dialog=MediaScreen(activity,"外部行事曆",ScrollView(activity).apply { addView(form) },listOf(UiTheme.button(activity,"返回") { dialog.dismiss() })) {}
        dialog.show()
    }
    fun taskMenu(task:JSONObject) {
        val id=task.getInt("id")
        AlertDialog.Builder(activity).setTitle("外部行事曆")
            .setItems(arrayOf("送到日曆確認新增（單次、不連動）","另存這筆活動 .ics","分享這筆活動 .ics","預覽連動日曆同步")) { _,which -> when(which) {
                0->background("整理活動…",{ CalendarBridge.payload(activity,id,true) }) { snapshot ->
                    review(snapshot) {
                        val event=snapshot.getJSONArray("events").getJSONObject(0)
                        try { activity.startActivity(CalendarBridge.insertIntent(event)) }
                        catch(_:ActivityNotFoundException) { toast("手機沒有可接收的日曆 App，可改用 .ics 匯出") }
                    }
                }
                1->export(id,true,false)
                2->export(id,true,true)
                else->if(prefs.getLong("calendar_id",-1)>0)sync() else selectCalendar()
            } }.setNegativeButton("取消",null).show()
    }
    private fun review(snapshot:JSONObject,confirm:()->Unit) {
        val events=snapshot.getJSONArray("events");val issues=snapshot.getJSONArray("issues")
        if(events.length()==0) {
            AlertDialog.Builder(activity).setTitle("沒有可處理的活動")
                .setMessage(if(issues.length()>0)issueText(issues) else "尚無符合條件的活動。")
                .setPositiveButton("返回",null).show();return
        }
        var allDay=0;var points=0
        for(i in 0 until events.length()) { val e=events.getJSONObject(i);if(e.getBoolean("all_day"))allDay++;if(e.optBoolean("point_event"))points++ }
        AlertDialog.Builder(activity).setTitle("確認日曆資料")
            .setMessage("共 ${events.length()} 個場次。\n"+
                (if(allDay>0)"$allDay 個沒有時間的活動，將以全天顯示。\n" else "")+
                (if(points>0)"$points 個沒有結束時間的活動，將以單點事件表示。\n" else "")+
                "重複活動保留目前已產生的場次，不另建立無期限規則。\n"+
                (if(issues.length()>0)"\n下列 ${issues.length()} 筆不處理，原資料保留：\n"+issueText(issues) else ""))
            .setNegativeButton("返回",null).setPositiveButton("確認繼續") { _,_->confirm() }.show()
    }
    private fun temporalNotes(snapshot:JSONObject):String {
        val events=snapshot.getJSONArray("events");var allDay=0;var points=0
        for(i in 0 until events.length()) { val event=events.getJSONObject(i);if(event.getBoolean("all_day"))allDay++;if(event.optBoolean("point_event"))points++ }
        return (if(allDay>0)"\n$allDay 個未提供時間的活動將以全天顯示。" else "")+
            (if(points>0)"\n$points 個未提供結束時間的活動將以單點表示。" else "")
    }
    private fun issueText(issues:JSONArray):String=(0 until minOf(issues.length(),8)).joinToString("\n") { i->
        val item=issues.getJSONObject(i);item.optString("title")+"："+item.optString("message")
    }
    fun export(id:Int=0,all:Boolean=false,share:Boolean=false) {
        background("準備日曆資料…",{ CalendarBridge.payload(activity,id,all) }) { snapshot ->review(snapshot) {
            background("建立 .ics 檔案…",{
                val value=CalendarBridge.ics(activity,snapshot)
                pending.writeText(value,Charsets.UTF_8)
                JSONObject().put("ok",true)
            }) {
                if(share) {
                    val folder=File(activity.cacheDir,"calendar_exports").apply { mkdirs() }
                    val file=File(folder,"SnaPlan-${System.currentTimeMillis()}.ics").apply { pending.copyTo(this,true) }
                    val uri=FileProvider.getUriForFile(activity,"${activity.packageName}.files",file)
                    val send=Intent(Intent.ACTION_SEND).setType("text/calendar").putExtra(Intent.EXTRA_STREAM,uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData=ClipData.newUri(activity.contentResolver,"SnaPlan 行事曆",uri) }
                    try { activity.startActivity(Intent.createChooser(send,"分享行事曆")) } catch(_:ActivityNotFoundException) { toast("找不到可分享的 App，請改用另存檔案") }
                } else {
                    val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/calendar").addCategory(Intent.CATEGORY_OPENABLE)
                        .putExtra(Intent.EXTRA_TITLE,"SnaPlan-${LocalDate.now()}.ics")
                    try { activity.startActivityForResult(intent,SAVE_FILE) } catch(_:ActivityNotFoundException) { toast("手機沒有檔案儲存介面，可改用分享 .ics") }
                }
            }
        } }
    }
    fun result(code:Int,data:Intent?) {
        if(code!=Activity.RESULT_OK || data?.data==null) { pending.delete();toast("已取消匯出");return }
        val uri=data.data!!
        background("儲存日曆檔案…",{
            check(pending.exists()) { "待匯出的檔案已不存在，請重新匯出" }
            activity.contentResolver.openOutputStream(uri,"wt").use { stream ->
                check(stream!=null) { "無法寫入所選位置" };pending.inputStream().use { it.copyTo(stream) }
            }
            pending.delete();JSONObject().put("ok",true)
        }) { toast(".ics 已儲存，可匯入外部行事曆") }
    }
    private fun granted()=listOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR).all {
        activity.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED
    }
    private fun permission(action:()->Unit) {
        if(granted()) { action();return }
        AlertDialog.Builder(activity).setTitle("連結外部日曆")
            .setMessage("連動需要讀取可寫入的日曆清單，以及寫入你選擇的日曆。SnaPlan 只管理自己建立並連結的副本；不讀取其他活動內容。你也可以不用權限，直接匯出 .ics。")
            .setNegativeButton("暫時不要",null).setPositiveButton("繼續") { _,_->
                val blocked=prefs.getBoolean("permissions_requested",false) &&
                    listOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR).any { activity.checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED && !activity.shouldShowRequestPermissionRationale(it) }
                if(blocked) {
                    toast("請在權限設定開啟日曆，再回來點選連結")
                    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${activity.packageName}")))
                } else {
                    afterPermission=action;prefs.edit().putBoolean("permissions_requested",true).apply()
                    activity.requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR),PERMISSION)
                }
            }.show()
    }
    fun permissionResult() { val next=afterPermission;afterPermission=null;if(granted()) { if(next!=null)next() else toast("日曆權限已開啟，請重新選擇連結") } else toast("未開啟日曆權限，仍可使用 .ics 匯出") }
    private fun selectCalendar():Unit=permission {
        background("讀取可用日曆…",{
            val targets=CalendarBridge.targets(activity)
            JSONObject().put("calendars",JSONArray(targets.map { JSONObject().put("id",it.id).put("name",it.name).put("account",it.account).put("account_type",it.accountType) }))
        }) { result ->
            val list=result.getJSONArray("calendars")
            if(list.length()==0) { toast("沒有顯示中且可寫入的日曆，請先在手機日曆加入帳號並開啟顯示，或使用 .ics 匯出");return@background }
            val names=(0 until list.length()).map { list.getJSONObject(it).let { item ->
                CalendarBridge.targetLabel(CalendarBridge.Target(item.getLong("id"),item.getString("name"),item.getString("account"),item.optString("account_type")))
            } }.toTypedArray()
            var chosen=(0 until list.length()).firstOrNull { list.getJSONObject(it).getLong("id")==prefs.getLong("calendar_id",-1) } ?: -1
            val picker=AlertDialog.Builder(activity).setTitle("選擇要連動的日曆")
                .setSingleChoiceItems(names,chosen) { dialog,which ->
                    chosen=which;(dialog as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true
                }
                .setNegativeButton("取消",null).setPositiveButton("連結並預覽",null).create()
            picker.setOnShowListener {
                picker.getButton(AlertDialog.BUTTON_POSITIVE).apply {
                    isEnabled=chosen>=0
                    setOnClickListener {
                        if(chosen<0)return@setOnClickListener
                        val selected=list.getJSONObject(chosen)
                        check(prefs.edit().putLong("calendar_id",selected.getLong("id")).putString("calendar_name",names[chosen].substringBefore('\n')).commit())
                        picker.dismiss();sync()
                    }
                }
            }
            picker.show()
        }
    }
    private fun sync():Unit=permission {
        val id=prefs.getLong("calendar_id",-1)
        if(id<1) { selectCalendar();return@permission }
        val engine=CalendarSync(ProviderCalendarDestination(activity),CalendarBridge.namespace(activity))
        var plan=listOf<CalendarSync.Change>()
        background("預覽同步變更…",{
            check(CalendarBridge.targets(activity).any { it.id==id }) { "所選日曆已不存在或無法寫入，請解除連動後重新選擇" }
            val snapshot=CalendarBridge.payload(activity,all=true)
            plan=engine.plan(snapshot,Core.arrayCall(activity,"external_calendar_call","links"),id)
            snapshot
        }) { snapshot ->
            if(plan.isEmpty()) { toast(if(snapshot.getJSONArray("issues").length()>0)"沒有可同步變更，部分活動需先補齊資料" else "已是最新狀態，沒有重複新增");return@background }
            val counts=listOf("新增","更新","刪除").joinToString(" · ") { kind -> "$kind ${plan.count { it.kind==kind }}" }
            AlertDialog.Builder(activity).setTitle("確認同步到 "+prefs.getString("calendar_name","外部日曆"))
                .setMessage(counts+temporalNotes(snapshot)+"\n\n以 SnaPlan 資料更新已連結的副本。刪除只處理先前由本 App 建立的副本；其他活動不受影響。外部修改不會回寫。手動匯入或單次加入的副本不會自動合併。\n\n提醒仍由 SnaPlan 管理。"+
                    if(snapshot.getJSONArray("issues").length()>0)"\n\n未處理：\n"+issueText(snapshot.getJSONArray("issues")) else "")
                .setNegativeButton("取消",null).setPositiveButton("確認同步") { _,_->
                    background("同步日曆中，完成前請稍候…",{
                        engine.apply(plan,id,CalendarBridge.payload(activity,all=true),
                            { Core.call(activity,"external_calendar_call","remember",it.toString()) },
                            { Core.call(activity,"external_calendar_call","forget",it) })
                    }) { report ->
                        prefs.edit().putString("last_report",report.toString()).apply()
                        val errors=report.getJSONArray("errors")
                        AlertDialog.Builder(activity).setTitle("日曆同步結果")
                            .setMessage("已完成 ${report.getInt("done")} 項變更。"+if(errors.length()>0)"\n${errors.length()} 項未完成，可重新同步：\n"+(0 until minOf(errors.length(),8)).joinToString("\n") { errors.getJSONObject(it).optString("message") } else "\n若選用 Google 帳號，後續雲端同步由手機的日曆同步設定處理。")
                            .setPositiveButton("完成",null).show()
                    }
                }.show()
        }
    }
    private fun disconnect() {
        AlertDialog.Builder(activity).setTitle("解除日曆連動？").setMessage("外部日曆副本與 SnaPlan 原活動都會保留。之後不再更新這些副本。")
            .setNegativeButton("取消",null).setPositiveButton("解除連動") { _,_->background("解除連動…",{
                Core.objectCall(activity,"external_calendar_call","disconnect")
            }) { prefs.edit().remove("calendar_id").remove("calendar_name").apply();toast("已解除連動，活動資料保留") } }.show()
    }
}
