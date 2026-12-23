package id.androbuddies.sweetlauncher

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.launch
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Keep the system status bar visible with a dark Hyprland-style background
 * and light icons, blending into the launcher top bar. Re-applied on
 * create, resume, every window focus change, and after Back. No immersive
 * hiding: the status bar always stays on screen.
 */
fun applyImmersive(activity: Activity) {
    val window = activity.window
    WindowCompat.setDecorFitsSystemWindows(window, false); window.statusBarColor = 0xFF11111B.toInt(); window.navigationBarColor = 0xFF11111B.toInt()
    WindowInsetsControllerCompat(window, window.decorView).apply {
        show(WindowInsetsCompat.Type.systemBars()); isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false
        systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}

/**
 * Preferred double-tap lock. Uses the accessibility GLOBAL_ACTION_LOCK_SCREEN
 * (Android 9+), which keeps fingerprint/face unlock working - unlike
 * device-admin lockNow(), which forces PIN/pattern on many phones.
 * The service retrieves no window content and ignores all events; it only
 * exists so the system lets us perform the lock action. The user must
 * enable "SweetLauncher lock" in Accessibility settings (setup screen
 * explains this and deep-links there).
 */
class LockAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally ignored: no content is read.
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var instance: LockAccessibilityService? = null

        /** Returns true if the screen was locked via accessibility. */
        fun lock(): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            val service = instance ?: return false
            return runCatching {
                service.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            }.getOrDefault(false)
        }

        fun notifications(): Boolean {
            val service = instance ?: return false
            return runCatching {
                service.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            }.getOrDefault(false)
        }
    }
}

fun isLockAccessibilityEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    val expected = ComponentName(context, LockAccessibilityService::class.java)
    return enabled.split(':').any {
        ComponentName.unflattenFromString(it) == expected
    }
}

/** Fallback: open the system device-admin enable screen (force-lock only). */
fun enableDeviceAdmin(context: Context) {
    val component = ComponentName(context, LockAdminReceiver::class.java)
    val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
        putExtra(
            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
            "Allows SweetLauncher to lock the screen on double-tap. " +
                "Force-lock only. Note: after a device-admin lock, many phones " +
                "require PIN/pattern once; the accessibility option avoids that."
        )
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

// ---------------------------------------------------------------------------
// Soft compositor-friendly animation helpers (all settle within ~300 ms,
// transform/alpha only, no blur, no layout thrash beyond animateContentSize)
// ---------------------------------------------------------------------------

/** Gentle spring: high stiffness so it settles fast, slight under-damping. */
fun <T> softSpring() = spring<T>(
    dampingRatio = 0.9f,
    stiffness = Spring.StiffnessMedium
)

/** Smooth size changes for workspace / dock / cards. */
fun Modifier.softSize(): Modifier = composed {
    animateContentSize(animationSpec = softSpring())
}

/** Soft entrance: fade + slight scale/translate, 260 ms. */
fun Modifier.softEnter(): Modifier = composed {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "softEnter"
    )
    graphicsLayer {
        alpha = progress
        val scale = 0.96f + 0.04f * progress
        scaleX = scale
        scaleY = scale
        translationY = (1f - progress) * 24f
    }
}

/** Press feedback for tiles/rows: gentle 0.97 scale, long-press included. */
@OptIn(ExperimentalFoundationApi::class)
object SweetRipple : IndicationNodeFactory { override fun create(interactionSource: InteractionSource): DelegatableNode = SweetRippleNode(interactionSource); override fun hashCode(): Int = 42; override fun equals(other: Any?): Boolean = other === this } class SweetRippleNode(private val interactionSource: InteractionSource) : Modifier.Node(), DrawModifierNode { var pos by mutableStateOf<Offset?>(null); override fun onAttach() { coroutineScope.launch { interactionSource.interactions.collect { when (it) { is PressInteraction.Press -> pos = it.pressPosition; is PressInteraction.Release, is PressInteraction.Cancel -> pos = null }; invalidateDraw() } } }; override fun ContentDrawScope.draw() { drawContent(); pos?.let { drawCircle(Color.White.copy(alpha = 0.28f), radius = size.maxDimension * 0.75f, center = it) } } }
@OptIn(ExperimentalFoundationApi::class) fun Modifier.softPress(onClick: () -> Unit, onLongClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium),
        label = "softPress"
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.combinedClickable(
        interactionSource = interaction,
        indication = SweetRipple,
        onClick = onClick,
        onLongClick = onLongClick
    )
}

/** Placement animation for drawer rows when ranking/filtering changes. */
fun LazyItemScope.softItem(): Modifier =
    Modifier.animateItem(
        fadeInSpec = tween(durationMillis = 220),
        placementSpec = softSpring(),
        fadeOutSpec = tween(durationMillis = 180)
    )
