package com.aether.feature.auth.contacts

import android.content.Context
import android.provider.ContactsContract
import androidx.compose.runtime.Immutable
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.database.dao.UserDao
import com.aether.core.sync.discovery.AddContactResult
import com.aether.core.sync.discovery.AddressBookEntry
import com.aether.core.sync.discovery.ContactDirectory
import com.aether.core.sync.discovery.ContactLink
import com.aether.core.sync.discovery.DiscoveryResult
import com.aether.feature.auth.phone.DefaultRegionSource
import com.aether.feature.auth.phone.PhoneNumbers
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** A person on Aether in the contact list. */
@Immutable
data class ContactRow(val id: String, val displayName: String, val username: String?, val phone: String?, val avatarPath: String?)

/** Contacts for the Add Contact screen (faked in tests). */
interface ContactsRepository {
    fun observeContacts(): Flow<List<ContactRow>>

    /** Reads the device address book (permission already granted) and runs private discovery over it. */
    suspend fun discoverFromAddressBook(): DiscoveryResult

    suspend fun addByUsername(username: String): AddContactResult

    suspend fun addByLink(link: ContactLink): AddContactResult

    suspend fun selfLink(): ContactLink?
}

class DeviceContactsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val users: UserDao,
    private val directory: ContactDirectory,
    private val numbers: PhoneNumbers,
    private val region: DefaultRegionSource,
    private val dispatchers: AetherDispatchers,
) : ContactsRepository {
    override fun observeContacts(): Flow<List<ContactRow>> = users.observeContacts().map { rows ->
        rows.map { ContactRow(it.id, it.displayName, it.username, it.phoneE164?.let(numbers::formatInternational), it.avatarLocalPath) }
    }

    override suspend fun discoverFromAddressBook(): DiscoveryResult = directory.discover(readAddressBook())

    override suspend fun addByUsername(username: String): AddContactResult = directory.addByUsername(username)

    override suspend fun addByLink(link: ContactLink): AddContactResult = directory.addByLink(link)

    override suspend fun selfLink(): ContactLink? = directory.selfLink()

    /** Every phone number in the address book that libphonenumber accepts, in E.164, with its contact's name. */
    private suspend fun readAddressBook(): List<AddressBookEntry> = withContext(dispatchers.io) {
        val home = region.regionCode()
        val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
        val entries = mutableListOf<AddressBookEntry>()
        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, null)?.use { cursor ->
            val numberColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val nameColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val e164 = cursor.getString(numberColumn)?.let { numbers.toE164(home, it) } ?: continue
                entries += AddressBookEntry(e164, cursor.getString(nameColumn).orEmpty())
            }
        }
        entries
    }
}
