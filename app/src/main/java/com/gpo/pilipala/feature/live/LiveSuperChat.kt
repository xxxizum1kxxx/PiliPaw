package com.gpo.pilipala.feature.live

import android.util.LruCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.core.util.Images
import com.gpo.pilipala.feature.player.PlayerLiveOverlayScope
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.ui.components.SheetInsets
import com.gpo.pilipala.ui.components.centered
import com.gpo.pilipala.ui.components.rememberSheetProperties
import com.gpo.pilipala.ui.components.sheetContentPadding
import com.gpo.pilipala.ui.theme.LocalPiliDark
import com.gpo.pilipala.ui.theme.YoinContainerShapes
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.pilipala.ui.theme.YoinShapeTokens
import com.gpo.pilipala.ui.theme.withTabularFigures
import com.gpo.yoin.symbols.YoinSymbols
import dynamiccolor.ColorSpec
import dynamiccolor.DynamicScheme
import hct.Hct
import kotlinx.coroutines.delay
import scheme.SchemeExpressive

/** Six standard Bilibili SC price tiers mapped to 0..5. */
internal fun superChatTierIndex(price: Int): Int = when {
    price >= 2000 -> 5
    price >= 1000 -> 4
    price >= 500 -> 3
    price >= 100 -> 2
    price >= 50 -> 1
    else -> 0
}

private val TierSeeds = intArrayOf(
    0xFF2B6CB0.toInt(), // < 50: sky blue
    0xFF00838F.toInt(), // 50..99: cyan teal
    0xFFD49B00.toInt(), // 100..499: amber gold
    0xFFD96B27.toInt(), // 500..999: warm orange
    0xFFC8326E.toInt(), // 1000..1999: sakura magenta
    0xFFC62828.toInt(), // >= 2000: crimson
)

/**
 * Tonal color set for a SuperChat tier generated with MCU `SchemeExpressive` (`SPEC_2025`),
 * cached across recompositions so tier cards and liquid pills share consistent MD3E contrast.
 */
@Immutable
internal data class SuperChatPalette(
    val headerBg: Color,
    val headerFg: Color,
    val bodyBg: Color,
    val bodyFg: Color,
    val pillTrack: Color,
    val pillFill: Color,
    val pillFg: Color,
    val avatarBg: Color,
    val avatarFg: Color,
    val fsTrack: Color,
    val fsFill: Color,
    val fsHeaderBg: Color,
    val fsBodyBg: Color,
) {
    companion object {
        private data class CacheKey(val tier: Int, val dark: Boolean)

        private val cache = LruCache<CacheKey, SuperChatPalette>(16)

        fun forPrice(price: Int, dark: Boolean): SuperChatPalette {
            val tier = superChatTierIndex(price)
            val key = CacheKey(tier, dark)
            cache.get(key)?.let { return it }
            val s = SchemeExpressive(
                sourceColorHct = Hct.fromInt(TierSeeds[tier]),
                isDark = dark,
                contrastLevel = 0.0,
                specVersion = ColorSpec.SpecVersion.SPEC_2025,
                platform = DynamicScheme.Platform.PHONE,
            )
            val primary = Color(s.primary)
            val onPrimary = Color(s.onPrimary)
            val primaryContainer = Color(s.primaryContainer)
            val onPrimaryContainer = Color(s.onPrimaryContainer)
            val surfaceLowest = Color(s.surfaceContainerLowest)
            val surfaceHigh = Color(s.surfaceContainerHigh)

            val pillTrack = if (dark) {
                lerp(surfaceLowest, primaryContainer, 0.55f)
            } else {
                lerp(surfaceHigh, primaryContainer, 0.55f)
            }
            val pillFill = if (dark) {
                lerp(primaryContainer, primary, 0.18f)
            } else {
                lerp(primaryContainer, primary, 0.20f)
            }
            val palette = SuperChatPalette(
                headerBg = primary,
                headerFg = onPrimary,
                bodyBg = primaryContainer,
                bodyFg = onPrimaryContainer,
                pillTrack = pillTrack,
                pillFill = pillFill,
                pillFg = onPrimaryContainer,
                avatarBg = if (dark) primaryContainer else primary,
                avatarFg = if (dark) onPrimaryContainer else onPrimary,
                fsTrack = pillTrack.copy(alpha = 0.56f),
                fsFill = lerp(primaryContainer, primary, 0.28f).copy(alpha = 0.84f),
                fsHeaderBg = primary.copy(alpha = 0.90f),
                fsBodyBg = primaryContainer.copy(alpha = 0.78f),
            )
            cache.put(key, palette)
            return palette
        }
    }
}

