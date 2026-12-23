package id.androbuddies.sweetlauncher

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Wallpaper modes:
 *  - "forest" (default): built-in SweetLauncher forest-sunlight wallpaper,
 *    drawn entirely in code (gradients, sun glow, light rays, canopy,
 *    leaves). This is the background when no system wallpaper is set.
 *  - "system": draw nothing; the transparent window shows the system
 *    wallpaper through (never read by the app).
 *  - "gallery": an image the user picked; only that URI is kept, with a
 *    persistable read grant. No storage permission is requested.
 */
private fun wallpaperPrefs(context: Context) =
    context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE)

fun setWallpaperMode(context: Context, mode: String) {
    wallpaperPrefs(context).edit().putString("wallpaper_mode", mode).apply()
}

fun setGalleryWallpaper(context: Context, uri: Uri): Boolean = runCatching {
    context.contentResolver.takePersistableUriPermission(
        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
    )
    wallpaperPrefs(context).edit()
        .putString("wallpaper_mode", "gallery")
        .putString("wallpaper_uri", uri.toString())
        .apply()
    true
}.getOrDefault(false)

@Composable
fun WallpaperBackground() {
    val context = LocalContext.current
    val prefs = remember { wallpaperPrefs(context) }
    val mode = remember { prefs.getString("wallpaper_mode", "forest") ?: "forest" }
    when (mode) {
        "system" -> Unit // transparent: system wallpaper shows through
        "gallery" -> {
            val uri = remember { prefs.getString("wallpaper_uri", null) }
            val image by produceState<ImageBitmap?>(initialValue = null, uri) {
                value = if (uri == null) null else loadGalleryImage(context, Uri.parse(uri))
            }
            val bitmap = image
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                ForestWallpaper()
            }
        }
        else -> { ForestWallpaper(); ThemeSceneWallpaper() }
    }
}

private suspend fun loadGalleryImage(context: Context, uri: Uri): ImageBitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > 1440 || bounds.outHeight / sample > 2560) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }?.asImageBitmap()
        }.getOrNull()
    }

/** Deterministic pseudo-random in [0,1) so the scene is stable per frame. */
private fun rnd(seed: Int): Float {
    var x = seed * 1103515245 + 12345
    x = x xor (x ushr 13)
    x *= 1274126177
    x = x xor (x ushr 16)
    return (x and 0x7fffffff) / 2147483648f
}

