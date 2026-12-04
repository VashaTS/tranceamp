package pl.vashats.tranceamp.ui

import android.Manifest
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.launch
import pl.vashats.tranceamp.R
import pl.vashats.tranceamp.TranceApp
import pl.vashats.tranceamp.data.Track
import pl.vashats.tranceamp.gen.GenerationManager
import pl.vashats.tranceamp.gen.GradioProtocol
import pl.vashats.tranceamp.gen.TranceStyle
import pl.vashats.tranceamp.playback.MediaItems
import pl.vashats.tranceamp.playback.PlaybackService

class MainActivity : ComponentActivity() {
    companion object {
        const val REPORT_EMAIL = "sajmon313@gmail.com"
        const val REPORT_ISSUE_URL = "https://github.com/VashaTS/tranceamp/issues/new"
    }

    private val app get() = application as TranceApp
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val handler = Handler(Looper.getMainLooper())
    private var userSeeking = false
    private var showRemaining = false

    private lateinit var timeText: TextView
    private lateinit var stateText: TextView
    private lateinit var ticker: LcdTextView
    private lateinit var infoText: TextView
    private lateinit var modeText: TextView
    private lateinit var seek: SeekBar
    private lateinit var btnPlay: ImageButton
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnRepeat: ImageButton
    private lateinit var spectrum: SpectrumView
    private lateinit var styleText: TextView
    private lateinit var lenText: TextView
    private lateinit var btnGenerate: Button
    private lateinit var genBox: View
    private lateinit var genStatus: LcdTextView
    private lateinit var genAction: TextView
    private lateinit var genProgress: ProgressBar
    private lateinit var playlistTotal: TextView
    private lateinit var adapter: PlaylistAdapter
    private lateinit var playlistView: RecyclerView

