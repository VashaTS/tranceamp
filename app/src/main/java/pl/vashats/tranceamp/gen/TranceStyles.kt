package pl.vashats.tranceamp.gen

import kotlin.random.Random

/** Trance sub-styles offered by the GENERATE panel and the prompt composer behind them. */
enum class TranceStyle(val bpmRange: IntRange, val base: String, val extras: List<String>) {
    UPLIFTING(136..140,
        "uplifting trance, euphoric, soaring supersaw lead, emotional breakdown, big build-up and drop, four on the floor kick, rolling offbeat bassline",
        listOf("piano breakdown", "lush string pads", "gated trance chords", "arpeggiated pluck", "sidechained pads", "anthemic melody", "white noise sweeps")),
    PROGRESSIVE(128..134,
        "progressive trance, hypnotic, deep rolling bassline, evolving pads, filtered plucks, long builds, four on the floor kick",
        listOf("delayed plucks", "warm analog pads", "subtle arpeggios", "atmospheric textures", "slow filter sweeps", "minimal percussion")),
    PSY(140..145,
        "psytrance, driving rolling bassline, acid squelch, psychedelic leads, tight kick, hypnotic and energetic",
        listOf("303 acid line", "morphing fx", "tribal percussion", "spacey delays", "dark atmosphere", "twisting synths")),
    TECH(134..138,
        "tech trance, hard driving kick, pounding percussion, rhythmic acid stabs, dark and rhythmic, powerful groove",
        listOf("rhythmic synth stabs", "metallic hi-hats", "distorted bass", "tension riser", "techno groove", "rolling toms")),
    MELODIC(126..132,
        "melodic trance, dreamy, warm, sunset atmosphere, plucked arpeggios, airy pads, gentle four on the floor beat",
        listOf("balearic guitar-like plucks", "ethereal pads", "soft piano chords", "chillout breakdown", "shimmering bells", "deep sub bass"));

    companion object {
        val KEYS = listOf("A minor", "C minor", "D minor", "E minor", "F minor", "G minor", "B minor", "F# minor", "G# minor", "C# minor")

        fun compose(style: TranceStyle, seed: Long): Triple<String, Int, String> {
            val rnd = Random(seed)
            val bpm = style.bpmRange.first + rnd.nextInt(style.bpmRange.last - style.bpmRange.first + 1)
            val extras = style.extras.shuffled(rnd).take(2)
            val key = KEYS[rnd.nextInt(KEYS.size)]
            val prompt = (listOf(style.base) + extras + listOf("instrumental, no vocals, electronic, club mix, high quality production")).joinToString(", ")
            return Triple(prompt, bpm, key)
        }
    }
}

/** Evocative trance-style titles, deterministic for a seed. */
object TrackNamer {
    private val adjectives = listOf(
        "Crystal", "Neon", "Silent", "Endless", "Electric", "Golden", "Frozen", "Midnight", "Solar", "Velvet",
        "Infinite", "Distant", "Burning", "Hidden", "Liquid", "Shattered", "Ultraviolet", "Northern", "Weightless", "Eternal",
        "Chrome", "Sapphire", "Lunar", "Radiant", "Fading", "Celestial", "Stellar", "Arctic", "Crimson", "Sacred",
    )
    private val nouns = listOf(
        "Horizon", "Skyline", "Meridian", "Aurora", "Odyssey", "Equinox", "Solstice", "Nebula", "Cathedral", "Afterglow",
        "Pulse", "Signal", "Mirage", "Paradise", "Voyage", "Heartbeat", "Lighthouse", "Ocean", "Daybreak", "Frequency",
        "Zenith", "Halo", "Orbit", "Sunrise", "Reflections", "Wavelength", "Atlantis", "Prism", "Elysium", "Starlight",
    )
    private val places = listOf("Ibiza", "Andromeda", "the Void", "Tomorrow", "Eden", "the North", "Neptune", "Orion", "the Deep", "Avalon")
    private val one = listOf("Halcyon", "Elysium", "Stratosphere", "Lumina", "Seraphim", "Polaris", "Exodus", "Arcadia", "Kaleidoscope", "Afterlife", "Euphoria", "Cascade")

    fun name(seed: Long): String {
        val r = Random(seed xor 0x5DEECE66DL)
        return when (r.nextInt(10)) {
            in 0..5 -> "${adjectives[r.nextInt(adjectives.size)]} ${nouns[r.nextInt(nouns.size)]}"
            6, 7 -> "${nouns[r.nextInt(nouns.size)]} of ${places[r.nextInt(places.size)]}"
            else -> one[r.nextInt(one.size)]
        }
    }

    /** Appends " II", " III"… if the name is already taken. */
    fun unique(base: String, taken: Collection<String>): String {
        if (base !in taken) return base
        val numerals = listOf("II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X")
        for (n in numerals) { val c = "$base $n"; if (c !in taken) return c }
        var i = 11
        while ("$base $i" in taken) i++
        return "$base $i"
    }
}
