package com.gpo.pilipala.feature.sources

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.gpo.pilipala.core.account.Account
import com.gpo.pilipala.core.account.UserInfo
import com.gpo.pilipala.core.util.Fmt
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.ui.components.FameCount
import com.gpo.pilipala.ui.components.LocalToastScope
import com.gpo.pilipala.ui.components.NetImage
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols
import kotlinx.coroutines.launch

/**
 * The avatar button at Home's top left (and at the top of the side rail): tapping opens a
 * compact account card growing out of the avatar; pressing and holding fans out direct shortcuts
 * to 我的 / 登录 and 设置 ([HoldMenu]).
 */
@Composable
fun SourceDots(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    single: (@Composable (onClick: () -> Unit) -> Unit)? = null,
) {
    val nav = LocalNavigator.current
    val openHome = { nav.push(if (Account.user.value != null) Route.MyHome else Route.Login) }
    val openSettings = { nav.push(Route.Settings) }
    var open by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Unspecified) }
    val hold = rememberHoldMenu(onHome = openHome, onSettings = openSettings)
    val track = Modifier
        .onGloballyPositioned { c ->
            origin = c.positionOnScreen() + Offset(c.size.width / 2f, c.size.height / 2f)
        }
        // The avatar sits in the left edge's back-gesture zone; a slide that starts on it is ours.
        .systemGestureExclusion()
        .then(hold.modifier)
    Box(modifier.then(track)) {
        if (single != null) {
            single { open = true }
        } else {
            IconButton(
                onClick = { open = true },
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(size + 8.dp),
            ) {
                BilibiliAvatar(size)
            }
        }
        HoldFan(hold)
    }
    if (open) {
        AccountPanel(
            origin = origin,
            onAccount = {
                open = false
                openHome()
            },
            onSettings = {
                open = false
                openSettings()
            },
            onDismiss = { open = false },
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

@Composable
private fun AccountPanel(
    origin: Offset,
    onAccount: () -> Unit,
    onSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val user by Account.user.collectAsState()
    val scope = LocalToastScope.current ?: rememberCoroutineScope()
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    val spatial = YoinMotion.defaultSpatialSpec<Float>()
    val fastSpatial = YoinMotion.fastSpatialSpec<Float>()
    LaunchedEffect(Unit) { progress.animateTo(1f, spatial) }
    var leaving by remember { mutableStateOf(false) }
    fun leave(then: () -> Unit) {
        if (leaving) return
        leaving = true
        scope.launch {
            progress.animateTo(0f, fastSpatial)
            then()
        }
    }
    Dialog(
        onDismissRequest = { leave(onDismiss) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        var rootOnScreen by remember { mutableStateOf(Offset.Zero) }
        var cardCenter by remember { mutableStateOf(Offset.Unspecified) }
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { rootOnScreen = it.positionOnScreen() }
                .drawBehind { drawRect(Color.Black.copy(alpha = 0.32f * progress.value.coerceIn(0f, 1f))) }
                .pointerInput(Unit) { detectTapGestures { leave(onDismiss) } },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 440.dp)
                    .fillMaxWidth()
                    .onGloballyPositioned { c ->
                        cardCenter = c.positionInRoot() + Offset(c.size.width / 2f, c.size.height / 2f)
                    }
                    .graphicsLayer {
                        val p = progress.value
                        val from = if (origin.isSpecified && cardCenter.isSpecified) origin - rootOnScreen - cardCenter else Offset.Zero
                        translationX = from.x * (1f - p)
                        translationY = from.y * (1f - p)
                        val scale = 0.12f + 0.88f * p
                        scaleX = scale
                        scaleY = scale
                        alpha = (p * 2.5f).coerceIn(0f, 1f)
                        shape = RoundedCornerShape(32.dp)
                        clip = true
                    }
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)) {
                    Text("账号", style = MaterialTheme.typography.headlineSmall)
                }
                AccountBlockRow(user = user, onClick = { leave(onAccount) })
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .clickable { leave(onSettings) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Icon(YoinSymbols.Settings, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("设置", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Icon(YoinSymbols.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun AccountBlockRow(user: UserInfo?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BilibiliAvatar(48.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                user?.name?.ifEmpty { null } ?: "未登录",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (user != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                    Stat(Fmt.count(user.following.toLong()), "关注")
                    Stat(Fmt.count(user.follower.toLong()), "粉丝")
                    Stat(if (user.coins % 1.0 == 0.0) user.coins.toLong().toString() else "%.1f".format(user.coins), "硬币")
                    Stat("LV${user.level}", "等级", hide = false)
                }
            }
        }
        if (user == null) {
            Text(
                "登录",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Icon(YoinSymbols.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Stat(value: String, label: String, hide: Boolean = true) {
    Column {
        FameCount(
            value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            hide = hide,
            self = true,
        )
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
