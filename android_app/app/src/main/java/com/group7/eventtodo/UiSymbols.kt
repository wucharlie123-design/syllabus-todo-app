package com.group7.eventtodo

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.widget.Button
import android.widget.TextView
import android.annotation.SuppressLint
import kotlin.math.*

/** Resolution-independent rounded outline icons, in one consistent 24-unit grid. */
class UiSymbol(private val kind:String,private var ink:Int,private val pixels:Int):Drawable() {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE;strokeWidth=1.9f;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND }
    private val commands by lazy {
        catalog.getOrPut(kind) { org.json.JSONArray(com.chaquo.python.Python.getInstance().getModule("ui_symbols").callAttr("commands",kind).toString()) }
    }
    override fun draw(canvas:Canvas) {
        val save=canvas.save();canvas.translate(bounds.left.toFloat(),bounds.top.toFloat());canvas.scale(bounds.width()/24f,bounds.height()/24f);paint.color=ink
        for(i in 0 until commands.length()) {
            val op=commands.getJSONArray(i)
            fun f(index:Int)=op.getDouble(index).toFloat()
            when(op.getString(0)) {
                "round_rect"->canvas.drawRoundRect(f(1),f(2),f(3),f(4),f(5),f(6),paint)
                "circle"->canvas.drawCircle(f(1),f(2),f(3),paint)
                "arc"->canvas.drawArc(f(1),f(2),f(3),f(4),f(5),f(6),false,paint)
                "path"->{
                    val path=Path();val points=op.getJSONArray(1)
                    for(j in 0 until points.length()) {
                        val point=points.getJSONArray(j)
                        fun n(index:Int)=point.getDouble(index).toFloat()
                        when(point.getString(0)) {
                            "M"->path.moveTo(n(1),n(2));"L"->path.lineTo(n(1),n(2))
                            "Q"->path.quadTo(n(1),n(2),n(3),n(4))
                            "C"->path.cubicTo(n(1),n(2),n(3),n(4),n(5),n(6));"Z"->path.close()
                        }
                    };canvas.drawPath(path,paint)
                }
            }
        };canvas.restoreToCount(save)
    }
    override fun setTint(tintColor:Int) { ink=tintColor;invalidateSelf() }
    override fun setAlpha(alpha:Int) { paint.alpha=alpha;invalidateSelf() }
    override fun setColorFilter(filter:ColorFilter?) { paint.colorFilter=filter;invalidateSelf() }
    @Deprecated("Drawable compatibility") override fun getOpacity()=PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth()=pixels
    override fun getIntrinsicHeight()=pixels
    companion object {
        private val catalog=java.util.concurrent.ConcurrentHashMap<String,org.json.JSONArray>()
        private val prefixes=mapOf("✓" to "check","▦" to "calendar","↻" to "repeat","＋" to "add","◷" to "clock","⌖" to "pin","♧" to "bell","✎" to "edit","▧" to "image","⚠" to "warning","★" to "star","ⓘ" to "info","↑" to "send","‹" to "back","›" to "next","○" to "tasks")
        fun decorate(view:TextView,value:String,color:Int) {
            val prefix=prefixes.keys.firstOrNull { value.startsWith(it) }
            val named=when(value) { "刪除","刪除活動"->"delete";"單次活動"->"calendar";"重複活動"->"repeat";"新對話"->"chat";"匯入圖片"->"image";"拍照辨識"->"camera";"手動新增"->"edit";"貼上活動文字","查看／修正辨識文字"->"edit";"提醒設定"->"bell";else->null }
            val kind=prefix?.let { prefixes.getValue(it) } ?: named ?: return
            val caption=if(prefix==null)value else value.removePrefix(prefix).trimStart()
            view.text=caption
            view.setCompoundDrawables(of(view.context,kind,color,20),null,null,null)
            view.compoundDrawablePadding=(view.resources.displayMetrics.density*8).toInt()
            if(view.contentDescription==null)view.contentDescription=caption.ifBlank { when(prefix) { "↑"->"送出";"‹"->"上一頁";"›"->"下一頁";else->kind } }
        }
        fun of(context:Context,kind:String,color:Int=Color.rgb(16,43,82),size:Int=24)=UiSymbol(kind,color,(context.resources.displayMetrics.density*size).toInt()).apply { setBounds(0,0,intrinsicWidth,intrinsicHeight) }
    }
}

/** Draw icon directly in the center; no font-dependent symbol or empty text baseline. */
// This application uses the native Activity theme, without AppCompat.
@SuppressLint("AppCompatCustomView")
class NavigationIcon(context:Context,kind:String,label:String):Button(context) {
    private val symbol=UiSymbol.of(context,kind,size=29)
    init { backgroundTintList=null;foreground=null;elevation=0f;translationZ=0f;text="";contentDescription=label;tooltipText=label;isAllCaps=false;stateListAnimator=null;minWidth=0;minimumWidth=0 }
    fun tint(color:Int) { symbol.setTint(color);invalidate() }
    override fun onDraw(canvas:Canvas) { val n=canvas.save();canvas.translate((width-symbol.intrinsicWidth)/2f,(height-symbol.intrinsicHeight)/2f);symbol.draw(canvas);canvas.restoreToCount(n) }
}
