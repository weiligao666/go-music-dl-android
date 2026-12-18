package com.gomusicdl.android.ui.adaptive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration

/**
 * Material 3 canonical window width breakpoints:
 * - COMPACT (< 600dp): Phone portrait -> Bottom NavigationBar + full-screen overlay detail
 * - MEDIUM (600..839dp): Foldable inner screen / phone landscape -> Left NavigationRail + overlay detail
 * - EXPANDED (>= 840dp): Tablet / desktop / wide foldable -> Left NavigationRail + Side-by-Side Master-Detail dual pane
 */
enum class WindowWidthSizeTier {
    COMPACT,
    MEDIUM,
    EXPANDED,
}

data class AdaptiveWindowLayout(
    val widthDp: Int,
    val heightDp: Int,
    val widthTier: WindowWidthSizeTier,
) {
    val useNavigationRail: Boolean
        get() = widthTier != WindowWidthSizeTier.COMPACT

    val useMasterDetailSplitPane: Boolean
        get() = widthTier == WindowWidthSizeTier.EXPANDED
}

fun computeAdaptiveWindowLayout(widthDp: Int, heightDp: Int): AdaptiveWindowLayout {
    val tier = when {
        widthDp >= EXPANDED_WIDTH_BREAKPOINT_DP -> WindowWidthSizeTier.EXPANDED
        widthDp >= MEDIUM_WIDTH_BREAKPOINT_DP -> WindowWidthSizeTier.MEDIUM
        else -> WindowWidthSizeTier.COMPACT
    }
    return AdaptiveWindowLayout(
        widthDp = widthDp.coerceAtLeast(1),
        heightDp = heightDp.coerceAtLeast(1),
        widthTier = tier,
    )
}

@Composable
fun rememberAdaptiveWindowLayout(): AdaptiveWindowLayout {
    val config = LocalConfiguration.current
    return remember(config.screenWidthDp, config.screenHeightDp) {
        computeAdaptiveWindowLayout(
            widthDp = config.screenWidthDp,
            heightDp = config.screenHeightDp,
        )
    }
}

const val MEDIUM_WIDTH_BREAKPOINT_DP = 600
const val EXPANDED_WIDTH_BREAKPOINT_DP = 840
