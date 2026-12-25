package com.group7.eventtodo

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.*

/** A real initialization screen: one silent shutter gesture, no simulated percentage. */
internal class StartupScreen(context: Context) : FrameLayout(context) {
    private val navy = Color.rgb(16, 43, 82)
    private val coral = Color.rgb(255, 98, 82)
    private val cream = Color.rgb(255, 246, 232)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
    private val camera = ShutterCamera(context)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val recovery = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
    }
    private var shutter: ValueAnimator? = null
    private var disposed = false

    init {
        tag = "startup-screen"
        setBackgroundColor(cream)
        val group = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(32), dp(24), dp(32), dp(24))
        }
        group.addView(camera, LinearLayout.LayoutParams(dp(124), dp(108)))
        group.addView(TextView(context).apply {
            text = "SnaPlan"
            textSize = 42f
            setTextColor(navy)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            includeFontPadding = false
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        progress.apply {
            isIndeterminate = true
            scaleY = 2.5f
            indeterminateTintList = ColorStateList.valueOf(coral)
            progressBackgroundTintList = ColorStateList.valueOf(Color.rgb(255, 213, 201))
            contentDescription = "正在準備你的行程"
        }
        group.addView(progress, LinearLayout.LayoutParams(dp(240), dp(8)).apply { topMargin = dp(44) })
        group.addView(recovery, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })
        addView(group, LayoutParams(-1, -2, Gravity.CENTER))
    }

    fun playShutter(onComplete: () -> Unit) {
        shutter?.cancel()
        shutter = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420
            addUpdateListener { camera.phase = it.animatedValue as Float; camera.invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    camera.phase = 1f
                    camera.invalidate()
                    if (!cancelled && !disposed) onComplete()
                }
            })
            start()
        }
    }

    fun showFailure(retry: () -> Unit) {
        progress.visibility = View.GONE
        recovery.removeAllViews()
        recovery.addView(TextView(context).apply {
            text = "暫時無法開啟行程，請重試。"
            textSize = 15f
            setTextColor(navy)
            gravity = Gravity.CENTER
        })
        recovery.addView(UiTheme.button(context, "重試") { retry() },
            LinearLayout.LayoutParams(-2, dp(48)).apply { topMargin = dp(12) })
        recovery.visibility = View.VISIBLE
    }

    fun showLoading() {
        recovery.visibility = View.GONE
        progress.visibility = View.VISIBLE
    }

    fun dispose() {
        disposed = true
        shutter?.cancel()
        shutter = null
        progress.visibility = View.GONE
    }

    private class ShutterCamera(context: Context) : View(context) {
        var phase = 0f
        private val navy = Color.rgb(16, 43, 82)
        private val coral = Color.rgb(255, 98, 82)
        private val cream = Color.rgb(255, 246, 232)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.save()
            val unit = minOf(width / 144f, height / 124f)
            canvas.translate((width - 144 * unit) / 2, (height - 124 * unit) / 2)
            canvas.scale(unit, unit)
            val press = if (phase < .35f) 1f - .05f * kotlin.math.sin((phase / .35f * Math.PI).toFloat()) else 1f
            canvas.scale(press, press, 72f, 70f)
            paint.style = Paint.Style.FILL
            paint.color = navy
            canvas.drawRoundRect(12f, 40f, 132f, 118f, 14f, 14f, paint)
            val top = Path().apply {
                moveTo(44f, 42f); lineTo(53f, 27f); quadTo(55f, 24f, 60f, 24f)
                lineTo(84f, 24f); quadTo(89f, 24f, 91f, 27f); lineTo(100f, 42f); close()
            }
            canvas.drawPath(top, paint)
            paint.color = cream
            canvas.drawRoundRect(22f, 51f, 39f, 60f, 3f, 3f, paint)
            canvas.drawCircle(74f, 78f, 27f, paint)
            paint.color = coral
            canvas.drawCircle(74f, 78f, 18f, paint)
            // A local lens flash rather than a full-screen flash; no sound or camera permission.
            val flash = (1f - kotlin.math.abs((phase - .43f) / .18f)).coerceIn(0f, 1f)
            paint.color = cream; paint.alpha = (flash * 210).toInt()
            canvas.drawCircle(74f, 78f, 18f, paint)
            paint.color = coral; paint.alpha = (flash * 255).toInt()
            paint.strokeWidth = 5f; paint.strokeCap = Paint.Cap.ROUND
            canvas.drawLine(118f, 24f, 125f, 9f, paint)
            canvas.drawLine(130f, 31f, 141f, 23f, paint)
            paint.alpha = 255
            canvas.restore()
        }
    }
}
