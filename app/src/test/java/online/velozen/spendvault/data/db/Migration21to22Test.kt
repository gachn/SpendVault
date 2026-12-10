package online.velozen.spendvault.data.db

import online.velozen.spendvault.data.Hashing
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * Replays [AppDatabase.MIGRATION_21_22_SQL] on an in-memory stock SQLite holding a v21
 * `raw_sms` + `transactions` corpus, proving the 2.0 messaging tables are created and every
 * 1.x SMS is backfilled into `messages` with its finance links intact (SPEC §8.2 / §11).
 * JVM-only: exercises the SQL semantics, not SQLCipher or Room's schema validation (the
 * CREATE statements are kept identical to Room's generated ones).
 */
class Migration21to22Test {

    private lateinit var conn: Connection

    private val v21Sql = listOf(
        "CREATE TABLE IF NOT EXISTS `raw_sms` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`sender` TEXT NOT NULL, `body` TEXT NOT NULL, `receivedAt` INTEGER NOT NULL, " +
            "`contentHash` TEXT NOT NULL, `status` TEXT NOT NULL, `patternId` INTEGER, " +
            "`promoChecked` INTEGER NOT NULL DEFAULT 0, `aiPrompt` TEXT, `aiResponse` TEXT)",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_raw_sms_contentHash` ON `raw_sms` (`contentHash`)",
        "CREATE TABLE transactions (id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, rawSmsId INTEGER, " +
            "amountMinor INTEGER NOT NULL, currency TEXT NOT NULL, direction TEXT NOT NULL, " +
            "accountKey TEXT NOT NULL, counterparty TEXT NOT NULL, occurredAt INTEGER NOT NULL, " +
            "channel TEXT NOT NULL)",
    )

    private data class Raw(val sender: String, val body: String, val receivedAt: Long)

    private val hdfc1 = Raw("VM-HDFCBK", "Rs 500 debited from a/c XX1234 to SWIGGY", 1_700_000_000_123L)
    private val hdfc2 = Raw("VM-HDFCBK", "Your OTP is 123456", 1_700_000_100_000L)
    private val friend = Raw("+919812345678", "Dinner tonight?", 1_700_000_050_000L)

    @Before
    fun setUp() {
        conn = DriverManager.getConnection("jdbc:sqlite::memory:")
        exec(v21Sql)
        listOf(hdfc1, hdfc2, friend).forEach { r ->
            conn.prepareStatement(
                "INSERT INTO raw_sms (sender, body, receivedAt, contentHash, status) VALUES (?, ?, ?, ?, 'PARSED')",
            ).use { st ->
                st.setString(1, r.sender)
                st.setString(2, r.body)
                st.setLong(3, r.receivedAt)
                st.setString(4, Hashing.contentHash(r.sender, r.body))
                st.executeUpdate()
            }
        }
        // hdfc1 (raw id 1) produced a transaction; manual entry (rawSmsId NULL) must not attach.
        exec(
            listOf(
                "INSERT INTO transactions (rawSmsId, amountMinor, currency, direction, accountKey, counterparty, " +
                    "occurredAt, channel) VALUES (NULL, 100, 'INR', 'DEBIT', 'CASH', 'Tea', 1, 'MANUAL')",
                "INSERT INTO transactions (rawSmsId, amountMinor, currency, direction, accountKey, counterparty, " +
                    "occurredAt, channel) VALUES (1, 50000, 'INR', 'DEBIT', 'HDFC', 'Swiggy', 1, 'UPI')",
            ),
        )
    }

    @After
    fun tearDown() = conn.close()

    private fun exec(sql: List<String>) = conn.createStatement().use { st -> sql.forEach(st::executeUpdate) }

    private fun migrate() = exec(AppDatabase.MIGRATION_21_22_SQL)

    private fun <T> query(sql: String, read: (java.sql.ResultSet) -> T): List<T> =
        conn.createStatement().use { st ->
            st.executeQuery(sql).use { rs -> buildList { while (rs.next()) add(read(rs)) } }
        }

    @Test
    fun backfillsEveryRawSmsWithLinks() {
        migrate()
        val rows = query(
            "SELECT rawSmsId, transactionId, address, direction, status, isRead, providerId, threadId " +
                "FROM messages ORDER BY rawSmsId",
        ) { rs ->
            listOf(
                rs.getLong(1), rs.getObject(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getInt(6), rs.getObject(7), rs.getLong(8),
            )
        }
        assertEquals(3, rows.size)
        assertEquals(listOf(1L, 2L, 3L), rows.map { it[0] })
        // transactionId: raw 1 → transaction 2; others none.
        assertEquals(2, (rows[0][1] as Number).toInt())
        assertNull(rows[1][1])
        assertNull(rows[2][1])
        rows.forEach { r ->
            assertEquals("IN", r[3])
            assertEquals(MessageStatus.RECEIVED, r[4])
            assertEquals(1, r[5])
            assertNull(r[6])
            assertTrue("synthetic thread ids are negative", (r[7] as Long) < 0)
        }
        // Same sender → same synthetic thread; different sender → different thread.
        assertEquals(rows[0][7], rows[1][7])
        assertNotEquals(rows[0][7], rows[2][7])
        // Synthetic migration threads never overlap MessageKeys.syntheticThreadId's range.
        assertTrue((rows[0][7] as Long) < -Int.MAX_VALUE.toLong() - 1)
    }

    @Test
    fun dedupeKeyMatchesKotlinDefinition() {
        migrate()
        val keys = query("SELECT dedupeKey FROM messages ORDER BY rawSmsId") { it.getString(1) }
        val expected = listOf(hdfc1, hdfc2, friend).map {
            MessageKeys.dedupeKey(it.sender, it.receivedAt, Hashing.contentHash(it.sender, it.body))
        }
        assertEquals(expected, keys)
        val hashes = query("SELECT m.contentHash = r.contentHash FROM messages m JOIN raw_sms r ON r.id = m.rawSmsId") {
            it.getInt(1)
        }
        assertEquals(listOf(1, 1, 1), hashes)
    }

    @Test
    fun createsOneConversationPerThreadWithLatestSnippet() {
        migrate()
        val convs = query(
            "SELECT addresses, lastMessageAt, snippet, unreadCount, isPinned FROM conversations ORDER BY lastMessageAt",
        ) { rs -> listOf(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getInt(4), rs.getInt(5)) }
        assertEquals(2, convs.size)
        assertEquals(listOf(friend.sender, friend.receivedAt, friend.body, 0, 0), convs[0])
        assertEquals(listOf(hdfc2.sender, hdfc2.receivedAt, hdfc2.body, 0, 0), convs[1])
    }

    @Test
    fun ftsIndexCoversBackfillAndStaysInSyncViaTriggers() {
        migrate()
        fun search(q: String) = query(
            "SELECT messages.rawSmsId FROM messages JOIN message_fts ON messages.id = message_fts.rowid " +
                "WHERE message_fts MATCH '$q' ORDER BY messages.id",
        ) { it.getObject(1) }

        assertEquals(listOf<Any?>(1), search("swig*"))
        assertEquals(listOf<Any?>(1, 2), search("hdfcbk"))

        exec(
            listOf(
                "INSERT INTO messages (providerId, threadId, address, body, timestamp, dateSent, direction, status, " +
                    "subId, isRead, isStarred, contentHash, dedupeKey) VALUES (77, 5, '+911', " +
                    "'zomato refund', 1, 0, 'IN', 'RECEIVED', -1, 0, 0, 'h', 'k')",
            ),
        )
        assertEquals(1, search("zomato").size)
        exec(listOf("UPDATE messages SET body = 'blinkit refund' WHERE providerId = 77"))
        assertEquals(0, search("zomato").size)
        assertEquals(1, search("blinkit").size)
        exec(listOf("DELETE FROM messages WHERE providerId = 77"))
        assertEquals(0, search("blinkit").size)
    }

    @Test
    fun existingFinanceDataUntouched() {
        migrate()
        assertEquals(listOf(3), query("SELECT COUNT(*) FROM raw_sms") { it.getInt(1) })
        assertEquals(listOf(2), query("SELECT COUNT(*) FROM transactions") { it.getInt(1) })
    }

    @Test
    fun emptyDatabaseMigrates() {
        exec(listOf("DELETE FROM transactions", "DELETE FROM raw_sms"))
        migrate()
        assertEquals(listOf(0), query("SELECT COUNT(*) FROM messages") { it.getInt(1) })
        assertEquals(listOf(0), query("SELECT COUNT(*) FROM conversations") { it.getInt(1) })
    }
}
