package pl.vashats.tranceamp.gen

import org.json.JSONArray

/**
 * ACE-Step v1.5 (open weights, MIT) served by public Hugging Face ZeroGPU Spaces.
 * Primary: the official ACE-Music Space (returns an MP3 file URL).
 * Fallback: victor/ace-step-jam (same model, simpler API, returns a WAV data URL).
 */
interface MusicBackend {
    val id: String
    val displayName: String
    val baseUrl: String
    val apiName: String
    /** Builds the positional data array, or throws [ApiChangedException]. */
    fun buildData(params: List<GradioProtocol.Param>, req: GenerationRequest): JSONArray
}

class ApiChangedException(msg: String) : Exception(msg)

data class GenerationRequest(
    val prompt: String,
    val bpm: Int,
    val key: String,
    val durationSec: Int,
    val seed: Long,
)

object OfficialAceStep : MusicBackend {
    override val id = "ace-step-v15"
    override val displayName = "ACE-Step v1.5 (ACE-Music Space)"
    override val baseUrl = "https://ace-music-ace-step-v1-5.hf.space"
    override val apiName = "generation_wrapper"

    override fun buildData(params: List<GradioProtocol.Param>, req: GenerationRequest): JSONArray {
        for (needed in listOf("Prompt", "Lyrics", "Audio Duration (seconds)")) {
            if (!GradioProtocol.hasParam(params, needed)) throw ApiChangedException("Space API changed: missing '$needed'")
        }
        val model = params.firstOrNull { it.name == "selected_model" }?.let { p ->
            listOf("acestep-v15-xl-turbo", "acestep-v15-turbo").firstOrNull { it in p.choices } ?: p.default
        }
        val o = mutableMapOf<String, Any?>(
            "generation_mode" to "custom",
            "simple_query_input" to "",
            "label:Prompt" to req.prompt,
            "label:Lyrics" to "[Instrumental]",
            "label:BPM (optional)" to req.bpm,
            "label:Key Signature (optional)" to req.key,
            "label:Time Signature (optional)" to "4",
            "label:Vocal Language" to "unknown",
            "label:DiT Inference Steps" to 8,
            "label:Random Seed" to false,
            "label:Seed" to req.seed.toString(),
            "label:Audio Duration (seconds)" to req.durationSec,
            "label:batch size" to 1,
            "label:Audio Format" to "mp3",
            "label:Get Scores" to false,
            "label:Get LRC" to false,
            "label:Reference Audio (optional)" to null,
            "label:Source Audio" to null,
        )
        if (model != null) o["selected_model"] = model
        return GradioProtocol.buildData(params, o)
    }
}

object JamAceStep : MusicBackend {
    override val id = "ace-step-jam"
    override val displayName = "ACE-Step v1.5 (ace-step-jam Space)"
    override val baseUrl = "https://victor-ace-step-jam.hf.space"
    override val apiName = "generate"

    override fun buildData(params: List<GradioProtocol.Param>, req: GenerationRequest): JSONArray {
        for (needed in listOf("prompt", "lyrics", "audio_duration")) {
            if (!GradioProtocol.hasParam(params, needed)) throw ApiChangedException("Space API changed: missing '$needed'")
        }
        val tagged = req.prompt + ", ${req.bpm} BPM, ${req.key}"
        return GradioProtocol.buildData(params, mapOf(
            "prompt" to tagged,
            "lyrics" to "[Instrumental]",
            "audio_duration" to req.durationSec.toDouble(),
            "infer_step" to 8,
            "guidance_scale" to 7.0,
            "seed" to (req.seed % Int.MAX_VALUE).toInt(),
            "lora_name_or_path" to "",
            "lora_weight" to 0.8,
        ))
    }
}
