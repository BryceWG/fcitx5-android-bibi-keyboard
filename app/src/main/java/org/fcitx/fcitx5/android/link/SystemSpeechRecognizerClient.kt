package org.fcitx.fcitx5.android.link

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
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

internal fun shouldDrainSpeechRecognizer(
    hadActiveSession: Boolean,
    sameRecognizer: Boolean,
    cancelInFlight: Boolean
): Boolean = sameRecognizer && (hadActiveSession || cancelInFlight)

internal fun canReleaseSpeechDrainWaiter(
    boundToken: Long,
    currentPendingToken: Long,
    boundRequestId: Long,
    currentRequestId: Long,
    hasPendingStart: Boolean
): Boolean = hasPendingStart && boundToken != 0L &&
    boundToken == currentPendingToken && boundRequestId == currentRequestId

/**
 * Built-in Android SpeechRecognizer voice input, used when the user selects
 * [org.fcitx.fcitx5.android.input.keyboard.VoiceInputEngine.SystemSpeechRecognizer].
 *
 * The external BiBi Keyboard / Yanxi AIDL path stays in [AsrkbSpeechClient].
 *
 * BiBi Keyboard 4.7.1's RecognitionService can hang during a second bind
 * (the system service record stays in executeNesting with binder=null /
 * received=false), which makes every session after the first one open no
 * microphone and deliver no callback. Keep the SpeechRecognizer instance
 * alive between sessions and only destroy it when the target changes or the
 * IME service is destroyed; this reuses the already-bound service instead of
 * triggering another bind.
 */
object SystemSpeechRecognizerClient {
    private const val STOP_TIMEOUT_MS = 8_000L
    private const val READY_TIMEOUT_MS = 6_000L
    private const val PREEMPT_SETTLE_MS = 250L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val gate = SpeechSessionGate()
    private val preemptGate = SpeechPreemptGate()
    private val editorGeneration = AsrkbEditorGenerationTracker()

    @Volatile
    private var holding = false
    @SuppressLint("StaticFieldLeak")
    private var serviceRef: FcitxInputMethodService? = null
    @SuppressLint("StaticFieldLeak")
    private var recognizerOwner: FcitxInputMethodService? = null
    private var recognizer: SpeechRecognizer? = null
    /**
     * "" for the system-default recognizer, or ComponentName.flattenToString()
     * for an explicit BiBi target; null when no recognizer has been created yet.
     */
    private var recognizerTargetKey: String? = null
    private var sessionGeneration = 0L
    private var partialConnection: InputConnection? = null
    private var partialShown = false
    private var notifiedStart = false
    private var sessionHadAudibleRms = false

    /**
     * BiBi is not the system-default recognition service, so Android may silence
     * its background AudioRecord (AppOps OP_RECORD_AUDIO / idle uid). Once we see
     * a ready-but-silent session, remember it and route later space gestures to
     * the AIDL engine (which records in Fcitx's foreground IME process).
     */
    @Volatile
    private var aidlFallbackRecommended = false

    private var stopTimeout: Runnable? = null
    private var readyTimeout: Runnable? = null
    private var pendingStart: Runnable? = null
    private var pendingStartToken = 0L
    private var pendingStartService: FcitxInputMethodService? = null
    private var pendingStartSameRecognizer = false
    private var pendingStartTarget: ComponentName? = null
    private var pendingStartTargetKey = ""
    private var terminalReleasedToken = 0L
    private var startRequestId = 0L
    private var cancelInFlightDrain = false
    private var cancelDrainToken = 0L
    private var cancelDrainEpoch = 0L
    private var drainListenerInstalled = false
    private var drainWaiterToken = 0L
    private var drainWaiterRequestId = 0L
    private var drainWaiterAbandoned = false

    internal fun isAidlFallbackRecommended(): Boolean = aidlFallbackRecommended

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
        if (drainListenerInstalled && drainWaiterAbandoned) {
            runCatching { VoiceOverlayUiBridge.onDone?.invoke() }
            toast(service, service.getString(R.string.speech_engine_start_failed))
            return
        }

        if (!hasMicPermission(service)) {
            endSession(clearPartial = true, cancel = true, notifyDone = false, keepRecognizer = true)
            runCatching { VoiceOverlayUiBridge.onDone?.invoke() }
            toast(service, service.getString(R.string.speech_need_mic_permission))
            requestMicPermission(service)
            return
        }
        val bibiTarget = BibiRecognitionServiceResolver.find(service)
        if (bibiTarget == null && !SpeechRecognizer.isRecognitionAvailable(service)) {
            endSession(clearPartial = true, cancel = true, notifyDone = false, keepRecognizer = true)
            runCatching { VoiceOverlayUiBridge.onDone?.invoke() }
            toast(service, service.getString(R.string.speech_engine_unavailable))
            return
        }
        val targetKey = bibiTarget?.flattenToString() ?: ""
        val sameRecognizer = recognizer != null &&
            recognizerTargetKey == targetKey &&
            recognizerOwner === service

