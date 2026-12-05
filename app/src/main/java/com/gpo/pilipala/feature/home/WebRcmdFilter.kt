package com.gpo.pilipala.feature.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.ui.components.SheetInsets
import com.gpo.pilipala.ui.components.VideoItem
import com.gpo.pilipala.ui.components.rememberSheetProperties
import com.gpo.pilipala.ui.theme.ContinuousRoundedCornerShape
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols

// ── Feature-owned Web recommend pool & title block settings ──────────────────

internal const val WebRcmdFetchSize = 24

/** Target item count per Web recommend refresh/page (8, 10, 12, or 16). */
internal val RcmdWebDisplayCount = AppSettings.register("rcmd_web_display_count", 12)

/** Blocked title rules for recommendations, one per line (`grep -i` keyword or `/regex/`). */
internal val RcmdTitleBlockRules = AppSettings.register("rcmd_title_block_rules", "")

@Immutable
internal data class WebRcmdCandidate(
    val item: VideoItem,
    val followed: Boolean,
)

// ── Title block rules & grep -i / regex matcher ─────────────────────────────

internal object RcmdTitleRules {
    fun isRegex(rule: String): Boolean = rule.length >= 3 && rule.startsWith('/') && rule.endsWith('/')

    fun normalize(rawRule: String): String {
        val trimmed = rawRule.trim()
        return if (trimmed.isEmpty() || trimmed == "//") "" else trimmed
    }

    fun parse(raw: String): List<String> =
        raw.split('\n')
            .map(::normalize)
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }

    fun join(rules: List<String>): String = rules.joinToString("\n")

    /** What the list shows: regex rules drop their enclosing slashes; keywords stay as-is. */
    fun display(rule: String): String = if (isRegex(rule)) rule.substring(1, rule.length - 1) else rule

    fun validRegex(pattern: String): Boolean = runCatching { Regex(pattern) }.isSuccess

    /** Splits comma / Chinese comma / newline separated plain keyword entries and deduplicates them. */
    fun splitPlainInput(input: String): List<String> =
        input.split(',', '，', '\n')
            .map(::normalize)
            .filter { it.isNotEmpty() && !isRegex(it) }
            .distinctBy { it.lowercase() }

    fun add(rule: String) {
        val normalized = normalize(rule)
        if (normalized.isEmpty()) return
        if (isRegex(normalized) && !validRegex(display(normalized))) return
        val list = parse(RcmdTitleBlockRules.value)
        if (list.any { it.equals(normalized, ignoreCase = true) }) return
        AppSettings.set(RcmdTitleBlockRules, join(list + normalized))
    }

    fun addPlainBatch(input: String) {
        val incoming = splitPlainInput(input)
        if (incoming.isEmpty()) return
        val current = parse(RcmdTitleBlockRules.value)
        val merged = (current + incoming).distinctBy { it.lowercase() }
        if (merged.size != current.size) {
            AppSettings.set(RcmdTitleBlockRules, join(merged))
        }
    }

    fun remove(rule: String) {
        val normalized = normalize(rule)
        val remaining = parse(RcmdTitleBlockRules.value).filterNot { it.equals(normalized, ignoreCase = true) }
        AppSettings.set(RcmdTitleBlockRules, join(remaining))
    }

    fun clear() {
        if (RcmdTitleBlockRules.value.isNotEmpty()) {
            AppSettings.set(RcmdTitleBlockRules, "")
        }
    }
}

@Immutable
internal class RcmdTitleFilterSpec(
    val keywords: List<String>,
    val regexes: List<Regex>,
) {
    val isEmpty: Boolean get() = keywords.isEmpty() && regexes.isEmpty()

    /** Matches like `grep -i` (case-insensitive substring) or `grep -iE` (`/regex/`). */
    fun matchesTitle(title: String): Boolean {
        if (isEmpty || title.isEmpty()) return false
        if (keywords.isNotEmpty()) {
            val lower = title.lowercase()
            if (keywords.any { lower.contains(it) }) return true
        }
        return regexes.any { it.containsMatchIn(title) }
    }

    companion object {
        fun of(raw: String): RcmdTitleFilterSpec {
            val keywords = ArrayList<String>()
            val regexes = ArrayList<Regex>()
            for (rule in RcmdTitleRules.parse(raw)) {
                if (RcmdTitleRules.isRegex(rule)) {
                    runCatching { Regex(rule.substring(1, rule.length - 1), RegexOption.IGNORE_CASE) }
                        .getOrNull()?.let(regexes::add)
                } else {
                    keywords.add(rule.lowercase())
                }
            }
            return RcmdTitleFilterSpec(keywords, regexes)
        }
    }
}

