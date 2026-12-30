package com.sagent.tablet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen overlay that displays the frozen screenshot and lets the user
 * drag a rectangle to select the region to send to sagent.
 * Lifting the finger immediately submits the selected crop.
 */
class CropOverlayView(
    context: Context,
    private val screenshot: Bitmap,
    private val onRegionSelected: (Rect) -> Unit,
    private val onCancelled: () -> Unit,
) : View(context) {

    private val dimPaint = Paint().apply {
        color = Color.argb(145, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint().apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 6f
        isAntiAlias = true
    }
    private val hintPaint = Paint().apply {
        color = Color.WHITE
        textSize = 44f
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
        setShadowLayer(8f, 0f, 2f, Color.BLACK)
    }

    private var startX = 0f
    private var startY = 0f
    private var currX = 0f
    private var currY = 0f
    private var dragging = false

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val dst = Rect(0, 0, width, height)
        canvas.drawBitmap(screenshot, null, dst, null)

        if (!dragging) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
            canvas.drawText(
                "Drag to select area to Ask AI  (tap to cancel)",
                width / 2f,
                height * 0.12f,
                hintPaint,
            )
            return
        }

        val left = min(startX, currX)
        val top = min(startY, currY)
        val right = max(startX, currX)
        val bottom = max(startY, currY)

        // Dim outside the selection rectangle
        canvas.drawRect(0f, 0f, width.toFloat(), top, dimPaint)
        canvas.drawRect(0f, bottom, width.toFloat(), height.toFloat(), dimPaint)
        canvas.drawRect(0f, top, left, bottom, dimPaint)
        canvas.drawRect(right, top, width.toFloat(), bottom, dimPaint)

        // Bright border around selection
        canvas.drawRect(RectF(left, top, right, bottom), borderPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                currX = event.x
                currY = event.y
                dragging = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                currX = event.x
                currY = event.y
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                dragging = false
                val w = abs(currX - startX)
                val h = abs(currY - startY)
                if (w < 40f || h < 40f) {
                    onCancelled()
                    return true
                }
                val scaleX = screenshot.width.toFloat() / max(1, width)
                val scaleY = screenshot.height.toFloat() / max(1, height)
                val rect = Rect(
                    (min(startX, currX) * scaleX).toInt().coerceIn(0, screenshot.width - 1),
                    (min(startY, currY) * scaleY).toInt().coerceIn(0, screenshot.height - 1),
                    (max(startX, currX) * scaleX).toInt().coerceIn(1, screenshot.width),
                    (max(startY, currY) * scaleY).toInt().coerceIn(1, screenshot.height),
                )
                if (rect.width() >= 20 && rect.height() >= 20) {
                    onRegionSelected(rect)
                } else {
                    onCancelled()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                onCancelled()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
