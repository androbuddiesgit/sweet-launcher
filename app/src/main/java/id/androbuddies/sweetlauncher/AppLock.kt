package id.androbuddies.sweetlauncher

import android.content.Context
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.security.MessageDigest
import java.security.SecureRandom

/** App lock: locked packages plus a 4-digit PIN stored only as a salted, iterated SHA-256 hash. */
object AppLock {
    var locked by mutableStateOf<Set<String>>(emptySet())
    var hasPin by mutableStateOf(false)
    var pending by mutableStateOf<AppEntry?>(null)
    var setupFor by mutableStateOf<AppEntry?>(null)
    private var pendingAction: (() -> Unit)? = null

    fun load(context: Context) {
        val p = context.getSharedPreferences("app_lock", Context.MODE_PRIVATE)
        locked = p.getStringSet("locked_apps", emptySet())?.toSet() ?: emptySet()
        hasPin = p.getString("pin_hash", null) != null
    }
    fun isLocked(app: AppEntry) = app.packageName in locked
    private fun saveLocked(context: Context) {
        context.getSharedPreferences("app_lock", Context.MODE_PRIVATE).edit().putStringSet("locked_apps", locked).apply()
    }
    fun toggle(context: Context, app: AppEntry) {
        load(context)
        when {
            isLocked(app) -> { if (!request(app) { locked = locked - app.packageName; saveLocked(context) }) { locked = locked - app.packageName; saveLocked(context) } }
            hasPin -> { locked = locked + app.packageName; saveLocked(context) }
            else -> setupFor = app
        }
    }
    /** Returns true when the launch must wait for PIN entry. */
    fun request(app: AppEntry, action: () -> Unit): Boolean {
        if (!isLocked(app) || !hasPin) return false
        pending = app; pendingAction = action; return true
    }
    fun launch(context: Context, store: LauncherStore?, app: AppEntry) { val go = { store?.recordLaunch(app.packageName); val i = context.packageManager.getLaunchIntentForPackage(app.packageName); if (i != null) { i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK); runCatching { context.startActivity(i) } } }; if (!request(app, go)) go() } fun cancel() { pending = null; setupFor = null; pendingAction = null }
    fun unlock() { val a = pendingAction; pending = null; pendingAction = null; a?.invoke() }
    private fun hash(pin: String, salt: ByteArray): ByteArray {
        var out = salt + pin.toByteArray(Charsets.UTF_8)
        repeat(12000) { out = MessageDigest.getInstance("SHA-256").digest(out + salt) }
        return out
    }
    fun setPin(context: Context, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        context.getSharedPreferences("app_lock", Context.MODE_PRIVATE).edit()
            .putString("pin_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("pin_hash", Base64.encodeToString(hash(pin, salt), Base64.NO_WRAP)).apply()
        hasPin = true
        setupFor?.let { locked = locked + it.packageName; saveLocked(context) }
        setupFor = null
    }
    fun verify(context: Context, pin: String): Boolean {
        val p = context.getSharedPreferences("app_lock", Context.MODE_PRIVATE)
        val salt = p.getString("pin_salt", null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return false
        val expected = p.getString("pin_hash", null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return false
        return MessageDigest.isEqual(expected, hash(pin, salt))
    }
}

@Composable
fun LockBadge(app: AppEntry, modifier: Modifier = Modifier) {
    if (!AppLock.isLocked(app)) return
    Box(modifier.size(18.dp).clip(CircleShape).background(Color(0xE611111B)), contentAlignment = Alignment.Center) {
        Text("\uD83D\uDD12", fontSize = 10.sp)
    }
}

@Composable
fun PinPopup() {
    val app = AppLock.pending ?: AppLock.setupFor ?: return
    val context = LocalContext.current
    val setting = AppLock.setupFor != null
    var entered by remember(app.packageName, setting) { mutableStateOf("") }
    var error by remember(app.packageName, setting) { mutableStateOf(false) }
    fun digit(d: String) {
        if (entered.length >= 4) return
        error = false
        entered += d
        if (entered.length == 4) {
            when {
                setting -> AppLock.setPin(context, entered)
                AppLock.verify(context, entered) -> AppLock.unlock()
                else -> { error = true; entered = "" }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)).clickable { AppLock.cancel() }, contentAlignment = Alignment.Center) {
        BlurCard(Modifier.width(300.dp).clickable { }, corner = 26) {
            Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("\uD83D\uDD12", fontSize = 30.sp)
                Text(if (setting) "Buat PIN 4 digit" else "Masukkan PIN", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(app.label, fontSize = 13.sp, color = Color.White.copy(alpha = 0.85f))
                Text((0 until 4).joinToString("  ") { if (it < entered.length) "\u25CF" else "\u25CB" }, fontSize = 22.sp, color = if (error) Color(0xFFFF8A80) else Color.White)
                if (error) Text("PIN salah, coba lagi", fontSize = 12.sp, color = Color(0xFFFF8A80))
                listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("", "0", "\u232B")).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        row.forEach { key ->
                            Box(Modifier.size(58.dp).clip(CircleShape).background(if (key.isEmpty()) Color.Transparent else Color.White.copy(alpha = 0.18f)).clickable(enabled = key.isNotEmpty()) {
                                if (key == "\u232B") entered = entered.dropLast(1) else digit(key)
                            }, contentAlignment = Alignment.Center) {
                                Text(key, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }
                }
                Text("Batal", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { AppLock.cancel() }.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
    }
}

@Composable
private fun PinField(label: String, value: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 12.sp, color = Color.White.copy(alpha = 0.85f))
        BasicTextField(value = value, onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(4)) }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            textStyle = TextStyle(color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.16f)).padding(vertical = 10.dp))
    }
}

/** Setup card: create the PIN, or change it after entering the current one. */
@Composable
fun PinSetupCard() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { AppLock.load(context) }
    var current by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    BlurCard(Modifier.fillMaxWidth(), corner = 20) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (AppLock.hasPin) "\uD83D\uDD12 Ganti PIN kunci aplikasi" else "\uD83D\uDD12 Atur PIN kunci aplikasi", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("PIN 4 digit disimpan sebagai hash bergaram, bukan teks biasa. Tekan lama aplikasi untuk mengunci/membuka kunci.", fontSize = 12.sp, color = Color.White.copy(alpha = 0.85f))
            if (AppLock.hasPin) PinField("PIN saat ini", current) { current = it }
            PinField("PIN baru", newPin) { newPin = it }
            PinField("Ulangi PIN baru", confirm) { confirm = it }
            if (message.isNotEmpty()) Text(message, fontSize = 12.sp, color = Color.White)
            Text("Simpan PIN", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White,
                modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(12.dp)).background(Color(0xFF2A2A3A)).clickable {
                    message = when {
                        AppLock.hasPin && !AppLock.verify(context, current) -> "PIN saat ini salah"
                        newPin.length != 4 -> "PIN harus 4 digit"
                        newPin != confirm -> "PIN baru tidak sama"
                        else -> { AppLock.setPin(context, newPin); current = ""; newPin = ""; confirm = ""; "PIN tersimpan" }
                    }
                }.padding(horizontal = 16.dp, vertical = 10.dp))
        }
    }
}
