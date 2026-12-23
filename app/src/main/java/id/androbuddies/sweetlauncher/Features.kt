package id.androbuddies.sweetlauncher

import android.Manifest
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private fun featurePrefs(context: Context) =
    context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE)

// ---------------------------------------------------------------------------
// Theme colors (from wallpaper or presets)
// ---------------------------------------------------------------------------

object ThemeState {
    var border by mutableStateOf(Color(0xFF89B4FA))
    var accent by mutableStateOf(Color(0xFFCBA6F7))
}

fun initTheme(context: Context) {
    val prefs = featurePrefs(context)
    val border = prefs.getInt("theme_border", 0)
    val accent = prefs.getInt("theme_accent", 0)
    if (border != 0) ThemeState.border = Color(border)
    if (accent != 0) ThemeState.accent = Color(accent)
}

private fun applyTheme(context: Context, border: Color, accent: Color) {
    ThemeState.border = border
    ThemeState.accent = accent
    featurePrefs(context).edit()
        .putInt("theme_border", border.toArgb())
        .putInt("theme_accent", accent.toArgb())
        .apply()
}

/** Cycle preset themes; returns a label for setup feedback. */
fun cycleTheme(context: Context): String {
    val presets = listOf(
        Triple("Hyprland blue/purple", Color(0xFF89B4FA), Color(0xFFCBA6F7)),
        Triple("Forest green", Color(0xFF7BC47F), Color(0xFFD8F3A5)),
        Triple("Sunset", Color(0xFFFFB86B), Color(0xFFFF8FA3)),
        Triple("Ocean", Color(0xFF4CC9F0), Color(0xFF90E0EF)),
        Triple("Mono", Color(0xFFCDD6F4), Color(0xFFFFFFFF)),
        Triple("Tokyo Night", Color(0xFF7AA2F7), Color(0xFFBB9AF7)),
        Triple("Catppuccin", Color(0xFF89B4FA), Color(0xFFF5C2E7)),
        Triple("Gruvbox", Color(0xFFD79921), Color(0xFFB8BB26)),
        Triple("Nord", Color(0xFF88C0D0), Color(0xFF81A1C1)),
        Triple("Rose Pine", Color(0xFFEBBCBA), Color(0xFF9CCFD8)),
        Triple("Kanagawa", Color(0xFF7E9CD8), Color(0xFF98BB6C)),
        Triple("Everforest", Color(0xFFA7C080), Color(0xFFDBBC7F))
    )
    val prefs = featurePrefs(context)
    val next = (prefs.getInt("theme_index", 0) + 1) % presets.size
    prefs.edit().putInt("theme_index", next).apply()
    val preset = presets[next]
    applyTheme(context, preset.second, preset.third)
    return "Theme: " + preset.first
}

/** Derive theme colors from the chosen gallery wallpaper (average color). */
fun themeFromWallpaper(context: Context): String {
    val uriText = featurePrefs(context).getString("wallpaper_uri", null)
        ?: return "Pick a gallery wallpaper first, then use its colors."
    return runCatching {
        val options = BitmapFactory.Options().apply { inSampleSize = 16 }
        val bitmap = context.contentResolver.openInputStream(Uri.parse(uriText))?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return "Could not read the gallery wallpaper."
        var r = 0L; var g = 0L; var b = 0L; var count = 0L
        var x = 0
        while (x < bitmap.width) {
            var y = 0
            while (y < bitmap.height) {
                val pixel = bitmap.getPixel(x, y)
                r += android.graphics.Color.red(pixel)
                g += android.graphics.Color.green(pixel)
                b += android.graphics.Color.blue(pixel)
                count++
                y += 4
            }
            x += 4
        }
        if (count == 0L) return "Could not read the gallery wallpaper."
        fun lighten(v: Long): Int = ((v / count) * 0.45f + 140f).toInt().coerceIn(0, 255)
        val accent = Color(lighten(r), lighten(g), lighten(b))
        applyTheme(context, accent, Color.White)
        "Theme colors taken from your wallpaper."
    }.getOrDefault("Could not read the gallery wallpaper.")
}

// ---------------------------------------------------------------------------
// Icon shape + icon packs
// ---------------------------------------------------------------------------

