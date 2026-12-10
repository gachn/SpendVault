package online.velozen.spendvault.sync

import kotlinx.coroutines.test.runTest
import online.velozen.spendvault.ai.HeuristicPatternGenerator
import online.velozen.spendvault.data.db.PatternSource
import online.velozen.spendvault.data.db.SmsPatternEntity
import online.velozen.spendvault.data.repository.PatternRepository
import online.velozen.spendvault.parser.PatternEngine
import online.velozen.spendvault.parser.model.SmsMessage
import online.velozen.spendvault.parser.model.TxnDirection
import online.velozen.spendvault.privacy.PatternTemplate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternSyncTest {

    private val hdfcSms =
        "Your A/c XX1234 is debited with INR 1,250.00 on 03-Dec-26 at AMAZON PAY. Avl Bal INR 12,000.50. Ref 998877665544"
    private val hdfcOther =
        "Your A/c XX9876 is debited with INR 75.00 on 04-Dec-26 at SWIGGY. Avl Bal INR 11,925.50. Ref 112233445566"

    private suspend fun learnedTemplate(): PatternTemplate =
        HeuristicPatternGenerator().generate(hdfcSms, "VM-HDFCBK")!!.template!!

    private fun packJson(key: String, v: Int, vararg templates: Pair<String, Map<String, String>>) =
        JSONObject()
            .put("format", 1).put("senderKey", key).put("v", v)
            .put(
                "patterns",
                JSONArray(
                    templates.mapIndexed { i, (t, f) ->
                        JSONObject().put("id", "p$i").put("name", "Shared $i").put("template", t).put("fields", JSONObject(f))
                    },
                ),
            ).toString()

    // ── manifest / pack parsing / planning ──────────────────────────────────────────────────

    @Test
    fun `manifest parse keeps only well formed entries`() {
        val sha = "a".repeat(64)
        val m = PackManifest.parse(
            """{"format":1,"country":"IN","senders":{"HDFCBK":{"v":3,"sha256":"$sha"},
               "bad key":{"v":1,"sha256":"$sha"},"ICICIB":{"v":0,"sha256":"$sha"},"SBIINB":{"v":2,"sha256":"xyz"}}}""",
        )!!
        assertEquals(setOf("HDFCBK"), m.senders.keys)
        assertNull(PackManifest.parse("""{"format":2,"country":"IN","senders":{}}"""))
        assertNull(PackManifest.parse("not json"))
    }

    @Test
    fun `pack parse rejects mismatched key or version`() {
        val json = packJson("HDFCBK", 3, "x {AMOUNT}" to mapOf("amount" to "AMOUNT"))
        assertNotNull(PatternPack.parse(json, "HDFCBK", 3))
        assertNull(PatternPack.parse(json, "ICICIB", 3))
        assertNull(PatternPack.parse(json, "HDFCBK", 4))
    }

    @Test
    fun `plan fetches only inbox senders with changed packs and drops withdrawn ones`() {
        val e = { v: Int -> PackManifest.Entry(v, "a".repeat(64)) }
        val manifest = PackManifest("IN", mapOf("HDFCBK" to e(3), "ICICIB" to e(1), "SBIINB" to e(2), "AXISBK" to e(1)))
        val plan = PackPlan.of(
            inboxKeys = setOf("HDFCBK", "ICICIB", "SBIINB", "KOTAKB"),
            manifest = manifest,
            installed = mapOf("HDFCBK" to 2, "ICICIB" to 1, "OLDBNK" to 4),
        )
        assertEquals(listOf("HDFCBK", "SBIINB"), plan.fetch) // ICICIB current, KOTAKB not served, AXISBK not in inbox
        assertEquals(listOf("OLDBNK"), plan.drop)
    }

    // ── verifier ────────────────────────────────────────────────────────────────────────────

    @Test
    fun `verifier accepts a learned template and the result parses real SMS of any header`() = runTest {
        val t = learnedTemplate()
        val pack = PatternPack.parse(packJson("HDFCBK", 3, t.template to t.fieldMap), "HDFCBK", 3)!!
        val r = PackVerifier.verify(pack)
        assertEquals(1, r.accepted.size)
        val row = r.accepted.single()
        assertEquals(PatternSource.CLOUD, row.source)
        assertEquals("HDFCBK", row.senderKey)
        assertEquals(3, row.cloudVersion)
        assertEquals(PackVerifier.CLOUD_PRIORITY, row.priority)

        val repo = PatternRepository(FakePatternDao())
        repo.replaceCloudPack("HDFCBK", r.accepted)
        val m = PatternEngine().match(SmsMessage("JD-HDFCBK-S", hdfcOther, 0L), repo.compiled())!!
        assertEquals(7500L, m.transaction.amountMinor)
        assertEquals(TxnDirection.DEBIT, m.transaction.direction)
        assertNull(PatternEngine().match(SmsMessage("VM-ICICIB", hdfcOther, 0L), repo.compiled()))
    }

    @Test
    fun `verifier rejects unsafe or unusable templates`() {
        val pack = PatternPack(
            "HDFCBK", 1,
            listOf(
                // identifying digits left in
                PackPattern("a", "a", "A/c 123456 debited INR {AMOUNT}", mapOf("amount" to "AMOUNT")),
                // email-like text
                PackPattern("b", "b", "debited INR {AMOUNT} x@y", mapOf("amount" to "AMOUNT")),
                // no amount token at all
                PackPattern("c", "c", "debited INR {NUM}", emptyMap()),
                // no direction word
                PackPattern("d", "d", "balance INR {AMOUNT}", mapOf("amount" to "AMOUNT")),
                // good, and a duplicate of it
                PackPattern("e", "e", "debited INR {AMOUNT} at {MERCHANT}", mapOf("amount" to "AMOUNT")),
                PackPattern("f", "f", "debited INR {AMOUNT} at {MERCHANT}", mapOf("amount" to "AMOUNT")),
            ),
        )
        val r = PackVerifier.verify(pack)
        assertEquals(1, r.accepted.size)
        assertEquals(5, r.rejected)
    }

    // ── submissions ─────────────────────────────────────────────────────────────────────────

    private suspend fun learnedRow(matchCount: Int = 5, source: String = PatternSource.HEURISTIC): SmsPatternEntity {
        val g = HeuristicPatternGenerator().generate(hdfcSms, "VM-HDFCBK")!!
        return SmsPatternEntity(
            name = g.name, senderRegex = g.senderRegex, bodyRegex = g.bodyRegex, priority = 60,
            source = source, matchCount = matchCount, sampleSms = hdfcSms,
            template = g.template!!.template,
            fieldMapJson = JSONObject(g.template!!.fieldMap as Map<*, *>).toString(),
            senderKey = "HDFCBK",
        )
    }

    @Test
    fun `submission carries only the masked template`() = runTest {
        val s = TemplateSubmission.from(learnedRow())!!
        assertEquals("HDFCBK", s.senderKey)
        assertEquals(64, s.id.length)
        val text = s.template + s.fields
        for (leak in listOf("1234", "1,250", "12,000", "998877665544", "AMAZON", "VM-")) {
            assertFalse("leaked $leak", text.contains(leak))
        }
        assertEquals(s.id, TemplateSubmission.from(learnedRow(matchCount = 9))!!.id) // content hash, not row state
    }

    @Test
    fun `rows without template, too few matches or other sources are never submitted`() = runTest {
        val row = learnedRow()
        assertNull(TemplateSubmission.from(row.copy(template = null)))
        assertNull(TemplateSubmission.from(row.copy(senderKey = null)))
        assertNull(TemplateSubmission.from(row.copy(matchCount = 1)))
        assertNull(TemplateSubmission.from(row.copy(source = PatternSource.USER)))
        assertNull(TemplateSubmission.from(row.copy(source = PatternSource.CLOUD)))
        assertNull(TemplateSubmission.from(row.copy(enabled = false)))
        assertNull(TemplateSubmission.from(row.copy(template = "A/c 123456 debited INR {AMOUNT}")))
    }

    // ── end to end with fakes ───────────────────────────────────────────────────────────────

    private class FakePrefs : PatternSyncService.Prefs {
        val uploaded = mutableSetOf<String>()
        override fun installId() = "00000000-0000-0000-0000-000000000001"
        override fun uploadedIds() = uploaded.toSet()
        override fun markUploaded(ids: Collection<String>) { uploaded += ids }
    }

    private class FakeSource(var manifest: PackManifest?, val packs: Map<String, PatternPack>) : PackSource {
        val requested = mutableListOf<String>()
        override suspend fun manifest(country: String) = manifest
        override suspend fun pack(country: String, senderKey: String, entry: PackManifest.Entry): PatternPack? {
            requested += senderKey
            return packs[senderKey]?.takeIf { it.version == entry.version }
        }
    }

    @Test
    fun `sync installs inbox packs, drops withdrawn ones, uploads once`() = runTest {
        val dao = FakePatternDao()
        val repo = PatternRepository(dao)
        dao.insert(learnedRow())
        dao.insert(SmsPatternEntity(name = "old", bodyRegex = "x", priority = 55, source = PatternSource.CLOUD, senderKey = "OLDBNK", cloudVersion = 1))

        val t = learnedTemplate()
        val sha = "b".repeat(64)
        val source = FakeSource(
            PackManifest("IN", mapOf("HDFCBK" to PackManifest.Entry(2, sha), "AXISBK" to PackManifest.Entry(1, sha))),
            mapOf("HDFCBK" to PatternPack.parse(packJson("HDFCBK", 2, t.template to t.fieldMap), "HDFCBK", 2)!!),
        )
        val submitted = mutableListOf<Pair<TemplateSubmission, String>>()
        val added = mutableListOf<Long>()
        val prefs = FakePrefs()
        val service = PatternSyncService(
            patterns = repo,
            inboxSenders = { listOf("VM-HDFCBK", "JD-HDFCBK-S", "+919876543210", "56767") },
            source = source,
            sink = { s, id, _ -> submitted += s to id },
            prefs = prefs,
            sharingAllowed = { true },
            onPatternsAdded = { added += it },
            log = { _, _ -> },
        )

        val r = service.syncPatterns()
        assertTrue(r.error, r.isSuccess)
        assertEquals(listOf("HDFCBK"), source.requested) // AXISBK not in inbox; phone/short code ignored
        assertEquals(1, r.patternsMerged)
        assertEquals(1, added.size)
        assertTrue(dao.rows.none { it.senderKey == "OLDBNK" })
        assertEquals(1, r.patternsUploaded)
        assertEquals("00000000-0000-0000-0000-000000000001", submitted.single().second)

        // Second run: nothing changed, nothing fetched or re-uploaded.
        source.requested.clear()
        val r2 = service.syncPatterns()
        assertEquals(emptyList<String>(), source.requested)
        assertEquals(0, r2.patternsUploaded)
        assertEquals(1, submitted.size)
    }

    @Test
    fun `sharing off uploads nothing and a missing manifest is an error`() = runTest {
        val dao = FakePatternDao()
        dao.insert(learnedRow())
        val submitted = mutableListOf<TemplateSubmission>()
        val service = PatternSyncService(
            patterns = PatternRepository(dao),
            inboxSenders = { listOf("VM-HDFCBK") },
            source = FakeSource(null, emptyMap()),
            sink = { s, _, _ -> submitted += s },
            prefs = FakePrefs(),
            sharingAllowed = { false },
            log = { _, _ -> },
        )
        val r = service.syncPatterns()
        assertFalse(r.isSuccess)
        assertEquals(0, r.patternsUploaded)
        assertTrue(submitted.isEmpty())
    }

    @Test
    fun `user-disabled cloud pattern stays disabled across a pack update`() = runTest {
        val dao = FakePatternDao()
        val repo = PatternRepository(dao)
        val t = learnedTemplate()
        val v1 = PackVerifier.verify(PatternPack.parse(packJson("HDFCBK", 1, t.template to t.fieldMap), "HDFCBK", 1)!!)
        val id = repo.replaceCloudPack("HDFCBK", v1.accepted).single()
        repo.setEnabled(id, false)
        val v2 = PackVerifier.verify(PatternPack.parse(packJson("HDFCBK", 2, t.template to t.fieldMap), "HDFCBK", 2)!!)
        repo.replaceCloudPack("HDFCBK", v2.accepted)
        val row = dao.rows.single { it.senderKey == "HDFCBK" }
        assertEquals(2, row.cloudVersion)
        assertFalse(row.enabled)
    }

    @Test
    fun `http source checks pack hash`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            HttpPackSource.sha256(ByteArray(0)),
        )
    }
}
