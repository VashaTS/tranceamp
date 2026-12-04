package pl.vashats.tranceamp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.vashats.tranceamp.playback.Spectrum
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class SpectrumTest {
    private fun tone(freq: Double, seconds: Double, rate: Int = 44100): ByteBuffer {
        val n = (seconds * rate).toInt()
        val b = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) b.putShort((sin(2 * PI * freq * i / rate) * 16000).toInt().toShort())
        b.flip(); return b
    }

    private fun loudest(bands: FloatArray) = bands.indices.maxBy { bands[it] }

    @Test fun framesAreTimestampedInMediaTimeAndLookedUpByPosition() {
        Spectrum.testConfigure(44100, 1)
        Spectrum.resetStream(10_000_000) // stream starts at media time 10 s (e.g. after a seek)
        // feed in big bursts like ExoPlayer does: 1 s of 200 Hz, then 1 s of 5 kHz
        Spectrum.testFeed(tone(200.0, 1.0))
        Spectrum.testFeed(tone(5000.0, 1.0))
        val bands = FloatArray(Spectrum.BANDS); val wave = FloatArray(Spectrum.WAVE)

        assertTrue(Spectrum.sampleAt(10_400_000, bands, wave))
        val low = loudest(bands)
        assertTrue(Spectrum.sampleAt(11_500_000, bands, wave))
        val high = loudest(bands)
        assertTrue("200 Hz band $low should be below 5 kHz band $high", low < high - 5)

        // the newest frame is ~2 s of media in: what the old "draw newest" code showed regardless of position
        val newest = Spectrum.newestTimeUs()!!
        assertTrue(newest in 11_900_000..12_000_000)
        // positions far outside the analysed window are rejected (caller re-anchors / falls back)
        assertFalse(Spectrum.sampleAt(30_000_000, bands, wave))
        assertFalse(Spectrum.sampleAt(1_000_000, bands, wave))
    }

    @Test fun interpolatesBetweenFramesAcrossTheTransition() {
        Spectrum.testConfigure(44100, 1)
        Spectrum.resetStream(0)
        Spectrum.testFeed(tone(200.0, 1.0))
        Spectrum.testFeed(tone(5000.0, 1.0))
        val bands = FloatArray(Spectrum.BANDS); val wave = FloatArray(Spectrum.WAVE)
        Spectrum.sampleAt(500_000, bands, wave); val before = bands.clone()
        Spectrum.sampleAt(1_500_000, bands, wave); val after = bands.clone()
        val hb = loudest(after)
        // walking through the transition in 1 ms steps (sub-frame), the 5 kHz band rises monotonically-ish and never jumps
        var prev = before[hb]; var maxJump = 0f
        var t = 950_000L
        while (t <= 1_050_000L) {
            Spectrum.sampleAt(t, bands, wave)
            maxJump = maxOf(maxJump, kotlin.math.abs(bands[hb] - prev)); prev = bands[hb]
            t += 1_000
        }
        assertTrue("max per-ms jump $maxJump", maxJump < 0.25f)
    }

    @Test fun flushResetsTheRing() {
        Spectrum.testConfigure(44100, 1)
        Spectrum.resetStream(0)
        Spectrum.testFeed(tone(440.0, 0.5))
        val g = Spectrum.generation
        Spectrum.resetStream(60_000_000)
        assertEquals(g + 1, Spectrum.generation)
        val bands = FloatArray(Spectrum.BANDS); val wave = FloatArray(Spectrum.WAVE)
        assertFalse(Spectrum.sampleAt(250_000, bands, wave))
        assertFalse(Spectrum.sampleLatest(bands, wave))
    }

    @Test fun fftMatchesNaiveDft() {
        val n = 64
        val cosT = FloatArray(n / 2) { cos(-2 * PI * it / n).toFloat() }
        val sinT = FloatArray(n / 2) { sin(-2 * PI * it / n).toFloat() }
        val x = FloatArray(n) { (sin(it * 0.7) + 0.3 * cos(it * 2.1)).toFloat() }
        val re = x.clone(); val im = FloatArray(n)
        Spectrum.fftInPlace(re, im, cosT, sinT)
        for (k in 0 until n) {
            var r = 0.0; var i = 0.0
            for (t in 0 until n) { r += x[t] * cos(-2 * PI * k * t / n); i += x[t] * sin(-2 * PI * k * t / n) }
            assertEquals(r, re[k].toDouble(), 1e-3); assertEquals(i, im[k].toDouble(), 1e-3)
        }
    }
}
