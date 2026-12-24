package online.velozen.spendvault.data.db

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * End-to-end upgrade from the last 1.x database (v21) to SpendVault 2.0 (v23), on the JVM.
 *
 * Expected schema = what Room itself creates for a fresh v23 install, read from the KSP-generated
 * `AppDatabase_Impl.createAllTables` (so it can never drift from the entities). The 1.x database
 * is that schema minus the 2.0 tables (`messages`, `conversations`, `message_fts` + triggers,
 * `otps`), seeded with typical 1.x data. Replaying [AppDatabase.MIGRATION_21_22_SQL] and
 * [AppDatabase.MIGRATION_22_23_SQL] must yield the same tables, columns, indexes and triggers as
 * the fresh install (the check Room's MigrationTestHelper does), keep every 1.x row and backfill
 * the 1.x SMS into the inbox. Skipped when the generated file is absent (IDE run before a build).
 */
class Migration1xToV23Test {

    private lateinit var migrated: Connection
    private lateinit var fresh: Connection
    private lateinit var v23Sql: List<String>

    @Before
    fun setUp() {
        val impl = listOf("debug", "release")
            .map { File("build/generated/ksp/$it/java/online/velozen/spendvault/data/db/AppDatabase_Impl.java") }
            .firstOrNull { it.isFile }
        assumeTrue("AppDatabase_Impl.java not generated yet", impl != null)
        v23Sql = createAllTables(impl!!.readText())
        assertTrue("no CREATE statements parsed", v23Sql.size > 20)

        fresh = DriverManager.getConnection("jdbc:sqlite::memory:")
        exec(fresh, v23Sql)

        migrated = DriverManager.getConnection("jdbc:sqlite::memory:")
        exec(migrated, v23Sql.filterNot(::isV2Only))
        seed1x(migrated)
    }

    @After
    fun tearDown() {
        if (::fresh.isInitialized) fresh.close()
        if (::migrated.isInitialized) migrated.close()
    }

    @Test
    fun migratedSchemaMatchesFreshV23Install() {
        migrate()
        val freshTables = tables(fresh)
        assertEquals(freshTables, tables(migrated))
        for (t in freshTables) {
            assertEquals("columns of $t", columns(fresh, t), columns(migrated, t))
            assertEquals("indexes of $t", indexes(fresh, t), indexes(migrated, t))
        }
        assertEquals(triggers(fresh), triggers(migrated))
    }

    @Test
    fun keeps1xDataAndBackfillsInbox() {
        migrate()
        assertEquals(3, count("raw_sms"))
        assertEquals(2, count("transactions"))
        // Every 1.x SMS becomes a read, received inbox message linked to its raw row.
        assertEquals(3, count("messages"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM messages WHERE rawSmsId IS NULL OR isRead = 0"))
        // SMS that produced a transaction stay linked to it (drives the red/green chips).
        assertEquals(2, scalar("SELECT COUNT(*) FROM messages WHERE transactionId IS NOT NULL"))
        // One conversation per sender, snippet = latest body.
        assertEquals(2, count("conversations"))
        assertEquals(
            1,
            scalar("SELECT COUNT(*) FROM conversations WHERE addresses = 'VM-HDFCBK' AND snippet LIKE 'Rs 2340%'"),
        )
        // Full-text index is filled by the triggers during the backfill.
        assertEquals(1, scalar("SELECT COUNT(*) FROM message_fts WHERE message_fts MATCH 'Swiggy'"))
        assertEquals(0, count("otps"))
    }

    @Test
    fun migrationIsIdempotent() {
        migrate()
        migrate()
        assertEquals(3, count("messages"))
        assertEquals(2, count("conversations"))
    }

    // -- helpers ---------------------------------------------------------------------------------

    private fun migrate() {
        exec(migrated, AppDatabase.MIGRATION_21_22_SQL)
        exec(migrated, AppDatabase.MIGRATION_22_23_SQL)
    }

    /** Statements that only exist from 2.0 on (v22 messaging, v23 OTP vault). */
    private fun isV2Only(sql: String): Boolean =
        V2_TABLES.any { sql.contains("`$it`") } || sql.contains("room_fts_content_sync_message_fts")

    private fun seed1x(c: Connection) {
        insert(c, "raw_sms", mapOf("sender" to "VM-HDFCBK", "body" to "Rs 1200 spent on card at Swiggy",
            "receivedAt" to 1_700_000_000_000, "contentHash" to "h1", "status" to "PARSED"))
        insert(c, "raw_sms", mapOf("sender" to "VM-HDFCBK", "body" to "Rs 2340 debited from a/c XX12",
            "receivedAt" to 1_700_000_500_000, "contentHash" to "h2", "status" to "PARSED"))
        insert(c, "raw_sms", mapOf("sender" to "AX-ICICIB", "body" to "Your OTP is 482913",
            "receivedAt" to 1_700_000_900_000, "contentHash" to "h3", "status" to "IGNORED"))
        insert(c, "transactions", mapOf("rawSmsId" to 1, "amountMinor" to 120_000, "currency" to "INR",
            "direction" to "DEBIT", "accountKey" to "card:1234", "counterparty" to "Swiggy",
            "occurredAt" to 1_700_000_000_000))
        insert(c, "transactions", mapOf("rawSmsId" to 2, "amountMinor" to 234_000, "currency" to "INR",
            "direction" to "DEBIT", "accountKey" to "acct:12", "counterparty" to "UPI",
            "occurredAt" to 1_700_000_500_000))
    }

    /** INSERT with [values]; other NOT NULL columns without a default get a type-appropriate zero. */
    private fun insert(c: Connection, table: String, values: Map<String, Any>) {
        val row = LinkedHashMap<String, Any>(values)
        query(c, "PRAGMA table_info(`$table`)") {
            Triple(it.getString("name"), it.getString("type"), it.getInt("notnull") == 1 && it.getString("dflt_value") == null && it.getInt("pk") == 0)
        }.forEach { (name, type, needsValue) ->
            if (needsValue && name !in row) row[name] = if (type.equals("TEXT", true)) "" else 0
        }
        val cols = row.keys.joinToString { "`$it`" }
        c.prepareStatement("INSERT INTO `$table` ($cols) VALUES (${row.keys.joinToString { "?" }})").use { st ->
            row.values.forEachIndexed { i, v -> st.setObject(i + 1, v) }
            st.executeUpdate()
        }
    }

    private fun tables(c: Connection): List<String> =
        query(c, "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' " +
            "AND name <> 'room_master_table' ORDER BY name") { it.getString(1) }

    private fun columns(c: Connection, table: String): List<String> =
        query(c, "PRAGMA table_info(`$table`)") {
            listOf(it.getString("name"), it.getString("type").uppercase(), it.getInt("notnull"),
                it.getInt("pk"), it.getString("dflt_value")).joinToString("|")
        }.sorted()

    private fun indexes(c: Connection, table: String): List<String> =
        query(c, "PRAGMA index_list(`$table`)") { it.getString("name") to it.getInt("unique") }
            .filterNot { it.first.startsWith("sqlite_autoindex") }
            .map { (name, unique) ->
                val cols = query(c, "PRAGMA index_info(`$name`)") { it.getString("name") }
                "$name|$unique|${cols.joinToString(",")}"
            }.sorted()

    private fun triggers(c: Connection): List<String> =
        query(c, "SELECT name FROM sqlite_master WHERE type = 'trigger' ORDER BY name") { it.getString(1) }

    private fun count(table: String): Int = scalar("SELECT COUNT(*) FROM `$table`")

    private fun scalar(sql: String): Int = query(migrated, sql) { it.getInt(1) }.single()

    private fun exec(c: Connection, sql: List<String>) = c.createStatement().use { st -> sql.forEach(st::executeUpdate) }

    private fun <T> query(c: Connection, sql: String, read: (java.sql.ResultSet) -> T): List<T> =
        c.createStatement().use { st ->
            st.executeQuery(sql).use { rs -> buildList { while (rs.next()) add(read(rs)) } }
        }

    internal companion object {
        private val V2_TABLES = listOf("messages", "conversations", "message_fts", "otps")

        /** The `db.execSQL("…")` literals inside Room's generated `createAllTables`. */
        fun createAllTables(java: String): List<String> {
            val start = java.indexOf("createAllTables")
            val end = java.indexOf("dropAllTables", start)
            require(start >= 0 && end > start) { "createAllTables not found" }
            return Regex("""execSQL\("((?:[^"\\]|\\.)*)"\)""")
                .findAll(java.substring(start, end))
                .map { it.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\") }
                .filterNot { it.contains("room_master_table") }
                .toList()
        }
    }
}
