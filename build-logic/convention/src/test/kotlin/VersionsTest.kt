import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VersionsTest {
    @Test
    fun versionCodeFollowsReleaseAndAbi() {
        assertEquals(1_030_022, Versions.calculateVersionCode("0.4.2", "arm64-v8a"))
        assertEquals(1_030_021, Versions.calculateVersionCode("0.4.2", "armeabi-v7a"))
        assertEquals(1_030_032, Versions.calculateVersionCode("0.4.3", "arm64-v8a"))
        assertEquals(1_040_002, Versions.calculateVersionCode("0.5.0", "arm64-v8a"))
        assertEquals(10_000_002, Versions.calculateVersionCode("1.0.0", "arm64-v8a"))
    }

    @Test
    fun versionCodeIncreasesAcrossPatchReleases() {
        val releases = listOf("0.4.1", "0.4.2", "0.4.3", "0.4.10", "0.5.0", "0.10.0", "1.0.0")
        val codes = releases.map { Versions.calculateVersionCode(it, "arm64-v8a") }
        assertTrue(codes.zipWithNext().all { (a, b) -> b > a }, codes.toString())
    }

    @Test
    fun versionCodeFallsBackForNonSemverBuildName() {
        assertEquals(Versions.calculateVersionCode("0.1.3", "arm64-v8a"),
            Versions.calculateVersionCode("git-describe-fallback", "arm64-v8a"))
        assertEquals(1_030_022, Versions.calculateVersionCode("v0.4.2-3-gabcdef", "arm64-v8a"))
    }
}
