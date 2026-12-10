package online.velozen.spendvault.otp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * One test per message of the tuning corpus: the code (or no code, for negatives) must match.
 * The blind hold-out set is not checked message by message: it is held to the aggregate
 * targets in [OtpDetectorAccuracyTest], so a known, documented miss there does not fail the build.
 */
@RunWith(Parameterized::class)
class OtpDetectorCorpusTest(private val sample: OtpSample) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun data(): List<Array<Any>> = OtpCorpus.load(OtpCorpus.files.first()).map { arrayOf<Any>(it) }
    }

    @Test
    fun extractsExpectedCode() {
        val result = OtpCorpus.detect(sample)
        if (sample.isPositive) {
            assertEquals("code for: ${sample.body}", sample.code, result?.code)
        } else {
            assertNull("false positive '${result?.code}' in: ${sample.body}", result)
        }
    }
}