@Composable
private fun ForestWallpaper() {
    val accent = ThemeState.accent
    val border = ThemeState.border
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        // Sky / forest gradient: warm light at top into deep green.
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFFC9B37E),
                    Color(0xFF4E7A63),
                    Color(0xFF234D3A),
                    Color(0xFF0F2B20),
                    Color(0xFF0B241C)
                )
            )
        )
        drawRect(accent.copy(alpha = 0.16f))
        drawRect(border.copy(alpha = 0.10f))
        val sun = Offset(w * 0.72f, h * 0.18f)
        // Sun glow (layered radial gradients, no blur filter needed).
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFFFF3C4), Color(0x66FFE9A3), Color.Transparent),
                center = sun,
                radius = w * 0.85f
            ),
            radius = w * 0.85f,
            center = sun
        )
        drawCircle(Color(0xFFFFF8DC), radius = w * 0.075f, center = sun)
        // Light rays fanning down through the canopy.
        for (i in 0 until 7) {
            val angle = (35f + i * 16f) * (PI.toFloat() / 180f)
            val length = h * 1.15f
            val spread = w * 0.045f
            val end = Offset(sun.x + cos(angle) * length, sun.y + sin(angle) * length)
            val path = Path().apply {
                moveTo(sun.x - spread, sun.y)
                lineTo(sun.x + spread, sun.y)
                lineTo(end.x + spread * 2.2f, end.y)
                lineTo(end.x - spread * 2.2f, end.y)
                close()
            }
            drawPath(path, Color(0x2BFFF2B8))
        }
        // Distant tree line.
        drawHillLayer(baseY = h * 0.58f, amp = h * 0.05f, color = Color(0xFF2F6B4F), seed = 11)
        drawHillLayer(baseY = h * 0.72f, amp = h * 0.06f, color = Color(0xFF1C4A36), seed = 29)
        // Tree trunks with canopy blobs.
        for (i in 0 until 15) {
            val x = w * (0.02f + i * 0.068f + rnd(i * 7 + 1) * 0.03f)
            val trunkW = w * (0.018f + rnd(i * 7 + 2) * 0.02f)
            val topY = h * (0.30f + rnd(i * 7 + 3) * 0.22f)
            drawRect(
                color = Color(0xFF2A1E17),
                topLeft = Offset(x - trunkW / 2f, topY),
                size = Size(trunkW, h - topY)
            )
            for (j in 0 until 6) {
                val cx = x + (rnd(i * 31 + j * 3) - 0.5f) * w * 0.20f
                val cy = topY + (rnd(i * 31 + j * 3 + 1) - 0.5f) * h * 0.14f
                val r = w * (0.032f + rnd(i * 31 + j * 3 + 2) * 0.038f)
                val greens = listOf(
                    Color(0xB31E4D33), Color(0xB32A6644),
                    Color(0xB33A7A52), Color(0xB3143D2A)
                )
                drawCircle(greens[(i + j) % greens.size], radius = r, center = Offset(cx, cy))
            }
        }
        // Foreground ground.
        drawHillLayer(baseY = h * 0.88f, amp = h * 0.04f, color = Color(0xFF0E2E21), seed = 47)
        // Sunlit leaves drifting in the light.
        for (i in 0 until 55) {
            val x = rnd(i * 13 + 5) * w
            val y = rnd(i * 13 + 6) * h * 0.92f
            val leafW = w * (0.008f + rnd(i * 13 + 7) * 0.012f)
            val leafH = leafW * 0.45f
            val angle = rnd(i * 13 + 8) * 360f
            val colors = listOf(
                Color(0xD9A8E063), Color(0xD9F2D16B),
                Color(0xD96FCF97), Color(0xD9FFE9A3)
            )
            rotate(degrees = angle, pivot = Offset(x, y)) {
                drawOval(
                    color = colors[i % colors.size],
                    topLeft = Offset(x - leafW / 2f, y - leafH / 2f),
                    size = Size(leafW, leafH)
                )
                drawLine(
                    color = Color(0x660E2E21),
                    start = Offset(x - leafW / 2f, y),
                    end = Offset(x + leafW / 2f, y),
                    strokeWidth = 1.5f
                )
            }
        }
        // Soft vignette to keep text readable.
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color(0x33000000), Color(0x66000000)),
                startY = h * 0.45f,
                endY = h
            )
        )
        // A few light speckles.
        for (i in 0 until 40) {
            val x = rnd(i * 17 + 9) * w
            val y = rnd(i * 17 + 10) * h * 0.7f
            drawCircle(
                Color(0x59FFF6CC),
                radius = 2f + rnd(i * 17 + 11) * 4f,
                center = Offset(x, y),
                style = Stroke(width = 1f)
            )
        }
    }
}

private fun DrawScope.drawHillLayer(baseY: Float, amp: Float, color: Color, seed: Int) {
    val w = size.width
    val h = size.height
    val path = Path().apply {
        moveTo(0f, h)
        lineTo(0f, baseY)
        val steps = 8
        for (i in 1..steps) {
            val x = w * i / steps
            val y = baseY + (rnd(seed + i * 5) - 0.5f) * 2f * amp
            val prevX = w * (i - 1) / steps
            quadraticBezierTo((prevX + x) / 2f, y - amp * 0.6f, x, y)
        }
        lineTo(w, h)
        close()
    }
    drawPath(path, color)
}

