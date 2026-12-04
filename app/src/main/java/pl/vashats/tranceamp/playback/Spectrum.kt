package pl.vashats.tranceamp.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Audio analysis for the visualizer.
 *
 * Why this exists in this form (v1.1): ExoPlayer hands decoded PCM to the audio sink whenever the
 * AudioTrack has room, which on most phones (deep-buffer music output) happens in bursts of 100-500 ms,
 * hundreds of milliseconds *ahead* of what is audible. v1.0 drew "the latest FFT", so the bars jumped
 * a few times per second and ran ahead of the music. Now every FFT frame is stamped with its media
 * time (stream offset from flush + sample count) and kept in a pre-allocated ring buffer; the view asks
 * for the frame at the player's real playback position on every vsync and interpolates between frames.
 */
object Spectrum {
    const val BANDS = 24
    const val WAVE = 256
    private const val N = 1024
    private const val HOP = 512
    private const val RING = 512 // ~5.5 s of frames at 48 kHz, covers any AudioTrack lead

    // ---- ring buffer (written on the playback thread, read on the UI thread under [lock]) ----
    private val lock = Any()
    private val ringBands = FloatArray(RING * BANDS)
    private val ringWave = FloatArray(RING * WAVE)
    private val ringTimeUs = LongArray(RING)
    private var written = 0L          // frames written since last flush
    @Volatile var generation = 0; private set

    /** Set by the playback service: current playback position in ms (call on the main thread). */
    @Volatile var positionMs: (() -> Long)? = null
    @Volatile var isPlaying: (() -> Boolean)? = null

    // ---- analysis state (playback thread only) ----
    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
    private val cosT = FloatArray(N / 2) { cos(-2 * PI * it / N).toFloat() }
    private val sinT = FloatArray(N / 2) { sin(-2 * PI * it / N).toFloat() }
    private val buf = FloatArray(N)
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val tmpBands = FloatArray(BANDS)
    private var bandLo = IntArray(BANDS)
    private var bandHi = IntArray(BANDS)
    private var bandsForRate = 0
    private var fill = 0
    private var sampleRate = 44100
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private var streamOffsetUs = 0L
    private var samplesSinceFlush = 0L

    @OptIn(UnstableApi::class)
    class Processor : BaseAudioProcessor() {
        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            sampleRate = inputAudioFormat.sampleRate
            channels = max(1, inputAudioFormat.channelCount)
            encoding = inputAudioFormat.encoding
            return inputAudioFormat // pass-through, always active
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val remaining = inputBuffer.remaining()
            if (remaining == 0) return
            analyze(inputBuffer)
            replaceOutputBuffer(remaining).put(inputBuffer).flip()
        }

