package org.fcitx.fcitx5.android.qingjian

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Guards the packaging/wiring that makes the 青简 input method selectable at all. */
class QingjianInputMethodConfigTest {
    @Test
    fun qingjianAddonLoadsAtStartupAndIsDefaultForChinese() {
        val addon = File("../lib/qingjian/src/main/cpp/data/addon/qingjian.conf").readText()
        assertTrue("青简 addon must load without being referenced by an existing profile", addon.contains("OnDemand=False"))
        assertTrue(
            "Android loader resolves Library + .so; qingjian must point at libqingjian.so",
            addon.lineSequence().any { it.trim() == "Library=libqingjian" },
        )
        val inputMethod = File("../lib/qingjian/src/main/cpp/data/inputmethod/qingjian.conf").readText()
        assertTrue(inputMethod.contains("Addon=qingjian"))
        val build = File("build.gradle.kts").readText()
        assertTrue("fresh Chinese profiles should start with 青简", build.contains("usr/share/fcitx5/default/zh_CN"))
        assertTrue("fresh Chinese profiles should start with 青简", build.contains("0=qingjian"))
    }

    @Test
    fun keyboardSwitchesToQingjianWhenAModelIsSelected() {
        val service = File("src/main/java/org/fcitx/fcitx5/android/input/FcitxInputMethodService.kt").readText()
        assertTrue(service.contains("ensureQingjianInputMethodForSelectedModel()"))
        assertTrue(service.contains("ensureInputMethod(QingjianInputMethods.QINGJIAN)"))
        val core = File("src/main/java/org/fcitx/fcitx5/android/core/Fcitx.kt").readText()
        assertTrue(core.contains("external fun ensureInputMethodNative"))
    }
}
