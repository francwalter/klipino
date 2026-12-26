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
}
