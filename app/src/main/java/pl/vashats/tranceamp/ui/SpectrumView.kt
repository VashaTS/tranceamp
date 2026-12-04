package pl.vashats.tranceamp.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import pl.vashats.tranceamp.playback.Spectrum
import kotlin.math.max
import kotlin.math.min

/**
 * Winamp-style segmented spectrum analyzer / oscilloscope.
 *
 * v1.1: animation runs on Choreographer (one step per display vsync, so 60/90/120 Hz), the data is
 * taken from [Spectrum.sampleAt] at the player's real playback position (interpolated between FFT
 * frames), bars rise fast and fall with time-based gravity, peak caps hold then drop. Hardware
 * rendered, nothing allocated per frame. The loop stops when playback is paused and everything has
 * fallen to zero, or when the view is detached / not visible.
 */
class SpectrumView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var mode = 0
        set(v) { field = v % 2; invalidate() }

    private val n = Spectrum.BANDS
    private val target = FloatArray(n)
    private val levels = FloatArray(n)
    private val peaks = FloatArray(n)
    private val peakVel = FloatArray(n)
    private val peakHoldUntil = LongArray(n)
    private val wave = FloatArray(Spectrum.WAVE)
    private val waveShown = FloatArray(Spectrum.WAVE)
    private val barPaint = Paint()
    private val gapPaint = Paint().apply { color = Color.parseColor("#050805") }
    private val peakPaint = Paint().apply { color = Color.parseColor("#D8E8FF") }
    private val gridPaint = Paint().apply { color = Color.parseColor("#0E2A12"); strokeWidth = 1f }
    private val scopePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3CFF5A"); style = Paint.Style.STROKE; strokeWidth = 2.5f
        strokeJoin = Paint.Join.ROUND
        if (Build.VERSION.SDK_INT >= 28) setShadowLayer(6f, 0f, 0f, Color.parseColor("#2CFF4A")) // HW shadows need API 28
    }
    private val path = Path()

    private var running = false
    private var lastFrameNs = 0L
    private var mapOffsetUs = 0L
    private var lastLeadUs = 300_000L
    private var lastGeneration = -1

    /** Frames drawn and the time window, for the debug fps counter in tests/logs. */
    var framesDrawn = 0L; private set

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val dt = if (lastFrameNs == 0L) 1f / 60 else min(0.1f, (frameTimeNanos - lastFrameNs) / 1e9f)
            lastFrameNs = frameTimeNanos
            val active = step(dt)
            invalidate()
            if (active) Choreographer.getInstance().postFrameCallback(this) else stop()
        }
    }

    /** Call when playback starts/stops or the view becomes visible. */
    fun kick() {
        if (running || !isAttachedToWindow || windowVisibility != VISIBLE || !isShown) return
        running = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); kick() }
    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) kick() else stop()
    }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) kick() else stop()
    }

    /** Advances the animation by [dt] seconds. Returns true while there is something to animate. */
    internal fun step(dt: Float): Boolean {
        val playing = Spectrum.isPlaying?.invoke() == true
        var have = false
        if (playing) {
            val gen = Spectrum.generation
            if (gen != lastGeneration) { lastGeneration = gen; mapOffsetUs = 0L }
            val pos = Spectrum.positionMs?.invoke()
            if (pos != null) {
                val t = pos * 1000L
                have = Spectrum.sampleAt(t + mapOffsetUs, target, wave)
                val newest = Spectrum.newestTimeUs()
                if (have && newest != null) {
                    lastLeadUs = (newest - (t + mapOffsetUs)).coerceIn(0L, 2_000_000L)
                } else if (!have && newest != null) {
                    // Gapless item change without a processor flush: re-anchor using the measured lead.
                    mapOffsetUs = newest - lastLeadUs - t
                    have = Spectrum.sampleAt(t + mapOffsetUs, target, wave)
                }
            }
            if (!have) have = Spectrum.sampleLatest(target, wave)
        }
        if (!have) target.fill(0f)

        val now = System.nanoTime()
        var anything = playing
        val fall = 1.9f * dt                    // bars fall ~full height in 0.5 s
        val attack = min(1f, dt * 35f)          // fast but not instantaneous rise
        for (i in 0 until n) {
            val tg = target[i]
            levels[i] = if (tg > levels[i]) levels[i] + (tg - levels[i]) * attack else max(tg, levels[i] - fall)
            if (levels[i] >= peaks[i]) {
                peaks[i] = levels[i]; peakVel[i] = 0f; peakHoldUntil[i] = now + 350_000_000L
            } else if (now > peakHoldUntil[i]) {
                peakVel[i] += 2.2f * dt              // gravity
                peaks[i] = max(levels[i], peaks[i] - peakVel[i] * dt)
            }
            if (levels[i] > 0.002f || peaks[i] > 0.002f) anything = true
        }
        // waveform: show the frame for the audible position as is (averaging unrelated waveforms would
        // cancel them out); only fade it out when there is no data (paused / stopped)
        if (have) {
            System.arraycopy(wave, 0, waveShown, 0, wave.size)
        } else {
            val k = max(0f, 1f - dt * 12f)
            for (i in waveShown.indices) waveShown[i] *= k
        }
        for (v in waveShown) if (v > 0.002f || v < -0.002f) { anything = true; break }
        return anything
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        barPaint.shader = LinearGradient(0f, h.toFloat(), 0f, 0f,
            intArrayOf(Color.parseColor("#00C030"), Color.parseColor("#40FF20"), Color.parseColor("#E8FF00"), Color.parseColor("#FF9000"), Color.parseColor("#FF2000")),
            floatArrayOf(0f, 0.45f, 0.7f, 0.85f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        framesDrawn++
        val w = width.toFloat(); val h = height.toFloat()
        var y = h
        val gridStep = h / 8
        while (y > 0) { c.drawLine(0f, y, w, y, gridPaint); y -= gridStep }
        if (mode == 0) drawBars(c, w, h) else drawScope(c, w, h)
    }

    private fun drawBars(c: Canvas, w: Float, h: Float) {
        val bw = w / n
        for (i in 0 until n) {
            val x0 = i * bw + 1.5f; val x1 = (i + 1) * bw - 1.5f
            if (levels[i] > 0.002f) c.drawRect(x0, h - levels[i] * h, x1, h, barPaint)
            if (peaks[i] > 0.02f) {
                val py = h - peaks[i] * h
                c.drawRect(x0, py - 3f, x1, py, peakPaint)
            }
        }
        val seg = max(4f, h / 22f)
        var yy = h - seg
        while (yy > 0) { c.drawRect(0f, yy, w, yy + 1.6f, gapPaint); yy -= seg }
    }

    private fun drawScope(c: Canvas, w: Float, h: Float) {
        path.rewind()
        val last = waveShown.size - 1
        for (i in 0..last) {
            val x = i * w / last
            val yy = h / 2 - waveShown[i].coerceIn(-1f, 1f) * h * 0.45f
            if (i == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
        }
        c.drawPath(path, scopePaint)
    }
}