fun iconShape(context: Context): Shape =
    when (featurePrefs(context).getString("icon_shape", "rounded")) {
        "circle" -> CircleShape
        "squircle" -> RoundedCornerShape(35)
        "square" -> RectangleShape
        else -> RoundedCornerShape(22)
    }

fun cycleIconShape(context: Context): String {
    val shapes = listOf("rounded", "circle", "squircle", "square")
    val prefs = featurePrefs(context)
    val current = prefs.getString("icon_shape", "rounded") ?: "rounded"
    val next = shapes[(shapes.indexOf(current) + 1).mod(shapes.size)]
    prefs.edit().putString("icon_shape", next).apply()
    return "Icon shape: $next (reopen launcher to apply everywhere)"
}

fun detectedIconPacks(context: Context): List<Pair<String, String>> {
    val pm = context.packageManager
    val actions = listOf(
        "org.adw.launcher.THEMES",
        "com.gau.go.launcherex.theme",
        "com.dlto.atom.launcher.THEME"
    )
    val found = linkedMapOf<String, String>()
    for (action in actions) {
        runCatching {
            pm.queryIntentActivities(Intent(action), PackageManager.MATCH_ALL)
                .forEach { found[it.activityInfo.packageName] = it.loadLabel(pm).toString() }
        }
    }
    return found.entries.map { it.key to it.value }
}

fun cycleIconPack(context: Context): String {
    val packs = detectedIconPacks(context)
    val prefs = featurePrefs(context)
    if (packs.isEmpty()) {
        prefs.edit().remove("icon_pack").apply(); IconCache.invalidate()
        return "No icon pack found on this device; using system icons."
    }
    val current = prefs.getString("icon_pack", null)
    val index = packs.indexOfFirst { it.first == current }
    return if (index == packs.lastIndex) {
        prefs.edit().remove("icon_pack").apply(); IconCache.invalidate()
        "Icon pack: none (system icons)"
    } else {
        val next = packs[index + 1]
        prefs.edit().putString("icon_pack", next.first).apply(); IconCache.invalidate()
        "Icon pack: " + next.second
    }
}

/** Best-effort icon-pack drawable lookup by common resource naming. */
fun loadIconPackDrawable(context: Context, app: AppEntry): Drawable? { IconPackEngine.drawable(context, app)?.let { return it }
    val pack = featurePrefs(context).getString("icon_pack", null) ?: return null
    return runCatching {
        val resources = context.packageManager.getResourcesForApplication(pack)
        val candidates = listOf(
            app.packageName.replace('.', '_'),
            (app.packageName + "_" + app.className).replace('.', '_').replace('/', '_'),
            app.label.lowercase().replace(' ', '_').replace("-", "_")
        )
        for (name in candidates) {
            val id = resources.getIdentifier(name, "drawable", pack)
            if (id != 0) {
                @Suppress("DEPRECATION")
                return resources.getDrawable(id)
            }
        }
        null
    }.getOrNull()
}

// ---------------------------------------------------------------------------
// Grid / dock labels / one-hand settings
// ---------------------------------------------------------------------------

fun gridColumns(context: Context): Int =
    if (featurePrefs(context).contains("grid_columns")) featurePrefs(context).getInt("grid_columns", 4).coerceIn(3, 8) else (context.resources.configuration.smallestScreenWidthDp / 90).coerceIn(3, 8)

fun cycleGridColumns(context: Context): String {
    val next = when (gridColumns(context)) { 3 -> 4; 4 -> 5; else -> 3 }
    featurePrefs(context).edit().putInt("grid_columns", next).apply()
    return "Workspace grid: $next columns"
}

fun dockLabelsVisible(context: Context): Boolean =
    featurePrefs(context).getBoolean("dock_labels", true)

fun toggleDockLabels(context: Context): String {
    val next = !dockLabelsVisible(context)
    featurePrefs(context).edit().putBoolean("dock_labels", next).apply()
    return if (next) "Dock labels: shown" else "Dock labels: hidden"
}

fun isOneHandMode(context: Context): Boolean =
    featurePrefs(context).getBoolean("one_hand", false)

fun toggleOneHandMode(context: Context): String {
    val next = !isOneHandMode(context)
    featurePrefs(context).edit().putBoolean("one_hand", next).apply()
    return if (next) "One-hand mode: on (content shifted down)" else "One-hand mode: off"
}

