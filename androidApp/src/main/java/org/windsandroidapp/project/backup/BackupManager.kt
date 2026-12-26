package org.windsandroidapp.project.backup

import android.content.Context
import org.windsandroidapp.project.data.encryption.CryptoManager
import org.windsandroidapp.project.data.encryption.KeyStoreManager
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure JVM envelope-encryption codec for `.shield` backup files.
 *
 * Format v2 (self-contained per-file wrapped DEK, so new exports never invalidate old backups):
 *   [Magic "SHLD" (4)]
 *   [Version = 2 (1)]
 *   [WrappedKeyIvLen (1)][WrappedKeyIv]
 *   [WrappedKeyLen (2, big-endian)][WrappedKey]
 *   [DataIvLen (1)][DataIv]
 *   [Ciphertext + GCM Tag]
 *   [HMAC-SHA256 (32) over Header || Ciphertext using HKDF-derived MAC key]
 *
 * The full Header is also bound as AES-GCM AAD.
 */
object BackupCodec {
    const val MAGIC = "SHLD"
    const val VERSION_V2 = 2
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH = 128
    private const val HMAC_LENGTH = 32
    private val INFO_BACKUP_ENC = "shield-backup-enc-v2".toByteArray(Charsets.UTF_8)
    private val INFO_BACKUP_MAC = "shield-backup-mac-v2".toByteArray(Charsets.UTF_8)

    fun encode(
        plaintext: ByteArray,
        wrapKey: (dek: ByteArray) -> Pair<ByteArray, ByteArray>
    ): ByteArray {
        val dek = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val encKeyBytes = CryptoManager.hkdfSha256(dek, INFO_BACKUP_ENC)
        val macKeyBytes = CryptoManager.hkdfSha256(dek, INFO_BACKUP_MAC)

        val (wrappedIv, wrappedKey) = wrapKey(dek)
        require(wrappedIv.size in 1..255) { "Invalid wrapped key IV length" }
        require(wrappedKey.size in 1..65535) { "Invalid wrapped key length" }

        val dataIv = ByteArray(12).also { SecureRandom().nextBytes(it) }

        val headerOut = ByteArrayOutputStream()
        headerOut.write(MAGIC.toByteArray(Charsets.UTF_8))
        headerOut.write(VERSION_V2)
        headerOut.write(wrappedIv.size)
        headerOut.write(wrappedIv)
        headerOut.write((wrappedKey.size shr 8) and 0xFF)
        headerOut.write(wrappedKey.size and 0xFF)
        headerOut.write(wrappedKey)
        headerOut.write(dataIv.size)
        headerOut.write(dataIv)
        val header = headerOut.toByteArray()

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKeyBytes, "AES"), GCMParameterSpec(GCM_TAG_LENGTH, dataIv))
        cipher.updateAAD(header)
        val ciphertext = cipher.doFinal(plaintext)

        val hmac = computeHmac(macKeyBytes, header, ciphertext)

        val out = ByteArrayOutputStream(header.size + ciphertext.size + hmac.size)
        out.write(header)
        out.write(ciphertext)
        out.write(hmac)
        return out.toByteArray()
    }

    fun decode(
        fileBytes: ByteArray,
        unwrapKey: (wrappedIv: ByteArray, wrappedKey: ByteArray) -> ByteArray
    ): ByteArray {
        if (fileBytes.size < 4 + 1 + 1 + 12 + 2 + 16 + 1 + 12 + 16 + HMAC_LENGTH) {
            throw IllegalArgumentException("无效或截断的备份文件")
        }

        val buffer = ByteBuffer.wrap(fileBytes)
        val magicBytes = ByteArray(4).also { buffer.get(it) }
        if (String(magicBytes, Charsets.UTF_8) != MAGIC) {
            throw IllegalArgumentException("无效的备份文件标识")
        }

        val version = buffer.get().toInt() and 0xFF
        if (version != VERSION_V2) {
            throw IllegalArgumentException("不支持的备份文件版本: v$version")
        }

        val wrappedIvLen = buffer.get().toInt() and 0xFF
        if (wrappedIvLen !in 12..16 || buffer.remaining() < wrappedIvLen + 2) {
            throw IllegalArgumentException("备份文件头损坏")
        }
        val wrappedIv = ByteArray(wrappedIvLen).also { buffer.get(it) }

        val wrappedKeyLen = buffer.short.toInt() and 0xFFFF
        if (wrappedKeyLen < 16 || buffer.remaining() < wrappedKeyLen + 1) {
            throw IllegalArgumentException("备份密钥头损坏")
        }
        val wrappedKey = ByteArray(wrappedKeyLen).also { buffer.get(it) }

        val dataIvLen = buffer.get().toInt() and 0xFF
        if (dataIvLen !in 12..16 || buffer.remaining() < dataIvLen + 16 + HMAC_LENGTH) {
            throw IllegalArgumentException("备份数据头损坏")
        }
        val dataIv = ByteArray(dataIvLen).also { buffer.get(it) }

        val headerEnd = buffer.position()
        val header = fileBytes.copyOfRange(0, headerEnd)
        val ciphertextEnd = fileBytes.size - HMAC_LENGTH
        val ciphertext = fileBytes.copyOfRange(headerEnd, ciphertextEnd)
        val storedHmac = fileBytes.copyOfRange(ciphertextEnd, fileBytes.size)

        val dek = unwrapKey(wrappedIv, wrappedKey)
        val encKeyBytes = CryptoManager.hkdfSha256(dek, INFO_BACKUP_ENC)
        val macKeyBytes = CryptoManager.hkdfSha256(dek, INFO_BACKUP_MAC)

        val computedHmac = computeHmac(macKeyBytes, header, ciphertext)
        if (!MessageDigest.isEqual(storedHmac, computedHmac)) {
            throw SecurityException("备份文件完整性校验失败（文件已损坏或被篡改）")
        }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(encKeyBytes, "AES"), GCMParameterSpec(GCM_TAG_LENGTH, dataIv))
        cipher.updateAAD(header)
        return cipher.doFinal(ciphertext)
    }

    private fun computeHmac(macKey: ByteArray, header: ByteArray, ciphertext: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(macKey, "HmacSHA256"))
        mac.update(header)
        mac.update(ciphertext)
        return mac.doFinal()
    }
}

