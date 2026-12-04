package pl.vashats.tranceamp.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import pl.vashats.tranceamp.playback.Spectrum
import kotlin.math.max

/** Winamp-style segmented spectrum analyzer with falling peak caps; tap to switch to oscilloscope. */
class SpectrumView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var mode = 0
        set(v) { field = v % 2; invalidate() }

    private val levels = FloatArray(Spectrum.BANDS)
    private val peaks = FloatArray(Spectrum.BANDS)
    private val peakHold = IntArray(Spectrum.BANDS)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gapPaint = Paint().apply { color = Color.parseColor("#050805") }
    private val peakPaint = Paint().apply { color = Color.parseColor("#D8E8FF") }
    private val gridPaint = Paint().apply { color = Color.parseColor("#0E2A12"); strokeWidth = 1f }
    private val scopePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3CFF5A"); style = Paint.Style.STROKE; strokeWidth = 2.5f
        setShadowLayer(6f, 0f, 0f, Color.parseColor("#2CFF4A"))
    }
    private val path = Path()

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        barPaint.shader = LinearGradient(0f, h.toFloat(), 0f, 0f,
            intArrayOf(Color.parseColor("#00C030"), Color.parseColor("#40FF20"), Color.parseColor("#E8FF00"), Color.parseColor("#FF9000"), Color.parseColor("#FF2000")),
            floatArrayOf(0f, 0.45f, 0.7f, 0.85f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val fresh = System.currentTimeMillis() - Spectrum.updatedAt < 250
        // background grid
        var y = h
        while (y > 0) { c.drawLine(0f, y, w, y, gridPaint); y -= h / 8 }
        if (mode == 0) drawBars(c, w, h, fresh) else drawScope(c, w, h, fresh)
        postInvalidateOnAnimation()
    }

    private fun drawBars(c: Canvas, w: Float, h: Float, fresh: Boolean) {
        val src = Spectrum.bands
        val n = Spectrum.BANDS
        val bw = w / n
        for (i in 0 until n) {
            val target = if (fresh) src[i] else 0f
            levels[i] = if (target > levels[i]) target else max(target, levels[i] - 0.035f)
            if (levels[i] >= peaks[i]) { peaks[i] = levels[i]; peakHold[i] = 18 }
            else if (peakHold[i] > 0) peakHold[i]-- else peaks[i] = max(0f, peaks[i] - 0.012f)
            val x0 = i * bw + 1.5f; val x1 = (i + 1) * bw - 1.5f
            val top = h - levels[i] * h
            c.drawRect(x0, top, x1, h, barPaint)
            if (peaks[i] > 0.02f) {
                val py = h - peaks[i] * h
                c.drawRect(x0, py - 3f, x1, py, peakPaint)
            }
        }
        // LED segment gaps
        val seg = max(4f, h / 22f)
        var yy = h - seg
        while (yy > 0) { c.drawRect(0f, yy, w, yy + 1.6f, gapPaint); yy -= seg }
    }

    private fun drawScope(c: Canvas, w: Float, h: Float, fresh: Boolean) {
        val wave = Spectrum.wave
        path.reset()
        for (i in wave.indices) {
            val x = i * w / (wave.size - 1)
            val v = if (fresh) wave[i].coerceIn(-1f, 1f) else 0f
            val yy = h / 2 - v * h * 0.45f
            if (i == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
        }
        c.drawPath(path, scopePaint)
    }
}