/** Long-press drag left/right to reorder dock/favorites. */
fun Modifier.dragReorder(onMove: (Int) -> Unit): Modifier = composed {
    var offsetX by remember { mutableStateOf(0f) }
    graphicsLayer { translationX = offsetX.coerceIn(-90f, 90f) }
        .pointerInput(onMove) {
            detectDragGesturesAfterLongPress(
                onDragEnd = { offsetX = 0f },
                onDragCancel = { offsetX = 0f }
            ) { change, dragAmount ->
                change.consume()
                offsetX += dragAmount.x
                if (offsetX > 80f) { onMove(1); offsetX = 0f }
                if (offsetX < -80f) { onMove(-1); offsetX = 0f }
            }
        }
}

// ---------------------------------------------------------------------------
// Folders (workspace + dock apps can be grouped; long-press menu adds)
// ---------------------------------------------------------------------------

private fun foldersJson(context: Context): JSONObject = runCatching {
    JSONObject(featurePrefs(context).getString("folders", "{}") ?: "{}")
}.getOrDefault(JSONObject())

fun addToFolder(context: Context, packageName: String, folder: String = "Folder") {
    val root = foldersJson(context)
    val array = root.optJSONArray(folder) ?: JSONArray()
    val existing = (0 until array.length()).map { array.optString(it) }
    if (packageName !in existing) array.put(packageName)
    root.put(folder, array)
    featurePrefs(context).edit().putString("folders", root.toString()).apply()
}

fun removeFromFolders(context: Context, packageName: String) {
    val root = foldersJson(context)
    root.keys().asSequence().toList().forEach { name ->
        val array = root.optJSONArray(name) ?: JSONArray()
        val kept = (0 until array.length()).map { array.optString(it) }
            .filter { it != packageName }
        root.put(name, JSONArray(kept))
    }
    featurePrefs(context).edit().putString("folders", root.toString()).apply()
}

private fun folderMap(context: Context): Map<String, List<String>> {
    val root = foldersJson(context)
    return root.keys().asSequence().associateWith { name ->
        val array = root.optJSONArray(name) ?: JSONArray()
        (0 until array.length()).map { array.optString(it) }
    }.filterValues { it.isNotEmpty() }
}

@Composable
private fun FeatureLabel(text: String, color: Color = Color(0xFFCDD6F4), size: Int = 14, bold: Boolean = false) {
    BasicText(
        text = text,
        style = TextStyle(
            color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal
        ),
        maxLines = 2
    )
}

