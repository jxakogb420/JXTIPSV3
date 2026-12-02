package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.remote.FeedDiagnostics
import com.example.domain.model.*
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ConnectionTelemetryBanner(
    diagnostics: FeedDiagnostics,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val statusColor by animateColorAsState(
        targetValue = when (diagnostics.connectionStatus) {
            ConnectionStatus.CONNECTED -> NeonPitchGreen
            ConnectionStatus.SYNCING -> ElectricCyan
            ConnectionStatus.RATE_LIMITED, ConnectionStatus.OFFLINE -> AmberAlert
            ConnectionStatus.ERROR -> CrimsonAlert
        },
        label = "connColor"
    )
    val timeText = if (diagnostics.lastUpdatedMs > 0L) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(diagnostics.lastUpdatedMs))
    } else {
        "--:--:--"
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = TacticalCard,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = diagnostics.connectionStatus.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = statusColor
                        )
                        Text(
                            text = " • ${diagnostics.primarySource.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = CrispWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Última act: $timeText • ${diagnostics.oddsSource}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onRefresh,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("refresh_feed_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Actualizar datos en tiempo real",
                    tint = NeonPitchGreen
                )
            }
        }
    }
}

@Composable
fun MatchSummaryCard(
    match: MatchSnapshot,
    isPinned: Boolean,
    onTogglePin: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLive = match.status == MatchStatus.LIVE || match.status == MatchStatus.HALFTIME
    val badgeColor = when (match.status) {
        MatchStatus.LIVE -> NeonPitchGreen
        MatchStatus.HALFTIME -> ElectricCyan
        MatchStatus.POSTPONED -> AmberAlert
        MatchStatus.SCHEDULED -> SlateText
        MatchStatus.FINISHED -> MutedSlate
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("match_card_${match.id}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = TacticalCard),
        border = BorderStroke(
            width = if (isLive) 1.dp else 0.75.dp,
            color = if (isLive) NeonPitchGreen.copy(alpha = 0.45f) else SubtleBorder
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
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
                        color = ElevatedCard,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "${match.competition.country.uppercase()} • ${match.competition.shortName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    if (match.isKnockout) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = DeepAmberContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "KO",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberAlert,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = badgeColor.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (isLive) "${match.status.label} ${match.clockDisplay}" else "${match.status.label} ${match.clockDisplay}",
                            style = MaterialTheme.typography.labelMedium,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    IconButton(
                        onClick = onTogglePin,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = if (isPinned) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = "Fijar partido",
                            tint = if (isPinned) NeonPitchGreen else SlateText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TeamBadgeRow(
                    name = match.homeTeamName,
                    logoUrl = match.homeLogoUrl,
                    modifier = Modifier.weight(1f),
                    alignEnd = false
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) {
                    Text(
                        text = if (match.homeScore != null && match.awayScore != null) {
                            "${match.homeScore} : ${match.awayScore}"
                        } else {
                            "vs"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        color = CrispWhite
                    )
                    Text(
                        text = match.roundOrMatchday,
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate,
                        maxLines = 1
                    )
                }
                TeamBadgeRow(
                    name = match.awayTeamName,
                    logoUrl = match.awayLogoUrl,
                    modifier = Modifier.weight(1f),
                    alignEnd = true
                )
            }

            val hasAnyStats = match.statsHome.shotsTotal != null || match.statsHome.cornersTotal != null || match.statsHome.possessionPct != null
            if (hasAnyStats) {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = SubtleBorder, thickness = 0.5.dp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MiniStatChip("POS", "${match.statsHome.possessionPct ?: "-"}%-${match.statsAway.possessionPct ?: "-"}%")
                    MiniStatChip("REM", "${match.statsHome.shotsTotal ?: "-"}-${match.statsAway.shotsTotal ?: "-"}")
                    MiniStatChip("A PTA", "${match.statsHome.shotsOnTarget ?: "-"}-${match.statsAway.shotsOnTarget ?: "-"}")
                    MiniStatChip("COR", "${match.statsHome.cornersTotal ?: "-"}-${match.statsAway.cornersTotal ?: "-"}")
                    MiniStatChip("TAR", "${(match.statsHome.yellowCards ?: 0)}-${(match.statsAway.yellowCards ?: 0)}")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Fuente: ${match.dataSource.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSlate
                )
                Text(
                    text = if (match.missingMetrics.isNotEmpty()) "${match.missingMetrics.size} métricas N/D" else "Datos completos",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (match.missingMetrics.isNotEmpty()) AmberAlert else EmeraldPulse
                )
            }
        }
    }
}

@Composable
private fun TeamBadgeRow(
    name: String,
    logoUrl: String?,
    modifier: Modifier = Modifier,
    alignEnd: Boolean
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start
    ) {
        if (!alignEnd) {
            TeamCrest(name = name, logoUrl = logoUrl)
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            color = CrispWhite,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (alignEnd) {
            Spacer(modifier = Modifier.width(8.dp))
            TeamCrest(name = name, logoUrl = logoUrl)
        }
    }
}

@Composable
fun TeamCrest(name: String, logoUrl: String?, sizeDp: Int = 30) {
    if (!logoUrl.isNullOrBlank()) {
        AsyncImage(
            model = logoUrl,
            contentDescription = "Escudo de $name",
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(ElevatedCard),
            contentScale = ContentScale.Fit
        )
    } else {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(ElevatedCard)
                .border(1.dp, SubtleBorder, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = name.take(2).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = NeonPitchGreen
            )
        }
    }
}

@Composable
private fun MiniStatChip(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MutedSlate)
        Text(text = value, style = MaterialTheme.typography.labelMedium, color = CrispWhite)
    }
}