// ── Homogeneous row pairing & layout helpers ────────────────────────────────

internal fun webTargetRows(targetCount: Int, columns: Int): Int {
    val safeTarget = targetCount.coerceAtLeast(1)
    if (columns <= 1) return safeTarget
    return ((safeTarget + columns / 2) / columns).coerceAtLeast(1)
}

/**
 * Streams [candidates] into height-matched full rows (either all tall or all compact single-line
 * cards per row) up to [webTargetRows], discarding leftover odd singletons so no mixed-height rows
 * or short counts appear when selecting from the 24-item pool.
 */
internal fun <T> selectHomogeneousBatch(
    candidates: List<T>,
    targetCount: Int,
    columns: Int,
    isTall: ((T) -> Boolean)?,
): List<T> {
    if (candidates.isEmpty()) return emptyList()
    if (columns <= 1 || isTall == null) return candidates.take(targetCount.coerceAtLeast(1))
    val targetRows = webTargetRows(targetCount, columns)
    val completedRows = ArrayList<List<T>>(targetRows)
    val pendingTall = ArrayList<T>(columns)
    val pendingShort = ArrayList<T>(columns)
    for (item in candidates) {
        val bucket = if (isTall(item)) pendingTall else pendingShort
        bucket.add(item)
        if (bucket.size == columns) {
            completedRows.add(bucket.toList())
            bucket.clear()
            if (completedRows.size == targetRows) break
        }
    }
    return if (completedRows.isNotEmpty()) {
        completedRows.flatten()
    } else {
        candidates.take(columns)
    }
}

/**
 * Computes item indices belonging to full compact (all 1-line title) visual rows so
 * `VideoCardV` can collapse redundant two-line reserve spacing without re-ordering items.
 * Splits cleanly around [anchorIndex] when a full-span `LastSeenBanner` separates old & new rows.
 */
internal fun <T> compactRowIndices(
    items: List<T>,
    columns: Int,
    anchorIndex: Int,
    isTall: (T) -> Boolean,
): Set<Int> {
    if (columns <= 1 || items.isEmpty()) return emptySet()
    val out = HashSet<Int>()
    fun scanRange(start: Int, end: Int) {
        var rowStart = start
        while (rowStart + columns <= end) {
            var allShort = true
            for (i in rowStart until rowStart + columns) {
                if (isTall(items[i])) {
                    allShort = false
                    break
                }
            }
            if (allShort) {
                for (i in rowStart until rowStart + columns) out.add(i)
            }
            rowStart += columns
        }
    }
    if (anchorIndex in 1 until items.size) {
        scanRange(0, anchorIndex)
        scanRange(anchorIndex, items.size)
    } else {
        scanRange(0, items.size)
    }
    return out
}

// ── Title block settings sheet ──────────────────────────────────────────────

/**
 * Recommend title-block sheet: M3 Expressive chip cloud with inline count,
 * two-step clear confirmation, keyword (comma-batch, `grep -i`) or `/regex/` entry,
 * and tactile removal.
 */