@Composable
fun FolderSection(
    apps: List<AppEntry>,
    renames: Map<String, String>,
    store: LauncherStore,
    onLongPress: (AppEntry) -> Unit
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf<String?>(null) }
    val widgetIds = listOf(1); val folders = remember(apps) { folderMap(context) }
    if (folders.isEmpty()) return
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (widgetIds.isEmpty()) Color.Transparent else Color(0xF511111B)).border(if (widgetIds.isEmpty()) 0.dp else 2.dp, ThemeState.border, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FeatureLabel("folders", color = ThemeState.accent, bold = true)
        folders.forEach { (name, packages) ->
            val folderApps = packages.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(Color(0x991E1E2E))
                    .clickable { expanded = if (expanded == name) null else name }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                FeatureLabel("$name (${folderApps.size})", bold = true)
                FeatureLabel(if (expanded == name) "v" else ">", color = ThemeState.accent, bold = true)
            }
            if (expanded == name) {
                folderApps.chunked(4).forEach { rowApps ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowApps.forEach { app ->
                            MiniAppTile(app, renames, store, Modifier.weight(1f), onLongPress)
                        }
                        repeat((4 - rowApps.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniAppTile(
    app: AppEntry,
    renames: Map<String, String>,
    store: LauncherStore,
    modifier: Modifier,
    onLongPress: (AppEntry) -> Unit
) {
    val context = LocalContext.current
    val generation by IconCache.generation.collectAsState()
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, app.packageName, generation) {
        value = IconCache.load(context, app)
    }
    Box(
        modifier = modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xF511111B))
            .border(1.dp, ThemeState.border, RoundedCornerShape(12.dp))
            .softPress(
                onClick = { AppLock.launch(context, store, app) }, onLongClick = { onLongPress(app) }
            )
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val bitmap = icon
            if (bitmap != null) {
                Image(bitmap, app.label, Modifier.size(40.dp).clip(iconShape(context)))
            } else {
                Box(Modifier.size(40.dp).clip(iconShape(context)).background(Color(0x991E1E2E)), Alignment.Center) {
                    FeatureLabel(app.label.take(1), color = ThemeState.accent, bold = true)
                }
            }
            Spacer(Modifier.height(6.dp))
            FeatureLabel(renames[app.packageName] ?: app.label, size = 11) }; LockBadge(app, Modifier.align(Alignment.TopEnd)) }
}


// ---------------------------------------------------------------------------
// Real Android app widgets in the workspace (AppWidgetHost)
// ---------------------------------------------------------------------------

@Composable
fun WidgetSection() {
    val context = LocalContext.current
    val prefs = remember { featurePrefs(context) }
    val host = remember { AppWidgetHost(context.applicationContext, 1024) }
    val manager = remember { AppWidgetManager.getInstance(context) }
    var widgetIds by remember {
        mutableStateOf(
            (prefs.getString("widget_ids", "") ?: "")
                .split(',').mapNotNull { it.toIntOrNull() }
        )
    }
    var pendingId by remember { mutableStateOf(-1) }
    fun saveIds(ids: List<Int>) {
        widgetIds = ids
        prefs.edit().putString("widget_ids", ids.joinToString(",")).apply()
    }
    val bindLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (pendingId != -1 && manager.getAppWidgetInfo(pendingId) != null) {
            saveIds((widgetIds + pendingId).distinct())
        }
        pendingId = -1
    }
    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val id = pendingId
        if (id == -1) return@rememberLauncherForActivityResult
        val info = manager.getAppWidgetInfo(id)
        when {
            info == null -> { host.deleteAppWidgetId(id); pendingId = -1 }
            manager.bindAppWidgetIdIfAllowed(id, info.provider) -> {
                saveIds((widgetIds + id).distinct()); pendingId = -1
            }
            else -> {
                val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                }
                runCatching { bindLauncher.launch(intent) }
                    .onFailure { host.deleteAppWidgetId(id); pendingId = -1 }
            }
        }
    }
    DisposableEffect(host) {
        runCatching { host.startListening() }
        onDispose { runCatching { host.stopListening() } }
    }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (widgetIds.isEmpty()) Color.Transparent else Color(0xF511111B)).border(if (widgetIds.isEmpty()) 0.dp else 2.dp, ThemeState.border, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FeatureLabel("widgets", color = ThemeState.accent, bold = true)
            Box(
                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                    .border(1.dp, ThemeState.accent, RoundedCornerShape(8.dp))
                    .clickable {
                        val id = host.allocateAppWidgetId()
                        pendingId = id
                        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_PICK).apply {
                            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                        }
                        runCatching { pickLauncher.launch(intent) }
                            .onFailure { host.deleteAppWidgetId(id); pendingId = -1 }
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) { FeatureLabel("+ add widget", color = ThemeState.accent, size = 12, bold = true) }
        }
        if (widgetIds.isEmpty()) {
            Spacer(Modifier.height(0.dp)); if (false) FeatureLabel("", color = Color(0xFFA6ADC8))
        }
        widgetIds.forEach { id ->
            val info = remember(id) { manager.getAppWidgetInfo(id) }
            if (info == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FeatureLabel("Widget unavailable", color = Color(0xFFA6ADC8))
                    if (EditModeState.active) Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable { runCatching { host.deleteAppWidgetId(id) }; saveIds(widgetIds - id) }.padding(horizontal = 8.dp, vertical = 4.dp)) { FeatureLabel("remove", color = Color(0xFFF38BA8), bold = true) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AndroidView(
                        factory = { ctx ->
                            host.createView(ctx, id, info).apply {
                                setAppWidget(id, info)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(150.dp)
                    )
                    if (EditModeState.active) Box(modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { runCatching { host.deleteAppWidgetId(id) }
                                saveIds(widgetIds - id)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) { FeatureLabel("remove widget", color = Color(0xFFF38BA8), size = 11, bold = true) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Drawer extras: contacts + files search (permission-gated)
// ---------------------------------------------------------------------------

private data class ExtraResult(val title: String, val subtitle: String, val uri: Uri, val mime: String?)

private fun hasPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

@Composable
fun DrawerExtras(query: String) {
    if (query.isBlank()) return
    val context = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    val contactsGranted = hasPermission(context, Manifest.permission.READ_CONTACTS)
    val filesGranted = if (Build.VERSION.SDK_INT >= 33) {
        hasPermission(context, Manifest.permission.READ_MEDIA_IMAGES) ||
            hasPermission(context, Manifest.permission.READ_MEDIA_VIDEO) ||
            hasPermission(context, Manifest.permission.READ_MEDIA_AUDIO)
    } else {
        hasPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refresh++ }
    val contacts by produceState<List<ExtraResult>>(emptyList(), query, contactsGranted, refresh) {
        value = if (!contactsGranted) emptyList() else withContext(Dispatchers.IO) {
            queryContacts(context, query)
        }
    }
    val files by produceState<List<ExtraResult>>(emptyList(), query, filesGranted, refresh) {
        value = if (!filesGranted) emptyList() else withContext(Dispatchers.IO) {
            queryFiles(context, query)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!contactsGranted || !filesGranted) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!contactsGranted) {
                    ExtraButton("Allow contacts search") {
                        permissionLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                    }
                }
                if (!filesGranted) {
                    ExtraButton("Allow files search") {
                        permissionLauncher.launch(
                            if (Build.VERSION.SDK_INT >= 33) arrayOf(
                                Manifest.permission.READ_MEDIA_IMAGES,
                                Manifest.permission.READ_MEDIA_VIDEO,
                                Manifest.permission.READ_MEDIA_AUDIO
                            ) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                        )
                    }
                }
            }
        }
        contacts.forEach { result -> ExtraRow("contact", result) }
        files.forEach { result -> ExtraRow("file", result) }
    }
}

@Composable
private fun ExtraButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.clip(RoundedCornerShape(8.dp))
            .border(1.dp, ThemeState.accent, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) { FeatureLabel(text, color = ThemeState.accent, size = 12, bold = true) }
}

@Composable
private fun ExtraRow(kind: String, result: ExtraResult) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(Color(0x991E1E2E))
            .clickable {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(result.uri, result.mime)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching { context.startActivity(intent) }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        FeatureLabel(kind, color = ThemeState.accent, size = 11, bold = true)
        Column(Modifier.weight(1f)) {
            FeatureLabel(result.title, size = 15)
            FeatureLabel(result.subtitle, color = Color(0xFFA6ADC8), size = 11)
        }
    }
}

private fun queryContacts(context: Context, query: String): List<ExtraResult> = runCatching {
    val results = mutableListOf<ExtraResult>()
    val uri = ContactsContract.Contacts.CONTENT_URI
    val projection = arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME)
    context.contentResolver.query(
        uri, projection,
        ContactsContract.Contacts.DISPLAY_NAME + " LIKE ?",
        arrayOf("%$query%"),
        ContactsContract.Contacts.DISPLAY_NAME + " ASC"
    )?.use { cursor ->
        while (cursor.moveToNext() && results.size < 5) {
            val id = cursor.getLong(0)
            val name = cursor.getString(1) ?: continue
            results.add(
                ExtraResult(
                    title = name,
                    subtitle = "Contact",
                    uri = ContentUris.withAppendedId(uri, id),
                    mime = ContactsContract.Contacts.CONTENT_ITEM_TYPE
                )
            )
        }
    }
    results
}.getOrDefault(emptyList())

private fun queryFiles(context: Context, query: String): List<ExtraResult> = runCatching {
    val results = mutableListOf<ExtraResult>()
    val uri = MediaStore.Files.getContentUri("external")
    val projection = arrayOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.DISPLAY_NAME,
        MediaStore.Files.FileColumns.MIME_TYPE
    )
    context.contentResolver.query(
        uri, projection,
        MediaStore.Files.FileColumns.DISPLAY_NAME + " LIKE ?",
        arrayOf("%$query%"),
        MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC"
    )?.use { cursor ->
        while (cursor.moveToNext() && results.size < 5) {
            val id = cursor.getLong(0)
            val name = cursor.getString(1) ?: continue
            results.add(
                ExtraResult(
                    title = name,
                    subtitle = cursor.getString(2) ?: "File",
                    uri = ContentUris.withAppendedId(uri, id),
                    mime = cursor.getString(2)
                )
            )
        }
    }
    results
}.getOrDefault(emptyList())
