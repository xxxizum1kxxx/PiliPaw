package com.gpo.pilipala.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gpo.pilipala.core.net.BiliClient
import com.gpo.pilipala.core.net.asArr
import com.gpo.pilipala.core.net.objects
import com.gpo.pilipala.core.net.str
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.ui.components.SheetInsets
import com.gpo.pilipala.ui.components.VideoItem
import com.gpo.pilipala.ui.components.rememberSheetProperties
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.pilipala.ui.theme.YoinShapeTokens
import com.gpo.yoin.symbols.YoinSymbols
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// ── Feature-owned Web recommend pool & tag filter settings ──────────────────

internal const val WebRcmdFetchSize = 24

/** Target item count per Web recommend refresh/page (8, 10, 12, or 16). */
internal val RcmdWebDisplayCount = AppSettings.register("rcmd_web_display_count", 12)

/** Blocked video tags for Web recommendations, one per line (`/pattern/` for regex). */
internal val RcmdBlockedTags = AppSettings.register("rcmd_web_blocked_tags", "")

@Immutable
internal data class WebRcmdCandidate(
    val item: VideoItem,
    val followed: Boolean,
)

// ── Tag rules & matcher ─────────────────────────────────────────────────────

internal object RcmdTagRules {
    fun isRegex(rule: String): Boolean = rule.length >= 3 && rule.startsWith('/') && rule.endsWith('/')

    fun normalize(rawRule: String): String {
        val trimmed = rawRule.trim()
        if (trimmed.isEmpty() || trimmed == "//") return ""
        if (isRegex(trimmed)) return trimmed
        return trimmed.trimStart('#').trim()
    }

    fun parse(raw: String): List<String> =
        raw.split('\n')
            .map(::normalize)
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }

    fun join(rules: List<String>): String = rules.joinToString("\n")

    /** What the list shows: regex rules drop their enclosing slashes; plain rules stay as-is. */
    fun display(rule: String): String = if (isRegex(rule)) rule.substring(1, rule.length - 1) else rule

    fun validRegex(pattern: String): Boolean = runCatching { Regex(pattern) }.isSuccess

    fun add(rule: String) {
        val normalized = normalize(rule)
        if (normalized.isEmpty()) return
        if (isRegex(normalized) && !validRegex(display(normalized))) return
        val list = parse(RcmdBlockedTags.value)
        if (list.any { it.equals(normalized, ignoreCase = true) }) return
        AppSettings.set(RcmdBlockedTags, join(list + normalized))
    }

    fun remove(rule: String) {
        val normalized = normalize(rule)
        val remaining = parse(RcmdBlockedTags.value).filterNot { it.equals(normalized, ignoreCase = true) }
        AppSettings.set(RcmdBlockedTags, join(remaining))
    }
}

@Immutable
internal class RcmdTagFilterSpec(
    val exactTags: Set<String>,
    val regexes: List<Regex>,
) {
    val isEmpty: Boolean get() = exactTags.isEmpty() && regexes.isEmpty()

    fun matches(tags: List<String>): Boolean {
        if (isEmpty || tags.isEmpty()) return false
        for (rawTag in tags) {
            val tag = rawTag.trim()
            if (tag.isEmpty()) continue
            if (tag.lowercase() in exactTags) return true
            if (regexes.any { it.containsMatchIn(tag) }) return true
        }
        return false
    }

    companion object {
        fun of(raw: String): RcmdTagFilterSpec {
            val exact = HashSet<String>()
            val regexes = ArrayList<Regex>()
            for (rule in RcmdTagRules.parse(raw)) {
                if (RcmdTagRules.isRegex(rule)) {
                    runCatching { Regex(rule.substring(1, rule.length - 1), RegexOption.IGNORE_CASE) }
                        .getOrNull()?.let(regexes::add)
                } else {
                    exact.add(rule.lowercase())
                }
            }
            return RcmdTagFilterSpec(exact, regexes)
        }
    }
}

// ── Bounded tag LRU cache & wave-based filtering ────────────────────────────

internal object WebTagCache {
    private const val MaxEntries = 512
    private const val ConcurrencyLimit = 6

