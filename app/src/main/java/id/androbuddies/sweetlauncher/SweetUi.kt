package id.androbuddies.sweetlauncher

import android.content.Context
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay

object EditModeState { var active by mutableStateOf(false) }

/** Long-press homescreen add menu (widget/model/folder/app/cards). */
object HomeMenuState {
    var open by mutableStateOf(false)
    /** Set when an app long-press menu opens, so the homescreen long-press
     *  detector (which fires later) does not also pop the add menu. */
    var suppressUntil by mutableStateOf(0L)
    fun suppress() { suppressUntil = System.currentTimeMillis() + 1500L }
}

/**
 * Homescreen long-press that actually fires. detectTapGestures on the root
 * Box never saw most presses: it awaits an unconsumed down in the Main pass,
 * and children (cards, tiles, dock, bar, prompt, scroll areas) consume the
 * down first, so the parent gesture died before it started — only the empty
 * spacers worked. This detector watches the Initial pass instead (before
 * children), never consumes anything, and cancels on move past touch slop,
 * a second finger (pinch), or release — so workspace swipe, swipe-up
 * drawer and app long-press keep working. The caller suppresses firing
 * while an app menu is open.
 */
fun Modifier.homeLongPress(enabled: Boolean = true, onLongPress: () -> Unit): Modifier =
    if (!enabled) this else pointerInput(Unit) {
        val slop = viewConfiguration.touchSlop
        while (true) {
            // AwaitPointerEventScope is a restricted scope: withTimeoutOrNull
            // cannot run inside it, so each event is awaited in a fresh
            // scope from here (PointerInputScope, unrestricted).
            val downEvent = awaitPointerEventScope { awaitPointerEvent(PointerEventPass.Initial) }
            val down = downEvent.changes.firstOrNull { it.changedToDown() } ?: continue
            val id = down.id
            val start = down.position
            val held = kotlinx.coroutines.withTimeoutOrNull(550L) {
                var cancelled = false
                while (!cancelled) {
                    val event = awaitPointerEventScope { awaitPointerEvent(PointerEventPass.Initial) }
                    if (event.changes.count { it.pressed } > 1) cancelled = true
                    val change = event.changes.firstOrNull { it.id == id }
                    if (change == null || !change.pressed) cancelled = true
                    else if ((change.position - start).getDistance() > slop) cancelled = true
                }
                false
            }
            if (held == null) onLongPress()
        }
    }



@Composable
fun Text(text: String, color: Color = Color.White, fontSize: TextUnit = 14.sp, fontWeight: FontWeight? = null, modifier: Modifier = Modifier) { BasicText(text, modifier = modifier, style = TextStyle(color = color, fontSize = fontSize, fontWeight = fontWeight)) }

@Composable
fun BlurCard(modifier: Modifier = Modifier, corner: Int = 24, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.clip(RoundedCornerShape(corner.dp)).border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(corner.dp))) {
        Box(Modifier.matchParentSize().blur(8.dp).background(Color(0xFF11111B).copy(alpha = UiPrefs.cardAlpha)))
        Box(Modifier.matchParentSize().background(Color.White.copy(alpha = 0.05f)))
        content()
    }
}

fun Modifier.pinchToSetup(enabled: Boolean = true, onPinch: () -> Unit): Modifier = if (!enabled) this else pointerInput(Unit) {
    awaitPointerEventScope {
        var initial = 0f; var fired = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.filter { it.pressed }
            if (pressed.size >= 2) {
                val d = (pressed[0].position - pressed[1].position).getDistance()
                if (initial == 0f) initial = d
                else if (!fired && d < initial * 0.72f) { fired = true; onPinch() }
            } else { initial = 0f; if (pressed.isEmpty()) fired = false }
        }
    }
}

fun Modifier.workspaceSwipe(enabled: Boolean = true, onSwipeLeft: () -> Unit, onSwipeRight: () -> Unit): Modifier = if (!enabled) this else pointerInput(Unit) {
    var total = 0f
    detectHorizontalDragGestures(onDragStart = { total = 0f }, onDragEnd = { if (total < -90f) onSwipeLeft() else if (total > 90f) onSwipeRight(); total = 0f }, onDragCancel = { total = 0f }) { change, amount -> total += amount; if (abs(total) > 24f) change.consume() }
}

@Composable
fun LetterRail(letters: List<String>, selected: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    if (letters.isEmpty()) return
    Box(modifier.width(21.dp).fillMaxHeight().padding(vertical = 8.dp)) {
        Box(Modifier.matchParentSize().clip(RoundedCornerShape(16.dp)).blur(18.dp).background(Color(0xCC11111B)))
        Column(Modifier.fillMaxSize().pointerInput(letters) { detectTapGestures { pos -> val i = (pos.y / size.height * letters.size).toInt().coerceIn(0, letters.lastIndex); onSelect(letters[i]) } }.pointerInput(letters) { detectVerticalDragGestures { change, _ -> change.consume(); val i = (change.position.y / size.height * letters.size).toInt().coerceIn(0, letters.lastIndex); onSelect(letters[i]) } }, verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
            letters.forEach { letter ->
                val active = letter == selected
                Text(letter, color = if (active) Color.White else Color.White.copy(alpha = 0.75f), fontSize = if (active) 12.sp else 10.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (active) Color.White.copy(alpha = 0.30f) else Color.Transparent).padding(horizontal = 4.dp, vertical = 1.dp).clickable { onSelect(letter) })
            }
        }
    }
}

