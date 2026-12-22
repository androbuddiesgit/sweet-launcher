package id.androbuddies.sweetlauncher

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.LruCache
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * SweetLauncher - a Hyprland-flavoured Android home screen.
 *
 * Permission model (kept deliberately small):
 *  - QUERY_ALL_PACKAGES (manifest, install-time): lets the drawer list apps.
 *  - HOME role: requested at runtime so the system offers this as default home.
 *  - Notification access (optional, granted manually in system settings):
 *    lets [MediaNotificationListener] read active media sessions for the
 *    now-playing widget. Nothing else is read from notifications.
 *  - Wallpaper: the window is transparent with FLAG_SHOW_WALLPAPER, so the
 *    system wallpaper shows through. The app never reads the wallpaper and
 *    needs no wallpaper/storage permission.
 *  - Wi-Fi / Bluetooth: read-only indicators. Tapping one opens the matching
 *    system settings screen; there is no fake in-app toggle.
 *  - No location, contacts, storage, camera or microphone permission.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Show the system wallpaper through our transparent window.
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        hideSystemBars()
        setContent { SweetLauncherApp() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}

data class AppEntry(val label: String, val packageName: String, val className: String)

data class MediaInfo(val title: String, val artist: String, val playing: Boolean)

/**
 * Optional media-session bridge. Only active after the user grants
 * notification access in system settings; used solely to show/control
 * the current media session.
 */
class MediaNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() = refresh()
    override fun onNotificationPosted(sbn: StatusBarNotification?) = refresh()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = refresh()
    override fun onListenerDisconnected() {
        controller = null
        _media.value = null
    }

    private fun refresh() {
        runCatching {
            val manager = getSystemService(MediaSessionManager::class.java) ?: return
            val sessions = manager.getActiveSessions(
                ComponentName(this, MediaNotificationListener::class.java)
            )
            val active = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: sessions.firstOrNull()
            controller = active
            val meta = active?.metadata
            _media.value = if (active == null || meta == null) null else MediaInfo(
                title = meta.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Unknown title",
                artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "",
                playing = active.playbackState?.state == PlaybackState.STATE_PLAYING
            )
        }
    }

    companion object {
        private val _media = MutableStateFlow<MediaInfo?>(null)
        val media: StateFlow<MediaInfo?> = _media
        @Volatile private var controller: MediaController? = null
        fun playPause() {
            val c = controller ?: return
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) {
                c.transportControls.pause()
            } else c.transportControls.play()
        }
        fun next() { controller?.transportControls?.skipToNext() }
        fun previous() { controller?.transportControls?.skipToPrevious() }
    }
}

/** Lazy in-memory icon cache: icons load on demand, off the main thread. */
object IconCache {
    private val cache = LruCache<String, ImageBitmap>(256)
    suspend fun load(context: Context, app: AppEntry): ImageBitmap? {
        cache.get(app.packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val drawable = context.packageManager.getActivityIcon(
                    ComponentName(app.packageName, app.className)
                )
                drawable.toImageBitmap(96).also { cache.put(app.packageName, it) }
            }.getOrNull()
        }
    }
}

private fun Drawable.toImageBitmap(sizePx: Int): ImageBitmap {
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, sizePx, sizePx)
    draw(canvas)
    return bitmap.asImageBitmap()
}

// ---------------------------------------------------------------------------
// System helpers
// ---------------------------------------------------------------------------

private suspend fun loadApps(context: Context): List<AppEntry> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val flags = PackageManager.MATCH_ALL
    pm.queryIntentActivities(intent, flags)
        .asSequence()
        .filter { it.activityInfo.packageName != context.packageName }
        .map {
            AppEntry(
                label = it.loadLabel(pm).toString(),
                packageName = it.activityInfo.packageName,
                className = it.activityInfo.name
            )
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
        .toList()
}

private fun launchApp(context: Context, app: AppEntry) {
    val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
        ?: Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(app.packageName, app.className)
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    runCatching { context.startActivity(intent) }
}

