package org.windsandroidapp.project.ui.password

import java.security.SecureRandom

/**
 * Generates cryptographically random passwords with configurable character sets,
 * guaranteeing at least one character from each enabled set when length permits.
 */
object PasswordGenerator {

    private val secureRandom = SecureRandom()

    private const val LOWERCASE = "abcdefghijklmnopqrstuvwxyz"
    private const val UPPERCASE = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val DIGITS = "0123456789"
    private const val SPECIAL = "!@#$%^&*()_-+=<>?.,:;{}[]~"

    data class Config(
        val length: Int = 16,
        val includeLowercase: Boolean = true,
        val includeUppercase: Boolean = true,
        val includeDigits: Boolean = true,
        val includeSpecial: Boolean = true
    )

    fun generate(config: Config = Config()): String {
        val enabledPools = buildList {
            if (config.includeLowercase) add(LOWERCASE)
            if (config.includeUppercase) add(UPPERCASE)
            if (config.includeDigits) add(DIGITS)
            if (config.includeSpecial) add(SPECIAL)
        }

        require(enabledPools.isNotEmpty()) { "At least one character set must be selected" }
        require(config.length > 0) { "Password length must be positive" }

        val fullPool = enabledPools.joinToString("")
        val chars = CharArray(config.length)
        var index = 0

        // Guarantee at least one char from each selected pool when length permits
        if (config.length >= enabledPools.size) {
            for (pool in enabledPools) {
                chars[index++] = pool[secureRandom.nextInt(pool.length)]
            }
        }
        while (index < config.length) {
            chars[index++] = fullPool[secureRandom.nextInt(fullPool.length)]
        }

        // Fisher-Yates shuffle using SecureRandom
        for (i in chars.lastIndex downTo 1) {
            val j = secureRandom.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        return String(chars)
    }

    fun estimateStrength(password: String): Float {
        if (password.isEmpty()) return 0f

        var poolSize = 0
        if (password.any { it in LOWERCASE }) poolSize += 26
        if (password.any { it in UPPERCASE }) poolSize += 26
        if (password.any { it.isDigit() }) poolSize += 10
        if (password.any { it in SPECIAL }) poolSize += 30
        if (poolSize == 0) poolSize = 26

        val entropyBits = password.length * kotlin.math.log2(poolSize.toFloat())
        return (entropyBits / 80f).coerceIn(0f, 1f)
    }

    fun strengthLabel(strength: Float): String = when {
        strength < 0.3f -> "弱"
        strength < 0.6f -> "中等"
        strength < 0.8f -> "强"
        else -> "非常强"
    }

    fun strengthColor(strength: Float): Long = when {
        strength < 0.3f -> 0xFFFF4444
        strength < 0.6f -> 0xFFFFBB33
        strength < 0.8f -> 0xFF99CC00
        else -> 0xFF00AA00
    }
}
