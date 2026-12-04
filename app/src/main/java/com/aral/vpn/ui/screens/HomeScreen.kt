package com.aral.vpn.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aral.vpn.R
import com.aral.vpn.core.formatBytes
import com.aral.vpn.core.formatPing
import com.aral.vpn.ui.components.WorldDots
import com.aral.vpn.ui.components.ZGlobe
import com.aral.vpn.ui.components.loadWorldDots
import com.aral.vpn.ui.theme.ZPingFast
import com.aral.vpn.ui.theme.ZPingMid
import com.aral.vpn.ui.theme.ZPingSlow
import com.aral.vpn.viewmodel.ZViewModel
import com.aral.vpn.viewmodel.ConnState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sin

/**
 * ============================================================================
 *  HOME — brand, globe, live traffic, exit node
 * ============================================================================
 *  The screen is a single column of four bands that never share pixels:
 *
 *    1. brand row          fixed height
 *    2. globe stage        takes the remaining space, draggable
 *    3. traffic row        fixed height, sits *over* the sphere's lower limb
 *    4. exit block         fixed height, below everything
 *
 *  The traffic row is drawn after the sphere and carries a short scrim, so the
 *  globe visibly dissolves behind it instead of colliding with the figures.
 *
 *  The camera flies to a country only after [com.aral.vpn.core.ExitLocation] has
 *  confirmed the real exit node, so a failed or half-open tunnel can never make
 *  the globe point at a server.
 */
@Composable
fun HomeScreen(viewModel: ZViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val connState by viewModel.connState.collectAsState()
    val connectError by viewModel.connectError.collectAsState()
    val selectedProfile by viewModel.selectedProfileFlow.collectAsState()
    val pings by viewModel.pings.collectAsState()
    val up by viewModel.upSpeed.collectAsState()
    val down by viewModel.downSpeed.collectAsState()
    val exitInfo by viewModel.exitInfo.collectAsState()
    val exitLoading by viewModel.exitLoading.collectAsState()
    val fastestRunning by viewModel.fastestRunning.collectAsState()

    val world by produceState<WorldDots?>(null) {
        value = loadWorldDots(context)
    }

    // ---------------------------------------------------------------- camera
    val scope = rememberCoroutineScope()
    val yaw = remember { Animatable(0.62f) }
    val pitch = remember { Animatable(0.30f) }

    // While the tunnel is being brought up the world keeps turning: motion is the
    // only honest thing to show before the exit node is known.
    LaunchedEffect(connState) {
        if (connState == ConnState.CONNECTING) {
            while (isActive) {
                yaw.animateTo(yaw.value + 0.55f, tween(1100, easing = LinearEasing))
            }
        }
    }

    val confirmed = exitInfo?.confirmed == true
    // `world != null` is a key: the fallback target needs the loaded geometry,
    // so the flight has to be retried once the map arrives.
    LaunchedEffect(exitInfo?.countryCode, confirmed, world != null) {
        val info = exitInfo ?: return@LaunchedEffect
        if (!info.confirmed) return@LaunchedEffect
        val target = info.lat?.let { lat -> info.lon?.let { lon -> lat to lon } }
            ?: world?.centroidOf(info.countryCode)?.let { it[0] to it[1] }
            ?: return@LaunchedEffect
        val targetYaw = (-target.second * PI / 180.0).toFloat()
        val targetPitch = atan(sin(target.first * PI / 180.0)).toFloat()
        // Shortest way round, so the globe never spins the long way.
        var goal = targetYaw
        while (goal - yaw.value > PI.toFloat()) goal -= (2 * PI).toFloat()
        while (goal - yaw.value < -PI.toFloat()) goal += (2 * PI).toFloat()
        coroutineScope {
            launch { yaw.animateTo(goal, tween(1150)) }
            launch { pitch.animateTo(targetPitch, tween(1150)) }
        }
    }

    val connected = connState == ConnState.CONNECTED
    val live = connected && (up > 0 || down > 0)

    Column(modifier = modifier.fillMaxSize()) {
        // ------------------------------------------------------------- brand
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(R.drawable.z_logo),
                contentDescription = stringResource(R.string.app_logo),
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.app_brand),
                style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 7.sp)
            )
        }

        // ------------------------------------------------------- globe stage
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val side = minOf(maxWidth, maxHeight)

            ZGlobe(
                world = world,
                yawValue = { yaw.value },
                pitchValue = { pitch.value },
                highlightIso = if (confirmed) exitInfo?.countryCode else null,
                markerLat = if (confirmed) exitInfo?.lat else null,
                markerLon = if (confirmed) exitInfo?.lon else null,
                dimmed = !connected,
                activating = connState == ConnState.CONNECTING,
                contentDescription = stringResource(R.string.globe_description),
                modifier = Modifier
                    .size(side)
                    .align(Alignment.Center)
                    .padding(2.dp)
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            scope.launch {
                                yaw.snapTo(yaw.value + drag.x / 240f)
                                pitch.snapTo((pitch.value + drag.y / 300f).coerceIn(-1.2f, 1.2f))
                            }
                        }
                    }
            )

            // Traffic band: drawn after the sphere, with a scrim that lets the
            // globe fade out behind the figures instead of clipping them.
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, MaterialTheme.colorScheme.background)
                            )
                        )
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 26.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TrafficStat(
                        label = stringResource(R.string.download).uppercase(),
                        value = if (connected) formatBytes(down) else "—",
                        active = live,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        Modifier
                            .width(1.dp)
                            .height(26.dp)
                            .background(MaterialTheme.colorScheme.outline)
                    )
                    TrafficStat(
                        label = stringResource(R.string.upload).uppercase(),
                        value = if (connected) formatBytes(up) else "—",
                        active = live,
                        alignEnd = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // -------------------------------------------------------- exit block
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp)
                .padding(horizontal = 26.dp),
            contentAlignment = Alignment.Center
        ) {
            val info = exitInfo
            when {
                connectError -> Text(
                    text = stringResource(R.string.status_connection_failed).uppercase(),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )

                connected && info != null -> ExitBlock(
                    place = info.place,
                    isp = info.isp,
                    asn = info.asn,
                    ip = info.ip,
                    verified = info.confirmed,
                    labelMismatch = info.matchesNodeLabel == false,
                    onRefresh = { viewModel.refreshExitLocation() }
                )

                connected && exitLoading -> Text(
                    text = stringResource(R.string.exit_detecting).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // The tunnel is up but the GeoIP services could not answer.
                // Say so instead of implying an unknown location is a fact.
                connected -> Text(
                    text = stringResource(R.string.exit_unavailable).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clickable { viewModel.refreshExitLocation() }
                )

                else -> SelectedServerBlock(
                    name = selectedProfile?.name ?: stringResource(R.string.error_no_configs),
                    ping = pings[selectedProfile?.id],
                    fastestRunning = fastestRunning,
                    onFastest = {
                        if (fastestRunning) viewModel.cancelPing() else viewModel.autoSelectFastest()
                    }
                )
            }
        }
    }
}

