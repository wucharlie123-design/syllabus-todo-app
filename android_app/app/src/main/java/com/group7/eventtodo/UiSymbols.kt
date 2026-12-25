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
    private fun line(c:Canvas,vararg points:Float) {
        val p=Path();p.moveTo(points[0],points[1]);var i=2
        while(i<points.size) { p.lineTo(points[i],points[i+1]);i+=2 };c.drawPath(p,paint)
    }
    override fun draw(canvas:Canvas) {
        val save=canvas.save();canvas.translate(bounds.left.toFloat(),bounds.top.toFloat());canvas.scale(bounds.width()/24f,bounds.height()/24f);paint.color=ink
        when(kind) {
            "tasks"->{ canvas.drawRoundRect(3f,3f,21f,21f,4f,4f,paint);line(canvas,7f,12f,10.5f,15.5f,17f,8.5f) }
            "calendar"->{ canvas.drawRoundRect(3f,5f,21f,22f,3f,3f,paint);line(canvas,3f,10f,21f,10f);line(canvas,8f,2f,8f,7f);line(canvas,16f,2f,16f,7f) }
            "repeat"->{
                val p=Path();p.moveTo(4.5f,9f);p.cubicTo(6f,3f,14f,1f,19f,7.5f);canvas.drawPath(p,paint);line(canvas,19f,3f,19f,8f,14f,8f)
                val q=Path();q.moveTo(19.5f,15f);q.cubicTo(18f,21f,10f,23f,5f,16.5f);canvas.drawPath(q,paint);line(canvas,5f,21f,5f,16f,10f,16f)
            }
            "add"->{ canvas.drawCircle(12f,12f,9.5f,paint);line(canvas,7f,12f,17f,12f);line(canvas,12f,7f,12f,17f) }
            "chat"->{ val p=Path();p.moveTo(6f,3f);p.lineTo(18f,3f);p.quadTo(22f,3f,22f,7f);p.lineTo(22f,16f);p.quadTo(22f,20f,18f,20f);p.lineTo(9f,20f);p.lineTo(3f,23f);p.lineTo(3f,18f);p.quadTo(2f,17f,2f,15f);p.lineTo(2f,7f);p.quadTo(2f,3f,6f,3f);canvas.drawPath(p,paint);line(canvas,7f,8.5f,17f,8.5f);line(canvas,7f,13.5f,14f,13.5f) }
            "close"->{line(canvas,6f,6f,18f,18f);line(canvas,18f,6f,6f,18f)}
            "send"->{line(canvas,5f,12f,12f,5f,19f,12f);line(canvas,12f,5f,12f,21f)}
            "delete"->{canvas.drawRoundRect(6f,7f,18f,22f,2f,2f,paint);line(canvas,3f,6f,21f,6f);line(canvas,9f,6f,9f,2f,15f,2f,15f,6f);line(canvas,10f,10f,10f,18f);line(canvas,14f,10f,14f,18f)}
            "back"->line(canvas,15f,4f,7f,12f,15f,20f)
            "down"->line(canvas,4f,8f,12f,16f,20f,8f)
            "next"->line(canvas,9f,4f,17f,12f,9f,20f)
            "clock"->{ canvas.drawCircle(12f,12f,9.5f,paint);line(canvas,12f,6f,12f,12f,16.5f,14.5f) }
            "pin"->{ val p=Path();p.moveTo(12f,22f);p.cubicTo(9f,18f,4f,13f,4f,9f);p.cubicTo(4f,-1f,20f,-1f,20f,9f);p.cubicTo(20f,13f,15f,18f,12f,22f);canvas.drawPath(p,paint);canvas.drawCircle(12f,8.5f,2.7f,paint) }
            "bell"->{ val p=Path();p.moveTo(5f,17f);p.quadTo(7f,14f,7f,9f);p.cubicTo(7f,2f,17f,2f,17f,9f);p.quadTo(17f,14f,19f,17f);p.close();canvas.drawPath(p,paint);canvas.drawArc(9f,17f,15f,23f,20f,140f,false,paint);line(canvas,12f,2f,12f,3.5f) }
            "edit"->{line(canvas,4f,20f,5.5f,14.5f,16f,4f,20f,8f,9.5f,18.5f,4f,20f);line(canvas,13.5f,6.5f,17.5f,10.5f)}
            "camera"->{canvas.drawRoundRect(2f,6f,22f,21f,3f,3f,paint);canvas.drawCircle(12f,13f,4f,paint);line(canvas,7f,6f,8f,3f,16f,3f,17f,6f)}
            "image"->{canvas.drawRoundRect(2.5f,4f,21.5f,20f,3f,3f,paint);canvas.drawCircle(8f,9f,1.4f,paint);line(canvas,3f,17f,9f,12f,13f,16f,17f,12.5f,21f,16f)}
            "warning"->{line(canvas,12f,2.5f,22f,21f,2f,21f,12f,2.5f);line(canvas,12f,8f,12f,13f);canvas.drawCircle(12f,17f,.35f,paint)}
            "star"->{val p=Path();for(i in 0..9) { val a=(-90+i*36)*Math.PI/180;val r=if(i%2==0)9.5 else 4.3;val x=(12+cos(a)*r).toFloat();val y=(12+sin(a)*r).toFloat();if(i==0)p.moveTo(x,y)else p.lineTo(x,y) };p.close();canvas.drawPath(p,paint)}
            "info"->{canvas.drawCircle(12f,12f,9.5f,paint);line(canvas,12f,10.5f,12f,17f);canvas.drawCircle(12f,6.7f,.35f,paint)}
            "check"->line(canvas,4f,12f,9.5f,17f,20f,6f)
            "settings"->{
                val gear=Path()
                for(i in 0..31) {
                    val a=(i*11.25-5.625)*Math.PI/180;val r=if(i%4<2)9.5 else 7.5
                    val x=(12+cos(a)*r).toFloat();val y=(12+sin(a)*r).toFloat()
                    if(i==0)gear.moveTo(x,y)else gear.lineTo(x,y)
                };gear.close();canvas.drawPath(gear,paint);canvas.drawCircle(12f,12f,3f,paint)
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
