package pl.vashats.tranceamp

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSystemClock
import pl.vashats.tranceamp.data.Track
import pl.vashats.tranceamp.gen.GenerationManager
import pl.vashats.tranceamp.playback.Spectrum
import pl.vashats.tranceamp.ui.LcdTextView
import pl.vashats.tranceamp.ui.MainActivity
import pl.vashats.tranceamp.ui.PlaylistAdapter
import pl.vashats.tranceamp.ui.SpectrumView
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration

/**
 * Renders the real TranceAmp 1.1 MainActivity (real layout, fonts, custom views, real bundled playlist) with
 * Robolectric native graphics for the store listing. There is no audio output under Robolectric, so the
 * "now playing" widgets are set the way onPlayerChanged() would set them, and the analyzer is fed with
 * real PCM decoded from the bundled tracks (test resources shots/{name}.raw, 44.1 kHz mono s16le).
 *
 * Run: SCREENSHOTS=1 SHOT_DIR=store/screenshots/en ./gradlew :app:testReleaseUnitTest --tests '*ScreenshotTest.en*'
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ScreenshotTest {
    private val outDir get() = File(System.getenv("SHOT_DIR")?.ifEmpty { null } ?: "/tmp/tranceamp-shots").apply { mkdirs() }

    private fun clock(ms: Long) = ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun loadPcm(name: String): ByteBuffer {
        val bytes = javaClass.classLoader!!.getResourceAsStream("shots/$name.raw")!!.readBytes()
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun save(bmp: Bitmap, name: String) {
        val out = Bitmap.createScaledBitmap(bmp, 1080, 2160, true)
        File(outDir, name).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun render(root: View, dialog: Dialog? = null): Bitmap {
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        root.draw(c)
        if (dialog != null) {
            c.drawColor(Color.argb(150, 0, 0, 0))
            val d = dialog.window!!.decorView
            val w = (root.width * 0.88f).toInt()
            d.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((root.height * 0.85f).toInt(), View.MeasureSpec.AT_MOST))
            d.layout(0, 0, d.measuredWidth, d.measuredHeight)
            c.save()
            c.translate((root.width - d.measuredWidth) / 2f, (root.height - d.measuredHeight) / 2f)
            d.draw(c)
            c.restore()
        }
        return bmp
    }

    /** Puts the UI into "playing [t] at [posMs]" exactly like MainActivity.onPlayerChanged()/tick() do. */
    private fun nowPlaying(act: MainActivity, t: Track, posMs: Long, pcm: String, mode: Int) {
        val lib = (act.application as TranceApp).library
        val idx = lib.tracks.value.indexOf(t) + 1
        act.findViewById<LcdTextView>(R.id.ticker).text = "$idx. ${t.title} (${PlaylistAdapter.fmt(t.durationMs)})"
        act.findViewById<TextView>(R.id.infoText).text = act.getString(R.string.info_bundled, t.bpm, act.getString(
            act.resources.getIdentifier("style_${t.style}", "string", act.packageName)))
        act.findViewById<TextView>(R.id.stateText).setText(R.string.state_playing)
        act.findViewById<TextView>(R.id.timeText).text = "%02d:%02d".format(posMs / 60000, posMs / 1000 % 60)
        act.findViewById<SeekBar>(R.id.seek).progress = (posMs * 1000 / t.durationMs).toInt()
        act.findViewById<ImageButton>(R.id.btnPlay).setImageResource(R.drawable.ic_pause)
        (act.findViewById<RecyclerView>(R.id.playlist).adapter as PlaylistAdapter).currentId = t.id

        // real audio through the real analyzer, then animate the view on simulated vsync
        val startUs = (posMs - 1000) * 1000
        Spectrum.testConfigure(44100, 1)
        Spectrum.resetStream(startUs)
        Spectrum.testFeed(loadPcm(pcm))
        var pos = posMs - 700
        Spectrum.positionMs = { pos }
        Spectrum.isPlaying = { true }
        val sv = act.findViewById<SpectrumView>(R.id.spectrum)
        sv.mode = mode
        repeat(40) { pos += 16; sv.step(1f / 60); clock(16) }
        Spectrum.positionMs = null; Spectrum.isPlaying = null
        idle()
    }

    private fun track(act: MainActivity, name: String) =
        (act.application as TranceApp).library.tracks.value.first { it.id == "bundled-$name" }

    private fun shoot(prefix: String) {
        // no real audio under Robolectric: the media session can't bind, the activity shows the UI without a controller
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        shadowOf(app).declareComponentUnbindable(android.content.ComponentName(app, pl.vashats.tranceamp.playback.PlaybackService::class.java))
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            sc.onActivity { act ->
                idle()
                val root = act.findViewById<View>(R.id.root)
                repeat(10) { clock(40); idle() }

                nowPlaying(act, track(act, "crystal_horizon"), 71_000, "crystal_horizon", 0)
                save(render(root), "1-$prefix-playing-spectrum.png")

                nowPlaying(act, track(act, "neon_cathedral"), 96_000, "neon_cathedral", 1)
                save(render(root), "2-$prefix-oscilloscope.png")

                // generation in progress (real renderGeneration on a real state object)
                nowPlaying(act, track(act, "halcyon_drive"), 61_000, "halcyon_drive", 0)
                val m = MainActivity::class.java.getDeclaredMethod("renderGeneration", GenerationManager.State::class.java)
                m.isAccessible = true
                m.invoke(act, GenerationManager.State.Generating(System.currentTimeMillis() - 38_000, 75.0))
                // capture before the activity's 500 ms refresher re-renders the real (idle) generator state
                root.measure(View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY))
                root.layout(root.left, root.top, root.right, root.bottom)
                save(render(root), "3-$prefix-generating.png")
                m.invoke(act, GenerationManager.State.Idle); idle()

                // long-press options of a built-in track (remove from list / report / details)
                nowPlaying(act, track(act, "solstice_over_ibiza"), 81_000, "solstice_over_ibiza", 0)
                val rv = act.findViewById<RecyclerView>(R.id.playlist)
                rv.findViewHolderForAdapterPosition(1)!!.itemView.performLongClick(); idle()
                save(render(root, ShadowDialog.getLatestDialog()), "4-$prefix-track-options.png")
                ShadowDialog.getLatestDialog().dismiss(); idle()

                // report dialog (Google Play AI-content reporting)
                rv.findViewHolderForAdapterPosition(1)!!.itemView.performLongClick(); idle()
                val opts = ShadowDialog.getLatestDialog() as android.app.AlertDialog
                opts.listView.performItemClick(null, 1, 1); idle()
                save(render(root, ShadowDialog.getLatestDialog()), "5-$prefix-report-track.png")
                ShadowDialog.getLatestDialog().dismiss(); idle()

                // settings with "Restore built-in tracks" after removing one
                (act.application as TranceApp).library.removeBundled("bundled-midnight_meridian"); idle()
                nowPlaying(act, track(act, "crystal_horizon"), 74_000, "crystal_horizon", 0)
                act.findViewById<View>(R.id.btnSettings).performClick(); idle()
                save(render(root, ShadowDialog.getLatestDialog()), "6-$prefix-settings-restore.png")
                ShadowDialog.getLatestDialog().dismiss(); idle()
            }
        }
    }

    /** Play Store icon: the real adaptive launcher icon layers (108dp canvas, full bleed) at 512x512. */
    @Test @Config(qualifiers = "en-w432dp-h864dp-400dpi")
    fun storeIcon() {
        assumeTrue(System.getenv("SCREENSHOTS") == "1")
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        for (id in intArrayOf(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground)) {
            val d = ctx.getDrawable(id)!!
            d.setBounds(0, 0, 512, 512); d.draw(c)
        }
        File(outDir, "icon-512.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "en-w432dp-h864dp-400dpi")
    fun enStoreScreenshots() {
        assumeTrue(System.getenv("SCREENSHOTS") == "1")
        shoot("en")
    }

    @Test @Config(qualifiers = "pl-w432dp-h864dp-400dpi")
    fun plStoreScreenshots() {
        assumeTrue(System.getenv("SCREENSHOTS") == "1")
        shoot("pl")
    }
}
