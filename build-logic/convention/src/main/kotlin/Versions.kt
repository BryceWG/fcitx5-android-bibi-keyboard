/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */

import org.gradle.api.JavaVersion
import kotlin.math.max

object Versions {

    val java = JavaVersion.VERSION_11
    const val compileSdk = 36
    const val minSdk = 23
    const val targetSdk = 36

    const val defaultCMake = "3.31.6"
    const val defaultNDK = "28.0.13004108"
    const val defaultBuildTools = "36.1.0"

    // Fallback used only when no semantic version is available.
    const val baseVersionName = "0.1.3"

    val supportedABIs = setOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
    const val fallbackABI = "arm64-v8a"

    private val semver = Regex("""^v?(\d+)\.(\d+)\.(\d+)(?:$|[.-])""")

    /**
     * Monotonic Android versionCode, independent of the ABI suffix.
     *
     * Matches scripts/auto_release.py::version_code so release metadata and
     * Gradle agree: 0.y.z -> 100000 + (y - 1) * 1000 + z, and
     * 1.y.z -> 1000000 + y * 1000 + z. Every release therefore advances the
     * versionCode as soon as VERSION is bumped by the release workflow.
     */
    fun versionCode(versionName: String): Int {
        val match = semver.find(versionName.trim()) ?: return versionCode(baseVersionName)
        val (major, minor, patch) = match.destructured
        val majorCode = major.toInt()
        val minorCode = minor.toInt()
        val patchCode = patch.toInt()
        return if (majorCode == 0) {
            100_000 + max(minorCode - 1, 0) * 1_000 + patchCode
        } else {
            majorCode * 1_000_000 + minorCode * 1_000 + patchCode
        }
    }

    fun calculateVersionCode(versionName: String, abi: String = fallbackABI): Int {
        val abiId = when (abi) {
            "armeabi-v7a" -> 1
            "arm64-v8a" -> 2
            "x86" -> 3
            "x86_64" -> 4
            else -> 0
        }
        return versionCode(versionName) * 10 + abiId
    }
}