    private val styles = TranceStyle.entries
    private val lengths = intArrayOf(90, 120, 150, 180)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(left = bars.left + dp(8), right = bars.right + dp(8), top = bars.top, bottom = bars.bottom)
            insets
        }

        timeText = findViewById(R.id.timeText)
        stateText = findViewById(R.id.stateText)
        ticker = findViewById(R.id.ticker)
        infoText = findViewById(R.id.infoText)
        modeText = findViewById(R.id.modeText)
        seek = findViewById(R.id.seek)
        btnPlay = findViewById(R.id.btnPlay)
        btnShuffle = findViewById(R.id.btnShuffle)
        btnRepeat = findViewById(R.id.btnRepeat)
        spectrum = findViewById(R.id.spectrum)
        styleText = findViewById(R.id.styleText)
        lenText = findViewById(R.id.lenText)
        btnGenerate = findViewById(R.id.btnGenerate)
        genBox = findViewById(R.id.genStatusBox)
        genStatus = findViewById(R.id.genStatus)
        genAction = findViewById(R.id.genAction)
        genProgress = findViewById(R.id.genProgress)
        playlistTotal = findViewById(R.id.playlistTotal)
        playlistView = findViewById(R.id.playlist)

        ticker.text = getString(R.string.empty_ticker)
        genStatus.setTextSizeSp(18f)

        lateinit var touchHelper: ItemTouchHelper
        adapter = PlaylistAdapter(::playTrack, ::trackOptions, ::styleLabel) { touchHelper.startDrag(it) }
        playlistView.layoutManager = LinearLayoutManager(this)
        playlistView.adapter = adapter
        touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            private var moved = false
            override fun isLongPressDragEnabled() = false // drag starts from the ≡ handle; long-press opens options
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                adapter.moveLive(vh.bindingAdapterPosition, target.bindingAdapterPosition)
                moved = true
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}
            override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(vh, actionState)
                vh?.itemView?.alpha = if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) 0.75f else 1f
            }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                vh.itemView.alpha = 1f
                if (moved) {
                    moved = false
                    app.library.reorder(adapter.items.map { it.id }) // persists; flow -> syncPlaylist moves player items
                    adapter.renumber()
                }
            }
        })
        touchHelper.attachToRecyclerView(playlistView)

        spectrum.mode = app.prefs.visualizerMode
        updateModeText()
        spectrum.setOnClickListener {
            spectrum.mode = spectrum.mode + 1
            app.prefs.visualizerMode = spectrum.mode
            updateModeText()
        }
        timeText.setOnClickListener { showRemaining = !showRemaining; tick() }

        findViewById<ImageButton>(R.id.btnPrev).setOnClickListener { controller?.seekToPrevious() }
        findViewById<ImageButton>(R.id.btnNext).setOnClickListener { controller?.seekToNext() }
        findViewById<ImageButton>(R.id.btnStop).setOnClickListener { controller?.run { pause(); seekTo(0) } }
        btnPlay.setOnClickListener { togglePlay() }
        btnShuffle.setOnClickListener {
            controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled; app.prefs.shuffle = it.shuffleModeEnabled }
            updateToggles()
        }
        btnRepeat.setOnClickListener {
            controller?.let {
                it.repeatMode = if (it.repeatMode == Player.REPEAT_MODE_OFF) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
                app.prefs.repeatAll = it.repeatMode != Player.REPEAT_MODE_OFF
            }
            updateToggles()
        }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener { showSettings() }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) controller?.let { c ->
                    val d = c.duration.takeIf { it > 0 } ?: return
                    timeText.text = fmtTime(d * progress / 1000)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(sb: SeekBar) {
                userSeeking = false
                controller?.let { c -> if (c.duration > 0) c.seekTo(c.duration * sb.progress / 1000) }
            }
        })

        findViewById<ImageButton>(R.id.stylePrev).setOnClickListener { cycleStyle(-1) }
        findViewById<ImageButton>(R.id.styleNext).setOnClickListener { cycleStyle(1) }
        styleText.setOnClickListener { cycleStyle(1) }
        findViewById<ImageButton>(R.id.lenPrev).setOnClickListener { cycleLen(-1) }
        findViewById<ImageButton>(R.id.lenNext).setOnClickListener { cycleLen(1) }
        lenText.setOnClickListener { cycleLen(1) }
        updateGeneratorLabels()
        btnGenerate.setOnClickListener {
            app.generation.start(styles[app.prefs.styleIndex.mod(styles.size)], lengths[app.prefs.durationIndex.mod(lengths.size)])
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { app.library.tracks.collect { onTracks(it) } }
                launch { app.generation.state.collect { renderGeneration(it) } }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val f = MediaController.Builder(this, token).buildAsync()
        controllerFuture = f
        f.addListener({
            val c = runCatching { f.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(playerListener)
            syncPlaylist(app.library.tracks.value)
            onPlayerChanged()
        }, MoreExecutors.directExecutor())
        handler.post(ticker250)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker250)
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onStop()
    }

    private val ticker250 = object : Runnable {
        override fun run() { tick(); handler.postDelayed(this, 250) }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { onPlayerChanged() }
    }

    // ---- playlist ----

    private fun onTracks(tracks: List<Track>) {
        adapter.items = tracks
        val total = tracks.sumOf { it.durationMs }
        playlistTotal.text = getString(R.string.playlist_total, tracks.size, fmtLong(total))
        syncPlaylist(tracks)
        onPlayerChanged()
    }

    /** Applies library changes to the player incrementally so the current song never restarts. */
    private fun syncPlaylist(tracks: List<Track>) {
        val c = controller ?: return
        val lib = app.library
        if (c.mediaItemCount == 0) {
            if (tracks.isEmpty()) return
            val start = tracks.indexOfFirst { it.id == lib.lastTrack }.coerceAtLeast(0)
            c.setMediaItems(tracks.map { MediaItems.build(lib, it) }, start, 0L)
            c.prepare()
            return
        }
        val want = tracks.map { it.id }.toSet()
        for (i in c.mediaItemCount - 1 downTo 0) if (c.getMediaItemAt(i).mediaId !in want) c.removeMediaItem(i)
        tracks.forEachIndexed { i, t ->
            val item: MediaItem = MediaItems.build(lib, t)
            if (i < c.mediaItemCount && c.getMediaItemAt(i).mediaId == t.id) {
                if (c.getMediaItemAt(i).mediaMetadata.title?.toString() != t.title) c.replaceMediaItem(i, item)
            } else {
                val from = (i until c.mediaItemCount).firstOrNull { c.getMediaItemAt(it).mediaId == t.id }
                if (from != null) c.moveMediaItem(from, i) else c.addMediaItem(i, item)
            }
        }
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
    }

    private fun playTrack(t: Track) {
        val c = controller ?: return
        askNotificationPermission()
        val idx = (0 until c.mediaItemCount).firstOrNull { c.getMediaItemAt(it).mediaId == t.id } ?: return
        c.seekTo(idx, 0L)
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        c.play()
    }

    private fun togglePlay() {
        val c = controller ?: return
        askNotificationPermission()
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(0, 0L)
            c.play()
        }
    }

    private fun currentTrack(): Track? {
        val id = controller?.currentMediaItem?.mediaId ?: return null
        return app.library.tracks.value.firstOrNull { it.id == id }
    }

    private fun onPlayerChanged() {
        val c = controller
        val t = currentTrack()
        adapter.currentId = t?.id
        if (t != null) {
            val idx = app.library.tracks.value.indexOf(t) + 1
            ticker.text = "$idx. ${t.title} (${PlaylistAdapter.fmt(t.durationMs)})"
            infoText.text = getString(if (t.bundled) R.string.info_bundled else R.string.info_generated, t.bpm, styleLabel(t.style))
            app.library.setLastTrack(t.id)
        }
        stateText.setText(when {
            c == null -> R.string.state_stopped
            c.isPlaying -> R.string.state_playing
            c.playbackState == Player.STATE_BUFFERING && c.playWhenReady -> R.string.state_buffering
            c.playWhenReady.not() && c.currentPosition > 0 -> R.string.state_paused
            else -> R.string.state_stopped
        })
        btnPlay.setImageResource(if (c?.isPlaying == true) R.drawable.ic_pause else R.drawable.ic_play)
        spectrum.kick() // starts the vsync loop; it stops by itself once paused and decayed
        updateToggles()
        tick()
    }

    private fun tick() {
        val c = controller ?: return
        val pos = c.currentPosition.coerceAtLeast(0)
        val dur = c.duration
        if (!userSeeking) {
            timeText.text = if (showRemaining && dur > 0) "-" + fmtTime(dur - pos) else fmtTime(pos)
            seek.progress = if (dur > 0) (pos * 1000 / dur).toInt() else 0
        }
    }

    private fun updateToggles() {
        val c = controller
        btnShuffle.isActivated = c?.shuffleModeEnabled == true
        btnRepeat.isActivated = c != null && c.repeatMode != Player.REPEAT_MODE_OFF
        btnShuffle.alpha = if (btnShuffle.isActivated) 1f else 0.75f
        btnRepeat.alpha = if (btnRepeat.isActivated) 1f else 0.75f
    }

    private fun updateModeText() {
        modeText.setText(if (spectrum.mode == 0) R.string.mode_bars else R.string.mode_scope)
    }

    private fun trackOptions(t: Track) {
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        fun add(label: Int, a: () -> Unit) { labels.add(getString(label)); actions.add(a) }
        if (t.bundled) {
            add(R.string.remove_from_list) { confirmRemove(t) }
        } else {
            add(R.string.rename) { renameDialog(t) }
            add(R.string.delete_file) { confirmRemove(t) }
        }
        add(R.string.report_track) { reportTrack(t) }
        add(R.string.details) {
            AlertDialog.Builder(this)
                .setTitle(t.title)
                .setMessage(getString(R.string.details_fmt, styleLabel(t.style), t.bpm, t.seed, t.model, t.prompt))
                .setPositiveButton(R.string.ok, null)
                .show()
        }
        AlertDialog.Builder(this)
            .setTitle(t.title)
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    /** Built-in: hide from the list (restorable). Generated: delete the audio file for good. */
    private fun confirmRemove(t: Track) {
        AlertDialog.Builder(this)
            .setMessage(getString(if (t.bundled) R.string.remove_builtin_confirm else R.string.delete_file_confirm, t.title))
            .setPositiveButton(if (t.bundled) R.string.remove else R.string.delete) { _, _ ->
                if (t.bundled) app.library.removeBundled(t.id) else app.library.delete(t.id)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Google Play AI-generated content policy: in-app way to report offensive output. */
    private fun reportTrack(t: Track) {
        val subject = getString(R.string.report_subject, t.title)
        val body = getString(R.string.report_body, t.title, t.id, t.bundled.toString(), t.style, t.seed, t.model, t.prompt) +
            "\nTranceAmp ${pl.vashats.tranceamp.BuildConfig.VERSION_NAME} (${pl.vashats.tranceamp.BuildConfig.VERSION_CODE}), Android ${Build.VERSION.RELEASE}"
        fun launch(i: Intent) {
            try { startActivity(i) } catch (_: android.content.ActivityNotFoundException) {
                Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
            }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.report_title)
            .setMessage(R.string.report_message)
            .setPositiveButton(R.string.report_email) { _, _ ->
                launch(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                    putExtra(Intent.EXTRA_EMAIL, arrayOf(REPORT_EMAIL))
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, body)
                })
            }
            .setNeutralButton(R.string.report_github) { _, _ ->
                launch(Intent(Intent.ACTION_VIEW, Uri.parse(REPORT_ISSUE_URL).buildUpon()
                    .appendQueryParameter("title", subject)
                    .appendQueryParameter("body", body)
                    .appendQueryParameter("labels", "track-report")
                    .build()))
            }
            .setNegativeButton(if (t.bundled) R.string.remove_from_list else R.string.delete_file) { _, _ -> confirmRemove(t) }
            .show()
    }

    private fun renameDialog(t: Track) {
        val input = EditText(this).apply {
            setText(t.title); setSelectAllOnFocus(true); setSingleLine()
            setTextColor(getColor(R.color.lcd_green)); setBackgroundResource(R.drawable.bg_lcd)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val box = android.widget.FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        AlertDialog.Builder(this)
            .setTitle(R.string.rename)
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ -> app.library.rename(t.id, input.text.toString()) }
            .setNegativeButton(R.string.cancel, null)
            .show()
        input.requestFocus()
    }

    // ---- generator ----

    private fun styleLabel(name: String): String = getString(when (name) {
        "UPLIFTING" -> R.string.style_UPLIFTING
        "PROGRESSIVE" -> R.string.style_PROGRESSIVE
        "PSY" -> R.string.style_PSY
        "TECH" -> R.string.style_TECH
        "MELODIC" -> R.string.style_MELODIC
        else -> R.string.style_UPLIFTING
    })

    private fun cycleStyle(d: Int) { app.prefs.styleIndex = (app.prefs.styleIndex + d).mod(styles.size); updateGeneratorLabels() }
    private fun cycleLen(d: Int) { app.prefs.durationIndex = (app.prefs.durationIndex + d).mod(lengths.size); updateGeneratorLabels() }

    private fun updateGeneratorLabels() {
        styleText.text = getString(R.string.style_fmt, styleLabel(styles[app.prefs.styleIndex.mod(styles.size)].name))
        lenText.text = getString(R.string.len_fmt, PlaylistAdapter.fmt(lengths[app.prefs.durationIndex.mod(lengths.size)] * 1000L))
    }

    private val genAnim = object : Runnable {
        override fun run() { renderGeneration(app.generation.state.value); handler.postDelayed(this, 500) }
    }

    private fun renderGeneration(s: GenerationManager.State) {
        handler.removeCallbacks(genAnim)
        val busy = s !is GenerationManager.State.Idle && s !is GenerationManager.State.Done && s !is GenerationManager.State.Failed
        btnGenerate.isEnabled = !busy
        genBox.visibility = if (s is GenerationManager.State.Idle) View.GONE else View.VISIBLE
        genStatus.color = getColor(if (s is GenerationManager.State.Failed) R.color.lcd_amber else R.color.lcd_green)
        genProgress.visibility = if (busy) View.VISIBLE else View.GONE
        when (s) {
            is GenerationManager.State.Idle -> {}
            is GenerationManager.State.Connecting -> {
                genStatus.text = getString(R.string.gen_connecting); genProgress.progress = 30
            }
            is GenerationManager.State.Queued -> {
                genStatus.text = if (s.etaSec != null) getString(R.string.gen_queued, s.rank + 1, s.size, fmtTime((s.etaSec * 1000).toLong()))
                else getString(R.string.gen_queued_noeta, s.rank + 1, s.size)
                genProgress.progress = 60
            }
            is GenerationManager.State.Generating -> {
                val elapsed = System.currentTimeMillis() - s.startedAt
                genStatus.text = getString(R.string.gen_running, fmtTime(elapsed))
                val eta = (s.etaSec ?: 60.0) * 1000
                genProgress.progress = (100 + 800 * (elapsed / (elapsed + eta))).toInt().coerceAtMost(950)
                handler.postDelayed(genAnim, 500)
            }
            is GenerationManager.State.Downloading -> {
                genStatus.text = getString(R.string.gen_downloading, s.percent); genProgress.progress = 900 + s.percent
            }
            is GenerationManager.State.Encoding -> { genStatus.text = getString(R.string.gen_encoding); genProgress.progress = 990 }
            is GenerationManager.State.Done -> genStatus.text = getString(R.string.gen_done, s.track.title)
            is GenerationManager.State.Failed -> genStatus.text = errorText(s)
        }
        genAction.text = when {
            busy -> getString(R.string.gen_cancel)
            s is GenerationManager.State.Done -> getString(R.string.gen_play)
            s is GenerationManager.State.Failed && s.kind == GradioProtocol.ErrorKind.QUOTA && app.prefs.hfToken == null -> getString(R.string.gen_token)
            else -> getString(R.string.gen_close)
        }
        genAction.setOnClickListener {
            when {
                busy -> app.generation.cancel()
                s is GenerationManager.State.Done -> { playTrack(s.track); app.generation.dismiss() }
                s is GenerationManager.State.Failed && s.kind == GradioProtocol.ErrorKind.QUOTA && app.prefs.hfToken == null -> showSettings()
                else -> app.generation.dismiss()
            }
        }
    }

    private fun errorText(s: GenerationManager.State.Failed): String {
        val retry = s.retryIn?.let { getString(R.string.err_retry_in, it) } ?: ""
        return when (s.kind) {
            GradioProtocol.ErrorKind.OFFLINE -> getString(R.string.err_offline)
            GradioProtocol.ErrorKind.QUOTA -> if (app.prefs.hfToken == null) getString(R.string.err_quota, retry) else getString(R.string.err_quota_token, retry)
            GradioProtocol.ErrorKind.BUSY -> getString(R.string.err_busy)
            GradioProtocol.ErrorKind.API_CHANGED -> getString(R.string.err_api, s.message.take(60))
            GradioProtocol.ErrorKind.CANCELLED -> getString(R.string.err_cancelled)
            GradioProtocol.ErrorKind.SERVER -> getString(R.string.err_server, s.message.take(80))
        }
    }

    // ---- settings ----

    private fun showSettings() {
        val v = layoutInflater.inflate(R.layout.dialog_settings, null)
        val input = v.findViewById<EditText>(R.id.tokenInput)
        input.setText(app.prefs.hfToken ?: "")
        v.findViewById<TextView>(R.id.tokenLink).setOnClickListener {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/settings/tokens"))) }
        }
        val restoreInfo = v.findViewById<TextView>(R.id.restoreInfo)
        val restoreBtn = v.findViewById<Button>(R.id.btnRestore)
        fun refreshRestore() {
            val n = app.library.hiddenBundledCount
            restoreInfo.text = if (n > 0) getString(R.string.restore_info, n) else getString(R.string.restore_info_none)
            restoreBtn.isEnabled = n > 0
            restoreBtn.alpha = if (n > 0) 1f else 0.5f
        }
        refreshRestore()
        restoreBtn.setOnClickListener {
            val n = app.library.restoreBundled()
            Toast.makeText(this, getString(R.string.restored_n, n), Toast.LENGTH_SHORT).show()
            refreshRestore()
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.settings)
            .setView(v)
            .setPositiveButton(R.string.save) { _, _ ->
                app.prefs.hfToken = input.text.toString().trim().ifEmpty { null }
                renderGeneration(app.generation.state.value)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !getSharedPreferences("tranceamp", MODE_PRIVATE).getBoolean("asked_notif", false)
        ) {
            getSharedPreferences("tranceamp", MODE_PRIVATE).edit().putBoolean("asked_notif", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun fmtTime(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%02d:%02d".format(s / 60 % 100, s % 60)
    }

    private fun fmtLong(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
