package pl.vashats.tranceamp.gen

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Talks to a [MusicBackend] and returns where the generated audio is. No Android APIs, so the
 * exact same code path is exercised by the JVM end-to-end test.
 */
class TrackGenerator(private val hfToken: String?) {

    sealed class Progress {
        object Connecting : Progress()
        data class Queued(val rank: Int, val size: Int, val etaSec: Double?) : Progress()
        data class Running(val etaSec: Double?, val desc: String?) : Progress()
    }

    class GenerationException(val kind: GradioProtocol.ErrorKind, message: String, val retryIn: String? = null) : Exception(message)

    data class Result(val audio: GradioProtocol.AudioRef, val client: GradioClient, val backend: MusicBackend)

    @Volatile private var current: GradioClient? = null
    @Volatile var cancelled = false
        private set

    fun cancel() { cancelled = true; current?.cancel() }

    fun generate(
        req: GenerationRequest,
        backends: List<MusicBackend> = listOf(OfficialAceStep, JamAceStep),
        onProgress: (Progress) -> Unit,
    ): Result {
        var last: GenerationException? = null
        for (b in backends) {
            if (cancelled) throw GenerationException(GradioProtocol.ErrorKind.CANCELLED, "Cancelled")
            try {
                return generateWith(b, req, onProgress)
            } catch (e: GenerationException) {
                last = e
                // Quota is per HF user/IP across all ZeroGPU Spaces, offline is offline: no point falling back.
                if (e.kind == GradioProtocol.ErrorKind.QUOTA || e.kind == GradioProtocol.ErrorKind.OFFLINE ||
                    e.kind == GradioProtocol.ErrorKind.CANCELLED) throw e
            }
        }
        throw last ?: GenerationException(GradioProtocol.ErrorKind.SERVER, "No backend available")
    }

    fun generateWith(b: MusicBackend, req: GenerationRequest, onProgress: (Progress) -> Unit): Result {
        val client = GradioClient(b.baseUrl, hfToken)
        current = client
        onProgress(Progress.Connecting)
        try {
            val config = client.fetchConfig()
            val fn = GradioProtocol.findFn(config, b.apiName)
                ?: throw GenerationException(GradioProtocol.ErrorKind.API_CHANGED, "Endpoint /${b.apiName} not found on ${b.displayName}")
            val params = GradioProtocol.endpointParams(client.fetchInfo(), b.apiName)
                ?: throw GenerationException(GradioProtocol.ErrorKind.API_CHANGED, "No API info for /${b.apiName}")
            val data = try { b.buildData(params, req) } catch (e: ApiChangedException) {
                throw GenerationException(GradioProtocol.ErrorKind.API_CHANGED, e.message ?: "API changed")
            }
            if (cancelled) throw GenerationException(GradioProtocol.ErrorKind.CANCELLED, "Cancelled")
            val session = client.join(fn.fnIndex, GradioProtocol.padHiddenInputs(fn, data), fn.triggerId)
            val end = client.stream(session) { ev ->
                when (ev) {
                    is GradioProtocol.Event.Estimation -> onProgress(Progress.Queued(ev.rank, ev.queueSize, ev.etaSec))
                    is GradioProtocol.Event.ProcessStarts -> onProgress(Progress.Running(ev.etaSec, null))
                    is GradioProtocol.Event.Progress -> onProgress(Progress.Running(null, ev.desc))
                    else -> {}
                }
            }
            if (cancelled) throw GenerationException(GradioProtocol.ErrorKind.CANCELLED, "Cancelled")
            when (end) {
                is GradioProtocol.Event.Completed -> {
                    if (!end.success) {
                        val msg = end.error ?: end.title ?: "Generation failed"
                        val c = GradioProtocol.classify(msg + " " + (end.title ?: ""))
                        throw GenerationException(c.kind, msg, c.retryIn)
                    }
                    val audio = GradioProtocol.extractAudio(end.data, b.baseUrl)
                        ?: throw GenerationException(GradioProtocol.ErrorKind.API_CHANGED, "No audio in the response")
                    return Result(audio, client, b)
                }
                is GradioProtocol.Event.UnexpectedError -> {
                    val c = GradioProtocol.classify(end.message)
                    throw GenerationException(c.kind, end.message ?: "Unexpected server error", c.retryIn)
                }
                else -> throw GenerationException(GradioProtocol.ErrorKind.SERVER, "Unexpected end of stream")
            }
        } catch (e: GenerationException) {
            throw e
        } catch (e: GradioClient.HttpException) {
            if (cancelled) throw GenerationException(GradioProtocol.ErrorKind.CANCELLED, "Cancelled")
            val kind = when (e.code) {
                429 -> GradioProtocol.ErrorKind.QUOTA
                404 -> GradioProtocol.ErrorKind.API_CHANGED
                in 500..599 -> GradioProtocol.ErrorKind.BUSY
                else -> GradioProtocol.ErrorKind.SERVER
            }
            throw GenerationException(kind, e.message ?: "HTTP error")
        } catch (e: UnknownHostException) {
            throw GenerationException(GradioProtocol.ErrorKind.OFFLINE, "No internet connection")
        } catch (e: SSLException) {
            throw GenerationException(if (cancelled) GradioProtocol.ErrorKind.CANCELLED else GradioProtocol.ErrorKind.OFFLINE, e.message ?: "Secure connection failed")
        } catch (e: SocketTimeoutException) {
            throw GenerationException(GradioProtocol.ErrorKind.BUSY, "The server did not answer in time")
        } catch (e: IOException) {
            if (cancelled) throw GenerationException(GradioProtocol.ErrorKind.CANCELLED, "Cancelled")
            throw GenerationException(GradioProtocol.ErrorKind.OFFLINE, e.message ?: "Network error")
        } catch (e: org.json.JSONException) {
            throw GenerationException(GradioProtocol.ErrorKind.API_CHANGED, "Unexpected response: ${e.message}")
        } finally {
            current = null
        }
    }
}
