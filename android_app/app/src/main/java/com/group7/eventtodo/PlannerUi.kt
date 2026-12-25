package com.group7.eventtodo

import android.app.*
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.widget.addTextChangedListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.*
import java.util.UUID

/** Confirmation-first UI, backed entirely by on-device Python. */
class PlannerUi(
    private val activity:Activity,
    private val changed:()->Unit,
    private val remind:(JSONObject)->Unit,
    private val original:()->Unit,
    private val hasOriginal:()->Boolean,
    private val originalBitmap:()->Bitmap?={ null }
) {
    private val ink=Color.rgb(16,43,82)
    private val accent=Color.rgb(255,98,82)
    private val cream=Color.rgb(255,246,232)
    private val muted=Color.rgb(102,111,131)
    private val line=Color.rgb(222,226,235)
    private var assistantSession=UUID.randomUUID().toString()
    private val chatHistory=mutableListOf<Pair<Boolean,String>>()
    private var latestChat:JSONObject?=null
    private var priorityBatchApplied=false
    private fun dp(v:Int)=UiTheme.dp(activity,v)
    private fun box()=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(12)) }
    private fun row()=LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;isBaselineAligned=false }
    private fun bg(color:Int,stroke:Int=color)=GradientDrawable().apply { setColor(color);cornerRadius=dp(14).toFloat();setStroke(dp(1),stroke) }
    private fun text(value:String,size:Int=16,bold:Boolean=false)=TextView(activity).apply {
        text=value;includeFontPadding=false;textSize=size.toFloat();setTextColor(ink);UiSymbol.decorate(this,value,ink);setPadding(dp(2),dp(7),dp(2),dp(7))
        if(bold)setTypeface(null,Typeface.BOLD)
    }
    private fun button(value:String,primary:Boolean=false,action:()->Unit)=UiTheme.button(activity,value,primary,action)
    private fun LinearLayout.add(v:View,height:Int=-2) { addView(v,LinearLayout.LayoutParams(-1,if(height<0)height else dp(height)).apply { bottomMargin=dp(8) }) }
    private fun value(o:JSONObject,key:String)=if(o.isNull(key))"" else o.optString(key,"")
    private fun call(method:String,vararg args:Any)=Core.objectCall(activity,"planner_call",method,*args)
    private fun loadTask(id:Int)=JSONObject(Core.call(activity,"planner_call","get_task",id))
    private fun toast(message:String)=Toast.makeText(activity,message,Toast.LENGTH_LONG).show()
    private fun failure(error:Exception)=AlertDialog.Builder(activity).setTitle("請確認資料").setMessage(error.message?.substringAfter("ValueError: ")?.take(240)).setPositiveButton("返回",null).show()
    private fun sheet(title:String,form:LinearLayout,negative:String="返回",onNegative:(()->Unit)?=null):Dialog {
        val fixed=mutableListOf<Button>()
        if(title.startsWith("修改") || title=="撞期提醒" || title=="活動詳情") {
            while(form.childCount>0 && form.getChildAt(form.childCount-1) is Button) {
                fixed.add(0,form.getChildAt(form.childCount-1) as Button);form.removeViewAt(form.childCount-1)
                if(title.startsWith("修改") || title=="撞期提醒")break
                if(fixed.size==2)break
            }
        }
        return if(title=="撞期提醒")bottomPanel(title,form,fixed,{ onNegative?.invoke() })
            else contentPage(title,"",form,fixed,{ onNegative?.invoke() },"content-page")
    }

    private fun bottomPanel(title:String,form:LinearLayout,actions:List<Button>,back:()->Unit,height:Int=(activity.resources.displayMetrics.heightPixels*.8).toInt()):Dialog {
        val dialog=Dialog(activity,R.style.AppTheme);dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root=LinearLayout(activity).apply {
            orientation=LinearLayout.VERTICAL
            background=GradientDrawable().apply { setColor(cream);cornerRadii=floatArrayOf(dp(24).toFloat(),dp(24).toFloat(),dp(24).toFloat(),dp(24).toFloat(),0f,0f,0f,0f) }
            tag="bottom-panel"
        }
        root.addView(View(activity).apply { background=bg(line) },LinearLayout.LayoutParams(dp(36),dp(4)).apply { gravity=Gravity.CENTER_HORIZONTAL;topMargin=dp(10);bottomMargin=dp(8) })
        val header=row().apply { setPadding(dp(20),0,dp(8),dp(6)) }
        header.addView(text(title,21,true),LinearLayout.LayoutParams(0,-2,1f))
        header.addView(NavigationIcon(activity,"close","關閉$title").apply { background=UiTheme.press(activity,Color.TRANSPARENT);setOnClickListener { dialog.dismiss();back() } },LinearLayout.LayoutParams(dp(48),dp(48)))
        root.addView(header)
        root.addView(ScrollView(activity).apply { addView(form) },LinearLayout.LayoutParams(-1,0,1f))
        if(actions.isNotEmpty())root.addView(row().apply {
            setPadding(dp(20),dp(10),dp(20),dp(12));actions.forEach { addView(it,LinearLayout.LayoutParams(0,dp(52),1f)) }
        })
        dialog.setContentView(root);dialog.setCanceledOnTouchOutside(true)
        dialog.window?.let { w ->
            WindowCompat.setDecorFitsSystemWindows(w,false);w.setBackgroundDrawableResource(android.R.color.transparent)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);w.attributes=w.attributes.apply { dimAmount=.24f };w.setGravity(Gravity.BOTTOM);w.setWindowAnimations(0)
            w.navigationBarColor=cream;WindowCompat.getInsetsController(w,root).isAppearanceLightNavigationBars=true
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v,insets -> val bars=insets.getInsets(WindowInsetsCompat.Type.systemBars());v.setPadding(bars.left,0,bars.right,bars.bottom);insets }
        dialog.show();dialog.window?.setLayout(-1,height);ViewCompat.requestApplyInsets(root)
        dialog.setOnCancelListener { back() };return dialog
    }

    fun menu(title:String,description:String,items:List<Pair<String,()->Unit>>) {
        val form=box();form.add(text(description,13).apply { setTextColor(muted) });var dialog:Dialog?=null
        items.forEach { (caption,action)->form.add(button(caption) { dialog?.dismiss();action() }.apply { gravity=Gravity.START or Gravity.CENTER_VERTICAL;setPadding(dp(16),0,dp(16),0) },52) }
        form.measure(View.MeasureSpec.makeMeasureSpec(activity.resources.displayMetrics.widthPixels,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
        val navigation=ViewCompat.getRootWindowInsets(activity.window.decorView)?.getInsets(WindowInsetsCompat.Type.systemBars())?.bottom ?: dp(48)
        val height=minOf((activity.resources.displayMetrics.heightPixels*.85).toInt(),form.measuredHeight+dp(88)+navigation)
        dialog=bottomPanel(title,form,emptyList(),{},height)
    }

    fun agenda(title:String,tasks:List<JSONObject>,add:()->Unit) {
        val form=box();var dialog:Dialog?=null
        if(tasks.isEmpty())form.add(text("這一天還沒有活動",17,true))
        tasks.sortedBy { value(it,"start_time") }.forEach { task ->
            val time=listOf(value(task,"start_time"),value(task,"end_time")).filter { it.isNotBlank() }.joinToString("–").ifBlank { "時間待確認" }
            form.add(button(task.getString("title")+"\n"+time+" · "+value(task,"location").ifBlank { "地點未提供" }) { dialog?.dismiss();details(task) }.apply { gravity=Gravity.START or Gravity.CENTER_VERTICAL;setPadding(dp(16),dp(12),dp(16),dp(12));background=UiTheme.press(activity,UiTheme.eventColor(task)) })
        }
        val create=button("＋ 新增活動",true) { dialog?.dismiss();add() }
        dialog=contentPage(title,"${tasks.size} 項活動",form,listOf(create),{},"agenda-page")
    }

    /** A full page with its own toolbar and sticky actions, without AlertDialog chrome. */
    private fun contentPage(title:String,progress:String,form:LinearLayout,actions:List<Button>,onBack:()->Unit,tag:String,footerHint:String=""):Dialog {
        val dialog=Dialog(activity,R.style.AppTheme)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(cream);this.tag=tag }
        val header=row().apply { isBaselineAligned=false;setPadding(dp(8),dp(8),dp(20),dp(8)) }
        val back=NavigationIcon(activity,"back",if(tag=="review-page")"返回草稿來源" else "返回$title").apply {
            background=bg(cream);setOnClickListener { dialog.dismiss();onBack() }
        }
        header.addView(back,LinearLayout.LayoutParams(dp(48),dp(48)).apply { marginEnd=dp(8) })
        val titles=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
        titles.addView(text(title,22,true).apply { setPadding(0,0,0,0) })
        if(progress.isNotBlank())titles.addView(text(progress,13).apply { setTextColor(muted);setPadding(0,dp(3),0,0) })
        header.addView(titles,LinearLayout.LayoutParams(0,-2,1f));root.addView(header)
        val scroll=ScrollView(activity).apply { addView(form);isFillViewport=false;overScrollMode=View.OVER_SCROLL_NEVER;contentDescription=if(tag=="review-page")"活動資訊預覽" else title+"內容" }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        if(actions.isNotEmpty()) {
            val footer=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(12),dp(20),dp(10));setBackgroundColor(cream);contentDescription=if(tag=="review-page")"草稿確認操作" else "頁面操作" }
            val strip=row()
            actions.forEachIndexed { i,action -> strip.addView(action,LinearLayout.LayoutParams(0,dp(52),if(actions.size==2 && i==0).44f else if(actions.size==2).56f else 1f).apply { if(i<actions.lastIndex)marginEnd=dp(10) }) }
            footer.addView(strip)
            if(footerHint.isNotBlank())footer.addView(text(footerHint,12).apply { gravity=Gravity.CENTER;setTextColor(muted);setPadding(0,dp(8),0,0) })
            root.addView(footer)
        }
        dialog.setContentView(root);dialog.setCanceledOnTouchOutside(false)
        dialog.window?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window,false);window.setWindowAnimations(0)
            window.statusBarColor=cream;window.navigationBarColor=cream
            WindowCompat.getInsetsController(window,root).apply { isAppearanceLightStatusBars=true;isAppearanceLightNavigationBars=true }
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view,insets ->
            val bars=insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val keyboard=insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left,bars.top,bars.right,maxOf(bars.bottom,keyboard.bottom));insets
        }
        dialog.show();dialog.window?.setLayout(-1,-1);ViewCompat.requestApplyInsets(root)
        return dialog
    }

    private fun reviewPage(title:String,progress:String,form:LinearLayout,confirm:Button,skip:Button,onBack:()->Unit)=
        contentPage(title,progress,form,listOf(skip,confirm),onBack,"review-page","加入後仍可隨時修改")

    private fun previewDate(raw:String):String=runCatching {
        val d=LocalDate.parse(raw)
        "${d.year}年${d.monthValue}月${d.dayOfMonth}日 星期${"一二三四五六日"[d.dayOfWeek.value-1]}"
    }.getOrDefault(raw.ifBlank { "日期待確認" })

    private fun reviewDivider(parent:LinearLayout) {
        parent.addView(View(activity).apply { setBackgroundColor(line) },LinearLayout.LayoutParams(-1,dp(1)))
    }

    private fun reviewInfo(parent:LinearLayout,kind:String,caption:String,detail:String?=null,missing:Boolean=false,editLabel:String?=null,onEdit:(()->Unit)?=null) {
        val item=row().apply { isBaselineAligned=false;minimumHeight=dp(64);setPadding(dp(4),dp(8),0,dp(8)) }
        item.addView(ImageView(activity).apply { setImageDrawable(UiSymbol.of(activity,kind,ink,24));importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },LinearLayout.LayoutParams(dp(26),dp(26)).apply { marginEnd=dp(12) })
        val body=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
        body.addView(text(caption,16,true).apply { setTextColor(if(missing)muted else ink);setPadding(0,dp(2),0,dp(2)) })
        if(!detail.isNullOrBlank())body.addView(text(detail,12).apply { setTextColor(muted);setPadding(0,dp(2),0,dp(2)) })
        item.addView(body,LinearLayout.LayoutParams(0,-2,1f))
        if(onEdit!=null) {
            item.addView(button("✎") { onEdit() }.apply { background=bg(Color.TRANSPARENT);contentDescription=editLabel;tooltipText=editLabel;minWidth=0;minimumWidth=0 },LinearLayout.LayoutParams(dp(44),dp(48)))
            item.setOnClickListener { onEdit() };item.contentDescription=caption+"，"+editLabel
        }
        parent.addView(item,LinearLayout.LayoutParams(-1,-2))
    }

    private fun datePicker(field:EditText) {
        val day=runCatching { LocalDate.parse(field.text.toString()) }.getOrDefault(LocalDate.now())
        DatePickerDialog(activity,{_,y,m,d->field.setText(LocalDate.of(y,m+1,d).toString())},day.year,day.monthValue-1,day.dayOfMonth).show()
    }
    private fun timePicker(field:EditText) {
        val t=runCatching { LocalTime.parse(field.text.toString()) }.getOrDefault(LocalTime.of(14,0))
        TimePickerDialog(activity,{_,h,m->field.setText(String.format(java.util.Locale.ROOT,"%02d:%02d",h,m))},t.hour,t.minute,true).show()
    }
    private fun field(parent:LinearLayout,caption:String,initial:String,picker:String=""):EditText {
        parent.add(text(caption,13,true).apply { setPadding(dp(12),dp(7),dp(12),dp(5));setTextColor(muted) })
        val e=EditText(activity).apply {
            setText(initial);textSize=16f;setTextColor(ink);setPadding(dp(12),dp(8),dp(12),dp(8));background=bg(Color.WHITE,line)
            minHeight=dp(48);contentDescription=caption
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            if(picker.isNotEmpty()) { isFocusable=false;isClickable=true;hint=if(picker=="date")"選擇日期" else "未提供時間" }
        }
        parent.add(e)
        if(picker=="date")e.setOnClickListener { datePicker(e) }
        if(picker=="time")e.setOnClickListener { timePicker(e) }
        return e
    }
    private fun picker(parent:LinearLayout,caption:String,options:List<String>,selected:Int,onChange:(Int)->Unit):Spinner {
        parent.add(text(caption,13,true).apply { setPadding(dp(12),dp(7),dp(12),dp(5));setTextColor(muted) })
        val spin=Spinner(activity).apply { contentDescription=caption;adapter=object:ArrayAdapter<String>(activity,android.R.layout.simple_spinner_dropdown_item,options) {
            override fun getView(position:Int,convertView:View?,parent:ViewGroup):View = (super.getView(position,convertView,parent) as TextView).apply {
                setPadding(0,0,0,0);gravity=Gravity.START or Gravity.CENTER_VERTICAL;includeFontPadding=false;textSize=16f;setTextColor(ink)
            }
            override fun getDropDownView(position:Int,convertView:View?,parent:ViewGroup):View = (super.getDropDownView(position,convertView,parent) as TextView).apply {
                setPadding(dp(16),dp(10),dp(16),dp(10));gravity=Gravity.START or Gravity.CENTER_VERTICAL;includeFontPadding=false;textSize=16f;setTextColor(ink);minHeight=dp(48)
            }
        };setSelection(selected.coerceIn(options.indices)) }
        spin.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(p:AdapterView<*>?) {}
            override fun onItemSelected(p:AdapterView<*>?,v:View?,position:Int,id:Long) { onChange(position) }
        }
        spin.gravity=Gravity.START or Gravity.CENTER_VERTICAL;spin.background=null;spin.setPadding(dp(12),0,dp(36),0)
        val frame=FrameLayout(activity).apply { background=bg(Color.WHITE,line) }
        frame.addView(spin,FrameLayout.LayoutParams(-1,-1))
        frame.addView(ImageView(activity).apply { setImageDrawable(UiSymbol.of(activity,"down",ink,18));importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },FrameLayout.LayoutParams(dp(18),dp(18),Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd=dp(12) })
        parent.add(frame,48);return spin
    }
    private fun normalize(seed:JSONObject):JSONObject {
        val d=JSONObject(seed.toString())
        if(value(d,"date").isBlank())d.put("date",value(d,"event_date"))
        val rule=d.optJSONObject("recurrence")
        if(!d.has("activity_type"))d.put("activity_type",if(rule!=null || value(d,"weekdays").isNotBlank())"repeat" else "single")
        if(rule!=null) {
            d.put("frequency",rule.optString("frequency","weekly")).put("weekdays",rule.optJSONArray("weekdays") ?: JSONArray())
                .put("ending",rule.optString("ending","until")).put("repeat_until",value(rule,"until")).put("repeat_count",rule.optInt("count",4))
        }
        if(!d.has("category") || value(d,"category").isBlank())d.put("category",activity.getPreferences(Context.MODE_PRIVATE).getString("last_category","個人活動"))
        if(!d.has("frequency"))d.put("frequency","weekly")
        if(!d.has("ending"))d.put("ending","until")
        if(value(d,"repeat_until").isBlank())d.put("repeat_until",value(d,"end_date"))
        return d
    }
    private fun weekdays(d:JSONObject):Set<Int> {
        val a=d.optJSONArray("weekdays")
        return if(a!=null)(0 until a.length()).map { a.getInt(it) }.toSet() else value(d,"weekdays").split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
    }
    private fun summary(d:JSONObject):String {
        if(d.optString("activity_type")=="single")return "單次活動"
        val f=d.optString("frequency","weekly")
        val days=weekdays(d).sorted().joinToString("、") { "一二三四五六日"[it-1].toString() }
        val frequency=when(f) { "daily"->"每天";"monthly"->"每月（月底自動調整）";else->"每週$days" }
        val ending=when(d.optString("ending")) { "count"->"共${d.optInt("repeat_count",4)}次";"never"->"持續重複";else->"至${value(d,"repeat_until").ifEmpty { "待設定" }}" }
        return "$frequency · $ending"
    }

    fun review(seed:JSONObject,taskId:Int?=null,onSaved:(List<Int>)->Unit={},onSkip:()->Unit={},onCancel:()->Unit={}) {
        val draft=normalize(seed)
        fun open() {
            val form=box().apply { setPadding(dp(20),dp(8),dp(20),dp(8)) }
            var dialog:Dialog?=null
            fun modify(focus:String?=null) { dialog?.dismiss();edit(draft,taskId,focus) { open() } }
            val showOriginal=hasOriginal() && !draft.optBoolean("_hide_original")
            val source=row().apply { isBaselineAligned=false;setPadding(dp(4),dp(4),dp(4),dp(14)) }
            val bitmap=if(showOriginal)originalBitmap() else null
            if(bitmap!=null)source.addView(ImageView(activity).apply {
                setImageBitmap(bitmap);scaleType=ImageView.ScaleType.CENTER_CROP;background=bg(Color.WHITE);clipToOutline=true
                foreground=GradientDrawable().apply { setColor(Color.TRANSPARENT);cornerRadius=dp(14).toFloat();setStroke(dp(3),Color.WHITE) }
                contentDescription="辨識來源縮圖，點選查看原圖";setOnClickListener { original() }
            },LinearLayout.LayoutParams(dp(100),dp(112)).apply { marginEnd=dp(16) })
            val sourceInfo=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
            val completion=row().apply { isBaselineAligned=false;setPadding(0,0,0,dp(8)) }
            completion.addView(ImageView(activity).apply {
                setImageDrawable(UiSymbol.of(activity,"check",Color.WHITE,20));setPadding(dp(4),dp(4),dp(4),dp(4))
                background=GradientDrawable().apply { shape=GradientDrawable.OVAL;setColor(accent) };importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },LinearLayout.LayoutParams(dp(28),dp(28)).apply { marginEnd=dp(8) })
            completion.addView(text(if(showOriginal)"辨識完成" else "草稿已整理",17,true))
            sourceInfo.addView(completion)
            if(showOriginal)sourceInfo.addView(button("▧ 查看原圖") { original() },LinearLayout.LayoutParams(-2,dp(44)))
            else sourceInfo.addView(text("確認後才會加入行事曆",12).apply { setTextColor(muted) })
            source.addView(sourceInfo,LinearLayout.LayoutParams(0,-2,1f));form.add(source)
            val card=box().apply { background=bg(Color.WHITE,Color.WHITE);setPadding(dp(16),dp(14),dp(16),dp(12)) }
            val titleRow=row().apply { isBaselineAligned=false }
            titleRow.addView(text(value(draft,"title").ifEmpty { "活動名稱待確認" },21,true),LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(10) })
            titleRow.addView(button("✎ 編輯") { modify("活動名稱") }.apply { background=bg(Color.WHITE,accent);contentDescription="編輯活動資訊" },LinearLayout.LayoutParams(dp(84),dp(44)))
            card.add(titleRow)
            val typeRow=row().apply { isBaselineAligned=false }
            listOf("single" to "單次活動","repeat" to "重複活動").forEachIndexed { i,(key,caption)->
                typeRow.addView(button(caption,draft.optString("activity_type")==key) {
                    if(key=="repeat" && draft.optString("activity_type")=="single")draft.put("_single_end_date",value(draft,"end_date"))
                    if(key=="single")draft.put("end_date",value(draft,"_single_end_date"))
                    draft.put("activity_type",key);modify(if(key=="repeat")"重複頻率" else "活動日期")
                }.apply { contentDescription="切換為"+caption },LinearLayout.LayoutParams(0,dp(44),1f).apply { if(i==0)marginEnd=dp(6) })
            };card.add(typeRow)
            if(draft.optString("activity_type")=="repeat") {
                reviewInfo(card,"repeat",summary(draft),"點選鉛筆調整重複規則",editLabel="修改重複規則",onEdit={ modify("重複頻率") })
            }
            card.add(button("▦ 加入行事曆：${draft.optString("category")}") {
                val cats=listOf("個人活動","課業","工作","自訂分類")
                AlertDialog.Builder(activity).setTitle("加入哪種行事曆？").setItems(cats.toTypedArray()) { _,which->
                    if(which==3) {
                        val input=EditText(activity).apply { hint="分類名稱";contentDescription="自訂分類名稱" }
                        val custom=AlertDialog.Builder(activity).setTitle("自訂分類").setView(input).setPositiveButton("套用",null).setNegativeButton("取消",null).create()
                        custom.setOnShowListener { custom.getButton(-1).setOnClickListener {
                            if(input.text.isBlank()) { input.error="請填分類名稱";return@setOnClickListener }
                            draft.put("category",input.text.toString().take(80));custom.dismiss();dialog?.dismiss();open()
                        } };custom.show()
                    } else { draft.put("category",cats[which]);dialog?.dismiss();open() }
                }.show()
            }.apply { gravity=Gravity.CENTER_VERTICAL or Gravity.START;setPadding(dp(12),dp(8),dp(12),dp(8));background=bg(Color.rgb(255,240,230));setCompoundDrawables(UiSymbol.of(activity,"calendar",ink,20),null,UiSymbol.of(activity,"down",ink,18),null) })
            reviewDivider(card)
            val end=value(draft,"end_date").takeIf { draft.optString("activity_type")=="single" && it.isNotBlank() && it!=value(draft,"date") }
            reviewInfo(card,"calendar",previewDate(value(draft,"date")),end?.let { "至 "+previewDate(it) },value(draft,"date").isBlank(),"修改活動日期") { modify("活動日期") }
            reviewDivider(card)
            val time=listOf(value(draft,"start_time"),value(draft,"end_time")).filter { it.isNotBlank() }.joinToString("–")
            reviewInfo(card,"clock",time.ifEmpty { "未提供時間" },missing=time.isBlank(),editLabel="修改活動時間") { modify("開始時間") }
            reviewDivider(card)
            reviewInfo(card,"pin",value(draft,"location").ifEmpty { "未提供地點" },missing=value(draft,"location").isBlank(),editLabel="修改活動地點") { modify("地點") }
            reviewDivider(card)
            reviewInfo(card,"bell",if(taskId==null)"尚未設定提醒" else "提醒設定",if(taskId==null)"確認加入後可另外設定" else "儲存變更後請重新核對提醒",missing=true)
            form.add(card)
            val notes=draft.optJSONArray("notes")
            if(draft.optBoolean("year_inferred"))form.add(text("ⓘ 年份由系統推定，請核對原圖。",14,true).apply {
                val brown=Color.rgb(145,80,25);setTextColor(brown);compoundDrawables.filterNotNull().forEach { it.setTint(brown) }
                setPadding(dp(12),dp(12),dp(12),dp(12));background=bg(Color.rgb(255,232,195))
            })
            if(notes!=null && notes.length()>0)form.add(text((0 until notes.length()).map { notes.optString(it) }.distinct().joinToString("\n"),12).apply { setTextColor(muted) })
            if(taskId!=null && value(seed,"series_id").isNotBlank())form.add(text("修改範圍："+if(draft.optString("scope")=="future")"這次及後續" else "只改這次",13,true))
            form.add(text("資訊正確可直接加入，需要調整再點編輯。",13).apply { setTextColor(muted) })
            val confirm=button(if(taskId==null)"✓ 確認加入" else "✓ 確認儲存",true) {
                try {
                    draft.put("confirmed",true)
                    val check=call("preview_event",draft.toString(),taskId ?: 0)
                    fun save() {
                        try {
                            val result=call("save_event",draft.toString(),taskId ?: 0)
                            ReminderScheduler.cancel(activity,result)
                            val a=result.getJSONArray("task_ids");val ids=(0 until a.length()).map { a.getInt(it) }
                            activity.getPreferences(Context.MODE_PRIVATE).edit().putString("last_category",draft.optString("category")).apply()
                            dialog?.dismiss();changed();resolveSaved(ids) { onSaved(ids) }
                        } catch(e:Exception) { failure(e) }
                    }
                    if(check.optInt("uncertain_count")>0)AlertDialog.Builder(activity).setTitle("時間資訊尚未完整")
                        .setMessage("同一天有其他活動缺少完整時間，無法確認是否撞期。仍要儲存嗎？")
                        .setPositiveButton("仍要儲存") { _,_->save() }.setNegativeButton("返回修改",null).show()
                    else save()
                } catch(e:Exception) { failure(e) }
            }
            val skip=button(if(taskId==null)"略過這筆" else "取消修改") { dialog?.dismiss();onSkip() }.apply { background=bg(Color.WHITE,ink) }
            dialog=reviewPage(if(taskId==null)"確認活動資訊" else "確認活動變更",value(draft,"_progress"),form,confirm,skip,onCancel)
            dialog?.setOnCancelListener { onCancel() }
        }
        open()
    }

    private fun edit(draft:JSONObject,taskId:Int?,focusField:String?=null,done:()->Unit) {
        val form=box().apply { setPadding(dp(20),dp(8),dp(20),dp(8)) };val local=JSONObject(draft.toString())
        val info=box().apply { background=bg(Color.WHITE,Color.WHITE) }
        val title=field(info,"活動名稱",value(local,"title"))
        val day=field(info,"活動日期",value(local,"date"),"date")
        val times=row();val left=box().apply { setPadding(0,0,dp(4),0) };val right=box().apply { setPadding(dp(4),0,0,0) }
        val from=field(left,"開始時間",value(local,"start_time"),"time")
        val to=field(right,"結束時間",value(local,"end_time"),"time")
        times.addView(left,LinearLayout.LayoutParams(0,-2,1f));times.addView(right,LinearLayout.LayoutParams(0,-2,1f));info.add(times)
        info.add(button("清除時間（未提供）") { from.setText("");to.setText("") }.apply { textSize=12f;gravity=Gravity.START or Gravity.CENTER_VERTICAL;background=UiTheme.press(activity,Color.TRANSPARENT) })
        val location=field(info,"地點",value(local,"location"));form.add(info)
        val repeat=local.optString("activity_type")=="repeat"
        var until:EditText?=null;var count:EditText?=null;var finish:EditText?=null
        val checks=mutableListOf<CheckBox>()
        val rules=box().apply { background=bg(Color.WHITE,Color.WHITE) };form.add(rules)
        if(repeat) {
            rules.add(text("↻ 修改重複規則",18,true))
            val frequencies=listOf("daily","weekly","monthly")
            val weekGroup=box().apply { setPadding(0,0,0,0) };var selectedFrequency=local.optString("frequency","weekly")
            picker(rules,"重複頻率",listOf("每天","每週","每月"),frequencies.indexOf(selectedFrequency)) { pos->selectedFrequency=frequencies[pos];local.put("frequency",selectedFrequency);weekGroup.visibility=if(pos==1)View.VISIBLE else View.GONE }
            weekGroup.add(text("重複星期（可複選）",13,true).apply { setPadding(dp(12),dp(7),dp(12),dp(5));setTextColor(muted) })
            val week=row();val selected=weekdays(local)
            "一二三四五六日".forEachIndexed { i,ch->
                val c=CheckBox(activity).apply { text=ch.toString();textSize=13f;gravity=Gravity.CENTER;buttonDrawable=null;buttonTintList=null;backgroundTintList=null;stateListAnimator=null;minWidth=0;minimumWidth=0;setPadding(0,0,0,0);contentDescription="星期$ch";isChecked=selected.contains(i+1)
                    background=UiTheme.choice(activity,android.R.attr.state_checked)
                    setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(Color.WHITE,ink))) }
                checks.add(c);week.addView(c,LinearLayout.LayoutParams(0,dp(48),1f).apply { if(i<6)marginEnd=dp(4) })
            };weekGroup.add(week);rules.add(weekGroup)
            val endings=listOf("until","count","never")
            val endingGroup=box().apply { setPadding(0,0,0,0) };val untilGroup=box().apply { setPadding(0,0,0,0) };val countGroup=box().apply { setPadding(0,0,0,0) };var ending=local.optString("ending","until")
            picker(rules,"結束條件",listOf("指定日期","重複次數","不設定結束日期"),endings.indexOf(ending)) { pos->
                ending=endings[pos];local.put("ending",ending)
                untilGroup.visibility=if(pos==0)View.VISIBLE else View.GONE
                countGroup.visibility=if(pos==1)View.VISIBLE else View.GONE
            }
            until=field(untilGroup,"重複至日期",value(local,"repeat_until").ifEmpty { runCatching { LocalDate.parse(day.text.toString()).plusWeeks(4).toString() }.getOrDefault(LocalDate.now().plusWeeks(4).toString()) },"date")
            count=field(countGroup,"重複次數（1至366）",local.optInt("repeat_count",4).toString()).apply { inputType=InputType.TYPE_CLASS_NUMBER }
            untilGroup.visibility=if(ending=="until")View.VISIBLE else View.GONE;countGroup.visibility=if(ending=="count")View.VISIBLE else View.GONE
            endingGroup.add(untilGroup);endingGroup.add(countGroup)
            endingGroup.add(text("持續重複會滾動產生未來一年；每月遇月底會取當月最後一天。",12).apply { setTextColor(muted) });rules.add(endingGroup)
        } else {
            rules.add(text("單次活動",18,true))
            finish=field(rules,"結束日期（單日留白）",value(local,"end_date"),"date")
            rules.add(button("改為單日（清除結束日期）") { finish?.setText("") })
            rules.add(text("跨日活動會依日期展開成每天一筆，時間套用到每天。",12).apply { setTextColor(muted) })
        }
        if(taskId!=null && value(local,"series_id").isNotBlank())form.add(text("如要改為重複活動或調整整組，請在編輯入口選「這次及後續」。",12))
        val error=text("",13).apply { setTextColor(Color.rgb(167,55,61));visibility=View.GONE };form.add(error)
        var dialog:Dialog?=null
        form.add(button("完成修改",true) {
            try {
                local.put("title",title.text.toString().trim()).put("date",day.text.toString())
                    .put("start_time",from.text.toString()).put("end_time",to.text.toString()).put("location",location.text.toString().trim())
                if(repeat) {
                    local.put("weekdays",JSONArray(checks.mapIndexedNotNull { i,c->if(c.isChecked)i+1 else null }))
                        .put("repeat_until",until?.text.toString()).put("repeat_count",count?.text.toString().toIntOrNull() ?: 0).put("end_date","")
                } else local.put("end_date",finish?.text.toString())
                call("preview_event",local.toString(),taskId ?: 0)
                val keys=local.keys();while(keys.hasNext()) { val key=keys.next();draft.put(key,local.get(key)) }
                dialog?.dismiss();done()
            } catch(e:Exception) { error.text=e.message?.substringAfter("ValueError: ")?.take(240);error.visibility=View.VISIBLE }
        })
        dialog=sheet(if(repeat)"修改重複活動" else "修改單次活動",form,negative="返回預覽",onNegative=done)
        dialog?.setOnCancelListener { done() }
        if(focusField!=null)form.post {
            fun find(view:View):View? {
                if(view.contentDescription?.toString()==focusField)return view
                if(view is ViewGroup)for(i in 0 until view.childCount)find(view.getChildAt(i))?.let { return it }
                return null
            }
            find(form)?.let { target -> target.requestRectangleOnScreen(android.graphics.Rect(0,0,target.width,target.height),true) }
        }
    }

    fun editTask(task:JSONObject,onSaved:(List<Int>)->Unit={},onClose:()->Unit={}) {
        fun start(scope:String) {
            val seed=JSONObject(task.toString()).put("scope",scope).put("_hide_original",true)
            if(scope=="one")seed.put("activity_type","single").put("end_date","").put("weekdays","")
            review(seed,task.getInt("id"),onSaved,onClose,onClose)
        }
        if(value(task,"series_id").isNotBlank())AlertDialog.Builder(activity).setTitle("修改哪些活動？")
            .setItems(arrayOf("只改這一次","修改這次及後續")) { _,which->start(if(which==0)"one" else "future") }
            .setNegativeButton("取消") { _,_->onClose() }.setOnCancelListener { onClose() }.show()
        else start("one")
    }

    private fun resolveSaved(ids:List<Int>,done:()->Unit) {
        priorityBatchApplied=false
        val queue=ids.filter { runCatching { loadTask(it).optJSONArray("conflicts")?.length() ?: 0 }.getOrDefault(0)>0 }.toMutableList()
        fun next() {
            if(priorityBatchApplied || queue.isEmpty()) { done();return }
            val id=queue.removeAt(0)
            choosePriority(loadTask(id)) { next() }
        };next()
    }
    fun choosePriority(selected:JSONObject,done:()->Unit={}) {
        val conflicts=selected.optJSONArray("conflicts") ?: JSONArray()
        if(conflicts.length()==0) { done();return }
        val all=Core.arrayCall(activity,"list_tasks")
        val candidates=linkedMapOf<Int,JSONObject>();candidates[selected.getInt("id")]=selected
        for(i in 0 until conflicts.length()) {
            val id=conflicts.getJSONObject(i).getInt("id")
            (0 until all.length()).map { all.getJSONObject(it) }.find { it.getInt("id")==id }?.let { candidates[id]=it }
        }
        val form=box();form.add(text("這些活動時間重疊",20,true));form.add(text("選擇優先行程。月曆只收起與它實際重疊的活動，所有資料與提醒仍保留。",14))
        val radio=RadioGroup(activity);var choice=candidates.values.firstOrNull { it.optBoolean("is_priority") }?.getInt("id") ?: 0
        candidates.forEach { (id,t)->
            val r=RadioButton(activity).apply { this.id=View.generateViewId();tag=id;text="${if(t.optBoolean("is_priority"))"★ " else ""}${t.getString("title")}\n${t.getString("event_date")}  ${value(t,"start_time")}–${value(t,"end_time")}";textSize=15f;minHeight=dp(84);setTextColor(ink);buttonTintList=android.content.res.ColorStateList.valueOf(accent);setPadding(dp(12),dp(12),dp(10),dp(12));background=UiTheme.choice(activity,android.R.attr.state_checked,Color.rgb(255,229,220));contentDescription="優先選擇：${t.getString("title")}" }
            radio.addView(r,RadioGroup.LayoutParams(-1,-2).apply { bottomMargin=dp(8) });if(id==choice)radio.check(r.id)
        }
        val applyFuture=CheckBox(activity).apply { text="套用到這次及後續的同組重複活動";textSize=13f;setTextColor(ink);minHeight=dp(48);isEnabled=choice>0 && candidates[choice]?.isNull("series_id")==false }
        val defer=RadioButton(activity).apply { id=View.generateViewId();tag=0;text="暫不決定（顯示全部）";minHeight=dp(52);setTextColor(ink) };radio.addView(defer)
        if(choice==0)radio.check(defer.id)
        radio.setOnCheckedChangeListener { group,id->choice=(group.findViewById<RadioButton>(id)?.tag as? Int) ?: 0;applyFuture.isEnabled=choice>0 && candidates[choice]?.isNull("series_id")==false;if(!applyFuture.isEnabled)applyFuture.isChecked=false }
        form.add(radio);if(candidates.values.any { !it.isNull("series_id") })form.add(applyFuture);var dialog:Dialog?=null
        form.add(button("確認優先行程",true) {
            try { if(choice==0)call("clear_priority",selected.getInt("id")) else { call("set_priority",choice,if(applyFuture.isChecked)"future" else "one");if(applyFuture.isChecked)priorityBatchApplied=true }
                dialog?.dismiss();changed();done()
            } catch(e:Exception) { failure(e) }
        })
        dialog=sheet("撞期提醒",form,negative="稍後選擇",onNegative=done);dialog?.setOnCancelListener { done() }
    }

    fun details(seed:JSONObject) {
        val task=runCatching { loadTask(seed.getInt("id")) }.getOrElse { toast("活動已不存在");return }
        val form=box().apply { setPadding(dp(20),dp(8),dp(20),dp(8)) };val id=task.getInt("id");var dialog:Dialog?=null
        val card=box().apply { background=bg(Color.WHITE,Color.WHITE) }
        card.add(text((if(task.optBoolean("is_priority"))"★ " else "")+task.getString("title"),22,true))
        card.add(text("▦ 加入行事曆：${task.optString("category","個人活動")}",14,true))
        reviewDivider(card);reviewInfo(card,"calendar",previewDate(task.getString("event_date")))
        reviewDivider(card);reviewInfo(card,"clock",listOf(value(task,"start_time"),value(task,"end_time")).filter { it.isNotBlank() }.joinToString("–").ifEmpty { "未提供時間" })
        reviewDivider(card);reviewInfo(card,"pin",value(task,"location").ifEmpty { "地點未提供" })
        if(task.optJSONObject("recurrence")!=null) { reviewDivider(card);reviewInfo(card,"repeat",summary(normalize(task))) }
        form.add(card)
        val conflicts=task.optJSONArray("conflicts") ?: JSONArray()
        if(conflicts.length()>0) {
            val panel=box().apply { background=bg(Color.rgb(255,232,225)) }
            panel.add(text("⚠ 同時段還有 ${conflicts.length()} 項活動",17,true))
            for(i in 0 until conflicts.length()) {
                val t=conflicts.getJSONObject(i)
                panel.add(button("${t.getString("title")}  ${t.optString("start_time")}–${t.optString("end_time")}\n重疊 ${t.optInt("overlap_minutes")} 分鐘 · 查看／修改") { dialog?.dismiss();details(loadTask(t.getInt("id"))) })
            }
            panel.add(button("★ 選擇／更改優先") { dialog?.dismiss();choosePriority(task) { details(task) } });form.add(panel)
        }
        if(task.optInt("uncertain_count")>0)form.add(text("ⓘ 同日另有時間未完整的活動，請自行核對。",13))
        form.add(button("♧ 設定提醒") { dialog?.dismiss();remind(task) })
        form.add(button("刪除活動") { dialog?.dismiss();delete(task) }.apply { setTextColor(Color.rgb(176,61,64));compoundDrawables.filterNotNull().forEach { it.setTint(Color.rgb(176,61,64)) } })
        form.add(button("✎ 編輯活動") { dialog?.dismiss();editTask(task) })
        form.add(button("✓ "+if(task.optInt("completed")==1)"移回待辦" else "標記完成",true) {
            try { val r=Core.objectCall(activity,"set_completed",id,if(task.optInt("completed")==1)0 else 1);ReminderScheduler.cancel(activity,r);changed();dialog?.dismiss();toast("已更新完成狀態") } catch(e:Exception) { failure(e) }
        })
        dialog=sheet("活動詳情",form)
    }

    fun delete(task:JSONObject) {
        fun confirm(scope:String) {
            AlertDialog.Builder(activity).setTitle("確認刪除？")
                .setMessage("${task.getString("title")}\n${task.getString("event_date")} ${value(task,"start_time")}\n"+(if(scope=="future")"刪除這次及後續；" else "只刪這一次；")+"原提醒會取消。10分鐘內可復原活動。")
                .setNegativeButton("保留",null).setPositiveButton("確認刪除") { _,_->
                    try { val r=call("delete_event",task.getInt("id"),scope);ReminderScheduler.cancel(activity,r);changed();offerUndo(r) } catch(e:Exception) { failure(e) }
                }.show()
        }
        if(value(task,"series_id").isNotBlank())AlertDialog.Builder(activity).setTitle("刪除範圍")
            .setItems(arrayOf("只刪這一次","刪除這次及後續")) { _,which->confirm(if(which==0)"one" else "future") }.setNegativeButton("取消",null).show()
        else confirm("one")
    }
    private fun offerUndo(result:JSONObject) {
        AlertDialog.Builder(activity).setTitle("活動已刪除").setMessage("可復原活動資料；原有提醒需重新設定。")
            .setPositiveButton("復原") { _,_->try { call("undo_delete",result.getString("undo_token"));changed();toast("活動已復原，請重新設定提醒。") } catch(e:Exception) { failure(e) } }
            .setNegativeButton("完成",null).show()
    }

    fun assistantView():View {
        val page=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(cream) }
        val transcript=box()
        val history=ScrollView(activity).apply { isFillViewport=true;addView(transcript) }
        var sendCommand:(String)->Unit={}
        var redraw:()->Unit={}
        val header=row().apply { setPadding(dp(8),0,dp(8),dp(6)) }
        header.addView(text("行程助手",19,true),LinearLayout.LayoutParams(0,-2,1f))
        header.addView(button("＋ 新對話") {
            AlertDialog.Builder(activity).setTitle("開始新對話？").setMessage("清除本頁對話，已儲存的活動仍會保留。")
                .setNegativeButton("保留",null).setPositiveButton("新對話") { _,_->
                    call("assistant","取消",assistantSession,LocalDate.now().toString())
                    assistantSession=UUID.randomUUID().toString();chatHistory.clear();latestChat=null;redraw()
                }.show()
        },LinearLayout.LayoutParams(dp(112),dp(44)))
        page.addView(header)
        page.addView(history,LinearLayout.LayoutParams(-1,0,1f))
        fun render(response:JSONObject?=latestChat) {
            transcript.removeAllViews()
            if(chatHistory.isEmpty()) {
                transcript.add(text("想查詢或安排什麼？",23,true).apply { gravity=Gravity.CENTER;setPadding(0,dp(45),0,dp(14)) })
                transcript.add(text("問行程、建立草稿，或找出撞期活動。",14).apply { gravity=Gravity.CENTER;setTextColor(muted) })
                listOf("明天有什麼行程","下週有哪些待辦","查看撞期").forEach { prompt->transcript.add(button(prompt) { sendCommand(prompt) }) }
            }
            chatHistory.takeLast(40).forEach { (user,message)->
                val wrapper=LinearLayout(activity).apply { gravity=if(user)Gravity.END else Gravity.START;setPadding(0,dp(4),0,dp(6)) }
                val bubble=text(message,16).apply {
                    maxWidth=(activity.resources.displayMetrics.widthPixels*.78).toInt()
                    setPadding(dp(14),dp(10),dp(14),dp(10))
                    background=bg(if(user)Color.rgb(255,231,223) else Color.WHITE,if(user)Color.rgb(255,231,223) else line)
                    contentDescription=(if(user)"你的訊息：" else "助手回覆：")+message
                }
                wrapper.addView(bubble);transcript.add(wrapper)
            }
            if(response==null) { history.post { history.fullScroll(View.FOCUS_DOWN) };return }
            val tasks=response.optJSONArray("tasks") ?: JSONArray()
            val kind=response.optString("kind")
            for(i in 0 until tasks.length()) {
                val t=tasks.getJSONObject(i)
                transcript.add(button((if(t.optBoolean("is_priority"))"★ " else "")+t.getString("title")+"\n"+t.getString("event_date")+" "+value(t,"start_time")+"–"+value(t,"end_time")+(if(!t.isNull("hidden_by"))" · 月曆已收起" else "")) {
                    if(kind=="choose_delete") {
                        fun select(scope:String) {
                            try { val r=call("assistant_select_delete",assistantSession,t.getInt("id"),scope);latestChat=r;chatHistory.add(false to r.getString("message"));render(r) } catch(e:Exception) { failure(e) }
                        }
                        if(value(t,"series_id").isNotBlank())AlertDialog.Builder(activity).setTitle("刪除範圍").setItems(arrayOf("只刪這一次","這次及後續")) { _,which->select(if(which==0)"one" else "future") }.show() else select("one")
                    } else details(t)
                })
            }
            if(kind=="draft") {
                val d=response.getJSONObject("draft").put("_hide_original",true)
                transcript.add(text("草稿：${value(d,"title").ifEmpty { "名稱待補" }}\n${value(d,"date").ifEmpty { "日期待補" }} ${value(d,"start_time")}–${value(d,"end_time")}\n${value(d,"location").ifEmpty { "地點未提供" }}\n尚未儲存",15,true))
                transcript.add(button("編輯草稿／確認加入",true) {
                    review(d,onSaved={ ids->
                        call("assistant","取消",assistantSession,LocalDate.now().toString());chatHistory.add(false to "已確認加入 ${ids.size} 項活動。");latestChat=null;render(null)
                    })
                })
            }
            if(kind=="delete")transcript.add(button("確認刪除",true) {
                try { val r=call("assistant","確認刪除",assistantSession,LocalDate.now().toString());ReminderScheduler.cancel(activity,r);changed();chatHistory.add(false to r.getString("message"));latestChat=r;render(r) } catch(e:Exception) { failure(e) }
            })
            if(kind in listOf("clarify","draft","delete","choose_delete"))transcript.add(button("取消這次操作") { sendCommand("取消") })
            if(kind=="deleted" && response.has("undo_token"))transcript.add(button("復原刪除") {
                try { call("undo_delete",response.getString("undo_token"));changed();latestChat=null;chatHistory.add(false to "活動已復原；提醒需重新設定。");render(null) } catch(e:Exception) { failure(e) }
            })
            history.post { history.fullScroll(View.FOCUS_DOWN) }
        }
        val composer=row().apply { setPadding(dp(8),dp(7),dp(8),dp(4)) }
        val input=EditText(activity).apply {
            hint="詢問或安排活動…";contentDescription="行程助手輸入";textSize=16f;minHeight=dp(52);setTextColor(ink)
            maxLines=4;setPadding(dp(14),dp(10),dp(14),dp(10));background=bg(Color.WHITE,line)
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        fun send(message:String) {
            if(message.isBlank())return
            try {
                (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken,0)
                val r=call("assistant",message,assistantSession,LocalDate.now().toString())
                assistantSession=r.getString("session_id");chatHistory.add(true to message);chatHistory.add(false to r.getString("message"));latestChat=r;input.text.clear();render(r)
            } catch(e:Exception) { failure(e) }
        }
        sendCommand={ send(it) }
        redraw={ render(latestChat) }
        composer.addView(input,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(8) })
        val send=button("↑",true) { send(input.text.toString()) }.apply { contentDescription="送出";textSize=24f;isEnabled=false;alpha=.45f }
        input.addTextChangedListener { send.isEnabled=!it.isNullOrBlank();send.alpha=if(send.isEnabled)1f else .45f }
        composer.addView(send,LinearLayout.LayoutParams(dp(52),dp(52)))
        page.addView(composer)
        page.addView(text("離線處理 · 活動變更前會先請你確認",11).apply { gravity=Gravity.CENTER;setTextColor(muted);setPadding(0,0,0,dp(6)) })
        render();return page
    }
}
