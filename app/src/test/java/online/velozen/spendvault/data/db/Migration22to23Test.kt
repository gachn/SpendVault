package online.velozen.spendvault.data.db

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * Replays [AppDatabase.MIGRATION_22_23_SQL] on an in-memory SQLite holding a v22 database
 * (v21 seed + [AppDatabase.MIGRATION_21_22_SQL]): the `otps` table and its indexes appear,
 * existing data is untouched, and the statements are safe to re-run.
 */
class Migration22to23Test {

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
        "INSERT INTO raw_sms (sender, body, receivedAt, contentHash, status) " +
            "VALUES ('VM-HDFCBK', 'Your OTP is 123456', 1700000000000, 'h1', 'PARSED')",
    )

    @Before
    fun setUp() {
        conn = DriverManager.getConnection("jdbc:sqlite::memory:")
        exec(v21Sql)
        exec(AppDatabase.MIGRATION_21_22_SQL)
    }

    @After
    fun tearDown() = conn.close()

    private fun exec(sql: List<String>) = conn.createStatement().use { st -> sql.forEach(st::executeUpdate) }

    private fun <T> query(sql: String, read: (java.sql.ResultSet) -> T): List<T> =
        conn.createStatement().use { st ->
            st.executeQuery(sql).use { rs -> buildList { while (rs.next()) add(read(rs)) } }
        }

    @Test
    fun createsOtpsTableWithEntityColumns() {
        exec(AppDatabase.MIGRATION_22_23_SQL)
        val cols = query("PRAGMA table_info(otps)") { it.getString("name") to (it.getInt("notnull") == 1) }
        assertEquals(
            listOf(
                "id" to true, "code" to true, "issuer" to false, "purpose" to true, "amountMinor" to false,
                "currency" to false, "merchant" to false, "source" to true, "sourcePackage" to false,
                "sender" to true, "messageId" to false, "receivedAt" to true, "expiresAt" to true,
                "copiedAt" to false, "deletedAt" to false,
            ),
            cols,
        )
        val indexes = query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'otps'") { it.getString(1) }
        assertTrue(indexes.containsAll(listOf("index_otps_receivedAt", "index_otps_expiresAt", "index_otps_messageId")))
    }

    @Test
    fun keepsExistingDataAndAcceptsNullableFields() {
        val before = query("SELECT COUNT(*) FROM messages") { it.getInt(1) }.single()
        exec(AppDatabase.MIGRATION_22_23_SQL)
        assertEquals(before, query("SELECT COUNT(*) FROM messages") { it.getInt(1) }.single())
        assertEquals(1, query("SELECT COUNT(*) FROM raw_sms") { it.getInt(1) }.single())

        exec(
            listOf(
                "INSERT INTO otps (code, purpose, source, sender, receivedAt, expiresAt) " +
                    "VALUES ('482913', 'LOGIN', 'APP', 'Gmail', 1, 2)",
            ),
        )
        val row = query("SELECT issuer, messageId, deletedAt FROM otps") {
            listOf(it.getObject(1), it.getObject(2), it.getObject(3))
        }.single()
        row.forEach { assertNull(it) }
    }

    @Test
    fun isIdempotent() {
        exec(AppDatabase.MIGRATION_22_23_SQL)
        exec(AppDatabase.MIGRATION_22_23_SQL)
        assertEquals(1, query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'otps'") { it.getInt(1) }.single())
    }
}
