package org.windsandroidapp.project.data.encryption

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.windsandroidapp.project.data.repository.VaultCategory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException

class VaultCryptoTest {

    private fun randomKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    @Test
    fun `encrypt and decrypt empty stream round trip`() {
        val key = randomKey()
        val encrypted = ByteArrayOutputStream()
        val plainLen = VaultStreamCrypto.encryptStream(key, ByteArrayInputStream(ByteArray(0)), encrypted)
        assertEquals(0L, plainLen)
        assertTrue(encrypted.size() > 21) // header + empty final chunk with 16-byte GCM tag

        val decrypted = VaultStreamCrypto.decryptToBytes(key, ByteArrayInputStream(encrypted.toByteArray()))
        assertEquals(0, decrypted.size)
    }

    @Test
    fun `encrypt and decrypt small payload round trip`() {
        val key = randomKey()
        val plain = "Shield 加密文件保险箱测试内容 - AES-256-GCM".toByteArray(Charsets.UTF_8)
        val encrypted = ByteArrayOutputStream()
        val written = VaultStreamCrypto.encryptStream(key, ByteArrayInputStream(plain), encrypted)
        assertEquals(plain.size.toLong(), written)

        val decrypted = VaultStreamCrypto.decryptToBytes(key, ByteArrayInputStream(encrypted.toByteArray()))
        assertArrayEquals(plain, decrypted)
    }

    @Test
    fun `encrypt and decrypt multi-chunk payload across boundaries`() {
        val key = randomKey()
        // 3.5 chunks with 4KB chunk size (14,336 bytes)
        val plain = ByteArray(4096 * 3 + 2048).also { SecureRandom().nextBytes(it) }
        val encrypted = ByteArrayOutputStream()
        val written = VaultStreamCrypto.encryptStream(
            keyBytes = key,
            input = ByteArrayInputStream(plain),
            output = encrypted,
            chunkSize = 4096
        )
        assertEquals(plain.size.toLong(), written)

        val decrypted = ByteArrayOutputStream()
        val outLen = VaultStreamCrypto.decryptStream(key, ByteArrayInputStream(encrypted.toByteArray()), decrypted)
        assertEquals(plain.size.toLong(), outLen)
        assertArrayEquals(plain, decrypted.toByteArray())
    }

    @Test
    fun `decrypt with wrong key fails authentication`() {
        val key1 = randomKey()
        val key2 = randomKey()
        val plain = "top secret contract".toByteArray()
        val encrypted = ByteArrayOutputStream()
        VaultStreamCrypto.encryptStream(key1, ByteArrayInputStream(plain), encrypted)

        try {
            VaultStreamCrypto.decryptToBytes(key2, ByteArrayInputStream(encrypted.toByteArray()))
            fail("Expected AEADBadTagException with wrong key")
        } catch (_: AEADBadTagException) {
            // expected
        }
    }

    @Test
    fun `bit flip tampering in ciphertext is rejected`() {
        val key = randomKey()
        val plain = ByteArray(10_000) { (it % 251).toByte() }
        val encrypted = ByteArrayOutputStream()
        VaultStreamCrypto.encryptStream(key, ByteArrayInputStream(plain), encrypted, chunkSize = 4096)

        val tampered = encrypted.toByteArray()
        tampered[tampered.size - 20] = (tampered[tampered.size - 20].toInt() xor 0x01).toByte()

        try {
            VaultStreamCrypto.decryptToBytes(key, ByteArrayInputStream(tampered))
            fail("Expected AEADBadTagException for tampered ciphertext")
        } catch (_: AEADBadTagException) {
            // expected
        }
    }

    @Test
    fun `truncated multi-chunk file is rejected`() {
        val key = randomKey()
        val plain = ByteArray(10_000) { (it % 199).toByte() }
        val encrypted = ByteArrayOutputStream()
        VaultStreamCrypto.encryptStream(key, ByteArrayInputStream(plain), encrypted, chunkSize = 4096)

        val bytes = encrypted.toByteArray()
        // Keep header (21 bytes) + first chunk only: [4 len][1 isFinal][4096+16 bytes] = 4117 bytes
        val truncated = bytes.copyOf(21 + 4 + 1 + 4096 + 16)

        try {
            VaultStreamCrypto.decryptToBytes(key, ByteArrayInputStream(truncated))
            fail("Expected SecurityException for truncated file")
        } catch (e: SecurityException) {
            assertTrue(e.message.orEmpty().contains("截断") || e.message.orEmpty().contains("不完整"))
        }
    }

    @Test
    fun `category detection maps common extensions and mime types`() {
        assertEquals(VaultCategory.IMAGE, VaultCategory.detect("id_card.jpg", "image/jpeg"))
        assertEquals(VaultCategory.VIDEO, VaultCategory.detect("clip.mp4", "video/mp4"))
        assertEquals(VaultCategory.VIDEO, VaultCategory.detect("movie.mkv", "application/octet-stream"))
        assertEquals(VaultCategory.PDF, VaultCategory.detect("contract.pdf", "application/pdf"))
        assertEquals(VaultCategory.DOCUMENT, VaultCategory.detect("report.docx", "application/octet-stream"))
        assertEquals(VaultCategory.TEXT, VaultCategory.detect("backup_codes.txt", "text/plain"))
        assertEquals(VaultCategory.OTHER, VaultCategory.detect("archive.zip", "application/zip"))
    }
}
