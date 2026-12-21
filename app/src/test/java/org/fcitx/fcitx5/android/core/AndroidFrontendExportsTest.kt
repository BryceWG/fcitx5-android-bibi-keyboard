/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AndroidFrontendExportsTest {
    @Test
    fun everyNativeFrontendCallIsExportedAndDeclared() {
        val cpp = locateCppDir()
        val native = File(cpp, "native-lib.cpp").readText()
        val header = File(cpp, "androidfrontend/androidfrontend.h").readText()
        val publicHeader = File(cpp, "androidfrontend/androidfrontend_public.h").readText()
        val calls = Regex("""fcitx::IAndroidFrontend::(\w+)""")
            .findAll(native).map { it.groupValues[1] }.toSet()
        val exports = Regex("""FCITX_ADDON_EXPORT_FUNCTION\(AndroidFrontend,\s*(\w+)\)""")
            .findAll(header).map { it.groupValues[1] }.toSet()
        val declarations = Regex("""FCITX_ADDON_DECLARE_FUNCTION\(AndroidFrontend,\s*(\w+)""")
            .findAll(publicHeader).map { it.groupValues[1] }.toSet()
        assertTrue("native calls without FCITX_ADDON_EXPORT_FUNCTION: ${calls - exports}", exports.containsAll(calls))
        assertTrue("exports without FCITX_ADDON_DECLARE_FUNCTION: ${exports - declarations}", declarations.containsAll(exports))
    }

    private fun locateCppDir(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/cpp")
            if (File(candidate, "native-lib.cpp").isFile) return candidate
            dir = dir.parentFile
        }
        error("cannot locate app/src/main/cpp from ${System.getProperty("user.dir")}")
    }
}
