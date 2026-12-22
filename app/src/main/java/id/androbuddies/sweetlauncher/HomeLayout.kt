package id.androbuddies.sweetlauncher

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin
import kotlinx.coroutines.delay

private // Top bar: workspace + gear only (no duplicate clock/battery/wifi)
val BarBg: Color get() = Color(0xFF11111B).copy(alpha = maxOf(UiPrefs.cardAlpha, 0.92f))
private val CardBg: Color get() = Color(0xFF11111B).copy(alpha = UiPrefs.cardAlpha)
private val TextMain2 = Color(0xFFCDD6F4)
private val TextDim2 = Color(0xFFA6ADC8)
private val Good2 = Color(0xFFA6E3A1)

object WorkspaceState {
    var page by mutableStateOf(1)
}

@Composable
private fun BarLabel(text: String, color: Color = TextMain2, size: Int = 12, bold: Boolean = false) { if (LocalTypingEnabled.current) { TypingBasicText(text, TextStyle(color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)); return }; BasicText(text = text, style = TextStyle(color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis) }; private fun BarLabelUnused(text: String, color: Color = TextMain2, size: Int = 12, bold: Boolean = false) { if (LocalTypingEnabled.current) { TypingBasicText(text, TextStyle(color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)); return }; BasicText(text = text, style = TextStyle(color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis) }; private fun BarLabelUnused(text: String, color: Color = TextMain2, size: Int = 12, bold: Boolean = false) { if (LocalTypingEnabled.current) { TypingBasicText(text, TextStyle(color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)); return }; BasicText(text = text, style = TextStyle(color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis) }; private fun BarLabelUnused(text: String, color: Color = TextMain2, size: Int = 12, bold: Boolean = false) { if (LocalTypingEnabled.current) { TypingBasicText(text, TextStyle(color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)); return }
    BasicText(
        text = text,
        style = TextStyle(
            color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal
        ),
        maxLines = 1, overflow = TextOverflow.Ellipsis
    )
}

private fun expandShade(context: Context) {
    runCatching {
        val statusBar = context.getSystemService("statusbar") ?: return
        val method = statusBar.javaClass.getMethod("expandNotificationsPanel")
        method.isAccessible = true
        method.invoke(statusBar)
    }
}

private fun batteryLevel(context: Context): Int {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return -1
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    return if (level >= 0 && scale > 0) level * 100 / scale else -1
}

/**
 * Thin Hyprland-style bar under the (visible) system status bar:
 * left workspaces 1-4, center small clock/date, right small
 * wifi / bluetooth / battery, unread count, and a small setup gear.
 */
@Composable
fun HyprlandBar(onOpenSetup: () -> Unit) {
    val context = LocalContext.current
    val workspace = WorkspaceState.page
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BarBg)
            .border(1.dp, ThemeState.border, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BarLabel(UiPrefs.workspaceName(context, workspace), color = ThemeState.accent, size = 11, bold = true)
            for (i in 1..5) {
                val current = i == workspace
                Box(
                    modifier = Modifier.size(if (current) 24.dp else 20.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (current) ThemeState.accent else Color(0xFF26263A))
                        .clickable { WorkspaceState.page = i },
                    contentAlignment = Alignment.Center,
                ) { BarLabel(i.toString(), color = if (current) Color.Black else TextDim2, size = 11, bold = current) }
            }
        }
        Box(
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onOpenSetup() }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) { BarLabel("gear", color = TextMain, size = 11, bold = true) }
    }
}

@Composable
private fun SmallCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier.clip(RoundedCornerShape(12.dp)).background(CardBg)
            .border(1.dp, ThemeState.border, RoundedCornerShape(12.dp))
            .softSize().softEnter().padding(LocalAdaptiveSpec.current.cardPadding)
    ) { content() }
}

/** Two-column cards: neofetch + notes | date + media visualizer. */
@Composable
fun TwoColumnCards(appCount: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NeofetchCard(appCount)
            if (!UiPrefs.hideNotes) NotesCard()
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DateCard()
            if (!UiPrefs.hideMedia) MediaVisualizerCard()
        }
    }
}

@Composable
private fun NeofetchCard(appCount: Int) {
    SmallCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            BarLabel("neofetch", color = ThemeState.accent, size = 12, bold = true)
            BarLabel("   /\\", color = Good2, size = 12)
            BarLabel("  /  \\  sweet@launcher", color = Good2, size = 11)
            BarLabel(" / /\\ \\ ----------------", color = Good2, size = 11)
            BarLabel("device  " + Build.MODEL, size = 11)
            BarLabel("android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")", size = 11)
            BarLabel("apps    $appCount", size = 11)
            BarLabel("ws      " + WorkspaceState.page + " / 4", size = 11)
            BarLabel("shell   sweet-launcher", size = 11)
        }
    }
}

@Composable
private fun DateCard() {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (true) { delay(30000); now = Date() } }
    val weekday = remember(now) { SimpleDateFormat("EEEE", Locale.getDefault()).format(now) }
    val day = remember(now) { SimpleDateFormat("d", Locale.getDefault()).format(now) }
    val monthYear = remember(now) { SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(now) }
    SmallCard(Modifier.fillMaxWidth()) {
        Column {
            BarLabel("date", color = ThemeState.accent, size = 12, bold = true)
            BarLabel(day, size = 40, bold = true)
            BarLabel(weekday, size = 13, bold = true)
            BarLabel(monthYear, color = TextDim2, size = 12)
        }
    }
}

