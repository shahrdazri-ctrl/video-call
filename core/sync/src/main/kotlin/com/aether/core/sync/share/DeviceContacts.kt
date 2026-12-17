package com.aether.core.sync.share

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data
import androidx.core.content.ContextCompat
import com.aether.core.common.dispatchers.AetherDispatchers
import kotlinx.coroutines.withContext

/** A contact picked from the phone's address book, ready to become a vCard. Never logged. */
data class PickedContact(
    val displayName: String,
    val phoneNumbers: List<String>,
    val emails: List<String>,
    val organization: String?,
)

/** Reads the contact behind a system contact-picker result. */
fun interface DeviceContactReader {
    suspend fun read(uri: Uri): PickedContact?
}

/**
 * The system picker (`ACTION_PICK` on phone numbers) grants one-off read access to the chosen row, so a name and number
 * are always available without any permission. With `READ_CONTACTS` (granted for contact discovery) the card is
 * completed with the contact's other numbers, e-mail addresses and organization.
 */
class AndroidDeviceContactReader(
    private val context: Context,
    private val dispatchers: AetherDispatchers,
) : DeviceContactReader {
    override suspend fun read(uri: Uri): PickedContact? = withContext(dispatchers.io) {
        val resolver = context.contentResolver
        val picked = runCatching {
            resolver.query(uri, arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                Triple(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty())
            }
        }.getOrNull() ?: return@withContext null
        val (contactId, name, number) = picked
        if (name.isBlank() && number.isBlank()) return@withContext null
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (!granted) return@withContext PickedContact(name.ifBlank { number }, listOfNotNull(number.ifBlank { null }), emptyList(), null)
        val phones = linkedSetOf<String>().apply { if (number.isNotBlank()) add(number) }
        val emails = linkedSetOf<String>()
        var organization: String? = null
        runCatching {
            resolver.query(
                Data.CONTENT_URI,
                arrayOf(Data.MIMETYPE, Data.DATA1),
                "${Data.CONTACT_ID} = ? AND ${Data.MIMETYPE} IN (?, ?, ?)",
                arrayOf(contactId.toString(), Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, Organization.CONTENT_ITEM_TYPE),
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val value = c.getString(1)?.trim().orEmpty()
                    if (value.isEmpty()) continue
                    when (c.getString(0)) {
                        Phone.CONTENT_ITEM_TYPE -> phones += value
                        Email.CONTENT_ITEM_TYPE -> emails += value
                        Organization.CONTENT_ITEM_TYPE -> if (organization == null) organization = value
                    }
                }
            }
        }
        PickedContact(name.ifBlank { number }, phones.take(MAX_ENTRIES), emails.take(MAX_ENTRIES), organization)
    }

    private companion object {
        const val MAX_ENTRIES = 8
    }
}
