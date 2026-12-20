package org.fcitx.fcitx5.android.link

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.keyboard.VoiceInputEngine
import timber.log.Timber

/**
 * Single entry point for the spacebar voice gesture. It resolves the selected
 * engine, delegates to the other engine once when the selected one has no usable
 * service, and keeps the existing engine clients' lifecycle hooks wired.
 */
object VoiceInputClient {
    @Volatile
    private var activeEngine: VoiceInputEngine? = null
    @Volatile
    private var activeFallback: Boolean = false
    @Volatile
    private var stickyFallbackToastShown: Boolean = false

    fun startHoldSession(service: FcitxInputMethodService) {
        val selected = AppPrefs.getInstance().keyboard.voiceInputEngine.getValue()
        val recognizerAvailable = SystemSpeechRecognizerClient.isAvailable(service)
        val externalAvailable = AsrkbSpeechClient.isAvailable(service)
        // BiBi running in the background is silenced by Android's while-in-use
        // AppOps/audio policy (SpeechRecognizer sessions then get zero-filled
        // audio). After detecting that, prefer AIDL, where Fcitx itself records
        // in the foreground IME process.
        val stickyAidlFallback = selected == VoiceInputEngine.SystemSpeechRecognizer &&
            externalAvailable &&
            SystemSpeechRecognizerClient.isAidlFallbackRecommended()
        val route = if (stickyAidlFallback) {
            VoiceInputRoute(
                primary = VoiceInputEngine.ExternalAsrkb,
                fallback = if (recognizerAvailable) VoiceInputEngine.SystemSpeechRecognizer else null
            )
        } else {
            VoiceInputRouting.resolve(selected, recognizerAvailable, externalAvailable)
        }

        if (VoiceInputRouting.shouldCancelPendingPrimaryExternalBind(
                activeEngine = activeEngine,
                activeFallback = activeFallback,
                chosenEngine = route?.primary ?: selected
            ) && AsrkbSpeechClient.cancelPendingBindIfAny()
        ) {
            clearActive()
        }

        if (route == null) {
            if (isHolding()) return
            Timber.i(
                "No voice engine available (selected=%s, recognizer=%s, external=%s)",
                selected, recognizerAvailable, externalAvailable
            )
            clearActive()
            hideOverlayAndToast(service, R.string.voice_input_no_engine_available)
            return
        }
        if (isHolding()) return
        if (activeFallback && activeEngine == VoiceInputEngine.ExternalAsrkb &&
            AsrkbSpeechClient.isVoiceSessionPending()
        ) {
            AsrkbSpeechClient.cancelHoldSession()
            clearActive()
        }

        if (!hasMicPermission(service)) {
            Timber.i("Missing RECORD_AUDIO before starting %s; prompting", route.primary)
            clearActive()
            hideOverlayAndToast(service, R.string.speech_need_mic_permission)
            requestMicPermission(service)
            return
        }

        activeEngine = route.primary
        activeFallback = route.primary != selected
        if (activeFallback) {
            if (stickyAidlFallback) {
                Timber.i("SpeechRecognizer audio was muted; using AIDL engine")
                if (!stickyFallbackToastShown) {
                    stickyFallbackToastShown = true
                    toast(service, service.getString(R.string.voice_input_fallback_muted_to_external))
                }
            } else {
                Timber.i("Selected %s unavailable; delegating to %s", selected, route.primary)
                val message = if (route.primary == VoiceInputEngine.SystemSpeechRecognizer) {
                    R.string.voice_input_fallback_to_system
                } else {
                    R.string.voice_input_fallback_to_external
                }
                toast(service, service.getString(message))
            }
        }

        when (route.primary) {
            VoiceInputEngine.ExternalAsrkb -> AsrkbSpeechClient.startHoldSession(service)
            VoiceInputEngine.SystemSpeechRecognizer -> SystemSpeechRecognizerClient.startHoldSession(service)
        }
    }

    fun stopHoldSession() {
        SystemSpeechRecognizerClient.stopHoldSession()
        AsrkbSpeechClient.stopHoldSession()
    }

    fun isHolding(): Boolean = VoiceInputRouting.isHoldingForEngine(
        activeEngine = activeEngine,
        externalHolding = AsrkbSpeechClient.isHolding(),
        systemHolding = SystemSpeechRecognizerClient.isHolding()
    )

