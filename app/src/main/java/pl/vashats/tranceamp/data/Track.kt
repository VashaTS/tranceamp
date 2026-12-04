package pl.vashats.tranceamp.data

/**
 * One entry in the playlist.
 *
 * Bundled tracks live in the APK assets (`location` is an asset path like `tracks/aurora.ogg`).
 * Generated tracks live in app storage (`location` is a file name inside the tracks directory).
 */
data class Track(
    val id: String,
    val title: String,
    val bundled: Boolean,
    val location: String,
    val durationMs: Long,
    val prompt: String = "",
    val seed: Long = -1,
    val bpm: Int = 0,
    val style: String = "",
    val model: String = "",
    val createdAt: Long = 0L,
)
