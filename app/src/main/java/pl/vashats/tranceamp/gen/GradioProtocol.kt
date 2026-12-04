package pl.vashats.tranceamp.gen

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure parsing helpers for the Gradio queue protocol (`/gradio_api/queue/join` + SSE
 * `/gradio_api/queue/data`), the same protocol the official @gradio/client uses.
 * Kept free of Android APIs so it can be unit tested on the JVM.
 */
object GradioProtocol {

    sealed class Event {
        data class Estimation(val rank: Int, val queueSize: Int, val etaSec: Double?) : Event()
        data class ProcessStarts(val etaSec: Double?) : Event()
        data class Progress(val index: Int, val length: Int?, val desc: String?) : Event()
        data class Completed(val success: Boolean, val data: JSONArray?, val error: String?, val title: String?) : Event()
        data class UnexpectedError(val message: String?) : Event()
        object Heartbeat : Event()
        object CloseStream : Event()
        data class Other(val msg: String) : Event()
    }

    data class Param(
        val name: String,
        val label: String?,
        val component: String?,
        val hasDefault: Boolean,
        val default: Any?,
        val choices: List<String>,
    )

    /** Parses one SSE line. Returns null for blank lines, comments and non-data fields. */
    fun parseSseLine(line: String): Event? {
        if (!line.startsWith("data:")) return null
        val payload = line.substring(5).trim()
        if (payload.isEmpty() || payload == "null") return null
        val o = try { JSONObject(payload) } catch (e: Exception) { return null }
        return parseMessage(o)
    }

    fun parseMessage(o: JSONObject): Event = when (val msg = o.optString("msg", "")) {
        "estimation" -> Event.Estimation(
            rank = o.optInt("rank", 0),
            queueSize = o.optInt("queue_size", 0),
            etaSec = optDouble(o, "rank_eta"),
        )
        "process_starts" -> Event.ProcessStarts(optDouble(o, "eta"))
        "progress" -> {
            val pd = o.optJSONArray("progress_data")
            val first = pd?.optJSONObject(0)
            Event.Progress(
                index = first?.optInt("index", 0) ?: 0,
                length = first?.let { if (it.isNull("length")) null else it.optInt("length") },
                desc = first?.let { if (it.isNull("desc")) null else it.optString("desc") },
            )
        }
        "process_completed" -> {
            val output = o.optJSONObject("output")
            val success = o.optBoolean("success", false)
            val data = output?.optJSONArray("data")
            val error = output?.let { if (it.isNull("error")) null else it.optString("error") }
            val title = if (o.isNull("title")) output?.optString("title")?.ifEmpty { null } else o.optString("title")
            Event.Completed(success && error == null, data, error, title)
        }
        "unexpected_error" -> Event.UnexpectedError(if (o.isNull("message")) null else o.optString("message"))
        "heartbeat" -> Event.Heartbeat
        "close_stream" -> Event.CloseStream
        else -> Event.Other(msg)
    }

    private fun optDouble(o: JSONObject, key: String): Double? =
        if (!o.has(key) || o.isNull(key)) null else o.optDouble(key).takeIf { !it.isNaN() }

    /** Finds the fn_index of a named endpoint in the app's `/config`. */
    fun findFnIndex(configJson: String, apiName: String): Int? {
        val deps = JSONObject(configJson).optJSONArray("dependencies") ?: return null
        val wanted = apiName.trimStart('/')
        for (i in 0 until deps.length()) {
            val d = deps.optJSONObject(i) ?: continue
            if (d.optString("api_name", "") == wanted) return if (d.has("id")) d.getInt("id") else i
        }
        return null
    }

    data class FnInfo(val fnIndex: Int, val triggerId: Int?, val inputs: List<Int>, val hiddenInputs: Set<Int>)

    /**
     * Full dependency info: Gradio's /info omits inputs that are State (or skip_api) components, but
     * the queue still expects a value for every input, so they must be padded back in as null.
     */
    fun findFn(configJson: String, apiName: String): FnInfo? {
        val root = JSONObject(configJson)
        val deps = root.optJSONArray("dependencies") ?: return null
        val wanted = apiName.trimStart('/')
        val hidden = HashSet<Int>()
        root.optJSONArray("components")?.let { comps ->
            for (i in 0 until comps.length()) {
                val c = comps.optJSONObject(i) ?: continue
                if (c.optBoolean("skip_api", false) || c.optString("type") == "state") hidden.add(c.optInt("id"))
            }
        }
        for (i in 0 until deps.length()) {
            val d = deps.optJSONObject(i) ?: continue
            if (d.optString("api_name", "") != wanted) continue
            val ins = d.optJSONArray("inputs")
            val inputs = if (ins == null) emptyList() else (0 until ins.length()).map { ins.getInt(it) }
            val trigger = d.optJSONArray("targets")?.optJSONArray(0)?.opt(0) as? Int
            return FnInfo(if (d.has("id")) d.getInt("id") else i, trigger, inputs, inputs.filter { it in hidden }.toSet())
        }
        return null
    }

