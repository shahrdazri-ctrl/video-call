package com.aether.core.sync.share

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.test.core.app.ApplicationProvider
import com.aether.core.common.dispatchers.SingleAetherDispatchers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
class AndroidDeviceContactReaderTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val provider = FakeContacts()
    private val reader = AndroidDeviceContactReader(app, SingleAetherDispatchers(Dispatchers.Unconfined))
    private val picked = Uri.parse("content://com.android.contacts/data/phones/7")

    /** The picked phone row plus the contact's data rows, as the contacts provider serves them. */
    class FakeContacts : ContentProvider() {
        var pickedRow: Array<Any?>? = arrayOf(42L, "Ada Lovelace", "+15550001")
        val dataQueries = mutableListOf<Array<String>?>()

        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor {
            if (uri == ContactsContract.Data.CONTENT_URI) {
                dataQueries += args
                return MatrixCursor(arrayOf(ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1)).apply {
                    addRow(arrayOf(Phone.CONTENT_ITEM_TYPE, "+15550001"))
                    addRow(arrayOf(Phone.CONTENT_ITEM_TYPE, " +15550002 "))
                    addRow(arrayOf(Email.CONTENT_ITEM_TYPE, "ada@example.test"))
                    addRow(arrayOf(Email.CONTENT_ITEM_TYPE, "   "))
                    addRow(arrayOf(Organization.CONTENT_ITEM_TYPE, "Analytical Engines"))
                    addRow(arrayOf(Organization.CONTENT_ITEM_TYPE, "Second Org"))
                }
            }
            return MatrixCursor(arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER)).apply { pickedRow?.let(::addRow) }
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }

    @Before
    fun setUp() {
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
    }

    @Test
    fun withoutContactsPermissionOnlyThePickedRowIsUsed(): Unit = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        assertEquals(PickedContact("Ada Lovelace", listOf("+15550001"), emptyList(), null), reader.read(picked))
        assertEquals(0, provider.dataQueries.size)
    }

    @Test
    fun withContactsPermissionTheCardIsCompleted(): Unit = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        val contact = reader.read(picked)!!
        assertEquals("Ada Lovelace", contact.displayName)
        assertEquals(listOf("+15550001", "+15550002"), contact.phoneNumbers)
        assertEquals(listOf("ada@example.test"), contact.emails)
        assertEquals("Analytical Engines", contact.organization)
        assertEquals("42", provider.dataQueries.single()!![0])
    }

    @Test
    fun aNamelessRowFallsBackToTheNumberAndEmptyRowsAreIgnored(): Unit = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        provider.pickedRow = arrayOf(1L, "", "+15550009")
        assertEquals("+15550009", reader.read(picked)!!.displayName)
        provider.pickedRow = arrayOf(1L, "", "")
        assertNull(reader.read(picked))
        provider.pickedRow = null
        assertNull(reader.read(picked))
    }
}
