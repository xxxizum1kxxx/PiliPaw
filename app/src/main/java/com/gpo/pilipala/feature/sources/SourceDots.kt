package com.gpo.pilipala.feature.sources

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gpo.pilipala.core.account.Account
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.ui.components.NetImage
import com.gpo.yoin.symbols.YoinSymbols

/**
 * The avatar button at Home's top left (and at the top of the side rail): tapping once
 * springs open a horizontal liquid capsule from the avatar covering the search bar, revealing
 * the theme mode cycle button, settings button, and collapse chevron. Tapping the avatar
 * enters 我的, tapping theme cycles 自动 / 浅色 / 深色 in place, tapping 设置 opens 设置, and
 * tapping the collapse button, outside the capsule, or Back collapses it.
 */
@Composable
fun SourceDots(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    menuWidth: Dp? = null,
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
    val slotSize = size + 8.dp
    Box(modifier) {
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
        AvatarCapsuleMenu(
            expanded = expanded,
            dismissInstant = dismissInstant,
            size = size,
            slotSize = slotSize,
            menuWidth = menuWidth,
            onAvatar = {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                dismissInstant = true
                expanded = false
                openHome()
            },
            onSettings = {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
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
