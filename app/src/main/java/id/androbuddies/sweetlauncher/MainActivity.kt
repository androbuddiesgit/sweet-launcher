package id.androbuddies.sweetlauncher

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.blur
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.launch

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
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
import org.json.JSONArray
import org.json.JSONObject

/**
 * SweetLauncher - Hyprland-flavoured Android home screen.
 *
 * Features: frequency-ranked drawer, pinned favorites / workspace,
 * hide + rename apps, replaceable dock, swipe-down notifications,
 * double-tap lock, JSON backup/restore, notification badges.
 *
 * Permissions (small, explained on the setup screen):
 * QUERY_ALL_PACKAGES for the drawer, HOME role, optional notification
 * access for media + badges, optional device-admin force-lock for
 * double-tap lock. Wallpaper shows through a transparent window and is
 * never read. Wi-Fi/Bluetooth are read-only indicators opening settings.
 * No location, contacts, storage, camera or microphone.
 *
 * Performance: apps are queried once, icons are lazily cached in memory,
 * clock/status tick only while the home screen is visible, no blur,
 * every animation is <= 300 ms, release builds use R8.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        applyImmersive(this)
        window.decorView.setOnSystemUiVisibilityChangeListener { window.decorView.postDelayed({ applyImmersive(this@MainActivity) }, 120) }; initTheme(this@MainActivity); setContent { AdaptiveDensityProvider { SweetLauncherApp() } }
    }

    override fun onResume() { super.onResume(); applyImmersive(this) }; override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive(this)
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

/** Force-lock only; see res/xml/device_admin.xml. */
class LockAdminReceiver : DeviceAdminReceiver()

data class AppEntry(val label: String, val packageName: String, val className: String, val category: Int = -1)

data class MediaInfo(val title: String, val artist: String, val playing: Boolean)

/**
 * Optional notification listener: active media session for the widget and
 * per-package notification counts for badges. Notification contents are
 * never read or stored.
 */
class MediaNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() = refresh()
    override fun onNotificationPosted(sbn: StatusBarNotification?) = refresh()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = refresh()
    override fun onListenerDisconnected() {
        controller = null
        _media.value = null
        _badges.value = emptyMap()
    }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onSessionDestroyed() = refresh()
    }
    private fun refresh() {
        runCatching {
            _badges.value = activeNotifications
                .groupingBy { it.packageName }
                .eachCount()
        }
        runCatching {
            val manager = getSystemService(MediaSessionManager::class.java) ?: return
            val sessions = manager.getActiveSessions(
                ComponentName(this, MediaNotificationListener::class.java)
            )
            val active = sessions.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PLAYING
            } ?: sessions.firstOrNull()
            if (controller !== active) {
                controller?.unregisterCallback(mediaCallback)
                active?.registerCallback(mediaCallback)
            }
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
        private val _badges = MutableStateFlow<Map<String, Int>>(emptyMap())
        val badges: StateFlow<Map<String, Int>> = _badges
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
    private val _generation = MutableStateFlow(0)
    val generation: StateFlow<Int> = _generation
    fun invalidate() { cache.evictAll(); _generation.value++ }
    suspend fun load(context: Context, app: AppEntry): ImageBitmap? {
        val pack = context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE)
            .getString("icon_pack", "") ?: ""
        val key = pack + ":" + app.packageName
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val drawable = loadIconPackDrawable(context, app) ?: context.packageManager.getActivityIcon(
                    ComponentName(app.packageName, app.className)
                )
                drawable.toImageBitmap(96).also { cache.put(key, it) }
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
// Persistent launcher state + JSON backup/restore
// ---------------------------------------------------------------------------

class LauncherStore(private val prefs: SharedPreferences) {
    private fun list(key: String): List<String> =
        prefs.getString(key, "")?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()

    private fun putList(key: String, value: List<String>) {
        prefs.edit().putString(key, value.distinct().joinToString("\n")).apply()
    }

    // Pinned apps are per workspace page (pinned_1..pinned_5). Legacy single
    // "pinned" list is read as 20-app chunks so old layouts keep their pages;
    // the first pin/unpin materializes the chunks into per-page keys.
    private fun legacyChunk(page: Int): List<String> =
        list("pinned").chunked(20).getOrElse(page - 1) { emptyList() }

    private fun hasPageKeys(): Boolean = (1..5).any { prefs.contains("pinned_" + it) }

    fun pinnedFor(page: Int): List<String> =
        if (hasPageKeys()) list("pinned_" + page.coerceIn(1, 5)) else legacyChunk(page.coerceIn(1, 5))

    val pinned: List<String> get() = (1..5).flatMap { pinnedFor(it) }.distinct()
    val hidden: List<String> get() = list("hidden")
    val dock: List<String> get() = list("dock")

    private fun materializePages() {
        if (hasPageKeys()) return
        for (page in 1..5) putList("pinned_" + page, legacyChunk(page))
    }

    fun moveApp(pkg: String, dir: Int) { fun move(list: List<String>): List<String> { val i = list.indexOf(pkg); if (i < 0) return list; val j = (i + dir).coerceIn(0, list.lastIndex); if (i == j) return list; val m = list.toMutableList(); val item = m.removeAt(i); m.add(j, item); return m }; materializePages(); for (page in 1..5) { val cur = list("pinned_" + page); if (pkg in cur) putList("pinned_" + page, move(cur)) }; putList("dock", move(dock)) }

    /** Pin to the given workspace page, or unpin from whichever page holds it. */
    fun togglePinned(pkg: String, page: Int) {
        materializePages()
        val holder = (1..5).firstOrNull { pkg in list("pinned_" + it) }
        if (holder != null) putList("pinned_" + holder, list("pinned_" + holder) - pkg)
        else { val target = page.coerceIn(1, 5); putList("pinned_" + target, list("pinned_" + target) + pkg) }
    }

    fun workspaceCount(): Int = prefs.getInt("workspace_count", 5).coerceIn(1, 5)

    fun addWorkspace(): Boolean {
        val count = workspaceCount()
        if (count >= 5) return false
        prefs.edit().putInt("workspace_count", count + 1).apply()
        return true
    }

    /** Delete a workspace: its pins/cards/widgets/name are removed and later
     *  workspaces shift down one number. At least 1 workspace always remains. */
    fun deleteWorkspace(context: android.content.Context, page: Int): Boolean {
        val count = workspaceCount()
        if (count <= 1 || page !in 1..count) return false
        materializePages()
        // Widgets living on the deleted workspace are unbound for real.
        val host = android.appwidget.AppWidgetHost(context.applicationContext, 1024)
        val widgetRaw = prefs.getString("widget_ids_" + page, null)
            ?: if (page == 1) prefs.getString("widget_ids", "") ?: "" else ""
        widgetRaw.split(',').mapNotNull { it.toIntOrNull() }.forEach { id ->
            runCatching { host.deleteAppWidgetId(id) }
            prefs.edit().remove("widget_h_" + id).apply()
        }
        val editor = prefs.edit()
        val shiftKeys = listOf("pinned_", "ws_cards_", "widget_ids_", "workspace_name_")
        for (key in shiftKeys) {
            for (p in page until count) {
                val next = prefs.getString(key + (p + 1), null)
                if (next == null) editor.remove(key + p) else editor.putString(key + p, next)
            }
            editor.remove(key + count)
        }
        if (page == 1) editor.remove("widget_ids")
        editor.putInt("workspace_count", count - 1).apply()
        if (WorkspaceState.page > count - 1) WorkspaceState.page = count - 1
        return true
    }

    fun toggleHidden(pkg: String) =
        putList("hidden", if (pkg in hidden) hidden - pkg else hidden + pkg)

    /** Add to dock (max 4); when full, the oldest slot is replaced. */
    fun addToDock(pkg: String) {
        val current = dock.filter { it != pkg }
        putList("dock", (current + pkg).takeLast(4))
    }

    fun removeFromDock(pkg: String) { prefs.edit().putBoolean("dock_initialized", true).apply(); putList("dock", dock - pkg) }
    fun dockInitialized(): Boolean = prefs.getBoolean("dock_initialized", false)

    private fun jsonObject(key: String): JSONObject =
        runCatching { JSONObject(prefs.getString(key, "{}") ?: "{}") }.getOrDefault(JSONObject())

    val counts: Map<String, Int>
        get() {
            val obj = jsonObject("counts")
            return obj.keys().asSequence().associateWith { obj.optInt(it, 0) }
        }

    fun recordLaunch(pkg: String) {
        val obj = jsonObject("counts")
        obj.put(pkg, obj.optInt(pkg, 0) + 1)
        prefs.edit().putString("counts", obj.toString()).apply()
    }

    val renames: Map<String, String>
        get() {
            val obj = jsonObject("renames")
            return obj.keys().asSequence().associateWith { obj.optString(it) }
                .filterValues { it.isNotBlank() }
        }

    fun rename(pkg: String, name: String) {
        val obj = jsonObject("renames")
        if (name.isBlank()) obj.remove(pkg) else obj.put(pkg, name.trim())
        prefs.edit().putString("renames", obj.toString()).apply()
    }

    fun exportJson(): String = JSONObject().apply {
        put("app", "SweetLauncher")
        put("version", 1)
        put("pinned", JSONArray(pinned))
        for (page in 1..5) put("pinned_" + page, JSONArray(pinnedFor(page)))
        put("hidden", JSONArray(hidden))
        put("dock", JSONArray(dock))
        put("counts", jsonObject("counts"))
        put("renames", jsonObject("renames"))
        put("folders", JSONObject(prefs.getString("folders", "{}") ?: "{}"))
        put("icon_pack", prefs.getString("icon_pack", "") ?: "")
        put("icon_shape", prefs.getString("icon_shape", "rounded") ?: "rounded")
        put("grid_columns", prefs.getInt("grid_columns", 4))
        put("dock_labels", prefs.getBoolean("dock_labels", true))
        put("one_hand", prefs.getBoolean("one_hand", false))
        put("card_alpha", prefs.getFloat("card_alpha", 0.96f).toDouble())
        put("hide_media", prefs.getBoolean("hide_media", false))
        put("hide_notes", prefs.getBoolean("hide_notes", false))
        put("lock_layout", prefs.getBoolean("lock_layout", false))
        put("gesture_down", prefs.getString("gesture_down", "notifications") ?: "notifications")
        put("icon_scale", prefs.getFloat("icon_scale", 1f).toDouble())
        put("all_prefs", JSONObject().apply {
            for ((k, v) in prefs.all) {
                if (k.contains("pin", true)) continue
                when (v) {
                    is String -> put(k, v)
                    is Boolean -> put(k, v)
                    is Int -> put(k, v)
                    is Long -> put(k, v)
                    is Float -> put(k, v.toDouble())
                }
            }
        })
    }.toString(2)

    fun importJson(text: String): Boolean = runCatching {
        val root = JSONObject(text)
        if (root.optString("app") != "SweetLauncher") return@runCatching false
        fun array(key: String): List<String> {
            val arr = root.optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }
        putList("pinned", array("pinned"))
        if ((1..5).any { root.has("pinned_" + it) }) {
            for (page in 1..5) putList("pinned_" + page, array("pinned_" + page))
        } else {
            // Old backup: single pinned list -> 20-app chunks per workspace.
            val chunks = array("pinned").chunked(20)
            for (page in 1..5) putList("pinned_" + page, chunks.getOrElse(page - 1) { emptyList() })
        }
        putList("hidden", array("hidden"))
        putList("dock", array("dock").take(4))
        prefs.edit()
            .putString("counts", (root.optJSONObject("counts") ?: JSONObject()).toString())
            .putString("renames", (root.optJSONObject("renames") ?: JSONObject()).toString())
            .putString("folders", (root.optJSONObject("folders") ?: JSONObject()).toString())
            .putString("icon_pack", root.optString("icon_pack", ""))
            .putString("icon_shape", root.optString("icon_shape", "rounded"))
            .putInt("grid_columns", root.optInt("grid_columns", 4))
            .putBoolean("dock_labels", root.optBoolean("dock_labels", true))
            .putBoolean("one_hand", root.optBoolean("one_hand", false))
            .putFloat("card_alpha", root.optDouble("card_alpha", 0.96).toFloat())
            .putBoolean("hide_media", root.optBoolean("hide_media", false))
            .putBoolean("hide_notes", root.optBoolean("hide_notes", false))
            .putBoolean("lock_layout", root.optBoolean("lock_layout", false))
            .putString("gesture_down", root.optString("gesture_down", "notifications"))
            .putFloat("icon_scale", root.optDouble("icon_scale", 1.0).toFloat())
            .apply()
        root.optJSONObject("all_prefs")?.let { all ->
            val e = prefs.edit()
            val keys = all.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k.contains("pin", true)) continue
                when (val v = all.opt(k)) {
                    is String -> e.putString(k, v)
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is Double -> e.putFloat(k, v.toFloat())
                }
            }
            e.apply()
        }
        IconCache.invalidate()
        true
    }.getOrDefault(false)
}