/** One half of the traffic band. */
@Composable
private fun TrafficStat(
    label: String,
    value: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier,
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall.copy(
                textDirection = TextDirection.Ltr,
                letterSpacing = (-0.6).sp
            ),
            color = if (active) scheme.onSurface else scheme.onSurface.copy(alpha = 0.55f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Exit node details: country/city, ISP/ASN and the public IP itself. */
@Composable
private fun ExitBlock(
    place: String,
    isp: String?,
    asn: String?,
    ip: String,
    verified: Boolean,
    labelMismatch: Boolean,
    onRefresh: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onRefresh)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = place.ifBlank { "—" }.uppercase(),
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!verified) {
                Spacer(Modifier.width(8.dp))
                Pill(stringResource(R.string.exit_unverified).uppercase(), scheme.onSurfaceVariant)
            }
            if (labelMismatch) {
                Spacer(Modifier.width(6.dp))
                Pill(stringResource(R.string.exit_label_mismatch).uppercase(), scheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = listOfNotNull(isp?.takeIf { it.isNotBlank() }, asn?.takeIf { it.isNotBlank() })
                .joinToString("  ·  ")
                .ifBlank { stringResource(R.string.exit_unknown_isp) },
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (ip.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = ip,
                style = MaterialTheme.typography.labelSmall.copy(
                    textDirection = TextDirection.Ltr,
                    letterSpacing = 0.6.sp
                ),
                color = scheme.onSurfaceVariant.copy(alpha = 0.75f)
            )
        }
    }
}

@Composable
private fun SelectedServerBlock(
    name: String,
    ping: Int?,
    fastestRunning: Boolean,
    onFastest: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                ping == null || ping < 0 -> scheme.onSurfaceVariant.copy(alpha = 0.5f)
                                ping < 150 -> ZPingFast
                                ping < 400 -> ZPingMid
                                else -> ZPingSlow
                            }
                        )
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = formatPing(ping),
                    style = MaterialTheme.typography.labelSmall.copy(
                        textDirection = TextDirection.Ltr
                    ),
                    color = scheme.onSurfaceVariant
                )
            }
            Box(
                Modifier
                    .size(3.dp)
                    .clip(CircleShape)
                    .background(scheme.outline)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onFastest)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Bolt,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(12.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(
                        if (fastestRunning) R.string.cancel_ping else R.string.fastest_server
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun Pill(text: String, color: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}
