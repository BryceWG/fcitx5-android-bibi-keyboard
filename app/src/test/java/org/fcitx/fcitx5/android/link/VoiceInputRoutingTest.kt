package org.fcitx.fcitx5.android.link

import org.fcitx.fcitx5.android.input.keyboard.VoiceInputEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceInputRoutingTest {
    @Test
    fun holdingIsScopedToActiveEngineOrOrsBothWhenUnknown() {
        val cases = listOf(
            Triple(VoiceInputEngine.ExternalAsrkb, false, false) to false,
            Triple(VoiceInputEngine.ExternalAsrkb, false, true) to false,
            Triple(VoiceInputEngine.ExternalAsrkb, true, false) to true,
            Triple(VoiceInputEngine.ExternalAsrkb, true, true) to true,
            Triple(VoiceInputEngine.SystemSpeechRecognizer, false, false) to false,
            Triple(VoiceInputEngine.SystemSpeechRecognizer, false, true) to true,
            Triple(VoiceInputEngine.SystemSpeechRecognizer, true, false) to false,
            Triple(VoiceInputEngine.SystemSpeechRecognizer, true, true) to true,
            Triple(null, false, false) to false,
            Triple(null, false, true) to true,
            Triple(null, true, false) to true,
            Triple(null, true, true) to true
        )

        cases.forEach { (inputs, expected) ->
            assertEquals(
                "engine=${inputs.first}, external=${inputs.second}, system=${inputs.third}",
                expected,
                VoiceInputRouting.isHoldingForEngine(inputs.first, inputs.second, inputs.third)
            )
        }
    }

    @Test
    fun pendingPrimaryExternalBindIsCancelledOnlyWhenSwitchingToAnotherChosenEngine() {
        val cases = listOf(
            Triple<VoiceInputEngine?, Boolean, VoiceInputEngine?>(
                VoiceInputEngine.ExternalAsrkb,
                false,
                VoiceInputEngine.SystemSpeechRecognizer
            ) to true,
            Triple(VoiceInputEngine.ExternalAsrkb, false, VoiceInputEngine.ExternalAsrkb) to false,
            Triple(VoiceInputEngine.ExternalAsrkb, false, null) to false,
            Triple(VoiceInputEngine.ExternalAsrkb, true, VoiceInputEngine.SystemSpeechRecognizer) to false,
            Triple(VoiceInputEngine.SystemSpeechRecognizer, false, VoiceInputEngine.ExternalAsrkb) to false,
            Triple(null, false, VoiceInputEngine.SystemSpeechRecognizer) to false
        )

        cases.forEach { (inputs, expected) ->
            assertEquals(
                "active=${inputs.first}, fallback=${inputs.second}, chosen=${inputs.third}",
                expected,
                VoiceInputRouting.shouldCancelPendingPrimaryExternalBind(
                    inputs.first,
                    inputs.second,
                    inputs.third
                )
            )
        }
    }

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
