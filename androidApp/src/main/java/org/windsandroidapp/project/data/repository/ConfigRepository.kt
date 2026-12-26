package org.windsandroidapp.project.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.windsandroidapp.project.data.db.AppConfigEntity
import org.windsandroidapp.project.data.db.ShieldDatabase
import org.windsandroidapp.project.data.encryption.CryptoManager

/**
 * Encrypted key-value configuration repository backed by the SQLCipher `app_config` table.
 */
class ConfigRepository(
    private val db: ShieldDatabase,
    private val cryptoManager: CryptoManager
) {
    companion object {
        const val KEY_LOG_RETENTION_DAYS = "log_retention_days"
        const val KEY_REQUIRE_AUTH_FOR_PASSWORD_DETAIL = "require_auth_for_password_detail"
        const val KEY_BLOCKED_APPS = "net_blocked_apps"
        const val KEY_BLOCKED_DOMAINS = "net_blocked_domains"
        const val KEY_BLOCK_TRACKERS = "net_block_trackers"
        const val DEFAULT_LOG_RETENTION_DAYS = 30
    }

    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1
    }

    fun getString(key: String, defaultValue: String): String {
        val entity = db.getConfig(key) ?: return defaultValue
        return runCatching {
            cryptoManager.decrypt(entity.valueEncrypted, entity.valueIv)
        }.getOrDefault(defaultValue)
    }

    fun setString(key: String, value: String) {
        val (iv, encrypted) = cryptoManager.encrypt(value)
        db.upsertConfig(
            AppConfigEntity(
                key = key,
                valueEncrypted = encrypted,
                valueIv = iv,
                updatedAt = System.currentTimeMillis()
            )
        )
        notifyChanged()
    }

    fun getLogRetentionDays(): Int =
        getString(KEY_LOG_RETENTION_DAYS, DEFAULT_LOG_RETENTION_DAYS.toString())
            .toIntOrNull()
            ?.coerceIn(1, 365)
            ?: DEFAULT_LOG_RETENTION_DAYS

    fun setLogRetentionDays(days: Int) {
        setString(KEY_LOG_RETENTION_DAYS, days.coerceIn(1, 365).toString())
    }

    fun isRequireAuthForPasswordDetail(): Boolean =
        getString(KEY_REQUIRE_AUTH_FOR_PASSWORD_DETAIL, "false").toBooleanStrictOrNull() ?: false

    // ==================== Network firewall rules ====================

    fun getBlockedApps(): Set<String> = getStringSet(KEY_BLOCKED_APPS)
    fun setBlockedApps(apps: Set<String>) = setStringSet(KEY_BLOCKED_APPS, apps)

    fun getBlockedDomains(): Set<String> = getStringSet(KEY_BLOCKED_DOMAINS)
    fun setBlockedDomains(domains: Set<String>) = setStringSet(KEY_BLOCKED_DOMAINS, domains)

    fun isBlockTrackers(): Boolean =
        getString(KEY_BLOCK_TRACKERS, "false").toBooleanStrictOrNull() ?: false

    fun setBlockTrackers(enabled: Boolean) = setString(KEY_BLOCK_TRACKERS, enabled.toString())

    private fun getStringSet(key: String): Set<String> =
        getString(key, "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun setStringSet(key: String, values: Set<String>) =
        setString(key, values.joinToString("\n"))

    fun setRequireAuthForPasswordDetail(required: Boolean) {
        setString(KEY_REQUIRE_AUTH_FOR_PASSWORD_DETAIL, required.toString())
    }
}
