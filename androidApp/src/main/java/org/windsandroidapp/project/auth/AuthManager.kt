package org.windsandroidapp.project.auth

import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.windsandroidapp.project.data.encryption.KeyStoreManager

/**
 * Unified process-scoped authentication manager coordinating biometric + PIN auth
 * using StateFlow (consistent with MVVM architecture).
 */
class AuthManager(
    private val keyStoreManager: KeyStoreManager,
    private val pinManager: PinManager,
    private val onLockedCallback: () -> Unit = {}
) {
    private val _authState = MutableStateFlow<AuthState>(
        if (!keyStoreManager.hasMasterKey() || !pinManager.hasPin()) AuthState.Setup
        else AuthState.Locked
    )
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    fun isFirstLaunch(): Boolean = !keyStoreManager.hasMasterKey() || !pinManager.hasPin()

    fun canUseBiometric(): Boolean = keyStoreManager.canAuthenticate()

    fun hasBiometricHardware(): Boolean = keyStoreManager.hasBiometricHardware()

    fun hasPin(): Boolean = pinManager.hasPin()

    fun initializeFirstLaunch(pin: String) {
        if (!keyStoreManager.hasMasterKey()) {
            keyStoreManager.generateMasterKey()
        }
        pinManager.setPin(pin)
        _authState.value = AuthState.Unlocked
    }

    /**
     * Trigger BiometricPrompt for initial unlock.
     * Distinguishes user-cancellation / negative button by errorCode (locale-independent).
     */
    fun authenticateWithBiometric(
        activity: FragmentActivity,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
        onPinFallback: () -> Unit = {}
    ) {
        if (!keyStoreManager.canAuthenticate()) {
            onPinFallback()
            return
        }

        keyStoreManager.createAuthPrompt(
            activity = activity,
            title = "解锁 Shield",
            subtitle = "请使用生物识别验证身份",
            negativeButtonText = "使用 PIN 码",
            onSuccess = {
                _authState.value = AuthState.Unlocked
                onSuccess()
            },
            onError = { errorCode, errorMsg ->
                when (errorCode) {
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_CANCELED -> onPinFallback()
                    else -> onError(errorMsg)
                }
            },
            onFailed = { }
        )
    }

    /**
     * Trigger BiometricPrompt for sensitive in-app actions (e.g., backup export/import,
     * viewing password details) without mutating top-level lock state on cancel.
     */
    fun reauthenticateBiometric(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onPinFallback: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (!keyStoreManager.canAuthenticate()) {
            onPinFallback()
            return
        }
        keyStoreManager.createAuthPrompt(
            activity = activity,
            title = title,
            subtitle = subtitle,
            negativeButtonText = "使用 PIN 码",
            onSuccess = onSuccess,
            onError = { errorCode, errorMsg ->
                when (errorCode) {
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_CANCELED -> onPinFallback()
                    else -> onError(errorMsg)
                }
            }
        )
    }

    fun authenticateWithPin(pin: String): PinVerificationResult {
        val result = pinManager.verifyPin(pin)
        if (result is PinVerificationResult.Success) {
            _authState.value = AuthState.Unlocked
        }
        return result
    }

    fun verifyPinOnly(pin: String): PinVerificationResult = pinManager.verifyPin(pin)

    fun changePin(currentPin: String, newPin: String): PinVerificationResult {
        val check = pinManager.verifyPin(currentPin)
        if (check is PinVerificationResult.Success) {
            pinManager.setPin(newPin)
        }
        return check
    }

    fun goToSetup() {
        _authState.value = AuthState.Setup
    }

    /**
     * Lock the app only if setup has been completed (never lock during first-launch setup).
     */
    fun lock() {
        if (_authState.value is AuthState.Unlocked) {
            _authState.value = AuthState.Locked
            runCatching { onLockedCallback() }
        }
    }

    fun isLocked(): Boolean = _authState.value is AuthState.Locked

    fun getPinManager(): PinManager = pinManager
}

sealed class AuthState {
    data object Locked : AuthState()
    data object Unlocked : AuthState()
    data object Setup : AuthState()
}
