package com.gpo.pilipala.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.ui.components.seam.seamText
import com.gpo.yoin.symbols.YoinSymbols

/** Horizontal page margin for main-tab headers and chrome: 16dp on phones, 24dp from Medium up. */
fun mainTabHorizontalMargin(availableWidth: Dp): Dp = if (availableWidth < 600.dp) 16.dp else 24.dp

/** Lets a full-line item inside a padded lazy list/grid span back to the container edges. */
fun Modifier.bleedHorizontal(horizontal: Dp): Modifier = layout { measurable, constraints ->
    val px = horizontal.roundToPx()
    val w = constraints.maxWidth + px * 2
    val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-px, 0) }
}

/**
 * Shared main-tab header (排行 / 动态 / 收藏) matching DynamicsScreen's baseline typography and
 * coordinates. Uses a custom [Layout] so an optional [trailing] button (e.g. Fav's 48dp avatar)
 * centres vertically against the title without pushing the title down.
 */
@Composable
fun MainTabHeader(
    title: String,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 16.dp,
    topPadding: Dp = 16.dp,
    bottomPadding: Dp = 4.dp,
    trailingOpticalInset: Dp = 0.dp,
    trailing: (@Composable () -> Unit)? = null,
) {
    val titleStyle = MaterialTheme.typography.headlineMedium
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            Text(
                text = title,
                style = titleStyle,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .seamText(titleStyle.fontSize)
                    .semantics { heading() },
            )
            if (trailing != null) {
                Box { trailing() }
            }
        },
    ) { measurables, constraints ->
        val hPadPx = horizontalPadding.roundToPx()
        val topPx = topPadding.roundToPx()
        val bottomPx = bottomPadding.roundToPx()
        val trailingPlaceable = measurables.getOrNull(1)?.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val endPadPx = (hPadPx - trailingOpticalInset.roundToPx()).coerceAtLeast(4.dp.roundToPx())
        val reservedEnd = if (trailingPlaceable != null) trailingPlaceable.width + endPadPx + 12.dp.roundToPx() else hPadPx
        val titleMaxWidth = (constraints.maxWidth - hPadPx - reservedEnd).coerceAtLeast(0)
        val titlePlaceable = measurables[0].measure(constraints.copy(minWidth = 0, maxWidth = titleMaxWidth, minHeight = 0))

        val trailingY = if (trailingPlaceable != null) {
            (topPx + (titlePlaceable.height - trailingPlaceable.height) / 2).coerceAtLeast(0)
        } else 0
        val height = maxOf(
            topPx + titlePlaceable.height + bottomPx,
            if (trailingPlaceable != null) trailingY + trailingPlaceable.height else 0,
        )
        layout(constraints.maxWidth, height) {
            titlePlaceable.placeRelative(hPadPx, topPx)
            trailingPlaceable?.placeRelative(
                constraints.maxWidth - endPadPx - trailingPlaceable.width,
                trailingY,
            )
        }
    }
}

/** Back button using the Yoin Symbols glyph (auto-mirrored). */
@Composable
fun BackButton(onClick: (() -> Unit)? = null) {
    val nav = LocalNavigator.current
    IconButton(onClick = { onClick?.invoke() ?: nav.pop() }) {
        Icon(YoinSymbols.Back, contentDescription = "返回")
    }
}

/** Standard pushed-page bar. Title is a label (no subtitles that narrate). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PiliTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    showBack: Boolean = true,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = modifier,
        navigationIcon = { if (showBack) BackButton(onBack) },
        actions = actions,
        scrollBehavior = scrollBehavior,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = containerColor,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    )
}

/**
 * Expressive large flexible bar for list pages (收藏夹 / 历史 / 设置). It keeps the
 * page colour when content scrolls under it: the list's seam (ui/components/seam,
 * the tide line) is what parts them, so a tinted bar would draw a hard edge.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PiliLargeTopBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    showBack: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
) {
    LargeFlexibleTopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        subtitle = subtitle?.let { { Text(it, maxLines = 1) } },
        modifier = modifier,
        navigationIcon = { if (showBack) BackButton(onBack) },
        actions = actions,
        scrollBehavior = scrollBehavior,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surface,
        ),
    )
}
