package org.fcitx.fcitx5.android.qingjian

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QingjianInputMethodPolicyTest {
    @Test
    fun onlyMigratesFromPinyinWhenAModelIsSelected() {
        assertTrue(QingjianInputMethodPolicy.shouldActivate("pinyin", modelSelected = true))
        assertFalse(QingjianInputMethodPolicy.shouldActivate("english", modelSelected = true))
        assertFalse(QingjianInputMethodPolicy.shouldActivate("qingjian", modelSelected = true))
        assertFalse(QingjianInputMethodPolicy.shouldActivate(null, modelSelected = true))
        assertFalse(QingjianInputMethodPolicy.shouldActivate("pinyin", modelSelected = false))
    }

    @Test
    fun activationResultDistinguishesEnabledOnlyFromActive() {
        assertTrue(QingjianInputMethodPolicy.isActive(2))
        assertFalse(QingjianInputMethodPolicy.isActive(1))
        assertFalse(QingjianInputMethodPolicy.isActive(0))
    }
}