/**
 * Manages encrypted backup and restore of app data using Keystore-wrapped Envelope Encryption.
 */
class BackupManager(
    private val context: Context,
    private val keyStoreManager: KeyStoreManager = KeyStoreManager(context)
) {

    companion object {
        private const val FILE_EXTENSION = ".shield"
        private const val MAX_BACKUP_BYTES = 50 * 1024 * 1024 // 50 MB safety cap
    }

    data class BackupResult(
        val success: Boolean,
        val message: String,
        val fileSize: Long = 0,
        val data: ByteArray? = null
    )

    suspend fun exportBackup(
        dataBytes: ByteArray,
        outputStream: OutputStream
    ): BackupResult {
        return try {
            val encoded = BackupCodec.encode(dataBytes) { dek ->
                keyStoreManager.encrypt(dek)
            }
            outputStream.write(encoded)
            outputStream.flush()
            BackupResult(
                success = true,
                message = "备份导出成功（${encoded.size} 字节）",
                fileSize = encoded.size.toLong()
            )
        } catch (e: Exception) {
            BackupResult(success = false, message = "备份失败: ${e.message}")
        }
    }

    suspend fun importBackup(inputStream: InputStream): BackupResult {
        return try {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val read = inputStream.read(buf)
                if (read <= 0) break
                total += read
                if (total > MAX_BACKUP_BYTES) {
                    return BackupResult(false, "备份文件过大（超过 50MB 限制）")
                }
                out.write(buf, 0, read)
            }
            val decrypted = BackupCodec.decode(out.toByteArray()) { wrappedIv, wrappedKey ->
                keyStoreManager.decrypt(wrappedIv, wrappedKey)
            }
            BackupResult(
                success = true,
                message = "备份校验与解密成功",
                fileSize = decrypted.size.toLong(),
                data = decrypted
            )
        } catch (e: SecurityException) {
            BackupResult(false, e.message ?: "备份文件已损坏或被篡改")
        } catch (e: Exception) {
            BackupResult(false, "导入失败: ${e.message}")
        }
    }

    fun generateFileName(): String {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.getDefault())
        return "ShieldBackup_${dateFormat.format(Date())}$FILE_EXTENSION"
    }
}