@Composable
fun SettingsGroupHeader(title: String, subtitle: String) {
    BlurCard(Modifier.fillMaxWidth(), corner = 20) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
        }
    }
}

@Composable
fun EditModeBar(onSetup: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    BlurCard(modifier.fillMaxWidth(), corner = 22) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("Mode edit", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Geser ikon untuk mengatur, cubit dua jari untuk Setup", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
            }
            Text("Setup", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.25f)).clickable { onSetup() }.padding(horizontal = 12.dp, vertical = 8.dp))
            Spacer(Modifier.width(8.dp))
            Text("Selesai", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(2.dp)).background(Color(0xFF2A2A3A)).clickable { onDone() }.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}

fun Modifier.swipeUpDown(enabled: Boolean = true, onSwipeUp: () -> Unit, onSwipeDown: () -> Unit): Modifier = if (!enabled) this else pointerInput(Unit) {
    awaitPointerEventScope {
        var startY = 0f; var startX = 0f; var tracking = false; var fired = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull() ?: continue
            if (change.pressed && !tracking) { tracking = true; fired = false; startY = change.position.y; startX = change.position.x }
            if (tracking && change.pressed && !fired) {
                val dy = change.position.y - startY
                val dx = change.position.x - startX
                if (kotlin.math.abs(dy) > 64f && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.4f) {
                    fired = true; change.consume()
                    if (dy < 0) onSwipeUp() else onSwipeDown()
                }
            }
            if (!change.pressed) tracking = false
        }
    }
}

object CardSizes {
    var scales by mutableStateOf<Map<String, Float>>(emptyMap())
    var selected by mutableStateOf<String?>(null)
    fun load(context: Context) {
        val p = context.getSharedPreferences("card_sizes", Context.MODE_PRIVATE)
        scales = p.all.mapNotNull { (k, v) -> (v as? Float)?.let { k to it } }.toMap()
    }
    fun scale(id: String): Float = (scales[id] ?: 1f).coerceIn(0.72f, 1.30f)
    fun set(context: Context, id: String, scale: Float) {
        val s = scale.coerceIn(0.72f, 1.30f)
        scales = scales + (id to s)
        context.getSharedPreferences("card_sizes", Context.MODE_PRIVATE).edit().putFloat(id, s).apply()
    }
}

@Composable
fun ResizableCard(id: String, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { CardSizes.load(context) }
    val editing = EditModeState.active && CardSizes.selected == id
    Box(modifier.pointerInput(id) { detectTapGestures(onLongPress = { CardSizes.selected = id; HomeMenuState.open = true }) }) {
        val baseDensity = LocalDensity.current
        val scale = CardSizes.scale(id)
        CompositionLocalProvider(LocalDensity provides Density(baseDensity.density * scale, baseDensity.fontScale)) {
            content()
        }
        if (EditModeState.active) {
            Row(Modifier.align(Alignment.TopEnd).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("S" to 0.78f, "M" to 1f, "L" to 1.24f).forEach { (label, s) ->
                    val active = kotlin.math.abs(CardSizes.scale(id) - s) < 0.03f
                    Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (active) Color(0xFF9333EA) else Color.Black.copy(alpha = 0.45f))
                            .clickable { CardSizes.selected = id; CardSizes.set(context, id, s) }.padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
            Box(Modifier.align(Alignment.BottomEnd).size(34.dp).clip(RoundedCornerShape(topStart = 14.dp, bottomEnd = 14.dp))
                .background(if (editing) Color(0x339333EA) else Color.Black.copy(alpha = 0.45f))
                .pointerInput(id) { detectDragGestures { change, drag -> change.consume(); CardSizes.selected = id; CardSizes.set(context, id, CardSizes.scale(id) + (drag.x + drag.y) / 420f) } },
                contentAlignment = Alignment.Center) {
                Text("\u2922", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

@Composable
fun Modifier.enterAnim(delayMs: Int = 0): Modifier {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(delayMs.toLong()); shown = true }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(420), label = "enterAlpha")
    val offset by animateFloatAsState(if (shown) 0f else 46f, spring(dampingRatio = 0.72f, stiffness = 260f), label = "enterOffset")
    val scale by animateFloatAsState(if (shown) 1f else 0.94f, spring(dampingRatio = 0.72f, stiffness = 260f), label = "enterScale")
    return this.graphicsLayer { this.alpha = alpha; translationY = offset; scaleX = scale; scaleY = scale }
}
