package online.velozen.spendvault.data.db

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * [ConversationDao.observeAllWithTxn] on real SQLite: which transaction and OTP an inbox row gets.
 * Schema and query are read from the KSP-generated code, as in [Migration1xToV23Test]; skipped when
 * that is absent (IDE run before a build).
 */
class ConversationOtpQueryTest {

    private lateinit var db: Connection
    private lateinit var query: String

    @Before
    fun setUp() {
        val dir = listOf("debug", "release")
            .map { File("build/generated/ksp/$it/java/online/velozen/spendvault/data/db") }
            .firstOrNull { File(it, "ConversationDao_Impl.java").isFile }
        assumeTrue("ConversationDao_Impl.java not generated yet", dir != null)
        val dao = File(dir, "ConversationDao_Impl.java").readText()
        query = Regex("""_sql = "(.*)";""").find(dao, dao.indexOf("observeAllWithTxn()"))!!.groupValues[1]
        db = DriverManager.getConnection("jdbc:sqlite::memory:")
        exec(*Migration1xToV23Test.createAllTables(File(dir, "AppDatabase_Impl.java").readText()).toTypedArray())
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) db.close()
    }

    @Test
    fun newestMessageOfTheThreadDecides() {
        conversation(1)
        otp(5, "111111")
        otp(6, "222222")
        message(1, thread = 1, at = 100, otpId = 5)
        message(2, thread = 1, at = 200, otpId = 6)
        conversation(2)
        otp(7, "333333")
        message(3, thread = 2, at = 100, otpId = 7)
        message(4, thread = 2, at = 200) // plain message after the OTP

        assertEquals(listOf("1|null|6|222222", "2|null|null|null"), rows())
    }

    @Test
    fun deletedOtpKeepsItsIdButNotItsCode() {
        conversation(1)
        otp(5, "111111", deletedAt = 300)
        message(1, thread = 1, at = 100, otpId = 5)
        assertEquals(listOf("1|null|5|null"), rows())
    }

    @Test
    fun transactionsAndEmptyThreadsAreUnaffected() {
        conversation(1)
        exec(
            "INSERT INTO transactions (id, amountMinor, currency, amountBaseMinor, direction, accountKey, counterparty, occurredAt, " +
                "channel, isDuplicate, userVerified, excludedFromExpense, isSplit, aiCategorizeAttempted) " +
                "VALUES (9, 234000, 'INR', 234000, 'DEBIT', 'a', 'Swiggy', 100, 'UPI', 0, 0, 0, 0, 0)",
        )
        message(1, thread = 1, at = 100, transactionId = 9)
        conversation(2) // no messages
        assertEquals(listOf("1|9|null|null", "2|null|null|null"), rows())
    }

    // -- helpers ---------------------------------------------------------------------------------

    private fun rows(): List<String> = db.createStatement().use { st ->
        st.executeQuery(query).use { rs ->
            buildList {
                while (rs.next()) add(listOf("threadId", "txnId", "otpId", "otpCode").joinToString("|") { rs.getString(it) ?: "null" })
            }
        }
    }.sorted()

    private fun conversation(threadId: Long) = exec(
        "INSERT INTO conversations (threadId, addresses, isPinned, isMuted, isArchived, isBlocked, lastMessageAt, unreadCount) " +
            "VALUES ($threadId, 'VM-BANK', 0, 0, 0, 0, $threadId, 0)",
    )

    private fun message(id: Long, thread: Long, at: Long, transactionId: Long? = null, otpId: Long? = null) = exec(
        "INSERT INTO messages (id, threadId, address, body, timestamp, dateSent, direction, status, subId, isRead, isStarred, " +
            "transactionId, otpId, contentHash, dedupeKey) " +
            "VALUES ($id, $thread, 'VM-BANK', 'b', $at, $at, 'IN', 'RECEIVED', -1, 1, 0, $transactionId, $otpId, 'h$id', 'd$id')",
    )

    private fun otp(id: Long, code: String, deletedAt: Long? = null) = exec(
        "INSERT INTO otps (id, code, purpose, source, sender, receivedAt, expiresAt, deletedAt) " +
            "VALUES ($id, '$code', 'LOGIN', 'SMS', 'VM-BANK', 100, 200, $deletedAt)",
    )

    private fun exec(vararg sql: String) = db.createStatement().use { st -> sql.forEach(st::executeUpdate) }
}
