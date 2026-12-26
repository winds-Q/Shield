package org.windsandroidapp.project.data.encryption

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages the hardware-backed Android Keystore master key and HKDF-derived subkeys.
 *
 * - Master key is AES-256-GCM, non-exportable inside AndroidKeyStore.
 * - A random 32-byte root secret is encrypted by the master key and stored in private prefs.
 * - Distinct subkeys are derived via HKDF-SHA256 for SQLCipher DB encryption and field encryption.
 */
class KeyStoreManager(context: Context) {

    private val appContext = context.applicationContext

    companion object {
        private const val KEYSTORE_ALIAS = "shield_master_key"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALGORITHM = KeyProperties.KEY_ALGORITHM_AES
        private const val BLOCK_MODE = KeyProperties.BLOCK_MODE_GCM
        private const val PADDING = KeyProperties.ENCRYPTION_PADDING_NONE
        private const val TRANSFORMATION = "$KEY_ALGORITHM/$BLOCK_MODE/$PADDING"
        private const val GCM_TAG_LENGTH = 128

        private const val ROOT_SECRET_PREFS = "shield_database_key"
        private const val ROOT_SECRET_IV = "iv"
        private const val ROOT_SECRET_CIPHERTEXT = "ciphertext"

        private val INFO_DB_KEY = "shield-sqlcipher-db-key-v1".toByteArray(Charsets.UTF_8)
        private val INFO_FIELD_KEY = "shield-field-aes-key-v1".toByteArray(Charsets.UTF_8)
        private val INFO_VAULT_KEY = "shield-file-vault-aes-v1".toByteArray(Charsets.UTF_8)
    }

    /**
     * Check if biometric authentication is available and enrolled on this device.
     */
    fun canAuthenticate(): Boolean {
        val biometricManager = BiometricManager.from(appContext)
        return biometricManager.canAuthenticate(BIOMETRIC_STRONG or BIOMETRIC_WEAK) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    /**
     * Check if the device has biometric hardware (even if not yet enrolled).
     */
    fun hasBiometricHardware(): Boolean {
        val status = BiometricManager.from(appContext)
            .canAuthenticate(BIOMETRIC_STRONG or BIOMETRIC_WEAK)
        return status == BiometricManager.BIOMETRIC_SUCCESS ||
            status == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
    }

    /**
     * Check if the master key exists in Android Keystore.
     */
    fun hasMasterKey(): Boolean {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER)
        keyStore.load(null)
        return keyStore.containsAlias(KEYSTORE_ALIAS)
    }

    /**
     * Generate the master AES-256 key in Android Keystore.
     */
    fun generateMasterKey() {
        val keyGenerator = KeyGenerator.getInstance(KEY_ALGORITHM, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(BLOCK_MODE)
            .setEncryptionPaddings(PADDING)
            .setKeySize(256)
            .build()

        keyGenerator.init(spec)
        keyGenerator.generateKey()
    }

    /**
     * Show a BiometricPrompt bound to the given FragmentActivity.
     * Uses BIOMETRIC_STRONG | BIOMETRIC_WEAK with an explicit PIN fallback button,
     * compatible across Android 7.0 (API 24) through Android 16 (API 36).
     */
    fun createAuthPrompt(
        activity: FragmentActivity,
        title: String,
        subtitle: String = "",
        negativeButtonText: String = "使用 PIN 码",
        onSuccess: () -> Unit,
        onError: (errorCode: Int, errorMessage: String) -> Unit,
        onFailed: () -> Unit = {}
    ): BiometricPrompt {
        val executor = ContextCompat.getMainExecutor(activity)

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(BIOMETRIC_STRONG or BIOMETRIC_WEAK)
            .setNegativeButtonText(negativeButtonText)
            .build()

        return BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onError(errorCode, errString.toString())
                }

                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationFailed() {
                    onFailed()
                }
            }
        ).also { prompt ->
            prompt.authenticate(promptInfo)
        }
    }

    /**
     * Encrypt bytes using the Android Keystore master key (AES-256-GCM).
     */
    fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getMasterKey())
        val encrypted = cipher.doFinal(plaintext)
        return Pair(cipher.iv, encrypted)
    }

    /**
     * Decrypt bytes using the Android Keystore master key (AES-256-GCM).
     */
    fun decrypt(iv: ByteArray, encryptedData: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
        cipher.init(Cipher.DECRYPT_MODE, getMasterKey(), spec)
        return cipher.doFinal(encryptedData)
    }

    /**
     * Returns the HKDF-derived 32-byte key dedicated to SQLCipher full-database encryption.
     */
    fun getOrCreateDatabasePassphrase(): ByteArray {
        return CryptoManager.hkdfSha256(getOrCreateRootSecret(), INFO_DB_KEY)
    }

    /**
     * Returns the HKDF-derived 32-byte key dedicated to field-level AES-256-GCM encryption.
     */
    fun getOrCreateFieldEncryptionKey(): ByteArray {
        return CryptoManager.hkdfSha256(getOrCreateRootSecret(), INFO_FIELD_KEY)
    }

    /**
     * Returns the HKDF-derived 32-byte key dedicated to the Encrypted File Vault.
     */
    fun getOrCreateVaultEncryptionKey(): ByteArray {
        return CryptoManager.hkdfSha256(getOrCreateRootSecret(), INFO_VAULT_KEY)
    }

    @Synchronized
    private fun getOrCreateRootSecret(): ByteArray {
        check(hasMasterKey()) { "Master key has not been initialized" }
        val prefs = appContext.getSharedPreferences(ROOT_SECRET_PREFS, Context.MODE_PRIVATE)
        val ivText = prefs.getString(ROOT_SECRET_IV, null)
        val ciphertextText = prefs.getString(ROOT_SECRET_CIPHERTEXT, null)
        if (ivText != null && ciphertextText != null) {
            return decrypt(
                Base64.decode(ivText, Base64.NO_WRAP),
                Base64.decode(ciphertextText, Base64.NO_WRAP)
            )
        }

        val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val (iv, ciphertext) = encrypt(secret)
        prefs.edit()
            .putString(ROOT_SECRET_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            .putString(ROOT_SECRET_CIPHERTEXT, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .apply()
        return secret
    }

    private fun getMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER)
        keyStore.load(null)
        return (keyStore.getEntry(KEYSTORE_ALIAS, null) as KeyStore.SecretKeyEntry).secretKey
    }
}
