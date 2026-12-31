package app.klipino.core

import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Password-based encryption for one clip. The password is never stored with the history. */
object ClipCipher {
    private const val PREFIX = "KLC1:"
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val KEY_BITS = 256
    private const val ITERATIONS = 210_000
    private val random = SecureRandom()

    /** Keeps an unlocked clip's password only for the edit session, and clears it when closed. */
    class PasswordSession(password:CharArray):AutoCloseable {
        private val lock=Any()
        private var secret:CharArray?=password.copyOf()

        fun encrypt(plainText:String):String {
            val current=synchronized(lock) { secret?.copyOf() ?: throw IllegalStateException("PASSWORD_SESSION_CLOSED") }
            return this@ClipCipher.encrypt(plainText,current)
        }

        override fun close() {
            synchronized(lock) {
                secret?.fill('\u0000')
                secret=null
            }
        }
    }

    fun encrypt(plainText: String, password: CharArray): String {
        if(password.isEmpty() || password.size > MAX_CLIP_PASSWORD_LENGTH) {
            password.fill('\u0000')
            throw IllegalArgumentException("INVALID_PASSWORD_LENGTH")
        }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        var key:ByteArray?=null
        try {
            val derived=derive(password,salt)
            key=derived
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derived,"AES"), GCMParameterSpec(128,nonce))
            val plain = plainText.toByteArray(Charsets.UTF_8)
            try {
                val encrypted = cipher.doFinal(plain)
                val envelope = ByteBuffer.allocate(salt.size + nonce.size + encrypted.size)
                    .put(salt).put(nonce).put(encrypted).array()
                return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(envelope)
            } finally { plain.fill(0) }
        } finally {
            key?.fill(0)
            password.fill('\u0000')
        }
    }

    @Throws(WrongPasswordException::class)
    fun decrypt(encoded: String, password: CharArray): String {
        if(password.size > MAX_CLIP_PASSWORD_LENGTH) {
            password.fill('\u0000')
            throw IllegalArgumentException("INVALID_PASSWORD_LENGTH")
        }
        val envelope = try {
            require(encoded.startsWith(PREFIX))
            Base64.getUrlDecoder().decode(encoded.substring(PREFIX.length))
        } catch (_: IllegalArgumentException) {
            password.fill('\u0000')
            throw IllegalArgumentException("INVALID_ENCRYPTED_CLIP")
        }
        if(envelope.size < SALT_BYTES + NONCE_BYTES + 16) {
            password.fill('\u0000')
            throw IllegalArgumentException("INVALID_ENCRYPTED_CLIP")
        }
        val input = ByteBuffer.wrap(envelope)
        val salt = ByteArray(SALT_BYTES).also(input::get)
        val nonce = ByteArray(NONCE_BYTES).also(input::get)
        val ciphertext = ByteArray(input.remaining()).also(input::get)
        var key:ByteArray?=null
        try {
            val derived=derive(password,salt)
            key=derived
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(derived,"AES"), GCMParameterSpec(128,nonce))
            val plain = cipher.doFinal(ciphertext)
            try { return plain.toString(Charsets.UTF_8) } finally { plain.fill(0) }
        } catch (_: AEADBadTagException) {
            throw WrongPasswordException()
        } finally {
            key?.fill(0)
            password.fill('\u0000')
            ciphertext.fill(0)
        }
    }

    fun isEncryptedPayload(value: String):Boolean = try {
        if(!value.startsWith(PREFIX))false else Base64.getUrlDecoder().decode(value.substring(PREFIX.length))
            .size >= SALT_BYTES + NONCE_BYTES + 16
    } catch (_:IllegalArgumentException) { false }

    private fun derive(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    class WrongPasswordException : Exception()
}
