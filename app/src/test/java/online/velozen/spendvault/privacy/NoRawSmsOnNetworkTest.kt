package online.velozen.spendvault.privacy

import online.velozen.spendvault.ai.OpenRouter
import online.velozen.spendvault.ai.OpenRouterClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * SpendVault 2.0 guarantee (SPEC §9, P0-f hardening): no raw SMS body reaches a network client.
 *
 *  1. Inventory: every main-source file that talks to the network (HTTP, Firestore, Analytics,
 *     Crashlytics) is on a reviewed list. New network code fails here until it is reviewed and
 *     added, routing any SMS-derived text through [OutboundSanitizer].
 *  2. Those files never touch a raw SMS / message entity or its `.body`.
 *  3. The only AI request path takes a [MaskedPayload], never a String.
 *  4. End to end: a raw bank SMS goes through the sanitizer into the real request body, and its
 *     account number, phone number and the payer's name do not.
 */
class NoRawSmsOnNetworkTest {

    private val srcRoot = File("src/main/java/online/velozen/spendvault")

    private val networkSink = Regex(
        """openConnection\(|HttpURLConnection|okhttp3|retrofit2|io\.ktor|FirebaseFirestore|""" +
            """\.collection\(|logEvent\(|FirebaseCrashlytics|crashlytics\?*\.(log|setCustomKey)\(""",
    )

    /** Reviewed network touch points (path under the app package) and what leaves the device. */
    private val reviewed = mapOf(
        "ai/OpenRouterClient.kt" to "AI requests; body built only from MaskedPayload",
        "ai/WebMerchantResolver.kt" to "merchant-name lookup; no SMS text",
        "analytics/FirebaseAnalyticsHelper.kt" to "counters and model names",
        "analytics/DebugAnalyticsManager.kt" to "debug-build analytics",
        "config/RemoteConfigManager.kt" to "remote config fetch",
        "data/fx/FxProvider.kt" to "exchange rates",
        "sync/PackSource.kt" to "downloads shared pattern packs; sends no data",
        "sync/TemplateSubmission.kt" to "PRIV-1 masked template + DLT sender key, re-checked by PatternTemplate.fromEcho",
        "util/FirebaseHelper.kt" to "Crashlytics wrapper; no callers pass SMS text",
        "MainActivity.kt" to "enables Crashlytics collection",
    )

    private val rawSmsAccess = Regex("""\bRawSmsEntity\b|\bMessageEntity\b|\.body\b|\bsmsBody\b|\brawBody\b""")

    private fun sources(): List<File> {
        assumeTrue("run from the app module", srcRoot.isDirectory)
        return srcRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    private fun File.rel() = relativeTo(srcRoot).invariantSeparatorsPath

    @Test fun `every network touch point is reviewed`() {
        val sinks = sources().filter { networkSink.containsMatchIn(it.readText()) }.map { it.rel() }.toSet()
        val unreviewed = sinks - reviewed.keys
        assertTrue(
            "New network code must be reviewed for SMS leaks and added to `reviewed`: $unreviewed",
            unreviewed.isEmpty(),
        )
    }

    @Test fun `network touch points never read raw sms bodies`() {
        val leaks = sources().filter { it.rel() in reviewed }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                rawSmsAccess.find(line)?.let { "${f.rel()}:${i + 1}: ${line.trim()}" }
            }
        }
        assertTrue(leaks.joinToString("\n"), leaks.isEmpty())
    }

    @Test fun `ai request path accepts only MaskedPayload`() {
        val build = OpenRouter::class.java.methods.filter { it.name == "buildRequestBody" }
        assertTrue(build.isNotEmpty())
        build.forEach { m -> assertTrue("$m", MaskedPayload::class.java in m.parameterTypes) }

        val complete = OpenRouterClient::class.java.methods.filter { it.name.startsWith("complete") }
        assertTrue(complete.isNotEmpty())
        complete.forEach { m -> assertTrue("$m", MaskedPayload::class.java in m.parameterTypes) }
    }

    @Test fun `raw bank sms does not survive into the request body`() {
        val raw = "Rs 2,340.00 debited from A/c XX4821 on 11-12-26 to Priya Sharma UPI ref 638201947512. " +
            "Not you? Call 9876543210"
        val masked = OutboundSanitizer.maskSmsOrNull(raw, "VM-HDFCBK", OutboundCategory.FINANCIAL, listOf("Priya Sharma"))
            ?: error("financial SMS refused")
        val payload = OutboundSanitizer.prompt(OutboundPurpose.AI_PATTERN_LEARN, listOf("Priya Sharma")) {
            instruction("Extract the transaction.")
            sms(masked)
        }
        val body = OpenRouter.buildRequestBody("vendor/model", payload)

        assertFalse(body, body.contains(raw))
        listOf("4821", "638201947512", "9876543210", "Priya", "Sharma").forEach {
            assertFalse("'$it' leaked: $body", body.contains(it))
        }
        assertEquals("no digit run of 4+ in $body", null, Regex("""\d{4,}""").find(body)?.value)
    }
}
