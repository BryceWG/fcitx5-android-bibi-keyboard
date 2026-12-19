package org.fcitx.fcitx5.android.link

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import java.util.Locale
import timber.log.Timber

/**
 * Built-in Android SpeechRecognizer voice input, used when the user selects
 * [org.fcitx.fcitx5.android.input.keyboard.VoiceInputEngine.SystemSpeechRecognizer].
 *
 * The external BiBi Keyboard / Yanxi AIDL path stays in [AsrkbSpeechClient].
 */
object SystemSpeechRecognizerClient {
    private const val STOP_TIMEOUT_MS = 8_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val gate = SpeechSessionGate()
    private val editorGeneration = AsrkbEditorGenerationTracker()

    @Volatile
    private var holding = false
    @SuppressLint("StaticFieldLeak")
    private var serviceRef: FcitxInputMethodService? = null
    private var recognizer: SpeechRecognizer? = null
    private var sessionGeneration = 0L
    private var partialConnection: InputConnection? = null
    private var partialShown = false
    private var notifiedStart = false
    private var stopTimeout: Runnable? = null

    fun startHoldSession(service: FcitxInputMethodService) {
        runOnMain(service) { startOnMain(service) }
    }

    fun isAvailable(context: Context): Boolean =
        runCatching {
            BibiRecognitionServiceResolver.find(context) != null ||
                SpeechRecognizer.isRecognitionAvailable(context)
        }.getOrDefault(false)

    private fun startOnMain(service: FcitxInputMethodService) {
        if (holding) return
        if (recognizer != null || serviceRef != null) {
            endSession(clearPartial = true, cancel = true, notifyDone = false)
        }
        serviceRef = service
        val token = gate.begin()
        sessionGeneration = editorGeneration.currentGeneration
        holding = true
        partialConnection = null
        partialShown = false
        notifiedStart = false

        if (!hasMicPermission(service)) {
            toast(service, service.getString(R.string.speech_need_mic_permission))
            requestMicPermission(service)
            endSession(clearPartial = false, cancel = false)
            return
        }
        val bibiTarget = BibiRecognitionServiceResolver.find(service)
        if (bibiTarget == null && !SpeechRecognizer.isRecognitionAvailable(service)) {
            toast(service, service.getString(R.string.speech_engine_unavailable))
            endSession(clearPartial = false, cancel = false)
            return
        }

        // A long-press voice gesture does not commit Fcitx preedit. Commit it once
        // before we start writing raw composing text through InputConnection;
        // otherwise Fcitx's stale composing range can commit our partial mid-session.
        runCatching { service.finishComposing() }
        // finishComposing() only clears local state and commits the app preedit; tell
        // the Fcitx engine to drop its own preedit as well. The resulting empty
        // ClientPreeditEvent is a no-op once composingText is empty, so it cannot
        // clear a partial written later.
        runCatching { service.postFcitxJob { reset() } }
        try {
            val r = if (bibiTarget != null) {
                Timber.i("Targeting BiBi RecognitionService: %s", bibiTarget.flattenToShortString())
                SpeechRecognizer.createSpeechRecognizer(service, bibiTarget)
            } else {
                Timber.i("Targeting system-default SpeechRecognizer")
                SpeechRecognizer.createSpeechRecognizer(service)
            }
            recognizer = r
            r.setRecognitionListener(listener(service, token))
            r.startListening(recognizerIntent())
        } catch (t: Throwable) {
            Timber.w(t, "start failed")
            toast(service, service.getString(R.string.speech_engine_start_failed))
            endSession(clearPartial = false, cancel = false)
        }
    }

    fun stopHoldSession() {
        if (!holding) return
        holding = false
        val token = gate.activeToken
        val service = serviceRef ?: return
        val timeout = Runnable {
            if (gate.isActive(token)) {
                endSession(clearPartial = true, cancel = true)
            }
        }
        stopTimeout = timeout
        mainHandler.postDelayed(timeout, STOP_TIMEOUT_MS)
        runOnMain(service) {
            if (!gate.isActive(token)) return@runOnMain
            runCatching { recognizer?.stopListening() }.onFailure {
                Timber.w(it, "stopListening failed")
                endSession(clearPartial = true, cancel = true)
            }
        }
    }

    fun isHolding(): Boolean = holding

    internal fun onStartInput(info: EditorInfo, restarting: Boolean) {
        val previous = editorGeneration.currentGeneration
        val current = editorGeneration.onStartInput(info.asEditorIdentity(), restarting)
        if (current != previous) {
            endSession(clearPartial = true, cancel = true)
        }
    }

    internal fun onFinishInput() {
        editorGeneration.onFinishInput()
        endSession(clearPartial = true, cancel = true)
    }

    internal fun onEditorAction() {
        endSession(clearPartial = true, cancel = true)
    }

    internal fun onEditorEvent(service: FcitxInputMethodService) {
        // System speech recognition does not use Fcitx's correction observation.
    }

