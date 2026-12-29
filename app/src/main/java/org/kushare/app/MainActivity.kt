package org.kushare.app

import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import org.kushare.app.ui.WelcomeOverlay
import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import org.kushare.app.ui.ClipboardScreen
import org.kushare.app.ui.DrawerContent
import org.kushare.app.ui.DrawerTarget
import org.kushare.app.ui.PermissionsScreen
import org.kushare.app.ui.PluginsScreen
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.kushare.app.ui.Appearance
import org.kushare.app.ui.DevicesScreen
import org.kushare.app.ui.TouchpadScreen
import org.kushare.app.ui.HomeScreen
import org.kushare.app.ui.KushareTheme
import org.kushare.app.ui.ReceiveScreen
import org.kushare.app.ui.SendScreen
import org.kushare.app.ui.SettingsScreen
import org.kushare.app.ui.ThemeSettings
import org.kushare.app.ui.currentAppearance
import uniffi.kushare_mobile.ReceiveCallback
import uniffi.kushare_mobile.ReceiverHandle
import uniffi.kushare_mobile.SendProgressCallback
import uniffi.kushare_mobile.randomEndpointId
import uniffi.kushare_mobile.sendFile
import uniffi.kushare_mobile.sendFileBt
import uniffi.kushare_mobile.startReceiver

private sealed class Screen(val depth: Int) {
    /** Pantalla de inicio. */
    data object Home : Screen(0)

    /** Recibir archivos por Quick Share. */
    data object Receive : Screen(1)

    /** Enviar un archivo; [filePath] y [fileName] vienen de *Compartir* si se abrió desde otra app. */
    data class Send(val filePath: String? = null, val fileName: String? = null) : Screen(1)

    /** Dispositivos emparejados y búsqueda. */
    data object Devices : Screen(1)

    /** Ajustes. */
    data object Settings : Screen(1)

    /** Plugins opcionales (p. ej. el IQOS). */
    data object Plugins : Screen(1)

    /** Permisos opcionales (se abre desde Ajustes). */
    data object Permissions : Screen(2)

    /** Historial del portapapeles. */
    data object Clipboard : Screen(1)

    /** El teléfono como touchpad y teclado de un PC. */
    data class Touchpad(val deviceId: String? = null) : Screen(2)
}

/** Actividad principal: aloja toda la interfaz de Compose y recibe lo que se comparte con kushare. */
class MainActivity : ComponentActivity() {
    companion object {
        /** Abrir directamente la pantalla de dispositivos (desde una notificación). */
        const val EXTRA_OPEN_DEVICES = "open_devices"
    }

    private val openDevices = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeSettings.load(this)
        openDevices.value = intent?.getBooleanExtra(EXTRA_OPEN_DEVICES, false) == true
        KushareLink.attach(this)
        KushareSwitch.isEnabled(this)
        KushareService.start(this) // respeta el interruptor del usuario
        enableEdgeToEdge()
        setContent {
            KushareTheme {
                SystemBarsFollowTheme(this)
                KushareApp(activity = this, openDevices = openDevices)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_DEVICES, false)) openDevices.value = true
    }

    /** Con la app en primer plano sí se puede leer el portapapeles: compartirlo. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) PhoneData.sendClipboard(this)
    }
}

/** Iconos de las barras del sistema claros u oscuros según el tema de la app (no el del sistema). */
@Composable
private fun SystemBarsFollowTheme(activity: ComponentActivity) {
    val config by ThemeSettings.config.collectAsState()
    val dark = currentAppearance(config) != Appearance.LIGHT
    DisposableEffect(dark) {
        val style =
            if (dark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            }
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        onDispose {}
    }
}

