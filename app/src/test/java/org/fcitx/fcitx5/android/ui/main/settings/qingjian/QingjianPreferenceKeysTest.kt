/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.ui.main.settings.qingjian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QingjianPreferenceKeysTest {
    @Test
    fun keysAreStableUniqueAndNamespaced() {
        val keys = QingjianPreferenceKeys.all
        assertTrue(keys.isNotEmpty())
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(keys.all { it.startsWith("qingjian_") })
        assertEquals("qingjian_scheme", QingjianPreferenceKeys.SCHEME)
        assertEquals("qingjian_context_memory_seconds", QingjianPreferenceKeys.CONTEXT_MEMORY_SECONDS)
    }

    @Test
    fun everyPreferenceInTheFragmentHasAKey() {
        val source = locateFragmentSource()
        val listCalls = Regex("""\blistPreference\(\s*key\s*=""").findAll(source).count()
        val listDefinitions = Regex("""\blistPreference\(""").findAll(source).count() - 1
        assertEquals("every listPreference call needs key =", listDefinitions, listCalls)
        val switchCalls = Regex("""\bswitchPreference\(\s*key\s*=""").findAll(source).count()
        val switchDefinitions = Regex("""\bswitchPreference\(""").findAll(source).count() - 1
        assertEquals("every switchPreference call needs key =", switchDefinitions, switchCalls)
        val plainPreferences = Regex("""Preference\(context\)\.apply \{""").findAll(source).count()
        val keyedPlainPreferences = Regex("""Preference\(context\)\.apply \{\s*\n\s*key = QingjianPreferenceKeys\.""").findAll(source).count()
        assertEquals(plainPreferences, keyedPlainPreferences)
        val editPreferences = Regex("""EditTextPreference\(context\)\.apply \{""").findAll(source).count()
        val keyedEditPreferences = Regex("""EditTextPreference\(context\)\.apply \{\s*\n\s*key = QingjianPreferenceKeys\.""").findAll(source).count()
        assertEquals(editPreferences, keyedEditPreferences)
        assertTrue(source.contains("this.key = key"))
        assertTrue(source.contains("isPersistent = false"))
    }

    private fun locateFragmentSource(): String {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            val candidate = File(
                dir,
                "app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/qingjian/QingjianSettingsFragment.kt",
            )
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile ?: error("cannot locate QingjianSettingsFragment.kt")
        }
    }
}