private fun openAppInfo(context: Context, app: AppEntry) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", app.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openSettings(context: Context, action: String) {
    runCatching {
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun isDefaultHome(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val roles = context.getSystemService(RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)) {
            return roles.isRoleHeld(RoleManager.ROLE_HOME)
        }
    }
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
    return resolved?.activityInfo?.packageName == context.packageName
}

private fun hasNotificationAccess(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver, "enabled_notification_listeners"
    ) ?: return false
    return enabled.split(':').any { ComponentName.unflattenFromString(it)?.packageName == context.packageName }
}

private fun batteryPercent(context: Context): Int {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return -1
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return if (level >= 0 && scale > 0) level * 100 / scale else -1
}

private fun wifiOn(context: Context): Boolean =
    Settings.Global.getInt(context.contentResolver, Settings.Global.WIFI_ON, 0) == 1

private fun wifiConnected(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
}

private fun bluetoothOn(context: Context): Boolean =
    Settings.Global.getInt(context.contentResolver, "bluetooth_on", 0) == 1

// ---------------------------------------------------------------------------
// Theme (Hyprland-style tiling: dark translucent panels, bright borders)
// ---------------------------------------------------------------------------

private val Panel = Color(0xCC11111B)
private val PanelSoft = Color(0x991E1E2E)
private val Border = Color(0xFF89B4FA)
private val Accent = Color(0xFFCBA6F7)
private val TextMain = Color(0xFFCDD6F4)
private val TextDim = Color(0xFFA6ADC8)
private val Good = Color(0xFFA6E3A1)
private val Bad = Color(0xFFF38BA8)

@Composable
private fun TiledBox(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Panel)
            .border(2.dp, Border, RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) { content() }
}

@Composable
private fun Label(text: String, color: Color = TextMain, size: Int = 14, bold: Boolean = false) {
    BasicText(
        text = text,
        style = TextStyle(
            color = color,
            fontSize = size.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal
        ),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun ActionButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(PanelSoft)
            .border(1.dp, Accent, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) { Label(text, color = Accent, bold = true) }
}

// ---------------------------------------------------------------------------
// First-run setup: explains every permission before anything is requested
// ---------------------------------------------------------------------------

@Composable
private fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    var homeHeld by remember { mutableStateOf(isDefaultHome(context)) }
    var notifAccess by remember { mutableStateOf(hasNotificationAccess(context)) }
    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { homeHeld = isDefaultHome(context) }

    LaunchedEffect(Unit) {
        while (true) {
            homeHeld = isDefaultHome(context)
            notifAccess = hasNotificationAccess(context)
            delay(1500)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("SweetLauncher setup", size = 22, bold = true)
                Label(
                    "SweetLauncher only asks for what a launcher needs. " +
                        "Nothing is requested silently, and there is no location, " +
                        "contacts, storage, camera or microphone access.",
                    color = TextDim
                )
            }
        }
        TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("1. Default home app", bold = true)
                Label(
                    "So the Home button opens SweetLauncher. Android shows its " +
                        "own confirmation dialog; you can change this anytime in settings.",
                    color = TextDim
                )
                Label(if (homeHeld) "Status: SweetLauncher is your home app" else "Status: not set yet",
                    color = if (homeHeld) Good else Bad)
                ActionButton("Set as default home") {
                    val roles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                        context.getSystemService(RoleManager::class.java) else null
                    if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME) &&
                        !roles.isRoleHeld(RoleManager.ROLE_HOME)
                    ) {
                        roleLauncher.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
                    } else {
                        openSettings(context, Settings.ACTION_HOME_SETTINGS)
                    }
                }
            }
        }
        TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("2. App list (QUERY_ALL_PACKAGES)", bold = true)
                Label(
                    "Declared in the manifest so the drawer can list every " +
                        "launchable app. It is granted at install time, shows no " +
                        "prompt, and no app data is collected or sent anywhere.",
                    color = TextDim
                )
            }
        }
        TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("3. Notification access (optional)", bold = true)
                Label(
                    "Only used to read the active media session for the " +
                        "now-playing widget (title, artist, play/pause). " +
                        "Notification contents are not read or stored. " +
                        "Skip this if you do not want the media widget.",
                    color = TextDim
                )
                Label(if (notifAccess) "Status: granted" else "Status: not granted",
                    color = if (notifAccess) Good else Bad)
                ActionButton("Open notification access settings") {
                    openSettings(context, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                }
            }
        }
        TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("4. Wallpaper, Wi-Fi and Bluetooth", bold = true)
                Label(
                    "The window is transparent, so your system wallpaper shows " +
                        "through without the app ever reading it - no wallpaper " +
                        "permission needed. Wi-Fi/Bluetooth are read-only " +
                        "indicators; tapping one opens system settings instead " +
                        "of pretending to toggle it here.",
                    color = TextDim
                )
            }
        }
        ActionButton("Continue to SweetLauncher") { onDone() }
        Spacer(Modifier.height(24.dp))
    }
}

