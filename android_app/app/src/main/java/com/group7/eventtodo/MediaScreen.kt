package com.group7.eventtodo

import android.app.Activity
import android.app.Dialog
import android.view.*
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** The picture can shrink; its exit and confirmation controls never scroll off screen. */
internal class MediaScreen(activity: Activity, title: String, content: View,
                           actions: List<Button>, close: () -> Unit) : Dialog(activity, R.style.AppTheme) {
    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(UiTheme.cream)
            tag = "media-screen"
        }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(UiTheme.dp(activity, 12), UiTheme.dp(activity, 8), UiTheme.dp(activity, 16), UiTheme.dp(activity, 8))
        }
        header.addView(UiTheme.button(activity, "退出") { dismiss() }.apply {
            contentDescription = "退出$title"; background = UiTheme.press(activity, UiTheme.cream)
        }, LinearLayout.LayoutParams(UiTheme.dp(activity, 64), UiTheme.dp(activity, 48)))
        header.addView(TextView(activity).apply {
            text = title; textSize = 20f; setTextColor(UiTheme.ink)
            setTypeface(null, android.graphics.Typeface.BOLD); includeFontPadding = false
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(UiTheme.dp(activity, 16), UiTheme.dp(activity, 10), UiTheme.dp(activity, 16), UiTheme.dp(activity, 12))
        }
        actions.forEachIndexed { index, action ->
            footer.addView(action, LinearLayout.LayoutParams(0, UiTheme.dp(activity, 52), 1f).apply {
                if (index < actions.lastIndex) marginEnd = UiTheme.dp(activity, 10)
            })
        }
        root.addView(footer)
        setContentView(root); setCanceledOnTouchOutside(false)
        setOnDismissListener { close() }
        window?.let {
            WindowCompat.setDecorFitsSystemWindows(it, false)
            it.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            it.statusBarColor = UiTheme.cream; it.navigationBarColor = UiTheme.cream
            WindowCompat.getInsetsController(it, root).apply {
                isAppearanceLightStatusBars = true; isAppearanceLightNavigationBars = true
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val keyboard=insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom,keyboard.bottom)); insets
        }
    }
    override fun show() { super.show(); window?.setLayout(-1, -1) }
}