@Composable
fun RadarPredictionCard(
    prediction: RadarPrediction,
    onLogPrediction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pct = (prediction.probability * 100).roundToInt()
    val accent = when {
        pct >= 75 -> NeonPitchGreen
        pct > 65 -> ElectricCyan
        else -> AmberAlert
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("radar_prediction_card_${prediction.eventType.name}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = TacticalCard),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${prediction.matchTitle} • ${prediction.minute}'",
                        style = MaterialTheme.typography.labelMedium,
                        color = SlateText
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = prediction.eventType.label.uppercase(),
                        style = MaterialTheme.typography.titleLarge,
                        color = CrispWhite
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(accent.copy(alpha = 0.22f), accent.copy(alpha = 0.08f))
                            )
                        )
                        .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.headlineSmall,
                        color = accent
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { prediction.probability.toFloat().coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = accent,
                trackColor = ElevatedCard
            )
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TagPill("Equipo: ${prediction.favoredSide.label}", CrispWhite)
                TagPill(prediction.window.label, ElectricCyan)
                TagPill("$pct% Acierto est.", accent)
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Tendencia: ${prediction.recentTrend}",
                style = MaterialTheme.typography.titleSmall,
                color = CrispWhite
            )
            Spacer(modifier = Modifier.height(6.dp))
            prediction.justifications.forEach { bullet ->
                Row(
                    modifier = Modifier.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text("• ", style = MaterialTheme.typography.bodySmall, color = accent)
                    Text(text = bullet, style = MaterialTheme.typography.bodySmall, color = SlateText)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = prediction.methodology,
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSlate,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onLogPrediction,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text("Registrar", style = MaterialTheme.typography.labelMedium, color = accent)
                }
            }
        }
    }
}

