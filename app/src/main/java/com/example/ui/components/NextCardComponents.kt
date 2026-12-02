package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.ConfidenceLevel
import com.example.domain.model.NextCardForecast
import com.example.domain.model.TeamSide
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun NextCardPredictionCard(
    forecast: NextCardForecast,
    onLogForecast: () -> Unit,
    onOpenMatch: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val accent = when {
        !forecast.hasSufficientData -> AmberAlert
        forecast.confidence == ConfidenceLevel.ALTA -> NeonPitchGreen
        forecast.confidence == ConfidenceLevel.MEDIA -> ElectricCyan
        else -> AmberAlert
    }
    val confIcon = when (forecast.confidence) {
        ConfidenceLevel.ALTA -> Icons.Filled.Verified
        ConfidenceLevel.MEDIA -> Icons.Filled.Speed
        ConfidenceLevel.BAJA -> Icons.Filled.WarningAmber
    }
    val updatedText = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(forecast.lastUpdatedMs))

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("next_card_forecast_${forecast.matchId}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = TacticalCard),
        border = BorderStroke(1.2.dp, accent.copy(alpha = 0.48f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Style,
                            contentDescription = "Próxima tarjeta",
                            tint = AmberAlert,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "PRÓXIMA TARJETA",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = AmberAlert
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "${forecast.matchTitle} • ${forecast.minute}'",
                        style = MaterialTheme.typography.titleMedium,
                        color = CrispWhite
                    )
                    Text(
                        text = "${forecast.competitionName} • ${forecast.dataSource.label} • Act: $updatedText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSlate
                    )
                }

                if (forecast.hasSufficientData && forecast.anyCardProbability != null) {
                    val pct = (forecast.anyCardProbability * 100).roundToInt()
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(accent.copy(alpha = 0.24f), accent.copy(alpha = 0.08f))
                                )
                            )
                            .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "$pct%",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = accent
                            )
                            Text(
                                text = "Probabilidad",
                                style = MaterialTheme.typography.labelSmall,
                                color = CrispWhite.copy(alpha = 0.8f)
                            )
                        }
                    }
                } else {
                    Surface(
                        color = DeepAmberContainer,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, AmberAlert.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "DATOS INSUFICIENTES",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = AmberAlert,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            if (!forecast.hasSufficientData || forecast.anyCardProbability == null) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = DeepAmberContainer.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, AmberAlert.copy(alpha = 0.35f))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = forecast.automaticExplanation,
                            style = MaterialTheme.typography.bodySmall,
                            color = CrispWhite
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Árbitro: ${forecast.refereeLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateText
                        )
                    }
                }
                if (onOpenMatch != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(onClick = onOpenMatch) {
                        Text("Ver ficha del partido", color = ElectricCyan)
                    }
                }
                return@Column
            }

            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { forecast.anyCardProbability.toFloat().coerceIn(0f, 1f) },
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
                TagPill("Riesgo: ${forecast.highestRiskSide.label}", CrispWhite)
                TagPill(forecast.window.label, ElectricCyan)
                Surface(
                    color = accent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(confIcon, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
                        Text(
                            text = "Confianza: ${forecast.confidence.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent
                        )
                    }
                }
            }

            // Desglose competitivo (Local / Visitante / Ninguna tarjeta)
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val homePct = ((forecast.homeCardProbability ?: 0.0) * 100).roundToInt()
                val awayPct = ((forecast.awayCardProbability ?: 0.0) * 100).roundToInt()
                val nonePct = ((forecast.noCardProbability ?: 0.0) * 100).roundToInt()
                MiniProbabilityTile(
                    label = "Tarjeta Local",
                    value = "$homePct%",
                    accent = if (forecast.highestRiskSide == TeamSide.HOME) NeonPitchGreen else CrispWhite,
                    modifier = Modifier.weight(1f)
                )
                MiniProbabilityTile(
                    label = "Tarjeta Visitante",
                    value = "$awayPct%",
                    accent = if (forecast.highestRiskSide == TeamSide.AWAY) ElectricCyan else CrispWhite,
                    modifier = Modifier.weight(1f)
                )
                MiniProbabilityTile(
                    label = "Sin Tarjeta",
                    value = "$nonePct%",
                    accent = SlateText,
                    modifier = Modifier.weight(1f)
                )
            }

            // Comparativa en 3 / 5 / 10 / 15 minutos
            if (forecast.windowBreakdown.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    forecast.windowBreakdown.forEach { wb ->
                        val selected = wb.window == forecast.window
                        Surface(
                            modifier = Modifier.weight(1f),
                            color = if (selected) accent.copy(alpha = 0.16f) else ElevatedCard,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                1.dp,
                                if (selected) accent.copy(alpha = 0.55f) else SubtleBorder
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 5.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "${wb.window.minutes} min",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) accent else MutedSlate
                                )
                                Text(
                                    text = "${(wb.anyCardProbability * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) accent else CrispWhite
                                )
                            }
                        }
                    }
                }
            }

            // Indicadores clave
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Indicadores Disciplinarios",
                style = MaterialTheme.typography.labelLarge,
                color = CrispWhite
            )
            Spacer(modifier = Modifier.height(6.dp))
            forecast.indicators.forEach { ind ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = ind.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText,
                        modifier = Modifier.weight(0.44f)
                    )
                    Text(
                        text = ind.value,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = if (ind.isAvailable) CrispWhite else AmberAlert,
                        modifier = Modifier.weight(0.56f)
                    )
                }
            }

            // Jugadores amonestados reales
            if (forecast.bookedPlayers.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                val namesText = forecast.bookedPlayers.take(4).joinToString(" • ") {
                    val cardTag = if (it.redCards > 0) "R" else "A"
                    "${it.playerName} (${it.teamSide.label.take(3)}, $cardTag)"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Gavel, contentDescription = null, tint = AmberAlert, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Amonestados: $namesText",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberAlert
                    )
                }
            }

            // Explicación automática
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                color = ElevatedCard,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, SubtleBorder)
            ) {
                Text(
                    text = forecast.automaticExplanation,
                    style = MaterialTheme.typography.bodySmall,
                    color = CrispWhite.copy(alpha = 0.92f),
                    modifier = Modifier.padding(10.dp)
                )
            }

            if (forecast.missingTelemetryNotes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Limitación de fuente: ${forecast.missingTelemetryNotes.first()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSlate
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = forecast.methodology,
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSlate,
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (onOpenMatch != null) {
                        TextButton(onClick = onOpenMatch) {
                            Text("Ficha", color = ElectricCyan)
                        }
                    }
                    OutlinedButton(
                        onClick = onLogForecast,
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("log_next_card_button_${forecast.matchId}")
                    ) {
                        Text("Registrar", style = MaterialTheme.typography.labelMedium, color = accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniProbabilityTile(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = ElevatedCard,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = SlateText, maxLines = 1)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = accent)
        }
    }
}
