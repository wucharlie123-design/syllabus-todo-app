package com.group7.eventtodo

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Canvas
import android.annotation.SuppressLint
import android.graphics.drawable.*
import android.view.Gravity
import android.widget.Button
import org.json.JSONObject
import kotlin.math.roundToInt

/** Shared geometry and one persistent press-feedback layer per control. */
object UiTheme {
    val ink=Color.rgb(16,43,82)
    val coral=Color.rgb(255,98,82)
    val cream=Color.rgb(255,246,232)
    val muted=Color.rgb(102,111,131)
    val line=Color.rgb(224,228,236)
    fun dp(c:Context,n:Int)=(c.resources.displayMetrics.density*n).roundToInt()
    fun shape(c:Context,fill:Int,stroke:Int=fill,radius:Int=16)=GradientDrawable().apply {
        setColor(fill);cornerRadius=dp(c,radius).toFloat();setStroke(dp(c,1),stroke)
    }
    fun press(c:Context,fill:Int=Color.WHITE,stroke:Int=fill,radius:Int=14)=RippleDrawable(
        ColorStateList.valueOf(0x22FF6252),shape(c,fill,stroke,radius),shape(c,Color.WHITE,radius=radius)
    )
    fun choice(c:Context,state:Int=android.R.attr.state_selected,fill:Int=coral,normal:Int=Color.WHITE,stroke:Int=line):RippleDrawable {
        val states=StateListDrawable().apply {
            addState(intArrayOf(state),shape(c,fill,fill,12))
            addState(intArrayOf(),shape(c,normal,stroke,12))
        }
        return RippleDrawable(ColorStateList.valueOf(0x22FF6252),states,shape(c,Color.WHITE,radius=12))
    }
    fun button(c:Context,title:String,primary:Boolean=false,action:()->Unit)=ActionButton(c).apply {
        text=title;includeFontPadding=false;isAllCaps=false;textSize=14f;gravity=Gravity.CENTER
        minWidth=0;minimumWidth=0;minHeight=dp(c,48);minimumHeight=dp(c,48)
        backgroundTintList=null;stateListAnimator=null;elevation=0f;translationZ=0f
        setPadding(dp(c,12),dp(c,4),dp(c,12),dp(c,4))
        setTextColor(if(primary)Color.WHITE else ink)
        background=press(c,if(primary)coral else Color.WHITE,if(primary)coral else line)
        UiSymbol.decorate(this,title,if(primary)Color.WHITE else ink)
        setOnClickListener { action() }
    }
    fun eventColor(task:JSONObject):Int {
        val colors=intArrayOf(0xFFDCE8FA.toInt(),0xFFDDEFE5.toInt(),0xFFEBDFF7.toInt(),0xFFFFE6CE.toInt(),0xFFFFDFD8.toInt(),0xFFD8EEF0.toInt())
        val key=if(!task.isNull("series_id"))task.optString("series_id") else task.optString("category")+task.optString("title")
        return colors[Math.floorMod(key.hashCode(),colors.size)]
    }
}

/** Center the icon and caption as one unit, rather than centering only the caption.
 * Native Button semantics and text remain available to accessibility and tests.
 * This application uses the native Activity theme, without AppCompat.
 */
@SuppressLint("AppCompatCustomView")
class ActionButton(context:Context):Button(context) {
    override fun onDraw(canvas:Canvas) {
        val icon=compoundDrawables[0]
        val caption=text.toString()
        val centered=gravity and Gravity.HORIZONTAL_GRAVITY_MASK==Gravity.CENTER_HORIZONTAL
        if(icon==null || !centered || caption.contains('\n') || compoundDrawables[2]!=null) { super.onDraw(canvas);return }
        val gap=if(caption.isEmpty())0 else compoundDrawablePadding
        val total=icon.bounds.width()+gap+paint.measureText(caption)
        if(total>width-paddingLeft-paddingRight) { super.onDraw(canvas);return }
        val x=(width-total)/2f
        val save=canvas.save();canvas.translate(x,(height-icon.bounds.height())/2f);icon.draw(canvas);canvas.restoreToCount(save)
        paint.color=currentTextColor
        val fm=paint.fontMetrics
        canvas.drawText(caption,x+icon.bounds.width()+gap,height/2f-(fm.ascent+fm.descent)/2f,paint)
    }
}