@Composable
fun ValueBetCard(
    opportunity: ValueBetOpportunity,
    onLogValueBet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isPositive = opportunity.isConfirmedValueBet
    val hitPct = (opportunity.modelProbability * 100).roundToInt()
    val isTopTier = hitPct >= 75
    val confidenceAccent = if (isTopTier) NeonPitchGreen else ElectricCyan
    val confidenceContainer = if (isTopTier) DeepEmeraldContainer else ElectricCyan.copy(alpha = 0.14f)
    val confidenceIcon = if (isTopTier) Icons.Filled.Verified else Icons.Filled.Speed
    val confidenceLabel = "$hitPct% ACIERTO"
    val statusAccent = if (isPositive) confidenceAccent else SlateText
    val updatedTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(opportunity.oddsUpdatedAtMs))

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("value_bet_card_${opportunity.matchId}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = TacticalCard),
        border = BorderStroke(
            width = if (isPositive && isTopTier) 1.5.dp else 1.dp,
            color = if (isPositive) confidenceAccent.copy(alpha = 0.6f) else confidenceAccent.copy(alpha = 0.28f)
        )
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .fillMaxHeight()
                    .background(confidenceAccent.copy(alpha = if (isPositive) 0.95f else 0.45f))
            )

            Column(modifier = Modifier.weight(1f).padding(15.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "${opportunity.matchTitle} • ${opportunity.competitionName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SlateText
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${opportunity.marketName}: ${opportunity.selection}",
                            style = MaterialTheme.typography.titleMedium,
                            color = CrispWhite
                        )
                    }
                    Surface(
                        color = if (isPositive) confidenceContainer else ElevatedCard,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isPositive) confidenceAccent.copy(alpha = 0.5f) else SubtleBorder
                        )
                    ) {
                        Text(
                            text = opportunity.statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusAccent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = confidenceContainer,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, confidenceAccent.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = confidenceIcon,
                                contentDescription = confidenceLabel,
                                tint = confidenceAccent,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = confidenceLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = confidenceAccent
                            )
                        }
                    }

                    TagPill(
                        text = "Confianza: ${opportunity.confidence.label}",
                        color = if (opportunity.confidence == ConfidenceLevel.ALTA) NeonPitchGreen else ElectricCyan
                    )
                    TagPill(
                        text = "Cuota ≥ 1.50",
                        color = if (isPositive) NeonPitchGreen else SlateText
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MetricBox("Cuota Real", "%.2f".format(opportunity.realDecimalOdds), CrispWhite)
                    MetricBox("Prob. Implícita", "${(opportunity.impliedProbability * 100).roundToInt()}%", SlateText)
                    MetricBox("Prob. IA", "${(opportunity.modelProbability * 100).roundToInt()}%", ElectricCyan)
                    MetricBox(
                        "EV",
                        "${if (opportunity.expectedValue >= 0) "+" else ""}${"%.1f".format(opportunity.expectedValue * 100)}%",
                        if (opportunity.expectedValue > 0) NeonPitchGreen else CrimsonAlert
                    )
                }

                if (opportunity.supportingStats.isNotEmpty() || opportunity.mainRisks.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    opportunity.supportingStats.take(2).forEach { st ->
                        Text(
                            text = "• $st",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateText
                        )
                    }
                    opportunity.mainRisks.firstOrNull()?.let { risk ->
                        Text(
                            text = "Riesgo: $risk",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberAlert
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Casa: ${opportunity.bookmaker} ($updatedTime) • Margen seg: ${"%.1f".format(opportunity.safetyMargin * 100)}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateText
                        )
                        Text(
                            text = "Diferencia IA vs Casa: ${if (opportunity.probabilityDifference >= 0) "+" else ""}${"%.1f".format(opportunity.probabilityDifference * 100)} pp",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedSlate
                        )
                    }
                    if (isPositive) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onLogValueBet,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = confidenceAccent,
                                contentColor = ObsidianBlack
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text("Auditar EV", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MetricBox(label: String, value: String, valueColor: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MutedSlate)
        Spacer(modifier = Modifier.height(2.dp))
        Text(text = value, style = MaterialTheme.typography.titleMedium, color = valueColor)
    }
}

@Composable
fun TagPill(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.12f),
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun EmptyDataNotice(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Filled.Radar,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = NeonPitchGreen,
                modifier = Modifier.size(36.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = CrispWhite
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = SlateText
            )
        }
    }
}
