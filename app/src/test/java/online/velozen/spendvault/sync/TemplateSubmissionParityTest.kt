package online.velozen.spendvault.sync

import online.velozen.spendvault.data.db.PatternSource
import online.velozen.spendvault.data.db.SmsPatternEntity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The app and the registry job (firebase/registry/lib.mjs) must agree on ids and on what passes. */
class TemplateSubmissionParityTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `submission id matches the registry job`() {
        val row = SmsPatternEntity(
            name = "t", senderRegex = null, bodyRegex = "x", priority = 60,
            source = PatternSource.HEURISTIC, matchCount = 3,
            template = "debited INR {AMOUNT} at {MERCHANT}",
            fieldMapJson = """{"party":"MERCHANT","amount":"AMOUNT"}""",
            senderKey = "HDFCBK",
        )
        // Same vector as lib.test.mjs 'id matches the app'.
        assertEquals("157e3b12cefaa81ed4ab1f9ee0a9e158005d65aad94eec9e846b5cea3ad21174", TemplateSubmission.from(row)!!.id)
    }

    @Test
    fun `draft verifier lists only what the app refuses`() {
        val dir = tmp.newFolder("drafts")
        File(dir, "IN").mkdirs()
        File(dir, "IN/HDFCBK.json").writeText(
            """{"format":1,"senderKey":"HDFCBK","v":0,"patterns":[
              {"id":"good","name":"g","template":"Your A/c {ACCT} is debited with INR {AMOUNT} on {DATE} at {MERCHANT}","fields":{"amount":"AMOUNT","account":"ACCT"}},
              {"id":"nodir","name":"n","template":"Balance in A/c {ACCT} is INR {AMOUNT}","fields":{"amount":"AMOUNT"}}]}""",
        )
        File(dir, "IN/SBIINB.json").writeText("""{"format":1,"senderKey":"WRONG","v":0,"patterns":[{"id":"x"}]}""")
        assertEquals(listOf("IN/HDFCBK/nodir", "IN/SBIINB/x"), DraftPackVerifierTest.rejected(dir))
    }
}
