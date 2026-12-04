package pl.vashats.tranceamp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import pl.vashats.tranceamp.gen.GenerationRequest
import pl.vashats.tranceamp.gen.GradioClient
import pl.vashats.tranceamp.gen.GradioProtocol
import pl.vashats.tranceamp.gen.JamAceStep
import pl.vashats.tranceamp.gen.OfficialAceStep
import pl.vashats.tranceamp.gen.TrackGenerator
import pl.vashats.tranceamp.gen.TranceStyle
import java.io.File

/**
 * Real network calls against the same endpoints the app uses. Disabled by default;
 * run with: ./gradlew :app:testReleaseUnitTest -De2e=true [HF_TOKEN=hf_... in env]
 */
class EndToEndGenerateTest {
    private val enabled = System.getProperty("e2e") == "true"
    private val token = System.getProperty("hfToken")?.ifBlank { null }

    @Test fun officialSpaceApiStillMatches() {
        assumeTrue(enabled)
        val c = GradioClient(OfficialAceStep.baseUrl, token)
        val fn = GradioProtocol.findFnIndex(c.fetchConfig(), OfficialAceStep.apiName)
        assertNotNull("generation_wrapper endpoint must exist", fn)
        val params = GradioProtocol.endpointParams(c.fetchInfo(), OfficialAceStep.apiName)!!
        val data = OfficialAceStep.buildData(params, GenerationRequest("trance", 138, "A minor", 120, 1))
        assertEquals(params.size, data.length())
        println("E2E: official fn_index=$fn params=${params.size}")
    }

    @Test fun generateCallReachesTerminalState() {
        assumeTrue(enabled)
        val (prompt, bpm, key) = TranceStyle.compose(TranceStyle.UPLIFTING, 2026)
        val req = GenerationRequest(prompt, bpm, key, 90, 2026)
        val events = mutableListOf<TrackGenerator.Progress>()
        val gen = TrackGenerator(token)
        try {
            val r = gen.generate(req, listOf(OfficialAceStep)) { events += it; println("E2E progress: $it") }
            println("E2E: SUCCESS audio=${r.audio}")
            if (r.audio is GradioProtocol.AudioRef.Url) {
                val f = File.createTempFile("tranceamp-e2e", ".mp3")
                r.client.download((r.audio as GradioProtocol.AudioRef.Url).url, f)
                println("E2E: downloaded ${f.length()} bytes to $f")
                assertTrue(f.length() > 100_000)
            }
        } catch (e: TrackGenerator.GenerationException) {
            println("E2E: terminal error kind=${e.kind} retryIn=${e.retryIn} msg=${e.message}")
            // Without a token the anonymous ZeroGPU pool is the expected limit; it must be classified, not crash.
            assertTrue("unexpected error kind ${e.kind}: ${e.message}",
                e.kind == GradioProtocol.ErrorKind.QUOTA || e.kind == GradioProtocol.ErrorKind.BUSY)
        }
        assertTrue("should have connected", events.isNotEmpty())
    }

    @Test fun queueProtocolSuccessPathOnCpuEndpoint() {
        assumeTrue(enabled)
        // /community on the jam Space runs on CPU (no GPU quota), so it exercises join + SSE + process_completed success.
        val c = GradioClient(JamAceStep.baseUrl, token)
        val fn = GradioProtocol.findFn(c.fetchConfig(), "community")!!
        val session = c.join(fn.fnIndex, org.json.JSONArray(), fn.triggerId)
        val end = c.stream(session) { println("E2E jam event: ${it.javaClass.simpleName}") }
        assertTrue("expected success, got $end", end is GradioProtocol.Event.Completed && end.success)
        println("E2E: community payload length=${(end as GradioProtocol.Event.Completed).data?.toString()?.length}")
    }
}