// ---------------------------------------------------------------------------
// System helpers
// ---------------------------------------------------------------------------

/** Apps are queried exactly once per activity creation. */
private suspend fun loadApps(context: Context): List<AppEntry> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        .asSequence()
        .filter { it.activityInfo.packageName != context.packageName }
        .map {
            AppEntry(
                label = it.loadLabel(pm).toString(),
                packageName = it.activityInfo.packageName,
                className = it.activityInfo.name,
                category = it.activityInfo.applicationInfo.category
            )
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
        .toList()
}

private fun launchApp(context: Context, store: LauncherStore, app: AppEntry) { if (AppLock.request(app) { launchAppNow(context, store, app) }) return; launchAppNow(context, store, app) }
private fun launchAppNow(context: Context, store: LauncherStore, app: AppEntry) {
    store.recordLaunch(app.packageName)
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
    runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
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
    return enabled.split(':').any {
        ComponentName.unflattenFromString(it)?.packageName == context.packageName
    }
}

private fun lockComponent(context: Context) =
    ComponentName(context, LockAdminReceiver::class.java)

private fun isLockAdminActive(context: Context): Boolean {
    val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
    return dpm.isAdminActive(lockComponent(context))
}

/** Double-tap lock: only locks if the user enabled device admin; otherwise
 *  opens the system enable-admin screen instead of pretending. */
private fun lockScreen(context: Context) {
    val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
    if (LockAccessibilityService.lock()) { return } else if (dpm.isAdminActive(lockComponent(context))) {
        runCatching { dpm.lockNow() }
    } else {
        openSettings(context, Settings.ACTION_ACCESSIBILITY_SETTINGS); return; val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, lockComponent(context))
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Allows SweetLauncher to lock the screen on double-tap. Force-lock only."
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }
}

/** Swipe-down gesture: expand the notification shade (best effort). */
private fun expandNotifications(context: Context) {
    if (LockAccessibilityService.notifications()) return
    runCatching {
        val statusBar = context.getSystemService("statusbar") ?: return
        val method = statusBar.javaClass.getMethod("expandNotificationsPanel")
        method.isAccessible = true
        method.invoke(statusBar)
    }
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
// Theme (Hyprland-style tiling, no blur)
// ---------------------------------------------------------------------------

private val Panel = Color(0xF511111B)
private val PanelSoft = Color(0x991E1E2E)
private val Border: Color get() = ThemeState.border
private val Accent: Color get() = ThemeState.accent
private val TextMain = Color(0xFFCDD6F4)
private val TextDim = Color(0xFFA6ADC8)
private val Good = Color(0xFFA6E3A1)
private val Bad = Color(0xFFF38BA8)

@Composable
private fun TiledBox(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(2.dp))
            .background(Panel.copy(alpha = UiPrefs.cardAlpha))
            .border(2.dp, Border, RoundedCornerShape(2.dp)).softSize().softEnter()
            .padding(12.dp)
    ) { Box(Modifier.matchParentSize().blur(8.dp).background(PanelSoft.copy(alpha = 0.30f))); Box(Modifier.padding(12.dp)) { content() } }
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
            .clip(RoundedCornerShape(2.dp))
            .background(PanelSoft)
            .border(1.dp, Accent, RoundedCornerShape(2.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) { Label(text, color = Accent, bold = true) }
}

// ---------------------------------------------------------------------------
// First-run setup + backup/restore
// ---------------------------------------------------------------------------

