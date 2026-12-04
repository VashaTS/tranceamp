package pl.vashats.tranceamp.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Serialises the persistent part of the playlist (generated tracks plus play order) to JSON.
 * Pure Kotlin + org.json so it can be unit tested on the JVM.
 */
object PlaylistCodec {
    const val VERSION = 2 // v2 adds hiddenBundled; v1 files decode with an empty set

    data class State(
        val generated: List<Track>,
        /** Track ids in display order. Ids missing here are appended at the end. */
        val order: List<String>,
        val lastTrackId: String? = null,
        /** Built-in track ids the user removed from the list (files stay in the APK). */
        val hiddenBundled: Set<String> = emptySet(),
    )

    fun encode(state: State): String {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put("lastTrackId", state.lastTrackId ?: JSONObject.NULL)
        root.put("order", JSONArray(state.order))
        val arr = JSONArray()
        for (t in state.generated) arr.put(trackToJson(t))
        root.put("tracks", arr)
        root.put("hiddenBundled", JSONArray(state.hiddenBundled.sorted()))
        return root.toString(2)
    }

    /** Never throws: corrupt or unknown input yields an empty state. */
    fun decode(json: String?): State {
        if (json.isNullOrBlank()) return State(emptyList(), emptyList())
        return try {
            val root = JSONObject(json)
            val tracks = mutableListOf<Track>()
            val arr = root.optJSONArray("tracks") ?: JSONArray()
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = trackFromJson(o) ?: continue
                if (seen.add(t.id)) tracks.add(t)
            }
            val order = mutableListOf<String>()
            val ordArr = root.optJSONArray("order") ?: JSONArray()
            for (i in 0 until ordArr.length()) {
                val id = ordArr.optString(i, "")
                if (id.isNotEmpty() && id !in order) order.add(id)
            }
            val last = if (root.isNull("lastTrackId")) null else root.optString("lastTrackId", "").ifEmpty { null }
            val hidden = LinkedHashSet<String>()
            root.optJSONArray("hiddenBundled")?.let { h ->
                for (i in 0 until h.length()) h.optString(i, "").takeIf { it.isNotEmpty() }?.let { hidden.add(it) }
            }
            State(tracks, order, last, hidden)
        } catch (e: Exception) {
            State(emptyList(), emptyList())
        }
    }

    fun trackToJson(t: Track): JSONObject = JSONObject().apply {
        put("id", t.id)
        put("title", t.title)
        put("location", t.location)
        put("durationMs", t.durationMs)
        put("prompt", t.prompt)
        put("seed", t.seed)
        put("bpm", t.bpm)
        put("style", t.style)
        put("model", t.model)
        put("createdAt", t.createdAt)
    }

    fun trackFromJson(o: JSONObject, bundled: Boolean = false): Track? {
        val id = o.optString("id", "")
        val location = o.optString("location", o.optString("file", ""))
        if (id.isEmpty() || location.isEmpty()) return null
        return Track(
            id = id,
            title = o.optString("title", "").ifBlank { "Untitled" },
            bundled = bundled,
            location = location,
            durationMs = o.optLong("durationMs", 0L),
            prompt = o.optString("prompt", ""),
            seed = o.optLong("seed", -1L),
            bpm = o.optInt("bpm", 0),
            style = o.optString("style", ""),
            model = o.optString("model", ""),
            createdAt = o.optLong("createdAt", 0L),
        )
    }

    /** Parses the bundled `tracks.json` asset. */
    fun decodeBundled(json: String): List<Track> {
        val arr = JSONObject(json).getJSONArray("tracks")
        return (0 until arr.length()).mapNotNull { trackFromJson(arr.getJSONObject(it), bundled = true) }
    }

    /** Bundled first (in their own order), then generated, then re-sorted by the saved order. */
    fun merge(bundled: List<Track>, state: State): List<Track> {
        val all = LinkedHashMap<String, Track>()
        for (t in bundled) if (t.id !in state.hiddenBundled) all[t.id] = t
        for (t in state.generated) if (t.id !in all) all[t.id] = t
        val result = mutableListOf<Track>()
        for (id in state.order) all.remove(id)?.let { result.add(it) }
        result.addAll(all.values)
        return result
    }
}