@Composable
internal fun rememberSuperChatPalette(price: Int, dark: Boolean = LocalPiliDark.current): SuperChatPalette =
    remember(price, dark) { SuperChatPalette.forPrice(price, dark) }

private fun formatCountdown(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    val sec = s % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

/**
 * Circular user avatar with zero border; falls back to the sender's nickname initial
 * inside a tier-tinted circle when no face URL is available or loading fails.
 */
@Composable
internal fun SuperChatAvatar(
    face: String,
    initial: String,
    size: Dp,
    fallbackBg: Color,
    fallbackFg: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val model = with(density) { Images.thumb(face, (size * 2).roundToPx()) }
    var failed by remember(model) { mutableStateOf(false) }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(fallbackBg)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.labelSmall.centered(),
            fontWeight = FontWeight.Bold,
            color = fallbackFg,
            maxLines = 1,
        )
        if (model.isNotEmpty() && !failed) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Horizontally scrollable liquid-countdown capsule strip shared by non-fullscreen and fullscreen.
 * Uses generous vertical padding so the selected white ring is never clipped, and dissolves its
 * trailing edge with `BlendMode.DstIn` while more capsules remain off-screen to the right.
 */
@Composable
private fun SuperChatCapsuleStrip(
    items: List<SuperChatItem>,
    selectedId: Long?,
    nowSec: Long,
    fullscreen: Boolean,
    onSelect: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val headId = items.firstOrNull()?.id
    var lastHeadId by remember { mutableStateOf(headId) }
    LaunchedEffect(headId) {
        if (headId != null && lastHeadId != null && headId != lastHeadId && listState.firstVisibleItemIndex <= 1) {
            listState.animateScrollToItem(0)
        }
        lastHeadId = headId
    }
    val showTailFade by remember { derivedStateOf { listState.canScrollForward } }
    val tailAlpha by animateFloatAsState(
        targetValue = if (showTailFade) 1f else 0f,
        animationSpec = YoinMotion.fastEffectsSpec(),
        label = "scTailFade",
    )
    val darkPalette = fullscreen || LocalPiliDark.current
    val ringColor = if (darkPalette) Color.White else MaterialTheme.colorScheme.onSurface

    LazyRow(
        state = listState,
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val a = tailAlpha
                if (a > 0.01f && size.width > 0f) {
                    val fadeW = minOf(28.dp.toPx(), size.width * 0.35f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Black, Color.Black.copy(alpha = 1f - a)),
                            startX = size.width - fadeW,
                            endX = size.width,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
            },
        contentPadding = PaddingValues(start = 6.dp, end = 24.dp, top = 5.dp, bottom = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(items, key = { it.id }) { sc ->
            SuperChatCapsule(
                sc = sc,
                selected = sc.id == selectedId,
                nowSec = nowSec,
                fullscreen = fullscreen,
                darkPalette = darkPalette,
                ringColor = ringColor,
                onClick = { onSelect(sc.id) },
            )
        }
    }
}

@Composable
private fun SuperChatCapsule(
    sc: SuperChatItem,
    selected: Boolean,
    nowSec: Long,
    fullscreen: Boolean,
    darkPalette: Boolean,
    ringColor: Color,
    onClick: () -> Unit,
) {
    val palette = rememberSuperChatPalette(sc.price, dark = darkPalette)
    val fraction by animateFloatAsState(
        targetValue = sc.remainingFraction(nowSec),
        animationSpec = YoinMotion.defaultEffectsSpec(),
        label = "scCapsuleFill",
    )
    val trackColor = if (fullscreen) palette.fsTrack else palette.pillTrack
    val fillColor = if (fullscreen) palette.fsFill else palette.pillFill

    // Outer wrapper gives 2dp ring + 2dp breathing room cleanly outside the clipped inner pill.
    Box(
        modifier = Modifier
            .clip(YoinShapeTokens.Full)
            .background(if (selected) ringColor else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(2.dp),
    ) {
        Row(
            modifier = Modifier
                .height(30.dp)
                .clip(YoinShapeTokens.Full)
                .background(trackColor)
                .drawBehind {
                    val w = size.width * fraction.coerceIn(0f, 1f)
                    if (w > 0.5f) {
                        drawRect(color = fillColor, size = Size(w, size.height))
                    }
                }
                .padding(start = 4.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            SuperChatAvatar(
                face = sc.face,
                initial = sc.initial,
                size = 22.dp,
                fallbackBg = palette.avatarBg,
                fallbackFg = palette.avatarFg,
            )
            Text(
                text = "¥${sc.price}",
                style = MaterialTheme.typography.labelMedium.withTabularFigures().centered(),
                fontWeight = FontWeight.Bold,
                color = palette.pillFg,
                maxLines = 1,
            )
        }
    }
}

// ── Non-Fullscreen: Pinned Strip + Inline Expand + Active SC Menu Sheet ────────

@Composable
internal fun PinnedSuperChatSection(vm: LiveRoomViewModel, modifier: Modifier = Modifier) {
    val actives = vm.activeSuperChats
    val haptic = LocalHapticFeedback.current
    var selectedId by rememberSaveable(vm.roomId) { mutableStateOf<Long?>(null) }
    var sheetOpen by remember { mutableStateOf(false) }

    val hasSelected = selectedId != null && actives.any { it.id == selectedId }
    LaunchedEffect(actives.isEmpty(), hasSelected) {
        if (selectedId != null && !hasSelected) {
            selectedId = null
        }
        if (actives.isEmpty()) {
            sheetOpen = false
        }
    }

    val selectedSc = selectedId?.let { id -> actives.firstOrNull { it.id == id } }

    AnimatedVisibility(
        visible = actives.isNotEmpty(),
        enter = fadeIn(YoinMotion.defaultEffectsSpec()) + expandVertically(YoinMotion.defaultSpatialSpec()),
        exit = fadeOut(YoinMotion.fastEffectsSpec()) + shrinkVertically(YoinMotion.fastSpatialSpec()),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 10.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SuperChatCapsuleStrip(
                    items = actives,
                    selectedId = if (sheetOpen) null else selectedSc?.id,
                    nowSec = vm.nowEpochSec,
                    fullscreen = false,
                    onSelect = { id ->
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        sheetOpen = false
                        selectedId = if (selectedId == id) null else id
                    },
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                        sheetOpen = true
                    },
                    shape = YoinShapeTokens.Full,
                    color = if (sheetOpen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (sheetOpen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                ) {
                    Row(
                        modifier = Modifier.height(32.dp).padding(horizontal = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "SC",
                            style = MaterialTheme.typography.labelMedium.centered(),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = actives.size.toString(),
                            style = MaterialTheme.typography.labelMedium.withTabularFigures().centered(),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = selectedSc != null && !sheetOpen,
                enter = fadeIn(YoinMotion.defaultEffectsSpec()) + expandVertically(YoinMotion.defaultSpatialSpec()),
                exit = fadeOut(YoinMotion.fastEffectsSpec()) + shrinkVertically(YoinMotion.fastSpatialSpec()),
            ) {
                val motion = MaterialTheme.motionScheme
                AnimatedContent(
                    targetState = selectedSc,
                    transitionSpec = {
                        fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                    },
                    label = "inlineSelectedSc",
                ) { sc ->
                    if (sc != null) {
                        InlineSuperChatCard(
                            sc = sc,
                            nowSec = vm.nowEpochSec,
                            roomEmotes = vm.roomEmotes,
                            onClose = { selectedId = null },
                            modifier = Modifier
                                .padding(horizontal = 10.dp)
                                .padding(top = 2.dp, bottom = 6.dp),
                        )
                    }
                }
            }
        }
    }

    if (sheetOpen && actives.isNotEmpty()) {
        ActiveSuperChatSheet(
            items = actives,
            nowSec = vm.nowEpochSec,
            roomEmotes = vm.roomEmotes,
            onPick = { id ->
                selectedId = id
                sheetOpen = false
            },
            onDismiss = { sheetOpen = false },
        )
    }
}

@Composable
private fun InlineSuperChatCard(
    sc: SuperChatItem,
    nowSec: Long,
    roomEmotes: Map<String, LiveEmote>,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nav = LocalNavigator.current
    val palette = rememberSuperChatPalette(sc.price)
    val remainText = formatCountdown(sc.remainingSeconds(nowSec))

    Column(modifier.fillMaxWidth().clip(YoinContainerShapes.Card)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.headerBg)
                .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SuperChatAvatar(
                face = sc.face,
                initial = sc.initial,
                size = 28.dp,
                fallbackBg = palette.avatarBg,
                fallbackFg = palette.avatarFg,
                onClick = if (sc.uid > 0L) ({ nav.push(Route.Member(sc.uid, sc.face, sc.name)) }) else null,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = sc.name.ifEmpty { "匿名" },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.headerFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                sc.medal?.let { MedalChip(it) }
            }
            Text(
                text = remainText,
                style = MaterialTheme.typography.labelMedium.withTabularFigures(),
                color = palette.headerFg.copy(alpha = 0.8f),
            )
            Text(
                text = "¥${sc.price}",
                style = MaterialTheme.typography.titleSmall.withTabularFigures(),
                fontWeight = FontWeight.Bold,
                color = palette.headerFg,
            )
            IconButton(
                onClick = onClose,
                shapes = IconButtonDefaults.shapes(),
                colors = IconButtonDefaults.iconButtonColors(contentColor = palette.headerFg),
                modifier = Modifier.size(32.dp),
            ) {
                Icon(YoinSymbols.Close, contentDescription = "收起", modifier = Modifier.size(16.dp))
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.bodyBg)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            EmoteText(
                text = sc.message,
                emots = sc.emots,
                roomEmotes = roomEmotes,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.bodyFg,
            )
            if (sc.messageTrans.isNotEmpty()) {
                Text(
                    text = sc.messageTrans,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.bodyFg.copy(alpha = 0.78f),
                )
            }
        }
    }
}

@Composable
private fun ActiveSuperChatSheet(
    items: List<SuperChatItem>,
    nowSec: Long,
    roomEmotes: Map<String, LiveEmote>,
    onPick: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val nav = LocalNavigator.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val density = LocalDensity.current
    val maxH = with(density) { (LocalWindowInfo.current.containerSize.height * 0.65f).toDp() }.coerceAtLeast(240.dp)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        contentWindowInsets = SheetInsets,
        properties = rememberSheetProperties(),
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxH)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "当前醒目留言",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Surface(
                    shape = YoinShapeTokens.Full,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = items.size.toString(),
                        style = MaterialTheme.typography.labelMedium.withTabularFigures().centered(),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = sheetContentPadding(horizontal = 16.dp, top = 6.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items, key = { it.id }) { sc ->
                    val palette = rememberSuperChatPalette(sc.price)
                    val fraction by animateFloatAsState(
                        targetValue = sc.remainingFraction(nowSec),
                        animationSpec = YoinMotion.defaultEffectsSpec(),
                        label = "sheetScFill",
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(YoinContainerShapes.Card)
                            .clickable { onPick(sc.id) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.pillTrack)
                                .drawBehind {
                                    val w = size.width * fraction.coerceIn(0f, 1f)
                                    if (w > 0.5f) drawRect(palette.pillFill, size = Size(w, size.height))
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SuperChatAvatar(
                                face = sc.face,
                                initial = sc.initial,
                                size = 28.dp,
                                fallbackBg = palette.avatarBg,
                                fallbackFg = palette.avatarFg,
                                onClick = if (sc.uid > 0L) ({
                                    onDismiss()
                                    nav.push(Route.Member(sc.uid, sc.face, sc.name))
                                }) else null,
                            )
                            Text(
                                text = sc.name.ifEmpty { "匿名" },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.pillFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            sc.medal?.let { MedalChip(it) }
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = formatCountdown(sc.remainingSeconds(nowSec)),
                                style = MaterialTheme.typography.labelMedium.withTabularFigures(),
                                color = palette.pillFg.copy(alpha = 0.8f),
                            )
                            Text(
                                text = "¥${sc.price}",
                                style = MaterialTheme.typography.titleSmall.withTabularFigures(),
                                fontWeight = FontWeight.Bold,
                                color = palette.headerBg,
                            )
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.bodyBg)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            EmoteText(
                                text = sc.message,
                                emots = sc.emots,
                                roomEmotes = roomEmotes,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.bodyFg,
                            )
                            if (sc.messageTrans.isNotEmpty()) {
                                Text(
                                    text = sc.messageTrans,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.bodyFg.copy(alpha = 0.78f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── Fullscreen: Bottom-Anchored Left 1/3 Zone (Top Detail Card + Bottom Strip) ──

@Composable
internal fun BoxScope.FullscreenSuperChatOverlay(
    vm: LiveRoomViewModel,
    scope: PlayerLiveOverlayScope,
    modifier: Modifier = Modifier,
) {
    val danmakuOn by AppSettings.danmakuEnabled.state.collectAsState()
    val actives = vm.activeSuperChats
    val visible = scope.fullscreen && !scope.locked && danmakuOn && actives.isNotEmpty()
    val haptic = LocalHapticFeedback.current
    var expandedId by rememberSaveable(vm.roomId) { mutableStateOf<Long?>(null) }
    var autoPeekToken by remember { mutableIntStateOf(0) }
    var lastSeenSeq by remember(vm.roomId) { mutableIntStateOf(vm.realtimeScSeq) }

    // Entering fullscreen starts collapsed; leaving fullscreen resets any open card.
    LaunchedEffect(scope.fullscreen) {
        if (!scope.fullscreen) {
            expandedId = null
            autoPeekToken = 0
        }
    }

    // Only brand-new live WebSocket SCs trigger the 5-second auto-peek.
    LaunchedEffect(vm.realtimeScSeq, visible) {
        if (vm.realtimeScSeq == lastSeenSeq) return@LaunchedEffect
        lastSeenSeq = vm.realtimeScSeq
        val incomingId = vm.latestRealtimeScId
        if (visible && incomingId > 0L && actives.any { it.id == incomingId }) {
            expandedId = incomingId
            autoPeekToken++
        }
    }

    LaunchedEffect(autoPeekToken) {
        if (autoPeekToken == 0) return@LaunchedEffect
        delay(5_000L)
        expandedId = null
        autoPeekToken = 0
    }

    val hasExpanded = expandedId != null && actives.any { it.id == expandedId }
    LaunchedEffect(hasExpanded) {
        if (expandedId != null && !hasExpanded) {
            expandedId = null
            autoPeekToken = 0
        }
    }

    val expandedSc = expandedId?.let { id -> actives.firstOrNull { it.id == id } }
    val cutout = if (scope.turned) Modifier else Modifier.windowInsetsPadding(WindowInsets.displayCutout)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(YoinMotion.defaultEffectsSpec()) + slideInVertically(YoinMotion.defaultSpatialSpec()) { it / 3 },
        exit = fadeOut(YoinMotion.fastEffectsSpec()) + slideOutVertically(YoinMotion.fastSpatialSpec()) { it / 3 },
        modifier = modifier
            .align(Alignment.BottomStart)
            .then(cutout)
            .padding(start = 12.dp, bottom = 10.dp)
            .graphicsLayer {
                val liftPx = (scope.bottomBand - 4.dp).toPx().coerceAtLeast(0f)
                translationY = -scope.reveal().coerceIn(0f, 1f) * liftPx
            }
            .fillMaxWidth(1f / 3f)
            .widthIn(min = 220.dp, max = 380.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Top: Expands upward on new SC (5s auto-peek) or capsule tap so bottom capsules never jump.
            AnimatedVisibility(
                visible = expandedSc != null,
                enter = fadeIn(YoinMotion.defaultEffectsSpec()) + expandVertically(
                    animationSpec = YoinMotion.defaultSpatialSpec(),
                    expandFrom = Alignment.Bottom,
                ),
                exit = fadeOut(YoinMotion.fastEffectsSpec()) + shrinkVertically(
                    animationSpec = YoinMotion.fastSpatialSpec(),
                    shrinkTowards = Alignment.Bottom,
                ),
            ) {
                val motion = MaterialTheme.motionScheme
                AnimatedContent(
                    targetState = expandedSc,
                    contentKey = { it?.id ?: 0L },
                    contentAlignment = Alignment.BottomStart,
                    transitionSpec = {
                        (fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 4 }) togetherWith
                            fadeOut(motion.fastEffectsSpec()) using
                            SizeTransform(clip = false) { _, _ -> motion.defaultSpatialSpec() }
                    },
                    label = "fullscreenScCard",
                ) { sc ->
                    if (sc != null) {
                        FullscreenSuperChatCard(
                            sc = sc,
                            nowSec = vm.nowEpochSec,
                            roomEmotes = vm.roomEmotes,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }

            // Bottom: Left-1/3 horizontal capsule strip pinned to the bottom edge.
            SuperChatCapsuleStrip(
                items = actives,
                selectedId = expandedSc?.id,
                nowSec = vm.nowEpochSec,
                fullscreen = true,
                onSelect = { id ->
                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    autoPeekToken = 0
                    expandedId = if (expandedId == id) null else id
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun FullscreenSuperChatCard(
    sc: SuperChatItem,
    nowSec: Long,
    roomEmotes: Map<String, LiveEmote>,
    modifier: Modifier = Modifier,
) {
    // PlayerChromeTheme is always dark in fullscreen.
    val palette = rememberSuperChatPalette(sc.price, dark = true)
    val remainText = formatCountdown(sc.remainingSeconds(nowSec))

    Column(modifier.fillMaxWidth().clip(YoinContainerShapes.Card)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.fsHeaderBg)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SuperChatAvatar(
                face = sc.face,
                initial = sc.initial,
                size = 22.dp,
                fallbackBg = palette.avatarBg,
                fallbackFg = palette.avatarFg,
            )
            Text(
                text = sc.name.ifEmpty { "匿名" },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = palette.headerFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = remainText,
                style = MaterialTheme.typography.labelSmall.withTabularFigures(),
                color = palette.headerFg.copy(alpha = 0.8f),
            )
            Text(
                text = "¥${sc.price}",
                style = MaterialTheme.typography.labelLarge.withTabularFigures(),
                fontWeight = FontWeight.Bold,
                color = palette.headerFg,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.fsBodyBg)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EmoteText(
                text = sc.message,
                emots = sc.emots,
                roomEmotes = roomEmotes,
                style = MaterialTheme.typography.bodySmall,
                color = palette.bodyFg,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (sc.messageTrans.isNotEmpty()) {
                Text(
                    text = sc.messageTrans,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.bodyFg.copy(alpha = 0.8f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
