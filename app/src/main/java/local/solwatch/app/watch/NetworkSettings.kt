package local.solwatch.app.watch

import org.json.JSONObject

/**
 * One interval set as the user chose it: one of the presets, or Custom. A Custom set remembers the last custom mix
 * ([lastCustom]) so switching to a preset and back does not lose it.
 */
data class SetChoice(val preset: Preset?, val custom: IntervalSet?, val lastCustom: IntervalSet?) {
    /** The intervals this choice means right now. */
    fun set(): IntervalSet = preset?.let { Presets.set(it) } ?: custom ?: Presets.set(Preset.BALANCED)

    val isCustom: Boolean get() = preset == null

    fun choosePreset(p: Preset): SetChoice = SetChoice(p, null, if (isCustom) custom else lastCustom)

    /** Back to the last custom mix (or, the first time, to a copy of what is in use now). */
    fun chooseCustom(): SetChoice = if (isCustom) this else {
        val mix = lastCustom ?: set()
        SetChoice(null, mix, mix)
    }

    /** Sets one check's interval (null = Off). It snaps to an allowed step; a result equal to a preset becomes that preset. */
    fun edit(check: Check, seconds: Int?): SetChoice {
        val changed = set().with(check, seconds)
        Presets.match(changed)?.let { return SetChoice(it, null, lastCustom) }
        return SetChoice(null, changed, changed)
    }

    fun toJson(): JSONObject = JSONObject().also { o ->
        if (preset != null) o.put("preset", preset.name) else custom?.let { o.put("custom", setJson(it)) }
        lastCustom?.let { o.put("lastCustom", setJson(it)) }
    }

    companion object {
        val BALANCED = SetChoice(Preset.BALANCED, null, null)
        val SAVER = SetChoice(Preset.SAVER, null, null)

        fun fromJson(o: JSONObject?, fallback: SetChoice): SetChoice {
            if (o == null) return fallback
            val last = o.optJSONObject("lastCustom")?.let { setFrom(it) }
            val p = runCatching { Preset.valueOf(o.getString("preset")) }.getOrNull()
            if (p != null) return SetChoice(p, null, last)
            val c = o.optJSONObject("custom")?.let { setFrom(it) } ?: return fallback
            return SetChoice(null, c, last ?: c)
        }

        private fun setJson(s: IntervalSet) = JSONObject().also { o -> s.seconds.forEach { (c, sec) -> o.put(c.name, sec) } }

        /** Unknown checks are ignored, a missing check means Off, and every value snaps to an allowed step. */
        private fun setFrom(o: JSONObject): IntervalSet {
            val m = LinkedHashMap<Check, Int>()
            for (k in o.keys()) {
                val c = runCatching { Check.valueOf(k) }.getOrNull() ?: continue
                val sec = o.optInt(k, -1)
                if (sec > 0) m[c] = Presets.clamp(c, sec)
            }
            return IntervalSet(m)
        }
    }
}

/**
 * The user's polling settings: a Wi-Fi set and a mobile set. The mobile set applies only when [separateMobile] is on
 * AND the network is metered; otherwise the Wi-Fi set applies. Defaults: Wi-Fi on Balanced, mobile on Saver, and
 * separate mobile settings On, so a new install does not spend mobile data at the Balanced rate (provisional).
 */
data class NetworkSettings(
    val wifi: SetChoice = SetChoice.BALANCED,
    val mobile: SetChoice = SetChoice.SAVER,
    val separateMobile: Boolean = true,
) {
    fun active(metered: Boolean): IntervalSet = if (separateMobile && metered) mobile.set() else wifi.set()

    fun activeName(metered: Boolean): String = if (separateMobile && metered) "mobile data settings" else "Wi-Fi settings"

    fun toJson(): String = JSONObject().put("wifi", wifi.toJson()).put("mobile", mobile.toJson()).put("separateMobile", separateMobile).toString()

    companion object {
        /** A damaged or missing saved value gives the defaults. [legacyPreset] carries over the one-preset setting of earlier versions. */
        fun fromJson(json: String?, legacyPreset: Preset? = null): NetworkSettings = runCatching {
            val o = JSONObject(json ?: return@runCatching defaultsFor(legacyPreset))
            NetworkSettings(
                SetChoice.fromJson(o.optJSONObject("wifi"), legacyPreset?.let { SetChoice(it, null, null) } ?: SetChoice.BALANCED),
                SetChoice.fromJson(o.optJSONObject("mobile"), SetChoice.SAVER),
                o.optBoolean("separateMobile", true),
            )
        }.getOrDefault(defaultsFor(legacyPreset))

        private fun defaultsFor(legacy: Preset?) = NetworkSettings(legacy?.let { SetChoice(it, null, null) } ?: SetChoice.BALANCED)
    }
}
