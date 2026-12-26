package org.windsandroidapp.project.data.encryption

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import org.windsandroidapp.project.auth.PinHasher
import org.windsandroidapp.project.backup.BackupCodec
import java.security.SecureRandom

class CryptoAndBackupTest {

    @Test
    fun aesGcmRoundTripAndAadVerification() {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val crypto = CryptoManager(key)
        val aad = "header-context".toByteArray(Charsets.UTF_8)

        val (iv, ciphertext) = crypto.encrypt("super-secret-密码", aad)
        assertEquals("super-secret-密码", crypto.decrypt(ciphertext, iv, aad))

        // Tampered AAD must fail authentication
        try {
            crypto.decrypt(ciphertext, iv, "wrong-header".toByteArray(Charsets.UTF_8))
            fail("Expected AEADBadTagException when AAD mismatches")
        } catch (_: Exception) {
            // expected
        }
    }

    @Test
    fun hkdfDerivesDistinctKeysPerPurpose() {
        val root = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val dbKey = CryptoManager.hkdfSha256(root, "db-key".toByteArray())
        val fieldKey = CryptoManager.hkdfSha256(root, "field-key".toByteArray())

        assertEquals(32, dbKey.size)
        assertEquals(32, fieldKey.size)
        assertFalse(dbKey.contentEquals(fieldKey))
        assertArrayEquals(dbKey, CryptoManager.hkdfSha256(root, "db-key".toByteArray()))
    }

    @Test
    fun pbkdf2PinHasherIsDeterministicSaltedAndMatchesStandardJca() {
        val salt1 = PinHasher.generateSalt()
        val salt2 = PinHasher.generateSalt()
        val h1 = PinHasher.hashPbkdf2("123456", salt1, iterations = 1_000)
        val h2 = PinHasher.hashPbkdf2("123456", salt1, iterations = 1_000)
        val h3 = PinHasher.hashPbkdf2("654321", salt1, iterations = 1_000)
        val h4 = PinHasher.hashPbkdf2("123456", salt2, iterations = 1_000)

        assertArrayEquals(h1, h2)
        assertFalse(h1.contentEquals(h3))
        assertFalse(h1.contentEquals(h4))

        // Verify bit-for-bit parity with standard JCA SecretKeyFactory PBKDF2WithHmacSHA256
        val spec = javax.crypto.spec.PBEKeySpec("123456".toCharArray(), salt1, 1_000, 256)
        val jcaExpected = javax.crypto.SecretKeyFactory
            .getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec)
            .encoded
        assertArrayEquals(jcaExpected, h1)
    }

    @Test
    fun envelopeBackupAllowsRestoringMultipleHistoricalBackupsAndDetectsTampering() {
        // Simulate a persistent device Keystore master key
        val simulatedMasterKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val masterCrypto = CryptoManager(simulatedMasterKey)

        val backup1Payload = """{"format":2,"passwords":[{"title":"Monday"}]}""".toByteArray()
        val backup2Payload = """{"format":2,"passwords":[{"title":"Tuesday"}]}""".toByteArray()

        val file1 = BackupCodec.encode(backup1Payload) { dek -> masterCrypto.encryptBytes(dek) }
        val file2 = BackupCodec.encode(backup2Payload) { dek -> masterCrypto.encryptBytes(dek) }

        // Both historical backups must remain independently decryptable!
        val restored1 = BackupCodec.decode(file1) { iv, wrapped -> masterCrypto.decryptBytes(wrapped, iv) }
        val restored2 = BackupCodec.decode(file2) { iv, wrapped -> masterCrypto.decryptBytes(wrapped, iv) }
        assertArrayEquals(backup1Payload, restored1)
        assertArrayEquals(backup2Payload, restored2)

        // Flip a byte in ciphertext -> HMAC/GCM must reject it
        val tampered = file1.copyOf()
        tampered[tampered.size - 40] = (tampered[tampered.size - 40].toInt() xor 0xFF).toByte()
        try {
            BackupCodec.decode(tampered) { iv, wrapped -> masterCrypto.decryptBytes(wrapped, iv) }
            fail("Expected tampered backup to be rejected")
        } catch (_: SecurityException) {
            // expected
        }
    }
}
