package online.velozen.spendvault.sync

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import online.velozen.spendvault.data.db.PatternSource
import online.velozen.spendvault.data.db.SmsPatternEntity
import online.velozen.spendvault.privacy.PatternTemplate
import org.json.JSONObject
import java.security.MessageDigest

/**
 * One learned pattern offered to the shared registry: the PRIV-1 masked template, its field map
 * and DLT sender key, nothing else. No regex, sample SMS, match counts or device identifier leave
 * the device. Built only from rows that stored a template (learned from masked text), and the
 * template is re-checked by [PatternTemplate.fromEcho] (no digit run of 4+, no '@') before use.
 *
 * [id] is a hash of the content, so every install that learned the same template votes on the
 * same document and the server can count distinct installs.
 */
class TemplateSubmission private constructor(
    val id: String,
    val senderKey: String,
    val template: String,
    val fields: Map<String, String>,
) {
    fun toDocument(country: String): Map<String, Any> = mapOf(
        "format" to PackManifest.FORMAT,
        "country" to country,
        "sender" to senderKey,
        "template" to template,
        "fields" to fields,
        "createdAt" to FieldValue.serverTimestamp(),
    )

    companion object {
        /** Patterns must have parsed at least this many messages before they are offered. */
        const val MIN_MATCHES = 3
        private val SHAREABLE_SOURCES = setOf(PatternSource.HEURISTIC, PatternSource.AI)

        fun from(row: SmsPatternEntity): TemplateSubmission? {
            if (row.source !in SHAREABLE_SOURCES || !row.enabled || row.matchCount < MIN_MATCHES) return null
            val key = row.senderKey ?: return null
            val raw = row.template ?: return null
            val fieldsJson = row.fieldMapJson ?: return null
            val fieldMap = runCatching {
                val o = JSONObject(fieldsJson)
                o.keys().asSequence().associateWith { o.getString(it) }
            }.getOrNull() ?: return null
            val t = PatternTemplate.fromEcho(key, raw, fieldMap) ?: return null
            if ("amount" !in t.fieldMap || t.senderId != key) return null
            val fields = t.fieldMap.toSortedMap()
            val id = sha256("${t.senderId}\n${t.template}\n$fields")
            return TemplateSubmission(id, t.senderId, t.template, fields)
        }

        private fun sha256(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** Where submissions go. [FirestoreSubmissionSink] in the app; a fake in tests. */
fun interface SubmissionSink {
    suspend fun submit(submission: TemplateSubmission, installId: String, country: String)
}

/**
 * Writes `pattern_submissions/{id}/votes/{installId}`. Firestore rules allow create only, with
 * exactly these fields (see firebase/firestore.rules); nothing can be read back from the app.
 */
class FirestoreSubmissionSink(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
) : SubmissionSink {
    override suspend fun submit(submission: TemplateSubmission, installId: String, country: String) {
        firestore.collection(COLLECTION).document(submission.id)
            .collection("votes").document(installId)
            .set(submission.toDocument(country))
            .await()
    }

    companion object {
        const val COLLECTION = "pattern_submissions"
    }
}
