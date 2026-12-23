package com.bimmerpulse.car

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Parcel
import android.view.Surface
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.compose.ui.graphics.toArgb
import com.bimmerpulse.ui.dashboard.DashboardColors

/**
 * Draws the RPM gauge on the Surface the host gives a navigation app (main display or cluster) in place of a map.
 * Called on the main thread: the host's surface callbacks and the state collector both run there.
 */
class GaugeRenderer : SurfaceCallback {

    private var surface: Surface? = null
    private var width = 0
    private var height = 0

    /** The part of the surface not covered by the host's own UI (action strip, cards); the whole surface if unknown. */
    private var area: Rect? = null

    private var text = CarGaugeText("--", "rpm", null)
    private var fraction = 0f

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        surface = container.surface
        width = container.width
        height = container.height
        draw()
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) {
        surface = null
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        area = stableArea
        draw()
    }

    /** [rpm] drives the arc; null leaves it empty. */
    fun show(text: CarGaugeText, rpm: Double?) {
        this.text = text
        fraction = ((rpm ?: 0.0) / MAX_RPM).toFloat().coerceIn(0f, 1f)
        draw()
    }

    private val arcBack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.rgb(48, 48, 48)
    }
    private val arcFront = Paint(arcBack)
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.LTGRAY
        textAlign = Paint.Align.CENTER
    }

    /**
     * Draws through a copy of the host's Surface that is released after the frame. A Surface stays connected to the
     * process that drew on it even after that process died, and the host keeps its Surface: with a lasting connection
     * a restarted app could not draw and the car would go on showing the last RPM.
     */
    private fun draw() {
        val frame = surface?.takeIf { it.isValid }?.copy() ?: return
        try {
            drawOn(frame)
        } finally {
            frame.release()
        }
    }

    private fun Surface.copy(): Surface {
        val parcel = Parcel.obtain()
        try {
            writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return Surface.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    private fun drawOn(surface: Surface) {
        val canvas: Canvas = runCatching { surface.lockCanvas(null) }.getOrNull() ?: return
        try {
            canvas.drawColor(Color.BLACK)
            val bounds = area?.takeIf { !it.isEmpty } ?: Rect(0, 0, width, height)
            val size = minOf(bounds.width(), bounds.height()) * 0.8f
            if (size <= 0f) return
            val cx = bounds.exactCenterX()
            val cy = bounds.exactCenterY()
            val stroke = size * 0.07f
            arcBack.strokeWidth = stroke
            arcFront.strokeWidth = stroke
            arcFront.color = when (text.tone) {
                GaugeTone.NORMAL -> NORMAL_COLOR
                GaugeTone.WARNING -> DashboardColors.warning.toArgb()
                GaugeTone.CRITICAL -> DashboardColors.critical.toArgb()
            }
            val half = size / 2 - stroke
            val oval = RectF(cx - half, cy - half, cx + half, cy + half)
            canvas.drawArc(oval, START_ANGLE, SWEEP_ANGLE, false, arcBack)
            if (fraction > 0f) canvas.drawArc(oval, START_ANGLE, SWEEP_ANGLE * fraction, false, arcFront)

            valuePaint.textSize = size * 0.22f
            smallPaint.textSize = size * 0.08f
            canvas.drawText(text.value, cx, cy + valuePaint.textSize / 3, valuePaint)
            canvas.drawText(text.unit, cx, cy + valuePaint.textSize / 3 + smallPaint.textSize * 1.4f, smallPaint)
            text.caption?.let { caption ->
                val y = cy + half - smallPaint.textSize / 2
                // Alert texts can be longer than the area is wide: shrink them to fit.
                val textWidth = smallPaint.measureText(caption)
                val maxWidth = bounds.width() * 0.95f
                if (textWidth > maxWidth) smallPaint.textSize *= maxWidth / textWidth
                canvas.drawText(caption, cx, y, smallPaint)
            }
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }

    private companion object {
        val NORMAL_COLOR = Color.rgb(0, 150, 255)
        const val MAX_RPM = 7_000.0
        const val START_ANGLE = 135f
        const val SWEEP_ANGLE = 270f
    }
}
