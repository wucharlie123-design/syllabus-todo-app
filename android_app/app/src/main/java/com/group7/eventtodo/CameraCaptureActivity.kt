package com.group7.eventtodo

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File

/** Camera remains inside SnaPlan so an explicit exit is always available. */
class CameraCaptureActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var status: TextView
    private lateinit var shutter: Button
    private lateinit var grant: Button
    private lateinit var switch: Button
    private var provider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null
    private var front = false
    private var capturing = false
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setResult(Activity.RESULT_CANCELED)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(UiTheme.cream) }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        header.addView(UiTheme.button(this, "退出") { finish() }.apply { contentDescription = "退出拍照" }, LinearLayout.LayoutParams(dp(64), dp(48)))
        header.addView(TextView(this).apply {
            text = "拍照新增活動"; textSize = 20f; setTextColor(UiTheme.ink)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            contentDescription = "相機預覽"; setBackgroundColor(UiTheme.ink)
        }
        root.addView(previewView, LinearLayout.LayoutParams(-1, 0, 1f))
        status = TextView(this).apply {
            text = "將活動海報放入畫面，拍照後可先框選再辨識。"
            textSize = 14f; setTextColor(UiTheme.ink); gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        root.addView(status)
        grant = UiTheme.button(this, "允許使用相機") {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 301)
        }
        root.addView(grant, LinearLayout.LayoutParams(-1, dp(48)))
        val actions = LinearLayout(this).apply { setPadding(dp(16), dp(10), dp(16), dp(12)) }
        switch = UiTheme.button(this, "切換鏡頭") { if (!capturing) { front = !front; bindCamera() } }
        shutter = UiTheme.button(this, "拍照", true) { takePhoto() }.apply { isEnabled = false }
        actions.addView(switch, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(10) })
        actions.addView(shutter, LinearLayout.LayoutParams(0, dp(52), 1f))
        root.addView(actions)
        setContentView(root)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = UiTheme.cream; window.navigationBarColor = UiTheme.cream
        WindowCompat.getInsetsController(window, root).apply { isAppearanceLightStatusBars = true; isAppearanceLightNavigationBars = true }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) bindCamera()
        else { switch.isEnabled = false; status.text = "拍照需要相機權限。允許後即可預覽，也可以直接按上方退出。" }
    }
    private fun dp(n: Int) = UiTheme.dp(this, n)
    private fun bindCamera() {
        grant.visibility = android.view.View.GONE; shutter.isEnabled = false
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (isFinishing || isDestroyed) return@addListener
            try {
                val camera = future.get(); provider = camera
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                if (!camera.hasCamera(selector)) {
                    val alternative=if(front)CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                    if(camera.hasCamera(alternative)) { front=!front;bindCamera() }
                    else status.text="此手機沒有可用鏡頭，請退出改用匯入圖片。"
                    return@addListener
                }
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
                camera.unbindAll(); camera.bindToLifecycle(this, selector, preview, capture)
                imageCapture = capture; shutter.isEnabled = true
                switch.isEnabled = camera.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) && camera.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                status.text = "將活動海報放入畫面，拍照後可先框選再辨識。"
            } catch (_: Exception) {
                status.text = "無法開啟相機，請稍後重試或退出改用匯入圖片。"
                grant.text = "重試相機"; grant.visibility = android.view.View.VISIBLE
                grant.setOnClickListener { bindCamera() }
            }
        }, ContextCompat.getMainExecutor(this))
    }
    private fun takePhoto() {
        val capture = imageCapture ?: return
        if (capturing) return
        capturing = true; shutter.isEnabled = false; switch.isEnabled = false
        capture.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
        val file = File(File(cacheDir, "captures").apply { mkdirs() }, "event_${System.nanoTime()}.jpg")
        capture.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                if (isFinishing || isDestroyed) { file.delete(); return }
                val uri = FileProvider.getUriForFile(this@CameraCaptureActivity, "$packageName.files", file)
                setResult(Activity.RESULT_OK, Intent().setData(uri)); finish()
            }
            override fun onError(error: ImageCaptureException) {
                file.delete(); capturing = false
                if (!isFinishing && !isDestroyed) {
                    shutter.isEnabled = true; switch.isEnabled = true; status.text = "拍照未完成，請重試；也可以按上方退出。"
                }
            }
        })
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 301) {
            if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) bindCamera()
            else { grant.visibility = android.view.View.VISIBLE; status.text = "尚未允許相機。你可以允許權限，或直接按上方退出。" }
        }
    }
    override fun onDestroy() { provider?.unbindAll(); super.onDestroy() }
}