// ---------------------------------------------------------------------------
// Home screen
// ---------------------------------------------------------------------------

@Composable
fun SweetLauncherApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE) }
    var setupDone by remember { mutableStateOf(prefs.getBoolean("setup_done", false)) }
    if (!setupDone) {
        SetupScreen(onDone = {
            prefs.edit().putBoolean("setup_done", true).apply()
            setupDone = true
        })
    } else {
        HomeScreen(onOpenSetup = { setupDone = false })
    }
}

@Composable
private fun HomeScreen(onOpenSetup: () -> Unit) {
    val context = LocalContext.current
    val apps by produceState(initialValue = emptyList<AppEntry>()) {
        value = loadApps(context)
    }
    var drawerOpen by remember { mutableStateOf(false) }
    BackHandler(enabled = drawerOpen) { drawerOpen = false }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount ->
                    if (dragAmount < -24f) drawerOpen = true
                    if (dragAmount > 24f) drawerOpen = false
                }
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatusBar(onOpenSetup)
            ClockWidget()
            MediaWidget()
            if (apps.isEmpty()) {
                TiledBox(Modifier.fillMaxWidth()) { Label("Loading apps...", color = TextDim) }
            } else {
                FavoritesGrid(apps.take(8))
            }
            Spacer(Modifier.weight(1f))
            ActionButton("^  All apps  (swipe up)") { drawerOpen = true }
            Spacer(Modifier.height(8.dp))
        }

        // Drawer animation is capped at 250 ms.
        AnimatedVisibility(
            visible = drawerOpen,
            enter = slideInVertically(tween(250)) { it / 3 } + fadeIn(tween(250)),
            exit = slideOutVertically(tween(200)) { it / 3 } + fadeOut(tween(200))
        ) {
            AppDrawer(apps = apps, onClose = { drawerOpen = false })
        }
    }
}

@Composable
private fun StatusBar(onOpenSetup: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(5000); tick++ } }
    val battery = remember(tick) { batteryPercent(context) }
    val wifi = remember(tick) { wifiOn(context) }
    val wifiNet = remember(tick) { wifiConnected(context) }
    val bt = remember(tick) { bluetoothOn(context) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Indicators only: tapping opens system settings, no fake toggle.
        Indicator(
            text = when {
                wifiNet -> "Wi-Fi on"
                wifi -> "Wi-Fi idle"
                else -> "Wi-Fi off"
            },
            active = wifi,
            modifier = Modifier.weight(1f)
        ) { openSettings(context, Settings.ACTION_WIFI_SETTINGS) }
        Indicator(
            text = if (bt) "BT on" else "BT off",
            active = bt,
            modifier = Modifier.weight(1f)
        ) { openSettings(context, Settings.ACTION_BLUETOOTH_SETTINGS) }
        Indicator(
            text = if (battery >= 0) "BAT $battery%" else "BAT --",
            active = battery >= 20,
            modifier = Modifier.weight(1f)
        ) { openSettings(context, Settings.ACTION_SETTINGS) }
        Indicator(text = "setup", active = true, modifier = Modifier.weight(1f)) { onOpenSetup() }
    }
}

@Composable
private fun Indicator(text: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Panel)
            .border(1.dp, if (active) Border else TextDim, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) { Label(text, color = if (active) Good else TextDim, size = 12, bold = true) }
}

