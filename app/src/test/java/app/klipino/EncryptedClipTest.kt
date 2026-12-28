package app.klipino

import app.klipino.core.*
import org.junit.Assert.*
import org.junit.Test

class EncryptedClipTest {
    private class MemorySlot : Slot {
        var bytes=byteArrayOf()
        override fun read()=bytes.copyOf()
        override fun writeAndSync(bytes:ByteArray) { this.bytes=bytes.copyOf() }
    }

    @Test fun encryptedTextIsAuthenticatedAndRequiresItsPassword() {
        val payload=ClipCipher.encrypt("secret text","clip password".toCharArray())
        assertTrue(ClipCipher.isEncryptedPayload(payload))
        assertEquals("secret text",ClipCipher.decrypt(payload,"clip password".toCharArray()))
        try {
            ClipCipher.decrypt(payload,"wrong password".toCharArray())
            fail("Wrong password decrypted the clip")
        } catch (_:ClipCipher.WrongPasswordException) { }
    }

    @Test fun passwordSessionReencryptsEditsAndCanBeClosed() {
        val session=ClipCipher.PasswordSession("clip password".toCharArray())
        val payload=session.encrypt("edited secret")

        assertEquals("edited secret",ClipCipher.decrypt(payload,"clip password".toCharArray()))
        session.close()
        try {
            session.encrypt("after close")
            fail("A closed password session encrypted text")
        } catch (error:IllegalStateException) {
            assertEquals("PASSWORD_SESSION_CLOSED",error.message)
        }
    }

    @Test fun repositoryReplacesTextButRetainsTitleAndHidesSearchMatches() {
        val first=MemorySlot();val second=MemorySlot()
        val repository=HistoryRepository(first,second)
        val id=repository.addNote("private body",1,title="Visible title",pinned=true)
        val payload=ClipCipher.encrypt("private body","clip password".toCharArray())

        assertTrue(repository.encryptEntry(id,payload,"a reminder"))
        val saved=repository.entry(id)!!
        assertTrue(saved.encrypted)
        assertEquals("Visible title",saved.title)
        assertEquals("a reminder",saved.passwordReminder)
        assertEquals(emptyList<Entry>(),repository.search("private body"))
        assertEquals(id,repository.search("Visible title").single().id)
        assertEquals(repository.state,SnapshotCodec.decode(first.bytes))
        assertEquals(repository.state,SnapshotCodec.decode(second.bytes))
        try {
            repository.edit(id,"replacement")
            fail("An encrypted clip was edited as plain text")
        } catch (error:StoreException) {
            assertEquals("ENCRYPTED_ENTRY_READ_ONLY",error.reason)
        }
    }

    @Test fun encryptedEntryCanBeEditedWithoutLosingItsProtectionOrOrganization() {
        val first=MemorySlot();val second=MemorySlot()
        val repository=HistoryRepository(first,second)
        val id=repository.addNote("private body",1,title="Old title",folder="Private",pinned=true)
        val password="clip password".toCharArray()
        assertTrue(repository.encryptEntry(id,ClipCipher.encrypt("private body",password.copyOf()),"reminder"))
        val replacement=ClipCipher.encrypt("edited private body",password.copyOf())

        assertTrue(repository.editEncryptedEntry(id,replacement,"New title"))

        val saved=repository.entry(id)!!
        assertTrue(saved.encrypted)
        assertEquals("edited private body",ClipCipher.decrypt(saved.text,password.copyOf()))
        assertEquals("New title",saved.title)
        assertEquals("Private",saved.folder)
        assertTrue(saved.pinned)
        assertEquals("reminder",saved.passwordReminder)
        assertEquals(emptyList<Entry>(),repository.search("edited private body"))
        assertEquals(repository.state,SnapshotCodec.decode(first.bytes))
        assertEquals(repository.state,SnapshotCodec.decode(second.bytes))
    }

    @Test fun encryptedEntryEditRejectsPlainEntriesAndInvalidCiphertext() {
        val repository=HistoryRepository(MemorySlot(),MemorySlot())
        val id=repository.addNote("plain body",1)
        try {
            repository.editEncryptedEntry(id,"plain replacement",null)
            fail("A plain entry was edited through the encrypted path")
        } catch (error:StoreException) {
            assertEquals("ENTRY_NOT_ENCRYPTED",error.reason)
        }
        assertTrue(repository.encryptEntry(id,ClipCipher.encrypt("plain body","clip password".toCharArray()),null))
        try {
            repository.editEncryptedEntry(id,"KLC1:invalid",null)
            fail("Invalid ciphertext was accepted")
        } catch (error:StoreException) {
            assertEquals("INVALID_ENCRYPTED_CLIP",error.reason)
        }
    }
}