@Composable
internal fun RcmdTitleBlockSheet(onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = LocalHapticFeedback.current
    val raw by RcmdTitleBlockRules.state.collectAsState()
    val rules = remember(raw) { RcmdTitleRules.parse(raw) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(rules.size) { confirmClear = false }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        contentWindowInsets = SheetInsets,
        properties = rememberSheetProperties(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "标题屏蔽",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                AnimatedVisibility(
                    visible = rules.isNotEmpty(),
                    enter = fadeIn(YoinMotion.defaultEffectsSpec()) + scaleIn(YoinMotion.fastSpatialSpec(), initialScale = 0.7f),
                    exit = fadeOut(YoinMotion.fastEffectsSpec()) + scaleOut(YoinMotion.fastSpatialSpec(), targetScale = 0.7f),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Text(
                            rules.size.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                AnimatedVisibility(
                    visible = rules.size >= 2,
                    enter = fadeIn(YoinMotion.defaultEffectsSpec()),
                    exit = fadeOut(YoinMotion.fastEffectsSpec()),
                ) {
                    val clearBg by animateColorAsState(
                        if (confirmClear) MaterialTheme.colorScheme.errorContainer else Color.Transparent,
                        YoinMotion.defaultEffectsSpec(),
                        label = "clearRulesBg",
                    )
                    val clearFg by animateColorAsState(
                        if (confirmClear) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        YoinMotion.defaultEffectsSpec(),
                        label = "clearRulesFg",
                    )
                    Surface(
                        onClick = {
                            if (confirmClear) {
                                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                RcmdTitleRules.clear()
                                confirmClear = false
                            } else {
                                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                confirmClear = true
                            }
                        },
                        shape = CircleShape,
                        color = clearBg,
                        contentColor = clearFg,
                    ) {
                        Text(
                            if (confirmClear) "确认清空" else "清空",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            RcmdTitleBlockEditor(rules = rules)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RcmdTitleBlockEditor(
    rules: List<String>,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var input by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
    val plainBatch = remember(input, regex) {
        if (regex) emptyList() else RcmdTitleRules.splitPlainInput(input)
    }
    val valid = if (regex) {
        input.isNotBlank() && RcmdTitleRules.validRegex(input.trim())
    } else {
        plainBatch.isNotEmpty()
    }
    val submit = {
        if (valid) {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            if (regex) {
                RcmdTitleRules.add("/${input.trim()}/")
            } else {
                RcmdTitleRules.addPlainBatch(input)
            }
            input = ""
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
            listOf(false to "关键词", true to "正则").forEachIndexed { i, (isRegex, label) ->
                ToggleButton(
                    checked = regex == isRegex,
                    onCheckedChange = {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        regex = isRegex
                    },
                    shapes = if (i == 0) ButtonGroupDefaults.connectedLeadingButtonShapes() else ButtonGroupDefaults.connectedTrailingButtonShapes(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(label)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(
                value = input,
                onValueChange = { input = it.replace("\n", "") },
                modifier = Modifier.weight(1f),
                placeholder = { Text(if (regex) "正则表达式" else "标题关键词") },
                singleLine = true,
                isError = regex && input.isNotBlank() && !valid,
                shape = CircleShape,
                textStyle = MaterialTheme.typography.bodyLarge,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    errorContainerColor = MaterialTheme.colorScheme.errorContainer,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                    errorIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            FilledIconButton(
                onClick = submit,
                enabled = valid,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(52.dp),
            ) {
                Icon(YoinSymbols.Add, contentDescription = "添加")
            }
        }
        val bodyEnter = YoinMotion.defaultEffectsSpec<Float>()
        val bodyExit = YoinMotion.fastEffectsSpec<Float>()
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(YoinMotion.defaultSpatialSpec()),
            shape = ContinuousRoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            AnimatedContent(
                targetState = rules.isEmpty(),
                transitionSpec = {
                    fadeIn(bodyEnter) togetherWith fadeOut(bodyExit)
                },
                label = "titleBlockBody",
            ) { empty ->
                if (empty) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerHighest,
                                    MaterialShapes.Cookie9Sided.toShape(),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                YoinSymbols.Block,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Text(
                            "暂无屏蔽规则",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rules.forEach { rule ->
                            TitleRuleChip(
                                rule = rule,
                                onRemove = {
                                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    RcmdTitleRules.remove(rule)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TitleRuleChip(
    rule: String,
    onRemove: () -> Unit,
) {
    val isRegex = RcmdTitleRules.isRegex(rule)
    val label = RcmdTitleRules.display(rule)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed) 8.dp else 12.dp,
        animationSpec = YoinMotion.fastSpatialSpec(),
        label = "titleRuleCorner",
    )
    val scheme = MaterialTheme.colorScheme
    val container = if (isRegex) scheme.tertiaryContainer else scheme.secondaryContainer
    val content = if (isRegex) scheme.onTertiaryContainer else scheme.onSecondaryContainer

    Surface(
        onClick = onRemove,
        interactionSource = interaction,
        shape = ContinuousRoundedCornerShape(corner),
        color = container,
        contentColor = content,
        modifier = Modifier.semantics {
            role = Role.Button
            contentDescription = "移除 $label"
        },
    ) {
        Row(
            Modifier
                .heightIn(min = 36.dp)
                .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isRegex) {
                Surface(
                    shape = CircleShape,
                    color = content.copy(alpha = 0.14f),
                    contentColor = content,
                ) {
                    Text(
                        "正则",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                YoinSymbols.Close,
                contentDescription = null,
                tint = content.copy(alpha = 0.72f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
