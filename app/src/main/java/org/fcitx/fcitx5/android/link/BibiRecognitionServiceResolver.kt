package org.fcitx.fcitx5.android.link

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * BiBi Keyboard / 言犀 implements the standard Android RecognitionService
 * (com.brycewg.asrkb.api.AsrRecognitionService) since v3.9.1. Prefer Pro, then
 * the open-source package, and let SpeechRecognizer target the component
 * explicitly so BiBi does not have to be the system-default recognizer.
 */
internal object BibiRecognitionServiceResolver {
    private const val RECOGNITION_SERVICE_ACTION = "android.speech.RecognitionService"
    private const val RECOGNITION_SERVICE_SUFFIX = "AsrRecognitionService"
    private val BIBI_PACKAGES = listOf("com.brycewg.asrkb.pro", "com.brycewg.asrkb")

    internal data class Candidate(
        val packageName: String,
        val name: String
    )

    fun find(context: Context): ComponentName? {
        val services = runCatching {
            context.packageManager.queryIntentServices(Intent(RECOGNITION_SERVICE_ACTION), 0)
        }.getOrDefault(emptyList())
        val candidates = services.mapNotNull { resolve ->
            val info = resolve.serviceInfo ?: return@mapNotNull null
            if (!info.exported || info.name.isNullOrBlank()) return@mapNotNull null
            Candidate(info.packageName, info.name)
        }
        val chosen = choose(candidates) ?: return null
        return ComponentName(chosen.packageName, chosen.name)
    }

    /**
     * Pure selection rule: Pro first, then OSS; inside a package prefer the
     * AsrRecognitionService name, otherwise accept the package's only/any
     * matching recognition service.
     */
    internal fun choose(candidates: List<Candidate>): Candidate? {
        for (pkg in BIBI_PACKAGES) {
            val inPackage = candidates.filter { it.packageName == pkg }
            if (inPackage.isEmpty()) continue
            return inPackage.firstOrNull { it.name.endsWith(RECOGNITION_SERVICE_SUFFIX) }
                ?: inPackage.first()
        }
        return null
    }
}
