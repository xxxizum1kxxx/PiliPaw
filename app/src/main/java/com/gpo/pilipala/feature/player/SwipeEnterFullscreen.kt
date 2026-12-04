package com.gpo.pilipala.feature.player

import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.gpo.pilipala.ui.theme.LocalPageBackdrop
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.pilipala.ui.theme.YoinMotionRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.launch
import kotlin.math.hypot

internal const val MaxSwipeEnterZoom = 0.18f
internal const val MinSwipeEnterScale = 0.985f

internal val MinSwipeEnterSpan = 132.dp
internal val MaxSwipeEnterSpan = 196.dp
private val MaxEdgeBlurRadius = 18.dp
private const val VignetteStops = 12

internal fun swipeEnterSpanPx(heightPx: Int, minSpanPx: Float, maxSpanPx: Float): Float =
    (heightPx * 0.68f).coerceIn(minSpanPx, maxSpanPx)

internal fun swipeEnterScale(spatialProgress: Float): Float =
    (1f + MaxSwipeEnterZoom * spatialProgress).coerceAtLeast(MinSwipeEnterScale)

internal fun swipeEnterChromeAlpha(effectProgress: Float): Float =
    (1f - 3f * effectProgress.coerceIn(0f, 1f)).coerceIn(0f, 1f)

@Immutable
internal data class SwipeEnterSample(
    val progress: Float,
    val committed: Boolean,
)

/**
 * Shared state for the inline middle-third swipe-up-to-fullscreen gesture:
 * drives M3E dual-track motion (`spatialProgress` for clipped video zoom,
 * `effectProgress` & `thresholdBoost` for progressive edge blur and cover-tinted
 * ambient vignette).
 */
@Stable
internal class SwipeEnterState {
    /** Eased zoom progress: 0 at rest, 1 at max drag; may briefly bounce past 0 on cancel. */
    val spatialProgress = Animatable(0f)

    /** Eased blur/vignette progress: 0..1, driven by critically-damped Effects spring (zero overshoot). */
    val effectProgress = Animatable(0f)

    /** Smooth accent bloom step-up while finger is past the 72dp fullscreen threshold. */
    val thresholdBoost = Animatable(0f)

    /** Release scale captured on commit so fullscreen `beginEnter` can continue without snapping back to 1x. */
    var lastReleaseScale: Float = 1f
        internal set

    /** Bound by [SwipeEnterFullscreenEffect]; returns false when inline swipe effects are inactive. */
    internal var startSwipe: ((ReceiveChannel<SwipeEnterSample>) -> Boolean)? = null

    val currentScale: Float
        get() = swipeEnterScale(spatialProgress.value)

    val active: Boolean
        get() = spatialProgress.value != 0f || effectProgress.value > 0.002f || thresholdBoost.value > 0.002f

    fun chromeAlpha(): Float = swipeEnterChromeAlpha(effectProgress.value)

    fun consumeReleaseScale(): Float {
        val scale = maxOf(currentScale, lastReleaseScale)
        lastReleaseScale = 1f
        return scale
    }
}

@Composable
internal fun SwipeEnterFullscreenEffect(
    state: SwipeEnterState,
    enabled: Boolean,
) {
    val scope = rememberCoroutineScope()
    val latestEnabled by rememberUpdatedState(enabled)
    val cancelSpatialSpec = YoinMotion.defaultSpatialSpec<Float>(YoinMotionRole.Expressive)
    val cancelEffectsSpec = YoinMotion.defaultEffectsSpec<Float>()
    val fastEffectsSpec = YoinMotion.fastEffectsSpec<Float>()

    LaunchedEffect(enabled) {
        if (!enabled) {
            state.spatialProgress.snapTo(0f)
            state.effectProgress.snapTo(0f)
            state.thresholdBoost.snapTo(0f)
        }
    }

    DisposableEffect(state) {
        state.startSwipe = { channel ->
            if (!latestEnabled) {
                false
            } else {
                state.lastReleaseScale = 1f
                scope.launch {
                    var lastCommitted = false
                    var boostJob: Job? = null
                    try {
                        channel.consumeAsFlow().collect { sample ->
                            val eased = YoinMotion.backGestureEasing.transform(sample.progress.coerceIn(0f, 1f))
                            state.spatialProgress.snapTo(eased)
                            state.effectProgress.snapTo(eased)
                            if (sample.committed != lastCommitted) {
                                lastCommitted = sample.committed
                                boostJob?.cancel()
                                boostJob = launch {
                                    state.thresholdBoost.animateTo(
                                        targetValue = if (sample.committed) 1f else 0f,
                                        animationSpec = fastEffectsSpec,
                                    )
                                }
                            }
                        }
                        state.lastReleaseScale = state.currentScale
                        boostJob?.cancel()
                        coroutineScope {
                            launch { state.spatialProgress.snapTo(0f) }
                            launch { state.effectProgress.animateTo(0f, fastEffectsSpec) }
                            launch { state.thresholdBoost.animateTo(0f, fastEffectsSpec) }
                        }
                    } catch (_: CancellationException) {
                        boostJob?.cancel()
                        // Run on caller scope so spring settle survives channel cancellation cleanly.
                        scope.launch {
                            coroutineScope {
                                launch { state.spatialProgress.animateTo(0f, cancelSpatialSpec) }
                                launch { state.effectProgress.animateTo(0f, cancelEffectsSpec) }
                                launch { state.thresholdBoost.animateTo(0f, fastEffectsSpec) }
                            }
                        }
                    }
                }
                true
            }
        }
        onDispose { state.startSwipe = null }
    }
}

