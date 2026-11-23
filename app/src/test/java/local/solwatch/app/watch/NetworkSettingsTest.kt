package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkSettingsTest {
    private val balanced = Presets.set(Preset.BALANCED)

    @Test
    fun wifiStartsBalancedMobileStartsSaverAndMobileOnlyAppliesWhenMeteredAndSeparate() {
        val s = NetworkSettings()
        assertEquals(Preset.BALANCED, s.wifi.preset)
        assertEquals(Preset.SAVER, s.mobile.preset)
        assertTrue(s.separateMobile)
        assertEquals(Presets.set(Preset.BALANCED), s.active(metered = false))
        assertEquals(Presets.set(Preset.SAVER), s.active(metered = true))
        assertEquals("mobile data settings", s.activeName(true))
        val off = s.copy(separateMobile = false)
        assertEquals("not separate: Wi-Fi settings even on mobile data", balanced, off.active(true))
        assertEquals("Wi-Fi settings", off.activeName(true))
    }

    @Test
    fun editingOneCheckMakesACustomSetAndSnapsToAnAllowedStep() {
        val c = SetChoice.BALANCED.edit(Check.CHAT, 50)
        assertTrue(c.isCustom)
        assertEquals(45, c.set().intervalSec(Check.CHAT))
        assertEquals("everything else unchanged", balanced.intervalSec(Check.RESEARCH), c.set().intervalSec(Check.RESEARCH))
        assertEquals(15, SetChoice.BALANCED.edit(Check.CHAT, 5).set().intervalSec(Check.CHAT))
        assertNull("Off", SetChoice.BALANCED.edit(Check.CHAT, null).set().intervalSec(Check.CHAT))
    }

    @Test
    fun editingBackToAPresetBecomesThatPresetAgain() {
        val away = SetChoice.BALANCED.edit(Check.CHAT, 45)
        assertEquals(Preset.BALANCED, away.edit(Check.CHAT, balanced.intervalSec(Check.CHAT)).preset)
    }

    @Test
    fun theLastCustomMixIsRememberedAcrossPresetSwitches() {
        val custom = SetChoice.BALANCED.edit(Check.CHAT, 45).edit(Check.RESEARCH, null)
        val fast = custom.choosePreset(Preset.FAST)
        assertEquals(Preset.FAST, fast.preset)
        val back = fast.chooseCustom()
        assertTrue(back.isCustom)
        assertEquals(custom.set(), back.set())
        // the first time Custom is chosen it starts from a copy of what is in use
        assertEquals(Presets.set(Preset.SAVER), SetChoice.SAVER.chooseCustom().set())
    }

    @Test
    fun theSettingsSurviveSavingAndLoading() {
        val s = NetworkSettings(
            wifi = SetChoice.BALANCED.edit(Check.CHAT, 45).edit(Check.INDUSTRY, null),
            mobile = SetChoice(Preset.FAST, null, SetChoice.BALANCED.edit(Check.ME, 3600).set()),
            separateMobile = false,
        )
        val back = NetworkSettings.fromJson(s.toJson())
        assertEquals(s, back)
        assertEquals("a missing check stays Off", null, back.wifi.set().intervalSec(Check.INDUSTRY))
    }

    @Test
    fun damagedMissingOrOddSavedValuesGiveSafeDefaults() {
        assertEquals(NetworkSettings(), NetworkSettings.fromJson(null))
        assertEquals(NetworkSettings(), NetworkSettings.fromJson("{ broken"))
        val odd = NetworkSettings.fromJson("""{"wifi":{"preset":"TURBO"},"mobile":{"custom":{"CHAT":7,"NOPE":60,"RESEARCH":"x"}},"separateMobile":"maybe"}""")
        assertEquals("unknown preset: default", Preset.BALANCED, odd.wifi.preset)
        assertEquals("seconds snap to a step, unknown checks ignored", mapOf(Check.CHAT to 15), odd.mobile.set().seconds)
    }

    @Test
    fun theOldSinglePresetSettingCarriesOverToWifi() {
        assertEquals(Preset.FAST, NetworkSettings.fromJson(null, legacyPreset = Preset.FAST).wifi.preset)
        assertEquals(Preset.SAVER, NetworkSettings.fromJson("{ broken", legacyPreset = Preset.SAVER).wifi.preset)
    }

    @Test
    fun theStepButtonsWalkTheOfferedValuesWithOffAfterTwentyFourHours() {
        assertEquals(45, Presets.step(30, slower = true))
        assertEquals(30, Presets.step(45, slower = false))
        assertEquals(15, Presets.step(15, slower = false))
        assertNull("slower than 24 h is Off", Presets.step(86_400, slower = true))
        assertEquals("faster than Off is 24 h", 86_400, Presets.step(null, slower = false))
        assertNull("Off stays Off", Presets.step(null, slower = true))
        assertEquals("50 snaps to 45, one step slower is 60", 60, Presets.step(50, slower = true))
    }

    @Test
    fun intervalLabelsAreShort() {
        assertEquals("Off", Presets.label(null))
        assertEquals("15 s", Presets.label(15))
        assertEquals("2 min", Presets.label(120))
        assertEquals("15 min", Presets.label(900))
        assertEquals("6 h", Presets.label(21_600))
        assertEquals("24 h", Presets.label(86_400))
    }

    @Test
    fun theEstimateCanCountOnlyTheChecksThatAreActuallyWatched() {
        val all = Presets.estimate(balanced)
        val watched = Presets.estimate(balanced, Runner.HANDLED)
        // every check is wired now (the hazards check was the last, 2026-11-20), so counting only the watched ones equals counting all
        assertTrue("never more data than all checks: ${watched.quietMibPerDay} vs ${all.quietMibPerDay}", watched.quietMibPerDay <= all.quietMibPerDay)
        assertTrue(watched.readsPerMinute <= all.readsPerMinute)
        assertTrue(Check.DEFENSE in Runner.HANDLED)
        assertTrue(Check.INDUSTRY in Runner.HANDLED) // wired 2026-11-19 (storage filling), so it is counted now
        println("estimate MiB/day quiet/busy, watched checks only: saver ${Presets.estimate(Presets.set(Preset.SAVER), Runner.HANDLED)} balanced $watched fast ${Presets.estimate(Presets.set(Preset.FAST), Runner.HANDLED)}")
    }
}