    private val lock = Any()
    private val cache = object : LinkedHashMap<String, List<String>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>): Boolean =
            size > MaxEntries
    }

    fun getCached(bvid: String): List<String>? {
        if (bvid.isBlank()) return null
        return synchronized(lock) { cache[bvid] }
    }

    fun put(bvid: String, tags: List<String>) {
        if (bvid.isBlank()) return
        synchronized(lock) { cache[bvid] = tags }
    }

    suspend fun getOrFetch(bvid: String): List<String> {
        if (bvid.isBlank()) return emptyList()
        getCached(bvid)?.let { return it }
        return try {
            val el = BiliClient.getData("/x/tag/archive/tags", mapOf("bvid" to bvid))
            val tags = el.asArr?.objects()
                ?.map { it.str("tag_name").trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            put(bvid, tags)
            tags
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Filters [candidates] by blocked tag [spec] in waves using bounded concurrency.
     * Returns immediately with 0 extra tag requests when [spec] is empty, skips followed UPs
     * when [exemptFollowed] is enabled, and stops after wave 1 if [hasEnough] is already met.
     */
    suspend fun filterCandidatesByTags(
        candidates: List<WebRcmdCandidate>,
        spec: RcmdTagFilterSpec,
        exemptFollowed: Boolean,
        waveOneSize: Int,
        hasEnough: suspend (List<VideoItem>) -> Boolean,
        fetchTags: suspend (String) -> List<String> = ::getOrFetch,
    ): List<VideoItem> {
        if (candidates.isEmpty()) return emptyList()
        if (spec.isEmpty) return candidates.map { it.item }

        val firstWaveSize = waveOneSize.coerceAtLeast(1)
        val wave1 = candidates.take(firstWaveSize)
        val wave2 = candidates.drop(firstWaveSize)

        suspend fun filterWave(wave: List<WebRcmdCandidate>): List<VideoItem> = coroutineScope {
            val sem = Semaphore(ConcurrencyLimit)
            wave.map { candidate ->
                async {
                    val item = candidate.item
                    if ((candidate.followed && exemptFollowed) || item.bvid.isBlank()) {
                        item
                    } else {
                        val tags = sem.withPermit { fetchTags(item.bvid) }
                        if (spec.matches(tags)) null else item
                    }
                }
            }.awaitAll().filterNotNull()
        }

        val keptWave1 = filterWave(wave1)
        if (wave2.isEmpty() || hasEnough(keptWave1)) return keptWave1
        val keptWave2 = filterWave(wave2)
        return keptWave1 + keptWave2
    }
}

// ── Homogeneous row pairing & layout helpers ────────────────────────────────

internal fun webTargetRows(targetCount: Int, columns: Int): Int {
    val safeTarget = targetCount.coerceAtLeast(1)
    if (columns <= 1) return safeTarget
    return ((safeTarget + columns / 2) / columns).coerceAtLeast(1)
}

internal fun <T> hasEnoughHomogeneousRows(
    candidates: List<T>,
    targetCount: Int,
    columns: Int,
    isTall: ((T) -> Boolean)?,
): Boolean {
    if (columns <= 1 || isTall == null) return candidates.size >= targetCount.coerceAtLeast(1)
    val targetRows = webTargetRows(targetCount, columns)
    val tallCount = candidates.count(isTall)
    val shortCount = candidates.size - tallCount
    return (tallCount / columns) + (shortCount / columns) >= targetRows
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

// ── Blocked tags settings sheet ─────────────────────────────────────────────

private fun tagRuleShape(index: Int, count: Int): Shape {
    val big = 20.dp
    val small = 6.dp
    return RoundedCornerShape(
        topStart = if (index == 0) big else small,
        topEnd = if (index == 0) big else small,
        bottomStart = if (index == count - 1) big else small,
        bottomEnd = if (index == count - 1) big else small,
    )
}

/**
 * Web recommend blocked-tags sheet: add an exact tag name or `/regex/`, remove with one tap.
 * Mirrors [com.gpo.pilipala.feature.player.DanmakuBlockRulesSheet] in Yoin / M3 Expressive style.
 */
@Composable
internal fun RcmdBlockedTagsSheet(onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "屏蔽标签",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            RcmdBlockedTagsEditor()
        }
    }
}

@Composable
internal fun RcmdBlockedTagsEditor(modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    val raw by RcmdBlockedTags.state.collectAsState()
    val rules = remember(raw) { RcmdTagRules.parse(raw) }
    var input by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
    val candidate = remember(input, regex) {
        if (regex) "/${input.trim()}/" else RcmdTagRules.normalize(input)
    }
    val valid = if (regex) {
        input.isNotBlank() && RcmdTagRules.validRegex(input.trim())
    } else {
        candidate.isNotEmpty()
    }
    val submit = {
        if (valid) {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            RcmdTagRules.add(candidate)
            input = ""
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
            listOf(false to "标签", true to "正则").forEachIndexed { i, (isRegex, label) ->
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
                placeholder = { Text(if (regex) "正则表达式" else "标签名") },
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
        AnimatedVisibility(
            visible = rules.isNotEmpty(),
            enter = fadeIn(YoinMotion.defaultEffectsSpec()) + expandVertically(YoinMotion.defaultSpatialSpec()),
            exit = fadeOut(YoinMotion.fastEffectsSpec()) + shrinkVertically(YoinMotion.defaultSpatialSpec()),
        ) {
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 360.dp).animateContentSize(YoinMotion.defaultSpatialSpec()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(rules, key = { _, r -> r }) { i, rule ->
                    Surface(
                        shape = tagRuleShape(i, rules.size),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().animateItem(
                            fadeInSpec = YoinMotion.defaultEffectsSpec(),
                            placementSpec = YoinMotion.defaultSpatialSpec(),
                            fadeOutSpec = YoinMotion.fastEffectsSpec(),
                        ),
                    ) {
                        Row(
                            Modifier.heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                RcmdTagRules.display(rule),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (RcmdTagRules.isRegex(rule)) {
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    shape = YoinShapeTokens.Full,
                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                ) {
                                    Text(
                                        "正则",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    RcmdTagRules.remove(rule)
                                },
                                shapes = IconButtonDefaults.shapes(),
                            ) {
                                Icon(YoinSymbols.Close, contentDescription = "移除", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
