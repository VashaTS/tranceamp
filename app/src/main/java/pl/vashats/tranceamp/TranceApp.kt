package pl.vashats.tranceamp

import android.app.Application
import pl.vashats.tranceamp.data.Library
import pl.vashats.tranceamp.data.Prefs
import pl.vashats.tranceamp.gen.GenerationManager

class TranceApp : Application() {
    lateinit var library: Library private set
    lateinit var prefs: Prefs private set
    lateinit var generation: GenerationManager private set

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        library = Library.create(this)
        generation = GenerationManager(this, library, prefs)
    }
}