    internal fun canStartAidlFallback(service: FcitxInputMethodService): Boolean =
        !AsrkbSpeechClient.isHolding() &&
            hasMicPermission(service) &&
            AsrkbSpeechClient.isAvailable(service)

    /**
     * Called from SystemSpeechRecognizerClient.onError when a ready session
     * produced no audible RMS (BiBi muted in background). The SpeechRecognizer
     * session has just been ended and its overlay is still visible, so start
     * the AIDL engine for the remainder of the same long-press.
     */
    internal fun startAidlFallbackSession(service: FcitxInputMethodService): Boolean {
        if (isHolding()) return false
        if (!hasMicPermission(service) || !AsrkbSpeechClient.isAvailable(service)) return false
        activeEngine = VoiceInputEngine.ExternalAsrkb
        activeFallback = true
        AsrkbSpeechClient.startHoldSession(service)
        return true
    }

    internal fun onServiceDestroyed(service: FcitxInputMethodService) {
        AsrkbSpeechClient.onServiceDestroyed(service)
        SystemSpeechRecognizerClient.onServiceDestroyed(service)
        clearActive()
    }

    internal fun onStartInput(info: EditorInfo, restarting: Boolean) {
        val externalGenerationChanged = AsrkbSpeechClient.onStartInput(info, restarting)
        SystemSpeechRecognizerClient.onStartInput(info, restarting)
        if (activeFallback && activeEngine == VoiceInputEngine.ExternalAsrkb &&
            externalGenerationChanged
        ) {
            hideOverlay()
            clearActive()
        }
    }

    internal fun onFinishInput() {
        cancelFallbackExternalIfNeeded()
        AsrkbSpeechClient.onFinishInput()
        SystemSpeechRecognizerClient.onFinishInput()
    }

    internal fun onEditorAction() {
        cancelFallbackExternalIfNeeded()
        AsrkbSpeechClient.onEditorAction()
        SystemSpeechRecognizerClient.onEditorAction()
    }

    /**
     * Enter/return that is sent as a key event (not performEditorAction).
     * The system engine always cancels here; external AIDL behavior is unchanged
     * unless it is the active fallback, in which case it is cancelled too.
     */
    internal fun onReturnKey() {
        SystemSpeechRecognizerClient.onEditorAction()
        cancelFallbackExternalIfNeeded()
    }

    internal fun onEditorEvent(service: FcitxInputMethodService) {
        AsrkbSpeechClient.onEditorEvent(service)
        SystemSpeechRecognizerClient.onEditorEvent(service)
    }

    internal fun onInputViewHidden() {
        SystemSpeechRecognizerClient.onInputViewHidden()
        AsrkbSpeechClient.onInputViewHidden()
        if (activeEngine == VoiceInputEngine.ExternalAsrkb) clearActive()
    }

    private fun cancelFallbackExternalIfNeeded() {
        if (activeFallback && activeEngine == VoiceInputEngine.ExternalAsrkb) {
            if (AsrkbSpeechClient.isVoiceSessionPending()) {
                AsrkbSpeechClient.cancelHoldSession()
                hideOverlay()
            }
            clearActive()
        }
    }

    private fun clearActive() {
        activeEngine = null
        activeFallback = false
    }

    private fun hideOverlay() {
        runCatching { VoiceOverlayUiBridge.onDone?.invoke() }
    }

    private fun hideOverlayAndToast(service: FcitxInputMethodService, messageRes: Int) {
        hideOverlay()
        toast(service, service.getString(messageRes))
    }

    private fun toast(service: FcitxInputMethodService, message: String) {
        ContextCompat.getMainExecutor(service).execute {
            runCatching { Toast.makeText(service, message, Toast.LENGTH_SHORT).show() }
        }
    }

    private fun hasMicPermission(service: FcitxInputMethodService): Boolean =
        ContextCompat.checkSelfPermission(service, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestMicPermission(service: FcitxInputMethodService) {
        val intent = Intent(service, MicPermissionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { service.startActivity(intent) }.onFailure {
            Timber.w(it, "Failed to start MicPermissionActivity")
        }
    }
}
