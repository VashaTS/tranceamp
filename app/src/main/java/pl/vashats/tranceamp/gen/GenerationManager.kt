package pl.vashats.tranceamp.gen

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import pl.vashats.tranceamp.data.Library
import pl.vashats.tranceamp.data.Prefs
import pl.vashats.tranceamp.data.Track
import java.io.File
import kotlin.random.Random

/** App-scoped generation state machine; survives activity recreation. */
class GenerationManager(private val context: Context, private val library: Library, private val prefs: Prefs) {

    sealed class State {
        object Idle : State()
        object Connecting : State()
        data class Queued(val rank: Int, val size: Int, val etaSec: Double?) : State()
        data class Generating(val startedAt: Long, val etaSec: Double?) : State()
        data class Downloading(val percent: Int) : State()
        object Encoding : State()
        data class Done(val track: Track) : State()
        data class Failed(val kind: GradioProtocol.ErrorKind, val message: String, val retryIn: String?) : State()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null
    @Volatile private var generator: TrackGenerator? = null

    val busy: Boolean get() = job?.isActive == true

    fun dismiss() { if (!busy) _state.value = State.Idle }

    fun cancel() {
        generator?.cancel()
        job?.cancel()
        _state.value = State.Failed(GradioProtocol.ErrorKind.CANCELLED, "Cancelled", null)
    }

    fun start(style: TranceStyle, durationSec: Int) {
        if (busy) return
        if (!isOnline()) {
            _state.value = State.Failed(GradioProtocol.ErrorKind.OFFLINE, "No internet connection", null)
            return
        }
        job = scope.launch {
            val seed = Random.nextLong(1, 4_000_000_000L)
            val (prompt, bpm, key) = TranceStyle.compose(style, seed)
            val req = GenerationRequest(prompt, bpm, key, durationSec, seed)
            val gen = TrackGenerator(prefs.hfToken).also { generator = it }
            try {
                val result = gen.generate(req) { p ->
                    _state.value = when (p) {
                        is TrackGenerator.Progress.Connecting -> State.Connecting
                        is TrackGenerator.Progress.Queued -> State.Queued(p.rank, p.size, p.etaSec)
                        is TrackGenerator.Progress.Running -> {
                            val cur = _state.value
                            if (cur is State.Generating) cur.copy(etaSec = p.etaSec ?: cur.etaSec)
                            else State.Generating(System.currentTimeMillis(), p.etaSec)
                        }
                    }
                }
                val id = "gen-" + System.currentTimeMillis().toString(36) + "-" + Random.nextInt(1000, 9999)
                val file = save(result, id)
                val taken = library.tracks.value.map { it.title }
                val track = Track(
                    id = id,
                    title = TrackNamer.unique(TrackNamer.name(seed), taken),
                    bundled = false,
                    location = file.name,
                    durationMs = durationOf(file).takeIf { it > 0 } ?: durationSec * 1000L,
                    prompt = prompt,
                    seed = seed,
                    bpm = bpm,
                    style = style.name,
                    model = result.backend.displayName,
                    createdAt = System.currentTimeMillis(),
                )
                library.add(track)
                _state.value = State.Done(track)
            } catch (e: TrackGenerator.GenerationException) {
                _state.value = State.Failed(e.kind, e.message ?: "Error", e.retryIn)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _state.value = State.Failed(GradioProtocol.ErrorKind.CANCELLED, "Cancelled", null)
            } catch (e: Exception) {
                _state.value = State.Failed(GradioProtocol.ErrorKind.SERVER, e.message ?: e.javaClass.simpleName, null)
            } finally {
                generator = null
            }
        }
    }

    private fun save(result: TrackGenerator.Result, id: String): File {
        val dir = library.tracksDir
        return when (val a = result.audio) {
            is GradioProtocol.AudioRef.Url -> {
                val ext = extensionFor(a.url, a.name)
                val dest = File(dir, "$id.$ext")
                _state.value = State.Downloading(0)
                result.client.download(a.url, dest) { done, total ->
                    if (total > 0) _state.value = State.Downloading((done * 100 / total).toInt())
                }
                dest
            }
            is GradioProtocol.AudioRef.DataUrl -> {
                _state.value = State.Downloading(100)
                val bytes = android.util.Base64.decode(a.base64, android.util.Base64.DEFAULT)
                val isWav = a.mime.contains("wav")
                val raw = File(dir, "$id." + if (isWav) "wav" else extensionFor(null, a.mime))
                raw.writeBytes(bytes)
                if (isWav) {
                    _state.value = State.Encoding
                    val m4a = File(dir, "$id.m4a")
                    if (WavTranscoder.toM4a(raw, m4a)) { raw.delete(); m4a } else raw
                } else raw
            }
        }
    }

    private fun extensionFor(url: String?, hint: String?): String {
        val s = (hint ?: "") + " " + (url ?: "")
        return when {
            "flac" in s -> "flac"
            "wav" in s -> "wav"
            "ogg" in s -> "ogg"
            "m4a" in s || "mp4" in s || "aac" in s -> "m4a"
            else -> "mp3"
        }
    }

    private fun durationOf(f: File): Long = try {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally { r.release() }
    } catch (e: Exception) { 0L }

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
