package com.aral.vpn.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aral.vpn.R
import com.aral.vpn.core.formatDuration
import com.aral.vpn.viewmodel.ConnState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** One stop on the compass dial. */
data class CompassPage(val label: String, val icon: ImageVector)

/**
 * ============================================================================
 *  Z COMPASS — the app's only navigation
 * ============================================================================
 *  A half-circular instrument: five page stops sit on the arc, a fixed needle
 *  points at north, the connect control lives at the dial's centre and the
 *  active page is written on the arc's crest.
 *
 *  It is a real control, not an ornament:
 *   - the centre control is a real, tappable target. It used to be painted on
 *     the canvas with no hit area at all, so taps went nowhere, the app never
 *     asked Android for VPN permission and the system therefore never listed Z
 *     as a VPN app;
 *   - dragging the arc turns it; the stop that ends under the needle becomes
 *     the active page, with a haptic tick;
 *   - releasing springs the dial home so the active stop sits exactly north;
 *   - the ring reflects the *real* service state, so the dial can never claim a
 *     connection the tunnel does not have.
 *
 *  Geometry is laid out to the pixel so nothing clips or overlaps: the crest
 *  label, the arc, its stops, their icons and the centre control each own a
 *  band of the 202 dp box.
 */
@Composable
fun ZCompass(
    pages: List<CompassPage>,
    selected: Int,
    onSelect: (Int) -> Unit,
    state: ConnState,
    error: Boolean,
    seconds: Long,
    onConnectClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }

    val spanDeg = 158f
    val stepDeg = if (pages.size > 1) spanDeg / (pages.size - 1) else 0f
    val startDeg = 270f - spanDeg / 2f

    // The dial's rotation is plain state, not an Animatable: a drag frame and
    // the spring home would otherwise race on the same object and the needle
    // could jump. While dragging the crest follows the finger; after release it
    // follows the committed page, so the label never flickers back.
    var offsetDeg by remember { mutableStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var settle by remember { mutableStateOf<Job?>(null) }
    val limit = stepDeg * (pages.size - 1)
    val shift = if (stepDeg == 0f) 0 else -(offsetDeg / stepDeg).roundToInt()
    val liveIndex = if (dragging) (selected + shift).coerceIn(0, pages.size - 1) else selected

    val accent = scheme.primary
    val line = scheme.outline
    val muted = scheme.onSurfaceVariant
    // Hoisted: MaterialTheme reads are @Composable and the Canvas below is not.
    val errorColor = scheme.error

    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "compassFx")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing)),
        label = "sweep"
    )
    val ripple by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing)),
        label = "ripple"
    )
    val breath by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath"
    )

    val painters = pages.map { rememberVectorPainter(it.icon) }
    val busy = state == ConnState.CONNECTING || state == ConnState.STOPPING
    val running = state == ConnState.CONNECTED
    val buttonLabel = stringResource(
        if (busy || running) R.string.action_disconnect else R.string.action_connect
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(202.dp)
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(pages.size, selected) {
                    detectDragGestures(
                        onDragStart = {
                            settle?.cancel()
                            dragging = true
                        },
                        onDragEnd = {
                            val target = if (stepDeg == 0f) {
                                selected
                            } else {
                                (selected + (-offsetDeg / stepDeg).roundToInt())
                                    .coerceIn(0, pages.size - 1)
                            }
                            dragging = false
                            if (target != selected) {
                                onSelect(target)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            settle = scope.launch {
                                animate(
                                    initialValue = offsetDeg,
                                    targetValue = 0f,
                                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f)
                                ) { value, _ -> offsetDeg = value }
                            }
                        },
                        onDragCancel = {
                            dragging = false
                            settle = scope.launch {
                                animate(
                                    initialValue = offsetDeg,
                                    targetValue = 0f,
                                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f)
                                ) { value, _ -> offsetDeg = value }
                            }
                        }
                    ) { change, drag ->
                        change.consume()
                        // Drag right walks the dial forwards, so the page under
                        // the needle advances instead of going backwards.
                        offsetDeg = (offsetDeg - drag.x * 0.55f).coerceIn(-limit, limit)
                    }
                }
        ) {
            val cx = size.width / 2f
            val cy = 154.dp.toPx()
            val r = 94.dp.toPx()

            // ------------------------------------------------------ the arc
            drawArc(
                color = line,
                startAngle = 191f,
                sweepAngle = 158f,
                useCenter = false,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2, r * 2),
                style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
            )
            // faint ticks across the face, longer at true north
            var tick = 191f
            while (tick <= 349f) {
                val a = tick * PI.toFloat() / 180f
                val long = abs(tick - 270f) < 1f
                val r1 = r - if (long) 7.dp.toPx() else 4.dp.toPx()
                val r2 = r - 1.dp.toPx()
                drawLine(
                    color = line.copy(alpha = if (long) 0.9f else 0.5f),
                    start = Offset(cx + cos(a) * r1, cy + sin(a) * r1),
                    end = Offset(cx + cos(a) * r2, cy + sin(a) * r2),
                    strokeWidth = 1.dp.toPx()
                )
                tick += 8f
            }

            // --------------------------------------------------- the needle
            drawLine(
                color = accent.copy(alpha = 0.95f),
                start = Offset(cx, cy - r + 2.dp.toPx()),
                end = Offset(cx, cy - 40.dp.toPx()),
                strokeWidth = 1.2.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(
                color = accent,
                radius = 2.2.dp.toPx(),
                center = Offset(cx, cy - r + 2.dp.toPx())
            )

            // ---------------------------------------------------- the stops
            pages.forEachIndexed { index, _ ->
                val deg = startDeg + stepDeg * index + offsetDeg
                val a = deg * PI.toFloat() / 180f
                val px = cx + cos(a) * r
                val py = cy + sin(a) * r
                val isActive = index == liveIndex
                val isSelected = index == selected

                if (isActive) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to accent.copy(alpha = 0.22f),
                            1f to Color.Transparent,
                            center = Offset(px, py),
                            radius = 22.dp.toPx()
                        ),
                        radius = 22.dp.toPx(),
                        center = Offset(px, py)
                    )
                    drawCircle(
                        color = accent.copy(alpha = 0.55f),
                        radius = 9.dp.toPx(),
                        center = Offset(px, py),
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
                drawCircle(
                    color = if (isActive) accent else muted.copy(alpha = 0.75f),
                    radius = if (isActive) 3.dp.toPx() else 2.dp.toPx(),
                    center = Offset(px, py)
                )

                // Each icon sits inside its stop, never on top of it.
                val ir = r - 26.dp.toPx()
                val ix = cx + cos(a) * ir
                val iy = cy + sin(a) * ir
                val iconSize = if (isActive) 19.dp.toPx() else 16.dp.toPx()
                val tint = if (isActive || isSelected) accent else muted.copy(alpha = 0.72f)
                translate(ix - iconSize / 2f, iy - iconSize / 2f) {
                    with(painters[index]) {
                        draw(Size(iconSize, iconSize), alpha = 1f, colorFilter = ColorFilter.tint(tint))
                    }
                }
            }

            // ------------------------------------------- the centre control
            val btnR = 32.dp.toPx()
            val centerBtn = Offset(cx, cy - 8.dp.toPx())

            if (running) {
                listOf(0f, 0.5f).forEach { phase ->
                    val t = (ripple + phase) % 1f
                    drawCircle(
                        color = accent.copy(alpha = (1f - t) * 0.35f),
                        radius = btnR * (1f + t * 0.7f),
                        center = centerBtn,
                        style = Stroke(width = 1.2.dp.toPx())
                    )
                }
            }

            // radar sweep while the tunnel is being brought up
            if (busy) {
                drawArc(
                    brush = Brush.sweepGradient(
                        0f to Color.Transparent,
                        0.18f to accent.copy(alpha = 0.7f),
                        0.30f to Color.Transparent,
                        1f to Color.Transparent,
                        center = centerBtn
                    ),
                    startAngle = sweep,
                    sweepAngle = 300f,
                    useCenter = false,
                    topLeft = Offset(centerBtn.x - btnR - 6.dp.toPx(), centerBtn.y - btnR - 6.dp.toPx()),
                    size = Size((btnR + 6.dp.toPx()) * 2, (btnR + 6.dp.toPx()) * 2),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // base disc
            drawCircle(
                brush = Brush.radialGradient(
                    0f to if (running) accent else scheme.surface,
                    1f to if (running) accent.copy(alpha = 0.92f) else scheme.surfaceVariant,
                    center = centerBtn,
                    radius = btnR
                ),
                radius = btnR,
                center = centerBtn
            )
            drawCircle(
                color = when {
                    error -> errorColor
                    running -> accent
                    busy -> accent.copy(alpha = 0.35f + breath * 0.45f)
                    else -> accent.copy(alpha = 0.85f)
                },
                radius = btnR,
                center = centerBtn,
                style = Stroke(width = 1.4.dp.toPx())
            )
            if (error) {
                drawCircle(
                    color = errorColor.copy(alpha = 0.25f),
                    radius = btnR + 5.dp.toPx(),
                    center = centerBtn,
                    style = Stroke(width = 1.dp.toPx())
                )
            }

            // power glyph (drawn, so it stays crisp at any density)
            val glyphColor = if (running) scheme.onPrimary else accent
            val gr = btnR * 0.42f
            drawArc(
                color = glyphColor,
                startAngle = 130f,
                sweepAngle = 280f,
                useCenter = false,
                topLeft = Offset(centerBtn.x - gr, centerBtn.y - gr + 1.dp.toPx()),
                size = Size(gr * 2, gr * 2),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            )
            drawLine(
                color = glyphColor,
                start = Offset(centerBtn.x, centerBtn.y - gr - 2.5.dp.toPx()),
                end = Offset(centerBtn.x, centerBtn.y - 1.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        // The real control: a tap target laid exactly over the drawn disc with a
        // thumb-friendly 80 dp area. This is the piece that was missing.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = 110.dp)
                .size(80.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClickLabel = buttonLabel,
                    onClick = onConnectClick
                )
                .semantics {
                    contentDescription = buttonLabel
                    role = Role.Button
                }
        )

        // Crest: the page under the needle and the live state, above the arc.
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = pages.getOrNull(liveIndex)?.label?.uppercase().orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = when {
                    error -> stringResource(R.string.status_error).uppercase()
                    running -> formatDuration(seconds)
                    state == ConnState.CONNECTING ->
                        stringResource(R.string.status_connecting).uppercase()
                    state == ConnState.STOPPING ->
                        stringResource(R.string.status_stopping).uppercase()
                    else -> stringResource(R.string.status_disconnected).uppercase()
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (running && !error) accent else muted,
                maxLines = 1
            )
        }
    }
}