        override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
            resetStream(streamMetadata.positionOffsetUs)
        }

        override fun onReset() { resetStream(0) }
    }

    internal fun resetStream(offsetUs: Long) {
        streamOffsetUs = offsetUs; samplesSinceFlush = 0; fill = 0
        synchronized(lock) { written = 0; generation++ }
    }

    private fun analyze(input: ByteBuffer) {
        val b = input.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val ch = channels
        when (encoding) {
            C.ENCODING_PCM_16BIT -> while (b.remaining() >= 2 * ch) {
                var s = 0f
                for (c in 0 until ch) s += b.short / 32768f
                push(s / ch)
            }
            C.ENCODING_PCM_FLOAT -> while (b.remaining() >= 4 * ch) {
                var s = 0f
                for (c in 0 until ch) s += b.float
                push(s / ch)
            }
            else -> {}
        }
    }

    private fun push(s: Float) {
        buf[fill++] = s
        samplesSinceFlush++
        if (fill == N) {
            fft()
            System.arraycopy(buf, HOP, buf, 0, N - HOP)
            fill = N - HOP
        }
    }

    private fun ensureBands() {
        if (bandsForRate == sampleRate) return
        val nyq = sampleRate / 2.0
        val fMin = 40.0
        val fMax = min(16000.0, nyq)
        for (b in 0 until BANDS) {
            val lo = fMin * (fMax / fMin).pow(b.toDouble() / BANDS)
            val hi = fMin * (fMax / fMin).pow((b + 1).toDouble() / BANDS)
            bandLo[b] = max(1, (lo / nyq * (N / 2)).toInt())
            bandHi[b] = min(N / 2, max(bandLo[b] + 1, (hi / nyq * (N / 2)).toInt()))
        }
        bandsForRate = sampleRate
    }

    private fun fft() {
        ensureBands()
        for (i in 0 until N) { re[i] = buf[i] * window[i]; im[i] = 0f }
        fftInPlace(re, im, cosT, sinT)
        for (b in 0 until BANDS) {
            var peak = 0f
            for (i in bandLo[b] until bandHi[b]) { val m = re[i] * re[i] + im[i] * im[i]; if (m > peak) peak = m }
            val db = 20 * log10(sqrt(peak) / (N / 4f) + 1e-6f)
            tmpBands[b] = ((db + 60f) / 60f).coerceIn(0f, 1f)
        }
        // media time of the window centre
        val tUs = streamOffsetUs + (samplesSinceFlush - N / 2) * 1_000_000L / sampleRate
        synchronized(lock) {
            val slot = (written % RING).toInt()
            System.arraycopy(tmpBands, 0, ringBands, slot * BANDS, BANDS)
            val step = N / WAVE
            val wOff = slot * WAVE
            for (i in 0 until WAVE) ringWave[wOff + i] = buf[i * step]
            ringTimeUs[slot] = tUs
            written++
        }
    }

    /**
     * Copies the analysis for media time [targetUs] into [outBands]/[outWave], linearly interpolating
     * the bands between the two neighbouring frames. Returns false if no frame is close enough.
     * Allocation-free; called on every vsync.
     */
    fun sampleAt(targetUs: Long, outBands: FloatArray, outWave: FloatArray, maxGapUs: Long = 400_000): Boolean {
        synchronized(lock) {
            val count = min(written, RING.toLong()).toInt()
            if (count == 0) return false
            val first = written - count
            val oldestT = ringTimeUs[(first % RING).toInt()]
            val newestT = ringTimeUs[((written - 1) % RING).toInt()]
            if (targetUs < oldestT - maxGapUs || targetUs > newestT + maxGapUs) return false
            // binary search for the last frame with time <= target
            var lo = first; var hi = written - 1
            if (targetUs <= oldestT) hi = first
            else while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (ringTimeUs[(mid % RING).toInt()] <= targetUs) lo = mid else hi = mid - 1
            }
            val a = (hi % RING).toInt()
            val bIdx = if (hi + 1 < written) ((hi + 1) % RING).toInt() else a
            val ta = ringTimeUs[a]; val tb = ringTimeUs[bIdx]
            val f = if (tb > ta) ((targetUs - ta).toFloat() / (tb - ta)).coerceIn(0f, 1f) else 0f
            val ao = a * BANDS; val bo = bIdx * BANDS
            for (i in 0 until BANDS) outBands[i] = ringBands[ao + i] + (ringBands[bo + i] - ringBands[ao + i]) * f
            System.arraycopy(ringWave, (if (f < 0.5f) a else bIdx) * WAVE, outWave, 0, WAVE)
            return true
        }
    }

    /** Media time of the newest analysed frame, or null if none. */
    fun newestTimeUs(): Long? = synchronized(lock) {
        if (written == 0L) null else ringTimeUs[((written - 1) % RING).toInt()]
    }

    /** Fallback when the media-time mapping is unavailable: newest frame. */
    fun sampleLatest(outBands: FloatArray, outWave: FloatArray): Boolean {
        synchronized(lock) {
            if (written == 0L) return false
            val s = ((written - 1) % RING).toInt()
            System.arraycopy(ringBands, s * BANDS, outBands, 0, BANDS)
            System.arraycopy(ringWave, s * WAVE, outWave, 0, WAVE)
            return true
        }
    }

    /** In-place iterative radix-2 FFT with pre-computed twiddles (no trig, no allocation per call). */
    fun fftInPlace(re: FloatArray, im: FloatArray, cosT: FloatArray, sinT: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2
            val tStep = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val wr = cosT[k * tStep]; val wi = sinT[k * tStep]
                    val p = i + k; val q = p + half
                    val xr = re[q] * wr - im[q] * wi
                    val xi = re[q] * wi + im[q] * wr
                    re[q] = re[p] - xr; im[q] = im[p] - xi
                    re[p] += xr; im[p] += xi
                }
                i += len
            }
            len = len shl 1
        }
    }

    // ---- test hooks (JVM unit tests feed PCM directly) ----
    internal fun testConfigure(rate: Int, ch: Int) { sampleRate = rate; channels = ch; encoding = C.ENCODING_PCM_16BIT }
    internal fun testFeed(pcm16: ByteBuffer) = analyze(pcm16)
}
