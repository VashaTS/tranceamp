package pl.vashats.tranceamp.gen

import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Minimal Gradio client over plain HTTP (no Android dependencies, so it also runs in JVM tests).
 * Implements: GET /config, GET /gradio_api/info, POST /gradio_api/queue/join and the SSE stream
 * GET /gradio_api/queue/data. An optional Hugging Face token is sent the way gradio_client does
 * (`x-hf-authorization: Bearer …`) so ZeroGPU charges the user's own account quota.
 */
class GradioClient(
    val baseUrl: String,
    private val hfToken: String? = null,
    private val userAgent: String = "TranceAmp/1.0 (Android; gradio-protocol)",
) {
    class HttpException(val code: Int, message: String) : IOException(message)

    @Volatile private var activeConnection: HttpURLConnection? = null

    fun cancel() { activeConnection?.disconnect() }

    private fun open(path: String, method: String = "GET"): HttpURLConnection {
        val c = URL(baseUrl + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.setRequestProperty("User-Agent", userAgent)
        val token = hfToken?.trim()
        if (!token.isNullOrEmpty()) c.setRequestProperty("x-hf-authorization", "Bearer $token")
        return c
    }

    private fun HttpURLConnection.bodyOrThrow(): String {
        val code = responseCode
        if (code !in 200..299) {
            val err = runCatching { errorStream?.bufferedReader()?.readText() }.getOrNull().orEmpty()
            throw HttpException(code, "HTTP $code ${err.take(300)}")
        }
        return inputStream.bufferedReader().use { it.readText() }
    }

    fun getText(path: String): String {
        val c = open(path)
        try { return c.bodyOrThrow() } finally { c.disconnect() }
    }

    fun fetchConfig(): String = getText("/config")
    fun fetchInfo(): String = getText("/gradio_api/info")

    /** Joins the queue; returns the session hash used for the SSE stream. */
    fun join(fnIndex: Int, data: org.json.JSONArray, triggerId: Int? = null): String {
        val session = UUID.randomUUID().toString().replace("-", "").take(11)
        val body = JSONObject()
            .put("data", data)
            .put("fn_index", fnIndex)
            .put("session_hash", session)
            .put("event_data", JSONObject.NULL)
            .put("trigger_id", triggerId ?: JSONObject.NULL)
        val c = open("/gradio_api/queue/join", "POST")
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            c.bodyOrThrow()
        } finally { c.disconnect() }
        return session
    }

    /** Streams queue events until completion; returns the final Completed/UnexpectedError event. */
    fun stream(session: String, onEvent: (GradioProtocol.Event) -> Unit): GradioProtocol.Event {
        val c = open("/gradio_api/queue/data?session_hash=$session")
        c.readTimeout = 120_000
        c.setRequestProperty("Accept", "text/event-stream")
        activeConnection = c
        try {
            val code = c.responseCode
            if (code !in 200..299) throw HttpException(code, "HTTP $code on queue/data")
            BufferedReader(InputStreamReader(c.inputStream, Charsets.UTF_8), 64 * 1024).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    val ev = GradioProtocol.parseSseLine(line) ?: continue
                    onEvent(ev)
                    when (ev) {
                        is GradioProtocol.Event.Completed, is GradioProtocol.Event.UnexpectedError -> return ev
                        is GradioProtocol.Event.CloseStream -> return GradioProtocol.Event.UnexpectedError("Stream closed before result")
                        else -> {}
                    }
                }
            }
            return GradioProtocol.Event.UnexpectedError("Connection ended before result")
        } finally {
            activeConnection = null
            c.disconnect()
        }
    }

    /** Downloads a URL (with the same auth headers when it points at this Space) into [dest]. */
    fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        val c = if (url.startsWith(baseUrl)) open(url.removePrefix(baseUrl)) else (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000; readTimeout = 60_000; setRequestProperty("User-Agent", userAgent)
        }
        activeConnection = c
        try {
            val code = c.responseCode
            if (code !in 200..299) throw HttpException(code, "HTTP $code downloading audio")
            val total = c.contentLengthLong
            copy(c.inputStream, dest, total, onProgress)
        } finally {
            activeConnection = null
            c.disconnect()
        }
    }

    companion object {
        fun copy(input: InputStream, dest: File, total: Long, onProgress: (Long, Long) -> Unit) {
            val tmp = File(dest.path + ".part")
            input.use { ins ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); done += n
                        onProgress(done, total)
                    }
                }
            }
            if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
        }
    }
}
