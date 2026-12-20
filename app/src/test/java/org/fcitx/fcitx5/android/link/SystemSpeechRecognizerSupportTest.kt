package org.fcitx.fcitx5.android.link

import android.speech.SpeechRecognizer
import org.fcitx.fcitx5.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemSpeechRecognizerSupportTest {
    @Test
    fun rmsMapsToOverlayAmplitude() {
        assertEquals(0f, SystemSpeechRecognizerSupport.amplitudeFromRms(-100f), 0.0001f)
        assertEquals(0f, SystemSpeechRecognizerSupport.amplitudeFromRms(-2f), 0.0001f)
        assertEquals(0.5f, SystemSpeechRecognizerSupport.amplitudeFromRms(4f), 0.0001f)
        assertEquals(1f, SystemSpeechRecognizerSupport.amplitudeFromRms(10f), 0.0001f)
        assertEquals(1f, SystemSpeechRecognizerSupport.amplitudeFromRms(100f), 0.0001f)
    }

    @Test
    fun audibleRmsDistinguishesMutedCapture() {
        assertTrue(!SystemSpeechRecognizerSupport.isAudibleRms(-2f))
        assertFalse(SystemSpeechRecognizerSupport.isAudibleRms(-1.8001f))
        assertTrue(!SystemSpeechRecognizerSupport.isAudibleRms(-1.8f))
        assertTrue(SystemSpeechRecognizerSupport.isAudibleRms(-1.7999f))
        assertTrue(SystemSpeechRecognizerSupport.isAudibleRms(-1.5f))
        assertTrue(SystemSpeechRecognizerSupport.isAudibleRms(0f))
    }

    @Test
    fun cancelPolicyOnlyCancelsBusyDisconnectedAndAudioErrors() {
        val cases = listOf(
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY to true,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED to true,
            SpeechRecognizer.ERROR_AUDIO to true,
            SpeechRecognizer.ERROR_CLIENT to false,
            SpeechRecognizer.ERROR_NO_MATCH to false,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT to false,
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS to false,
            SpeechRecognizer.ERROR_NETWORK to false,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT to false,
            SpeechRecognizer.ERROR_SERVER to false,
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS to false,
            123456 to false
        )

        cases.forEach { (error, expected) ->
            assertEquals("error $error", expected, SystemSpeechRecognizerSupport.shouldCancelAfterError(error))
        }
    }

    @Test
    fun mutedAudioClassifierRequiresSilentCaptureAndMutedError() {
        val errors = listOf(
            SpeechRecognizer.ERROR_NO_MATCH to true,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT to true,
            SpeechRecognizer.ERROR_AUDIO to true,
            SpeechRecognizer.ERROR_NETWORK to false,
            SpeechRecognizer.ERROR_CLIENT to false
        )

        errors.forEach { (error, expectedWhenSilent) ->
            assertEquals(
                "silent error $error",
                expectedWhenSilent,
                SystemSpeechRecognizerSupport.isMutedAudioFailure(error, hadAudibleRms = false)
            )
            assertFalse(
                "audible error $error",
                SystemSpeechRecognizerSupport.isMutedAudioFailure(error, hadAudibleRms = true)
            )
        }
    }

    @Test
    fun mutedAudioFailureOnlyMatchesSilentNoAudioErrors() {
        assertTrue(
            SystemSpeechRecognizerSupport.isMutedAudioFailure(SpeechRecognizer.ERROR_NO_MATCH, false)
        )
        assertTrue(
            SystemSpeechRecognizerSupport.isMutedAudioFailure(
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                false
            )
        )
        assertTrue(
            SystemSpeechRecognizerSupport.isMutedAudioFailure(SpeechRecognizer.ERROR_AUDIO, false)
        )
        assertTrue(
            !SystemSpeechRecognizerSupport.isMutedAudioFailure(SpeechRecognizer.ERROR_NO_MATCH, true)
        )
        assertTrue(
            !SystemSpeechRecognizerSupport.isMutedAudioFailure(SpeechRecognizer.ERROR_NETWORK, false)
        )
        assertTrue(
            !SystemSpeechRecognizerSupport.isMutedAudioFailure(
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
                false
            )
        )
    }

    @Test
    fun errorCodesMapToStableMessages() {
        assertEquals(
            R.string.speech_error_network,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_NETWORK)
        )
        assertEquals(
            R.string.speech_error_network,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
        )
        assertEquals(
            R.string.speech_error_network,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_SERVER)
        )
        assertEquals(
            R.string.speech_error_network,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_SERVER_DISCONNECTED)
        )
        assertEquals(
            R.string.speech_error_no_match,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_NO_MATCH)
        )
        assertEquals(
            R.string.speech_error_no_match,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        )
        assertEquals(
            R.string.speech_error_busy,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        )
        assertEquals(
            R.string.speech_error_busy,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_TOO_MANY_REQUESTS)
        )
        assertEquals(
            R.string.speech_error_permission,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        )
        assertEquals(
            R.string.speech_error_audio,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_AUDIO)
        )
        assertEquals(
            R.string.speech_error_generic,
            SystemSpeechRecognizerSupport.errorMessageRes(123456)
        )
        assertEquals(
            R.string.speech_error_generic,
            SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_CLIENT)
        )
        assertTrue(SystemSpeechRecognizerSupport.errorMessageRes(SpeechRecognizer.ERROR_CLIENT) != 0)
    }
}
