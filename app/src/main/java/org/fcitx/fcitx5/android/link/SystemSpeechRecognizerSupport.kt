package org.fcitx.fcitx5.android.link

import android.speech.SpeechRecognizer
import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R

internal object SystemSpeechRecognizerSupport {
    fun amplitudeFromRms(rmsDb: Float): Float = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)

    /**
     * BiBi maps 0..1 amplitude to RMS -2..10; a muted/zero-filled capture reports -2.
     * Anything above this threshold means the session received at least some real audio.
     */
    fun isAudibleRms(rmsDb: Float): Boolean = rmsDb > -1.8f

    /**
     * A ready-but-silent session that ends with "no match"/"audio" is the
     * signature of the background microphone being silenced by Android/MIUI.
     * Real speech or network/permission failures are not treated as muted.
     */
    fun isMutedAudioFailure(error: Int, hadAudibleRms: Boolean): Boolean =
        !hadAudibleRms && when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_AUDIO -> true
            else -> false
        }

    fun shouldCancelAfterError(error: Int): Boolean = when (error) {
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
        SpeechRecognizer.ERROR_AUDIO -> true
        else -> false
    }

    @StringRes
    fun errorMessageRes(error: Int): Int = when (error) {
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> R.string.speech_error_network
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> R.string.speech_error_no_match
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> R.string.speech_error_busy
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.speech_error_permission
        SpeechRecognizer.ERROR_AUDIO -> R.string.speech_error_audio
        else -> R.string.speech_error_generic
    }
}
