package id.androbuddies.sweetlauncher

import android.content.Context
import android.content.Intent
import android.content.res.XmlResourceParser
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay
import org.xmlpull.v1.XmlPullParser
import kotlin.math.abs

/** Terminal-style typing for home cards; enabled only around the card grid. */
val LocalTypingEnabled = compositionLocalOf { false }

@Composable
fun TypingBasicText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    var shown by remember(text) { mutableStateOf("") }
    LaunchedEffect(text) {
        delay((abs(text.hashCode()) % 5) * 45L)
        val step = if (text.length > 42) 3 else 1
        var i = 0
        while (i < text.length) {
            i = minOf(text.length, i + step)
            shown = text.substring(0, i)
            delay(9L)
        }
        shown = text
    }
    BasicText(text = shown, style = style, modifier = modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

object UiPrefs {
    var cardAlpha by mutableStateOf(0.96f)
    var hideMedia by mutableStateOf(false)
    var hideNotes by mutableStateOf(false)
    var lockLayout by mutableStateOf(false)
    var editMode by mutableStateOf(false)
    fun load(context: Context) {
        val p = context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE)
        cardAlpha = p.getFloat("card_alpha", 0.96f).coerceIn(0.55f, 1f)
        hideMedia = p.getBoolean("hide_media", false)
        hideNotes = p.getBoolean("hide_notes", false)
        lockLayout = p.getBoolean("lock_layout", false)
    }
    fun save(context: Context) {
        context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE).edit()
            .putFloat("card_alpha", cardAlpha).putBoolean("hide_media", hideMedia)
            .putBoolean("hide_notes", hideNotes).putBoolean("lock_layout", lockLayout).apply()
    }
    fun workspaceName(context: Context, page: Int): String =
        context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE)
            .getString("workspace_name_" + page, "")?.takeIf { it.isNotBlank() } ?: ("ws" + page)
}

/** Full Play Store icon-pack support: appfilter.xml component mapping,
 *  iconback / iconmask / iconupon / scale for unmapped apps, LRU cache. */
object IconPackEngine {
    private data class Filter(
        val map: Map<String, String>, val backs: List<String>,
        val mask: String?, val upon: String?, val scale: Float,
    )
    private var cachedPack: String? = null
    private var cachedFilter: Filter? = null
    private val cache = LruCache<String, Drawable>(160)

    fun installedPacks(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val found = LinkedHashMap<String, String>()
        for (action in listOf("org.adw.launcher.THEMES", "com.gau.go.launcherex.theme", "org.adw.launcher.icons.ACTION_PICK_ICON")) {
            runCatching {
                pm.queryIntentActivities(Intent(action), 0).forEach {
                    val pkg = it.activityInfo.packageName
                    found[pkg] = it.loadLabel(pm).toString()
                }
            }
        }
        return found.entries.map { it.key to it.value }.sortedBy { it.second.lowercase() }
    }

    private fun parse(context: Context, pack: String): Filter? {
        if (cachedPack == pack) return cachedFilter
        val result = runCatching {
            val res = context.packageManager.getResourcesForApplication(pack)
            val map = HashMap<String, String>()
            val backs = ArrayList<String>()
            var mask: String? = null; var upon: String? = null; var scale = 1f
            fun read(parser: XmlPullParser) {
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG) {
                        when (parser.name) {
                            "item" -> {
                                val comp = parser.getAttributeValue(null, "component")
                                val drawable = parser.getAttributeValue(null, "drawable")
                                if (comp != null && drawable != null) map[comp] = drawable
                            }
                            "iconback" -> for (i in 0 until parser.attributeCount) backs.add(parser.getAttributeValue(i))
                            "iconmask" -> mask = parser.getAttributeValue(null, "img1") ?: parser.getAttributeValue(0)
                            "iconupon" -> upon = parser.getAttributeValue(null, "img1") ?: parser.getAttributeValue(0)
                            "scale" -> scale = parser.getAttributeValue(null, "factor")?.toFloatOrNull() ?: 1f
                        }
                    }
                    event = parser.next()
                }
            }
            val xmlId = res.getIdentifier("appfilter", "xml", pack)
            if (xmlId != 0) {
                val parser: XmlResourceParser = res.getXml(xmlId); read(parser); parser.close()
            } else {
                runCatching {
                    val assetContext = context.createPackageContext(pack, 0)
                    assetContext.assets.open("appfilter.xml").use { input ->
                        val parser = android.util.Xml.newPullParser()
                        parser.setInput(input, "UTF-8"); read(parser)
                    }
                }
            }
            Filter(map, backs, mask, upon, scale.coerceIn(0.5f, 1.5f))
        }.getOrNull()
        cachedPack = pack; cachedFilter = result; cache.evictAll()
        return result
    }

    private fun drawableByName(context: Context, pack: String, name: String?): Drawable? {
        if (name.isNullOrBlank()) return null
        val res = runCatching { context.packageManager.getResourcesForApplication(pack) }.getOrNull() ?: return null
        val id = res.getIdentifier(name, "drawable", pack)
        if (id == 0) return null
        return runCatching { res.getDrawable(id, null) }.getOrNull()
    }

    private fun toBitmap(drawable: Drawable, size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size); drawable.draw(canvas)
        return bmp
    }

    fun drawable(context: Context, app: AppEntry): Drawable? {
        val pack = context.getSharedPreferences("sweet_launcher", Context.MODE_PRIVATE)
            .getString("icon_pack", "") ?: ""
        if (pack.isBlank()) return null
        val key = pack + ":" + app.packageName
        cache.get(key)?.let { return it }
        val filter = parse(context, pack) ?: return null
        val launch = context.packageManager.getLaunchIntentForPackage(app.packageName)
        val component = launch?.component
        val compKey = if (component != null)
            "ComponentInfo{" + component.packageName + "/" + component.className + "}" else ""
        val mapped = filter.map[compKey] ?: filter.map.entries.firstOrNull {
            it.key.contains(app.packageName)
        }?.value
        val direct = drawableByName(context, pack, mapped)
        val result: Drawable? = if (direct != null) direct else {
            val original = runCatching {
                context.packageManager.getApplicationIcon(app.packageName)
            }.getOrNull() ?: return null
            val back = drawableByName(context, pack, filter.backs.firstOrNull())
            val mask = drawableByName(context, pack, filter.mask)
            val upon = drawableByName(context, pack, filter.upon)
            if (back == null && mask == null && upon == null) null else {
                val size = 192
                val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                back?.let { it.setBounds(0, 0, size, size); it.draw(canvas) }
                val scaled = (size * filter.scale).toInt().coerceIn(32, size)
                val inset = (size - scaled) / 2
                val iconBmp = toBitmap(original, scaled)
                if (mask != null) {
                    val layer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                    val lc = Canvas(layer)
                    lc.drawBitmap(iconBmp, inset.toFloat(), inset.toFloat(), null)
                    val maskBmp = toBitmap(mask, size)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    lc.drawBitmap(maskBmp, 0f, 0f, paint)
                    canvas.drawBitmap(layer, 0f, 0f, null)
                } else {
                    canvas.drawBitmap(iconBmp, inset.toFloat(), inset.toFloat(), null)
                }
                upon?.let { it.setBounds(0, 0, size, size); it.draw(canvas) }
                BitmapDrawable(context.resources, out)
            }
        }
        if (result != null) cache.put(key, result)
        return result
    }
}
