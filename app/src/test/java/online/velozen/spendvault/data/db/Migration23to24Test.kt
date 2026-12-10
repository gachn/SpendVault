package online.velozen.spendvault.data.db

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * v24 rebuilds the derived `bills` table. Its CREATE statements must be exactly what Room
 * generates for [BillEntity] (read from the KSP-generated `AppDatabase_Impl`), otherwise Room's
 * schema validation fails on upgraded installs. Skipped when the generated file is absent.
 */
class Migration23to24Test {

    @Test
    fun billsSqlMatchesRoomGeneratedSchema() {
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
            .filter { it.contains("`bills`") }
            .toList()

        assertEquals("DROP TABLE IF EXISTS `bills`", AppDatabase.MIGRATION_23_24_SQL.first())
        assertEquals(generated, AppDatabase.MIGRATION_23_24_SQL.drop(1))
    }
}
