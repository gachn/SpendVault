package online.velozen.spendvault.messaging

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** A phonebook entry (SPEC MSG-7). */
data class ContactInfo(val name: String, val number: String, val photoUri: String? = null)

/**
 * Phonebook access through [ContactsContract] (SPEC §8.1). Every call degrades to "no contact"
 * without READ_CONTACTS. Lookups are cached per address for the life of the process.
 */
class ContactResolver(context: Context) {

    private val appContext = context.applicationContext
    private val cache = ConcurrentHashMap<String, Optional>()

    private data class Optional(val value: ContactInfo?)

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Contact saved for [address] (phone numbers only), or null. */
    suspend fun lookup(address: String): ContactInfo? {
        if (address.isBlank() || address.any { it.isLetter() } || !hasPermission()) return null
        cache[address]?.let { return it.value }
        val found = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
                appContext.contentResolver.query(
                    uri,
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI),
                    null, null, null,
                )?.use { c -> if (c.moveToFirst()) ContactInfo(c.getString(0), address, c.getString(1)) else null }
            }.getOrNull()
        }
        cache[address] = Optional(found)
        return found
    }

    suspend fun isContact(address: String): Boolean = lookup(address) != null

    /** Contacts whose name or number matches [query] (compose recipient picker). */
    suspend fun search(query: String, limit: Int = 30): List<ContactInfo> {
        if (!hasPermission()) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching {
                val uri = if (query.isBlank()) {
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                } else {
                    Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(query.trim()))
                }
                appContext.contentResolver.query(
                    uri,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
                    ),
                    null, null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC",
                )?.use { c ->
                    val out = LinkedHashMap<String, ContactInfo>()
                    while (c.moveToNext() && out.size < limit) {
                        val number = c.getString(1) ?: continue
                        val key = number.filter { it.isDigit() }.takeLast(10)
                        if (key in out) continue
                        out[key] = ContactInfo(c.getString(0) ?: number, number, c.getString(2))
                    }
                    out.values.toList()
                }.orEmpty()
            }.getOrDefault(emptyList())
        }
    }

    fun clearCache() = cache.clear()
}