@Composable
private fun SetupScreen(store: LauncherStore, onDone: () -> Unit) {
    val context = LocalContext.current
    var homeHeld by remember { mutableStateOf(isDefaultHome(context)) }
    var notifAccess by remember { mutableStateOf(hasNotificationAccess(context)) }
    var lockActive by remember { mutableStateOf(isLockAdminActive(context)) }
    var backupMessage by remember { mutableStateOf("") }; var settingsQuery by remember { mutableStateOf("") }; var settingsRevision by remember { mutableStateOf(0) }; var section by remember { mutableStateOf<String?>(null) }; var wallpaperMessage by remember { mutableStateOf("") }
    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { homeHeld = isDefaultHome(context) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        backupMessage = if (uri == null) "Backup cancelled." else runCatching {
            val stream = context.contentResolver.openOutputStream(uri)
                ?: return@runCatching "Backup failed."
            stream.use { out -> out.write(store.exportJson().toByteArray(Charsets.UTF_8)) }
            "Backup saved."
        }.getOrDefault("Backup failed.")
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> wallpaperMessage = if (uri == null) "Gallery selection cancelled." else if (setGalleryWallpaper(context, uri)) "Gallery wallpaper set." else "Could not use that image." }; val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        backupMessage = if (uri == null) "Restore cancelled." else runCatching {
            val text = context.contentResolver.openInputStream(uri)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (store.importJson(text)) "Backup restored." else "That file is not a SweetLauncher backup."
        }.getOrDefault("Restore failed.")
    }

    LaunchedEffect(Unit) {
        while (true) {
            homeHeld = isDefaultHome(context)
            notifAccess = hasNotificationAccess(context)
            lockActive = isLockAdminActive(context)
            delay(1500)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding().padding(top = 6.dp)
            .padding(horizontal = 24.dp, vertical = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("SweetLauncher setup", size = 22, bold = true); SettingsGroupHeader("Settings", section ?: "Homescreen · App drawer · Widget · Gesture · Keamanan · Backup")
                Label(
                    "Only what a launcher needs. No location, contacts, storage, " +
                        "camera or microphone access, and nothing is requested silently.",
                    color = TextDim
                )
            }
        }
        TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsGroupHeader("Preview", "Tema, ikon, skala dan grid saat ini")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    store.dock.take(4).forEach { pkg -> AppIcon(AppEntry(pkg.substringAfterLast('.'), pkg, ""), 44) }
                    if (store.dock.isEmpty()) Label("Dock kosong", color = TextDim)
                }
                Label("grid " + gridColumns(context) + " · icon scale " + context.getSharedPreferences("sweet_launcher", 0).getFloat("icon_scale", 1f) + " · alpha " + UiPrefs.cardAlpha, color = TextDim)
                Box(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(2.dp)).background(BarBg).border(1.dp, ThemeState.accent, RoundedCornerShape(2.dp)).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) { Label("> open an app...", color = ThemeState.accent, size = 12, bold = true) }
            }
        }
        if (section == null) {
            BasicTextField(value = settingsQuery, onValueChange = { settingsQuery = it }, singleLine = true, textStyle = TextStyle(color = TextMain, fontSize = 15.sp, fontFamily = FontFamily.Monospace), cursorBrush = SolidColor(Accent), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)).background(BarBg).border(1.dp, ThemeState.accent, RoundedCornerShape(2.dp)).padding(12.dp), decorationBox = { inner -> if (settingsQuery.isEmpty()) Label("Cari setting: ikon, tema, pin, backup...", color = TextDim); inner() })
            val keywords = mapOf("Homescreen" to "wallpaper tema ikon grid kartu dock alpha ukuran", "App drawer" to "drawer aplikasi hidden kategori search", "Widget" to "widget notifikasi media badge", "Gesture" to "gesture swipe double tap lock kunci", "Keamanan" to "pin kunci aplikasi keamanan lock", "Backup" to "backup restore export import")
            listOf("Homescreen", "App drawer", "Widget", "Gesture", "Keamanan", "Backup").filter { settingsQuery.isBlank() || it.contains(settingsQuery, true) || (keywords[it] ?: "").contains(settingsQuery, true) }.forEach { name -> ActionButton(name + "  ›") { section = name } }
        } else { ActionButton("← Kembali") { section = null }; Label(section ?: "", size = 18, bold = true) }
