package com.group7.eventtodo

import android.app.Activity
import android.app.AlertDialog
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.*
import org.json.JSONObject
import java.io.File
import java.time.*

/** No real photos, OS permission grants, or reminder scheduling in this suite. */
class MediaReminderChecks(private val test: Instrumentation, private val activity: Activity) {
    private val checks = JSONObject()
    private val out = File(test.targetContext.filesDir, "media-reminder-acceptance").apply { mkdirs() }
    private fun main(block: () -> Unit) = test.runOnMainSync { block() }
    private fun record(name: String, value: Boolean) { check(value) { name }; checks.put(name, true) }
    private fun views(): List<View> {
        val result = mutableListOf<View>()
        fun walk(v: View) { if (v.isShown) result.add(v); if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }
        WindowInspector.getGlobalWindowViews().reversed().forEach { walk(it) }; return result
    }
    private fun find(predicate: (View) -> Boolean): View {
        repeat(120) { var v: View? = null; main { v = views().firstOrNull(predicate) }; if (v != null) return v!!; SystemClock.sleep(100) }
        error("Media/reminder control not found")
    }
    private fun text(s: String) = find { it is TextView && it.text.toString() == s }
    private fun item(prefix:String):View {
        main {
            val list=views().filterIsInstance<ListView>().firstOrNull()
            if(list!=null) {
                val index=(0 until list.adapter.count).firstOrNull { list.adapter.getItem(it).toString().startsWith(prefix) }
                if(index!=null)list.setSelection(index)
            }
        }
        test.waitForIdleSync();SystemClock.sleep(120)
        return find { it is TextView && it.text.toString().startsWith(prefix) }
    }
    private fun click(v: View) {
        main {
            var parent=v.parent
            var list:AdapterView<*>?=null
            while(parent!=null) { if(parent is AdapterView<*>) { list=parent;break };parent=parent.parent }
            if(list!=null) {
                val index=list.getPositionForView(v)
                list.performItemClick(v,index,list.adapter.getItemId(index))
            } else v.performClick()
        }
        test.waitForIdleSync()
    }
    private fun shot(name: String) {
        test.waitForIdleSync(); SystemClock.sleep(700)
        val b = test.uiAutomation.takeScreenshot()!!
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; b.recycle()
    }
    private fun invoke(name: String, argument: Any, type: Class<*>) {
        val method = MainActivity::class.java.getDeclaredMethod(name, type).apply { isAccessible = true }
        main { method.invoke(activity, argument) }; test.waitForIdleSync()
    }
    fun run(): Int {
        check(test.targetContext.packageName == "com.group7.eventtodo.qa")
        val originalOrientation=activity.requestedOrientation
        main { activity.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        SystemClock.sleep(700)
        val image = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888).apply { eraseColor(UiTheme.cream) }
        try {
            invoke("prepareImage", image, Bitmap::class.java)
            val close = find { it.contentDescription?.toString() == "退出圖片辨識範圍" }
            val cancel = text("取消新增"); val analyze = text("開始辨識")
            var controlsVisible = true
            main { listOf(close, cancel, analyze).forEach { v -> val r = Rect(); if (!v.getGlobalVisibleRect(r) || r.height() < v.height) controlsVisible = false } }
            record("crop_exit_and_footer_fully_visible", controlsVisible)
            shot("crop-with-exit")
            click(close)
            record("crop_exit_returns_to_home", find { it.contentDescription?.toString() == "工具與設定" }.isShown)
            invoke("prepareImage", image, Bitmap::class.java); click(text("取消新增"))
            record("crop_footer_cancel_returns_to_home", find { it.contentDescription?.toString() == "新增" }.isShown)
            invoke("prepareImage", image, Bitmap::class.java); click(text("開始辨識"))
            record("analysis_choice_still_has_cancel", text("選擇辨識方式").isShown && text("取消").isShown)
            click(text("取消"))

            val pick=MainActivity::class.java.getDeclaredMethod("pickImage").apply { isAccessible=true }
            main { pick.invoke(activity) };SystemClock.sleep(700)
            android.os.ParcelFileDescriptor.AutoCloseInputStream(test.uiAutomation.executeShellCommand("input keyevent 4")).use { it.readBytes() }
            val returnDeadline=SystemClock.elapsedRealtime()+6000
            while(!activity.hasWindowFocus() && SystemClock.elapsedRealtime()<returnDeadline)SystemClock.sleep(100)
            record("photo_picker_cancel_returns_to_app",activity.hasWindowFocus())
            val camera = test.startActivitySync(Intent(test.targetContext, CameraCaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val cameraExit = find { it.contentDescription?.toString() == "退出拍照" }
            record("camera_has_explicit_exit", cameraExit.isShown)
            click(cameraExit)
            record("camera_exit_returns_without_capture", find { it.contentDescription?.toString() == "工具與設定" }.isShown)

            val anchor = ZonedDateTime.of(2027, 4, 23, 14, 0, 0, 0, ZoneId.of("Asia/Taipei"))
            record("custom_45_minutes", Instant.ofEpochMilli(ReminderOffsets.at(anchor, 45, "分鐘")).atZone(anchor.zone).toLocalTime() == LocalTime.of(13, 15))
            record("one_day_preserves_clock_time", Instant.ofEpochMilli(ReminderOffsets.at(anchor, 1, "天")).atZone(anchor.zone).toLocalDateTime() == LocalDateTime.of(2027, 4, 22, 14, 0))
            val dst = ZonedDateTime.of(2027, 3, 28, 9, 0, 0, 0, ZoneId.of("Europe/Amsterdam"))
            val beforeDst = Instant.ofEpochMilli(ReminderOffsets.at(dst, 1, "天")).atZone(dst.zone)
            record("day_offset_handles_clock_change", beforeDst.hour == 9 && Duration.between(beforeDst, dst).toHours() == 23L)
            record("invalid_lead_is_rejected", runCatching { ReminderOffsets.at(anchor, -1, "分鐘") }.isFailure && runCatching { ReminderOffsets.at(anchor, 366, "天") }.isFailure)

            val task = JSONObject().put("id", -9191).put("title", "提醒選項測試").put("completed", 0)
                .put("event_date", "2027-04-23").put("start_time", "14:00").put("next_reminder", JSONObject.NULL)
            invoke("setReminder", task, JSONObject::class.java)
            listOf("提前 10 分鐘", "提前 30 分鐘", "提前 1 小時", "提前 1 天").forEach { label ->
                record("preset_$label", item(label + "（").isShown)
            }
            shot("reminder-lead-options")
            click(item("提前 10 分鐘（"))
            record("preset_requires_confirmation", text("確認提醒").isShown && find { it is TextView && it.text.toString().contains("13:50") }.isShown)
            click(text("取消"))
            invoke("setReminder", task, JSONObject::class.java)
            click(item("自訂提前多久（分鐘／小時／天）"))
            val amount = find { it.contentDescription?.toString() == "提醒提前數量" } as EditText
            shot("custom-lead-styled")
            val unitPills=listOf("分鐘","小時","天").map { unit ->find { it.contentDescription?.toString()=="提醒單位$unit" } }
            record("custom_lead_uses_three_unit_pills",unitPills.size==3 && unitPills.all { it is Button })
            main {
                amount.requestFocus()
                activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(amount,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
            SystemClock.sleep(600)
            val next=text("下一步");val visible=Rect();var ime=0
            main { next.getGlobalVisibleRect(visible);ime=androidx.core.view.ViewCompat.getRootWindowInsets(next)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())?.bottom ?: 0 }
            val display=android.util.DisplayMetrics();activity.windowManager.defaultDisplay.getRealMetrics(display)
            record("custom_footer_stays_above_keyboard",ime>0 && visible.height()==next.height && visible.bottom<=display.heightPixels-ime+2)
            main { activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(amount.windowToken,0) }
            SystemClock.sleep(250)
            main { amount.setText("0") }; click(text("下一步"))
            record("invalid_custom_lead_keeps_editor_open", find { it.contentDescription?.toString()=="提醒時間輸入錯誤" }.isShown && !text("下一步").isEnabled)
            main { amount.setText("45") }; click(text("下一步"))
            record("custom_lead_shows_correct_confirmation", text("確認提醒").isShown && find { it is TextView && it.text.toString().contains("13:15") }.isShown)
            click(text("取消"))
            invoke("customReminder",task,JSONObject::class.java)
            record("absolute_custom_uses_one_page",find { it.contentDescription?.toString()=="選擇提醒日期" }.isShown && find { it.contentDescription?.toString()=="選擇提醒時間" }.isShown)
            shot("custom-date-time-styled")
            click(text("取消"))
            invoke("setReminder", JSONObject(task.toString()).put("start_time", ""), JSONObject::class.java)
            record("missing_start_requires_explicit_anchor", text("活動未填開始時間").isShown)
            click(text("取消"))

            record("fresh_install_requests_notification_intro", NotificationWelcome.shouldAsk(false, false, 10, 10))
            record("intro_does_not_repeat_or_interrupt_upgrade", !NotificationWelcome.shouldAsk(true, false, 10, 10) && !NotificationWelcome.shouldAsk(false, false, 10, 20))
            record("enabled_notifications_do_not_prompt", !NotificationWelcome.shouldAsk(false, true, 10, 10))
            record("blocked_permission_opens_settings",NotificationWelcome.needsSettings(true,false))
            record("first_or_retryable_permission_uses_system_prompt",!NotificationWelcome.needsSettings(false,false) && !NotificationWelcome.needsSettings(true,true))
            var requested = 0; lateinit var welcome: AlertDialog
            main { welcome = NotificationWelcome.dialog(activity) { requested++ }; welcome.show() }
            shot("notification-welcome")
            click(text("暫時不要")); record("later_does_not_request_permission", requested == 0)
            main { welcome = NotificationWelcome.dialog(activity) { requested++ }; welcome.show() }
            click(text("開啟通知")); record("allow_requests_permission_once", requested == 1)
            File(out, "result.json").writeText(JSONObject().put("passed", true).put("checks", checks).toString(2))
        } catch (e: Throwable) {
            File(out, "result.json").writeText(JSONObject().put("passed", false).put("checks", checks).put("error", e.stackTraceToString()).toString(2)); throw e
        } finally { image.recycle();main { activity.requestedOrientation=originalOrientation } }
        return checks.length()
    }
}
