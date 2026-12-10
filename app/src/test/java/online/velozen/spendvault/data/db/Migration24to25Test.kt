package online.velozen.spendvault.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * v25 adds template / sender-key columns to `sms_patterns`. The added columns and index must match
 * what Room generates for [SmsPatternEntity] (read from the KSP-generated `AppDatabase_Impl`),
 * otherwise schema validation fails on upgraded installs. Skipped when the generated file is absent.
 */
class Migration24to25Test {

    @Test
    fun smsPatternsSqlMatchesRoomGeneratedSchema() {
        val impl = listOf("debug", "release")
            .map { File("build/generated/ksp/$it/java/online/velozen/spendvault/data/db/AppDatabase_Impl.java") }
            .firstOrNull { it.isFile }
        assumeTrue("AppDatabase_Impl.java not generated yet", impl != null)
        val java = impl!!.readText()
        val start = java.indexOf("createAllTables")
        val end = java.indexOf("dropAllTables", start)
        val generated = Regex("""execSQL\("((?:[^"\\]|\\.)*)"\)""")
            .findAll(java.substring(start, end))
            .map { it.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\") }
            .filter { it.contains("`sms_patterns`") }
            .toList()

        val create = generated.single { it.startsWith("CREATE TABLE") }
        for (col in listOf("`template` TEXT,", "`fieldMapJson` TEXT,", "`senderKey` TEXT,", "`cloudVersion` INTEGER")) {
            assertTrue("$col missing from $create", create.contains(col))
        }
        val alters = AppDatabase.MIGRATION_24_25_SQL.filter { it.startsWith("ALTER") }
        for (alter in alters) {
            val def = alter.substringAfter("ADD COLUMN ")
            assertTrue("$def not as Room declares it", create.contains("$def,") || create.contains("$def)"))
        }
        val index = AppDatabase.MIGRATION_24_25_SQL.single { it.startsWith("CREATE INDEX") }
        assertEquals(generated.single { it.contains("index_sms_patterns_senderKey") }, index)
    }
}
