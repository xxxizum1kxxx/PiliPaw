package com.gpo.pilipala.feature.sources

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.gpo.pilipala.core.account.Account
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.ui.components.NetImage
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols
import kotlin.math.roundToInt

/**
 * The avatar button at Home's top left (and at the top of the side rail): tapping once
 * expands an in-place tonal capsule with the 设置 button beside the avatar; tapping the
 * avatar opens 我的, tapping 设置 opens 设置, tapping anywhere else (or Back) collapses it.
 * Pressing and holding fans out direct shortcuts ([HoldMenu]).
 */
@Composable
fun SourceDots(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    single: (@Composable (onClick: () -> Unit) -> Unit)? = null,
) {
    val nav = LocalNavigator.current
    val haptics = LocalHapticFeedback.current
    val openHome = { nav.push(Route.MyHome) }
    val openSettings = { nav.push(Route.Settings) }
    var expanded by remember { mutableStateOf(false) }
    var dismissInstant by remember { mutableStateOf(false) }
    val expand = {
        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        dismissInstant = false
        expanded = true
    }
    val hold = rememberHoldMenu(enabled = !expanded, onHome = openHome, onSettings = openSettings)
    val track = Modifier
        // The avatar sits in the left edge's back-gesture zone; a slide that starts on it is ours.
        .systemGestureExclusion()
        .then(hold.modifier)
    val slotSize = size + 8.dp
    Box(modifier.then(track)) {
        if (single != null) {
            single(expand)
        } else {
            IconButton(
                onClick = expand,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(slotSize),
            ) {
                BilibiliAvatar(size)
            }
        }
        HoldFan(hold)
        AvatarQuickPill(
            expanded = expanded,
            dismissInstant = dismissInstant,
            size = size,
            slotSize = slotSize,
            onAvatar = {
                dismissInstant = true
                expanded = false
                openHome()
            },
            onSettings = {
                dismissInstant = true
                expanded = false
                openSettings()
            },
            onDismiss = {
                dismissInstant = false
                expanded = false
            },
        )
    }
}

@Composable
private fun AvatarQuickPill(
    expanded: Boolean,
    dismissInstant: Boolean,
    size: Dp,
    slotSize: Dp,
    onAvatar: () -> Unit,
    onSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val progress by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = if (expanded) YoinMotion.defaultSpatialSpec() else YoinMotion.fastSpatialSpec(),
        label = "avatarPill",
    )
    if (dismissInstant || (!expanded && progress <= 0.01f)) return
    val end = LocalHoldFanEnd.current
    val p = progress.coerceIn(0f, 1f)
    val shadowPad = 8.dp
    val padPx = with(LocalDensity.current) { shadowPad.roundToPx() }
    Popup(
        alignment = if (end) Alignment.TopEnd else Alignment.TopStart,
        offset = IntOffset(if (end) padPx else -padPx, -padPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, clippingEnabled = false),
    ) {
        Surface(
            modifier = Modifier.padding(shadowPad),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = (3f * p).dp,
        ) {
            Row(
                Modifier.height(slotSize),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (end) {
                    SettingsActionSlot(slotSize, p, end = true, onClick = onSettings)
                    AvatarActionSlot(size, slotSize, onClick = onAvatar)
                } else {
                    AvatarActionSlot(size, slotSize, onClick = onAvatar)
                    SettingsActionSlot(slotSize, p, end = false, onClick = onSettings)
                }
            }
        }
    }
}

@Composable
private fun AvatarActionSlot(size: Dp, slotSize: Dp, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        modifier = Modifier.size(slotSize),
    ) {
        BilibiliAvatar(size)
    }
}

@Composable
private fun SettingsActionSlot(slotSize: Dp, progress: Float, end: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(slotSize)
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints.copy(minWidth = 0))
                val w = (p.width * progress).roundToInt().coerceAtLeast(0)
                layout(w, p.height) {
                    val x = if (end) 0 else w - p.width
                    p.placeRelative(x, 0)
                }
            }
            .graphicsLayer {
                alpha = progress
                val sc = 0.5f + 0.5f * progress
                scaleX = sc
                scaleY = sc
            }
            .padding(start = if (end) 4.dp else 0.dp, end = if (end) 0.dp else 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(slotSize),
        ) {
            Icon(YoinSymbols.Settings, contentDescription = "设置", tint = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
internal fun BilibiliAvatar(size: Dp, modifier: Modifier = Modifier) {
    val user by Account.user.collectAsState()
    val shape = MaterialShapes.Cookie9Sided.toShape()
    val avatar = user?.face?.ifEmpty { null }
    if (avatar != null) {
        NetImage(
            avatar,
            modifier.size(size),
            contentDescription = "我的",
            shape = shape,
            thumbWidth = size * 2,
        )
    } else {
        Box(
            modifier.size(size).background(MaterialTheme.colorScheme.primaryContainer, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                YoinSymbols.Person,
                contentDescription = "登录",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(size * 0.55f),
            )
        }
    }
}