        val hadActiveSession = serviceRef != null || gate.activeToken != 0L || partialShown
        val shouldDrain = shouldDrainSpeechRecognizer(
            hadActiveSession = hadActiveSession,
            sameRecognizer = sameRecognizer,
            cancelInFlight = cancelInFlightDrain
        )
        val drainAlreadyInstalled = drainListenerInstalled

        // Invalidate any previous press before replacing its session/listener.
        // A drain listener stays bound to its original request; only that
        // request can be released by this cancel operation's terminal callback.
        cancelPendingStart()

        // A drain listener must own terminal callbacks before cancel() is sent.
        // endSession clears UI/session state here but leaves the recognizer alive
        // when the target is unchanged.
        if (hadActiveSession) {
            endSession(
                clearPartial = true,
                cancel = !shouldDrain,
                notifyDone = false,
                keepRecognizer = sameRecognizer
            )
        }
        if (recognizer != null && !sameRecognizer) {
            // Target changed (BiBi installed/removed or a different package won).
            destroyRecognizer(service)
        }

        serviceRef = service
        val token = gate.begin()
        sessionGeneration = editorGeneration.currentGeneration
        holding = true
        partialConnection = null
        partialShown = false
        notifiedStart = false
        sessionHadAudibleRms = false

        // A long-press voice gesture does not commit Fcitx preedit. Commit it once
        // before we start writing raw composing text through InputConnection;
        // otherwise Fcitx's stale composing range can commit our partial mid-session.
        runCatching { service.finishComposing() }
        // finishComposing() only clears local state and commits the app preedit; tell
        // the Fcitx engine to drop its own preedit as well. The resulting empty
        // ClientPreeditEvent is a no-op once composingText is empty, so it cannot
        // clear a partial written later.
        runCatching { service.postFcitxJob { reset() } }