    /** Re-inserts nulls for hidden (State) inputs so the array length matches the dependency. */
    fun padHiddenInputs(fn: FnInfo, apiData: JSONArray): JSONArray {
        if (fn.hiddenInputs.isEmpty() || fn.inputs.isEmpty()) return apiData
        val out = JSONArray()
        var k = 0
        for (id in fn.inputs) {
            if (id in fn.hiddenInputs) out.put(JSONObject.NULL) else out.put(if (k < apiData.length()) apiData.get(k++) else JSONObject.NULL)
        }
        return out
    }

    /** Ordered parameter list of a named endpoint from `/gradio_api/info`. */
    fun endpointParams(infoJson: String, apiName: String): List<Param>? {
        val key = "/" + apiName.trimStart('/')
        val ep = JSONObject(infoJson).optJSONObject("named_endpoints")?.optJSONObject(key) ?: return null
        val arr = ep.optJSONArray("parameters") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val p = arr.getJSONObject(i)
            val type = p.optJSONObject("type")
            val enum = type?.optJSONArray("enum")
            Param(
                name = p.optString("parameter_name", "p$i"),
                label = if (p.isNull("label")) null else p.optString("label"),
                component = p.optString("component", null),
                hasDefault = p.optBoolean("parameter_has_default", false),
                default = if (p.has("parameter_default")) p.get("parameter_default") else JSONObject.NULL,
                choices = if (enum == null) emptyList() else (0 until enum.length()).map { enum.optString(it) },
            )
        }
    }

    /**
     * Builds the positional `data` array. A param is matched by its label first (more stable across
     * Gradio versions) and then by its parameter name; everything else gets the server default.
     */
    fun buildData(params: List<Param>, overrides: Map<String, Any?>): JSONArray {
        val arr = JSONArray()
        for (p in params) {
            val key = when {
                p.label != null && overrides.containsKey("label:" + p.label) -> "label:" + p.label
                overrides.containsKey(p.name) -> p.name
                else -> null
            }
            val v = if (key != null) overrides[key] else p.default
            arr.put(v ?: JSONObject.NULL)
        }
        return arr
    }

    fun hasParam(params: List<Param>, labelOrName: String): Boolean =
        params.any { it.label == labelOrName || it.name == labelOrName }

    sealed class AudioRef {
        data class Url(val url: String, val name: String?) : AudioRef()
        data class DataUrl(val mime: String, val base64: String) : AudioRef()
    }

    /** Returns the first audio output found in `output.data` (FileData object or data: URL). */
    fun extractAudio(data: JSONArray?, baseUrl: String): AudioRef? {
        if (data == null) return null
        for (i in 0 until data.length()) {
            val v = data.opt(i)
            when (v) {
                is JSONObject -> {
                    val url = v.optString("url", "").ifEmpty { null }
                        ?: v.optString("path", "").ifEmpty { null }?.let { "$baseUrl/gradio_api/file=$it" }
                    if (url != null) {
                        if (url.startsWith("data:")) return parseDataUrl(url)
                        return AudioRef.Url(url, v.optString("orig_name", "").ifEmpty { null })
                    }
                }
                is String -> {
                    if (v.startsWith("data:audio")) return parseDataUrl(v)
                    // Some apps return a JSON string payload containing {"audio": "data:..."}
                    if (v.startsWith("{")) {
                        val inner = runCatching { JSONObject(v).optString("audio", "") }.getOrDefault("")
                        if (inner.startsWith("data:audio")) return parseDataUrl(inner)
                    }
                }
            }
        }
        return null
    }

    fun parseDataUrl(s: String): AudioRef.DataUrl? {
        val comma = s.indexOf(',')
        if (!s.startsWith("data:") || comma < 0) return null
        val meta = s.substring(5, comma)
        val mime = meta.substringBefore(';').ifEmpty { "application/octet-stream" }
        return AudioRef.DataUrl(mime, s.substring(comma + 1))
    }

    enum class ErrorKind { QUOTA, BUSY, OFFLINE, API_CHANGED, SERVER, CANCELLED }

    data class ClassifiedError(val kind: ErrorKind, val retryIn: String?)

    private val retryRegex = Regex("""[Tt]ry again in (\d{1,2}:\d{2}(?::\d{2})?)""")

    fun classify(message: String?): ClassifiedError {
        val m = message ?: ""
        val retry = retryRegex.find(m)?.groupValues?.get(1)
        val lower = m.lowercase()
        return when {
            "zerogpu" in lower || "quota" in lower || "runs limit" in lower || "rate limit" in lower || "429" in lower ->
                ClassifiedError(ErrorKind.QUOTA, retry)
            "queue is full" in lower || "too many" in lower || "no gpu" in lower || "gpu task aborted" in lower || "sleeping" in lower || "503" in lower ->
                ClassifiedError(ErrorKind.BUSY, retry)
            else -> ClassifiedError(ErrorKind.SERVER, retry)
        }
    }
}
