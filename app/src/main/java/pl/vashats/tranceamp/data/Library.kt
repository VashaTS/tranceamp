package pl.vashats.tranceamp.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Owns the playlist: bundled tracks from assets + generated tracks saved in app storage.
 * All mutations persist immediately (small JSON file, written atomically).
 */
class Library(
    private val stateFile: File,
    val tracksDir: File,
    private val bundled: List<Track>,
) {
    private val _tracks = MutableStateFlow(load())
    val tracks: StateFlow<List<Track>> = _tracks

    private var lastTrackId: String? = PlaylistCodec.decode(readState()).lastTrackId

    val lastTrack: String? get() = lastTrackId

    private fun readState(): String? = if (stateFile.exists()) runCatching { stateFile.readText() }.getOrNull() else null

    private fun load(): List<Track> {
        val state = PlaylistCodec.decode(readState())
        // Drop generated entries whose audio file vanished.
        val alive = state.generated.filter { File(tracksDir, it.location).exists() }
        return PlaylistCodec.merge(bundled, state.copy(generated = alive))
    }

    @Synchronized
    private fun persist(list: List<Track>) {
        val state = PlaylistCodec.State(
            generated = list.filter { !it.bundled },
            order = list.map { it.id },
            lastTrackId = lastTrackId,
        )
        stateFile.parentFile?.mkdirs()
        val tmp = File(stateFile.path + ".tmp")
        tmp.writeText(PlaylistCodec.encode(state))
        if (!tmp.renameTo(stateFile)) {
            stateFile.writeText(tmp.readText()); tmp.delete()
        }
    }

    @Synchronized
    fun add(track: Track) {
        val list = _tracks.value.filter { it.id != track.id } + track
        persist(list); _tracks.value = list
    }

    @Synchronized
    fun rename(id: String, newTitle: String): Boolean {
        val title = newTitle.trim().take(80)
        if (title.isEmpty()) return false
        val list = _tracks.value.map { if (it.id == id && !it.bundled) it.copy(title = title) else it }
        if (list == _tracks.value) return false
        persist(list); _tracks.value = list
        return true
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val t = _tracks.value.firstOrNull { it.id == id } ?: return false
        if (t.bundled) return false
        File(tracksDir, t.location).delete()
        val list = _tracks.value.filter { it.id != id }
        if (lastTrackId == id) lastTrackId = null
        persist(list); _tracks.value = list
        return true
    }

    @Synchronized
    fun setLastTrack(id: String?) {
        if (id == lastTrackId) return
        lastTrackId = id
        persist(_tracks.value)
    }

    fun fileFor(t: Track): File = File(tracksDir, t.location)

    companion object {
        fun create(context: Context): Library {
            val bundled = runCatching {
                PlaylistCodec.decodeBundled(context.assets.open("tracks/tracks.json").bufferedReader().readText())
            }.getOrDefault(emptyList())
            val dir = File(context.filesDir, "tracks").apply { mkdirs() }
            return Library(File(context.filesDir, "playlist.json"), dir, bundled)
        }
    }
}
