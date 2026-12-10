package online.velozen.spendvault.privacy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyExampleTest {

    @Test
    fun exampleMasksEveryValueInTheSample() {
        val ex = PrivacyExample.build()
        assertNotNull(ex)
        ex!!
        assertTrue(ex.original.contains("4410"))
        for (secret in listOf("4410", "2,340", "48,212", "634512987654", "swiggy@icici", "18002586161")) {
            assertFalse("masked text leaks $secret: ${ex.maskedText}", ex.maskedText.contains(secret))
            assertFalse("pattern leaks $secret: ${ex.patternJson}", ex.patternJson.contains(secret))
        }
        assertFalse(ex.sender.contains("VM-"))
    }
}
