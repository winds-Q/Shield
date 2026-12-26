package org.windsandroidapp.project.auth

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun SetupScreen(authManager: AuthManager) {
    val context = LocalContext.current
    var pinInput by remember { mutableStateOf("") }
    var pinConfirm by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val canUseBiometric = remember { authManager.canUseBiometric() }
    val hasBiometricHardware = remember { authManager.hasBiometricHardware() }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "\uD83D\uDEE1\uFE0F",
                style = MaterialTheme.typography.displayLarge
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "欢迎使用 Shield",
                style = MaterialTheme.typography.headlineMedium
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "设置 6 位数字 PIN 码作为备用验证方式，并在 Android Keystore 中生成硬件保护主密钥",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))

            OutlinedTextField(
                value = pinInput,
                onValueChange = {
                    if (it.length <= 6 && it.all { c -> c.isDigit() }) {
                        pinInput = it
                        errorMessage = null
                    }
                },
                label = { Text("设置 6 位 PIN 码") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Next
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = pinConfirm,
                onValueChange = {
                    if (it.length <= 6 && it.all { c -> c.isDigit() }) {
                        pinConfirm = it
                        errorMessage = null
                    }
                },
                label = { Text("确认 PIN 码") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = {
                    validateAndSetup(authManager, pinInput, pinConfirm) { errorMessage = it }
                }),
                singleLine = true,
                isError = errorMessage != null,
                modifier = Modifier.fillMaxWidth()
            )

            errorMessage?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Biometric enrollment status / prompt card (F-01 requirement)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = if (canUseBiometric) "生物识别已就绪"
                        else if (hasBiometricHardware) "建议录入生物识别"
                        else "当前设备未检测到生物识别硬件",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (canUseBiometric) {
                            "下次解锁将优先弹出指纹/面部识别，失败时可切换 PIN 码。"
                        } else if (hasBiometricHardware) {
                            "您尚未在系统设置中录入指纹或面部识别，建议录入以获得更快捷安全的解锁体验。"
                        } else {
                            "将使用 6 位 PIN 码保护您的数据。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!canUseBiometric && hasBiometricHardware) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    Intent(Settings.ACTION_BIOMETRIC_ENROLL)
                                } else {
                                    Intent(Settings.ACTION_SECURITY_SETTINGS)
                                }
                                runCatching { context.startActivity(intent) }
                            }
                        ) {
                            Text("前往系统设置录入")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = {
                    validateAndSetup(authManager, pinInput, pinConfirm) { errorMessage = it }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = pinInput.length == 6 && pinConfirm.length == 6
            ) {
                Text("完成设置")
            }
        }
    }
}

private fun validateAndSetup(
    authManager: AuthManager,
    pin: String,
    pinConfirm: String,
    onError: (String) -> Unit
): Boolean {
    if (pin.length != 6 || !pin.all { it.isDigit() }) {
        onError("PIN 码必须为 6 位数字")
        return false
    }
    if (pin != pinConfirm) {
        onError("两次输入的 PIN 码不一致")
        return false
    }
    return try {
        authManager.initializeFirstLaunch(pin)
        true
    } catch (e: Exception) {
        onError("设置失败：${e.message}")
        false
    }
}
