package org.fcitx.fcitx5.android.link

import org.fcitx.fcitx5.android.input.keyboard.VoiceInputEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceInputRoutingTest {
    @Test
    fun speechRecognizerSelectedAndAvailableKeepsExternalAsFallback() {
        val route = VoiceInputRouting.resolve(
            selected = VoiceInputEngine.SystemSpeechRecognizer,
            recognizerAvailable = true,
            externalAvailable = true
        )
        assertEquals(VoiceInputEngine.SystemSpeechRecognizer, route?.primary)
        assertEquals(VoiceInputEngine.ExternalAsrkb, route?.fallback)
    }

    @Test
    fun speechRecognizerSelectedWithoutExternalHasNoFallback() {
        val route = VoiceInputRouting.resolve(
            selected = VoiceInputEngine.SystemSpeechRecognizer,
            recognizerAvailable = true,
            externalAvailable = false
        )
        assertEquals(VoiceInputEngine.SystemSpeechRecognizer, route?.primary)
        assertNull(route?.fallback)
    }

    @Test
    fun speechRecognizerSelectedButMissingDelegatesToExternal() {
        val route = VoiceInputRouting.resolve(
            selected = VoiceInputEngine.SystemSpeechRecognizer,
            recognizerAvailable = false,
            externalAvailable = true
        )
        assertEquals(VoiceInputEngine.ExternalAsrkb, route?.primary)
        assertNull(route?.fallback)
    }

    @Test
    fun speechRecognizerSelectedWithNoEngineReturnsNull() {
        assertNull(
            VoiceInputRouting.resolve(
                selected = VoiceInputEngine.SystemSpeechRecognizer,
                recognizerAvailable = false,
                externalAvailable = false
            )
        )
    }

    @Test
    fun externalSelectedAndAvailableKeepsSpeechRecognizerAsFallback() {
        val route = VoiceInputRouting.resolve(
            selected = VoiceInputEngine.ExternalAsrkb,
            recognizerAvailable = true,
            externalAvailable = true
        )
        assertEquals(VoiceInputEngine.ExternalAsrkb, route?.primary)
        assertEquals(VoiceInputEngine.SystemSpeechRecognizer, route?.fallback)
    }

    @Test
    fun externalSelectedWithoutRecognizerHasNoFallback() {
        val route = VoiceInputRouting.resolve(
            selected = VoiceInputEngine.ExternalAsrkb,
            recognizerAvailable = false,
            externalAvailable = true
        )
        assertEquals(VoiceInputEngine.ExternalAsrkb, route?.primary)
        assertNull(route?.fallback)
    }

    @Test
    fun externalSelectedButMissingDelegatesToSpeechRecognizer() {
        val route = VoiceInputRouting.resolve(
            selected = VoiceInputEngine.ExternalAsrkb,
            recognizerAvailable = true,
            externalAvailable = false
        )
        assertEquals(VoiceInputEngine.SystemSpeechRecognizer, route?.primary)
        assertNull(route?.fallback)
    }

    @Test
    fun externalSelectedWithNoEngineReturnsNull() {
        assertNull(
            VoiceInputRouting.resolve(
                selected = VoiceInputEngine.ExternalAsrkb,
                recognizerAvailable = false,
                externalAvailable = false
            )
        )
    }
}
