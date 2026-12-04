package pl.vashats.tranceamp.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Taps decoded PCM inside ExoPlayer (no RECORD_AUDIO permission needed, unlike android.media.audiofx.Visualizer),
 * computes a 1024-point FFT and publishes log-spaced band levels plus a short waveform for the scope.
 */
object Spectrum {
    const val BANDS = 24
    private const val N = 1024

    @Volatile var bands = FloatArray(BANDS); private set
    @Volatile var wave = FloatArray(256); private set
    @Volatile var updatedAt = 0L; private set

    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
    private val buf = FloatArray(N)
    private var fill = 0
    private var sampleRate = 44100
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private val re = FloatArray(N)
    private val im = FloatArray(N)

    @OptIn(UnstableApi::class)
    val sink = object : TeeAudioProcessor.AudioBufferSink {
        override fun flush(sampleRateHz: Int, channelCount: Int, enc: Int) {
            sampleRate = sampleRateHz; channels = max(1, channelCount); encoding = enc; fill = 0
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            when (encoding) {
                C.ENCODING_PCM_16BIT -> {
                    val frameBytes = 2 * channels
                    while (b.remaining() >= frameBytes) {
                        var s = 0f
                        for (c in 0 until channels) s += b.short / 32768f
                        push(s / channels)
                    }
                }
                C.ENCODING_PCM_FLOAT -> {
                    val frameBytes = 4 * channels
                    while (b.remaining() >= frameBytes) {
                        var s = 0f
                        for (c in 0 until channels) s += b.float
                        push(s / channels)
                    }
                }
                else -> {}
            }
        }
    }

    private fun push(s: Float) {
        buf[fill++] = s
        if (fill == N) {
            analyze()
            // 50% overlap
            System.arraycopy(buf, N / 2, buf, 0, N / 2)
            fill = N / 2
        }
    }

    private fun analyze() {
        for (i in 0 until N) { re[i] = buf[i] * window[i]; im[i] = 0f }
        fft(re, im)
        val out = FloatArray(BANDS)
        val nyq = sampleRate / 2.0
        val fMin = 40.0; val fMax = min(16000.0, nyq)
        for (b in 0 until BANDS) {
            val lo = fMin * (fMax / fMin).pow(b.toDouble() / BANDS)
            val hi = fMin * (fMax / fMin).pow((b + 1).toDouble() / BANDS)
            val i0 = max(1, (lo / nyq * (N / 2)).toInt())
            val i1 = max(i0 + 1, (hi / nyq * (N / 2)).toInt())
            var peak = 0f
            for (i in i0 until min(i1, N / 2)) peak = max(peak, hypot(re[i], im[i]))
            val db = 20 * log10(peak / (N / 4f) + 1e-6f)          // ~0 dB for a full-scale sine
            out[b] = ((db + 60f) / 60f).coerceIn(0f, 1f)           // map -60..0 dB to 0..1
        }
        val w = FloatArray(256)
        for (i in 0 until 256) w[i] = buf[i * (N / 256)]
        bands = out; wave = w; updatedAt = System.currentTimeMillis()
    }

    /** In-place iterative radix-2 FFT. */
    fun fft(re: FloatArray, im: FloatArray) {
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
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val xr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val xi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + xr; im[i + k] = ui + xi
                    re[i + k + len / 2] = ur - xr; im[i + k + len / 2] = ui - xi
                    val ncr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
