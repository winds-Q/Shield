package org.windsandroidapp.project

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.windsandroidapp.project.auth.AuthManager
import org.windsandroidapp.project.auth.PinManager
import org.windsandroidapp.project.backup.BackupManager
import org.windsandroidapp.project.data.db.ShieldDatabase
import org.windsandroidapp.project.data.encryption.CryptoManager
import org.windsandroidapp.project.data.encryption.KeyStoreManager
import org.windsandroidapp.project.data.repository.ConfigRepository
import org.windsandroidapp.project.data.repository.FolderRepository
import org.windsandroidapp.project.data.repository.NetworkLogRepository
import org.windsandroidapp.project.data.repository.NoteRepository
import org.windsandroidapp.project.data.repository.PasswordRepository
import org.windsandroidapp.project.data.repository.VaultFileRepository

/**
 * Application-scoped clipboard helper that marks copied secrets as sensitive (Android 13+)
 * and reliably clears them after 15 seconds even if the user navigates away.
 */
class SecureClipboardHelper(private val appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var clearJob: Job? = null

    fun copySecret(label: String, secret: String, autoClearMs: Long = 15_000L) {
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return
        val clip = ClipData.newPlainText(label, secret).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
        }
        clipboard.setPrimaryClip(clip)

        clearJob?.cancel()
        clearJob = scope.launch {
            delay(autoClearMs)
            val current = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.text?.toString()
            if (current == secret) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    clipboard.clearPrimaryClip()
                } else {
                    clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
        }
    }
}

/**
 * Process-scoped manual DI container ensuring thread-safe singletons for database,
 * crypto keys, repositories, authentication state, and backup management.
 */
class AppContainer(private val appContext: Context) {
    val keyStoreManager: KeyStoreManager = KeyStoreManager(appContext)
    val pinManager: PinManager = PinManager(appContext)
    val authManager: AuthManager = AuthManager(keyStoreManager, pinManager) {
        VaultFileRepository.clearPreviewCache(appContext)
    }
    val backupManager: BackupManager = BackupManager(appContext, keyStoreManager)
    val clipboardHelper: SecureClipboardHelper = SecureClipboardHelper(appContext)

    @Volatile
    private var _database: ShieldDatabase? = null

    @Volatile
    private var _cryptoManager: CryptoManager? = null

    @Volatile
    private var _passwordRepository: PasswordRepository? = null

    @Volatile
    private var _noteRepository: NoteRepository? = null

    @Volatile
    private var _networkLogRepository: NetworkLogRepository? = null

    @Volatile
    private var _configRepository: ConfigRepository? = null

    @Volatile
    private var _vaultFileRepository: VaultFileRepository? = null

    @Volatile
    private var _folderRepository: FolderRepository? = null

    val database: ShieldDatabase
        get() = _database ?: synchronized(this) {
            _database ?: ShieldDatabase.getInstance(
                appContext,
                keyStoreManager.getOrCreateDatabasePassphrase()
            ).also { _database = it }
        }

    val cryptoManager: CryptoManager
        get() = _cryptoManager ?: synchronized(this) {
            _cryptoManager ?: CryptoManager(
                keyStoreManager.getOrCreateFieldEncryptionKey()
            ).also { _cryptoManager = it }
        }

    val passwordRepository: PasswordRepository
        get() = _passwordRepository ?: synchronized(this) {
            _passwordRepository ?: PasswordRepository(database, cryptoManager)
                .also { _passwordRepository = it }
        }

    val noteRepository: NoteRepository
        get() = _noteRepository ?: synchronized(this) {
            _noteRepository ?: NoteRepository(database, cryptoManager)
                .also { _noteRepository = it }
        }

    val networkLogRepository: NetworkLogRepository
        get() = _networkLogRepository ?: synchronized(this) {
            _networkLogRepository ?: NetworkLogRepository(database)
                .also { _networkLogRepository = it }
        }

    val configRepository: ConfigRepository
        get() = _configRepository ?: synchronized(this) {
            _configRepository ?: ConfigRepository(database, cryptoManager)
                .also { _configRepository = it }
        }

    val vaultFileRepository: VaultFileRepository
        get() = _vaultFileRepository ?: synchronized(this) {
            _vaultFileRepository ?: VaultFileRepository(
                appContext = appContext,
                db = database,
                fieldCrypto = cryptoManager,
                vaultKeyBytes = keyStoreManager.getOrCreateVaultEncryptionKey()
            ).also { _vaultFileRepository = it }
        }

    val folderRepository: FolderRepository
        get() = _folderRepository ?: synchronized(this) {
            _folderRepository ?: FolderRepository(database, cryptoManager)
                .also { _folderRepository = it }
        }

    fun notifyAllRepositoriesChanged() {
        _passwordRepository?.notifyChanged()
        _noteRepository?.notifyChanged()
        _networkLogRepository?.notifyChanged()
        _configRepository?.notifyChanged()
        _vaultFileRepository?.notifyChanged()
        _folderRepository?.notifyChanged()
    }
}

class ShieldApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    companion object {
        fun from(context: Context): AppContainer =
            (context.applicationContext as ShieldApp).container
    }
}
