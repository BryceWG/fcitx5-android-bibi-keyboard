/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

/** Small, testable policy for migrating old profiles to the Qingjian input method. */
object QingjianInputMethodPolicy {
    const val FAILED = 0
    const val ENABLED_ONLY = 1
    const val ACTIVE = 2

    /**
     * Only migrate a profile that is still on the built-in Pinyin input method. Do not steal an
     * explicit English or another input method choice on every keyboard focus.
     */
    fun shouldActivate(currentUniqueName: String?, modelSelected: Boolean): Boolean =
        modelSelected && currentUniqueName == QingjianInputMethods.PINYIN

    fun isActive(result: Int): Boolean = result == ACTIVE
}