if (section == "Homescreen") TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsGroupHeader("Homescreen", "Umum"); Label("1. Default home app", bold = true)
                Label("So the Home button opens SweetLauncher. Android shows its own confirmation.", color = TextDim)
                Label(
                    if (homeHeld) "Status: SweetLauncher is your home app" else "Status: not set yet",
                    color = if (homeHeld) Good else Bad
                )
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
        if (section == "App drawer") TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("2. App list (QUERY_ALL_PACKAGES)", bold = true)
                Label(
                    "Declared in the manifest so the drawer can list launchable apps. " +
                        "Granted at install time, no prompt, no data leaves the device.",
                    color = TextDim
                )
            }
        }
        if (section == "Widget") TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("3. Notification access (optional)", bold = true)
                Label(
                    "For the now-playing media widget and notification badges " +
                        "(counts per app only; contents are never read or stored).",
                    color = TextDim
                )
                Label(if (notifAccess) "Status: granted" else "Status: not granted",
                    color = if (notifAccess) Good else Bad)
                ActionButton("Open notification access settings") {
                    openSettings(context, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                }
            }
        }
        if (section == "Gesture") TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsGroupHeader("Gesture", "Cubit dua jari: Setup · Geser kiri/kanan: workspace · Tekan lama: mode edit"); Label("4. Gesture: double-tap to lock", bold = true)
                Label(
                    "Recommended: enable SweetLauncher lock in Accessibility settings. It uses the system lock action and keeps fingerprint unlock. Or enable device admin (force-lock only) as fallback. Double-tap works only after one is enabled. " +
                        "Swipe down opens notifications, " +
                        "swipe up opens the app drawer.",
                    color = TextDim
                )
                Label(when { isLockAccessibilityEnabled(context) -> "Status: accessibility lock enabled"; lockActive -> "Status: device-admin lock enabled"; else -> "Status: not enabled - enable one option below" },
                    color = if (lockActive || isLockAccessibilityEnabled(context)) Good else Bad)
                ActionButton("1) Open Accessibility settings - enable SweetLauncher lock") { openSettings(context, Settings.ACTION_ACCESSIBILITY_SETTINGS) }; ActionButton("2) Or enable device admin lock (fallback)") { enableDeviceAdmin(context) }; ActionButton("Test lock now") { lockScreen(context) }
            }
        }
        if (section == "Homescreen") TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsGroupHeader("Tampilan", "Wallpaper, tema, ikon, grid dan kartu blur");  Label("5. Wallpaper, Wi-Fi and Bluetooth", bold = true)
                Label(
                    "Transparent window: wallpaper shows through without ever " +
                        "being read. Wi-Fi/Bluetooth are read-only indicators; " +
                        "tapping opens system settings, no fake toggles.",
                    color = TextDim
                )
            }
        }
        if (section == "Backup") TiledBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                 SettingsGroupHeader("Backup", "Ekspor dan impor pengaturan JSON"); Label("6. Backup / restore (JSON)", bold = true)
                Label(
                    "Exports pinned favorites, hidden apps, dock, renames and " +
                        "launch counts to a JSON file you choose.",
                    color = TextDim
                )
                if (backupMessage.isNotEmpty()) Label(backupMessage, color = Accent)
                ActionButton("Export backup JSON") {
                    exportLauncher.launch("sweet-launcher-backup.json")
                }
                ActionButton("Restore backup JSON") {
                    importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
            }
        }
        if (section == "Keamanan") PinSetupCard()
        if (section == "Homescreen") TiledBox(Modifier.fillMaxWidth()) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Label("7. Wallpaper", bold = true); Label("Default is the built-in SweetLauncher forest sunlight wallpaper, drawn in code - it is the background when no system wallpaper is set. You can switch to your system wallpaper, or pick any image from your gallery.", color = TextDim); if (wallpaperMessage.isNotEmpty()) Label(wallpaperMessage, color = Accent); ActionButton("Use default forest wallpaper") { setWallpaperMode(context, "forest"); wallpaperMessage = "Default forest wallpaper set." }; ActionButton("Use system wallpaper") { setWallpaperMode(context, "system"); wallpaperMessage = "System wallpaper will show through." }; ActionButton("Choose wallpaper from gallery") { galleryLauncher.launch(arrayOf("image/*")) } } }; if (section == "Homescreen") TiledBox(Modifier.fillMaxWidth()) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Label("8. Look and layout", bold = true); Label("Theme colors, icon pack and shape, grid size, dock labels, and one-hand mode. Drag after long-press to reorder dock/favorites; long-press an app to add it to a folder.", color = TextDim); Label("Preview ikon saat ini", bold = true); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { store.dock.take(4).forEach { pkg -> AppIcon(AppEntry(pkg.substringAfterLast('.'), pkg, ""), 44) }; if (store.dock.isEmpty()) Label("Dock kosong", color = TextDim) }; if (wallpaperMessage.isNotEmpty()) Label(wallpaperMessage, color = Accent, bold = true); val sp = context.getSharedPreferences("sweet_launcher", 0); val themeNames = listOf("Hyprland blue/purple","Forest green","Sunset","Ocean","Mono","Tokyo Night","Catppuccin","Gruvbox","Nord","Rose Pine","Kanagawa","Everforest"); ActionButton("Theme: " + themeNames.getOrElse(sp.getInt("theme_index",0)){"Custom"} + "  (tap to change)") { wallpaperMessage = cycleTheme(context); settingsRevision++ }; ActionButton("Theme colors from gallery wallpaper") { wallpaperMessage = themeFromWallpaper(context) }; ActionButton("Icon shape: " + (sp.getString("icon_shape","rounded") ?: "rounded")) { wallpaperMessage = cycleIconShape(context); settingsRevision++ }; ActionButton("Icon pack: " + (sp.getString("icon_pack", null) ?: "system")) { wallpaperMessage = cycleIconPack(context); settingsRevision++ }; ActionButton("Grid: " + gridColumns(context) + " columns") { wallpaperMessage = cycleGridColumns(context); settingsRevision++ }; ActionButton("Dock labels: " + if (sp.getBoolean("dock_labels", true)) "shown" else "hidden") { wallpaperMessage = toggleDockLabels(context); settingsRevision++ }; ActionButton("One-hand: " + if (sp.getBoolean("one_hand", false)) "on" else "off") { wallpaperMessage = toggleOneHandMode(context); settingsRevision++ }; ActionButton("Swipe down: " + (sp.getString("gesture_down","notifications") ?: "notifications")) { val prefs = context.getSharedPreferences("sweet_launcher", 0); val cur = prefs.getString("gesture_down", "notifications"); val next = when (cur) { "notifications" -> "drawer"; "drawer" -> "none"; else -> "notifications" }; prefs.edit().putString("gesture_down", next).apply(); wallpaperMessage = "Swipe down: " + next }; ActionButton("Double-tap lock: " + if (sp.getBoolean("gesture_double_tap_lock", true)) "on" else "off") { val prefs = context.getSharedPreferences("sweet_launcher", 0); val next = !prefs.getBoolean("gesture_double_tap_lock", true); prefs.edit().putBoolean("gesture_double_tap_lock", next).apply(); wallpaperMessage = "Double-tap lock: " + if (next) "on" else "off" }; ActionButton("Icon size: " + sp.getFloat("icon_scale", 1f)) { val prefs = context.getSharedPreferences("sweet_launcher", 0); val cur = prefs.getFloat("icon_scale", 1f); val next = when { cur < 0.95f -> 1f; cur < 1.1f -> 1.18f; else -> 0.85f }; prefs.edit().putFloat("icon_scale", next).apply(); wallpaperMessage = "Icon scale: " + next }; ActionButton(if (UiPrefs.lockLayout) "Unlock layout" else "Lock layout") { UiPrefs.lockLayout = !UiPrefs.lockLayout; UiPrefs.save(context); wallpaperMessage = "Layout " + if (UiPrefs.lockLayout) "locked" else "unlocked" }; ActionButton("Card opacity: " + (UiPrefs.cardAlpha * 100).toInt() + "%") { UiPrefs.cardAlpha = if (UiPrefs.cardAlpha > 0.9f) 0.78f else if (UiPrefs.cardAlpha > 0.7f) 0.62f else 0.96f; UiPrefs.save(context); wallpaperMessage = "Card opacity " + (UiPrefs.cardAlpha * 100).toInt() + "%" }; ActionButton("Workspace name: " + UiPrefs.workspaceName(context, WorkspaceState.page)) { val names = listOf("home", "work", "media", "dev", "play"); val cur = UiPrefs.workspaceName(context, WorkspaceState.page); val next = names[(names.indexOf(cur) + 1).mod(names.size)]; context.getSharedPreferences("sweet_launcher", 0).edit().putString("workspace_name_" + WorkspaceState.page, next).apply(); wallpaperMessage = "Workspace: " + next } } }; if (section == "Homescreen") TiledBox(Modifier.fillMaxWidth()) { WorkspaceCardsSettings(store) }; ActionButton("Continue to SweetLauncher") { onDone() }
        Spacer(Modifier.height(24.dp))
    }
}


// ---------------------------------------------------------------------------
// Home screen: workspace (your pinned apps), dock, gestures
// ---------------------------------------------------------------------------