    internal fun onInputViewHidden() {
        endSession(clearPartial = true, cancel = true)
    }

    internal fun onServiceDestroyed(service: FcitxInputMethodService) {
        if (serviceRef === service) {
            endSession(clearPartial = true, cancel = true)
        }
    }

    private fun listener(service: FcitxInputMethodService, token: Long): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (!gate.isActive(token)) return
                notifyRecordingStarted()
            }

            override fun onBeginningOfSpeech() {
                if (!gate.isActive(token)) return
                notifyRecordingStarted()
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!gate.isActive(token)) return
                runCatching {
                    VoiceOverlayUiBridge.onAmplitude?.invoke(
                        SystemSpeechRecognizerSupport.amplitudeFromRms(rmsdB)
                    )
                }
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                if (!gate.isActive(token)) return
                val res = SystemSpeechRecognizerSupport.errorMessageRes(error)
                val message = if (res == R.string.speech_error_generic) {
                    service.getString(res, error)
                } else {
                    service.getString(res)
                }
                endSession(clearPartial = true, cancel = false)
                toast(service, message)
            }

            override fun onResults(results: Bundle?) {
                if (!gate.isActive(token)) return
                if (sessionGeneration != editorGeneration.currentGeneration) {
                    endSession(clearPartial = true, cancel = true)
                    return
                }
                val text = extractText(results)
                if (text.isBlank()) {
                    endSession(clearPartial = true, cancel = false)
                    toast(service, service.getString(R.string.speech_error_no_match))
                    return
                }
                runOnMain(service) {
                    if (!gate.isActive(token)) return@runOnMain
                    if (service.currentInputConnection == null) {
                        Timber.w("No input connection; dropping speech result")
                        endSession(clearPartial = true, cancel = false)
                        toast(
                            service,
                            service.getString(R.string.speech_error_generic, SpeechRecognizer.ERROR_CLIENT)
                        )
                        return@runOnMain
                    }
                    try {
                        // Do not call service.finishComposing() here: it would commit
                        // Fcitx's composing state (and any app composing text) before
                        // commitText, duplicating the partial. commitText replaces the
                        // raw composing text directly.
                        service.commitText(text)
                        partialShown = false
                        endSession(clearPartial = false, cancel = false)
                    } catch (t: Throwable) {
                        Timber.w(t, "commit failed")
                        toast(service, service.getString(R.string.speech_error_generic, SpeechRecognizer.ERROR_CLIENT))
                        endSession(clearPartial = true, cancel = false)
                    }
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!gate.isActive(token)) return
                if (sessionGeneration != editorGeneration.currentGeneration) {
                    endSession(clearPartial = true, cancel = true)
                    return
                }
                val text = extractText(partialResults)
                if (text.isBlank()) return
                runOnMain(service) {
                    if (!gate.isActive(token)) return@runOnMain
                    val connection = service.currentInputConnection ?: return@runOnMain
                    runCatching { connection.setComposingText(text, 1) }
                        .onSuccess {
                            partialConnection = connection
                            partialShown = true
                        }
                        .onFailure { Timber.w(it, "setComposingText failed") }
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }

    private fun notifyRecordingStarted() {
        if (notifiedStart) return
        notifiedStart = true
        runCatching { VoiceOverlayUiBridge.onRecordingStarted?.invoke() }
    }

    private fun endSession(
        clearPartial: Boolean,
        cancel: Boolean,
        notifyDone: Boolean = true
    ) {
        if (serviceRef == null && recognizer == null && !holding && gate.activeToken == 0L) return
        val oldService = serviceRef
        val oldRecognizer = recognizer
        gate.end()
        holding = false
        stopTimeout?.let { mainHandler.removeCallbacks(it) }
        stopTimeout = null
        val partial = if (clearPartial && partialShown) partialConnection else null
        partialConnection = null
        partialShown = false
        recognizer = null
        serviceRef = null
        runOnMain(oldService) {
            if (partial != null) {
                runCatching { partial.setComposingText("", 1) }
                runCatching { partial.finishComposingText() }
            }
            oldRecognizer?.let { r ->
                if (cancel) runCatching { r.cancel() }
                runCatching { r.destroy() }
            }
            // If a newer session already started, do not hide its overlay.
            if (notifyDone && gate.activeToken == 0L) {
                runCatching { VoiceOverlayUiBridge.onDone?.invoke() }
            }
        }
    }

    private fun runOnMain(service: FcitxInputMethodService?, block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else if (service != null) {
            ContextCompat.getMainExecutor(service).execute(block)
        } else {
            mainHandler.post(block)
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

    private fun recognizerIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }

    private fun extractText(results: Bundle?): String =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private fun toast(service: FcitxInputMethodService, message: String) {
        runOnMain(service) {
            runCatching {
                Toast.makeText(service, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun EditorInfo.asEditorIdentity() = AsrkbEditorIdentity(
        packageName = packageName.orEmpty(),
        fieldId = fieldId,
        inputType = inputType,
        imeOptions = imeOptions
    )
}
