package app.happ.vpn

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.happ.vpn.service.BoxService
import app.happ.vpn.service.ServiceBus
import app.happ.vpn.ui.MainViewModel
import app.happ.vpn.ui.screens.HomeScreen
import app.happ.vpn.ui.screens.LogScreen
import app.happ.vpn.ui.screens.QrScannerScreen
import app.happ.vpn.ui.screens.SettingsScreen
import app.happ.vpn.ui.theme.HappTheme
import app.happ.vpn.ui.theme.Mono

/** Screens of this one-activity app; nested ones are reached from HOME. */
internal enum class AppDestination { HOME, SETTINGS, LOGS, QR }

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var serviceBound = false

    private val vpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result: ActivityResult ->
        if (result.resultCode == RESULT_OK) {
            viewModel.toggleConnection(this)
        } else {
            viewModel.notify(getString(R.string.vpn_permission_denied))
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = (binder as? BoxService.LocalBinder)?.service ?: return
            ServiceBus.attach(service)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            ServiceBus.detach()
        }

        override fun onBindingDied(name: ComponentName?) {
            ServiceBus.detach()
            serviceBound = false
        }

        override fun onNullBinding(name: ComponentName?) {
            ServiceBus.detach()
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // System bars follow the theme background, so no black strip around the indigo app.
        val systemBars = resources.getColor(R.color.happ_black, theme)
        window.statusBarColor = systemBars
        window.navigationBarColor = systemBars
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent { HappTheme { App() } }
        handleIncomingIntent(intent)
    }

    @Composable
    private fun App() {
        val context = LocalContext.current
        val snackbarHostState = remember { SnackbarHostState() }
        val message by viewModel.message.collectAsStateWithLifecycle()
        val coreError by ServiceBus.lastError.collectAsStateWithLifecycle()
        var destination by rememberSaveable { mutableStateOf(AppDestination.HOME) }

        val notificationPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { }

        LaunchedEffect(Unit) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            val settings = viewModel.settings.value
            if (settings.autoConnect &&
                viewModel.selectedProfile != null &&
                ServiceBus.status.value in setOf(
                    BoxService.ConnectionStatus.STOPPED,
                    BoxService.ConnectionStatus.FAILED
                ) &&
                VpnService.prepare(this@MainActivity) == null
            ) {
                viewModel.toggleConnection(this@MainActivity)
            }
        }

        LaunchedEffect(message) {
            val text = message ?: return@LaunchedEffect
            snackbarHostState.showSnackbar(text)
            viewModel.clearMessage()
        }

        LaunchedEffect(coreError) {
            val text = coreError ?: return@LaunchedEffect
            snackbarHostState.showSnackbar(getString(R.string.connect_failed, text))
            ServiceBus.publishError(null)
        }

        BackHandler(enabled = destination != AppDestination.HOME) {
            destination = AppDestination.HOME
        }

        Box(
            Modifier
                .fillMaxSize()
                .background(Mono.Black)
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.TopStart
        ) {
            when (destination) {
                AppDestination.LOGS -> LogScreen(viewModel) { destination = AppDestination.SETTINGS }
                AppDestination.HOME -> HomeScreen(
                    viewModel = viewModel,
                    onOpenSettings = { destination = AppDestination.SETTINGS },
                    onOpenLogs = { destination = AppDestination.LOGS },
                    onOpenQr = { destination = AppDestination.QR },
                    onToggleConnection = ::requestConnection
                )
                AppDestination.SETTINGS -> SettingsScreen(
                    viewModel = viewModel,
                    onBack = { destination = AppDestination.HOME },
                    onOpenLogs = { destination = AppDestination.LOGS }
                )
                AppDestination.QR -> QrScannerScreen(
                    onBack = { destination = AppDestination.HOME },
                    onScanned = { payload ->
                        viewModel.handleScanned(payload)
                        destination = AppDestination.HOME
                    }
                )
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .background(androidx.compose.ui.graphics.Color.Transparent)
            ) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(3.dp),
                    containerColor = Mono.Surface,
                    contentColor = Mono.White,
                    actionColor = Mono.White
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(this, BoxService::class.java).setAction(BoxService.ACTION_BIND_UI)
        serviceBound = runCatching {
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
    }

    override fun onStop() {
        if (serviceBound) {
            runCatching { unbindService(serviceConnection) }
            serviceBound = false
            ServiceBus.detach()
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    /** Consumes vless://, vmess://, trojan://, ss:// links and shared text. */
    private fun handleIncomingIntent(incoming: Intent?) {
        val shared = incoming?.dataString ?: incoming?.getStringExtra(Intent.EXTRA_TEXT)
        if (shared.isNullOrBlank()) return
        viewModel.importText(shared, getString(R.string.shared_link_source))
    }

    /**
     * Connect on behalf of the user: asks for the system VPN consent the first time and
     * never blocks on a transition that is already in flight.
     */
    private fun requestConnection() {
        when (ServiceBus.status.value) {
            BoxService.ConnectionStatus.CONNECTED -> viewModel.toggleConnection(this)
            BoxService.ConnectionStatus.STARTING -> viewModel.notify(getString(R.string.status_starting))
            BoxService.ConnectionStatus.STOPPING -> viewModel.notify(getString(R.string.status_stopping))
            else -> {
                if (viewModel.selectedProfile == null) {
                    viewModel.notify(getString(R.string.no_profile_to_connect))
                    return
                }
                val consent = VpnService.prepare(this)
                if (consent == null) {
                    viewModel.toggleConnection(this)
                } else {
                    vpnConsentLauncher.launch(consent)
                }
            }
        }
    }
}
