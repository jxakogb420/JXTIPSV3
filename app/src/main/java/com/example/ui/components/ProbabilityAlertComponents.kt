package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.AlertSeverity
import com.example.domain.model.ProbabilitySurgeEvent
import com.example.domain.model.RadarEventType
import com.example.domain.model.TeamSide
import com.example.ui.theme.*
import kotlin.math.roundToInt

/**
 * Bandeja de banners de prioridad para el Dashboard que muestra visualmente
 * cuándo aumenta en tiempo real la probabilidad de un evento en el partido.
 */
@Composable
fun PriorityAlertBannerDeck(
    alerts: List<ProbabilitySurgeEvent>,
    onOpenMatch: (String) -> Unit,
    onDismissAlert: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showAll by remember { mutableStateOf(false) }

    AnimatedVisibility(
        visible = alerts.isNotEmpty(),
        enter = fadeIn(animationSpec = tween(220)) + expandVertically(
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
        ),
        exit = fadeOut(animationSpec = tween(180)) + shrinkVertically(
            animationSpec = tween(200)
        )
    ) {
        val visibleAlerts = if (showAll) alerts else alerts.take(2)
        val hasHighPriority = alerts.any { it.severity == AlertSeverity.HIGH }
        val headerAccent = if (hasHighPriority) CrimsonAlert else AmberAlert

        Column(
            modifier = modifier
                .fillMaxWidth()
                .testTag("priority_alert_deck"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PulsingPriorityDot(color = headerAccent, active = hasHighPriority)
                    Icon(
                        imageVector = Icons.Filled.NotificationsActive,
                        contentDescription = null,
                        tint = headerAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Alertas de Probabilidad",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = CrispWhite
                    )
                    Surface(
                        color = headerAccent.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, headerAccent.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "${alerts.size}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = headerAccent,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }

                if (alerts.size > 2) {
                    TextButton(
                        onClick = { showAll = !showAll },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(
                            text = if (showAll) "Ocultar" else "Ver todas (${alerts.size})",
                            color = headerAccent,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }

            visibleAlerts.forEach { alert ->
                ProbabilityPriorityBanner(
                    alert = alert,
                    onOpenMatch = { onOpenMatch(alert.matchId) },
                    onDismiss = { onDismissAlert(alert.id) }
                )
            }
        }
    }
}

/**
 * Banner individual de prioridad alta/media que visualiza el aumento porcentual
 * de probabilidad (antes -> ahora), equipo con mayor riesgo y sustento en vivo.
 */
@Composable
fun ProbabilityPriorityBanner(
    alert: ProbabilitySurgeEvent,
    onOpenMatch: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = severityAccent(alert.severity)
    val containerBase = when (alert.severity) {
        AlertSeverity.HIGH -> DeepCrimsonContainer
        AlertSeverity.MODERATE -> DeepAmberContainer
        AlertSeverity.INFO -> DeepCyanContainer
    }
    val priorityLabel = when (alert.severity) {
        AlertSeverity.HIGH -> "PRIORIDAD ALTA"
        AlertSeverity.MODERATE -> "SUBIDA ACTIVA"
        AlertSeverity.INFO -> "SEÑAL EN VIVO"
    }

    val currPct = (alert.currentProbability * 100).roundToInt()
    val prevPct = alert.previousProbability?.let { (it * 100).roundToInt() }
    val deltaPct = alert.deltaProbability?.let { (it * 100).roundToInt() }

    val animatedCurr by animateFloatAsState(
        targetValue = alert.currentProbability.toFloat().coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "currProbBar"
    )
    val animatedPrev by animateFloatAsState(
        targetValue = (alert.previousProbability ?: alert.currentProbability).toFloat().coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "prevProbBar"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenMatch)
            .testTag("priority_alert_banner_${alert.id}"),
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.3.dp, accent.copy(alpha = 0.65f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            containerBase.copy(alpha = 0.88f),
                            TacticalCard.copy(alpha = 0.96f)
                        )
                    )
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
            ) {
                Box(
                    modifier = Modifier
                        .width(5.dp)
                        .fillMaxHeight()
                        .background(accent)
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                color = accent.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = eventIcon(alert.eventType),
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = priorityLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = accent
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${alert.matchTitle} • ${alert.minute}'",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = CrispWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("dismiss_alert_button_${alert.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Descartar alerta",
                                tint = SlateText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = alert.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = CrispWhite
                            )
                            Text(
                                text = "${alert.competitionName} • ${alert.window.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // Badge de incremento porcentual + probabilidad actual
                        Surface(
                            color = accent.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                                    contentDescription = "Aumento de probabilidad",
                                    tint = accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = if (deltaPct != null && deltaPct > 0) "+$deltaPct%" else "$currPct%",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = accent
                                    )
                                    if (prevPct != null) {
                                        Text(
                                            text = "$prevPct% → $currPct%",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CrispWhite
                                        )
                                    } else {
                                        Text(
                                            text = "Prob. actual",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CrispWhite.copy(alpha = 0.8f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Barra comparativa de aumento (base anterior + tramo ganado)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(ElevatedCard)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(animatedCurr)
                                .clip(RoundedCornerShape(4.dp))
                                .background(accent)
                        )
                        if (prevPct != null && animatedPrev < animatedCurr) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(animatedPrev)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(SlateText.copy(alpha = 0.7f))
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = alert.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = CrispWhite.copy(alpha = 0.9f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (alert.favoredSide != TeamSide.NEUTRAL) {
                                TagPill("Riesgo: ${alert.favoredSide.label}", accent)
                            }
                            TagPill(alert.eventType.label, ElectricCyan)
                        }

                        TextButton(
                            onClick = onOpenMatch,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("open_alert_match_button_${alert.id}"),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "Ver partido",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = accent
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Visuales personalizadas para emitir alertas de subida de probabilidad
 * dentro del SnackbarHost estándar de Material 3.
 */
class ProbabilitySurgeSnackbarVisuals(
    val surge: ProbabilitySurgeEvent
) : SnackbarVisuals {
    override val message: String = "${surge.matchTitle}: ${surge.eventType.label} ${(surge.currentProbability * 100).roundToInt()}%"
    override val actionLabel: String = "Ver"
    override val withDismissAction: Boolean = true
    override val duration: SnackbarDuration = SnackbarDuration.Long
}

/**
 * SnackbarHost que renderiza notificaciones enriquecidas para subidas de probabilidad
 * y mantiene el estilo oscuro táctico para mensajes informativos generales.
 */
@Composable
fun ProbabilitySurgeSnackbarHost(
    hostState: SnackbarHostState,
    onOpenMatch: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier
    ) { snackbarData ->
        val visuals = snackbarData.visuals
        if (visuals is ProbabilitySurgeSnackbarVisuals) {
            ProbabilitySurgeSnackbar(
                surge = visuals.surge,
                onOpenMatch = {
                    snackbarData.dismiss()
                    onOpenMatch(visuals.surge.matchId)
                },
                onDismiss = { snackbarData.dismiss() }
            )
        } else {
            Snackbar(
                snackbarData = snackbarData,
                containerColor = ElevatedCard,
                contentColor = CrispWhite,
                actionColor = NeonPitchGreen,
                dismissActionContentColor = SlateText
            )
        }
    }
}

@Composable
fun ProbabilitySurgeSnackbar(
    surge: ProbabilitySurgeEvent,
    onOpenMatch: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = severityAccent(surge.severity)
    val currPct = (surge.currentProbability * 100).roundToInt()
    val prevPct = surge.previousProbability?.let { (it * 100).roundToInt() }
    val deltaPct = surge.deltaProbability?.let { (it * 100).roundToInt() }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("probability_surge_snackbar_${surge.matchId}"),
        shape = MaterialTheme.shapes.large,
        color = ElevatedCard,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.4.dp, accent.copy(alpha = 0.75f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(accent.copy(alpha = 0.18f), ElevatedCard)
                    )
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.18f))
                    .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                    contentDescription = "Subida de probabilidad",
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (deltaPct != null && deltaPct > 0) "+$deltaPct% ($prevPct%→$currPct%)" else "$currPct% AHORA",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                    Text(
                        text = "• ${surge.minute}'",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateText
                    )
                }
                Text(
                    text = "${surge.matchTitle} • ${surge.eventType.label}",
                    style = MaterialTheme.typography.titleSmall,
                    color = CrispWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = surge.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            TextButton(
                onClick = onOpenMatch,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Text("Ver", color = accent, fontWeight = FontWeight.Bold)
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Cerrar notificación",
                    tint = SlateText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun PulsingPriorityDot(color: Color, active: Boolean) {
    val transition = rememberInfiniteTransition(label = "priorityPulse")
    val alpha by transition.animateFloat(
        initialValue = if (active) 1f else 0.7f,
        targetValue = if (active) 0.28f else 0.7f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )
    Box(
        modifier = Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = alpha))
    )
}

private fun severityAccent(severity: AlertSeverity): Color = when (severity) {
    AlertSeverity.HIGH -> CrimsonAlert
    AlertSeverity.MODERATE -> AmberAlert
    AlertSeverity.INFO -> ElectricCyan
}

private fun eventIcon(eventType: RadarEventType): ImageVector = when (eventType) {
    RadarEventType.NEXT_CARD, RadarEventType.NEXT_FOUL -> Icons.Filled.Style
    RadarEventType.NEXT_CORNER -> Icons.Filled.Flag
    RadarEventType.NEXT_GOAL, RadarEventType.HOME_GOAL, RadarEventType.AWAY_GOAL,
    RadarEventType.NEXT_SHOT, RadarEventType.NEXT_SHOT_ON_TARGET -> Icons.Filled.SportsSoccer
    RadarEventType.DANGEROUS_ATTACK -> Icons.Filled.Bolt
    RadarEventType.NO_RELEVANT_EVENT -> Icons.Filled.WarningAmber
}
