package org.fcitx.fcitx5.android.link

import android.speech.SpeechRecognizer
import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R

internal object SystemSpeechRecognizerSupport {
    fun amplitudeFromRms(rmsDb: Float): Float = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)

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
