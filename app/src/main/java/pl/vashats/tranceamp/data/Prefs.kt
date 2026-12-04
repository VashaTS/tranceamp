package pl.vashats.tranceamp.data

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("tranceamp", Context.MODE_PRIVATE)

    var hfToken: String?
        get() = sp.getString("hf_token", null)?.takeIf { it.isNotBlank() }
        set(v) { sp.edit().putString("hf_token", v?.trim()).apply() }

    var styleIndex: Int
        get() = sp.getInt("style", 0)
        set(v) { sp.edit().putInt("style", v).apply() }

    var durationIndex: Int
        get() = sp.getInt("duration", 2)
        set(v) { sp.edit().putInt("duration", v).apply() }

    var visualizerMode: Int
        get() = sp.getInt("vis", 0)
        set(v) { sp.edit().putInt("vis", v).apply() }

    var shuffle: Boolean
        get() = sp.getBoolean("shuffle", false)
        set(v) { sp.edit().putBoolean("shuffle", v).apply() }

    var repeatAll: Boolean
        get() = sp.getBoolean("repeat", true)
        set(v) { sp.edit().putBoolean("repeat", v).apply() }
}
