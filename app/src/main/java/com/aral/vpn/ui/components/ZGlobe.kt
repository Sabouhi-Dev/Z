package com.aral.vpn.ui.components

import android.content.Context
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * ============================================================================
 *  Z GLOBE — a real, projected 3D dotted earth
 * ============================================================================
 *  Every dot is a stored land/border sample of the Natural Earth 110m country
 *  geometry, kept as a unit vector on the sphere. Each frame those vectors go
 *  through one yaw + one pitch rotation and an orthographic projection, and
 *  dots behind the horizon are dropped. There is no image, no pre-rendered
 *  sprite and no 2D stand-in: turning the globe really turns the world.
 *
 *  Cost control (this runs next to a live VPN):
 *   - geometry lives in flat FloatArrays, never objects;
 *   - visible dots are packed once and pushed with one drawRawPoints per layer;
 *   - depth is one radial vignette + one specular pass, not per-dot alpha;
 *   - the world is painted in its own Canvas and the pulsing marker in a second
 *     one, so the marker's animation never repaints 17k dots.
 */
private const val DOTS_ASSET = "world_dots.txt"
private const val CENTROIDS_ASSET = "world_centroids.txt"

/** Parsed world geometry: unit vectors + country index for every dot. */
class WorldDots(
    private val xs: FloatArray,
    private val ys: FloatArray,
    private val zs: FloatArray,
    private val isoIndex: IntArray,
    private val borderFlag: BooleanArray,
    val codes: List<String>,
    /** ISO code → [lat, lon] in degrees, used to aim the camera. */
    val centroids: Map<String, FloatArray>
) {
    val count: Int get() = xs.size
    internal fun x(i: Int) = xs[i]
    internal fun y(i: Int) = ys[i]
    internal fun z(i: Int) = zs[i]
    internal fun iso(i: Int) = isoIndex[i]
    internal fun isBorder(i: Int) = borderFlag[i]

    fun centroidOf(iso: String?): FloatArray? =
        iso?.let { centroids[it.uppercase().trim()] }
}

/** Reads the bundled geometry once (≈17k dots from a 300 KB asset). */
suspend fun loadWorldDots(context: Context): WorldDots? = withContext(Dispatchers.IO) {
    try {
        val codeIndex = HashMap<String, Int>()
        val codes = ArrayList<String>()
        val vx = ArrayList<Float>(18000)
        val vy = ArrayList<Float>(18000)
        val vz = ArrayList<Float>(18000)
        val idx = ArrayList<Int>(18000)
        val border = ArrayList<Boolean>(18000)

        context.assets.open(DOTS_ASSET).bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (line.isEmpty()) return@forEach
                val c1 = line.indexOf(',')
                if (c1 <= 0) return@forEach
                val c2 = line.indexOf(',', c1 + 1)
                val c3 = line.indexOf(',', c2 + 1)
                if (c2 < 0 || c3 < 0) return@forEach
                val iso = line.substring(0, c1)
                val lat = line.substring(c1 + 1, c2).toFloatOrNull() ?: return@forEach
                val lon = line.substring(c2 + 1, c3).toFloatOrNull() ?: return@forEach
                val isBorder = line.substring(c3 + 1).trim() == "1"

                val latRad = (lat * PI / 180.0).toFloat()
                val lonRad = (lon * PI / 180.0).toFloat()
                val cl = cos(latRad)
                vx.add(cl * sin(lonRad))
                vy.add(sin(latRad))
                vz.add(cl * cos(lonRad))

                idx.add(codeIndex.getOrPut(iso) {
                    codes.add(iso)
                    codes.size - 1
                })
                border.add(isBorder)
            }
        }

        val centroids = HashMap<String, FloatArray>()
        context.assets.open(CENTROIDS_ASSET).bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (line.isEmpty()) return@forEach
                val parts = line.split(',')
                if (parts.size < 3) return@forEach
                val lat = parts[1].toFloatOrNull() ?: return@forEach
                val lon = parts[2].toFloatOrNull() ?: return@forEach
                centroids[parts[0].uppercase()] = floatArrayOf(lat, lon)
            }
        }

        WorldDots(
            xs = vx.toFloatArray(),
            ys = vy.toFloatArray(),
            zs = vz.toFloatArray(),
            isoIndex = idx.toIntArray(),
            borderFlag = BooleanArray(border.size) { border[it] },
            codes = codes,
            centroids = centroids
        )
    } catch (_: Throwable) {
        null
    }
}

/**
 * Renders the globe into whatever box it is given.
 *
 * [yawValue]/[pitchValue] are providers on purpose: reading them inside the
 * draw phase means a drag or a camera flight repaints without recomposing the
 * screen around it.
 */
