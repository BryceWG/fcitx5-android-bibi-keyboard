package org.fcitx.fcitx5.android.link

import org.fcitx.fcitx5.android.input.keyboard.VoiceInputEngine

internal data class VoiceInputRoute(
    val primary: VoiceInputEngine,
    val fallback: VoiceInputEngine?
)

/**
 * Chooses which voice engine a spacebar press should start when the selected
 * engine is unavailable. The selected engine stays primary; the other engine
 * is used only as a one-shot delegation when the primary has no usable service.
 */
internal object VoiceInputRouting {
    fun isHoldingForEngine(
        activeEngine: VoiceInputEngine?,
        externalHolding: Boolean,
        systemHolding: Boolean
    ): Boolean = when (activeEngine) {
        VoiceInputEngine.ExternalAsrkb -> externalHolding
        VoiceInputEngine.SystemSpeechRecognizer -> systemHolding
        null -> externalHolding || systemHolding
    }

    fun shouldCancelPendingPrimaryExternalBind(
        activeEngine: VoiceInputEngine?,
        activeFallback: Boolean,
        chosenEngine: VoiceInputEngine?
    ): Boolean = activeEngine == VoiceInputEngine.ExternalAsrkb &&
        !activeFallback && chosenEngine != null && chosenEngine != VoiceInputEngine.ExternalAsrkb

    fun resolve(
        selected: VoiceInputEngine,
        recognizerAvailable: Boolean,
        externalAvailable: Boolean
    ): VoiceInputRoute? = when (selected) {
        VoiceInputEngine.SystemSpeechRecognizer -> when {
            recognizerAvailable -> VoiceInputRoute(
                primary = VoiceInputEngine.SystemSpeechRecognizer,
                fallback = if (externalAvailable) VoiceInputEngine.ExternalAsrkb else null
            )
            externalAvailable -> VoiceInputRoute(
                primary = VoiceInputEngine.ExternalAsrkb,
                fallback = null
            )
            else -> null
        }

        VoiceInputEngine.ExternalAsrkb -> when {
            externalAvailable -> VoiceInputRoute(
                primary = VoiceInputEngine.ExternalAsrkb,
                fallback = if (recognizerAvailable) VoiceInputEngine.SystemSpeechRecognizer else null
            )
            recognizerAvailable -> VoiceInputRoute(
                primary = VoiceInputEngine.SystemSpeechRecognizer,
                fallback = null
            )
            else -> null
        }
    }
}
