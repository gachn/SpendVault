package online.velozen.spendvault.ui.otp

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import online.velozen.spendvault.data.db.ConversationWithTxn
import online.velozen.spendvault.data.db.OtpEntity
import online.velozen.spendvault.data.db.OtpSourceKind
import online.velozen.spendvault.messaging.MessageCategory
import online.velozen.spendvault.otp.FakeOtpDao
import online.velozen.spendvault.otp.OtpRepository
import online.velozen.spendvault.ui.messages.conv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class OtpInboxModelTest {

    private val now = 1_765_000_000_000L
    private val min = 60_000L

    private var nextId = 1L
    private fun otp(
        receivedAt: Long,
        validityMin: Long = 10,
        source: String = OtpSourceKind.SMS,
        pkg: String? = null,
        deleted: Boolean = false,
    ) = OtpEntity(
        id = nextId++,
        code = "123456",
        issuer = "Bank",
        purpose = "LOGIN",
        amountMinor = null,
        currency = null,
        merchant = null,
        source = source,
        sourcePackage = pkg,
        sender = "VM-BANK",
        messageId = null,
        receivedAt = receivedAt,
        expiresAt = receivedAt + validityMin * min,
        copiedAt = null,
        deletedAt = if (deleted) receivedAt else null,
    )

    private fun otpThread(id: Long, snippet: String?, category: String? = MessageCategory.OTP) =
        conv(id, address = "VM-HDFCBK", category = category).copy(snippet = snippet)

    private fun unlinked(id: Long, snippet: String?, category: String? = MessageCategory.OTP) =
        ConversationWithTxn(otpThread(id, snippet, category), null, null, null)

    // -- active section --------------------------------------------------------------------------

    @Test
    fun activeOtps_soonestToExpireFirst_withoutExpiredAndDeleted() {
        val later = otp(now - 1 * min) // expires in 9 min
        val soon = otp(now - 8 * min) // expires in 2 min
        val fromApp = otp(now - 5 * min, source = OtpSourceKind.APP, pkg = "com.whatsapp")
        val expired = otp(now - 120 * min)
        val deleted = otp(now - 1 * min, deleted = true)

        assertEquals(listOf(soon, fromApp, later), activeOtps(listOf(later, expired, fromApp, deleted, soon), now))
    }

    @Test
    fun activeOtps_dropsACodeTheMomentItExpires() {
        val o = otp(now - 10 * min)
        assertEquals(listOf(o), activeOtps(listOf(o), now - 1))
        assertTrue(activeOtps(listOf(o), now).isEmpty())
        assertTrue(activeOtps(emptyList(), now).isEmpty())
    }

    // -- security --------------------------------------------------------------------------------

    @Test
    fun chipLabel_hidesTheCodeBehindBiometricLock() {
        assertEquals("482 913", otpChipLabel("482913", requireBiometric = false))
        assertEquals("OTP", otpChipLabel("482913", requireBiometric = true))
    }

    @Test
    fun secureWindow_followsSettingWhileTabOrDetailIsShown() {
        assertTrue(secureOtpWindow(blockScreenshots = true, otpTabSelected = true, detailOpen = false))
        assertTrue(secureOtpWindow(blockScreenshots = true, otpTabSelected = false, detailOpen = true))
        assertFalse(secureOtpWindow(blockScreenshots = true, otpTabSelected = false, detailOpen = false))
        assertFalse(secureOtpWindow(blockScreenshots = false, otpTabSelected = true, detailOpen = true))
    }

    @Test
    fun secureFlag_isClearedOnlyByTheLastScreenHoldingTheWindow() {
        val holds = SecureHolds<String>()
        holds.acquire("window") // OTP settings
        holds.acquire("window") // inbox, opened on top by an OTP tap
        assertFalse(holds.release("window")) // settings finish their exit animation
        assertTrue(holds.release("window"))
        holds.acquire("window")
        assertTrue(holds.release("window"))
    }

    // -- detail sheet ----------------------------------------------------------------------------

    @Test
    fun openedOtp_followsTheIdAndClosesWhenDeletedOrGone() = runTest(UnconfinedTestDispatcher()) {
        val dao = FakeOtpDao()
        val repository = OtpRepository(dao)
        val first = dao.insert(otp(now).copy(id = 0))
        val second = dao.insert(otp(now).copy(id = 0))
        val openId = MutableStateFlow<Long?>(null)
        val seen = mutableListOf<Long?>()
        val job = launch { openId.openedOtp(repository::observe).collect { seen += it?.id } }

        openId.value = first
        openId.value = second // another notification while the sheet is open
        repository.delete(second)
        openId.value = 99 // purged meanwhile
        openId.value = first
        openId.value = null
        job.cancel()

        assertEquals(listOf(null, first, second, null, null, first, null), seen)
    }

    // -- inbox codes -----------------------------------------------------------------------------

    private fun TestScope.codes(list: List<ConversationWithTxn>): List<List<String?>> {
        val out = mutableListOf<List<String?>>()
        backgroundScope.launch {
            flowOf(list).withDetectedOtps(StandardTestDispatcher(testScheduler)).toList().mapTo(out) { l -> l.map { it.otpCode } }
        }
        runCurrent()
        return out
    }

    @Test
    fun linkedCodeIsKept_andDeletedOneIsNotDetectedAgain() = runTest {
        val body = "482913 is your OTP for login. Do not share it."
        val linked = ConversationWithTxn(otpThread(1, body), null, null, null, otpId = 7, otpCode = "482913")
        val deleted = ConversationWithTxn(otpThread(2, body), null, null, null, otpId = 8, otpCode = null)
        assertEquals(listOf(listOf("482913", null)), codes(listOf(linked, deleted)))
    }

    @Test
    fun unlinkedOtpConversation_fallsBackToTheDetector() = runTest {
        val list = listOf(
            unlinked(1, "482913 is your OTP for login. Do not share it."),
            unlinked(2, "Never share your OTP with anyone."),
            unlinked(3, null),
        )
        // Listed at once, highlighted when detection is done.
        assertEquals(listOf(listOf(null, null, null), listOf("482913", null, null)), codes(list))
    }

    @Test
    fun detectorRunsOnlyForOtpConversationsWithoutTransaction() = runTest {
        val body = "482913 is your OTP for login. Do not share it."
        val list = listOf(
            unlinked(1, body, category = MessageCategory.PERSONAL),
            unlinked(2, body, category = null),
            unlinked(3, body).copy(txnAmountMinor = 100, txnDirection = "DEBIT", txnCurrency = "INR"),
        )
        assertEquals(listOf(listOf(null, null, null)), codes(list))
    }

    /** Holds work back until [run], to see what is shown meanwhile. */
    private class HeldDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue += block }
        fun run() { while (queue.isNotEmpty()) queue.removeFirst().run() }
    }

    @Test
    fun detectionRunsOnTheGivenDispatcher_oncePerSnippet() = runTest {
        val worker = HeldDispatcher()
        val source = MutableStateFlow(listOf(unlinked(1, "first")))
        val calls = mutableListOf<String>()
        val seen = mutableListOf<String?>()
        backgroundScope.launch {
            source.withDetectedOtps(worker) { body, _, _ -> calls += body; "code-$body" }
                .collect { list -> seen += list.single().otpCode }
        }
        runCurrent()
        assertEquals(listOf<String?>(null), seen)
        assertTrue(calls.isEmpty())

        worker.run()
        runCurrent()
        assertEquals(listOf(null, "code-first"), seen)

        // Something else about the conversation changed: the known code is shown straight away.
        source.value = listOf(unlinked(1, "first").let { it.copy(conversation = it.conversation.copy(unreadCount = 3)) })
        runCurrent()
        assertEquals("code-first", seen.last())
        assertEquals(listOf("first"), calls)

        // A new message: the old code must not be shown for it.
        source.value = listOf(unlinked(1, "second"))
        runCurrent()
        assertNull(seen.last())
        worker.run()
        runCurrent()
        assertEquals("code-second", seen.last())
        assertEquals(listOf("first", "second"), calls)
    }
}