/** Distinct code-drawn scene per Omarchy theme preset (index matches cycleTheme). */
@Composable
fun ThemeSceneWallpaper() {
    val context = LocalContext.current
    val index = context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE).getInt("theme_index", 0)
    val accent = ThemeState.accent
    val border = ThemeState.border
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        when (index) {
            5 -> { // Tokyo Night: city blocks + moon
                drawRect(Color(0xFF1A1B26))
                drawCircle(Color(0xFFC0CAF5), w * 0.09f, Offset(w * 0.78f, h * 0.16f))
                for (i in 0 until 9) {
                    val bw = w * (0.08f + rnd(i * 3 + 1) * 0.08f)
                    val bh = h * (0.25f + rnd(i * 5 + 2) * 0.45f)
                    val x = w * i / 9f
                    drawRect(Color(0xFF24283B), Offset(x, h - bh), Size(bw, bh))
                    for (r in 0 until 8) for (c in 0 until 3) {
                        if (rnd(i * 100 + r * 10 + c) > 0.55f)
                            drawRect(accent, Offset(x + bw * (0.15f + c * 0.3f), h - bh + bh * (0.08f + r * 0.11f)), Size(bw * 0.14f, bh * 0.05f))
                    }
                }
            }
            6 -> { // Catppuccin: pastel hills + stars
                drawRect(Color(0xFF1E1E2E))
                for (i in 0 until 70) drawCircle(Color(0xFFCDD6F4), 2.5f, Offset(rnd(i * 7) * w, rnd(i * 13) * h * 0.55f))
                drawCircle(Color(0xFFF5C2E7), w * 0.11f, Offset(w * 0.24f, h * 0.2f))
                drawHillLayer(h * 0.62f, h * 0.06f, Color(0xFF313244), 41)
                drawHillLayer(h * 0.78f, h * 0.05f, Color(0xFF45475A), 53)
            }
            7 -> { // Gruvbox: retro sun stripes
                drawRect(Color(0xFF282828))
                for (i in 0 until 6) {
                    drawRect(listOf(Color(0xFFCC241D), Color(0xFFD65D0E), Color(0xFFD79921), Color(0xFF98971A), Color(0xFF458588), Color(0xFFB16286))[i],
                        Offset(0f, h * (0.52f + i * 0.07f)), Size(w, h * 0.045f))
                }
                drawCircle(Color(0xFFFABD2F), w * 0.2f, Offset(w * 0.5f, h * 0.38f))
                drawHillLayer(h * 0.9f, h * 0.04f, Color(0xFF1D2021), 67)
            }
            8 -> { // Nord: aurora bands + snow hills
                drawRect(Color(0xFF2E3440))
                for (i in 0 until 60) drawCircle(Color(0xFFECEFF4), 2f, Offset(rnd(i * 11) * w, rnd(i * 17) * h * 0.5f))
                for (b in 0 until 3) {
                    val path = Path().apply {
                        moveTo(0f, h * (0.18f + b * 0.09f))
                        for (x in 0..10) lineTo(w * x / 10f, h * (0.18f + b * 0.09f) + kotlin.math.sin(x * 0.9f + b) * h * 0.05f)
                        lineTo(w, h * (0.3f + b * 0.09f)); lineTo(0f, h * (0.3f + b * 0.09f)); close()
                    }
                    drawPath(path, listOf(Color(0x6688C0D0), Color(0x55A3BE8C), Color(0x44B48EAD))[b])
                }
                drawHillLayer(h * 0.8f, h * 0.05f, Color(0xFFD8DEE9), 71)
            }
            9 -> { // Rose Pine: dawn arcs
                drawRect(Color(0xFF191724))
                for (i in 5 downTo 1) drawCircle(listOf(Color(0xFFEB6F92), Color(0xFFF6C177), Color(0xFFEBBCBA), Color(0xFF9CCFD8), Color(0xFFC4A7E7))[i - 1].copy(alpha = 0.5f), w * 0.13f * i, Offset(w * 0.5f, h * 0.72f))
                drawHillLayer(h * 0.82f, h * 0.04f, Color(0xFF26233A), 83)
            }
            10 -> { // Kanagawa: wave arcs
                drawRect(Color(0xFF1F1F28))
                drawCircle(Color(0xFFE6C384), w * 0.1f, Offset(w * 0.76f, h * 0.18f))
                for (row in 0 until 7) for (col in 0 until 5) {
                    drawArc(border, 180f, 180f, false, Offset(w * (col * 0.24f - 0.08f), h * (0.45f + row * 0.075f)), Size(w * 0.3f, h * 0.12f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f))
                }
            }
            11 -> { // Everforest: layered pines
                drawRect(Color(0xFF2D353B))
                drawCircle(Color(0xFFDBBC7F), w * 0.09f, Offset(w * 0.72f, h * 0.16f))
                drawHillLayer(h * 0.6f, h * 0.05f, Color(0xFF475258), 97)
                for (i in 0 until 12) {
                    val x = w * (i / 11f); val top = h * (0.45f + rnd(i * 3) * 0.25f)
                    val path = Path().apply { moveTo(x, top); lineTo(x - w * 0.06f, h); lineTo(x + w * 0.06f, h); close() }
                    drawPath(path, Color(0xFFA7C080).copy(alpha = 0.75f))
                }
            }
            else -> { drawRect(accent.copy(alpha = 0.12f)) }
        }
    }
}
