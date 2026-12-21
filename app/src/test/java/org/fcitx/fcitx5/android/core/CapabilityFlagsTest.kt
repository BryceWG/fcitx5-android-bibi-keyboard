package org.fcitx.fcitx5.android.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityFlagsTest {
    @Test
    fun passwordAndSensitiveAreSeparateBits() {
        assertTrue(CapabilityFlags(CapabilityFlag.Password.flag).hasPasswordOrSensitive())
        assertTrue(CapabilityFlags(CapabilityFlag.Sensitive.flag).hasPasswordOrSensitive())
        assertFalse(CapabilityFlags(CapabilityFlag.SurroundingText.flag).hasPasswordOrSensitive())
    }
}