@Composable
private fun ClockWidget() {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = Date() } }
    val time = remember(now) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(now) }
    val date = remember(now) { SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(now) }
    TiledBox(Modifier.fillMaxWidth()) {
        Column {
            Label(time, size = 56, bold = true)
            Label(date, color = Accent, size = 15)
            Label("~ sweet-launcher", color = TextDim, size = 12)
        }
    }
}

@Composable
private fun MediaWidget() {
    val context = LocalContext.current
    val media by MediaNotificationListener.media.collectAsState()
    val access = remember { hasNotificationAccess(context) }
    TiledBox(Modifier.fillMaxWidth()) {
        val current = media
        if (current == null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("media", color = Accent, bold = true)
                Label(
                    if (access) "Nothing playing right now."
                    else "Grant notification access to show now playing here.",
                    color = TextDim
                )
                if (!access) {
                    ActionButton("Open notification access settings") {
                        openSettings(context, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("now playing", color = Accent, bold = true)
                Label(current.title, size = 17, bold = true)
                if (current.artist.isNotEmpty()) Label(current.artist, color = TextDim)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaButton("|<", Modifier.weight(1f)) { MediaNotificationListener.previous() }
                    MediaButton(if (current.playing) "pause" else "play", Modifier.weight(1f)) {
                        MediaNotificationListener.playPause()
                    }
                    MediaButton(">|", Modifier.weight(1f)) { MediaNotificationListener.next() }
                }
            }
        }
    }
}

@Composable
private fun MediaButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(PanelSoft)
            .border(1.dp, Border, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) { Label(text, color = Accent, bold = true) }
}

@Composable
private fun FavoritesGrid(apps: List<AppEntry>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        apps.chunked(4).forEach { rowApps ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowApps.forEach { app ->
                    AppTile(app, Modifier.weight(1f))
                }
                repeat(4 - rowApps.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(app: AppEntry, modifier: Modifier) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Panel)
            .border(1.dp, Border, RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = { launchApp(context, app) },
                onLongClick = { openAppInfo(context, app) }
            )
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AppIcon(app, 44)
            Spacer(Modifier.height(6.dp))
            Label(app.label, size = 11)
        }
    }
}

@Composable
private fun AppIcon(app: AppEntry, sizeDp: Int) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, app.packageName) {
        value = IconCache.load(context, app)
    }
    val bitmap = icon
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = app.label, modifier = Modifier.size(sizeDp.dp))
    } else {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(PanelSoft)
                .border(1.dp, Accent, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) { Label(app.label.take(1).uppercase(Locale.getDefault()), color = Accent, bold = true) }
    }
}

// ---------------------------------------------------------------------------
// App drawer: vertical Smart-Launcher-style list with letter sections
// ---------------------------------------------------------------------------

@Composable
private fun AppDrawer(apps: List<AppEntry>, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter {
            it.label.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
    }
    val sections = remember(filtered) {
        filtered.groupBy {
            val first = it.label.firstOrNull()?.uppercaseChar() ?: '#'
            if (first.isLetter()) first else '#'
        }.toSortedMap()
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE611111B))
            .statusBarsPadding()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Label("apps (${filtered.size})", size = 20, bold = true)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, Accent, RoundedCornerShape(8.dp))
                    .clickable { onClose() }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) { Label("close", color = Accent, bold = true) }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(PanelSoft)
                .border(1.dp, Border, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            if (query.isEmpty()) Label("Search apps...", color = TextDim)
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = TextStyle(color = TextMain, fontSize = 16.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(Accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            sections.forEach { (letter, sectionApps) ->
                item(key = "header-$letter") {
                    Label(letter.toString(), color = Accent, size = 15, bold = true)
                }
                items(sectionApps, key = { it.packageName }) { app ->
                    AppRow(app)
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppRow(app: AppEntry) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(PanelSoft)
            .combinedClickable(
                onClick = { launchApp(context, app) },
                onLongClick = { openAppInfo(context, app) }
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AppIcon(app, 40)
        Column(Modifier.weight(1f)) {
            Label(app.label, size = 16)
            Label(app.packageName, color = TextDim, size = 11)
        }
        Label(">", color = Accent, bold = true)
    }
}
