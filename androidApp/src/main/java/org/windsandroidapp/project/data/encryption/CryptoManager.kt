package org.windsandroidapp.project.data.encryption

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Manages field-level AES-256-GCM encryption and HKDF-SHA256 subkey derivation.
 *
 * Used alongside SQLCipher (full-database encryption) for defense-in-depth
 * protection of sensitive fields such as passwords, notes, and configs.
 */
class CryptoManager(private val keyBytes: ByteArray) {

    companion object {
        private const val KEY_ALGORITHM = "AES"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH = 128
        private const val KEY_SIZE = 256
        private const val HMAC_ALGORITHM = "HmacSHA256"

        /**
         * RFC 5869 HKDF-SHA256 key derivation for strict key separation
         * (e.g., separate SQLCipher DB key, field encryption key, and HMAC key).
         */
        fun hkdfSha256(
            ikm: ByteArray,
            info: ByteArray,
            salt: ByteArray = ByteArray(32),
            length: Int = 32
        ): ByteArray {
            require(length in 1..(255 * 32)) { "Invalid HKDF output length: $length" }

            // Extract: PRK = HMAC-SHA256(salt, IKM)
            val extractMac = Mac.getInstance(HMAC_ALGORITHM)
            extractMac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, HMAC_ALGORITHM))
            val prk = extractMac.doFinal(ikm)

            // Expand
            val result = ByteArray(length)
            var t = ByteArray(0)
            var offset = 0
            var counter = 1
            while (offset < length) {
                val expandMac = Mac.getInstance(HMAC_ALGORITHM)
                expandMac.init(SecretKeySpec(prk, HMAC_ALGORITHM))
                expandMac.update(t)
                expandMac.update(info)
                expandMac.update(counter.toByte())
                t = expandMac.doFinal()
                val toCopy = minOf(t.size, length - offset)
                System.arraycopy(t, 0, result, offset, toCopy)
                offset += toCopy
                counter++
            }
            return result
        }
    }

    init {
        require(keyBytes.size == 32) { "AES-256 key must be 32 bytes" }
    }

    private val secretKey: SecretKey by lazy {
        SecretKeySpec(keyBytes, KEY_ALGORITHM)
    }

    /**
     * Encrypt UTF-8 plaintext with AES-256-GCM.
     * @return Pair of (iv, ciphertextWithTag)
     */
    fun encrypt(plaintext: String, aad: ByteArray? = null): Pair<ByteArray, ByteArray> {
        return encryptBytes(plaintext.toByteArray(Charsets.UTF_8), aad)
    }

    /**
     * Encrypt raw bytes with AES-256-GCM.
     * @return Pair of (iv, ciphertextWithTag)
     */
    fun encryptBytes(plaintext: ByteArray, aad: ByteArray? = null): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        val ciphertext = cipher.doFinal(plaintext)
        return Pair(cipher.iv, ciphertext)
    }

    /**
     * Decrypt AES-256-GCM ciphertext back to UTF-8 string.
     */
    fun decrypt(ciphertext: ByteArray, iv: ByteArray, aad: ByteArray? = null): String {
        return String(decryptBytes(ciphertext, iv, aad), Charsets.UTF_8)
    }

    /**
     * Decrypt AES-256-GCM ciphertext back to raw bytes.
     */
    fun decryptBytes(ciphertext: ByteArray, iv: ByteArray, aad: ByteArray? = null): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        return cipher.doFinal(ciphertext)
    }

    /**
     * Generate a random 256-bit AES key.
     */
    fun generateKey(): ByteArray {
        val keyGen = KeyGenerator.getInstance(KEY_ALGORITHM)
        keyGen.init(KEY_SIZE, SecureRandom())
        return keyGen.generateKey().encoded
    }
}
