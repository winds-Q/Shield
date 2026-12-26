package org.windsandroidapp.project.data.encryption

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-JVM streaming chunked AES-256-GCM file codec for the Encrypted File Vault.
 *
 * File binary layout:
 *   [Magic "SHVF" (4)]
 *   [Version = 1 (1)]
 *   [ChunkSize (4, big-endian)]
 *   [BaseIV (12)]
 *   Repeated chunks until EOF:
 *     [CipherLen (4, big-endian)]
 *     [IsFinal (1): 0 or 1]
 *     [Ciphertext + 16-byte GCM Tag (CipherLen bytes)]
 *
 * Each chunk derives a unique 12-byte nonce (`BaseIV XOR chunkIndex`) and authenticates
 * `AAD = Magic || Version || ChunkIndex(8) || IsFinal(1)` so chunk reordering, truncation,
 * or single-bit tampering is deterministically rejected.
 */
object VaultStreamCrypto {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'H'.code.toByte(), 'V'.code.toByte(), 'F'.code.toByte())
    private const val VERSION: Byte = 1
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128
    const val DEFAULT_CHUNK_SIZE = 64 * 1024 // 64 KB

    /**
     * Encrypts [input] into [output] in streaming chunks without loading the whole file into RAM.
     * @return total plaintext bytes encrypted.
     */
    fun encryptStream(
        keyBytes: ByteArray,
        input: InputStream,
        output: OutputStream,
        chunkSize: Int = DEFAULT_CHUNK_SIZE
    ): Long {
        require(keyBytes.size == 32) { "Vault key must be 32 bytes (AES-256)" }
        require(chunkSize in 1024..(1024 * 1024)) { "Invalid chunk size: $chunkSize" }

        val key = SecretKeySpec(keyBytes, "AES")
        val baseIv = ByteArray(GCM_IV_LEN).also { SecureRandom().nextBytes(it) }
        val dataOut = DataOutputStream(output)

        dataOut.write(MAGIC)
        dataOut.writeByte(VERSION.toInt())
        dataOut.writeInt(chunkSize)
        dataOut.write(baseIv)

        val buf = ByteArray(chunkSize)
        var chunkIndex = 0L
        var totalPlainBytes = 0L

        var currentLen = readFullChunk(input, buf)
        if (currentLen == 0) {
            // Empty file: write a single final empty chunk so truncation is still authenticated
            writeChunk(dataOut, key, baseIv, 0L, isFinal = true, buf, 0)
            dataOut.flush()
            return 0L
        }

        val nextBuf = ByteArray(chunkSize)
        while (currentLen > 0) {
            totalPlainBytes += currentLen
            val nextLen = readFullChunk(input, nextBuf)
            val isFinal = nextLen == 0
            writeChunk(dataOut, key, baseIv, chunkIndex, isFinal, buf, currentLen)
            chunkIndex++
            if (isFinal) break
            System.arraycopy(nextBuf, 0, buf, 0, nextLen)
            currentLen = nextLen
        }

        dataOut.flush()
        return totalPlainBytes
    }

    /**
     * Decrypts a streaming vault file from [input] into [output], verifying every chunk's GCM tag
     * and ensuring the final authenticated chunk is reached (rejecting truncated files).
     */
    fun decryptStream(
        keyBytes: ByteArray,
        input: InputStream,
        output: OutputStream
    ): Long {
        require(keyBytes.size == 32) { "Vault key must be 32 bytes (AES-256)" }

        val key = SecretKeySpec(keyBytes, "AES")
        val dataIn = DataInputStream(input)

        val magic = ByteArray(4)
        dataIn.readFully(magic)
        if (!magic.contentEquals(MAGIC)) {
            throw SecurityException("无效的加密保险箱文件头")
        }
        val version = dataIn.readByte()
        if (version != VERSION) {
            throw SecurityException("不支持的保险箱文件版本: $version")
        }
        val chunkSize = dataIn.readInt()
        if (chunkSize !in 1024..(1024 * 1024)) {
            throw SecurityException("加密文件块大小异常")
        }
        val baseIv = ByteArray(GCM_IV_LEN)
        dataIn.readFully(baseIv)

        var chunkIndex = 0L
        var totalOut = 0L
        var sawFinal = false

        while (true) {
            val cipherLen = try {
                dataIn.readInt()
            } catch (_: EOFException) {
                break
            }
            if (cipherLen < 16 || cipherLen > chunkSize + 64) {
                throw SecurityException("加密数据块长度损坏")
            }
            val finalFlag = dataIn.readByte().toInt()
            val isFinal = when (finalFlag) {
                0 -> false
                1 -> true
                else -> throw SecurityException("加密数据块标志位损坏")
            }

            val cipherBytes = ByteArray(cipherLen)
            dataIn.readFully(cipherBytes)

            val nonce = deriveChunkNonce(baseIv, chunkIndex)
            val aad = buildChunkAad(chunkIndex, isFinal)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, nonce))
            cipher.updateAAD(aad)
            val plain = cipher.doFinal(cipherBytes)
            if (plain.isNotEmpty()) {
                output.write(plain)
                totalOut += plain.size
            }
            chunkIndex++
            if (isFinal) {
                sawFinal = true
                break
            }
        }

        if (!sawFinal) {
            throw SecurityException("加密文件不完整或被截断")
        }
        output.flush()
        return totalOut
    }

    fun decryptToBytes(keyBytes: ByteArray, input: InputStream, maxBytes: Int = 20 * 1024 * 1024): ByteArray {
        val bos = ByteArrayOutputStream()
        val limited = object : OutputStream() {
            var written = 0
            override fun write(b: Int) {
                if (++written > maxBytes) throw IllegalStateException("文件过大，请直接导出或外部分享")
                bos.write(b)
            }
            override fun write(b: ByteArray, off: Int, len: Int) {
                written += len
                if (written > maxBytes) throw IllegalStateException("文件过大，请直接导出或外部分享")
                bos.write(b, off, len)
            }
        }
        decryptStream(keyBytes, input, limited)
        return bos.toByteArray()
    }

    private fun writeChunk(
        dataOut: DataOutputStream,
        key: SecretKeySpec,
        baseIv: ByteArray,
        chunkIndex: Long,
        isFinal: Boolean,
        plainBuf: ByteArray,
        plainLen: Int
    ) {
        val nonce = deriveChunkNonce(baseIv, chunkIndex)
        val aad = buildChunkAad(chunkIndex, isFinal)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, nonce))
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plainBuf, 0, plainLen)
        dataOut.writeInt(encrypted.size)
        dataOut.writeByte(if (isFinal) 1 else 0)
        dataOut.write(encrypted)
    }

    private fun readFullChunk(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val read = input.read(buf, total, buf.size - total)
            if (read < 0) break
            total += read
        }
        return total
    }

    private fun deriveChunkNonce(baseIv: ByteArray, chunkIndex: Long): ByteArray {
        val nonce = baseIv.copyOf()
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            val idxByte = ((chunkIndex ushr shift) and 0xFF).toInt()
            nonce[4 + i] = (nonce[4 + i].toInt() xor idxByte).toByte()
        }
        return nonce
    }

    private fun buildChunkAad(chunkIndex: Long, isFinal: Boolean): ByteArray {
        val buf = ByteBuffer.allocate(4 + 1 + 8 + 1)
        buf.put(MAGIC)
        buf.put(VERSION)
        buf.putLong(chunkIndex)
        buf.put(if (isFinal) 1.toByte() else 0.toByte())
        return buf.array()
    }
}
