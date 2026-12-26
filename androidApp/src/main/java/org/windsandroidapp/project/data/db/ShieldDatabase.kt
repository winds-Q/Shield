package org.windsandroidapp.project.data.db

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.util.Base64
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject

data class AppConfigEntity(
    val key: String,
    val valueEncrypted: ByteArray,
    val valueIv: ByteArray,
    val updatedAt: Long = System.currentTimeMillis()
)

data class TrafficTotals(
    val requests: Int,
    val blocked: Int,
    val bytesSent: Long,
    val bytesReceived: Long,
    val activeApps: Int
)

data class AppTrafficStat(
    val packageName: String,
    val appName: String,
    val requests: Int,
    val bytesSent: Long,
    val bytesReceived: Long,
    val blocked: Int
) {
    val totalBytes: Long get() = bytesSent + bytesReceived
}

data class DomainStat(
    val domain: String,
    val requests: Int,
    val blocked: Int,
    val bytes: Long
)

/**
 * Thread-safe encrypted SQLite database powered by SQLCipher.
 *
 * Tables: passwords, notes, network_logs, app_config
 */
class ShieldDatabase private constructor(context: Context, passphrase: ByteArray) {

    private val db: SQLiteDatabase

    companion object {
        private const val DB_NAME = "shield.db"

        @Volatile
        private var instance: ShieldDatabase? = null

        fun getInstance(context: Context, passphrase: ByteArray): ShieldDatabase {
            return instance ?: synchronized(this) {
                instance ?: ShieldDatabase(context.applicationContext, passphrase).also {
                    instance = it
                }
            }
        }

        @Synchronized
        fun closeInstance() {
            instance?.db?.close()
            instance = null
        }
    }

    init {
        System.loadLibrary("sqlcipher")
        val dbFile = context.getDatabasePath(DB_NAME)
        dbFile.parentFile?.mkdirs()
        db = SQLiteDatabase.openOrCreateDatabase(dbFile.absolutePath, passphrase, null, null, null)
        createTables()
    }

