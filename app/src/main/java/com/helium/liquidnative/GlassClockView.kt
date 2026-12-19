package com.helium.liquidnative

import android.content.Context
import android.graphics.*
import android.view.View
import java.text.SimpleDateFormat
import java.util.*

/**
 * Jam raksasa tipis & tinggi bergaya kaca transparan (tanpa kotak background),
 * mengikuti referensi screenshot 19:42 OriginOS / ColorOS 16.
 */
class GlassClockView(context: Context) : View(context) {

    private val timeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        style = Paint.Style.FILL
    }

    private val timeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        color = Color.argb(238, 255, 255, 255)
        setShadowLayer(12f, 0f, 3f, Color.argb(110, 0, 0, 0))
    }

    private val timeFmt = SimpleDateFormat("HH:mm", Locale("id", "ID"))
    private val dateFmt = SimpleDateFormat("EEE, d MMM", Locale("id", "ID"))

    private var timeText = "00:00"
    private var dateText = "Jum, 18 Des"

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        refreshTime()
    }

    fun refreshTime() {
        val now = Date()
        timeText = timeFmt.format(now)
        dateText = dateFmt.format(now)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 10f || h < 10f) return

        val d = resources.displayMetrics.density
        val textSize = (h * 0.62f).coerceAtMost(w * 0.42f)
        timeFillPaint.textSize = textSize
        timeStrokePaint.textSize = textSize
        timeStrokePaint.strokeWidth = (1.6f * d)
        datePaint.textSize = 16.5f * d

        val cx = w / 2f
        val baseline = h * 0.64f

        // Tall condensed vertical proportion (like 19:42 reference screenshot)
        canvas.save()
        canvas.scale(0.84f, 1.18f, cx, baseline - textSize * 0.36f)

        // Subtle translucent glass gradient fill
        val topY = baseline - textSize * 0.85f
        timeFillPaint.shader = LinearGradient(
            0f, topY, 0f, baseline,
            intArrayOf(
                Color.argb(82, 255, 255, 255),
                Color.argb(26, 255, 255, 255),
                Color.argb(56, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        timeFillPaint.setShadowLayer(18f, 0f, 8f, Color.argb(65, 0, 0, 0))

        // Crisp glowing glass outline rim
        timeStrokePaint.shader = LinearGradient(
            0f, topY, w, baseline,
            intArrayOf(
                Color.argb(195, 255, 255, 255),
                Color.argb(62, 255, 255, 255),
                Color.argb(165, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )

        canvas.drawText(timeText, cx, baseline, timeFillPaint)
        canvas.drawText(timeText, cx, baseline, timeStrokePaint)
        canvas.restore()

        // Clean centered date right below clock
        val dateY = (baseline + 32f * d).coerceAtMost(h - 10f * d)
        canvas.drawText(dateText, cx, dateY, datePaint)
    }
}
