package com.gpo.pilipala.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.navigation.transition.pageSharedSource
import com.gpo.pilipala.ui.theme.YoinMotion
import kotlin.math.sign

/** Unified container size between baseline FAB (56dp) and Medium FAB (80dp), slightly closer to 56dp. */
val PiliFabContainerSize = 64.dp

/** Unified glyph size between baseline icon (24dp) and Medium FAB icon (28dp), slightly closer to 24dp. */
val PiliFabIconSize = 25.dp

/** Circular CornerBasedShape (required by pageSharedSource container transform), proportional to 64dp. */
val PiliFabShape = RoundedCornerShape(18.dp)

private val DefaultFabScrollThreshold = 24.dp

/**
 * Screen-agnostic primary floating action button used across main tabs and pushed pages.
 * Supports persistent display ([visible] = true) as well as scroll-driven collapse/expand.
 */
@Composable
fun PiliFab(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    sharedRoute: Route? = null,
) {
    val haptics = LocalHapticFeedback.current
    val containerColor = MaterialTheme.colorScheme.primaryContainer
    val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    FloatingActionButton(
        onClick = {
            if (!visible) return@FloatingActionButton
            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
            onClick()
        },
        modifier = modifier
            .animateFloatingActionButton(
                visible = visible,
                alignment = Alignment.BottomEnd,
                scaleAnimationSpec = YoinMotion.fastSpatialSpec(),
                alphaAnimationSpec = YoinMotion.fastEffectsSpec(),
            )
            .then(if (visible) Modifier else Modifier.clearAndSetSemantics {})
            .size(PiliFabContainerSize)
            .then(
                if (sharedRoute != null) {
                    Modifier.pageSharedSource(sharedRoute, solidColor = containerColor, shape = PiliFabShape)
                } else {
                    Modifier
                },
            ),
        shape = PiliFabShape,
        containerColor = containerColor,
        contentColor = contentColor,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(PiliFabIconSize),
        )
    }
}

/** Standard bottom-end inset for a FAB placed inside a MainShell tab Box. */
@Composable
fun Modifier.mainTabFabPadding(end: Dp = defaultMainTabEndMargin()): Modifier {
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return padding(end = end, bottom = LocalBottomBarInset.current + navBottom + 12.dp)
}

@Composable
private fun defaultMainTabEndMargin(): Dp {
    val contentWidth = (LocalConfiguration.current.screenWidthDp - if (useSideRail()) SideRailWidthDp else 0).dp
    return mainTabHorizontalMargin(contentWidth)
}

/** Scroll-driven visibility state that hides on downward scroll past [threshold] and shows on upward scroll. */
@Stable
class FabScrollVisibility internal constructor(
    thresholdPx: Float,
    initialVisible: Boolean = true,
) {
    var visible by mutableStateOf(initialVisible)
        private set

    val connection: NestedScrollConnection = FabScrollConnection(thresholdPx) { visible = it }

    fun show() {
        visible = true
    }

    companion object {
        fun saver(thresholdPx: Float): Saver<FabScrollVisibility, Boolean> = Saver(
            save = { it.visible },
            restore = { FabScrollVisibility(thresholdPx, it) },
        )
    }
}

@Composable
fun rememberFabScrollVisibility(threshold: Dp = DefaultFabScrollThreshold): FabScrollVisibility {
    val thresholdPx = with(LocalDensity.current) { threshold.toPx() }
    return rememberSaveable(thresholdPx, saver = FabScrollVisibility.saver(thresholdPx)) {
        FabScrollVisibility(thresholdPx)
    }
}

internal class FabScrollConnection(
    private val threshold: Float,
    private val onVisible: (Boolean) -> Unit,
) : NestedScrollConnection {
    private var travel = 0f

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val dy = available.y
        if (dy == 0f) return Offset.Zero
        if (travel != 0f && sign(travel) != sign(dy)) travel = 0f
        travel += dy
        if (travel <= -threshold) onVisible(false) else if (travel >= threshold) onVisible(true)
        return Offset.Zero
    }
}