        val waitForDrain = preemptGate.begin(token, shouldDrain)
        if (waitForDrain) {
            val requestId = startRequestId
            val r = recognizer
            if (r == null) {
                // Defensive only: sameRecognizer implies a non-null instance.
                beginListening(service, token, sameRecognizer = false, bibiTarget, targetKey)
                return
            }
            if (hadActiveSession) {
                cancelInFlightDrain = true
            }
            val timeout = Runnable {
                if (startRequestId != requestId || pendingStartToken != token) return@Runnable
                if (preemptGate.onTimeout(token)) {
                    if (drainWaiterToken == token && drainWaiterRequestId == requestId) {
                        drainWaiterToken = 0L
                        drainWaiterRequestId = 0L
                        drainWaiterAbandoned = true
                    }
                    pendingStart = null
                    pendingStartToken = 0L
                    pendingStartService = null
                    pendingStartSameRecognizer = false
                    pendingStartTarget = null
                    pendingStartTargetKey = ""
                    terminalReleasedToken = 0L
                    Timber.w("Speech recognizer preempt drain timed out; failing this press closed")
                    endSession(clearPartial = true, cancel = false, notifyDone = true, keepRecognizer = true)
                    toast(service, service.getString(R.string.speech_engine_start_failed))
                }
            }
            pendingStart = timeout
            pendingStartToken = token
            pendingStartService = service
            pendingStartSameRecognizer = sameRecognizer
            pendingStartTarget = bibiTarget
            pendingStartTargetKey = targetKey
            terminalReleasedToken = 0L
            if (drainListenerInstalled && drainWaiterToken == 0L && !drainWaiterAbandoned) {
                drainWaiterToken = token
                drainWaiterRequestId = requestId
            }
            mainHandler.postDelayed(timeout, PREEMPT_SETTLE_MS)
            // The intermediate listener has no session content callbacks. Install
            // it before cancel() so even a fast terminal cannot hit the next user
            // listener.
            if (!drainListenerInstalled) {
                installDrainListener(service, r)
            }
            if (hadActiveSession && !drainAlreadyInstalled) {
                runCatching { r.cancel() }.onFailure { Timber.w(it, "cancel before drain failed") }
            }
        } else {
            beginListening(service, token, sameRecognizer, bibiTarget, targetKey)
        }
    }

    private fun beginListening(
        service: FcitxInputMethodService,
        token: Long,
        sameRecognizer: Boolean,
        bibiTarget: ComponentName?,
        targetKey: String
    ) {
        if (!holding || !gate.isActive(token)) return
        try {
            val r = if (sameRecognizer && recognizer != null) {
                Timber.i("Reusing SpeechRecognizer for %s", targetKey.ifEmpty { "system-default" })
                recognizer!!
            } else {
                val created = if (bibiTarget != null) {
                    Timber.i("Targeting BiBi RecognitionService: %s", bibiTarget.flattenToShortString())
                    SpeechRecognizer.createSpeechRecognizer(service, bibiTarget)
                } else {
                    Timber.i("Targeting system-default SpeechRecognizer")
                    SpeechRecognizer.createSpeechRecognizer(service)
                }
                recognizer = created
                recognizerTargetKey = targetKey
                recognizerOwner = service
                created
            }
            r.setRecognitionListener(listener(service, token))
            r.startListening(recognizerIntent())
            scheduleReadyTimeout(service, token)
        } catch (t: Throwable) {
            Timber.w(t, "start failed")
            toast(service, service.getString(R.string.speech_engine_start_failed))
            // Same-target reuse avoids the known BiBi second-bind hang. A fresh
            // instance created for a changed target can safely be discarded.
            endSession(clearPartial = false, cancel = false, keepRecognizer = sameRecognizer)
        }
    }

    private fun installDrainListener(service: FcitxInputMethodService?, r: SpeechRecognizer) {
        val epoch = ++cancelDrainEpoch
        cancelDrainToken = epoch
        cancelInFlightDrain = true
        drainListenerInstalled = true
        drainWaiterToken = pendingStartToken
        drainWaiterRequestId = if (pendingStartToken != 0L) startRequestId else 0L
        drainWaiterAbandoned = false
        val listener = object : RecognitionListener {
            private fun terminal() {
                mainHandler.post {
                    if (!drainListenerInstalled || cancelDrainToken != epoch) return@post
                    val token = drainWaiterToken
                    val requestId = drainWaiterRequestId
                    if (canReleaseSpeechDrainWaiter(
                            boundToken = token,
                            currentPendingToken = pendingStartToken,
                            boundRequestId = requestId,
                            currentRequestId = startRequestId,
                            hasPendingStart = pendingStart != null
                        ) && preemptGate.onTerminal(token)
                    ) {
                        val nextService = pendingStartService ?: service ?: return@post
                        val sameRecognizer = pendingStartSameRecognizer
                        val target = pendingStartTarget
                        val targetKey = pendingStartTargetKey
                        cancelDrainToken = 0L
                        cancelInFlightDrain = false
                        drainListenerInstalled = false
                        drainWaiterToken = 0L
                        drainWaiterRequestId = 0L
                        drainWaiterAbandoned = false
                        terminalReleasedToken = token
                        startNow(nextService, token, requestId, sameRecognizer, target, targetKey)
                    } else {
                        // A terminal arriving after timeout/release settles the old
                        // remote session, but never authorizes an expired request.
                        cancelDrainToken = 0L
                        cancelInFlightDrain = false
                        drainListenerInstalled = false
                        drainWaiterToken = 0L
                        drainWaiterRequestId = 0L
                        drainWaiterAbandoned = false
                    }
                }
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onError(error: Int) = terminal()
            override fun onResults(results: Bundle?) = terminal()
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        }
        runCatching { r.setRecognitionListener(listener) }
            .onFailure { Timber.w(it, "Failed to install SpeechRecognizer drain listener") }
    }

    private fun startNow(
        service: FcitxInputMethodService,
        token: Long,
        requestId: Long,
        sameRecognizer: Boolean,
        bibiTarget: ComponentName?,
        targetKey: String
    ) {
        if (startRequestId != requestId || pendingStartToken != token || pendingStart == null ||
            terminalReleasedToken != token || preemptGate.isPending(token) ||
            !holding || !gate.isActive(token)
        ) return

        pendingStart?.let { mainHandler.removeCallbacks(it) }
        pendingStart = null
        pendingStartToken = 0L
        pendingStartService = null
        pendingStartSameRecognizer = false
        pendingStartTarget = null
        pendingStartTargetKey = ""
        terminalReleasedToken = 0L
        beginListening(service, token, sameRecognizer, bibiTarget, targetKey)
    }

    /** Returns whether a waiting start was cancelled; the old drain listener survives. */
    private fun cancelPendingStart(): Boolean {
        val token = pendingStartToken
        val wasPending = pendingStart != null && token != 0L
        if (wasPending && drainWaiterToken == token) {
            drainWaiterToken = 0L
            drainWaiterRequestId = 0L
            drainWaiterAbandoned = true
        }
        pendingStart?.let { mainHandler.removeCallbacks(it) }
        pendingStart = null
        pendingStartToken = 0L
        pendingStartService = null
        pendingStartSameRecognizer = false
        pendingStartTarget = null
        pendingStartTargetKey = ""
        terminalReleasedToken = 0L
        if (token != 0L) preemptGate.cancel(token)
        startRequestId++
        return wasPending
    }

    fun stopHoldSession() {
        val service = serviceRef ?: recognizerOwner
        runOnMain(service) {
            // A press released while waiting for a prior remote terminal must be
            // cancelled even though stopListening() was never called for it.
            if (pendingStart != null) {
                holding = false
                cancelPendingStart()
                endSession(clearPartial = true, cancel = false, notifyDone = true, keepRecognizer = true)
                return@runOnMain
            }
            if (!holding) return@runOnMain
            holding = false
            val token = gate.activeToken
            if (service == null) return@runOnMain
            val timeout = Runnable {
                if (gate.isActive(token)) {
                    endSession(clearPartial = true, cancel = true, keepRecognizer = true)
                }
            }
            stopTimeout = timeout
            mainHandler.postDelayed(timeout, STOP_TIMEOUT_MS)
            if (!gate.isActive(token)) return@runOnMain
            runCatching { recognizer?.stopListening() }.onFailure {
                Timber.w(it, "stopListening failed")
                endSession(clearPartial = true, cancel = true, keepRecognizer = true)
            }
        }
    }

    fun isHolding(): Boolean = holding

    internal fun onStartInput(info: EditorInfo, restarting: Boolean) {
        val cancelledPendingStart = cancelPendingStart()
        val previous = editorGeneration.currentGeneration
        val current = editorGeneration.onStartInput(info.asEditorIdentity(), restarting)
        if (current != previous) {
            endSession(clearPartial = true, cancel = true, keepRecognizer = true)
        } else if (cancelledPendingStart) {
            endSession(clearPartial = true, cancel = false, notifyDone = true, keepRecognizer = true)
        }
    }

    internal fun onFinishInput() {
        editorGeneration.onFinishInput()
        cancelPendingStart()
        endSession(clearPartial = true, cancel = true, keepRecognizer = true)
    }

    internal fun onEditorAction() {
        cancelPendingStart()
        endSession(clearPartial = true, cancel = true, keepRecognizer = true)
    }

    internal fun onEditorEvent(service: FcitxInputMethodService) {
        // System speech recognition does not use Fcitx's correction observation.
    }

    internal fun onInputViewHidden() {
        cancelPendingStart()
        endSession(clearPartial = true, cancel = true, keepRecognizer = true)
    }

    internal fun onServiceDestroyed(service: FcitxInputMethodService) {
        if (serviceRef === service || recognizerOwner === service) {
            cancelPendingStart()
            endSession(clearPartial = true, cancel = true, notifyDone = true, keepRecognizer = false)
            destroyRecognizer(service)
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
                if (SystemSpeechRecognizerSupport.isAudibleRms(rmsdB)) {
                    sessionHadAudibleRms = true
                }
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
                if (error == SpeechRecognizer.ERROR_CLIENT && !notifiedStart && !sessionHadAudibleRms) {
                    // A vendor can dispatch the previous session's cancel error
                    // after this listener is installed. Fail closed; do not
                    // cancel recursively or risk starting another transaction.
                    Timber.w("Ignoring pre-ready ERROR_CLIENT as a possible late cancel callback")
                    endSession(clearPartial = true, cancel = false, keepRecognizer = true)
                    toast(service, service.getString(R.string.speech_engine_start_failed))
                    return
                }
                val noAudioError = SystemSpeechRecognizerSupport.isMutedAudioFailure(
                    error,
                    sessionHadAudibleRms
                )
                if (noAudioError) {
                    aidlFallbackRecommended = true
                    val canFallbackNow = holding && VoiceInputClient.canStartAidlFallback(service)
                    endSession(
                        clearPartial = true,
                        cancel = canFallbackNow,
                        notifyDone = !canFallbackNow,
                        keepRecognizer = true
                    )
                    if (canFallbackNow && VoiceInputClient.startAidlFallbackSession(service)) {
                        toast(service, service.getString(R.string.voice_input_fallback_muted_to_external))
                        return
                    }
                    runCatching { VoiceOverlayUiBridge.onDone?.invoke() }
                    toast(service, service.getString(R.string.speech_error_no_mic_data))
                    return
                }
                val res = SystemSpeechRecognizerSupport.errorMessageRes(error)
                val message = if (res == R.string.speech_error_generic) {
                    service.getString(res, error)
                } else {
                    service.getString(res)
                }
                // Only selected failures justify cancel. ERROR_CLIENT may itself
                // be the delayed callback from an earlier cancel request.
                val shouldCancel = SystemSpeechRecognizerSupport.shouldCancelAfterError(error)
                endSession(clearPartial = true, cancel = shouldCancel, keepRecognizer = true)
                toast(service, message)
            }

            override fun onResults(results: Bundle?) {
                if (!gate.isActive(token)) return
                if (sessionGeneration != editorGeneration.currentGeneration) {
                    endSession(clearPartial = true, cancel = true, keepRecognizer = true)
                    return
                }
                val text = extractText(results)
                if (text.isBlank()) {
                    endSession(clearPartial = true, cancel = false, keepRecognizer = true)
                    toast(service, service.getString(R.string.speech_error_no_match))
                    return
                }
                runOnMain(service) {
                    if (!gate.isActive(token)) return@runOnMain
                    if (service.currentInputConnection == null) {
                        Timber.w("No input connection; dropping speech result")
                        endSession(clearPartial = true, cancel = false, keepRecognizer = true)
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
                        endSession(clearPartial = false, cancel = false, keepRecognizer = true)
                    } catch (t: Throwable) {
                        Timber.w(t, "commit failed")
                        toast(service, service.getString(R.string.speech_error_generic, SpeechRecognizer.ERROR_CLIENT))
                        endSession(clearPartial = true, cancel = false, keepRecognizer = true)
                    }
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!gate.isActive(token)) return
                if (sessionGeneration != editorGeneration.currentGeneration) {
                    endSession(clearPartial = true, cancel = true, keepRecognizer = true)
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
        cancelReadyTimeout()
        runCatching { VoiceOverlayUiBridge.onRecordingStarted?.invoke() }
    }

    private fun scheduleReadyTimeout(service: FcitxInputMethodService, token: Long) {
        cancelReadyTimeout()
        val timeout = Runnable {
            if (gate.isActive(token) && !notifiedStart) {
                Timber.w("Speech recognizer did not become ready; cancelling this session")
                endSession(clearPartial = true, cancel = true, keepRecognizer = true)
                toast(service, service.getString(R.string.speech_engine_start_failed))
            }
        }
        readyTimeout = timeout
        mainHandler.postDelayed(timeout, READY_TIMEOUT_MS)
    }

    private fun cancelReadyTimeout() {
        readyTimeout?.let { mainHandler.removeCallbacks(it) }
        readyTimeout = null
    }

    private fun destroyRecognizer(fallbackService: FcitxInputMethodService? = null) {
        val old = recognizer
        val owner = recognizerOwner ?: fallbackService ?: serviceRef
        recognizer = null
        recognizerTargetKey = null
        recognizerOwner = null
        cancelInFlightDrain = false
        cancelDrainToken = 0L
        drainListenerInstalled = false
        if (old != null) {
            runOnMain(owner) {
                runCatching { old.cancel() }
                runCatching { old.destroy() }
            }
        }
    }

    private fun endSession(
        clearPartial: Boolean,
        cancel: Boolean,
        notifyDone: Boolean = true,
        keepRecognizer: Boolean = true
    ) {
        val hasSession = serviceRef != null || holding || gate.activeToken != 0L || partialShown
        val destroyNow = !keepRecognizer && recognizer != null
        cancelPendingStart()
        if (!hasSession && !destroyNow) return
        val oldService = serviceRef ?: recognizerOwner
        val oldRecognizer = recognizer
        val wasDrainListenerInstalled = drainListenerInstalled
        gate.end()
        holding = false
        stopTimeout?.let { mainHandler.removeCallbacks(it) }
        stopTimeout = null
        cancelReadyTimeout()
        val partial = if (clearPartial && partialShown) partialConnection else null
        partialConnection = null
        partialShown = false
        serviceRef = null
        if (destroyNow) {
            recognizer = null
            recognizerTargetKey = null
            recognizerOwner = null
            cancelInFlightDrain = false
            cancelDrainToken = 0L
            drainListenerInstalled = false
        }
        runOnMain(oldService) {
            if (partial != null) {
                runCatching { partial.setComposingText("", 1) }
                runCatching { partial.finishComposingText() }
            }
            oldRecognizer?.let { r ->
                if (cancel) {
                    if (keepRecognizer && !wasDrainListenerInstalled) installDrainListener(oldService, r)
                    if (!wasDrainListenerInstalled || !keepRecognizer) runCatching { r.cancel() }
                }
                if (destroyNow) runCatching { r.destroy() }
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