@Composable
private fun NotesCard() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE) }
    var note by remember { mutableStateOf(prefs.getString("note", "") ?: "") }
    SmallCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BarLabel("notes", color = ThemeState.accent, size = 12, bold = true)
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .background(Color(0x991E1E2E)).padding(10.dp)
            ) {
                if (note.isEmpty()) BarLabel("Tap to write a note...", color = TextDim2, size = 12)
                BasicTextField(
                    value = note,
                    onValueChange = {
                        note = it
                        prefs.edit().putString("note", it).apply()
                    },
                    textStyle = TextStyle(
                        color = TextMain2, fontSize = 13.sp, fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(ThemeState.accent),
                    modifier = Modifier.fillMaxWidth().height(64.dp)
                )
            }
        }
    }
}

@Composable
private fun MediaVisualizerCard() {
    val context = LocalContext.current
    val media by MediaNotificationListener.media.collectAsState()
    val transition = rememberInfiniteTransition(label = "visualizer")
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = 6.283f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "phase"
    )
    SmallCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BarLabel("media", color = ThemeState.accent, size = 12, bold = true)
            Row(
                modifier = Modifier.fillMaxWidth().height(44.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                val playing = media?.playing == true
                for (i in 0 until 14) {
                    val level = if (playing) {
                        0.25f + 0.75f * kotlin.math.abs(sin(phase + i * 0.7f))
                    } else 0.12f
                    Box(
                        modifier = Modifier.weight(1f).height((44f * level).dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (i % 3 == 0) ThemeState.accent else ThemeState.border)
                    )
                }
            }
            val current = media
            if (current == null) {
                BarLabel("Nothing playing.", color = TextDim2, size = 12)
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .border(1.dp, ThemeState.accent, RoundedCornerShape(8.dp))
                        .clickable {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) { BarLabel("notification access", color = ThemeState.accent, size = 11, bold = true) }
            } else {
                BarLabel(current.title, size = 13, bold = true)
                if (current.artist.isNotEmpty()) BarLabel(current.artist, color = TextDim2, size = 11)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MiniButton("|<") { MediaNotificationListener.previous() }
                    MiniButton(if (current.playing) "pause" else "play") {
                        MediaNotificationListener.playPause()
                    }
                    MiniButton(">|") { MediaNotificationListener.next() }
                }
            }
        }
    }
}

@Composable
private fun MiniButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0x991E1E2E))
            .border(1.dp, ThemeState.border, RoundedCornerShape(8.dp))
            .clickable { onClick() }.padding(horizontal = 10.dp, vertical = 5.dp)
    ) { BarLabel(text, color = ThemeState.accent, size = 11, bold = true) }
}

@Composable
fun AllAppsButton(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(BarBg)
                .border(1.dp, ThemeState.accent, RoundedCornerShape(999.dp))
                .clickable { onClick() }.padding(horizontal = 18.dp, vertical = 8.dp)
        ) { BarLabel("^ all apps", color = ThemeState.accent, size = 12, bold = true) }
    }
}

/** Small bottom dock with round icons. Long-press drag to reorder. */
@Composable
fun SmallDock(
    dockApps: List<AppEntry>,
    renames: Map<String, String>,
    store: LauncherStore,
    onLongPress: (AppEntry) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(BarBg)
            .border(1.dp, ThemeState.border, RoundedCornerShape(18.dp))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        dockApps.take(5).forEach { app ->
            DockIcon(app, renames, store, onLongPress, Modifier.weight(1f))
        }
    }
}

@Composable
private fun DockIcon(
    app: AppEntry,
    renames: Map<String, String>,
    store: LauncherStore,
    onLongPress: (AppEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val spec = LocalAdaptiveSpec.current
    val iconSize = spec.dockIconSize.value.toInt()
    val badges = MediaNotificationListener.badges
    val showLabel = dockLabelEnabled(context)
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.size(spec.dockIconSize).softPress(
                onClick = {
                    val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
                    if (intent != null) { intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); runCatching { context.startActivity(intent) } }
                },
                onLongClick = { onLongPress(app) },
            ),
        ) {
            AppIcon(app, iconSize)
            if (false) {
                Spacer(Modifier.size(spec.dockIconSize))
            } else {
                if (false) Box(Modifier.size(spec.dockIconSize).clip(CircleShape).background(Color(0xFF1E1E2E)), Alignment.Center) {
                    BarLabel(app.label.take(1), color = ThemeState.accent, bold = true)
                }
            }
            val badge = badges[app.packageName] ?: 0
            if (badge > 0) {
                Box(modifier = Modifier.align(Alignment.TopEnd).clip(CircleShape).background(Color(0xFFF38BA8)).padding(horizontal = 4.dp)) {
                    BarLabel(badge.toString(), color = Color.Black, size = 9, bold = true)
                }
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(3.dp))
            Box(Modifier.fillMaxWidth().padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                BarLabel(renames[app.packageName] ?: app.label, size = 9)
            }
        }
    }
}