@Composable
fun ZGlobe(
    world: WorldDots?,
    modifier: Modifier = Modifier,
    yawValue: () -> Float,
    pitchValue: () -> Float,
    highlightIso: String? = null,
    markerLat: Float? = null,
    markerLon: Float? = null,
    /** Dims the world while the tunnel is down so the UI reads as "off". */
    dimmed: Boolean = false,
    /** Drives the rim pulse while connecting. */
    activating: Boolean = false,
    contentDescription: String? = null
) {
    val scheme = MaterialTheme.colorScheme
    val bg = scheme.background
    val dotsColor = if (dimmed) scheme.onSurface.copy(alpha = 0.34f) else scheme.onSurface.copy(alpha = 0.80f)
    val accent = scheme.primary

    val transition = rememberInfiniteTransition(label = "globePulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2100, easing = FastOutSlowInEasing)),
        label = "globePulseValue"
    )
    val breathe by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
        label = "globeBreatheValue"
    )

    // ---------------------------------------------------------------- world
    Canvas(
        Modifier
            .fillMaxSize()
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else Modifier
            )
    ) {
        val radius = (minOf(size.width, size.height) / 2f) * 0.94f
        val cx = size.width / 2f
        val cy = size.height / 2f
        val center = Offset(cx, cy)
        val yaw = yawValue()
        val pitch = pitchValue()

        // Opaque core fading out at the limb: whatever is composed behind the
        // globe (the live speed readout) reads as physically occluded.
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to bg.copy(alpha = 0.99f),
                0.74f to bg.copy(alpha = 0.98f),
                0.93f to bg.copy(alpha = 0.74f),
                1.0f to bg.copy(alpha = 0f),
                center = center,
                radius = radius * 1.03f
            ),
            radius = radius * 1.03f,
            center = center
        )

        if (world != null && world.count > 0) {
            val ca = cos(yaw)
            val sa = sin(yaw)
            val cb = cos(pitch)
            val sb = sin(pitch)
            val hIso = highlightIso?.let { iso ->
                world.codes.indexOf(iso.uppercase())
            } ?: -1

            val visible = ArrayList<Offset>(world.count / 2)
            val highlighted = ArrayList<Offset>(256)

            for (i in 0 until world.count) {
                val x0 = world.x(i)
                val y0 = world.y(i)
                val z0 = world.z(i)
                val x1 = x0 * ca + z0 * sa          // yaw about Y
                val z1 = -x0 * sa + z0 * ca
                val y2 = y0 * cb - z1 * sb          // pitch about X
                val z2 = y0 * sb + z1 * cb
                if (z2 <= 0.02f) continue           // behind the horizon
                val sx = cx + x1 * radius
                val sy = cy - y2 * radius

                if (hIso >= 0 && world.iso(i) == hIso) {
                    highlighted.add(Offset(sx, sy))
                } else {
                    visible.add(Offset(sx, sy))
                }
            }

            if (visible.isNotEmpty()) {
                drawPoints(
                    points = visible,
                    pointMode = PointMode.Points,
                    color = dotsColor,
                    strokeWidth = 1.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
            if (highlighted.isNotEmpty()) {
                drawPoints(
                    points = highlighted,
                    pointMode = PointMode.Points,
                    color = accent,
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        // Vignette toward the limb gives the ball its curvature…
        drawCircle(
            brush = Brush.radialGradient(
                0.52f to Color.Transparent,
                0.88f to bg.copy(alpha = 0.34f),
                1.0f to bg.copy(alpha = 0.92f),
                center = center,
                radius = radius
            ),
            radius = radius,
            center = center
        )
        // …and a soft key light from the upper left sells the volume.
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color.White.copy(alpha = if (dimmed) 0.022f else 0.07f),
                0.55f to Color.White.copy(alpha = 0.012f),
                1.0f to Color.Transparent,
                center = Offset(cx - radius * 0.34f, cy - radius * 0.42f),
                radius = radius * 1.55f
            ),
            radius = radius,
            center = center
        )
        drawCircle(
            color = scheme.onSurface.copy(alpha = if (dimmed) 0.08f else 0.14f),
            radius = radius,
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )
    }

    // --------------------------------------------------------------- marker
    // Separate layer: the pulse repaints a handful of circles, not the world.
    Canvas(Modifier.fillMaxSize()) {
        val radius = (minOf(size.width, size.height) / 2f) * 0.94f
        val cx = size.width / 2f
        val cy = size.height / 2f
        val center = Offset(cx, cy)
        val yaw = yawValue()
        val pitch = pitchValue()

        if (activating) {
            drawCircle(
                color = accent.copy(alpha = (1f - pulse) * 0.45f),
                radius = radius * (1f + pulse * 0.09f),
                center = center,
                style = Stroke(width = 1.4.dp.toPx())
            )
            drawCircle(
                color = scheme.onSurface.copy(alpha = 0.10f + breathe * 0.16f),
                radius = radius,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )
        }

        if (markerLat != null && markerLon != null) {
            val latRad = (markerLat * PI / 180.0).toFloat()
            val lonRad = (markerLon * PI / 180.0).toFloat()
            val cl = cos(latRad)
            val x0 = cl * sin(lonRad)
            val y0 = sin(latRad)
            val z0 = cl * cos(lonRad)
            val ca = cos(yaw)
            val sa = sin(yaw)
            val cb = cos(pitch)
            val sb = sin(pitch)
            val x1 = x0 * ca + z0 * sa
            val z1 = -x0 * sa + z0 * ca
            val y2 = y0 * cb - z1 * sb
            val z2 = y0 * sb + z1 * cb
            if (z2 > 0.05f) {
                val pos = Offset(cx + x1 * radius, cy - y2 * radius)
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to accent.copy(alpha = 0.28f + pulse * 0.16f),
                        1.0f to Color.Transparent,
                        center = pos,
                        radius = 26.dp.toPx()
                    ),
                    radius = 26.dp.toPx(),
                    center = pos
                )
                drawCircle(
                    color = accent.copy(alpha = (1f - pulse) * 0.75f),
                    radius = 4.dp.toPx() + pulse * 15.dp.toPx(),
                    center = pos,
                    style = Stroke(width = 1.2.dp.toPx())
                )
                drawCircle(color = accent, radius = 3.2.dp.toPx(), center = pos)
                drawCircle(
                    color = accent.copy(alpha = 0.5f),
                    radius = 7.5.dp.toPx(),
                    center = pos,
                    style = Stroke(width = 0.8.dp.toPx())
                )
            }
        }
    }
}
