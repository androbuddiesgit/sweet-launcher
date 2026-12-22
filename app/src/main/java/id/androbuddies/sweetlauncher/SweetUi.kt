package id.androbuddies.sweetlauncher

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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

object EditModeState { var active by mutableStateOf(false) }

val SweetGradient = Brush.linearGradient(listOf(Color(0xFF2563EB), Color(0xFF9333EA), Color(0xFFEC4899), Color(0xFFF97316)))

@Composable
fun Text(text: String, color: Color = Color.White, fontSize: TextUnit = 14.sp, fontWeight: FontWeight? = null, modifier: Modifier = Modifier) { BasicText(text, modifier = modifier, style = TextStyle(color = color, fontSize = fontSize, fontWeight = fontWeight)) }

@Composable
fun BlurCard(modifier: Modifier = Modifier, corner: Int = 24, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.clip(RoundedCornerShape(corner.dp)).border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(corner.dp))) {
        Box(Modifier.matchParentSize().blur(24.dp).background(SweetGradient, alpha = 0.55f))
        Box(Modifier.matchParentSize().background(Color.White.copy(alpha = 0.14f)))
        content()
    }
}

fun Modifier.pinchToSetup(onPinch: () -> Unit): Modifier = pointerInput(Unit) {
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

fun Modifier.workspaceSwipe(onSwipeLeft: () -> Unit, onSwipeRight: () -> Unit): Modifier = pointerInput(Unit) {
    var total = 0f
    detectHorizontalDragGestures(onDragStart = { total = 0f }, onDragEnd = { if (total < -90f) onSwipeLeft() else if (total > 90f) onSwipeRight(); total = 0f }, onDragCancel = { total = 0f }) { change, amount -> total += amount; if (abs(total) > 24f) change.consume() }
}

@Composable
fun LetterRail(letters: List<String>, selected: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    if (letters.isEmpty()) return
    Box(modifier.width(32.dp).fillMaxHeight().padding(vertical = 8.dp)) {
        Box(Modifier.matchParentSize().clip(RoundedCornerShape(16.dp)).blur(18.dp).background(SweetGradient, alpha = 0.45f))
        Column(Modifier.fillMaxSize().pointerInput(letters) { detectTapGestures { pos -> val i = (pos.y / size.height * letters.size).toInt().coerceIn(0, letters.lastIndex); onSelect(letters[i]) } }.pointerInput(letters) { detectVerticalDragGestures { change, _ -> change.consume(); val i = (change.position.y / size.height * letters.size).toInt().coerceIn(0, letters.lastIndex); onSelect(letters[i]) } }, verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
            letters.forEach { letter ->
                val active = letter == selected
                Text(letter, color = if (active) Color.White else Color.White.copy(alpha = 0.75f), fontSize = if (active) 15.sp else 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (active) Color.White.copy(alpha = 0.30f) else Color.Transparent).padding(horizontal = 4.dp, vertical = 1.dp).clickable { onSelect(letter) })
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
            Text("Setup", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.25f)).clickable { onSetup() }.padding(horizontal = 12.dp, vertical = 8.dp))
            Spacer(Modifier.width(8.dp))
            Text("Selesai", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(SweetGradient).clickable { onDone() }.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}
