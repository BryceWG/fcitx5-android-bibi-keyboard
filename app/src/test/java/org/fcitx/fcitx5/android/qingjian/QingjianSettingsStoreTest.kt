package org.fcitx.fcitx5.android.qingjian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class QingjianSettingsStoreTest {
    private fun tempUser(): File = Files.createTempDirectory("qj-settings").toFile()

    @Test
    fun defaultsMatchRecommendedSettings() {
        val settings = QingjianSettingsStore.read(tempUser())
        assertEquals(9, settings.page_size)
        assertEquals("both", settings.preedit)
        assertEquals("vertical", settings.layout)
        assertTrue(settings.english_candidates)
        assertFalse(settings.chinese_first)
        assertTrue(settings.spelling_correction)
        assertFalse(settings.zero_initial_abbreviation)
        assertTrue(settings.full_width_punctuation)
        assertFalse(settings.english_full_width_punctuation)
        assertEquals("auto", settings.download_source)
    }

    @Test
    fun writesAndReadsSettingsAtomically() {
        val user = tempUser()
        val settings = QingjianSettings(
            page_size = 5,
            preedit = "inline",
            layout = "horizontal",
            english_candidates = false,
            chinese_first = true,
            spelling_correction = false,
            zero_initial_abbreviation = true,
            full_width_punctuation = false,
            english_full_width_punctuation = true,
            download_source = "gitee",
        )
        QingjianSettingsStore.write(user, settings)
        val loaded = QingjianSettingsStore.read(user)
        assertEquals(5, loaded.page_size)
        assertEquals("inline", loaded.preedit)
        assertEquals("horizontal", loaded.layout)
        assertFalse(loaded.english_candidates)
        assertTrue(loaded.chinese_first)
        assertFalse(loaded.spelling_correction)
        assertTrue(loaded.zero_initial_abbreviation)
        assertFalse(loaded.full_width_punctuation)
        assertTrue(loaded.english_full_width_punctuation)
        assertEquals("gitee", loaded.download_source)
        assertFalse(File(user, "settings.json.part").exists())
    }

    @Test
    fun normalizesInvalidValuesAndIgnoresUnknownFields() {
        val user = tempUser()
        File(user, "settings.json").writeText(
            """{"page_size":99,"preedit":"bogus","layout":"diagonal","download_source":"mirror","future":true}"""
        )
        val settings = QingjianSettingsStore.read(user)
        assertEquals(10, settings.page_size)
        assertEquals("both", settings.preedit)
        assertEquals("vertical", settings.layout)
        assertEquals("auto", settings.download_source)
        assertEquals(9, QingjianSettingsStore.read(tempUser()).page_size)
    }

    @Test
    fun downloadSourceIsStoredSeparatelyAndPreservedByOtherWrites() {
        val user = tempUser()
        QingjianSettingsStore.writeDownloadSource(user, "github")
        assertEquals("github", QingjianSettingsStore.read(user).download_source)
        assertEquals(9, QingjianSettingsStore.read(user).page_size)

        QingjianSettingsStore.write(
            user,
            QingjianSettingsStore.read(user).copy(page_size = 3),
        )
        assertEquals("github", QingjianSettingsStore.downloadSource(user))
        assertEquals(3, QingjianSettingsStore.read(user).page_size)
    }

    @Test
    fun resetRestoresDefaults() {
        val user = tempUser()
        QingjianSettingsStore.write(
            user,
            QingjianSettingsStore.read(user).copy(page_size = 2, download_source = "gitee"),
        )
        QingjianSettingsStore.reset(user)
        assertEquals(QingjianSettings(), QingjianSettingsStore.read(user))
    }
}
