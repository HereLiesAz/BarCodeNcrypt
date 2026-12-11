package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.ports.ScanResult
import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.Refusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ContactsTests {

    @Test
    fun `adding a contact needs a name`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        val c = h.model.contacts
        val add = h.model.contactActs.add
        assertEquals("contact.name", assertIs<ActState.Blocked>(add.state()).gate.id)
        c.newName = "   "
        assertIs<ActState.Blocked>(add.state())

        c.newName = "  Mara "
        assertEquals(ActState.Settled, add.engage())
        assertEquals(listOf("Mara"), c.contacts.map { it.name })
        assertEquals("", c.newName)
    }

    @Test
    fun `renaming needs a different, non-blank name`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        val id = h.book.addContact("Mara").id
        val c = h.model.contacts
        val rename = h.model.contactActs.rename(id)

        c.renameDraft = "Mara"
        assertIs<ActState.Blocked>(rename.state())
        c.renameDraft = " "
        assertIs<ActState.Blocked>(rename.state())
        c.renameDraft = "Maya"
        assertEquals(ActState.Settled, rename.engage())
        assertEquals("Maya", c.contact(id)?.name)
    }

    @Test
    fun `deleting a contact leaves an inverse that brings the contact and its keys back`() =
        runTest(UnconfinedTestDispatcher()) {
            val h = Harness(backgroundScope)
            val id = h.contactWithKey("Mara", "code-1")
            val c = h.model.contacts
            val contact = assertNotNull(c.contact(id))
            val delete = h.model.contactActs.delete(contact)

            assertTrue(delete.reversible, "destruction must declare how it is undone")
            assertEquals(ActState.Settled, delete.engage())
            assertNull(c.contact(id))
            assertEquals(0, c.keysOf(id).size)

            assertEquals(ActState.Settled, assertNotNull(delete.inverse).engage())
            assertEquals("Mara", c.contact(id)?.name)
            assertEquals(1, c.keysOf(id).size)
        }

    @Test
    fun `restoring something that was never deleted is refused`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        val id = h.contactWithKey("Mara", "code-1")
        val delete = h.model.contactActs.delete(assertNotNull(h.model.contacts.contact(id)))
        assertEquals(ActState.Refused(Refusal.Expired), assertNotNull(delete.inverse).engage())
    }

    @Test
    fun `saving a key is blocked until a barcode is scanned`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        val id = h.book.addContact("Mara").id
        val c = h.model.contacts
        val save = h.model.contactActs.savePairing(id)
        assertEquals("key.barcode", assertIs<ActState.Blocked>(save.state()).gate.id)

        h.scripted.enqueue(ScanResult.Scanned("barcode-value"))
        assertEquals(ActState.Settled, h.model.contactActs.scanBarcode.engage())
        assertTrue(c.hasDraftBarcode)
        assertEquals(ActState.Ready, save.state())

        c.draftPassword = "pw"
        assertEquals(ActState.Settled, save.engage())
        val key = c.keysOf(id).single()
        assertEquals("barcode-value", key.barcodeValue)
        assertEquals("pw", key.password)
        assertTrue(!c.hasDraftBarcode, "the draft is cleared once saved")
    }

    @Test
    fun `a password can be scanned as well as typed`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        h.scripted.enqueue(ScanResult.Scanned("scanned-pw"))
        assertEquals(ActState.Settled, h.model.contactActs.scanPassword.engage())
        assertEquals("scanned-pw", h.model.contacts.draftPassword)
    }

    @Test
    fun `every way a scan can end maps to its own refusal`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        val scan = h.model.contactActs.scanBarcode
        h.scripted.enqueue(ScanResult.Cancelled)
        assertEquals(ActState.Refused(Refusal.Interrupted), scan.engage())
        h.scripted.enqueue(ScanResult.PermissionDenied)
        assertEquals(ActState.Refused(Refusal.Denied), scan.engage())
        h.scripted.enqueue(ScanResult.Unavailable)
        assertEquals(ActState.Refused(Refusal.Unreachable), scan.engage())
        assertTrue(!h.model.contacts.hasDraftBarcode)
    }

    @Test
    fun `deleting a key can be undone`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        val id = h.contactWithKey("Mara", "code-1")
        val key = h.model.contacts.keysOf(id).single()
        val delete = h.model.contactActs.deletePairing(key)

        assertEquals(ActState.Settled, delete.engage())
        assertEquals(0, h.model.contacts.keysOf(id).size)
        assertEquals(ActState.Settled, assertNotNull(delete.inverse).engage())
        assertEquals(1, h.model.contacts.keysOf(id).size)
    }
}