@Composable
fun SweetLauncherApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE) }
    val store = remember { LauncherStore(prefs) }
    var setupDone by remember { mutableStateOf(prefs.getBoolean("setup_done", false)) }
    if (!setupDone) {
        SetupScreen(store, onDone = {
            prefs.edit().putBoolean("setup_done", true).apply()
            setupDone = true
        })
    } else {
        LaunchedEffect(Unit) { AppLock.load(context); CardSizes.load(context) }; Box(Modifier.fillMaxSize()) { HomeScreen(store, onOpenSetup = { setupDone = false }); PinPopup() }
    }
}

@Composable
private fun HomeScreen(store: LauncherStore, onOpenSetup: () -> Unit) {
    val context = LocalContext.current
    var packageRevision by remember { mutableStateOf(0) }
    DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: Intent?) { packageRevision++; IconCache.invalidate() }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        context.registerReceiver(receiver, filter)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    val apps by produceState(initialValue = emptyList<AppEntry>(), packageRevision) { value = loadApps(context) }
    var drawerOpen by remember { mutableStateOf(false) }; var drawerDrag by remember { mutableStateOf<Float>(0f) }; var downDrag by remember { mutableStateOf<Float>(0f) }
    var menuApp by remember { mutableStateOf<AppEntry?>(null) }
    var revision by remember { mutableStateOf(0) }
    val renames = remember(revision) { store.renames }
    val workspacePage = WorkspaceState.page; val pinnedApps = remember(apps, revision, workspacePage) {
        store.pinnedFor(workspacePage).filter { it !in store.hidden }.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
    }
    val dockApps = remember(apps, revision) {
        val chosen = store.dock.filter { it !in store.hidden }.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
        if (chosen.isNotEmpty() || store.dockInitialized()) chosen else apps.take(4)
    }
    LaunchedEffect(drawerOpen, menuApp) { applyImmersive(context as ComponentActivity); delay(350); applyImmersive(context as ComponentActivity) }; BackHandler(enabled = EditModeState.active && !drawerOpen && menuApp == null) { EditModeState.active = false }
    BackHandler(enabled = drawerOpen || menuApp != null) {
        menuApp = null; applyImmersive(context as ComponentActivity)
        drawerOpen = false; applyImmersive(context as ComponentActivity)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pinchToSetup(!drawerOpen) { EditModeState.active = false; onOpenSetup() }
            .workspaceSwipe(!drawerOpen, { WorkspaceState.page = (WorkspaceState.page + 1).coerceAtMost(WorkspaceConfig.count(context)) }, { WorkspaceState.page = (WorkspaceState.page - 1).coerceAtLeast(1) })
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { if (!drawerOpen && context.getSharedPreferences("sweet_launcher", 0).getBoolean("gesture_double_tap_lock", true)) lockScreen(context) }, onLongPress = { if (!drawerOpen && !UiPrefs.lockLayout) EditModeState.active = true })
            }
            .swipeUpDown(!drawerOpen, { drawerOpen = true }, { if (!drawerOpen) when (context.getSharedPreferences("sweet_launcher", 0).getString("gesture_down", "notifications")) { "drawer" -> drawerOpen = true; "none" -> {}; else -> expandNotifications(context) } })
    ) {
        WallpaperBackground()
        if (!drawerOpen) {
            val spec = LocalAdaptiveSpec.current; androidx.compose.runtime.LaunchedEffect(Unit) { UiPrefs.load(context) }
            Column(
                modifier = Modifier.fillMaxSize().statusBarsPadding()
                    .padding(horizontal = spec.pagePadding, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isOneHandMode(context)) Spacer(Modifier.weight(0.18f))
                Box(Modifier.enterAnim(0)) { HyprlandBar(onOpenSetup) }
Spacer(Modifier.weight(0.35f))
                val wsRevision = WorkspaceConfig.revision
                val wsCards = remember(workspacePage, wsRevision) { WorkspaceConfig.cards(context, workspacePage) }
                if (wsCards.any { it != "widget" }) {
                    ResizableCard("media_" + workspacePage, Modifier.enterAnim(70).fillMaxWidth().heightIn(min = 132.dp)) { androidx.compose.runtime.CompositionLocalProvider(LocalTypingEnabled provides true) { TwoColumnCards(apps.size, wsCards) }
                    }
                }
Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if ("widget" in wsCards) {
                        Column(Modifier.weight(1f)) { ResizableCard("widget_" + workspacePage, Modifier.enterAnim(140).fillMaxWidth()) { Box(Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState())) { WidgetSection(workspacePage) } } }
                    }
                    Column(Modifier.weight(1f).enterAnim(210)) { Workspace(apps = pinnedApps, renames = renames, store = store, onLongPress = { menuApp = it }, onChanged = { revision++ }) }
                }
                FolderSection(apps, renames, store) { menuApp = it }
                Spacer(Modifier.weight(0.65f))
Box(Modifier.enterAnim(280)) { AllAppsButton { drawerOpen = true } }; if (EditModeState.active) EditModeBar(onSetup = { EditModeState.active = false; onOpenSetup() }, onDone = { EditModeState.active = false })
                Box(Modifier.enterAnim(350)) { SmallDock(dockApps, renames, store, onLongPress = { menuApp = it }) }
                Spacer(Modifier.height(8.dp))
            }
        }

        AnimatedVisibility(
            visible = drawerOpen,
            enter = slideInVertically(softSpring()) { it / 3 } + fadeIn(tween(280)),
            exit = slideOutVertically(softSpring()) { it / 3 } + fadeOut(tween(220))
        ) {
            AppDrawer(
                apps = apps,
                store = store,
                revision = revision,
                onClose = { drawerOpen = false },
                onLongPress = { menuApp = it }
            )
        }

        val selected = menuApp
        if (selected != null) {
            AppMenu(
                app = selected,
                store = store,
                renames = renames,
                onChanged = { revision++ },
                onClose = { menuApp = null }
            )
        }
    }
}

