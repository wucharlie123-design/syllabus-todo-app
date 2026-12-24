package com.group7.eventtodo

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.addTextChangedListener
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class MainActivity : Activity() {
    private lateinit var container: LinearLayout
    private lateinit var tasksLayout: LinearLayout
    private lateinit var status: TextView
    private lateinit var permissions: TextView
    private lateinit var taskScroll: ScrollView
    private lateinit var followup: LinearLayout
    private val filterButtons=mutableListOf<Button>()
    private var followupIds=listOf<Int>()
    private val draftSavedIds=mutableListOf<Int>()
    private var pendingReminderTaskId:Int?=null
    private var pendingExactSettings=false
    private lateinit var progress:ProgressBar
    private var reminderReceiverRegistered=false
    private val reminderUpdates=object:BroadcastReceiver() {
        override fun onReceive(context:Context,intent:Intent) {
            if(intent.action==ReminderScheduler.ACTION_DELIVERED) {
                refreshTasks()
                if(!busy && !editorOpen)status.text="提醒已送出，可查看手機通知。"
            }
        }
    }
    private val muted=Color.rgb(102,111,131)
    private val border=Color.rgb(222,226,235)
    private val danger=Color.rgb(167,55,61)
    private val actionButtons = mutableListOf<Button>()
    private val executor = Executors.newSingleThreadExecutor()
    private var busy = false
    private var editorOpen = false
    private var filter = 0
    private var cameraUri: Uri? = null
    private var preview: Bitmap? = null
    private var drafts = listOf<JSONObject>()
    private var draftIndex = 0
    private var lastOcrText = ""
    private var ocrAlternatives: JSONObject? = null
    private var lastImageOcrMs: Long? = null
    private var pendingReminder: Triple<Int, Long, String>? = null
    private val blue = Color.rgb(43, 61, 120)
    private lateinit var calendarPage: ScrollView
    private lateinit var weeklyPage: ScrollView
    private var weeklyRefresh:(()->Unit)?=null
    private var weekStart=LocalDate.now().with(DayOfWeek.MONDAY)
    private lateinit var listFilters: View
    private val bottomButtons=mutableListOf<Button>()
    private var calendarRefresh:(()->Unit)?=null
    private var calendarDate=LocalDate.now()
    private val cream = Color.rgb(248, 245, 237)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        cameraUri = state?.getString("camera_uri")?.let(Uri::parse)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cream)
            setPadding(dp(16),dp(12),dp(16),dp(8))
        }
        setContentView(container)
        ViewCompat.setOnApplyWindowInsetsListener(container) { view,insets ->
            val bars=insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(dp(16)+bars.left,dp(8)+bars.top,dp(16)+bars.right,dp(8)+bars.bottom)
            insets
        }
        val heading=row().apply { gravity=Gravity.CENTER_VERTICAL }
        val brand=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        brand.addView(label("SnaPlan",26,true))
        brand.addView(label("把活動圖片，整理成你的行程",12).apply { setTextColor(muted) })
        heading.addView(brand,LinearLayout.LayoutParams(0,-2,1f))
        container.addView(heading)
        permissions=label("",12).apply { gravity=Gravity.END;setOnClickListener { permissionSettings() };setPadding(0,dp(4),0,dp(4)) }
        container.addView(permissions)
        status=label("",13).apply { setTextColor(muted);setPadding(0,dp(4),0,dp(6)) }
        val activityStatus=row().apply { gravity=Gravity.CENTER_VERTICAL }
        progress=ProgressBar(this,null,android.R.attr.progressBarStyleSmall).apply { visibility=View.GONE;isIndeterminate=true }
        activityStatus.addView(progress,LinearLayout.LayoutParams(dp(20),dp(20)).apply { marginEnd=dp(8) })
        activityStatus.addView(status,LinearLayout.LayoutParams(0,-2,1f));container.addView(activityStatus)
        followup=row().apply { visibility=View.GONE;setPadding(0,0,0,dp(8)) }
        container.addView(followup)
        val filters=row().apply { setPadding(0,dp(4),0,dp(10)) }
        listOf("全部","待辦","已完成").forEachIndexed { index,title ->
            val item=button(title) { filter=index;updateFilters();refreshTasks(true) }
            filters.addView(item,LinearLayout.LayoutParams(0,dp(42),1f).apply { if(index<2)marginEnd=dp(6) })
            filterButtons.add(item)
        }
        listFilters=filters
        container.addView(filters)
        tasksLayout=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        taskScroll=ScrollView(this).apply { isFillViewport=true;addView(tasksLayout) }
        container.addView(taskScroll,LinearLayout.LayoutParams(-1,0,1f))
        calendarPage=ScrollView(this).apply { visibility=View.GONE;isFillViewport=true }
        container.addView(calendarPage,LinearLayout.LayoutParams(-1,0,1f))
        weeklyPage=ScrollView(this).apply { visibility=View.GONE;isFillViewport=true }
        container.addView(weeklyPage,LinearLayout.LayoutParams(-1,0,1f))
        val divider=View(this).apply { setBackgroundColor(border) }
        container.addView(divider,LinearLayout.LayoutParams(-1,dp(1)))
        val navigation=row().apply { setBackgroundColor(Color.WHITE);setPadding(0,dp(4),0,0);elevation=dp(6).toFloat() }
        listOf("✓","▦","↻","＋","⋯").forEachIndexed { index,caption ->
            val item=quiet(button(caption) {
                if(!busy && !editorOpen)when(index) {
                    0 -> selectBottomPage(0)
                    1 -> { selectBottomPage(1);showCalendar() }
                    2 -> { selectBottomPage(2);showWeekly() }
                    3 -> showAddMenu()
                    4 -> homeMenu()
                }
            }).apply { textSize=26f;contentDescription=listOf("待辦","日曆","每週","新增","更多")[index];tooltipText=contentDescription }
            navigation.addView(item,LinearLayout.LayoutParams(0,dp(62),1f));bottomButtons.add(item);actionButtons.add(item)
        }
        container.addView(navigation)
        selectBottomPage(0)
        ReminderScheduler.channel(this)
        try { Core.call(this,"list_tasks");refreshTasks() } catch(error:Exception) { error("無法讀取活動",error) }
        updateFilters()
        try {
            val saved=File(filesDir,"last_ocr.json")
            if(saved.exists())lastOcrText=JSONObject(saved.readText()).optString("text")
        } catch(_:Exception) {}
        openNotificationTask(intent)
    }

    private fun selectBottomPage(page:Int) {
        taskScroll.visibility=if(page==0)View.VISIBLE else View.GONE
        listFilters.visibility=if(page==0)View.VISIBLE else View.GONE
        calendarPage.visibility=if(page==1)View.VISIBLE else View.GONE
        weeklyPage.visibility=if(page==2)View.VISIBLE else View.GONE
        bottomButtons.forEachIndexed { index,item ->
            val selected=index==page
            item.isSelected=selected
            item.setTextColor(if(selected)blue else muted)
            item.background=surface(if(selected)Color.rgb(232,237,250) else Color.WHITE,Color.WHITE,10)
        }
    }

    private fun showAddMenu() {
        AlertDialog.Builder(this).setTitle("新增待辦")
            .setItems(arrayOf("匯入圖片","拍照辨識","手動新增")) { _,which ->
                when(which) { 0->pickImage();1->takePhoto();2->manualTask() }
            }.setNegativeButton("取消",null).show()
    }

    private fun homeMenu() {
        if(busy || editorOpen)return
        AlertDialog.Builder(this).setTitle("更多功能")
            .setItems(arrayOf("貼上活動文字","查看／修正辨識文字","提醒設定","雲端 AI 設定（自備金鑰）")) { _,which ->
                when(which) { 0->pasteText();1->reviewOcrText();2->permissionSettings();3->cloudSettings() }
            }.setNegativeButton("關閉",null).show()
    }

    private fun cloudSettings() {
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),dp(8)) }
        form.addView(label("離線辨識可直接使用。雲端AI為選用功能，需自己的OpenAI API金鑰；費用與額度由你的API帳號負擔。儲存設定不會發出AI請求。",14))
        form.addView(label(if(CloudVision.configured(this))"此手機已有加密保存的金鑰，留白可沿用。" else "尚未設定雲端金鑰。",13))
        val key=EditText(this).apply {
            hint="自己的 OpenAI API 金鑰"
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true);importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled=false;imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        val model=EditText(this).apply { hint="可用的看圖模型名稱";setText(CloudVision.model(this@MainActivity));setSingleLine(true) }
        form.addView(key);form.addView(model)
        form.addView(label("圖片只會在你選擇雲端並確認上傳後，直接送到OpenAI。金鑰以手機金鑰庫加密保存；可隨時清除。",13))
        val dialog=AlertDialog.Builder(this).setTitle("選用雲端多模態 AI").setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton("取消",null).setNeutralButton("清除此手機設定") { _,_->CloudVision.clear(this);toast("已清除金鑰與模型設定") }
            .setPositiveButton("儲存設定",null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                CloudVision.save(this,key.text.toString().trim(),model.text.toString().trim())
                key.text.clear();dialog.dismiss();toast("設定已儲存，尚未發出任何AI請求")
            } catch(failure:Exception) { key.error=failure.message ?: "設定無法儲存" }
        } }
        dialog.show()
    }

    private fun chooseImageAnalysis(bitmap:Bitmap) {
        AlertDialog.Builder(this).setTitle("選擇辨識方式")
            .setItems(arrayOf("離線 OCR（不用 API 金鑰）","雲端多模態 AI（自備金鑰）")) { _,which ->
                if(which==0)runOcr(bitmap) else {
                    if(!CloudVision.configured(this)) {
                        AlertDialog.Builder(this).setTitle("尚未設定雲端AI").setMessage("請先在「更多 → 雲端 AI 設定」填入自己的金鑰與看圖模型；你也可以直接離線辨識。")
                            .setPositiveButton("離線辨識") { _,_->runOcr(bitmap) }.setNeutralButton("前往設定") { _,_->cloudSettings() }
                            .setNegativeButton("取消",null).show()
                    } else {
                        AlertDialog.Builder(this).setTitle("確認本次雲端辨識")
                            .setMessage("將上傳目前選取的圖片至OpenAI，使用模型 ${CloudVision.model(this)}。此請求可能依你的API帳號計費；ChatGPT訂閱與API帳務分開。需要核對草稿後才會儲存待辦。")
                            .setPositiveButton("同意並上傳") { _,_->runCloud(bitmap) }
                            .setNegativeButton("取消",null).show()
                    }
                }
            }.setNegativeButton("取消",null).show()
    }

    private fun runCloud(bitmap:Bitmap) {
        preview=bitmap;ocrAlternatives=null
        val started=SystemClock.elapsedRealtime()
        setBusy(true,"正在請雲端AI理解圖片，請稍候…")
        executor.execute {
            try {
                val reference=LocalDate.now().toString()
                val parsed=CloudVision.extract(applicationContext,bitmap,reference,true)
                parsed.put("metrics",JSONObject().put("input_kind","cloud_multimodal_image").put("reference_date",reference)
                    .put("total_ms",SystemClock.elapsedRealtime()-started).put("app_version","0.6.0-byok")
                    .put("timing_scope","network_model_and_parse_excludes_crop_and_review"))
                File(filesDir,"last_cloud_result.json").writeText(parsed.toString(2))
                val array=parsed.getJSONArray("events")
                drafts=(0 until array.length()).map { array.getJSONObject(it) };draftIndex=0;draftSavedIds.clear()
                runOnUiThread {
                    if(!isDestroyed && !isFinishing) {
                        setBusy(false,"雲端AI找到 ${drafts.size} 個活動，請核對原圖。")
                        if(drafts.isNotEmpty())nextDraft()
                    }
                }
            } catch(failure:Exception) {
                runOnUiThread {
                    setBusy(false,"雲端辨識未完成，可改用離線辨識。")
                    AlertDialog.Builder(this).setTitle("雲端辨識未完成")
                        .setMessage(failure.message?.take(240) ?: "請檢查網路或API設定。")
                        .setPositiveButton("改用離線辨識") { _,_->runOcr(bitmap) }.setNegativeButton("關閉",null).show()
                }
            }
        }
    }

    private fun updateFilters() {
        filterButtons.forEachIndexed { index,button ->
            button.setTextColor(if(index==filter)Color.WHITE else blue)
            button.background=surface(if(index==filter)blue else Color.WHITE,if(index==filter)blue else border,12)
            button.isSelected=index==filter
        }
    }

    private fun offerReminders(ids:List<Int>,message:String) {
        followupIds=ids
        status.text=message
        followup.removeAllViews()
        if(ids.isEmpty()) { followup.visibility=View.GONE;return }
        followup.visibility=View.VISIBLE
        followup.addView(primary(button(if(ids.size==1)"設定提醒" else "選擇活動設定提醒") {
            if(busy || editorOpen)return@button
            val tasks=ids.mapNotNull { id ->
                val raw=Core.call(this,"get_task",id)
                if(raw=="null")null else JSONObject(raw).takeIf { it.getInt("completed")==0 }
            }
            if(tasks.size==1)setReminder(tasks.first())
            else if(tasks.isNotEmpty())AlertDialog.Builder(this).setTitle("為哪個活動設定提醒？")
                .setItems(tasks.map { it.getString("title")+" · "+friendlyDate(it.getString("event_date")) }.toTypedArray()) { _,which -> setReminder(tasks[which]) }
                .setNegativeButton("稍後",null).show()
            else { followup.visibility=View.GONE;followupIds=emptyList() }
        }),LinearLayout.LayoutParams(0,dp(44),1f).apply { marginEnd=dp(8) })
        followup.addView(quiet(button("稍後") { followup.visibility=View.GONE;followupIds=emptyList() }),LinearLayout.LayoutParams(dp(72),dp(44)))
    }


    override fun onStart() {
        super.onStart()
        androidx.core.content.ContextCompat.registerReceiver(this,reminderUpdates,
            IntentFilter(ReminderScheduler.ACTION_DELIVERED),androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        reminderReceiverRegistered=true
    }

    override fun onStop() {
        if(reminderReceiverRegistered) { unregisterReceiver(reminderUpdates);reminderReceiverRegistered=false }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (::permissions.isInitialized) {
            updatePermissions()
            refreshTasks()
            resumeReminderFlow()
            executor.execute {
                try { ReminderScheduler.restore(applicationContext) }
                catch (error: Exception) { android.util.Log.e("EventTodo", "restore", error) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openNotificationTask(intent)
    }

    private fun openNotificationTask(intent: Intent?) {
        val id = intent?.getIntExtra("task_id", -1) ?: -1
        if (id < 0) return
        intent?.removeExtra("task_id")
        container.post {
            try {
                val raw = Core.call(this, "get_task", id)
                if (raw != "null") showTaskDetails(JSONObject(raw))
                else toast("這筆任務已刪除")
            } catch (error: Exception) { error("無法開啟任務", error) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("camera_uri", cameraUri?.toString())
        super.onSaveInstanceState(outState)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun label(text: String, size: Int = 16, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size.toFloat(); setTextColor(blue)
        if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
    }
    private fun surface(fill:Int,stroke:Int=fill,radius:Int=12)=android.graphics.drawable.GradientDrawable().apply {
        setColor(fill);cornerRadius=dp(radius).toFloat();setStroke(dp(1),stroke)
    }
    private fun button(text:String,action:()->Unit)=Button(this).apply {
        this.text=text;isAllCaps=false;textSize=14f;minWidth=0;minimumWidth=0;minHeight=dp(44);minimumHeight=dp(44)
        backgroundTintList=null
        gravity=Gravity.CENTER;setPadding(dp(8),0,dp(8),0);setTextColor(blue)
        background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x223B4D91),surface(Color.WHITE,border),null)
        stateListAnimator=null;setOnClickListener { action() }
    }
    private fun primary(button:Button)=button.apply { setTextColor(Color.WHITE);background=surface(blue,blue) }
    private fun quiet(button:Button)=button.apply { background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x183B4D91),surface(Color.TRANSPARENT,Color.TRANSPARENT),null) }
    private fun toast(text: String) { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
    private fun error(title: String, exception: Exception) {
        if (!isFinishing && !isDestroyed) AlertDialog.Builder(this).setTitle(title).setMessage(exception.message ?: "請稍後再試").setPositiveButton("確定", null).show()
    }
    private fun fieldValue(json: JSONObject, name: String) = if (json.isNull(name)) "" else json.optString(name, "")

    private fun refreshTasks(resetScroll:Boolean=false) {
        calendarRefresh?.invoke()
        weeklyRefresh?.invoke()
        if(!::tasksLayout.isInitialized)return
        try {
            val oldScroll=if(::taskScroll.isInitialized && !resetScroll)taskScroll.scrollY else 0
            val all=Core.arrayCall(this,"list_tasks")
            val rows=(0 until all.length()).map { all.getJSONObject(it) }
            val done=rows.count { it.getInt("completed")==1 }
            val today=LocalDate.now().toString()
            fun section(task:JSONObject):Int=when {
                task.getInt("completed")==1->3
                task.getString("event_date")==today->0
                task.getString("event_date")>today->1
                else->2
            }
            val visible=rows.filter { (filter!=1 || it.getInt("completed")==0) && (filter!=2 || it.getInt("completed")==1) }
                .sortedWith(compareBy<JSONObject> { section(it) }.thenBy { val day=LocalDate.parse(it.getString("event_date")).toEpochDay();if(section(it)==2)-day else day }.thenBy { fieldValue(it,"start_time") })
            tasksLayout.removeAllViews()
            tasksLayout.addView(label("${rows.size-done} 個待辦 · $done 個已完成",12).apply { setTextColor(muted);setPadding(0,0,0,dp(8)) })
            var previous=-1
            for(task in visible) {
                val group=section(task)
                if(group!=previous) {
                    tasksLayout.addView(label(listOf("今天","接下來","較早的活動","已完成")[group],15,true).apply { setPadding(dp(2),dp(8),0,dp(8)) })
                    previous=group
                }
                val complete=task.getInt("completed")==1
                val title=task.getString("title")
                val card=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(12),dp(12),dp(8));background=surface(Color.WHITE,border,16) }
                val headline=row().apply { gravity=Gravity.TOP }
                val check=CheckBox(this).apply { isChecked=complete;contentDescription=if(complete)"將${title}移回待辦" else "完成$title";minWidth=dp(40);minHeight=dp(48);buttonTintList=android.content.res.ColorStateList.valueOf(blue) }
                check.setOnCheckedChangeListener { _,value ->
                    try {
                        val result=Core.objectCall(this,"set_completed",task.getInt("id"),if(value)1 else 0)
                        ReminderScheduler.cancel(this,result);refreshTasks()
                        if(value && (result.optJSONArray("cancelled_reminders")?.length() ?: 0)>0)toast("已完成，相關提醒已取消")
                        else if(!value)toast("已移回待辦，可重新設定提醒")
                    } catch(error:Exception) { error("無法更新活動",error) }
                }
                headline.addView(check,LinearLayout.LayoutParams(dp(40),dp(48)))
                val detail=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
                detail.addView(label(title,17,true).apply {
                    maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                    if(complete) { setTextColor(muted);paintFlags=paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG }
                })
                val date=task.getString("event_date")
                val times=listOf(fieldValue(task,"start_time"),fieldValue(task,"end_time")).filter { it.isNotEmpty() }.joinToString("–")
                detail.addView(label(friendlyDate(date)+if(times.isNotEmpty())"  $times" else " · 時間未指定",13).apply { setTextColor(muted);setPadding(0,dp(4),0,0) })
                detail.addView(label(fieldValue(task,"location").ifEmpty { "地點未填" },13).apply { setTextColor(muted);maxLines=2 })
                val reminder=when {
                    complete->"已完成"
                    !task.isNull("next_reminder")->"提醒："+shortTime(task.getLong("next_reminder"))
                    !task.isNull("last_reminder")->"上次提醒已送出"
                    else->"尚未設定提醒"
                }
                detail.addView(label(reminder,12).apply { setTextColor(if(!task.isNull("next_reminder") && !complete)blue else muted);setPadding(0,dp(4),0,0) })
                detail.setOnClickListener { showTaskDetails(task) }
                headline.addView(detail,LinearLayout.LayoutParams(0,-2,1f));card.addView(headline)
                val actions=row().apply { setPadding(dp(32),dp(6),0,0) }
                val edit=quiet(button("編輯") { if(!busy && !editorOpen)showEditor(task,task.getInt("id")) }).apply { contentDescription="編輯$title" }
                val remind=quiet(button(if(task.isNull("next_reminder"))"設定提醒" else "調整提醒") { setReminder(task) }).apply { isEnabled=!complete;contentDescription="設定${title}的提醒";if(complete)alpha=0.4f }
                val delete=quiet(button("刪除") { confirmDelete(task) }).apply { setTextColor(danger);contentDescription="刪除$title" }
                listOf(edit,remind,delete).forEach { actions.addView(it,LinearLayout.LayoutParams(0,dp(44),1f)) }
                card.addView(actions)
                tasksLayout.addView(card,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) })
            }
            if(visible.isEmpty()) {
                val message=when(filter) { 1->"待辦都完成了";2->"還沒有已完成的活動";else->"還沒有活動" }
                tasksLayout.addView(label(message,20,true).apply { gravity=Gravity.CENTER;setPadding(0,dp(48),0,dp(8)) })
                tasksLayout.addView(label(if(filter==2)"勾選活動旁的方框，就會出現在這裡。" else "從圖片新增，或手動記下一個行程。",14).apply { gravity=Gravity.CENTER;setTextColor(muted) })
            }
            taskScroll.post { taskScroll.scrollTo(0,oldScroll) }
        } catch(error:Exception) { error("無法讀取活動",error) }
    }

    private fun friendlyDate(value:String):String = try {
        val date=LocalDate.parse(value);val today=LocalDate.now();val weekday="一二三四五六日"[date.dayOfWeek.value-1]
        when(date) { today->"今天（週$weekday）";today.plusDays(1)->"明天（週$weekday）";else->"${if(date.year!=today.year) "${date.year}/" else ""}${date.monthValue}/${date.dayOfMonth}（週$weekday）" }
    } catch(_:Exception) { value }

    private fun shortTime(value:Long):String {
        val at=Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault())
        return friendlyDate(at.toLocalDate().toString())+" "+at.format(DateTimeFormatter.ofPattern("HH:mm"))
    }

    private fun confirmDelete(task: JSONObject) {
        if (busy || editorOpen) { toast("請先完成目前的操作"); return }
        AlertDialog.Builder(this).setTitle("刪除任務？")
            .setMessage("${task.getString("title")}\n刪除後無法復原，相關提醒也會取消。")
            .setNegativeButton("保留", null).setPositiveButton("刪除") { _, _ ->
                try {
                    ReminderScheduler.cancel(this, Core.objectCall(this, "delete_task", task.getInt("id")))
                    refreshTasks(); status.text = "活動已刪除，相關提醒也已取消。"
                    followupIds=followupIds.filter { it!=task.getInt("id") }
                    if(followupIds.isEmpty())followup.visibility=View.GONE
                } catch (error: Exception) { error("刪除失敗", error) }
            }.show()
    }

    private fun showTaskDetails(task:JSONObject) {
        if(busy || editorOpen)return
        val id=task.getInt("id")
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),dp(12)) }
        val times=listOf(fieldValue(task,"start_time"),fieldValue(task,"end_time")).filter { it.isNotEmpty() }.joinToString("–").ifEmpty { "未指定時間" }
        val reminder=when { !task.isNull("next_reminder")->shortTime(task.getLong("next_reminder"));!task.isNull("last_reminder")->"上次提醒已送出";else->"尚未設定提醒" }
        listOf("日期" to friendlyDate(task.getString("event_date")),"時間" to times,"地點" to fieldValue(task,"location").ifEmpty { "尚未填寫" },
            "提醒" to reminder,"狀態" to if(task.getInt("completed")==1)"已完成" else "待辦").forEach { (caption,value)->
            form.addView(label(caption,12,true).apply { setTextColor(muted);setPadding(0,dp(10),0,dp(3)) })
            form.addView(label(value,17).apply { setTextIsSelectable(true) })
        }
        val source=fieldValue(task,"source_text")
        if(source.isNotBlank())form.addView(quiet(button("查看來源文字") {
            AlertDialog.Builder(this).setTitle("來源文字").setMessage(source).setPositiveButton("返回",null).show()
        }),LinearLayout.LayoutParams(-1,dp(44)))
        AlertDialog.Builder(this).setTitle(task.getString("title"))
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton("編輯") { _,_->showEditor(task,id) }
            .setNeutralButton("提醒") { _,_->setReminder(task) }
            .setNegativeButton("關閉",null).show()
    }

    private fun formatTime(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

    private fun taskActions(task: JSONObject) {
        if (busy || editorOpen) { toast("請先完成目前的辨識或編輯。"); return }
        val actions = arrayOf("編輯任務", "設定提醒", "10秒後測試通知", "取消提醒", "刪除任務")
        AlertDialog.Builder(this).setTitle(task.getString("title")).setItems(actions) { _, which ->
            val id = task.getInt("id")
            when (which) {
                0 -> showEditor(task, id)
                1 -> setReminder(task)
                2 -> scheduleReminder(id, System.currentTimeMillis()+10000, "test")
                3 -> try {
                    ReminderScheduler.cancel(this, Core.objectCall(this,"cancel_reminders",id)); refreshTasks(); toast("已取消提醒")
                } catch (error: Exception) { error("取消失敗",error) }
                4 -> confirmDelete(task)
            }
        }.setNegativeButton("返回",null).show()
    }

    private fun manualTask() {
        if (busy || editorOpen) return
        preview = null
        showEditor(JSONObject().put("title","").put("date","").put("source_text",""))
    }

    private fun newWeeklyTask(start:LocalDate) {
        if(busy || editorOpen)return
        preview=null
        showEditor(JSONObject().put("title","").put("date",start.toString())
            .put("end_date",start.plusWeeks(4).toString()).put("weekdays",start.dayOfWeek.value.toString())
            .put("expand_range",true).put("source_text",""))
    }

    private fun showCalendar() {
        if(busy || editorOpen)return
        var month=YearMonth.from(calendarDate)
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(0,dp(6),0,dp(8)) }
        val header=row().apply { gravity=Gravity.CENTER_VERTICAL }
        val monthTitle=label("",20,true)
        val grid=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        val selectedLabel=label("",14,true).apply { setPadding(dp(4),dp(12),0,dp(8)) }
        val palette=intArrayOf(Color.rgb(39,92,146),Color.rgb(42,111,80),Color.rgb(121,70,143),Color.rgb(165,91,25),Color.rgb(163,61,68),Color.rgb(44,113,127))
        fun render() {
            monthTitle.text="${month.year}年${month.monthValue}月"
            selectedLabel.text="已選："+friendlyDate(calendarDate.toString())
            grid.removeAllViews()
            try {
                val raw=Core.arrayCall(this,"list_tasks")
                val tasks=(0 until raw.length()).map { raw.getJSONObject(it) }.groupBy { it.getString("event_date") }
                val weekdayRow=row()
                "一二三四五六日".forEach { day -> weekdayRow.addView(label(day.toString(),12,true).apply { gravity=Gravity.CENTER;setTextColor(muted) },LinearLayout.LayoutParams(0,dp(28),1f)) }
                grid.addView(weekdayRow)
                val first=month.atDay(1)
                val start=first.minusDays((first.dayOfWeek.value-1).toLong())
                val weeks=(first.dayOfWeek.value-1+month.lengthOfMonth()+6)/7
                for(week in 0 until weeks) {
                    val line=row().apply { gravity=Gravity.TOP }
                    for(day in 0..6) {
                        val date=start.plusDays((week*7+day).toLong())
                        val cell=LinearLayout(this).apply {
                            orientation=LinearLayout.VERTICAL;minimumHeight=dp(72)
                            setPadding(dp(2),dp(3),dp(2),dp(3));background=surface(Color.WHITE,border,0)
                            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            setOnClickListener { calendarDate=date;if(YearMonth.from(date)!=month)month=YearMonth.from(date);render() }
                        }
                        cell.addView(label(date.dayOfMonth.toString(),12,true).apply {
                            contentDescription=date.toString()+"，點選日期"
                            setOnClickListener { calendarDate=date;if(YearMonth.from(date)!=month)month=YearMonth.from(date);render() }
                            gravity=Gravity.CENTER
                            if(date==calendarDate) { setTextColor(Color.WHITE);background=surface(blue,blue,12) }
                            else if(date==LocalDate.now())setTextColor(blue)
                            else if(YearMonth.from(date)!=month)setTextColor(muted)
                        },LinearLayout.LayoutParams(-1,dp(26)))
                        val usedColors=mutableSetOf<Int>()
                        tasks[date.toString()].orEmpty().sortedWith(compareBy<JSONObject> { it.optString("start_time") }.thenBy { it.getInt("id") }).forEach { task ->
                            val done=task.getInt("completed")==1
                            val time=fieldValue(task,"start_time")
                            val title=task.getString("title")
                            var colorIndex=Math.floorMod(task.getInt("id"),palette.size)
                            repeat(palette.size) { if(colorIndex in usedColors)colorIndex=(colorIndex+1)%palette.size }
                            usedColors.add(colorIndex)
                            val chip=label((if(done)"✓ " else "")+(if(time.isNotEmpty())time+"\n" else "")+title,11).apply {
                                isSingleLine=false;maxLines=Int.MAX_VALUE;ellipsize=null
                                setTextColor(Color.WHITE);setPadding(dp(3),dp(5),dp(3),dp(5));minHeight=dp(30)
                                val color=palette[colorIndex]
                                background=surface(color,color,4);alpha=if(done).65f else 1f
                                contentDescription=date.toString()+" "+time+" "+title+(if(done)"，已完成" else "，待辦")
                                setOnClickListener { calendarDate=date;render();showTaskDetails(task) }
                            }
                            cell.addView(chip,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(3) })
                        }
                        line.addView(cell,LinearLayout.LayoutParams(0,-1,1f))
                    }
                    grid.addView(line,LinearLayout.LayoutParams(-1,-2))
                }
            } catch(failure:Exception) { grid.addView(label("無法讀取月曆，請重試。",14)) }
        }
        header.addView(monthTitle,LinearLayout.LayoutParams(0,dp(48),1f))
        header.addView(button("今天") { calendarDate=LocalDate.now();month=YearMonth.from(calendarDate);render();calendarPage.smoothScrollTo(0,0) },LinearLayout.LayoutParams(dp(60),dp(48)))
        header.addView(button("‹") { month=month.minusMonths(1);render();calendarPage.smoothScrollTo(0,0) }.apply { contentDescription="上一個月" },LinearLayout.LayoutParams(dp(44),dp(48)))
        header.addView(button("›") { month=month.plusMonths(1);render();calendarPage.smoothScrollTo(0,0) }.apply { contentDescription="下一個月" },LinearLayout.LayoutParams(dp(44),dp(48)))
        form.addView(header);form.addView(grid);form.addView(selectedLabel)
        form.addView(button("為所選日期新增待辦") { preview=null;showEditor(JSONObject().put("title","").put("date",calendarDate.toString()).put("source_text","")) },LinearLayout.LayoutParams(-1,dp(48)))
        calendarPage.removeAllViews();calendarPage.addView(form);calendarRefresh={ render() };render()
    }

    private fun showWeekly() {
        if(busy || editorOpen)return
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(0,dp(8),0,dp(8)) }
        form.addView(label("每週待辦",22,true))
        val controls=row()
        val period=label("",14,true).apply { gravity=Gravity.CENTER }
        val days=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        fun render() {
            period.text=weekStart.toString()+" — "+weekStart.plusDays(6).toString()
            days.removeAllViews()
            try {
                val raw=Core.arrayCall(this,"list_tasks")
                val tasks=(0 until raw.length()).map { raw.getJSONObject(it) }
                for(offset in 0L..6L) {
                    val date=weekStart.plusDays(offset)
                    days.addView(label(friendlyDate(date.toString()),15,true).apply { setPadding(dp(4),dp(16),0,dp(6)) })
                    val today=tasks.filter { it.getString("event_date")==date.toString() }
                    if(today.isEmpty())days.addView(label("沒有待辦",13).apply { setTextColor(muted) })
                    today.forEach { task ->
                        days.addView(button((if(task.getInt("completed")==1)"✓ " else "○ ")+task.getString("title")+"\n"+fieldValue(task,"start_time").ifEmpty { "未指定時間" }) {
                            showTaskDetails(task)
                        },LinearLayout.LayoutParams(-1,-2))
                    }
                }
            } catch(failure:Exception) { days.addView(label("無法讀取本週待辦，請重試。",14)) }
        }
        controls.addView(button("‹") { weekStart=weekStart.minusWeeks(1);render() }.apply { contentDescription="上一週" },LinearLayout.LayoutParams(dp(48),dp(48)))
        controls.addView(period,LinearLayout.LayoutParams(0,dp(48),1f))
        controls.addView(button("›") { weekStart=weekStart.plusWeeks(1);render() }.apply { contentDescription="下一週" },LinearLayout.LayoutParams(dp(48),dp(48)))
        form.addView(controls)
        val actions=row()
        actions.addView(button("回到本週") { weekStart=LocalDate.now().with(DayOfWeek.MONDAY);render() },LinearLayout.LayoutParams(0,dp(48),1f))
        actions.addView(button("新增每週重複待辦") { newWeeklyTask(if(LocalDate.now() in weekStart..weekStart.plusDays(6))LocalDate.now() else weekStart) },LinearLayout.LayoutParams(0,dp(48),1f))
        form.addView(actions);form.addView(days)
        weeklyPage.removeAllViews();weeklyPage.addView(form);weeklyRefresh={ render() };render()
    }

    private fun pickImage() {
        if (busy || editorOpen) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, 101)
    }

    private fun takePhoto() {
        if (busy || editorOpen) return
        try {
            val folder = File(cacheDir,"captures").apply { mkdirs() }
            val file = File.createTempFile("event_", ".jpg",folder)
            cameraUri = FileProvider.getUriForFile(this, "$packageName.files", file)
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT,cameraUri)
                clipData = ClipData.newRawUri("event",cameraUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            startActivityForResult(intent,102)
        } catch (error: Exception) { error("無法開啟相機",error) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (resultCode != RESULT_OK) return
        val uri = if (requestCode == 102) cameraUri else if (requestCode == 101) data?.data else null
        if (uri != null) recognize(uri)
    }

    private fun setBusy(value: Boolean, text: String) {
        busy = value; status.text = text
        if(::progress.isInitialized)progress.visibility=if(value)View.VISIBLE else View.GONE
        if(value && ::followup.isInitialized) { followup.visibility=View.GONE;followupIds=emptyList() }
        actionButtons.forEach { it.isEnabled = !value }
    }

    private fun recognize(uri: Uri) {
        setBusy(true,"正在讀取圖片…")
        executor.execute {
            try {
                val source = ImageDecoder.createSource(contentResolver,uri)
                val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val largest = maxOf(info.size.width,info.size.height)
                    if (largest > 3200) {
                        val ratio = 3200.0/largest
                        decoder.setTargetSize((info.size.width*ratio).toInt().coerceAtLeast(1),(info.size.height*ratio).toInt().coerceAtLeast(1))
                    }
                }
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        setBusy(false, "可先框選活動區域或旋轉圖片，再開始離線辨識。")
                        prepareImage(bitmap)
                    }
                }
            } catch (error: Exception) {
                runOnUiThread { setBusy(false,"無法讀取圖片。"); error("讀取圖片失敗",error) }
            }
        }
    }

    private fun prepareImage(bitmap: Bitmap) {
        editorOpen = true
        val crop = CropImageView(this, bitmap)
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12),dp(8),dp(12),dp(8)) }
        form.addView(label("拖曳框選活動區域，排除旁邊文字；不框選則辨識整張。",14))
        form.addView(crop, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels*0.48).toInt()))
        val controls = row()
        controls.addView(button("旋轉 90°") { crop.rotate() }, LinearLayout.LayoutParams(0,dp(48),1f))
        controls.addView(button("取消框選") { crop.reset() }, LinearLayout.LayoutParams(0,dp(48),1f))
        form.addView(controls)
        val dialog = AlertDialog.Builder(this).setTitle("圖片辨識範圍").setView(form)
            .setNegativeButton("取消",null).setPositiveButton("開始辨識") { _, _ ->
                editorOpen = false
                chooseImageAnalysis(crop.cropped())
            }.create()
        dialog.setOnDismissListener { editorOpen = false }
        dialog.show()
    }

    private fun runOcr(bitmap: Bitmap) {
        val startedAt = SystemClock.elapsedRealtime()
        preview = bitmap
        setBusy(true,"正在手機離線辨識圖片文字…")
        executor.execute {
            try {
                val result = OfflineOcr.recognize(bitmap,applicationContext) { index,total ->
                    runOnUiThread { if(!isDestroyed && !isFinishing) status.text="正在辨識活動內容…" }
                }
                ocrAlternatives=result.evidence
                processText(result.text,startedAt,result.evidence)
            } catch (failure:Exception) {
                runOnUiThread { setBusy(false,"辨識失敗，可換圖或手動新增。"); error("辨識失敗",failure) }
            }
        }
    }

    private fun showOcrAlternatives() {
        val lines=ocrAlternatives?.optJSONArray("lines") ?: return
        val text=StringBuilder("不同讀法不一定正確，請對照圖片確認後，在草稿欄位修改。\n")
        for (i in 0 until lines.length()) {
            val line=lines.getJSONObject(i)
            if(!line.optBoolean("different_results"))continue
            val options=line.getJSONArray("alternatives")
            val distinct=(0 until options.length()).map { options.getJSONObject(it).getString("text") }.distinct()
            text.append("\n目前採用：").append(line.getString("selected")).append("\n其他讀法：\n")
            distinct.filter { it!=line.getString("selected") }.forEach { text.append("• ").append(it).append("\n") }
        }
        val body=TextView(this).apply { this.text=text.toString();textSize=16f;setTextIsSelectable(true);setPadding(dp(18),dp(12),dp(18),dp(12)) }
        AlertDialog.Builder(this).setTitle("辨識結果比較").setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("返回草稿",null).show()
    }

    private fun reviewOcrText() {
        if (busy || editorOpen) { toast("請先完成目前的操作"); return }
        if (lastOcrText.isBlank()) { toast("請先匯入圖片或貼上活動文字"); return }
        val input = EditText(this).apply {
            setText(lastOcrText); minLines = 8; gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16),dp(8),dp(16),dp(8)) }
        form.addView(label("以下是辨識文字，可修正錯字後重新擷取。此操作不會自動覆寫已儲存的任務。",14))
        form.addView(input)
        AlertDialog.Builder(this).setTitle("辨識文字與重新擷取")
            .setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton("關閉",null).setPositiveButton("重新擷取") { _, _ ->
                setBusy(true,"依修正文字重新擷取…"); processText(input.text.toString())
            }.show()
    }

    private fun processText(text: String, imageStartedAt: Long? = null, ocrEvidence: JSONObject? = null) {
        if (ocrEvidence == null) ocrAlternatives = null
        val ocrFinishedAt = android.os.SystemClock.elapsedRealtime()
        if (text.isBlank()) {
            runOnUiThread { setBusy(false,"沒有辨識到文字，可換清楚的圖片或手動新增。"); toast("圖片沒有可辨識文字") }
            return
        }
        executor.execute {
            try {
                val parseStartedAt = android.os.SystemClock.elapsedRealtime()
                lastOcrText = text
                val referenceDate = LocalDate.now().toString()
                if (imageStartedAt != null) lastImageOcrMs = ocrFinishedAt-imageStartedAt
                val parsed = Core.extract(text, referenceDate)
                val finishedAt = android.os.SystemClock.elapsedRealtime()
                parsed.put("metrics", JSONObject()
                    .put("input_kind", if (imageStartedAt != null) "image" else "pasted_or_corrected_text")
                    .put("reference_date", referenceDate)
                    .put("decode_ocr_ms", imageStartedAt?.let { ocrFinishedAt-it } ?: JSONObject.NULL)
                    .put("parse_ms", finishedAt-parseStartedAt)
                    .put("total_ms", finishedAt-(imageStartedAt ?: ocrFinishedAt))
                    .put("app_version", "0.6.0-byok")
                    .put("timing_scope", "ocr_and_parse_excludes_image_loading_crop_and_review"))
                if (ocrEvidence != null) {
                    parsed.put("ocr",ocrEvidence)
                    val events=parsed.getJSONArray("events")
                    if (ocrEvidence.optInt("disagreement_lines")>0) for (i in 0 until events.length()) {
                        val event=events.getJSONObject(i)
                        val notes=event.optJSONArray("notes") ?: JSONArray().also { event.put("notes",it) }
                        notes.put("部分文字出現不同讀法，請核對原圖，尤其是名稱與地點。")
                    }
                    File(filesDir,"last_image_ocr.json").writeText(parsed.toString(2))
                }
                File(filesDir,"last_ocr.json").writeText(parsed.toString(2))
                val array = parsed.getJSONArray("events")
                drafts = (0 until array.length()).map { array.getJSONObject(it) }
                draftIndex = 0
                draftSavedIds.clear()
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        setBusy(false,"找到 ${drafts.size} 個活動，請核對內容。")
                        if (drafts.isNotEmpty()) nextDraft()
                    }
                }
            } catch (error: Exception) { runOnUiThread { setBusy(false,"資料解析失敗，可手動新增。"); error("解析失敗",error) } }
        }
    }

    private fun pasteText() {
        if (busy || editorOpen) return
        val input = EditText(this).apply { hint="貼上活動名稱、日期、時間與地點"; minLines=5; gravity=Gravity.TOP }
        AlertDialog.Builder(this).setTitle("從文字建立活動").setView(input).setNegativeButton("取消",null)
            .setPositiveButton("擷取") { _, _ -> preview=null; setBusy(true,"正在擷取活動資訊…"); processText(input.text.toString()) }.show()
    }

    private fun nextDraft() {
        if(draftIndex>=drafts.size) {
            refreshTasks()
            if(draftSavedIds.isNotEmpty())offerReminders(draftSavedIds.toList(),"已加入 ${draftSavedIds.size} 個活動，提醒可另外設定。")
            else status.text="沒有新增活動，可換張圖片再試。"
            draftSavedIds.clear()
            return
        }
        showEditor(drafts[draftIndex++],null) { nextDraft() }
    }

    private fun showImagePreview() {
        val image=preview ?: return
        val view=ImageView(this).apply { setImageBitmap(image);adjustViewBounds=true;scaleType=ImageView.ScaleType.FIT_CENTER;setPadding(dp(12),dp(8),dp(12),dp(8)) }
        val dialog=AlertDialog.Builder(this).setTitle("活動圖片").setView(view).setPositiveButton("返回",null).create()
        dialog.show();view.layoutParams=android.widget.FrameLayout.LayoutParams(-1,(resources.displayMetrics.heightPixels*0.65).toInt())
    }

    private fun showEditor(draft:JSONObject,taskId:Int?=null,onNext:(()->Unit)?=null) {
        if(editorOpen || busy)return
        editorOpen=true
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(6),dp(18),dp(16)) }
        if(taskId==null && onNext!=null && preview!=null) {
            val imageRow=row().apply { gravity=Gravity.CENTER_VERTICAL;setPadding(0,0,0,dp(8)) }
            imageRow.addView(ImageView(this).apply { setImageBitmap(preview);scaleType=ImageView.ScaleType.FIT_CENTER;contentDescription="活動圖片，點選放大";setOnClickListener { showImagePreview() } },LinearLayout.LayoutParams(dp(66),dp(76)))
            imageRow.addView(quiet(button("核對原圖") { showImagePreview() }),LinearLayout.LayoutParams(0,dp(44),1f))
            form.addView(imageRow)
        }
        val noteArray=draft.optJSONArray("notes")
        val notes=(0 until (noteArray?.length() ?: 0)).map { noteArray!!.getString(it) }.distinct()
        val important=notes.filterNot { it.contains("不同讀法") }
        val warning=important.take(2).joinToString("\n").ifEmpty {
            if(notes.isNotEmpty())"部分文字可能有誤，請核對名稱與地點。" else ""
        }
        if(warning.isNotEmpty())form.addView(label(warning,12).apply {
            setTextColor(Color.rgb(128,91,39));setPadding(dp(10),dp(8),dp(10),dp(8));background=surface(Color.rgb(255,246,225),Color.rgb(255,246,225),10)
        },LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(8) })
        val inputs=linkedMapOf<String,EditText>()
        fun field(parent:LinearLayout,key:String,caption:String,value:String=fieldValue(draft,key),hintText:String="",picker:Boolean=false):EditText {
            parent.addView(label(caption,13,true).apply { setPadding(0,dp(9),0,dp(5)) })
            return EditText(this).apply {
                setText(value);hint=hintText;textSize=16f;setTextColor(blue);setHintTextColor(muted)
                minHeight=dp(48);setPadding(dp(12),dp(10),dp(12),dp(10));background=surface(Color.WHITE,border,10)
                if(picker) { isFocusable=false;isClickable=true;inputType=InputType.TYPE_NULL }
                else { inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE;minLines=1;maxLines=if(key=="location")3 else 2;gravity=Gravity.TOP }
                parent.addView(this,LinearLayout.LayoutParams(-1,-2));inputs[key]=this
            }
        }
        val titleField=field(form,"title","活動名稱",hintText="輸入活動名稱")
        val dateField=field(form,"date","活動日期",fieldValue(draft,"date").ifEmpty { fieldValue(draft,"event_date") },"點選日期",true)
        dateField.contentDescription="活動日期，點選修改"
        dateField.setOnClickListener { pickDate(dateField) }
        val dateHint=label("",12).apply { setTextColor(muted);setPadding(dp(4),dp(4),0,0) };form.addView(dateHint)
        dateField.addTextChangedListener {
            dateHint.text=try { friendlyDate(LocalDate.parse(it.toString()).toString()) } catch(_:Exception) { "請選擇活動日期" }
        }
        dateField.setText(dateField.text.toString())
        val times=row()
        val beginColumn=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        val endColumn=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        times.addView(beginColumn,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(8) })
        times.addView(endColumn,LinearLayout.LayoutParams(0,-2,1f))
        val begin=field(beginColumn,"start_time","開始時間",hintText="點選時間",picker=true)
        val end=field(endColumn,"end_time","結束時間",hintText="可不填",picker=true)
        begin.setOnClickListener { pickTime(begin) };end.setOnClickListener { pickTime(end) }
        begin.contentDescription="開始時間，點選修改";end.contentDescription="結束時間，點選修改"
        form.addView(times)
        form.addView(quiet(button("不指定時間") { begin.setText("");end.setText("") }),LinearLayout.LayoutParams(-1,dp(44)))
        field(form,"location","地點（選填）",hintText="場館、教室或地址")
        val expand=CheckBox(this).apply { text="分別建立日期範圍內的活動";isChecked=draft.optBoolean("expand_range",false);textSize=14f;setTextColor(blue) }
        var endDate:EditText?=null
        val weekdayChecks=mutableListOf<CheckBox>()
        val advanced=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        var advancedToggle:Button?=null
        if(taskId==null) {
            val hasRange=fieldValue(draft,"end_date").isNotBlank() || fieldValue(draft,"weekdays").isNotBlank()
            advanced.visibility=if(hasRange)View.VISIBLE else View.GONE
            advancedToggle=quiet(button(if(hasRange)"收起多日／重複設定" else "多日或重複活動") {
                advanced.visibility=if(advanced.visibility==View.VISIBLE)View.GONE else View.VISIBLE
                advancedToggle?.text=if(advanced.visibility==View.VISIBLE)"收起多日／重複設定" else "多日或重複活動"
            })
            form.addView(advancedToggle,LinearLayout.LayoutParams(-1,dp(44)))
            endDate=field(advanced,"end_date","到哪一天",hintText="點選結束日期",picker=true)
            val finalDate=endDate!!
            finalDate.setOnClickListener { pickDate(finalDate,try { LocalDate.parse(dateField.text.toString()) } catch(_:Exception) { LocalDate.now() }) }
            advanced.addView(label("每週哪些天？不勾選代表日期範圍內每天。",12).apply { setTextColor(muted);setPadding(0,dp(10),0,dp(4)) })
            val weekRow=row()
            val days=fieldValue(draft,"weekdays").split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
            "一二三四五六日".forEachIndexed { index,ch ->
                val check=CheckBox(this).apply { text=ch.toString();textSize=12f;setPadding(0,0,0,0);minWidth=0;minimumWidth=0;isChecked=index+1 in days;contentDescription="星期$ch" }
                weekdayChecks.add(check);weekRow.addView(check,LinearLayout.LayoutParams(0,dp(48),1f))
            }
            advanced.addView(weekRow);advanced.addView(expand)
            advanced.addView(label("會建立多筆獨立活動，之後可逐筆編輯。",12).apply { setTextColor(muted) })
            advanced.addView(quiet(button("改為單次活動") {
                finalDate.setText("");weekdayChecks.forEach { it.isChecked=false };expand.isChecked=false
                advanced.visibility=View.GONE;advancedToggle?.text="多日或重複活動"
            }),LinearLayout.LayoutParams(-1,dp(42)))
            form.addView(advanced)
        }
        if(fieldValue(draft,"source_text").isNotBlank()) {
            form.addView(quiet(button("來源文字與辨識資訊") {
                val options=mutableListOf("查看來源文字")
                if(onNext!=null && (ocrAlternatives?.optInt("disagreement_lines",0) ?: 0)>0)options.add("查看其他辨識結果")
                if(notes.size>2)options.add("查看全部辨識提醒")
                AlertDialog.Builder(this).setTitle("核對辨識內容").setItems(options.toTypedArray()) { _,which ->
                    when(options[which]) {
                        "查看其他辨識結果"->showOcrAlternatives()
                        "查看全部辨識提醒"->AlertDialog.Builder(this).setTitle("辨識提醒").setMessage(notes.joinToString("\n\n")).setPositiveButton("返回",null).show()
                        else->AlertDialog.Builder(this).setTitle("來源文字").setMessage(fieldValue(draft,"source_text")).setPositiveButton("返回",null).show()
                    }
                }.setNegativeButton("返回",null).show()
            }),LinearLayout.LayoutParams(-1,dp(44)))
        }
        val formError=label("",13).apply { setTextColor(danger);visibility=View.GONE;setPadding(0,dp(8),0,dp(4)) };form.addView(formError)
        val scroll=object:ScrollView(this@MainActivity) {
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
                val cap=(resources.displayMetrics.heightPixels*0.70).toInt()
                val available=if(MeasureSpec.getMode(heightMeasureSpec)==MeasureSpec.UNSPECIFIED)cap else minOf(cap,MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec,MeasureSpec.makeMeasureSpec(available,MeasureSpec.AT_MOST))
            }
        }.apply { addView(form) }
        val title=when { taskId!=null->"編輯活動";onNext!=null->"確認活動 $draftIndex / ${drafts.size}";else->"新增活動" }
        val dialog=AlertDialog.Builder(this).setTitle(title).setView(scroll)
            .setPositiveButton(if(taskId!=null)"儲存變更" else "加入待辦",null)
            .setNegativeButton(if(onNext!=null)"略過" else "取消") { _,_ -> editorOpen=false;container.post { onNext?.invoke() } }.create()
        dialog.setOnDismissListener { editorOpen=false }
        dialog.setOnCancelListener {
            if(onNext!=null && draftSavedIds.isNotEmpty()) {
                offerReminders(draftSavedIds.toList(),"已保留 ${draftSavedIds.size} 個活動。")
                draftSavedIds.clear()
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                formError.visibility=View.GONE
                if(titleField.text.toString().isBlank()) { titleField.error="請填活動名稱";titleField.requestFocus();return@setOnClickListener }
                try { LocalDate.parse(dateField.text.toString()) } catch(_:Exception) {
                    dateField.error="請選擇有效日期";formError.text="請選擇活動日期。";formError.visibility=View.VISIBLE;scroll.smoothScrollTo(0,dateField.top);return@setOnClickListener
                }
                try {
                    val payload=JSONObject()
                    inputs.forEach { (key,value)->payload.put(key,value.text.toString().trim()) }
                    val weekdays=weekdayChecks.mapIndexedNotNull { index,check->if(check.isChecked)index+1 else null }.joinToString(",")
                    if(taskId==null)payload.put("weekdays",weekdays)
                    payload.put("confirmed",true).put("expand_range",expand.isChecked).put("source_text",fieldValue(draft,"source_text"))
                    val result=if(taskId==null)Core.objectCall(this,"save_task",payload.toString()) else Core.objectCall(this,"update_task",taskId,payload.toString())
                    ReminderScheduler.cancel(this,result)
                    val cancelled=result.optJSONArray("cancelled_reminders")?.length() ?: 0
                    val ids=result.optJSONArray("task_ids")?.let { array->(0 until array.length()).map { array.getInt(it) } } ?: listOfNotNull(taskId)
                    dialog.dismiss();editorOpen=false;refreshTasks()
                    if(onNext!=null) { draftSavedIds.addAll(ids);onNext.invoke() }
                    else if(taskId==null)offerReminders(ids,"已加入待辦，提醒可另外設定。")
                    else if(cancelled>0)offerReminders(ids,"活動時間已更新，舊提醒已取消，請重新設定。")
                    else { status.text="已儲存變更。";toast("活動已更新") }
                } catch(failure:Exception) {
                    formError.text=failure.message?.substringAfter("ValueError: ")?.lineSequence()?.firstOrNull()?.take(180) ?: "資料尚未完整，請確認後再試。"
                    formError.visibility=View.VISIBLE
                    if(taskId==null && (fieldValue(draft,"end_date").isNotBlank() || endDate?.text?.isNotBlank()==true || weekdayChecks.any { it.isChecked })) {
                        advanced.visibility=View.VISIBLE;advancedToggle?.text="收起多日／重複設定"
                    }
                    formError.post { scroll.smoothScrollTo(0,formError.top) }
                }
            }
        }
        dialog.show();dialog.window?.setLayout(-1,ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun pickDate(field: EditText, fallback:LocalDate=LocalDate.now()) {
        val initial = try { LocalDate.parse(field.text.toString()) } catch (_:Exception) { fallback }
        DatePickerDialog(this,{ _, y,m,d -> field.setText(LocalDate.of(y,m+1,d).toString()) },
            initial.year,initial.monthValue-1,initial.dayOfMonth).show()
    }

    private fun pickTime(field: EditText) {
        val initial = try { LocalTime.parse(field.text.toString()) } catch (_:Exception) { LocalTime.now() }
        TimePickerDialog(this,{ _,h,m -> field.setText(LocalTime.of(h,m).format(DateTimeFormatter.ofPattern("HH:mm"))) },
            initial.hour,initial.minute,true).show()
    }

    private fun ensureNotifications(): Boolean {
        if (ReminderScheduler.allowed(this)) return true
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),201)
            toast("允許通知後，會接著設定提醒。")
        } else {
            toast("請開啟此 App 的通知權限。")
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
        }
        return false
    }

    private fun setReminder(task:JSONObject) {
        if(busy || editorOpen) { toast("請先完成目前的活動確認");return }
        if(task.getInt("completed")==1) { toast("先移回待辦，再設定提醒");return }
        if(!ReminderScheduler.allowed(this)) {
            pendingReminderTaskId=task.getInt("id")
            ensureNotifications();return
        }
        pendingReminderTaskId=null
        val choices=mutableListOf<Pair<String,Long?>>()
        try {
            val start=LocalDateTime.of(LocalDate.parse(task.getString("event_date")),LocalTime.parse(fieldValue(task,"start_time")))
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            if(start-15*60*1000>System.currentTimeMillis())choices.add("提前 15 分鐘（${shortTime(start-15*60*1000)}）" to start-15*60*1000)
            if(start>System.currentTimeMillis())choices.add("活動開始時（${shortTime(start)}）" to start)
        } catch(_:Exception) {}
        choices.add("自訂日期與時間" to null)
        if(!task.isNull("next_reminder"))choices.add("取消目前提醒" to -1L)
        AlertDialog.Builder(this).setTitle("什麼時候提醒？")
            .setItems(choices.map { it.first }.toTypedArray()) { _,which ->
                val at=choices[which].second
                when(at) {
                    null->customReminder(task)
                    -1L->try {
                        ReminderScheduler.cancel(this,Core.objectCall(this,"cancel_reminders",task.getInt("id")))
                        refreshTasks();status.text="已取消這個活動的提醒。"
                    } catch(error:Exception) { error("無法取消提醒",error) }
                    else->confirmReminder(task,at)
                }
            }.setNegativeButton("取消",null).show()
    }

    private fun customReminder(task:JSONObject) {
        var initial=LocalDateTime.now().plusMinutes(5)
        if(!task.isNull("next_reminder")) {
            val value=task.getLong("next_reminder")
            if(value>System.currentTimeMillis())initial=Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).toLocalDateTime()
        }
        DatePickerDialog(this,{ _,year,month,day ->
            TimePickerDialog(this,{ _,hour,minute ->
                val selected=LocalDateTime.of(year,month+1,day,hour,minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                confirmReminder(task,selected)
            },initial.hour,initial.minute,true).apply { setTitle("提醒時間") }.show()
        },initial.year,initial.monthValue-1,initial.dayOfMonth).apply { setTitle("提醒日期") }.show()
    }

    private fun confirmReminder(task:JSONObject,at:Long) {
        if(at<=System.currentTimeMillis()) { toast("這個時間已經過了，請選擇之後的時間。");customReminder(task);return }
        AlertDialog.Builder(this).setTitle("確認提醒")
            .setMessage("${task.getString("title")}\n\n${formatTime(at)}\n到時會收到手機通知。")
            .setNegativeButton("取消",null).setPositiveButton("設定提醒") { _,_ -> scheduleReminder(task.getInt("id"),at,"normal") }.show()
    }

    private fun resumeReminderFlow() {
        if(!ReminderScheduler.allowed(this))return
        val request=pendingReminder
        val exact=Build.VERSION.SDK_INT<31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        if(request!=null && (!pendingExactSettings || exact)) {
            pendingReminder=null;pendingExactSettings=false
            scheduleReminder(request.first,request.second,request.third)
        } else if(pendingReminderTaskId!=null && !editorOpen && !busy) {
            val id=pendingReminderTaskId!!;pendingReminderTaskId=null
            val raw=Core.call(this,"get_task",id)
            if(raw!="null")container.post { setReminder(JSONObject(raw)) }
        }
    }

    private fun scheduleReminder(taskId:Int, fireAt:Long, kind:String, allowInexact:Boolean = false) {
        if (!ReminderScheduler.allowed(this)) {
            pendingReminder=Triple(taskId,fireAt,kind);pendingExactSettings=false
            ensureNotifications();return
        }
        if (fireAt <= System.currentTimeMillis()) { toast("提醒時間必須晚於現在，請重新選擇。"); return }
        val canExact = Build.VERSION.SDK_INT < 31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        if (!canExact && !allowInexact && Build.VERSION.SDK_INT >= 31) {
            AlertDialog.Builder(this).setTitle("需要精準提醒權限")
                .setMessage("要在指定時間提醒，請先允許「鬧鐘與提醒」。一般提醒可能被系統延後。")
                .setPositiveButton("開啟設定") { _, _ ->
                    try {
                        pendingReminder = Triple(taskId,fireAt,kind)
                        pendingExactSettings=true
                        startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))
                    } catch (error:Exception) { pendingReminder=null; error("無法開啟設定",error) }
                }.setNeutralButton("允許延後") { _, _ -> scheduleReminder(taskId,fireAt,kind,true) }
                .setNegativeButton("取消",null).show()
            return
        }
        try {
            val result=Core.objectCall(this,"schedule_reminder",taskId,fireAt,kind)
            ReminderScheduler.cancel(this,result)
            val exact=ReminderScheduler.schedule(this,result.getInt("reminder_id"),result.getLong("fire_at"))
            pendingReminder=null;pendingExactSettings=false
            if(kind=="normal" && taskId in followupIds) {
                val remaining=followupIds.filter { it!=taskId }
                if(remaining.isNotEmpty())offerReminders(remaining,"提醒已設定，還可繼續設定其他活動。")
                else { followup.visibility=View.GONE;followupIds=emptyList() }
            }
            refreshTasks()
            status.text="${if(kind=="test") "測試" else "活動"}提醒：${formatTime(fireAt)}，可離開 App 等待通知。"
            if(!exact) status.append("\n一般提醒可能延遲，請開啟精準提醒權限。")
        } catch(error:Exception) { error("無法設定提醒",error) }
    }

    private fun updatePermissions() {
        val exact=Build.VERSION.SDK_INT<31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        val allowed=ReminderScheduler.allowed(this)
        permissions.text=when { !allowed->"通知尚未開啟 · 設定";!exact->"準時提醒待開啟 · 設定";else->"提醒已就緒" }
        permissions.setTextColor(if(allowed && exact)muted else Color.rgb(145,97,34))
        permissions.contentDescription="提醒設定："+permissions.text
    }

    private fun permissionSettings() {
        val options=if(Build.VERSION.SDK_INT>=31)arrayOf("通知設定","準時提醒設定") else arrayOf("通知設定")
        AlertDialog.Builder(this).setTitle("提醒設定").setMessage(null).setItems(options) { _, which ->
            if(which==0) {
                if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),201)
                else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
            } else if(Build.VERSION.SDK_INT>=31) {
                try { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) }
                catch(error:Exception) { error("無法開啟設定",error) }
            }
        }.setNegativeButton("返回",null).show()
    }

    override fun onRequestPermissionsResult(requestCode:Int, permissions:Array<out String>, grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        updatePermissions()
        if(requestCode==201 && grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED) {
            executor.execute { try { ReminderScheduler.restore(applicationContext) } catch (_:Exception) {} }
            toast("通知已開啟")
            resumeReminderFlow()
        }
    }
}
