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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gpo.pilipala.core.account.Account
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.ui.components.NetImage
import com.gpo.pilipala.ui.components.seam.seamGraphic
import com.gpo.pilipala.ui.components.seam.seamText
import com.gpo.yoin.symbols.YoinSymbols

/**
 * The avatar button at the top of the side rail: tapping once springs open the avatar menu pill
 * ([AvatarMenuPopup]) over the content, holding the theme cycle, 设置 and a collapse chevron.
 * Tapping the avatar enters 我的, theme cycles 自动 / 浅色 / 深色 in place, 设置 opens 设置, and
 * the chevron, a tap outside or Back folds it. (Home's phone header hosts the same pill in its
 * own row, squeezing the search bar: see HomeHeader.)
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
        AvatarMenuPopup(
            expanded = expanded,
            dismissInstant = dismissInstant,
            size = size,
            slotSize = slotSize,
            onAvatar = {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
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
            modifier
                .size(size)
                .seamGraphic()
                .clip(shape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                YoinSymbols.Person,
                contentDescription = "登录",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(size * 0.55f).seamText(),
            )
        }
    }
}
