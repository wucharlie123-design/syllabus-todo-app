package com.group7.eventtodo

import android.app.Activity
import android.app.Dialog
import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Checks initialization recovery and the actual loading widget without writing user data. */
class StartupChecks(private val test: Instrumentation, private val activity: Activity) {
    fun run(): Int {
        check(test.targetContext.packageName == "com.group7.eventtodo.qa")
        val checks = JSONObject()
        fun record(name: String, ok: Boolean) { check(ok) { name }; checks.put(name, true) }
        fun main(block: () -> Unit) = test.runOnMainSync { block() }
        val out = File(test.targetContext.filesDir, "startup-acceptance").apply { mkdirs() }
        lateinit var screen: StartupScreen
        lateinit var dialog: Dialog
        val completions = AtomicInteger()
        val retries = AtomicInteger()
        fun views(root: View): List<View> = listOf(root) + if (root is ViewGroup)
            (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()
        main {
            val logo=Bitmap.createBitmap(288,288,Bitmap.Config.ARGB_8888)
            val drawable=activity.getDrawable(R.drawable.ic_startup_splash)!!
            drawable.setBounds(0,0,288,288);drawable.draw(android.graphics.Canvas(logo))
            var titleInk=0;var outsideSafeCircle=0
            for(y in 0 until 288)for(x in 0 until 288) {
                val color=logo.getPixel(x,y)
                if(android.graphics.Color.alpha(color)>32) {
                    if(x in 70..218 && y in 166..198)titleInk++
                    val dx=x-144;val dy=y-144
                    if(dx*dx+dy*dy>97*97)outsideSafeCircle++
                }
            }
            record("system_splash_includes_wordmark",titleInk>400)
            record("system_splash_brand_inside_safe_circle",outsideSafeCircle==0)
            logo.recycle()
            screen = StartupScreen(activity)
            dialog = Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar).apply {
                setContentView(screen); show(); window!!.setLayout(-1, -1)
            }
            val all = views(screen)
            val texts = all.filterIsInstance<TextView>().map { it.text.toString() }.filter { it.isNotBlank() }
            record("only_brand_text_no_slogan", texts == listOf("SnaPlan"))
            record("brand_uses_navy", all.filterIsInstance<TextView>().first().currentTextColor == UiTheme.ink)
            record("loading_is_indeterminate", all.filterIsInstance<ProgressBar>().single().isIndeterminate)
        }
        try {
            test.waitForIdleSync()
            SystemClock.sleep(250) // Allow the dialog surface to reach the compositor before capturing.
            val bitmap = test.uiAutomation.takeScreenshot()!!
            File(out, "startup.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            main { screen.playShutter { completions.incrementAndGet() } }
            SystemClock.sleep(700)
            record("shutter_completes_once", completions.get() == 1)
            main {
                screen.showFailure { retries.incrementAndGet(); screen.showLoading() }
                val all = views(screen)
                record("failure_stops_loading", all.filterIsInstance<ProgressBar>().single().visibility == View.GONE)
                val retry = all.filterIsInstance<Button>().single { it.text.toString() == "重試" }
                record("failure_offers_retry", retry.isShown)
                retry.performClick()
                record("retry_fires_once_and_resumes_loading", retries.get() == 1 && all.filterIsInstance<ProgressBar>().single().isShown)
                screen.playShutter { completions.incrementAndGet() }
                screen.dispose()
            }
            SystemClock.sleep(550)
            record("disposed_screen_never_navigates", completions.get() == 1)
        } finally { main { screen.dispose(); dialog.dismiss() } }
        File(out, "result.json").writeText(JSONObject().put("passed", true).put("checks", checks).toString(2))
        return checks.length()
    }
}
