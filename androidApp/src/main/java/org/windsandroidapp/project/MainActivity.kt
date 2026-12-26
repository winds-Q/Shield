package org.windsandroidapp.project

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.compose.rememberNavController
import org.windsandroidapp.project.auth.AuthState
import org.windsandroidapp.project.auth.LockScreen
import org.windsandroidapp.project.auth.SetupScreen
import org.windsandroidapp.project.ui.navigation.ShieldNavGraph
import org.windsandroidapp.project.ui.theme.ShieldTheme

class MainActivity : FragmentActivity() {

    companion object {
        private const val AUTO_LOCK_TIMEOUT_MS = 30_000L
        private const val KEY_BACKGROUNDED_AT = "shield_backgrounded_at_elapsed"
    }

    private var backgroundedAtElapsed: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Apply FLAG_SECURE globally so no sensitive screen can ever be captured or recorded
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        backgroundedAtElapsed = savedInstanceState?.getLong(KEY_BACKGROUNDED_AT, 0L) ?: 0L

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                100
            )
        }

        setContent {
            ShieldTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ShieldMainScreen(
                        onBackgrounded = {
                            if (!isChangingConfigurations) {
                                backgroundedAtElapsed = SystemClock.elapsedRealtime()
                            }
                        },
                        onForegrounded = {
                            val bgAt = backgroundedAtElapsed
                            backgroundedAtElapsed = 0L
                            if (bgAt > 0L) {
                                val elapsed = SystemClock.elapsedRealtime() - bgAt
                                if (elapsed >= AUTO_LOCK_TIMEOUT_MS) {
                                    ShieldApp.from(this).authManager.lock()
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(KEY_BACKGROUNDED_AT, backgroundedAtElapsed)
    }
}

@Composable
private fun ShieldMainScreen(
    onBackgrounded: () -> Unit,
    onForegrounded: () -> Unit
) {
    val context = LocalContext.current
    val authManager = ShieldApp.from(context).authManager
    val authState by authManager.authState.collectAsState()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> onBackgrounded()
                Lifecycle.Event.ON_START -> onForegrounded()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    when (authState) {
        is AuthState.Locked -> {
            LockScreen(
                authManager = authManager,
                onUnlocked = { /* StateFlow transitions to Unlocked automatically */ }
            )
        }
        is AuthState.Setup -> {
            SetupScreen(authManager = authManager)
        }
        is AuthState.Unlocked -> {
            val navController = rememberNavController()
            ShieldNavGraph(navController = navController)
        }
    }
}