    private fun createTables() {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS passwords (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                username TEXT NOT NULL DEFAULT '',
                password_encrypted BLOB NOT NULL,
                password_iv BLOB NOT NULL,
                website TEXT NOT NULL DEFAULT '',
                notes_encrypted BLOB,
                notes_iv BLOB,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS notes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                content_encrypted BLOB NOT NULL,
                content_iv BLOB NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS network_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp INTEGER NOT NULL,
                domain TEXT,
                ip_address TEXT,
                port INTEGER NOT NULL DEFAULT 0,
                protocol TEXT NOT NULL DEFAULT '',
                app_name TEXT NOT NULL DEFAULT '',
                package_name TEXT NOT NULL DEFAULT '',
                direction TEXT NOT NULL DEFAULT 'OUTBOUND',
                source_ip TEXT NOT NULL DEFAULT '',
                source_port INTEGER NOT NULL DEFAULT 0,
                uid INTEGER NOT NULL DEFAULT -1,
                domain_source TEXT NOT NULL DEFAULT '',
                app_layer_protocol TEXT NOT NULL DEFAULT '',
                bytes_sent INTEGER NOT NULL DEFAULT 0,
                bytes_received INTEGER NOT NULL DEFAULT 0,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'ACTIVE',
                dns_resolved_ips TEXT
            )
            """
        )
        migrateNetworkLogsColumns()
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS app_config (
                config_key TEXT PRIMARY KEY,
                value_encrypted BLOB NOT NULL,
                value_iv BLOB NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS vault_files (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                storage_name TEXT NOT NULL UNIQUE,
                name_encrypted BLOB NOT NULL,
                name_iv BLOB NOT NULL,
                mime_type TEXT NOT NULL DEFAULT 'application/octet-stream',
                category TEXT NOT NULL DEFAULT 'OTHER',
                size_bytes INTEGER NOT NULL DEFAULT 0,
                notes_encrypted BLOB,
                notes_iv BLOB,
                folder_id INTEGER,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS folders (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                scope TEXT NOT NULL,
                parent_id INTEGER,
                name_encrypted BLOB NOT NULL,
                name_iv BLOB NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """
        )
        migrateFolderColumns()
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_logs_ts ON network_logs(timestamp)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_logs_pkg ON network_logs(package_name)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_vault_cat ON vault_files(category)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_folders_scope_parent ON folders(scope, parent_id)")
    }

    private fun migrateFolderColumns() {
        for (table in listOf("passwords", "notes", "vault_files")) {
            val cols = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info($table)", null).use { c ->
                while (c.moveToNext()) cols.add(c.getString(1))
            }
            if ("folder_id" !in cols) {
                db.execSQL("ALTER TABLE $table ADD COLUMN folder_id INTEGER")
            }
        }
    }

    /**
     * Safely migrates existing databases created before detailed network_logs columns were added.
     */
    private fun migrateNetworkLogsColumns() {
        val existingCols = mutableSetOf<String>()
        db.rawQuery("PRAGMA table_info(network_logs)", null).use { c ->
            while (c.moveToNext()) {
                existingCols.add(c.getString(1))
            }
        }
        val migrations = listOf(
            "source_ip" to "TEXT NOT NULL DEFAULT ''",
            "source_port" to "INTEGER NOT NULL DEFAULT 0",
            "uid" to "INTEGER NOT NULL DEFAULT -1",
            "domain_source" to "TEXT NOT NULL DEFAULT ''",
            "app_layer_protocol" to "TEXT NOT NULL DEFAULT ''",
            "bytes_sent" to "INTEGER NOT NULL DEFAULT 0",
            "bytes_received" to "INTEGER NOT NULL DEFAULT 0",
            "duration_ms" to "INTEGER NOT NULL DEFAULT 0",
            "status" to "TEXT NOT NULL DEFAULT 'ACTIVE'",
            "dns_resolved_ips" to "TEXT",
            "block_reason" to "TEXT NOT NULL DEFAULT ''"
        )
        for ((col, def) in migrations) {
            if (col !in existingCols) {
                db.execSQL("ALTER TABLE network_logs ADD COLUMN $col $def")
            }
        }
    }

    // ==================== Passwords ====================

    fun getAllPasswords(): List<PasswordEntity> {
        val list = mutableListOf<PasswordEntity>()
        db.rawQuery("SELECT * FROM passwords ORDER BY updated_at DESC", null).use { c ->
            while (c.moveToNext()) list.add(readPassword(c))
        }
        return list
    }

    fun searchPasswords(query: String): List<PasswordEntity> {
        val q = "%$query%"
        val list = mutableListOf<PasswordEntity>()
        db.rawQuery(
            "SELECT * FROM passwords WHERE title LIKE ? OR username LIKE ? OR website LIKE ? ORDER BY updated_at DESC",
            arrayOf(q, q, q)
        ).use { c ->
            while (c.moveToNext()) list.add(readPassword(c))
        }
        return list
    }

    fun getPasswordById(id: Long): PasswordEntity? {
        db.rawQuery("SELECT * FROM passwords WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) return readPassword(c)
        }
        return null
    }

    fun insertPassword(e: PasswordEntity): Long = db.insert("passwords", null, passwordValues(e))
    fun updatePassword(e: PasswordEntity) = db.update("passwords", passwordValues(e), "id = ?", arrayOf(e.id.toString()))
    fun updatePasswordFolder(id: Long, folderId: Long?) {
        val cv = ContentValues().apply {
            if (folderId == null) putNull("folder_id") else put("folder_id", folderId)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("passwords", cv, "id = ?", arrayOf(id.toString()))
    }
    fun deletePassword(id: Long) = db.delete("passwords", "id = ?", arrayOf(id.toString()))

    private fun passwordValues(e: PasswordEntity) = ContentValues().apply {
        put("title", e.title)
        put("username", e.username)
        put("password_encrypted", e.passwordEncrypted)
        put("password_iv", e.passwordIv)
        put("website", e.website)
        put("notes_encrypted", e.notesEncrypted)
        put("notes_iv", e.notesIv)
        if (e.folderId == null) putNull("folder_id") else put("folder_id", e.folderId)
        put("created_at", e.createdAt)
        put("updated_at", e.updatedAt)
    }

    private fun readPassword(c: Cursor): PasswordEntity {
        val folderIdx = c.getColumnIndex("folder_id")
        val folderId = if (folderIdx >= 0 && !c.isNull(folderIdx)) c.getLong(folderIdx) else null
        return PasswordEntity(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            title = c.getString(c.getColumnIndexOrThrow("title")),
            username = c.getString(c.getColumnIndexOrThrow("username")) ?: "",
            passwordEncrypted = c.getBlob(c.getColumnIndexOrThrow("password_encrypted")),
            passwordIv = c.getBlob(c.getColumnIndexOrThrow("password_iv")),
            website = c.getString(c.getColumnIndexOrThrow("website")) ?: "",
            notesEncrypted = c.getBlob(c.getColumnIndexOrThrow("notes_encrypted")),
            notesIv = c.getBlob(c.getColumnIndexOrThrow("notes_iv")),
            folderId = folderId,
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
            updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
        )
    }

    // ==================== Notes ====================

    fun getAllNotes(): List<NoteEntity> {
        val list = mutableListOf<NoteEntity>()
        db.rawQuery("SELECT * FROM notes ORDER BY updated_at DESC", null).use { c ->
            while (c.moveToNext()) list.add(readNote(c))
        }
        return list
    }

    fun searchNotesByTitle(query: String): List<NoteEntity> {
        val q = "%$query%"
        val list = mutableListOf<NoteEntity>()
        db.rawQuery("SELECT * FROM notes WHERE title LIKE ? ORDER BY updated_at DESC", arrayOf(q)).use { c ->
            while (c.moveToNext()) list.add(readNote(c))
        }
        return list
    }

    fun getNoteById(id: Long): NoteEntity? {
        db.rawQuery("SELECT * FROM notes WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) return readNote(c)
        }
        return null
    }

    fun insertNote(e: NoteEntity): Long = db.insert("notes", null, noteValues(e))
    fun updateNote(e: NoteEntity) = db.update("notes", noteValues(e), "id = ?", arrayOf(e.id.toString()))
    fun updateNoteFolder(id: Long, folderId: Long?) {
        val cv = ContentValues().apply {
            if (folderId == null) putNull("folder_id") else put("folder_id", folderId)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("notes", cv, "id = ?", arrayOf(id.toString()))
    }
    fun deleteNote(id: Long) = db.delete("notes", "id = ?", arrayOf(id.toString()))

    private fun noteValues(e: NoteEntity) = ContentValues().apply {
        put("title", e.title)
        put("content_encrypted", e.contentEncrypted)
        put("content_iv", e.contentIv)
        if (e.folderId == null) putNull("folder_id") else put("folder_id", e.folderId)
        put("created_at", e.createdAt)
        put("updated_at", e.updatedAt)
    }

    private fun readNote(c: Cursor): NoteEntity {
        val folderIdx = c.getColumnIndex("folder_id")
        val folderId = if (folderIdx >= 0 && !c.isNull(folderIdx)) c.getLong(folderIdx) else null
        return NoteEntity(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            title = c.getString(c.getColumnIndexOrThrow("title")),
            contentEncrypted = c.getBlob(c.getColumnIndexOrThrow("content_encrypted")),
            contentIv = c.getBlob(c.getColumnIndexOrThrow("content_iv")),
            folderId = folderId,
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
            updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
        )
    }

    // ==================== Vault Files ====================

    fun getAllVaultFiles(): List<VaultFileEntity> {
        val list = mutableListOf<VaultFileEntity>()
        db.rawQuery("SELECT * FROM vault_files ORDER BY updated_at DESC", null).use { c ->
            while (c.moveToNext()) list.add(readVaultFile(c))
        }
        return list
    }

    fun getVaultFileById(id: Long): VaultFileEntity? {
        db.rawQuery("SELECT * FROM vault_files WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) return readVaultFile(c)
        }
        return null
    }

    fun insertVaultFile(e: VaultFileEntity): Long = db.insert("vault_files", null, vaultFileValues(e))

    fun updateVaultFile(e: VaultFileEntity): Int =
        db.update("vault_files", vaultFileValues(e), "id = ?", arrayOf(e.id.toString()))

    fun updateVaultFileFolder(id: Long, folderId: Long?) {
        val cv = ContentValues().apply {
            if (folderId == null) putNull("folder_id") else put("folder_id", folderId)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("vault_files", cv, "id = ?", arrayOf(id.toString()))
    }

    fun deleteVaultFile(id: Long): Int = db.delete("vault_files", "id = ?", arrayOf(id.toString()))

    private fun vaultFileValues(e: VaultFileEntity) = ContentValues().apply {
        put("storage_name", e.storageName)
        put("name_encrypted", e.nameEncrypted)
        put("name_iv", e.nameIv)
        put("mime_type", e.mimeType)
        put("category", e.category)
        put("size_bytes", e.sizeBytes)
        put("notes_encrypted", e.notesEncrypted)
        put("notes_iv", e.notesIv)
        if (e.folderId == null) putNull("folder_id") else put("folder_id", e.folderId)
        put("created_at", e.createdAt)
        put("updated_at", e.updatedAt)
    }

    private fun readVaultFile(c: Cursor): VaultFileEntity {
        val folderIdx = c.getColumnIndex("folder_id")
        val folderId = if (folderIdx >= 0 && !c.isNull(folderIdx)) c.getLong(folderIdx) else null
        return VaultFileEntity(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            storageName = c.getString(c.getColumnIndexOrThrow("storage_name")),
            nameEncrypted = c.getBlob(c.getColumnIndexOrThrow("name_encrypted")),
            nameIv = c.getBlob(c.getColumnIndexOrThrow("name_iv")),
            mimeType = c.getString(c.getColumnIndexOrThrow("mime_type")) ?: "application/octet-stream",
            category = c.getString(c.getColumnIndexOrThrow("category")) ?: "OTHER",
            sizeBytes = c.getLong(c.getColumnIndexOrThrow("size_bytes")),
            notesEncrypted = c.getBlob(c.getColumnIndexOrThrow("notes_encrypted")),
            notesIv = c.getBlob(c.getColumnIndexOrThrow("notes_iv")),
            folderId = folderId,
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
            updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
        )
    }

    // ==================== Folders ====================

    fun getFoldersByScope(scope: String): List<FolderEntity> {
        val list = mutableListOf<FolderEntity>()
        db.rawQuery(
            "SELECT id, scope, parent_id, name_encrypted, name_iv, created_at, updated_at FROM folders WHERE scope = ? ORDER BY created_at ASC",
            arrayOf(scope)
        ).use { c ->
            while (c.moveToNext()) list.add(readFolder(c))
        }
        return list
    }

    fun getFolderById(id: Long): FolderEntity? {
        db.rawQuery(
            "SELECT id, scope, parent_id, name_encrypted, name_iv, created_at, updated_at FROM folders WHERE id = ?",
            arrayOf(id.toString())
        ).use { c ->
            if (c.moveToFirst()) return readFolder(c)
        }
        return null
    }

    fun insertFolder(e: FolderEntity): Long = db.insert("folders", null, folderValues(e))

    fun updateFolder(e: FolderEntity): Int =
        db.update("folders", folderValues(e), "id = ?", arrayOf(e.id.toString()))

    fun deleteFolderAndReparentChildren(id: Long) {
        val target = getFolderById(id) ?: return
        db.beginTransaction()
        try {
            val parentVal = ContentValues().apply {
                if (target.parentId == null) putNull("parent_id") else put("parent_id", target.parentId)
            }
            db.update("folders", parentVal, "parent_id = ?", arrayOf(id.toString()))

            val itemTable = when (target.scope) {
                "PASSWORD" -> "passwords"
                "NOTE" -> "notes"
                "VAULT" -> "vault_files"
                else -> null
            }
            if (itemTable != null) {
                val itemVal = ContentValues().apply {
                    if (target.parentId == null) putNull("folder_id") else put("folder_id", target.parentId)
                }
                db.update(itemTable, itemVal, "folder_id = ?", arrayOf(id.toString()))
            }
            db.delete("folders", "id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun folderValues(e: FolderEntity) = ContentValues().apply {
        put("scope", e.scope)
        if (e.parentId == null) putNull("parent_id") else put("parent_id", e.parentId)
        put("name_encrypted", e.nameEncrypted)
        put("name_iv", e.nameIv)
        put("created_at", e.createdAt)
        put("updated_at", e.updatedAt)
    }

    private fun readFolder(c: Cursor) = FolderEntity(
        id = c.getLong(0),
        scope = c.getString(1),
        parentId = if (c.isNull(2)) null else c.getLong(2),
        nameEncrypted = c.getBlob(3),
        nameIv = c.getBlob(4),
        createdAt = c.getLong(5),
        updatedAt = c.getLong(6)
    )

    // ==================== App Config ====================

    fun getAllConfigs(): List<AppConfigEntity> {
        val list = mutableListOf<AppConfigEntity>()
        db.rawQuery("SELECT config_key, value_encrypted, value_iv, updated_at FROM app_config", null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    AppConfigEntity(
                        key = c.getString(0),
                        valueEncrypted = c.getBlob(1),
                        valueIv = c.getBlob(2),
                        updatedAt = c.getLong(3)
                    )
                )
            }
        }
        return list
    }

    fun getConfig(key: String): AppConfigEntity? {
        db.rawQuery(
            "SELECT config_key, value_encrypted, value_iv, updated_at FROM app_config WHERE config_key = ?",
            arrayOf(key)
        ).use { c ->
            if (c.moveToFirst()) {
                return AppConfigEntity(
                    key = c.getString(0),
                    valueEncrypted = c.getBlob(1),
                    valueIv = c.getBlob(2),
                    updatedAt = c.getLong(3)
                )
            }
        }
        return null
    }

    fun upsertConfig(entity: AppConfigEntity) {
        val values = ContentValues().apply {
            put("config_key", entity.key)
            put("value_encrypted", entity.valueEncrypted)
            put("value_iv", entity.valueIv)
            put("updated_at", entity.updatedAt)
        }
        db.insertWithOnConflict("app_config", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ==================== Network Logs ====================

    fun getRecentLogs(limit: Int = 200): List<NetworkLogEntity> {
        val list = mutableListOf<NetworkLogEntity>()
        db.rawQuery(
            "SELECT * FROM network_logs ORDER BY timestamp DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(readLog(c))
        }
        return list
    }

    fun getLogsFiltered(
        packageName: String? = null,
        query: String? = null,
        sinceTimestamp: Long? = null,
        limit: Int = 300
    ): List<NetworkLogEntity> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (!packageName.isNullOrBlank()) {
            clauses.add("package_name = ?")
            args.add(packageName)
        }
        if (!query.isNullOrBlank()) {
            val q = "%${query.trim()}%"
            clauses.add("(domain LIKE ? OR ip_address LIKE ? OR app_name LIKE ?)")
            args.add(q)
            args.add(q)
            args.add(q)
        }
        if (sinceTimestamp != null && sinceTimestamp > 0L) {
            clauses.add("timestamp >= ?")
            args.add(sinceTimestamp.toString())
        }

        val where = if (clauses.isEmpty()) "" else "WHERE ${clauses.joinToString(" AND ")}"
        args.add(limit.toString())

        val list = mutableListOf<NetworkLogEntity>()
        db.rawQuery(
            "SELECT * FROM network_logs $where ORDER BY timestamp DESC LIMIT ?",
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) list.add(readLog(c))
        }
        return list
    }

    fun getLogsByPackage(pkg: String, limit: Int = 200): List<NetworkLogEntity> =
        getLogsFiltered(packageName = pkg, limit = limit)

    fun searchLogs(query: String, limit: Int = 200): List<NetworkLogEntity> =
        getLogsFiltered(query = query, limit = limit)

    fun insertLog(e: NetworkLogEntity): Long = db.insert("network_logs", null, logValues(e))

    fun updateLogDetails(
        id: Long,
        domain: String? = null,
        domainSource: String? = null,
        appLayerProtocol: String? = null,
        bytesSent: Long? = null,
        bytesReceived: Long? = null,
        durationMs: Long? = null,
        status: String? = null,
        dnsResolvedIps: String? = null,
        blockReason: String? = null
    ) {
        if (id <= 0L) return
        val values = ContentValues().apply {
            if (domain != null) put("domain", domain)
            if (domainSource != null) put("domain_source", domainSource)
            if (appLayerProtocol != null) put("app_layer_protocol", appLayerProtocol)
            if (bytesSent != null) put("bytes_sent", bytesSent)
            if (bytesReceived != null) put("bytes_received", bytesReceived)
            if (durationMs != null) put("duration_ms", durationMs)
            if (status != null) put("status", status)
            if (dnsResolvedIps != null) put("dns_resolved_ips", dnsResolvedIps)
            if (blockReason != null) put("block_reason", blockReason)
        }
        if (values.size() > 0) {
            db.update("network_logs", values, "id = ?", arrayOf(id.toString()))
        }
    }

    fun getLogById(id: Long): NetworkLogEntity? {
        db.rawQuery("SELECT * FROM network_logs WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) return readLog(c)
        }
        return null
    }

    fun insertLogs(logs: List<NetworkLogEntity>) {
        if (logs.isEmpty()) return
        db.beginTransaction()
        try {
            logs.forEach { insertLog(it) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteOldLogs(before: Long): Int =
        db.delete("network_logs", "timestamp < ?", arrayOf(before.toString()))

    fun deleteAllLogs(): Int = db.delete("network_logs", null, null)

    fun getLogCountSince(since: Long): Int = db.rawQuery(
        "SELECT COUNT(*) FROM network_logs WHERE timestamp >= ?",
        arrayOf(since.toString())
    ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun getDistinctApps(): List<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        db.rawQuery(
            "SELECT DISTINCT package_name, app_name FROM network_logs ORDER BY app_name",
            null
        ).use { c ->
            while (c.moveToNext()) list.add(Pair(c.getString(0), c.getString(1)))
        }
        return list
    }

    // ==================== Traffic statistics ====================

    fun getTotals(since: Long): TrafficTotals {
        db.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(CASE WHEN status='BLOCKED' THEN 1 ELSE 0 END),0), " +
                "COALESCE(SUM(bytes_sent),0), COALESCE(SUM(bytes_received),0), " +
                "COUNT(DISTINCT package_name) FROM network_logs WHERE timestamp >= ?",
            arrayOf(since.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                return TrafficTotals(c.getInt(0), c.getInt(1), c.getLong(2), c.getLong(3), c.getInt(4))
            }
        }
        return TrafficTotals(0, 0, 0L, 0L, 0)
    }

    fun getAppStats(since: Long, limit: Int = 100): List<AppTrafficStat> {
        val list = mutableListOf<AppTrafficStat>()
        db.rawQuery(
            "SELECT package_name, MAX(app_name), COUNT(*), COALESCE(SUM(bytes_sent),0), " +
                "COALESCE(SUM(bytes_received),0), COALESCE(SUM(CASE WHEN status='BLOCKED' THEN 1 ELSE 0 END),0) " +
                "FROM network_logs WHERE timestamp >= ? GROUP BY package_name " +
                "ORDER BY SUM(bytes_sent + bytes_received) DESC, COUNT(*) DESC LIMIT ?",
            arrayOf(since.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(AppTrafficStat(c.getString(0) ?: "", c.getString(1) ?: "", c.getInt(2),
                    c.getLong(3), c.getLong(4), c.getInt(5)))
            }
        }
        return list
    }

    fun getDomainStats(since: Long, limit: Int = 500): List<DomainStat> {
        val list = mutableListOf<DomainStat>()
        db.rawQuery(
            "SELECT domain, COUNT(*), COALESCE(SUM(CASE WHEN status='BLOCKED' THEN 1 ELSE 0 END),0), " +
                "COALESCE(SUM(bytes_sent + bytes_received),0) FROM network_logs " +
                "WHERE timestamp >= ? AND domain IS NOT NULL AND domain != '' GROUP BY domain " +
                "ORDER BY COUNT(*) DESC LIMIT ?",
            arrayOf(since.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(DomainStat(c.getString(0), c.getInt(1), c.getInt(2), c.getLong(3)))
            }
        }
        return list
    }

    // ==================== Snapshot Export / Import ====================

    /**
     * Export passwords, notes, and app configs (matching requirement F-05)
     * without materializing plaintext in the snapshot JSON.
     */
    fun exportSnapshot(): ByteArray {
        val root = JSONObject()

        val passwords = JSONArray()
        getAllPasswords().forEach { e ->
            passwords.put(
                JSONObject().apply {
                    put("title", e.title)
                    put("username", e.username)
                    put("password", Base64.encodeToString(e.passwordEncrypted, Base64.NO_WRAP))
                    put("passwordIv", Base64.encodeToString(e.passwordIv, Base64.NO_WRAP))
                    put("website", e.website)
                    put("notes", e.notesEncrypted?.let { Base64.encodeToString(it, Base64.NO_WRAP) })
                    put("notesIv", e.notesIv?.let { Base64.encodeToString(it, Base64.NO_WRAP) })
                    put("createdAt", e.createdAt)
                    put("updatedAt", e.updatedAt)
                }
            )
        }

        val notes = JSONArray()
        getAllNotes().forEach { e ->
            notes.put(
                JSONObject().apply {
                    put("title", e.title)
                    put("content", Base64.encodeToString(e.contentEncrypted, Base64.NO_WRAP))
                    put("contentIv", Base64.encodeToString(e.contentIv, Base64.NO_WRAP))
                    put("createdAt", e.createdAt)
                    put("updatedAt", e.updatedAt)
                }
            )
        }

        val configs = JSONArray()
        getAllConfigs().forEach { c ->
            configs.put(
                JSONObject().apply {
                    put("key", c.key)
                    put("value", Base64.encodeToString(c.valueEncrypted, Base64.NO_WRAP))
                    put("valueIv", Base64.encodeToString(c.valueIv, Base64.NO_WRAP))
                    put("updatedAt", c.updatedAt)
                }
            )
        }

        root.put("format", 2)
            .put("exportedAt", System.currentTimeMillis())
            .put("passwords", passwords)
            .put("notes", notes)
            .put("configs", configs)
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * Import snapshot in either overwrite or deduplicated-merge mode.
     */
    fun importSnapshot(data: ByteArray, overwrite: Boolean = false) {
        val root = JSONObject(String(data, Charsets.UTF_8))
        val format = root.optInt("format", -1)
        require(format == 1 || format == 2) { "不支持的备份数据格式: $format" }

        db.beginTransaction()
        try {
            if (overwrite) {
                db.delete("passwords", null, null)
                db.delete("notes", null, null)
                db.delete("app_config", null, null)
            }

            val existingPwKeys = if (overwrite) emptySet() else getAllPasswords()
                .map { "${it.title}|${it.username}|${it.website}|${it.createdAt}" }
                .toHashSet()

            val passwords = root.optJSONArray("passwords") ?: JSONArray()
            for (i in 0 until passwords.length()) {
                val o = passwords.getJSONObject(i)
                val entity = PasswordEntity(
                    title = o.getString("title"),
                    username = o.optString("username"),
                    passwordEncrypted = Base64.decode(o.getString("password"), Base64.NO_WRAP),
                    passwordIv = Base64.decode(o.getString("passwordIv"), Base64.NO_WRAP),
                    website = o.optString("website"),
                    notesEncrypted = o.optString("notes").takeIf { it.isNotEmpty() }
                        ?.let { Base64.decode(it, Base64.NO_WRAP) },
                    notesIv = o.optString("notesIv").takeIf { it.isNotEmpty() }
                        ?.let { Base64.decode(it, Base64.NO_WRAP) },
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
                val dedupeKey = "${entity.title}|${entity.username}|${entity.website}|${entity.createdAt}"
                if (overwrite || dedupeKey !in existingPwKeys) {
                    insertPassword(entity)
                }
            }

            val existingNoteKeys = if (overwrite) emptySet() else getAllNotes()
                .map { "${it.title}|${it.createdAt}" }
                .toHashSet()

            val notes = root.optJSONArray("notes") ?: JSONArray()
            for (i in 0 until notes.length()) {
                val o = notes.getJSONObject(i)
                val entity = NoteEntity(
                    title = o.getString("title"),
                    contentEncrypted = Base64.decode(o.getString("content"), Base64.NO_WRAP),
                    contentIv = Base64.decode(o.getString("contentIv"), Base64.NO_WRAP),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
                val dedupeKey = "${entity.title}|${entity.createdAt}"
                if (overwrite || dedupeKey !in existingNoteKeys) {
                    insertNote(entity)
                }
            }

            val configs = root.optJSONArray("configs") ?: JSONArray()
            for (i in 0 until configs.length()) {
                val o = configs.getJSONObject(i)
                upsertConfig(
                    AppConfigEntity(
                        key = o.getString("key"),
                        valueEncrypted = Base64.decode(o.getString("value"), Base64.NO_WRAP),
                        valueIv = Base64.decode(o.getString("valueIv"), Base64.NO_WRAP),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun logValues(e: NetworkLogEntity) = ContentValues().apply {
        put("timestamp", e.timestamp)
        put("domain", e.domain)
        put("ip_address", e.ipAddress)
        put("port", e.port)
        put("protocol", e.protocol)
        put("app_name", e.appName)
        put("package_name", e.packageName)
        put("direction", e.direction)
        put("source_ip", e.sourceIp)
        put("source_port", e.sourcePort)
        put("uid", e.uid)
        put("domain_source", e.domainSource)
        put("app_layer_protocol", e.appLayerProtocol)
        put("bytes_sent", e.bytesSent)
        put("bytes_received", e.bytesReceived)
        put("duration_ms", e.durationMs)
        put("status", e.status)
        put("dns_resolved_ips", e.dnsResolvedIps)
        put("block_reason", e.blockReason)
    }

    private fun readLog(c: Cursor): NetworkLogEntity {
        fun str(col: String, default: String = ""): String {
            val idx = c.getColumnIndex(col)
            return if (idx >= 0 && !c.isNull(idx)) c.getString(idx) else default
        }
        fun optStr(col: String): String? {
            val idx = c.getColumnIndex(col)
            return if (idx >= 0 && !c.isNull(idx)) c.getString(idx) else null
        }
        fun intCol(col: String, default: Int = 0): Int {
            val idx = c.getColumnIndex(col)
            return if (idx >= 0 && !c.isNull(idx)) c.getInt(idx) else default
        }
        fun longCol(col: String, default: Long = 0L): Long {
            val idx = c.getColumnIndex(col)
            return if (idx >= 0 && !c.isNull(idx)) c.getLong(idx) else default
        }
        return NetworkLogEntity(
            id = longCol("id"),
            timestamp = longCol("timestamp"),
            domain = optStr("domain"),
            ipAddress = optStr("ip_address"),
            port = intCol("port"),
            protocol = str("protocol"),
            appName = str("app_name"),
            packageName = str("package_name"),
            direction = str("direction", "OUTBOUND"),
            sourceIp = str("source_ip"),
            sourcePort = intCol("source_port"),
            uid = intCol("uid", -1),
            domainSource = str("domain_source"),
            appLayerProtocol = str("app_layer_protocol"),
            bytesSent = longCol("bytes_sent"),
            bytesReceived = longCol("bytes_received"),
            durationMs = longCol("duration_ms"),
            status = str("status", "COMPLETED"),
            dnsResolvedIps = optStr("dns_resolved_ips"),
            blockReason = str("block_reason")
        )
    }
}
