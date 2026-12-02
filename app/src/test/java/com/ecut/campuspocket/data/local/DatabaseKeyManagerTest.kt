package com.ecut.campuspocket.data.local

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyStoreException
import java.util.Base64
import javax.crypto.AEADBadTagException

class DatabaseKeyManagerTest {

    private class InMemoryKeyValueStore : DatabaseKeyManager.KeyValueStore {
        private val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private class FakeKeystoreCipher : DatabaseKeyManager.KeystoreCipher {
        var nextDecryptError: Throwable? = null
        var deleteKeyCalled = 0

        override fun encrypt(plain: ByteArray): String =
            "enc:" + Base64.getEncoder().encodeToString(plain)

        override fun decrypt(encoded: String): ByteArray {
            nextDecryptError?.let {
                nextDecryptError = null
                throw it
            }
            require(encoded.startsWith("enc:")) { "加密数据库口令格式损坏" }
            return Base64.getDecoder().decode(encoded.removePrefix("enc:"))
        }

        override fun deleteKey() {
            deleteKeyCalled++
        }
    }

    @Test
    fun `first creation persists 256-bit passphrase and reuses it`() {
        val store = InMemoryKeyValueStore()
        val cipher = FakeKeystoreCipher()
        val manager = DatabaseKeyManager(store, cipher, logger = { _, _ -> })

        var invalidated = false
        val first = manager.getOrCreatePassphrase { invalidated = true }
        val second = manager.getOrCreatePassphrase { invalidated = true }

        assertEquals(32, first.size)
        assertArrayEquals(first, second)
        assertFalse(invalidated)
        assertEquals(0, cipher.deleteKeyCalled)
    }

    @Test
    fun `AEADBadTagException deletes key, notifies caller, and rotates passphrase`() {
        val store = InMemoryKeyValueStore()
        val cipher = FakeKeystoreCipher()
        val manager = DatabaseKeyManager(store, cipher, logger = { _, _ -> })

        val original = manager.getOrCreatePassphrase()

        cipher.nextDecryptError = AEADBadTagException("MAC mismatch")
        var invalidatedCount = 0
        val rotated = manager.getOrCreatePassphrase { invalidatedCount++ }
        val reused = manager.getOrCreatePassphrase { invalidatedCount++ }

        assertEquals(32, rotated.size)
        assertFalse(original.contentEquals(rotated))
        assertArrayEquals(rotated, reused)
        assertEquals(1, invalidatedCount)
        assertEquals(1, cipher.deleteKeyCalled)
    }

    @Test
    fun `KeyStoreException and malformed payload trigger safe reset`() {
        val store = InMemoryKeyValueStore()
        val cipher = FakeKeystoreCipher()
        val manager = DatabaseKeyManager(store, cipher, logger = { _, _ -> })

        manager.getOrCreatePassphrase()

        cipher.nextDecryptError = KeyStoreException("Keystore error -30")
        var invalidated = false
        val afterKeystoreError = manager.getOrCreatePassphrase { invalidated = true }
        assertTrue(invalidated)
        assertEquals(32, afterKeystoreError.size)

        store.putString("wrapped_db_passphrase", "corrupted_payload")
        var malformedInvalidated = false
        val afterMalformed = manager.getOrCreatePassphrase { malformedInvalidated = true }
        assertTrue(malformedInvalidated)
        assertEquals(32, afterMalformed.size)
        assertEquals(2, cipher.deleteKeyCalled)
    }
}
