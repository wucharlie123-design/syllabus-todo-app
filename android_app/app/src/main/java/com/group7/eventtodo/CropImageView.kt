package com.group7.eventtodo

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

/** A local crop selection. Touch coordinates are mapped to the displayed bitmap. */
class CropImageView(context: Context, var bitmap: Bitmap) : View(context) {
    private val imageRect = RectF()
    private var selection: RectF? = null
    private var anchorX = 0f
    private var anchorY = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init {
        contentDescription = "活動圖片：拖曳框選要辨識的區域，未框選則使用整張圖片"
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = min(width.toFloat()/bitmap.width, height.toFloat()/bitmap.height)
        val w = bitmap.width*scale
        val h = bitmap.height*scale
        imageRect.set((width-w)/2, (height-h)/2, (width+w)/2, (height+h)/2)
        paint.color = Color.WHITE
        canvas.drawBitmap(bitmap, null, imageRect, paint)
        selection?.let { rect ->
            canvas.save()
            canvas.clipOutRect(rect)
            paint.color = 0x88000000.toInt()
            canvas.drawRect(imageRect, paint)
            canvas.restore()
            paint.color = Color.rgb(40, 110, 255)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3*resources.displayMetrics.density
            canvas.drawRect(rect, paint)
            paint.style = Paint.Style.FILL
        }
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (imageRect.isEmpty) return false
        val x = event.x.coerceIn(imageRect.left, imageRect.right)
        val y = event.y.coerceIn(imageRect.top, imageRect.bottom)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                anchorX = x; anchorY = y; selection = null
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                selection = RectF(min(anchorX,x), min(anchorY,y), max(anchorX,x), max(anchorY,y))
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    if (selection!!.width() < 24 || selection!!.height() < 24) selection = null
                    parent?.requestDisallowInterceptTouchEvent(false)
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> { selection = null; parent?.requestDisallowInterceptTouchEvent(false) }
        }
        invalidate()
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    fun rotate() {
        bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply { postRotate(90f) }, true)
        selection = null
        invalidate()
    }
    fun reset() { selection = null; invalidate() }
    fun cropped(): Bitmap {
        val rect = selection ?: return bitmap
        if (imageRect.isEmpty) return bitmap
        val x = ((rect.left-imageRect.left)/imageRect.width()*bitmap.width).toInt().coerceIn(0,bitmap.width-1)
        val y = ((rect.top-imageRect.top)/imageRect.height()*bitmap.height).toInt().coerceIn(0,bitmap.height-1)
        val w = (rect.width()/imageRect.width()*bitmap.width).toInt().coerceIn(1,bitmap.width-x)
        val h = (rect.height()/imageRect.height()*bitmap.height).toInt().coerceIn(1,bitmap.height-y)
        return Bitmap.createBitmap(bitmap,x,y,w,h)
    }
}