@Composable
private fun KushareApp(activity: ComponentActivity, openDevices: MutableState<Boolean>) {
    val nsdHelper = remember { NsdHelper(activity) }
    val bluetoothHelper =
        remember {
            val manager = activity.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            BluetoothHelper(manager.adapter)
        }
    val endpointId = remember { randomEndpointId() }
    val scope = rememberCoroutineScope()

    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var deviceName by remember { mutableStateOf(KushareLink.deviceName(activity)) }
    var visible by remember { mutableStateOf(false) }
    var receiverHandle by remember { mutableStateOf<ReceiverHandle?>(null) }
    val activityLog = remember { mutableStateListOf<String>() }
    val devices = remember { mutableStateListOf<DiscoveredPeer>() }
    val bondedPeers = remember { mutableStateListOf<BondedPeer>() }
    var sending by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var resultMessage by remember { mutableStateOf<String?>(null) }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    fun ensurePermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
            needed.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            needed.add(Manifest.permission.BLUETOOTH_SCAN)
        }
        val missing = needed.filter { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    LaunchedEffect(openDevices.value) {
        if (openDevices.value) {
            openDevices.value = false
            screen = Screen.Devices
        }
    }

    suspend fun ensureReceiverStarted(): ReceiverHandle {
        receiverHandle?.let { return it }
        val downloadDir =
            activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(activity.filesDir, "Download").apply { mkdirs() }
        val callback =
            object : ReceiveCallback {
                override fun onIncomingRequest(deviceName: String, fileName: String, fileSize: ULong) {
                    activityLog.add(0, "↓ $deviceName quiere enviar \"$fileName\" ($fileSize bytes)")
                }

                override fun onCompleted(deviceName: String, fileName: String, savedTo: String) {
                    activityLog.add(0, "✓ recibido \"$fileName\" de $deviceName")
                }

                override fun onFailed(fileName: String, reason: String) {
                    activityLog.add(0, "✗ \"$fileName\": ${activity.friendlyError(reason)}")
                }
            }
        val handle = startReceiver(0u, downloadDir.absolutePath, callback)
        receiverHandle = handle
        return handle
    }

    // Recibir por Wi-Fi: anunciarse por mDNS mientras la pantalla está
    // abierta. Por Bluetooth recibe siempre el servicio de kushare.
    fun startVisibility() {
        ensurePermissions()
        scope.launch {
            val handle = ensureReceiverStarted()
            nsdHelper.advertise(endpointId, deviceName, handle.localPort().toInt())
            visible = true
        }
    }

    fun stopVisibility() {
        nsdHelper.stopAdvertising()
        visible = false
    }

    fun startScanningForSend() {
        ensurePermissions()
        devices.clear()
        nsdHelper.discover { peer ->
            activity.runOnUiThread {
                if (devices.none { it.host == peer.host && it.port == peer.port }) devices.add(peer)
            }
        }
        bondedPeers.clear()
        runCatching { bondedPeers.addAll(bluetoothHelper.bondedPeers()) }
    }

    suspend fun copyUriToCache(uri: Uri): Pair<String, String> =
        withContext(Dispatchers.IO) {
            val name =
                activity.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (cursor.moveToFirst() && idx >= 0) cursor.getString(idx) else null
                } ?: "archivo"
            val dest = File(activity.cacheDir, name)
            activity.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            dest.absolutePath to name
        }

    val filePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val (path, name) = copyUriToCache(uri)
                resultMessage = null
                screen = Screen.Send(filePath = path, fileName = name)
                startScanningForSend()
            }
        }

    val progressCallback =
        object : SendProgressCallback {
            override fun onProgress(bytesTransferred: ULong, totalBytes: ULong) {
                progress = bytesTransferred.toLong() to totalBytes.toLong()
            }
        }

    fun runSend(okMessage: String, block: suspend () -> Unit) {
        sending = true
        progress = 0L to 0L
        resultMessage = null
        scope.launch {
            try {
                block()
                resultMessage = okMessage
            } catch (e: Exception) {
                resultMessage = activity.getString(R.string.send_error, activity.friendlyError(e))
            } finally {
                sending = false
            }
        }
    }

    fun goHome() {
        when (screen) {
            is Screen.Receive -> stopVisibility()
            is Screen.Send -> nsdHelper.stopDiscovery()
            else -> {}
        }
        screen = Screen.Home
    }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }
    BackHandler(enabled = screen != Screen.Home && !sending && drawerState.isClosed) { goHome() }

    // Transición entre pantallas con los muelles del esquema expresivo:
    // entrar desliza desde la derecha; volver, desde la izquierda.
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    // Bienvenida de la primera vez: elegir tema y luego recordar dónde se cambia.
    val themeConfig by ThemeSettings.config.collectAsState()
    var welcomeReminder by remember { mutableStateOf(false) }
    // Tras la bienvenida, ☰ y «Ajustes» quedan marcados hasta que se entra en Ajustes.
    var themeHint by remember { mutableStateOf(false) }
    val welcomeVisible = !themeConfig.welcomeDone || welcomeReminder
    // Los permisos esperan a que acabe la bienvenida (si no, el diálogo del sistema la tapa).
    LaunchedEffect(welcomeVisible) { if (!welcomeVisible) ensurePermissions() }
    val finishWelcomeChoice = {
        welcomeReminder = true
        themeHint = true
        ThemeSettings.update(activity) { it.copy(welcomeDone = true) }
    }
    BackHandler(enabled = welcomeVisible) {
        if (welcomeReminder) welcomeReminder = false else finishWelcomeChoice()
    }
    Box(Modifier.fillMaxSize()) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = screen == Screen.Home || drawerState.isOpen,
        drawerContent = {
            DrawerContent(highlightSettings = themeHint) { target ->
                scope.launch { drawerState.close() }
                when (target) {
                    DrawerTarget.Devices -> {
                        ensurePermissions()
                        screen = Screen.Devices
                    }
                    DrawerTarget.Clipboard -> screen = Screen.Clipboard
                    DrawerTarget.Touchpad -> screen = Screen.Touchpad()
                    DrawerTarget.Plugins -> screen = Screen.Plugins
                    DrawerTarget.Permissions -> screen = Screen.Permissions
                    DrawerTarget.Settings -> {
                        themeHint = false
                        screen = Screen.Settings
                    }
                    DrawerTarget.Updates -> {
                        screen = Screen.Settings
                        scope.launch { UpdateChecker.check(activity) }
                    }
                    DrawerTarget.ScanQr -> activity.startActivity(Intent(activity, QrScanActivity::class.java))
                    DrawerTarget.Feedback ->
                        runCatching {
                            activity.startActivity(
                                Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/tysyak/kushare-android/issues")),
                            )
                        }
                }
            }
        },
    ) {
    AnimatedContent(
        targetState = screen,
        transitionSpec = {
            val forward = targetState.depth >= initialState.depth
            val dir = if (forward) 1 else -1
            (slideInHorizontally(spatial) { dir * it / 3 } + fadeIn(effects)) togetherWith
                (slideOutHorizontally(spatial) { -dir * it / 6 } + fadeOut(effects))
        },
        contentKey = { it::class },
        label = "screens",
    ) { current ->
        when (current) {
            is Screen.Home ->
                HomeScreen(
                    deviceName = deviceName,
                    onSend = { filePicker.launch(arrayOf("*/*")) },
                    onReceive = {
                        screen = Screen.Receive
                        startVisibility()
                    },
                    onDevices = {
                        ensurePermissions()
                        screen = Screen.Devices
                    },
                    onMenu = { scope.launch { drawerState.open() } },
                    highlightMenu = themeHint,
                    onPlugins = { screen = Screen.Plugins },
                )
            is Screen.Devices -> DevicesScreen(onBack = ::goHome, onTouchpad = { screen = Screen.Touchpad(it) })
            is Screen.Touchpad -> TouchpadScreen(initialDevice = current.deviceId, onBack = ::goHome)
            is Screen.Settings -> SettingsScreen(onBack = ::goHome, onPermissions = { screen = Screen.Permissions })
            is Screen.Permissions -> PermissionsScreen(onBack = ::goHome)
            is Screen.Plugins -> PluginsScreen(onBack = ::goHome)
            is Screen.Clipboard -> ClipboardScreen(onBack = ::goHome)
            is Screen.Receive ->
                ReceiveScreen(
                    deviceName = deviceName,
                    onDeviceNameChange = { deviceName = it },
                    visible = visible,
                    onVisibleChange = { on -> if (on) startVisibility() else stopVisibility() },
                    log = activityLog,
                    onBack = ::goHome,
                )
            is Screen.Send ->
                SendScreen(
                    fileName = current.fileName,
                    devices = devices,
                    bondedPeers = bondedPeers,
                    sending = sending,
                    progress = progress,
                    resultMessage = resultMessage,
                    onSend = { peer ->
                        current.filePath?.let { path ->
                            runSend(activity.getString(R.string.send_done_to, peer.name)) {
                                sendFile("${peer.host}:${peer.port}", endpointId, deviceName, path, progressCallback)
                            }
                        }
                    },
                    onSendBt = { peer ->
                        current.filePath?.let { path ->
                            runSend(activity.getString(R.string.send_done_bt, peer.name)) {
                                val io = withContext(Dispatchers.IO) { bluetoothHelper.connect(peer.address) }
                                sendFileBt(io, endpointId, deviceName, path, progressCallback)
                            }
                        }
                    },
                    onManualSend = { host, port ->
                        current.filePath?.let { path ->
                            runSend(activity.getString(R.string.send_done_to, "$host:$port")) { sendFile("$host:$port", endpointId, deviceName, path, progressCallback) }
                        }
                    },
                    onBack = ::goHome,
                )
        }
    }
    }
    if (welcomeVisible) {
        WelcomeOverlay(
            reminder = welcomeReminder,
            config = themeConfig,
            onDone = finishWelcomeChoice,
            onDismiss = { welcomeReminder = false },
        )
    }
    }
}
