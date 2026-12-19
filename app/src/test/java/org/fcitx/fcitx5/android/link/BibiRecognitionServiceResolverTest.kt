package org.fcitx.fcitx5.android.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BibiRecognitionServiceResolverTest {
    private val pro = BibiRecognitionServiceResolver.Candidate(
        packageName = "com.brycewg.asrkb.pro",
        name = "com.brycewg.asrkb.api.AsrRecognitionService"
    )
    private val oss = BibiRecognitionServiceResolver.Candidate(
        packageName = "com.brycewg.asrkb",
        name = "com.brycewg.asrkb.api.AsrRecognitionService"
    )

    @Test
    fun prefersProWhenBothPackagesExposeRecognitionService() {
        assertEquals(pro, BibiRecognitionServiceResolver.choose(listOf(oss, pro)))
    }

    @Test
    fun usesOpenSourceWhenProIsAbsent() {
        assertEquals(oss, BibiRecognitionServiceResolver.choose(listOf(oss)))
    }

    @Test
    fun ignoresUnrelatedRecognitionServices() {
        val other = BibiRecognitionServiceResolver.Candidate(
            packageName = "com.example.recognizer",
            name = "com.example.recognizer.Service"
        )
        assertEquals(oss, BibiRecognitionServiceResolver.choose(listOf(other, oss)))
    }

    @Test
    fun fallsBackToAnyServiceInBiBiPackageWhenExactNameDiffers() {
        val renamed = BibiRecognitionServiceResolver.Candidate(
            packageName = "com.brycewg.asrkb",
            name = "com.brycewg.asrkb.api.RenamedRecognitionService"
        )
        assertEquals(renamed, BibiRecognitionServiceResolver.choose(listOf(renamed)))
    }

    @Test
    fun returnsNullWhenNoBiBiServiceExists() {
        assertNull(BibiRecognitionServiceResolver.choose(emptyList()))
    }
}
