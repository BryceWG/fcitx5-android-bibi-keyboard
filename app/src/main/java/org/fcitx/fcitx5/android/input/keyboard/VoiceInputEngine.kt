package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum

enum class VoiceInputEngine(override val stringRes: Int) : ManagedPreferenceEnum {
    SystemSpeechRecognizer(R.string.voice_input_engine_system),
    ExternalAsrkb(R.string.voice_input_engine_external)
}