@Composable
private fun Workspace(
    apps: List<AppEntry>,
    renames: Map<String, String>,
    store: LauncherStore,
    onLongPress: (AppEntry) -> Unit, showLabel: Boolean = true, onMove: (Int) -> Unit = {}, onChanged: () -> Unit = {}
) {
    ResizableCard("workspace", Modifier.fillMaxWidth()) { TiledBox(Modifier.fillMaxWidth().heightIn(max = 340.dp)) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val context = LocalContext.current; 
            if (apps.isEmpty()) {
                Label(
                    "Workspace " + WorkspaceState.page + " is empty. Long-press any app in the drawer and pin it " +
                        "to this workspace.",
                    color = TextDim
                )
            } else {
                apps.chunked(gridColumns(context).coerceIn(3, 5)).forEach { rowApps ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowApps.forEach { app ->
                            AppTile(app, renames, store, Modifier.weight(1f), onLongPress, showLabel = true, onMove = { dir -> if (!UiPrefs.lockLayout) { store.moveApp(app.packageName, dir); onChanged() } })
                        }
                        repeat((gridColumns(context) - rowApps.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f).aspectRatio(1f)) }
                    }
                }
            }
        }
    }
}

} @Composable
private fun Dock(
    apps: List<AppEntry>,
    renames: Map<String, String>,
    store: LauncherStore,
    onLongPress: (AppEntry) -> Unit, showLabel: Boolean = true, onMove: (Int) -> Unit = {}
) {
    TiledBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                apps.take(4).forEach { app ->
                    AppTile(app, renames, store, Modifier.weight(1f), onLongPress, showLabel = true, onMove = { dir -> if (!UiPrefs.lockLayout) { store.moveApp(app.packageName, dir) } })
                }
                repeat((4 - apps.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f).aspectRatio(1f)) }
            }
        }
    }
}

/** Long-press menu: pin, hide, rename, dock, app info. */
@Composable
private fun AppMenu(
    app: AppEntry,
    store: LauncherStore,
    renames: Map<String, String>,
    onChanged: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var name by remember(app.packageName) { mutableStateOf(renames[app.packageName] ?: app.label) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xAA000000))
            .clickable { onClose() }
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Panel.copy(alpha = 0.94f))
                .border(2.dp, Border, RoundedCornerShape(14.dp))
                .clickable { }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box { AppIcon(app, 36); LockBadge(app, Modifier.align(Alignment.TopEnd)) }
                Column {
                    Label(renames[app.packageName] ?: app.label, size = 18, bold = true)
                    Label(app.packageName, color = TextDim, size = 11)
                }
            }
            Label("Rename", color = Accent, bold = true)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(2.dp))
                    .background(PanelSoft)
                    .border(1.dp, Border, RoundedCornerShape(2.dp))
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            ) {
                BasicTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    textStyle = TextStyle(color = TextMain, fontSize = 16.sp, fontFamily = FontFamily.Monospace),
                    cursorBrush = SolidColor(Accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            ActionButton("Save name") {
                store.rename(app.packageName, name)
                onChanged()
                onClose()
            }
            ActionButton(if (app.packageName in store.pinned) "Unpin from workspace" else "Pin to workspace " + WorkspaceState.page) {
                store.togglePinned(app.packageName, WorkspaceState.page)
                onChanged()
                onClose()
            }
            ActionButton(if (app.packageName in store.dock) "Remove from dock" else "Put in dock (replaces oldest if full)") {
                if (app.packageName in store.dock) store.removeFromDock(app.packageName)
                else store.addToDock(app.packageName)
                onChanged()
                onClose()
            }
            ActionButton(if (app.packageName in store.hidden) "Unhide app" else "Hide app") {
                store.toggleHidden(app.packageName)
                onChanged()
                onClose()
            }
            ActionButton(if (AppLock.isLocked(app)) "🔓 Buka kunci aplikasi" else "🔒 Kunci aplikasi") { AppLock.toggle(context, app); onChanged(); onClose() }
FolderMenuSection(app.packageName) { onChanged() }
            ActionButton("Move left (dock/favorites)") { store.moveApp(app.packageName, -1); onChanged() }; ActionButton("Move right (dock/favorites)") { store.moveApp(app.packageName, 1); onChanged() }; ActionButton("App info") {
                openAppInfo(context, app)
                onClose()
            }
            ActionButton("Close") { onClose() }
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
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            .clip(RoundedCornerShape(2.dp))
            .background(Panel.copy(alpha = 0.94f))
            .border(1.dp, if (active) Border else TextDim, RoundedCornerShape(2.dp))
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
                    else "Grant notification access for media + badges.",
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


// ---------------------------------------------------------------------------
// App drawer: frequency-ranked, then Smart-Launcher-style letter sections
// ---------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(
    app: AppEntry,
    renames: Map<String, String>,
    store: LauncherStore,
    modifier: Modifier,
    onLongPress: (AppEntry) -> Unit, showLabel: Boolean = true, onMove: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    Box(
        modifier = modifier.aspectRatio(1f).clip(RoundedCornerShape(2.dp))
            .background(Panel.copy(alpha = 0.94f))
            .border(1.dp, Border, RoundedCornerShape(2.dp))
            .dragReorder(onMove).softPress(
                { launchApp(context, store, app) },
                { onLongPress(app) }
            )
            .padding(4.dp), contentAlignment = Alignment.Center) { Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box { AppIcon(app, 36); LockBadge(app, Modifier.align(Alignment.TopEnd)) }
            Spacer(Modifier.height(6.dp))
            if (showLabel) Label(renames[app.packageName] ?: app.label, size = 10)
        }
    }
}

