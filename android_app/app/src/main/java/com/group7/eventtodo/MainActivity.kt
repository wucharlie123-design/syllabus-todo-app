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
    private lateinit var startupScreen: StartupScreen
    private var homeReady = false
    private var startupLoading = false
    private var pendingMediaResult:Triple<Int,Int,Intent?>?=null
    private var startupDataReady = false
    private var startupAnimationReady = false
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
                if (!homeReady) return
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
    private val blue = Color.rgb(16, 43, 82)
    private lateinit var calendarPage: ScrollView
    private lateinit var weeklyPage: LinearLayout
    private var activePage=-1
    private var calendarDirty=true
    private var weeklyDirty=true
    private lateinit var assistantPage: android.widget.FrameLayout
    private var weeklyRefresh:(()->Unit)?=null
    private lateinit var listFilters: View
    private val bottomButtons=mutableListOf<Button>()
    private var calendarRefresh:(()->Unit)?=null
    private var calendarDate=LocalDate.now()
    private val cream = Color.rgb(255, 246, 232)
    private val externalCalendar by lazy { ExternalCalendarUi(this,executor) }
    private val planner by lazy { PlannerUi(this, { refreshTasks() }, { setReminder(it) }, { showImagePreview() }, { preview!=null }, { preview }, { externalCalendar.taskMenu(it) }) }

    override fun onCreate(state: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(state)
        CalendarBridge.taskFromUri(this,intent.data)?.let { intent.putExtra("task_id",it) }
        cameraUri = state?.getString("camera_uri")?.let(Uri::parse)
        startupScreen = StartupScreen(this)
        setContentView(startupScreen)
        ViewCompat.setOnApplyWindowInsetsListener(startupScreen) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        // First draw the loading UI, then initialize Python/SQLite off the main thread.
        startupScreen.post {
            if (!isFinishing && !isDestroyed) {
                startupScreen.playShutter {
                    startupAnimationReady = true
                    finishStartupIfReady()
                }
                initializeStartup()
            }
        }
    }

    private fun initializeStartup() {
        if (startupLoading || homeReady || isFinishing || isDestroyed) return
        startupLoading = true
        startupScreen.showLoading()
        executor.execute {
            val failure = try { Core.call(applicationContext, "list_tasks"); null } catch (error: Exception) { error }
            runOnUiThread {
                startupLoading = false
                if (!isFinishing && !isDestroyed) {
                    if (failure == null) {
                        startupDataReady = true
                        finishStartupIfReady()
                    } else {
                        android.util.Log.e("SnaPlan", "Startup initialization failed", failure)
                        startupScreen.showFailure { initializeStartup() }
                    }
                }
            }
        }
    }

    private fun finishStartupIfReady() {
        if (!startupDataReady || !startupAnimationReady || homeReady || isFinishing || isDestroyed) return
        startupScreen.dispose()
        buildHome()
    }

    private fun buildHome() {
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cream)
            setPadding(dp(16),dp(12),dp(16),0)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cream)
            addView(container, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(root)
        window.navigationBarColor = cream
        val heading=row().apply { gravity=Gravity.CENTER_VERTICAL }
        val brand=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        brand.addView(label("SnaPlan",26,true))
        brand.addView(label("把活動圖片，整理成你的行程",12).apply { setTextColor(muted) })
        heading.addView(brand,LinearLayout.LayoutParams(0,-2,1f))
        heading.addView(quiet(NavigationIcon(this,"settings","工具與設定").apply { setOnClickListener { if(!busy && !editorOpen)homeMenu() } }),LinearLayout.LayoutParams(dp(52),dp(48)))
        container.addView(heading)
        permissions=label("",12).apply { gravity=Gravity.END;setOnClickListener { permissionSettings() };setPadding(0,dp(4),0,0) }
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
            val item=button(title) { if(filter!=index) { filter=index;updateFilters();refreshTasks(true) } }.apply { background=UiTheme.choice(this@MainActivity,fill=blue) }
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
        weeklyPage=LinearLayout(this).apply { visibility=View.GONE;orientation=LinearLayout.VERTICAL }
        container.addView(weeklyPage,LinearLayout.LayoutParams(-1,0,1f))
        assistantPage=android.widget.FrameLayout(this).apply { visibility=View.GONE }
        container.addView(assistantPage,LinearLayout.LayoutParams(-1,0,1f))
        val divider=View(this).apply { setBackgroundColor(Color.rgb(237, 229, 216)) }
        root.addView(divider,LinearLayout.LayoutParams(-1,dp(1)))
        val navigation=row().apply {
            tag="bottom-navigation"
            isBaselineAligned=false
            setBackgroundColor(cream)
            setPadding(0,dp(2),0,0)
            elevation=0f
        }
        val navKinds=listOf("tasks","calendar","repeat","add","chat")
        val navLabels=listOf("待辦","日曆","每週","新增","對話")
        navKinds.forEachIndexed { index,kind ->
            val item=quiet(NavigationIcon(this,kind,navLabels[index]).apply {
                setOnClickListener {
                    if(!busy && !editorOpen && (index==3 || index!=activePage))when(index) {
                        0 -> selectBottomPage(0)
                        1 -> { selectBottomPage(1);showCalendar() }
                        2 -> { selectBottomPage(2);showWeekly() }
                        3 -> showAddMenu()
                        4 -> { selectBottomPage(4);if(assistantPage.childCount==0)assistantPage.addView(planner.assistantView()) }
                    }
                }
            })
            navigation.addView(item,LinearLayout.LayoutParams(0,dp(62),1f));bottomButtons.add(item);actionButtons.add(item)
        }
        root.addView(navigation, LinearLayout.LayoutParams(-1, -2))
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars=insets.getInsets(WindowInsetsCompat.Type.systemBars())
            container.setPadding(dp(16)+bars.left,dp(8)+bars.top,dp(16)+bars.right,0)
            navigation.setPadding(bars.left,dp(2),bars.right,bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
        selectBottomPage(0)
        ReminderScheduler.channel(this)
        try { refreshTasks() } catch(error:Exception) { error("無法讀取活動",error) }
        updateFilters()
        try {
            val saved=File(filesDir,"last_ocr.json")
            if(saved.exists())lastOcrText=JSONObject(saved.readText()).optString("text")
        } catch(_:Exception) {}
        homeReady = true
        updatePermissions()
        resumeReminderFlow()
        executor.execute {
            try { ReminderScheduler.restore(applicationContext) }
            catch (error: Exception) { android.util.Log.e("EventTodo", "restore", error) }
        }
        val notificationLaunch=intent.hasExtra("task_id")
        val mediaResult=pendingMediaResult;pendingMediaResult=null
        if(mediaResult!=null)handleMediaResult(mediaResult.first,mediaResult.second,mediaResult.third)
        openNotificationTask(intent)
        if(!notificationLaunch && mediaResult==null)container.post {
            if(!isFinishing && !isDestroyed)NotificationWelcome.maybeShow(this) { ensureNotifications() }
        }
    }

    override fun onDestroy() {
        if (::startupScreen.isInitialized) startupScreen.dispose()
        super.onDestroy()
    }

    private fun selectBottomPage(page:Int) {
        activePage=page
        taskScroll.visibility=if(page==0)View.VISIBLE else View.GONE
        listFilters.visibility=if(page==0)View.VISIBLE else View.GONE
        calendarPage.visibility=if(page==1)View.VISIBLE else View.GONE
        weeklyPage.visibility=if(page==2)View.VISIBLE else View.GONE
        assistantPage.visibility=if(page==4)View.VISIBLE else View.GONE
        permissions.visibility=if(page in listOf(1,2,4))View.GONE else View.VISIBLE
        status.visibility=if(page in listOf(1,2,4))View.GONE else View.VISIBLE
        followup.visibility=if(page==0 && followupIds.isNotEmpty())View.VISIBLE else View.GONE
        bottomButtons.forEachIndexed { index,item ->
            val selected=index==page
            item.isSelected=selected
            item.setTextColor(if(selected)blue else muted)
            (item as? NavigationIcon)?.tint(if(selected)Color.rgb(255,98,82) else Color.rgb(16,43,82))
            // Preserve the existing ripple through selection changes; do not restart its animation.
        }
    }

    private fun showAddMenu() {
        planner.menu("新增待辦","從圖片辨識活動，或自行填寫。",listOf(
            "匯入圖片" to { pickImage() },"拍照辨識" to { takePhoto() },"手動新增" to { manualTask() }
        ))
    }

    private fun homeMenu() {
        if(busy || editorOpen)return
        planner.menu("工具與設定","辨識來源、提醒與選用的雲端功能。",listOf(
            "貼上活動文字" to { pasteText() },"查看／修正辨識文字" to { reviewOcrText() },
            "提醒設定" to { permissionSettings() },"外部行事曆與匯出" to { externalCalendar.tools() },
            "雲端 AI 設定（自備金鑰）" to { cloudSettings() }
        ))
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
                        AlertDialog.Builder(this).setTitle("尚未設定雲端AI").setMessage("請先在「工具與設定 → 雲端 AI 設定」填入自己的金鑰與看圖模型；你也可以直接離線辨識。")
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
        if (homeReady) {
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
        CalendarBridge.taskFromUri(this,intent.data)?.let { intent.putExtra("task_id",it) }
        if (homeReady) openNotificationTask(intent)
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
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL;isBaselineAligned=false;gravity=Gravity.CENTER_VERTICAL }
    private fun label(text: String, size: Int = 16, bold: Boolean = false) = TextView(this).apply {
        this.text = text;includeFontPadding=false; textSize = size.toFloat(); setTextColor(blue);UiSymbol.decorate(this,text,blue)
        if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
    }
    private fun surface(fill:Int,stroke:Int=fill,radius:Int=12)=android.graphics.drawable.GradientDrawable().apply {
        setColor(fill);cornerRadius=dp(radius).toFloat();setStroke(dp(1),stroke)
    }
    private fun button(text:String,action:()->Unit)=UiTheme.button(this,text,action=action)
    private fun primary(button:Button)=button.apply { setTextColor(Color.WHITE);compoundDrawables.filterNotNull().forEach { it.setTint(Color.WHITE) };background=UiTheme.press(this@MainActivity,UiTheme.coral) }
    private fun quiet(button:Button)=button.apply { backgroundTintList=null;stateListAnimator=null;elevation=0f;background=UiTheme.press(this@MainActivity,Color.TRANSPARENT) }
    private fun toast(text: String) { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
    private fun error(title: String, exception: Exception) {
        if (!isFinishing && !isDestroyed) AlertDialog.Builder(this).setTitle(title).setMessage(exception.message ?: "請稍後再試").setPositiveButton("確定", null).show()
    }
    private fun fieldValue(json: JSONObject, name: String) = if (json.isNull(name)) "" else json.optString(name, "")

    private fun refreshTasks(resetScroll:Boolean=false) {
        calendarDirty=true;weeklyDirty=true
        if(activePage==1) { calendarRefresh?.invoke();calendarDirty=false }
        if(activePage==2) { weeklyRefresh?.invoke();weeklyDirty=false }
        if(!::tasksLayout.isInitialized)return
        try {
            val oldScroll=if(::taskScroll.isInitialized && !resetScroll)taskScroll.scrollY else 0
            val all=Core.arrayCall(this,"list_tasks")
            val model=Core.viewObject("agenda",all.toString(),filter,LocalDate.now().toString())
            val rawRows=model.getJSONArray("rows")
            val visible=(0 until rawRows.length()).map { rawRows.getJSONObject(it) }
            val done=model.getInt("completed")
            fun section(task:JSONObject)=task.getInt("_section")
            tasksLayout.removeAllViews()
            tasksLayout.addView(label("${model.getInt("pending")} 個待辦 · $done 個已完成",12).apply { setTextColor(muted);setPadding(0,0,0,dp(8)) })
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
                val detail=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(0,dp(8),0,0) }
                detail.addView(label((if(task.optBoolean("is_priority"))"★ " else "")+title,17,true).apply {
                    maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                    if(complete) { setTextColor(muted);paintFlags=paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG }
                })
                val cardText=Core.viewObject("card_text",task.toString(),LocalDate.now().toString())
                detail.addView(label(cardText.getString("category"),12).apply { setTextColor(muted) })
                detail.addView(label(cardText.getString("date"),13).apply { setTextColor(muted);setPadding(0,dp(4),0,0) })
                detail.addView(label(cardText.getString("location"),13).apply { setTextColor(muted);maxLines=2 })
                val reminder=when {
                    complete->"已完成"
                    !task.isNull("next_reminder")->"提醒："+shortTime(task.getLong("next_reminder"))
                    !task.isNull("last_reminder")->"上次提醒已送出"
                    else->"尚未設定提醒"
                }
                detail.addView(label(reminder,12).apply { setTextColor(if(!task.isNull("next_reminder") && !complete)blue else muted);setPadding(0,dp(4),0,0) })
                detail.setOnClickListener { showTaskDetails(task) }
                headline.addView(detail,LinearLayout.LayoutParams(0,-2,1f));card.addView(headline)
                val actions=row().apply { setPadding(dp(32),dp(8),0,0) }
                val edit=quiet(button("✎ 編輯") { if(!busy && !editorOpen)showEditor(task,task.getInt("id")) }).apply { contentDescription="編輯$title" }
                val remind=quiet(button(if(task.isNull("next_reminder"))"♧ 設定提醒" else "♧ 調整提醒") { setReminder(task) }).apply { isEnabled=!complete;contentDescription="設定${title}的提醒";if(complete)alpha=0.4f }
                val delete=quiet(button("刪除") { confirmDelete(task) }).apply { setTextColor(danger);compoundDrawables.filterNotNull().forEach { it.setTint(danger) };contentDescription="刪除$title" }
                listOf(edit,remind,delete).forEach { it.gravity=Gravity.START or Gravity.CENTER_VERTICAL;it.textSize=12f;it.compoundDrawablePadding=dp(4);it.setPadding(dp(4),0,dp(4),0);actions.addView(it,LinearLayout.LayoutParams(0,dp(44),1f)) }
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

    private fun friendlyDate(value:String)=Core.viewText("friendly_date",JSONObject.quote(value),LocalDate.now().toString())

    private fun shortTime(value:Long):String {
        val at=Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault())
        return friendlyDate(at.toLocalDate().toString())+" "+at.format(DateTimeFormatter.ofPattern("HH:mm"))
    }

    private fun confirmDelete(task: JSONObject) {
        if(busy || editorOpen)return
        planner.delete(task)
    }

    private fun showTaskDetails(task:JSONObject) {
        if(busy || editorOpen)return
        planner.details(task)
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
        if(calendarPage.childCount>0) { if(calendarDirty)calendarRefresh?.invoke();calendarDirty=false;return }
        var month=YearMonth.from(calendarDate)
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(0,dp(6),0,dp(8));tag="month-page" }
        val header=row().apply { gravity=Gravity.CENTER_VERTICAL }
        val monthTitle=label("",20,true)
        val grid=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        val selectedLabel=label("",14,true).apply { setPadding(dp(4),dp(12),0,dp(8)) }
        fun render() {
            monthTitle.text="${month.year}年${month.monthValue}月"
            selectedLabel.text="已選："+friendlyDate(calendarDate.toString())
            grid.removeAllViews()
            try {
                val raw=Core.arrayCall(this,"list_tasks")
                val monthModel=Core.viewObject("month_grid",raw.toString(),month.year,month.monthValue)
                val weekRows=monthModel.getJSONArray("weeks")
                val weekdayRow=row()
                "一二三四五六日".forEach { day -> weekdayRow.addView(label(day.toString(),12,true).apply { gravity=Gravity.CENTER;setTextColor(muted) },LinearLayout.LayoutParams(0,dp(28),1f)) }
                grid.addView(weekdayRow)
                for(week in 0 until weekRows.length()) {
                    val line=row().apply { gravity=Gravity.TOP }
                    for(day in 0..6) {
                        val cellModel=weekRows.getJSONArray(week).getJSONObject(day)
                        val date=LocalDate.parse(cellModel.getString("date"))
                        val cell=LinearLayout(this).apply {
                            orientation=LinearLayout.VERTICAL;minimumHeight=dp(72)
                            setPadding(dp(2),dp(3),dp(2),dp(3));background=surface(Color.WHITE,border,0)
                            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            setOnClickListener { if(calendarDate!=date) { calendarDate=date;if(YearMonth.from(date)!=month)month=YearMonth.from(date);render() } }
                        }
                        cell.addView(label(date.dayOfMonth.toString(),12,true).apply {
                            contentDescription=date.toString()+"，點選日期"
                            setOnClickListener { if(calendarDate!=date) { calendarDate=date;if(YearMonth.from(date)!=month)month=YearMonth.from(date);render() } }
                            gravity=Gravity.CENTER
                            if(date==calendarDate) { setTextColor(Color.WHITE);background=surface(blue,blue,12) }
                            else if(date==LocalDate.now())setTextColor(blue)
                            else if(YearMonth.from(date)!=month)setTextColor(muted)
                        },LinearLayout.LayoutParams(-1,dp(26)))
                        val cellTasks=cellModel.getJSONArray("tasks")
                        (0 until cellTasks.length()).map { cellTasks.getJSONObject(it) }.forEach { task ->
                            val done=task.getInt("completed")==1
                            val chip=label(task.getString("_chip"),11).apply {
                                isSingleLine=false;maxLines=Int.MAX_VALUE;ellipsize=null
                                setTextColor(Color.WHITE);setPadding(dp(3),dp(5),dp(3),dp(5));minHeight=dp(30)
                                val color=if(task.optBoolean("is_priority"))Color.rgb(221,76,59) else UiTheme.eventColor(task)
                                setTextColor(if(task.optBoolean("is_priority"))Color.WHITE else blue)
                                background=surface(color,color,4);alpha=if(done).65f else 1f
                                contentDescription=task.getString("_accessibility")
                                setOnClickListener { showTaskDetails(task) }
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
        calendarPage.removeAllViews();calendarPage.addView(form);calendarRefresh={ render() };render();calendarDirty=false
    }

    private fun showWeekly() {
        if(busy || editorOpen)return
        if(weeklyPage.childCount>0) { if(weeklyDirty)weeklyRefresh?.invoke();weeklyDirty=false;return }
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;tag="week-page";setPadding(0,dp(10),0,0) }
        val heading=row().apply { gravity=Gravity.CENTER_VERTICAL;setPadding(dp(2),0,dp(2),dp(12)) }
        val title=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        title.addView(label("每週行程",22,true))
        title.addView(label("固定重複安排，一週一眼掌握",12).apply { setTextColor(muted);setPadding(0,dp(5),0,0) })
        heading.addView(title,LinearLayout.LayoutParams(0,-2,1f))
        val summary=label("",12,true).apply {
            gravity=Gravity.CENTER;setPadding(dp(10),dp(7),dp(10),dp(7))
            background=surface(Color.rgb(255,232,222),radius=12)
        }
        heading.addView(summary)
        form.addView(heading)
        val card=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;tag="weekly-timetable-card"
            background=UiTheme.shape(this@MainActivity,Color.WHITE,Color.rgb(232,228,220),18)
            clipToOutline=true
        }
        val dayHeader=row().apply { tag="weekly-day-header";setBackgroundColor(Color.WHITE);isBaselineAligned=false }
        val unknown=button("未指定完整時間") {}.apply {
            visibility=View.GONE;gravity=Gravity.START or Gravity.CENTER_VERTICAL;setTextColor(muted)
            background=UiTheme.press(this@MainActivity,Color.rgb(250,243,232),radius=12)
        }
        val timeline=FrameLayout(this)
        val scroll=ScrollView(this).apply {
            addView(timeline);isFillViewport=false;contentDescription="週課表捲動區"
            isVerticalScrollBarEnabled=false
        }
        fun render() {
            dayHeader.removeAllViews();timeline.removeAllViews()
            try {
                val raw=Core.arrayCall(this,"planner_call","weekly_schedule")
                val tasks=(0 until raw.length()).map { raw.getJSONObject(it) }
                summary.text="${tasks.size} 個時段"
                dayHeader.addView(label("時間",10).apply { setTextColor(muted);gravity=Gravity.CENTER },LinearLayout.LayoutParams(dp(42),dp(48)))
                for(i in 0..6) {
                    val weekday=i+1;val today=weekday==LocalDate.now().dayOfWeek.value
                    dayHeader.addView(button("${"一二三四五六日"[i]}") {
                        planner.agenda("每週${"一二三四五六日"[i]}",tasks.filter { it.getInt("display_weekday")==weekday }) {
                            newWeeklyTask(LocalDate.now().with(java.time.temporal.TemporalAdjusters.nextOrSame(DayOfWeek.of(weekday))))
                        }
                    }.apply {
                        contentDescription="查看每週${"一二三四五六日"[i]}行程";textSize=13f;includeFontPadding=false
                        gravity=Gravity.CENTER;setPadding(0,0,0,0)
                        setTypeface(null,android.graphics.Typeface.BOLD)
                        setTextColor(if(today)UiTheme.coral else if(i>=5)muted else blue)
                        background=UiTheme.press(this@MainActivity,if(today)Color.rgb(255,239,231) else Color.WHITE,radius=12)
                    },LinearLayout.LayoutParams(0,dp(48),1f))
                }
                val partition=Core.viewObject("weekly_partition",raw.toString())
                val timedRaw=partition.getJSONArray("timed");val waitingRaw=partition.getJSONArray("waiting")
                val timed=(0 until timedRaw.length()).map { timedRaw.getJSONObject(it) }
                val waiting=(0 until waitingRaw.length()).map { waitingRaw.getJSONObject(it) }
                unknown.visibility=if(waiting.isEmpty())View.GONE else View.VISIBLE
                unknown.text="時間待確認 · ${waiting.size} 項活動  ›"
                unknown.setOnClickListener { planner.agenda("重複行程 · 時間待確認",waiting) { newWeeklyTask(LocalDate.now()) } }
                timeline.addView(WeekScheduleView(this,null,timed) { showTaskDetails(it) },FrameLayout.LayoutParams(-1,-2))
            } catch(error:Exception) { timeline.addView(label("無法讀取週課表，請稍後重試。",14)) }
        }
        form.addView(unknown,LinearLayout.LayoutParams(-1,dp(44)).apply { bottomMargin=dp(8) })
        card.addView(dayHeader)
        card.addView(View(this).apply { setBackgroundColor(Color.rgb(236,232,224)) },LinearLayout.LayoutParams(-1,dp(1)))
        card.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        form.addView(card,LinearLayout.LayoutParams(-1,0,1f))
        form.addView(label("點星期看固定安排 · 點活動查看或修改",11).apply {
            gravity=Gravity.CENTER;setTextColor(muted);setPadding(0,dp(8),0,dp(8))
        })
        form.addView(primary(button("＋ 新增每週重複待辦") { newWeeklyTask(LocalDate.now()) }),LinearLayout.LayoutParams(-1,dp(48)).apply { bottomMargin=dp(10) })
        weeklyPage.addView(form,LinearLayout.LayoutParams(-1,-1));weeklyRefresh={ render() };render();weeklyDirty=false
    }

    private fun pickImage() {
        if (busy || editorOpen) return
        val picker=androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
        val request=androidx.activity.result.PickVisualMediaRequest.Builder()
            .setMediaType(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly).build()
        startActivityForResult(picker.createIntent(this,request),101)
    }

    private fun takePhoto() {
        if (busy || editorOpen) return
        startActivityForResult(Intent(this,CameraCaptureActivity::class.java),102)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode !in listOf(101,102,ExternalCalendarUi.SAVE_FILE))return
        if(!homeReady) { pendingMediaResult=Triple(requestCode,resultCode,data);return }
        handleMediaResult(requestCode,resultCode,data)
    }

    private fun handleMediaResult(requestCode:Int,resultCode:Int,data:Intent?) {
        if(requestCode==ExternalCalendarUi.SAVE_FILE) { externalCalendar.result(resultCode,data);return }
        if (resultCode != RESULT_OK) {
            if(requestCode in listOf(101,102)) { cameraUri=null;setBusy(false,"已取消新增圖片，原有活動不受影響。") }
            return
        }
        val uri = if(requestCode==102)data?.data ?: cameraUri else if(requestCode==101)data?.data else null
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
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16),0,dp(16),0) }
        form.addView(label("拖曳框選活動區域；不框選則辨識整張。",14).apply { setPadding(0,dp(8),0,dp(10)) })
        form.addView(crop, LinearLayout.LayoutParams(-1,0,1f))
        val controls = row().apply { setPadding(0,dp(8),0,dp(8)) }
        controls.addView(button("旋轉 90°") { crop.rotate() }, LinearLayout.LayoutParams(0,dp(48),1f).apply { marginEnd=dp(8) })
        controls.addView(button("重設框選") { crop.reset() }, LinearLayout.LayoutParams(0,dp(48),1f))
        form.addView(controls)
        lateinit var dialog:MediaScreen
        val cancel=button("取消新增") { dialog.dismiss() }
        val analyze=primary(button("開始辨識") {
            val selected=crop.cropped()
            dialog.dismiss();chooseImageAnalysis(selected)
        })
        dialog=MediaScreen(this,"圖片辨識範圍",form,listOf(cancel,analyze)) {
            editorOpen=false
            status.text="可重新匯入圖片、拍照，或手動新增活動。"
        }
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
        val view=ImageView(this).apply { setImageBitmap(image);adjustViewBounds=true;scaleType=ImageView.ScaleType.FIT_CENTER;setPadding(dp(16),0,dp(16),0) }
        lateinit var dialog:MediaScreen
        dialog=MediaScreen(this,"活動圖片",view,listOf(button("返回草稿") { dialog.dismiss() })) {}
        dialog.show()
    }

    private fun showEditor(draft:JSONObject,taskId:Int?=null,onNext:(()->Unit)?=null) {
        if(editorOpen || busy)return
        editorOpen=true
        val saved:(List<Int>)->Unit={ ids->
            editorOpen=false;refreshTasks()
            if(onNext!=null) { draftSavedIds.addAll(ids);onNext.invoke() }
            else offerReminders(ids,if(taskId==null)"已加入待辦，提醒可另外設定。" else "活動已更新；若時間改變，請重新設定提醒。")
        }
        val close:()->Unit={
            editorOpen=false
            if(onNext!=null && draftSavedIds.isNotEmpty()) {
                offerReminders(draftSavedIds.toList(),"已保留 ${draftSavedIds.size} 個活動。")
                draftSavedIds.clear()
            }
        }
        val skip:()->Unit={ editorOpen=false;onNext?.invoke() }
        if(taskId!=null)planner.editTask(draft,saved,close)
        else { if(onNext!=null)draft.put("_progress","第 $draftIndex 筆，共 ${drafts.size} 筆");planner.review(draft,null,saved,skip,close) }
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
            val prefs=getSharedPreferences("permission_welcome",MODE_PRIVATE)
            if(NotificationWelcome.needsSettings(prefs.getBoolean("notification_runtime_requested",false),shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
                toast("可在通知設定中開啟 SnaPlan 的提醒。")
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
            } else {
                prefs.edit().putBoolean("notification_runtime_requested",true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),201)
            }
        } else {
            toast("請開啟此 App 的通知權限。")
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
        }
        return false
    }

    private fun setReminder(task:JSONObject) {
        if(busy || editorOpen) { toast("請先完成目前的活動確認");return }
        if(task.getInt("completed")==1) { toast("先移回待辦，再設定提醒");return }
        val time=runCatching { LocalTime.parse(fieldValue(task,"start_time")) }.getOrNull()
        if(time!=null) {
            relativeReminder(task,LocalDateTime.of(LocalDate.parse(task.getString("event_date")),time).atZone(ZoneId.systemDefault()))
        } else {
            val choices=mutableListOf("選擇活動當天的提醒基準時間","自訂提醒日期與時間")
            if(!task.isNull("next_reminder"))choices.add("取消目前提醒")
            AlertDialog.Builder(this).setTitle("活動未填開始時間")
                .setItems(choices.toTypedArray()) { _,which -> when(which) {
                    0->TimePickerDialog(this,{ _,h,m ->
                        relativeReminder(task,LocalDateTime.of(LocalDate.parse(task.getString("event_date")),LocalTime.of(h,m)).atZone(ZoneId.systemDefault()),false)
                    },9,0,true).apply { setTitle("選擇當天基準時間（不修改活動）") }.show()
                    1->customReminder(task)
                    else->cancelTaskReminder(task)
                } }.setNegativeButton("取消",null).show()
        }
    }

    private fun cancelTaskReminder(task:JSONObject) {
        try {
            ReminderScheduler.cancel(this,Core.objectCall(this,"cancel_reminders",task.getInt("id")))
            refreshTasks();status.text="已取消這個活動的提醒。"
        } catch(error:Exception) { error("無法取消提醒",error) }
    }

    private fun relativeReminder(task:JSONObject,anchor:ZonedDateTime,knownStart:Boolean=true) {
        val choices=mutableListOf<Pair<String,()->Unit>>()
        ReminderOffsets.presets.forEach { preset ->
            val at=ReminderOffsets.at(anchor,preset.amount,preset.unit)
            if(at>System.currentTimeMillis()) {
                val title=if(!knownStart && preset.amount==0L)"選定的基準時間" else preset.label
                choices.add((title+"（"+shortTime(at)+"）") to { confirmReminder(task,at) })
            }
        }
        choices.add("自訂提前多久（分鐘／小時／天）" to { customLeadReminder(task,anchor) })
        choices.add("自訂提醒日期與時間" to { customReminder(task) })
        if(!task.isNull("next_reminder"))choices.add("取消目前提醒" to { cancelTaskReminder(task) })
        AlertDialog.Builder(this).setTitle(if(knownStart)"活動前多久提醒？" else "在選定基準前多久提醒？")
            .setItems(choices.map { it.first }.toTypedArray()) { _,which -> choices[which].second() }
            .setNegativeButton("取消",null).show()
    }

    private fun reminderCard():LinearLayout=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(18),dp(18),dp(18))
        background=surface(Color.WHITE,border,18)
    }

    private fun customLeadReminder(task:JSONObject,anchor:ZonedDateTime) {
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(12),dp(20),dp(16));isFocusableInTouchMode=true }
        val context=reminderCard()
        context.addView(label(task.getString("title"),18,true))
        context.addView(label("計算基準 · "+formatTime(anchor.toInstant().toEpochMilli()),12).apply { setTextColor(muted);setPadding(0,dp(6),0,0) })
        form.addView(context,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(16) })
        val card=reminderCard()
        card.addView(label("提前多久通知",15,true))
        val numbers=row().apply { gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(14),0,dp(12)) }
        val amount=EditText(this).apply {
            setText("30");textSize=42f;setTextColor(blue);setTypeface(null,android.graphics.Typeface.BOLD)
            gravity=Gravity.CENTER;includeFontPadding=false;setSingleLine(true)
            inputType=InputType.TYPE_CLASS_NUMBER;filters=arrayOf(android.text.InputFilter.LengthFilter(6))
            contentDescription="提醒提前數量";setPadding(dp(4),0,dp(4),0);setBackgroundColor(Color.TRANSPARENT)
        }
        numbers.addView(button("−") { amount.setText(((amount.text.toString().toLongOrNull() ?: 1)-1).coerceAtLeast(1).toString()) }.apply {
            contentDescription="減少提醒數量";background=UiTheme.press(this@MainActivity,cream,radius=14);textSize=24f
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        numbers.addView(amount,LinearLayout.LayoutParams(0,dp(80),1f))
        numbers.addView(button("＋") { amount.setText(((amount.text.toString().toLongOrNull() ?: 0)+1).coerceAtMost(999999).toString()) }.apply {
            contentDescription="增加提醒數量";background=UiTheme.press(this@MainActivity,cream,radius=14)
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        card.addView(numbers)
        val units=row();val unitButtons=mutableListOf<Button>();var selectedUnit="分鐘"
        val previewCard=reminderCard().apply { background=surface(Color.rgb(255,232,222),radius=18) }
        previewCard.addView(label("通知時間",12).apply { setTextColor(muted) })
        val previewTime=label("",19,true).apply { setPadding(0,dp(8),0,dp(6)) }
        val previewDescription=label("",13).apply { setTextColor(muted) }
        previewCard.addView(previewTime);previewCard.addView(previewDescription)
        val validation=label("",13).apply { setTextColor(danger);contentDescription="提醒時間輸入錯誤" }
        form.addView(card,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(16) })
        form.addView(previewCard,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) })
        form.addView(validation)
        lateinit var dialog:MediaScreen
        val next=primary(button("下一步") {})
        fun selectedTime():Long {
            val count=amount.text.toString().toLongOrNull() ?: throw IllegalArgumentException("請輸入有效的整數")
            require(count>0) { "請填入至少 1 的數量" }
            val at=ReminderOffsets.at(anchor,count,selectedUnit)
            require(at>System.currentTimeMillis()) { "這個通知時間已經過了，請減少提前的時間" }
            return at
        }
        fun render() {
            unitButtons.forEach { it.isSelected=it.text.toString()==selectedUnit }
            runCatching { selectedTime() }.fold({ at ->
                previewTime.text=formatTime(at)
                previewDescription.text="比基準時間提前 ${amount.text} $selectedUnit"
                validation.text="";validation.visibility=View.GONE;next.isEnabled=true;next.alpha=1f
            },{ error ->
                previewTime.text="請調整提醒時間";previewDescription.text="選好後，這裡會顯示通知時間"
                validation.text=error.message;validation.visibility=View.VISIBLE;next.isEnabled=false;next.alpha=.5f
            })
        }
        listOf("分鐘","小時","天").forEachIndexed { index,title ->
            val item=button(title) { selectedUnit=title;render() }.apply {
                contentDescription="提醒單位$title";background=UiTheme.choice(this@MainActivity,fill=Color.rgb(255,218,207),normal=cream,stroke=Color.rgb(244,224,210));setTextColor(blue)
            }
            unitButtons.add(item);units.addView(item,LinearLayout.LayoutParams(0,dp(48),1f).apply { if(index<2)marginEnd=dp(8) })
        }
        card.addView(units)
        card.addView(label("點數字輸入，也可以用 ＋／− 調整",12).apply { setTextColor(muted);gravity=Gravity.CENTER;setPadding(0,dp(12),0,0) })
        amount.addTextChangedListener { render() }
        next.setOnClickListener { runCatching { selectedTime() }.onSuccess { at -> dialog.dismiss();confirmReminder(task,at) }.onFailure { render() } }
        val body=ScrollView(this).apply { addView(form);isFillViewport=false }
        dialog=MediaScreen(this,"自訂提醒",body,listOf(button("取消") { dialog.dismiss() },next)) {}
        dialog.show();form.requestFocus();render()
    }

    private fun customReminder(task:JSONObject) {
        var selected=LocalDateTime.now().plusMinutes(5).withSecond(0).withNano(0)
        if(!task.isNull("next_reminder")) {
            val value=task.getLong("next_reminder")
            if(value>System.currentTimeMillis())selected=Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).toLocalDateTime()
        }
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(12),dp(20),dp(16)) }
        form.addView(label(task.getString("title"),20,true).apply { setPadding(dp(2),0,0,dp(16)) })
        val card=reminderCard()
        card.addView(label("提醒日期",13).apply { setTextColor(muted) })
        val dateField=button("") {}.apply { gravity=Gravity.START or Gravity.CENTER_VERTICAL;contentDescription="選擇提醒日期";background=UiTheme.press(this@MainActivity,cream);setPadding(dp(14),0,dp(14),0);textSize=17f }
        card.addView(dateField,LinearLayout.LayoutParams(-1,dp(56)).apply { topMargin=dp(8);bottomMargin=dp(18) })
        card.addView(label("提醒時間",13).apply { setTextColor(muted) })
        val timeField=button("") {}.apply { gravity=Gravity.START or Gravity.CENTER_VERTICAL;contentDescription="選擇提醒時間";background=UiTheme.press(this@MainActivity,cream);setPadding(dp(14),0,dp(14),0);textSize=17f }
        card.addView(timeField,LinearLayout.LayoutParams(-1,dp(56)).apply { topMargin=dp(8) })
        form.addView(card,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(16) })
        val preview=reminderCard().apply { background=surface(Color.rgb(255,232,222),radius=18) }
        preview.addView(label("通知時間",12).apply { setTextColor(muted) })
        val timeLabel=label("",20,true).apply { setPadding(0,dp(8),0,0) };preview.addView(timeLabel)
        form.addView(preview)
        val errorLabel=label("請選擇晚於現在的時間",13).apply { setTextColor(danger);setPadding(dp(2),dp(10),0,0) };form.addView(errorLabel)
        lateinit var dialog:MediaScreen
        val next=primary(button("下一步") {})
        fun render() {
            dateField.text="▦ "+selected.toLocalDate();UiSymbol.decorate(dateField,dateField.text.toString(),blue)
            timeField.text="◷ "+selected.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"));UiSymbol.decorate(timeField,timeField.text.toString(),blue)
            val at=selected.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            timeLabel.text=formatTime(at);val valid=at>System.currentTimeMillis()
            errorLabel.visibility=if(valid)View.GONE else View.VISIBLE;next.isEnabled=valid;next.alpha=if(valid)1f else .5f
        }
        dateField.setOnClickListener {
            DatePickerDialog(this,{ _,y,m,d -> selected=LocalDateTime.of(LocalDate.of(y,m+1,d),selected.toLocalTime());render() },selected.year,selected.monthValue-1,selected.dayOfMonth).show()
        }
        timeField.setOnClickListener {
            TimePickerDialog(this,{ _,h,m -> selected=selected.withHour(h).withMinute(m);render() },selected.hour,selected.minute,true).show()
        }
        next.setOnClickListener {
            val at=selected.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            if(at>System.currentTimeMillis()) { dialog.dismiss();confirmReminder(task,at) } else render()
        }
        dialog=MediaScreen(this,"自訂提醒日期與時間",ScrollView(this).apply { addView(form) },listOf(button("取消") { dialog.dismiss() },next)) {}
        dialog.show();render()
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
                if(!ReminderScheduler.allowed(this))ensureNotifications()
                else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
            } else if(Build.VERSION.SDK_INT>=31) {
                try { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) }
                catch(error:Exception) { error("無法開啟設定",error) }
            }
        }.setNegativeButton("返回",null).show()
    }

    override fun onRequestPermissionsResult(requestCode:Int, permissions:Array<out String>, grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==ExternalCalendarUi.PERMISSION) { externalCalendar.permissionResult();return }
        if(::permissions.isInitialized)updatePermissions()
        if(homeReady && requestCode==201 && grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED) {
            executor.execute { try { ReminderScheduler.restore(applicationContext) } catch (_:Exception) {} }
            toast("通知已開啟")
            resumeReminderFlow()
        }
    }
}
