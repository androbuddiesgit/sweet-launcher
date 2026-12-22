package id.androbuddies.sweetlauncher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * Auto density / DPI scaling: the UI is designed around an effective width
 * of ~400dp on phones and 640-820dp on tablets. Scaling LocalDensity makes
 * every dp/sp grow on large screens and shrink on small ones; clamping the
 * system font scale stops a huge accessibility font pushing cards, the dock
 * or labels off-screen.
 */
data class AdaptiveSpec(
    val scale: Float,
    val widthDp: Int,
    val heightDp: Int,
    val effectiveWidthDp: Float,
    val effectiveHeightDp: Float,
    val isTablet: Boolean,
    val isCompact: Boolean,
    val isLandscape: Boolean,
    val fontScale: Float,
    val pagePadding: Dp,
    val gap: Dp,
    val cardPadding: Dp,
    val gridColumns: Int,
    val dockIconSize: Dp,
    val maxContentWidth: Dp,
)

val LocalAdaptiveSpec = compositionLocalOf<AdaptiveSpec> {
    error("AdaptiveSpec not provided; wrap content in AdaptiveDensityProvider")
}

fun adaptiveSpec(widthDp: Int, heightDp: Int, smallestWidthDp: Int, fontScale: Float): AdaptiveSpec {
    val w = widthDp.coerceAtLeast(240)
    val h = heightDp.coerceAtLeast(320)
    val isTablet = smallestWidthDp >= 600
    val isLandscape = w > h
    val targetWidth = when {
        isTablet && isLandscape -> 820f
        isTablet -> 680f
        isLandscape -> 620f
        else -> 400f
    }
    var scale = w / targetWidth
    if (h < 640) scale = min(scale, 0.92f)
    if (h < 520) scale = min(scale, 0.84f)
    scale = scale.coerceIn(0.78f, 1.45f)
    val effW = w / scale
    val effH = h / scale
    val compact = effW < 370f || effH < 640f
    return AdaptiveSpec(
        scale = scale,
        widthDp = w,
        heightDp = h,
        effectiveWidthDp = effW,
        effectiveHeightDp = effH,
        isTablet = isTablet,
        isCompact = compact,
        isLandscape = isLandscape,
        fontScale = fontScale.coerceIn(0.85f, 1.30f),
        pagePadding = when {
            isTablet -> 28.dp
            compact -> 14.dp
            else -> 18.dp
        },
        gap = if (compact) 9.dp else 12.dp,
        cardPadding = if (compact) 12.dp else 15.dp,
        gridColumns = when {
            effW >= 900f -> 8
            effW >= 760f -> 7
            effW >= 620f -> 6
            effW >= 500f -> 5
            effW >= 350f -> 4
            else -> 3
        },
        dockIconSize = when {
            isTablet -> 54.dp
            compact -> 42.dp
            else -> 46.dp
        },
        maxContentWidth = if (isTablet) 900.dp else 560.dp,
    )
}

@Composable
fun AdaptiveDensityProvider(content: @Composable () -> Unit) {
    val config = LocalConfiguration.current
    val baseDensity = LocalDensity.current
    val spec = remember(
        config.screenWidthDp, config.screenHeightDp,
        config.smallestScreenWidthDp, config.fontScale,
    ) {
        adaptiveSpec(
            config.screenWidthDp, config.screenHeightDp,
            config.smallestScreenWidthDp, config.fontScale,
        )
    }
    val scaled = remember(baseDensity, spec) {
        Density(density = baseDensity.density * spec.scale, fontScale = spec.fontScale)
    }
    CompositionLocalProvider(
        LocalDensity provides scaled,
        LocalAdaptiveSpec provides spec,
        content = content,
    )
}
