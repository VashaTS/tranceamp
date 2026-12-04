package pl.vashats.tranceamp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.vashats.tranceamp.gen.GenerationRequest
import pl.vashats.tranceamp.gen.GradioProtocol
import pl.vashats.tranceamp.gen.GradioProtocol.Event
import pl.vashats.tranceamp.gen.JamAceStep
import pl.vashats.tranceamp.gen.OfficialAceStep
import pl.vashats.tranceamp.gen.TrackNamer
import pl.vashats.tranceamp.gen.TranceStyle

class GradioProtocolTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test fun parsesEstimationAndStart() {
        val e = GradioProtocol.parseSseLine("""data: {"msg":"estimation","event_id":"x","rank":2,"queue_size":5,"rank_eta":8.55}""")
        assertEquals(Event.Estimation(2, 5, 8.55), e)
        assertEquals(Event.ProcessStarts(12.0), GradioProtocol.parseSseLine("""data: {"msg":"process_starts","eta":12.0}"""))
        assertEquals(Event.Heartbeat, GradioProtocol.parseSseLine("""data: {"msg":"heartbeat"}"""))
        assertNull(GradioProtocol.parseSseLine(""))
        assertNull(GradioProtocol.parseSseLine("event: error"))
        assertNull(GradioProtocol.parseSseLine("data: null"))
        assertNull(GradioProtocol.parseSseLine("data: {broken"))
    }

    @Test fun parsesRealQuotaFailure() {
        // Captured from the ACE-Step Space on 2026-12-04.
        val line = """data: {"msg":"process_completed","event_id":"a4","output":{"error":"You have exceeded your ZeroGPU quota (180s requested vs. 15s left). Try again in 12:04:31. Authenticate with a Hugging Face token for more quota - https://huggingface.co/settings/tokens","duration":10,"visible":true,"title":"ZeroGPU quota exceeded"},"success":false,"title":"ZeroGPU quota exceeded"}"""
        val e = GradioProtocol.parseSseLine(line) as Event.Completed
        assertEquals(false, e.success)
        assertTrue(e.error!!.contains("ZeroGPU quota"))
        val c = GradioProtocol.classify(e.error)
        assertEquals(GradioProtocol.ErrorKind.QUOTA, c.kind)
        assertEquals("12:04:31", c.retryIn)
        assertEquals(GradioProtocol.ErrorKind.QUOTA, GradioProtocol.classify("You have exceeded your ZeroGPU runs limit. Authenticate with a Hugging Face token").kind)
        assertEquals(GradioProtocol.ErrorKind.BUSY, GradioProtocol.classify("Queue is full").kind)
        assertEquals(GradioProtocol.ErrorKind.SERVER, GradioProtocol.classify("CUDA error: device-side assert").kind)
    }

    @Test fun parsesSuccessWithFileData() {
        val line = """data: {"msg":"process_completed","output":{"data":[{"path":"/tmp/gradio/abc/out.mp3","url":"https://ace-music-ace-step-v1-5.hf.space/gradio_api/file=/tmp/gradio/abc/out.mp3","size":null,"orig_name":"out.mp3","mime_type":null,"is_stream":false,"meta":{"_type":"gradio.FileData"}},null,"status"],"is_generating":false,"duration":21.3},"success":true}"""
        val e = GradioProtocol.parseSseLine(line) as Event.Completed
        assertTrue(e.success)
        val a = GradioProtocol.extractAudio(e.data, OfficialAceStep.baseUrl) as GradioProtocol.AudioRef.Url
        assertEquals("https://ace-music-ace-step-v1-5.hf.space/gradio_api/file=/tmp/gradio/abc/out.mp3", a.url)
        assertEquals("out.mp3", a.name)
    }

    @Test fun extractsRelativePathAndDataUrls() {
        val rel = JSONArray().put(JSONObject().put("path", "/tmp/x.wav"))
        assertEquals("https://h/gradio_api/file=/tmp/x.wav", (GradioProtocol.extractAudio(rel, "https://h") as GradioProtocol.AudioRef.Url).url)
        val data = JSONArray().put("data:audio/wav;base64,UklGRg==")
        val d = GradioProtocol.extractAudio(data, "https://h") as GradioProtocol.AudioRef.DataUrl
        assertEquals("audio/wav", d.mime); assertEquals("UklGRg==", d.base64)
        val wrapped = JSONArray().put("{\"audio\":\"data:audio/wav;base64,AAA=\",\"title\":\"t\"}")
        assertNotNull(GradioProtocol.extractAudio(wrapped, "https://h"))
        assertNull(GradioProtocol.extractAudio(JSONArray().put(JSONObject.NULL).put("text"), "https://h"))
    }

    @Test fun findsFnIndexInRealConfig() {
        assertEquals(77, GradioProtocol.findFnIndex(res("ace_step_v15_config.json"), "generation_wrapper"))
        assertNull(GradioProtocol.findFnIndex(res("ace_step_v15_config.json"), "does_not_exist"))
    }

    @Test fun officialBackendBuildsDataFromRealApiInfo() {
        val params = GradioProtocol.endpointParams(res("ace_step_v15_info.json"), "generation_wrapper")!!
        val req = GenerationRequest("uplifting trance, instrumental", 138, "A minor", 150, 12345L)
        val data = OfficialAceStep.buildData(params, req)
        assertEquals(params.size, data.length())
        fun at(label: String) = data.get(params.indexOfFirst { it.label == label })
        assertEquals("uplifting trance, instrumental", at("Prompt"))
        assertEquals("[Instrumental]", at("Lyrics"))
        assertEquals(150, at("Audio Duration (seconds)"))
        assertEquals(138, at("BPM (optional)"))
        assertEquals("12345", at("Seed"))
        assertEquals(false, at("Random Seed"))
        assertEquals(1, at("batch size"))
        assertEquals("mp3", at("Audio Format"))
        assertEquals(8, at("DiT Inference Steps"))
        assertEquals("acestep-v15-xl-turbo", data.get(params.indexOfFirst { it.name == "selected_model" }))
        assertEquals("custom", data.get(params.indexOfFirst { it.name == "generation_mode" }))
        // untouched params keep the server default
        assertEquals(0.85, (at("LM Temperature") as Number).toDouble(), 1e-9)
        assertEquals(JSONObject.NULL, at("Reference Audio (optional)"))
    }

    @Test fun padsHiddenStateInputsLikeTheRealSpaceExpects() {
        val fn = GradioProtocol.findFn(res("ace_step_v15_config.json"), "generation_wrapper")!!
        assertEquals(77, fn.fnIndex)
        assertEquals(147, fn.triggerId)
        assertEquals(54, fn.inputs.size)
        assertEquals(5, fn.hiddenInputs.size)
        val params = GradioProtocol.endpointParams(res("ace_step_v15_info.json"), "generation_wrapper")!!
        val data = OfficialAceStep.buildData(params, GenerationRequest("p", 138, "A minor", 120, 1))
        val padded = GradioProtocol.padHiddenInputs(fn, data)
        assertEquals(54, padded.length())
        assertEquals("p", padded.get(4))
        assertEquals(JSONObject.NULL, padded.get(40)) // first State input (id 177)
        assertEquals(JSONObject.NULL, padded.get(53))
    }

    @Test(expected = pl.vashats.tranceamp.gen.ApiChangedException::class)
    fun officialBackendDetectsApiChange() {
        val params = listOf(GradioProtocol.Param("x", "Something else", "Textbox", true, "", emptyList()))
        OfficialAceStep.buildData(params, GenerationRequest("p", 138, "A minor", 120, 1))
    }

    @Test fun jamBackendMapsByName() {
        val params = listOf("prompt", "lyrics", "audio_duration", "infer_step", "guidance_scale", "seed", "lora_name_or_path", "lora_weight")
            .map { GradioProtocol.Param(it, null, "Api", false, JSONObject.NULL, emptyList()) }
        val d = JamAceStep.buildData(params, GenerationRequest("psytrance", 142, "E minor", 90, 99))
        assertEquals("psytrance, 142 BPM, E minor", d.get(0))
        assertEquals(90.0, d.getDouble(2), 0.0)
        assertEquals(99, d.getInt(5))
    }

    @Test fun promptsAndNamesAreDeterministic() {
        val a = TranceStyle.compose(TranceStyle.PSY, 7)
        assertEquals(a, TranceStyle.compose(TranceStyle.PSY, 7))
        assertTrue(a.second in TranceStyle.PSY.bpmRange)
        assertTrue(a.first.contains("instrumental, no vocals"))
        assertEquals(TrackNamer.name(123), TrackNamer.name(123))
        val names = (1L..200L).map { TrackNamer.name(it) }.toSet()
        assertTrue("names should vary", names.size > 100)
        assertTrue(names.none { it.contains("keygen", ignoreCase = true) })
        assertEquals("Neon Pulse II", TrackNamer.unique("Neon Pulse", listOf("Neon Pulse")))
        assertEquals("Neon Pulse III", TrackNamer.unique("Neon Pulse", listOf("Neon Pulse", "Neon Pulse II")))
        assertEquals("Fresh", TrackNamer.unique("Fresh", listOf("Neon Pulse")))
    }
}