@Composable
fun AppIcon(app: AppEntry, sizeDp: Int) {
    val context = LocalContext.current
    val scaledSize = (sizeDp * context.getSharedPreferences("sweet_launcher", 0).getFloat("icon_scale", 1f)).toInt()
    val badges by MediaNotificationListener.badges.collectAsState()
    val generation by IconCache.generation.collectAsState()
    val icon by produceState<ImageBitmap?>(initialValue = null, app.packageName, generation) {
        value = IconCache.load(context, app)
    }
    Box(modifier = Modifier.size(scaledSize.dp)) {
        val bitmap = icon
        if (bitmap != null) {
            Image(bitmap = bitmap, contentDescription = app.label, modifier = Modifier.size(scaledSize.dp).clip(iconShape(context)))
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
        val badge = badges[app.packageName] ?: 0
        if (badge > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 6.dp, y = (-6).dp)
                    .clip(CircleShape)
                    .background(Bad)
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) { Label(if (badge > 99) "99+" else badge.toString(), color = Color.Black, size = 10, bold = true) }
        }
    }
}

@Composable
private fun AppDrawer(
    apps: List<AppEntry>,
    store: LauncherStore,
    revision: Int,
    onClose: () -> Unit,
    onLongPress: (AppEntry) -> Unit, showLabel: Boolean = true, onMove: (Int) -> Unit = {}
) {
    var query by remember { mutableStateOf("") }; val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }; LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }
    var showHidden by remember { mutableStateOf(false) }
    var category by remember { mutableStateOf<Int?>(null) }
    val counts = remember(revision) { store.counts }
    val hidden = remember(revision) { store.hidden.toSet() }
    val renames = remember(revision) { store.renames }
    fun display(app: AppEntry) = renames[app.packageName] ?: app.label
    val visible = remember(apps, hidden, showHidden, category) {
        apps.filter { (showHidden || it.packageName !in hidden) && (category == null || it.category == category) }
    }
    val filtered = remember(visible, query, counts, renames) {
        val matched = if (query.isBlank()) visible else visible.filter {
            display(it).contains(query, ignoreCase = true) ||
                it.label.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
        // Search results are ranked by launch frequency first.
        if (query.isBlank()) matched
        else matched.sortedWith(
            compareByDescending<AppEntry> { counts[it.packageName] ?: 0 }
                .thenBy { display(it).lowercase(Locale.getDefault()) }
        )
    }
    val frequent = remember(filtered, counts, query) {
        if (query.isNotBlank()) emptyList()
        else filtered.filter { (counts[it.packageName] ?: 0) > 0 }
            .sortedByDescending { counts[it.packageName] ?: 0 }
            .take(10)
    }
    val sections = remember(filtered, renames) {
        filtered.groupBy {
            val first = display(it).firstOrNull()?.uppercaseChar() ?: '#'
            if (first.isLetter()) first else '#'
        }.toSortedMap()
    }; val context = LocalContext.current; val listState = rememberLazyListState(); val scope = rememberCoroutineScope(); var selectedLetter by remember { mutableStateOf<String?>(null) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF511111B))
            .statusBarsPadding().padding(top = 6.dp)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Label("apps", size = 18, bold = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton(if (showHidden) "hide hidden" else "show hidden") {
                    if (showHidden) showHidden = false
                    else if (!AppLock.request(AppEntry("Hidden apps", "", "")) { showHidden = true }) showHidden = true
                }
                SmallButton("close") { onClose() }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(2.dp))
                .background(PanelSoft)
                .border(1.dp, Border, RoundedCornerShape(2.dp))
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            if (query.isEmpty()) Label("Search", color = TextDim)
            BasicTextField(
                value = query, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { filtered.firstOrNull()?.let { launchApp(context, store, it); onClose() } }, onDone = { filtered.firstOrNull()?.let { launchApp(context, store, it); onClose() } }),
                onValueChange = { query = it },
                singleLine = true,
                textStyle = TextStyle(color = TextMain, fontSize = 16.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(Accent),
                modifier = Modifier.fillMaxWidth().focusRequester(searchFocus)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf<Pair<String, Int?>>("all" to null, "social" to 4, "game" to 0, "media" to 2, "prod" to 7).forEach { (name, cat) ->
                SmallButton(if (category == cat) "*$name" else name) { category = cat }
            }
        }
        DrawerExtras(query); 
        Box(Modifier.weight(1f)) { LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(end = 28.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (frequent.isNotEmpty()) {
                item(key = "header-frequent") {
                    Label("* frequent", color = Good, size = 15, bold = true)
                }
                items(frequent, key = { "freq-" + it.packageName }) { app ->
                    Box(softItem()) { AppRow(app, renames, store, counts[app.packageName] ?: 0, onLongPress) }
                }
            }
            if (query.isNotBlank()) {
                items(filtered, key = { it.packageName }) { app ->
                    Box(softItem()) { AppRow(app, renames, store, counts[app.packageName] ?: 0, onLongPress) }
                }
            } else {
                sections.forEach { (letter, sectionApps) ->
                    item(key = "header-$letter") {
                        Label(letter.toString(), color = Accent, size = 15, bold = true)
                    }
                    items(sectionApps, key = { it.packageName }) { app ->
                        Box(softItem()) { AppRow(app, renames, store, counts[app.packageName] ?: 0, onLongPress) }
                    }
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }; if (query.isBlank()) LetterRail(letters = sections.keys.map { it.toString() }, selected = selectedLetter, onSelect = { letter -> selectedLetter = letter; val idx = (if (frequent.isNotEmpty()) 1 + frequent.size else 0) + sections.entries.takeWhile { it.key.toString() < letter }.sumOf { 1 + it.value.size }; scope.launch { listState.animateScrollToItem(idx) } }, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) } } }

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, Accent, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) { Label(text, color = Accent, size = 12, bold = true) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppRow(
    app: AppEntry,
    renames: Map<String, String>,
    store: LauncherStore,
    launchCount: Int,
    onLongPress: (AppEntry) -> Unit, showLabel: Boolean = true, onMove: (Int) -> Unit = {},
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)).background(PanelSoft)
            .dragReorder(onMove).softPress({ launchApp(context, store, app) }, { onLongPress(app) })
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box { AppIcon(app, 32); LockBadge(app, Modifier.align(Alignment.TopEnd)) }
        if (showLabel) {
            Box(Modifier.weight(1f)) { Label(renames[app.packageName] ?: app.label, size = 15) }
        } else {
            Spacer(Modifier.weight(1f).aspectRatio(1f))
        }
    }
}