/** Scales an inner video/cover layer cleanly inside its clipped 16:9 box. */
internal fun Modifier.swipeEnterVideoScale(state: SwipeEnterState): Modifier = graphicsLayer {
    val s = state.currentScale
    if (s != 1f) {
        scaleX = s
        scaleY = s
    }
}

/**
 * Applies API 33+ hardware progressive edge blur (~65% sharp center, ~35% radial feather)
 * onto the unscaled 1.0x clipped video container so coordinates stay pinned to the visible frame.
 * No-op on API < 33, where [SwipeEnterEdgeScrim] still delivers the depth vignette.
 */
@Composable
internal fun Modifier.swipeEnterProgressiveBlur(state: SwipeEnterState): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val shader = remember { RuntimeShader(SwipeEnterEdgeBlurAgsl) }
    return graphicsLayer {
        val eff = state.effectProgress.value.coerceIn(0f, 1f)
        if (eff <= 0.002f || size.width <= 1f || size.height <= 1f) {
            renderEffect = null
            return@graphicsLayer
        }
        val blurPx = (MaxEdgeBlurRadius.toPx() * eff).coerceAtLeast(0.5f)
        renderEffect = buildProgressiveBlurEffect(
            shader = shader,
            width = size.width,
            height = size.height,
            blurPx = blurPx,
            strength = eff,
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun buildProgressiveBlurEffect(
    shader: RuntimeShader,
    width: Float,
    height: Float,
    blurPx: Float,
    strength: Float,
): androidx.compose.ui.graphics.RenderEffect {
    shader.setFloatUniform("size", width, height)
    shader.setFloatUniform("strength", strength)
    val blur = android.graphics.RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
    val maskedBlur = android.graphics.RenderEffect.createChainEffect(
        android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "blurred"),
        blur,
    )
    val identity = android.graphics.RenderEffect.createOffsetEffect(0f, 0f)
    return android.graphics.RenderEffect.createBlendModeEffect(
        identity,
        maskedBlur,
        android.graphics.BlendMode.SRC_OVER,
    ).asComposeRenderEffect()
}

private const val SwipeEnterEdgeBlurAgsl = """
uniform shader blurred;
uniform float2 size;
uniform float strength;
half4 main(float2 coord) {
    float2 uv = (coord / max(size, float2(1.0))) * 2.0 - 1.0;
    float d = length(uv);
    float m = smoothstep(0.56, 1.12, d) * strength;
    return blurred.eval(coord) * m;
}
"""

/**
 * Full-viewport ambient vignette tinted with the cover's [LocalPageBackdrop] (`base`/`accent`,
 * falling back to theme `primary`/`tertiary`), plus a smooth top/bottom rim glow boost once the
 * finger crosses the fullscreen commit threshold. Sits between the video and danmaku layers.
 */
@Composable
internal fun SwipeEnterEdgeScrim(
    state: SwipeEnterState,
    modifier: Modifier = Modifier,
) {
    val backdrop = LocalPageBackdrop.current
    val scheme = MaterialTheme.colorScheme
    val fallbackBase = scheme.primary
    val fallbackAccent = scheme.tertiary
    val paint = remember {
        Paint().apply {
            isAntiAlias = true
            isDither = true
        }
    }
    Box(
        modifier.drawBehind {
            val eff = state.effectProgress.value.coerceIn(0f, 1f)
            if (eff <= 0.002f || size.width <= 1f || size.height <= 1f) return@drawBehind
            val boost = state.thresholdBoost.value.coerceIn(0f, 1f)
            val base = backdrop?.base ?: fallbackBase
            val accent = backdrop?.accent ?: fallbackAccent

            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f
            val radius = hypot(cx, cy) * 1.04f
            val midTint = lerp(Color.Black, base, 0.35f)
            val edgeTint = lerp(lerp(Color.Black, base, 0.50f), accent, 0.24f * boost)

            val stops = FloatArray(VignetteStops + 1) { i -> i / VignetteStops.toFloat() }
            val colors = IntArray(VignetteStops + 1) { i ->
                val t = stops[i]
                when {
                    t <= 0.45f -> Color.Transparent.toArgb()
                    t <= 0.72f -> {
                        val f = smooth((t - 0.45f) / (0.72f - 0.45f))
                        midTint.copy(alpha = 0.22f * eff * f).toArgb()
                    }
                    else -> {
                        val f = smooth((t - 0.72f) / (1f - 0.72f))
                        val color = lerp(midTint, edgeTint, f)
                        val alpha = (0.22f + (0.40f + 0.14f * boost) * f) * eff
                        color.copy(alpha = alpha.coerceIn(0f, 1f)).toArgb()
                    }
                }
            }
            paint.shader = RadialGradient(cx, cy, radius, colors, stops, Shader.TileMode.CLAMP)
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(0f, 0f, w, h, paint)
            }

            if (boost > 0.002f) {
                val rimHeight = h * 0.22f
                val rimAlpha = 0.24f * boost * eff
                val rimColor = accent.copy(alpha = rimAlpha)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(rimColor, Color.Transparent),
                        startY = 0f,
                        endY = rimHeight,
                    ),
                    size = androidx.compose.ui.geometry.Size(w, rimHeight),
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, rimColor),
                        startY = h - rimHeight,
                        endY = h,
                    ),
                    topLeft = Offset(0f, h - rimHeight),
                    size = androidx.compose.ui.geometry.Size(w, rimHeight),
                )
            }
        },
    )
}

private fun smooth(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
