package org.windsandroidapp.project.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LockScreen(
    authManager: AuthManager,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val scope = rememberCoroutineScope()

    var showPinDialog by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isVerifying by remember { mutableStateOf(false) }
    var lockoutRemainingMs by remember {
        mutableLongStateOf(authManager.getPinManager().getRemainingLockoutMs())
    }

    // Live countdown when locked out so the PIN button automatically re-enables
    LaunchedEffect(lockoutRemainingMs > 0L) {
        while (lockoutRemainingMs > 0L) {
            delay(500L)
            lockoutRemainingMs = authManager.getPinManager().getRemainingLockoutMs()
        }
    }

    // Auto-trigger biometric on first composition
    var biometricTriggered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!biometricTriggered && authManager.canUseBiometric() && activity != null) {
            biometricTriggered = true
            authManager.authenticateWithBiometric(
                activity = activity,
                onSuccess = onUnlocked,
                onError = { errorMessage = it },
                onPinFallback = { showPinDialog = true }
            )
        } else if (!authManager.canUseBiometric()) {
            showPinDialog = true
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "\uD83D\uDD12",
                    style = MaterialTheme.typography.displayLarge
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Shield",
                    style = MaterialTheme.typography.headlineLarge
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "验证身份以解锁应用",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(24.dp))

                if (authManager.canUseBiometric() && activity != null) {
                    Button(
                        onClick = {
                            errorMessage = null
                            authManager.authenticateWithBiometric(
                                activity = activity,
                                onSuccess = onUnlocked,
                                onError = { errorMessage = it },
                                onPinFallback = { showPinDialog = true }
                            )
                        }
                    ) {
                        Text("使用指纹/面部识别")
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                TextButton(onClick = {
                    errorMessage = null
                    lockoutRemainingMs = authManager.getPinManager().getRemainingLockoutMs()
                    showPinDialog = true
                }) {
                    Text("使用 PIN 码解锁")
                }

                errorMessage?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    if (showPinDialog) {
        PinVerificationDialog(
            title = "输入 PIN 码",
            error = errorMessage,
            lockoutRemainingMs = lockoutRemainingMs,
            isVerifying = isVerifying,
            canDismiss = authManager.canUseBiometric(),
            onConfirm = { enteredPin ->
                if (isVerifying || enteredPin.length != 6) return@PinVerificationDialog
                isVerifying = true
                errorMessage = null
                scope.launch {
                    val result = withContext(Dispatchers.Default) {
                        authManager.authenticateWithPin(enteredPin)
                    }
                    isVerifying = false
                    when (result) {
                        is PinVerificationResult.Success -> {
                            errorMessage = null
                            lockoutRemainingMs = 0L
                            showPinDialog = false
                            onUnlocked()
                        }
                        is PinVerificationResult.WrongPin -> {
                            errorMessage = "PIN 错误，还剩 ${result.attemptsRemaining} 次机会"
                        }
                        is PinVerificationResult.LockedOut -> {
                            lockoutRemainingMs = result.remainingMs
                            errorMessage = null
                        }
                        is PinVerificationResult.InvalidInput -> {
                            errorMessage = "请输入完整的 6 位数字 PIN"
                        }
                        is PinVerificationResult.NotSet -> {
                            errorMessage = "PIN 未设置"
                        }
                    }
                }
            },
            onDismiss = {
                if (!isVerifying && authManager.canUseBiometric()) {
                    showPinDialog = false
                }
            }
        )
    }
}

/**
 * Reusable PIN input dialog with live lockout countdown and async verifying state,
 * preventing main-thread PBKDF2 freezes and duplicate-click empty PIN submissions.
 */
@Composable
fun PinVerificationDialog(
    title: String = "输入 PIN 码",
    error: String?,
    lockoutRemainingMs: Long,
    isVerifying: Boolean = false,
    canDismiss: Boolean = true,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var localPin by remember { mutableStateOf("") }
    val isLockedOut = lockoutRemainingMs > 0L
    val seconds = ((lockoutRemainingMs + 999L) / 1000L).coerceAtLeast(1L)

    fun submitIfValid() {
        if (isLockedOut || isVerifying || localPin.length != 6) return
        val attempt = localPin
        localPin = ""
        onConfirm(attempt)
    }

    Dialog(
        onDismissRequest = { if (canDismiss && !isVerifying) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = canDismiss && !isVerifying,
            dismissOnClickOutside = canDismiss && !isVerifying
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Spacer(modifier = Modifier.height(16.dp))

                if (isLockedOut) {
                    Text(
                        text = "连续错误过多，已锁定，请等待 $seconds 秒",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                OutlinedTextField(
                    value = localPin,
                    onValueChange = { newValue ->
                        if (!isVerifying && newValue.length <= 6 && newValue.all { it.isDigit() }) {
                            localPin = newValue
                        }
                    },
                    label = { Text("6 位数字 PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitIfValid() }),
                    singleLine = true,
                    enabled = !isLockedOut && !isVerifying,
                    isError = error != null,
                    modifier = Modifier.fillMaxWidth()
                )

                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = { submitIfValid() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isLockedOut && !isVerifying && localPin.length == 6
                ) {
                    if (isVerifying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text("确认")
                    }
                }

                if (canDismiss) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isVerifying,
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        Text("取消")
                    }
                }
            }
        }
    }
}
