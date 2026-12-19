package org.fcitx.fcitx5.android.link

import android.view.inputmethod.EditorInfo
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.keyboard.VoiceInputEngine

object VoiceInputClient {
    fun startHoldSession(service: FcitxInputMethodService) {
        when (AppPrefs.getInstance().keyboard.voiceInputEngine.getValue()) {
            VoiceInputEngine.ExternalAsrkb -> AsrkbSpeechClient.startHoldSession(service)
            VoiceInputEngine.SystemSpeechRecognizer -> SystemSpeechRecognizerClient.startHoldSession(service)
        }
    }

    fun stopHoldSession() {
        SystemSpeechRecognizerClient.stopHoldSession()
        AsrkbSpeechClient.stopHoldSession()
    }

    fun isHolding(): Boolean =
        AsrkbSpeechClient.isHolding() || SystemSpeechRecognizerClient.isHolding()

    internal fun onServiceDestroyed(service: FcitxInputMethodService) {
        AsrkbSpeechClient.onServiceDestroyed(service)
        SystemSpeechRecognizerClient.onServiceDestroyed(service)
    }

    internal fun onStartInput(info: EditorInfo, restarting: Boolean) {
        AsrkbSpeechClient.onStartInput(info, restarting)
        SystemSpeechRecognizerClient.onStartInput(info, restarting)
    }

    internal fun onFinishInput() {
        AsrkbSpeechClient.onFinishInput()
        SystemSpeechRecognizerClient.onFinishInput()
    }

    internal fun onEditorAction() {
        AsrkbSpeechClient.onEditorAction()
        SystemSpeechRecognizerClient.onEditorAction()
    }

    /**
     * Enter/return that is sent as a key event (not performEditorAction).
     * Only the system engine needs to cancel here; external AIDL behavior is
     * intentionally unchanged.
     */
    internal fun onReturnKey() {
        SystemSpeechRecognizerClient.onEditorAction()
    }

    internal fun onEditorEvent(service: FcitxInputMethodService) {
        AsrkbSpeechClient.onEditorEvent(service)
        SystemSpeechRecognizerClient.onEditorEvent(service)
    }

    internal fun onInputViewHidden() {
        SystemSpeechRecognizerClient.onInputViewHidden()
    }
}
