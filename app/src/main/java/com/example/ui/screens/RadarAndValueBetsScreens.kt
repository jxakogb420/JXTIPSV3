package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.remote.FeedDiagnostics
import com.example.domain.engine.StatisticalPredictionEngine
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.*
import kotlin.math.roundToInt

@Composable
fun PredictiveRadarScreen(
    diagnostics: FeedDiagnostics,
    selectedWindow: PredictionWindow,
    selectedMarketFilter: RadarMarketFilter,
    cardForecasts: List<NextCardForecast>,
    predictions: List<RadarPrediction>,
    momentumAlerts: List<MomentumAlert>,
    onSelectWindow: (PredictionWindow) -> Unit,
    onSelectMarketFilter: (RadarMarketFilter) -> Unit,
    onRefresh: () -> Unit,
    onLogCardForecast: (NextCardForecast) -> Unit,
    onLogPrediction: (RadarPrediction) -> Unit,
    onOpenMatch: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var onlyHighHit by remember { mutableStateOf(true) }
    val showCardsModule = selectedMarketFilter == RadarMarketFilter.ALL || selectedMarketFilter == RadarMarketFilter.CARDS
    val nonDuplicatePredictions = remember(predictions, showCardsModule, onlyHighHit) {
        val base = if (showCardsModule) predictions.filter { it.eventType != RadarEventType.NEXT_CARD } else predictions
        val filtered = if (onlyHighHit) {
            base.filter { StatisticalPredictionEngine.isAboveMinHitRate(it.probability) }
        } else {
            base
        }
        filtered.sortedByDescending { it.probability }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
        }

        item {
            Text(
                text = "Ventana Predictiva en Vivo",
                style = MaterialTheme.typography.titleMedium,
                color = CrispWhite
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PredictionWindow.entries.forEach { w ->
                    FilterChip(
                        selected = selectedWindow == w,
                        onClick = { onSelectWindow(w) },
                        label = { Text(w.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DeepEmeraldContainer,
                            selectedLabelColor = NeonPitchGreen
                        )
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Radares Independientes por Mercado",
                style = MaterialTheme.typography.labelLarge,
                color = SlateText
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RadarMarketFilter.entries.forEach { mf ->
                    FilterChip(
                        selected = selectedMarketFilter == mf,
                        onClick = { onSelectMarketFilter(mf) },
                        label = { Text(mf.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricCyan.copy(alpha = 0.16f),
                            selectedLabelColor = ElectricCyan
                        ),
                        modifier = Modifier.testTag("radar_market_chip_${mf.name}")
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            FilterChip(
                selected = onlyHighHit,
                onClick = { onlyHighHit = !onlyHighHit },
                label = { Text("Solo > 65% acierto (mayor a menor)") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = DeepEmeraldContainer,
                    selectedLabelColor = NeonPitchGreen
                ),
                modifier = Modifier.testTag("radar_only_high_hit_chip")
            )
        }

        if (momentumAlerts.isNotEmpty()) {
            item {
                Text(
                    text = "Alertas Activas en Vivo (${momentumAlerts.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = AmberAlert
                )
            }
            items(momentumAlerts, key = { it.id }) { alert ->
                MomentumAlertCard(alert = alert, onClick = { onOpenMatch(alert.matchId) })
            }
        }

        if (showCardsModule && cardForecasts.isNotEmpty()) {
            item {
                Text(
                    text = "Radar Disciplinario: Próxima Tarjeta (${cardForecasts.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = AmberAlert
                )
            }
            items(cardForecasts, key = { "card_${it.matchId}_${it.window}" }) { forecast ->
                NextCardPredictionCard(
                    forecast = forecast,
                    onLogForecast = { onLogCardForecast(forecast) },
                    onOpenMatch = { onOpenMatch(forecast.matchId) }
                )
            }
        }

        item {
            val sectionTitle = when (selectedMarketFilter) {
                RadarMarketFilter.CARDS -> "Eventos de Faltas y Disciplina (${nonDuplicatePredictions.size})"
                RadarMarketFilter.CORNERS -> "Radar de Próximo Córner (${nonDuplicatePredictions.size})"
                RadarMarketFilter.SHOTS -> "Radar de Remates y A Puerta (${nonDuplicatePredictions.size})"
                RadarMarketFilter.GOALS -> "Radar de Próximo Gol (${nonDuplicatePredictions.size})"
                RadarMarketFilter.ALL -> "Otros Acontecimientos Probables (${nonDuplicatePredictions.size})"
            }
            Text(
                text = sectionTitle,
                style = MaterialTheme.typography.titleMedium,
                color = CrispWhite
            )
        }

        if (nonDuplicatePredictions.isEmpty() && (!showCardsModule || cardForecasts.isEmpty())) {
            item {
                EmptyDataNotice(
                    title = if (onlyHighHit) "Sin eventos en vivo con > 65% de acierto" else "Sin eventos en vivo para proyectar",
                    subtitle = if (onlyHighHit) {
                        "No hay acontecimientos proyectados por encima del 65% en esta ventana. Puedes desactivar el filtro para ver probabilidades menores."
                    } else {
                        "El radar predictivo calcula probabilidades dinámicas cuando hay partidos en directo con métricas estadísticas reales."
                    },
                    icon = Icons.Filled.Radar
                )
            }
        } else {
            items(nonDuplicatePredictions, key = { "${it.matchId}_${it.eventType}_${it.window}" }) { pred ->
                RadarPredictionCard(
                    prediction = pred,
                    onLogPrediction = { onLogPrediction(pred) }
                )
            }
        }
    }
}

private enum class HitRateFilter {
    ALL, TOP_75, SOLID_66
}

@Composable
fun ValueBetsScreen(
    diagnostics: FeedDiagnostics,
    valueBets: List<ValueBetOpportunity>,
    onRefresh: () -> Unit,
    onLogValueBet: (ValueBetOpportunity) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedHitTier by remember { mutableStateOf(HitRateFilter.ALL) }

    val baseEligibleBets = remember(valueBets) {
        valueBets
            .filter {
                it.confidence != ConfidenceLevel.BAJA &&
                    StatisticalPredictionEngine.isAboveMinHitRate(it.modelProbability) &&
                    it.realDecimalOdds >= StatisticalPredictionEngine.MIN_MARKET_ODDS
            }
            .sortedWith(
                compareByDescending<ValueBetOpportunity> { it.modelProbability }
                    .thenByDescending { it.expectedValue }
            )
    }
    val top75Count = remember(baseEligibleBets) {
        baseEligibleBets.count { (it.modelProbability * 100).roundToInt() >= 75 }
    }
    val solid66Count = remember(baseEligibleBets) {
        baseEligibleBets.count { (it.modelProbability * 100).roundToInt() in 66..74 }
    }

    val filteredBets = remember(baseEligibleBets, selectedHitTier) {
        when (selectedHitTier) {
            HitRateFilter.TOP_75 -> baseEligibleBets.filter { (it.modelProbability * 100).roundToInt() >= 75 }
            HitRateFilter.SOLID_66 -> baseEligibleBets.filter { (it.modelProbability * 100).roundToInt() in 66..74 }
            HitRateFilter.ALL -> baseEligibleBets
        }
    }

    val confirmed = remember(filteredBets) {
        filteredBets.filter { it.isConfirmedValueBet }
    }
    val rejected = remember(filteredBets) {
        filteredBets.filter { !it.isConfirmedValueBet }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
        }

        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = TacticalCard,
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Info, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Metodología y Filtro por % de Acierto", style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Probabilidad implícita = 1 / Cuota decimal • EV = (Probabilidad IA × Cuota) - 1\nOrdenado de mayor a menor % de acierto (> 65%) en mercados razonables con cuotas ≥ 1.50.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ConfidenceLegendBox(
                            title = "≥ 75% Acierto",
                            detail = "Máxima probabilidad • Cuota ≥ 1.50",
                            accent = NeonPitchGreen,
                            container = DeepEmeraldContainer,
                            icon = Icons.Filled.Verified,
                            modifier = Modifier.weight(1f)
                        )
                        ConfidenceLegendBox(
                            title = "66%–74% Acierto",
                            detail = "Base estadística sólida • EV > +3%",
                            accent = ElectricCyan,
                            container = ElectricCyan.copy(alpha = 0.12f),
                            icon = Icons.Filled.Speed,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedHitTier == HitRateFilter.ALL,
                    onClick = { selectedHitTier = HitRateFilter.ALL },
                    label = { Text("Todos >65% (${baseEligibleBets.size})") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ElevatedCard,
                        selectedLabelColor = CrispWhite
                    ),
                    modifier = Modifier.testTag("vb_filter_all")
                )
                FilterChip(
                    selected = selectedHitTier == HitRateFilter.TOP_75,
                    onClick = {
                        selectedHitTier = if (selectedHitTier == HitRateFilter.TOP_75) HitRateFilter.ALL else HitRateFilter.TOP_75
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Verified,
                            contentDescription = null,
                            tint = NeonPitchGreen,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("≥ 75% Acierto ($top75Count)") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = DeepEmeraldContainer,
                        selectedLabelColor = NeonPitchGreen
                    ),
                    modifier = Modifier.testTag("vb_filter_high")
                )
                FilterChip(
                    selected = selectedHitTier == HitRateFilter.SOLID_66,
                    onClick = {
                        selectedHitTier = if (selectedHitTier == HitRateFilter.SOLID_66) HitRateFilter.ALL else HitRateFilter.SOLID_66
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Speed,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("66%–74% Acierto ($solid66Count)") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ElectricCyan.copy(alpha = 0.16f),
                        selectedLabelColor = ElectricCyan
                    ),
                    modifier = Modifier.testTag("vb_filter_medium")
                )
            }
        }

        if (!diagnostics.oddsApiConfigured) {
            item {
                EmptyDataNotice(
                    title = "SIN CUOTAS DISPONIBLES",
                    subtitle = "No hay proveedor de cuotas conectado. Para comparar probabilidades reales contra casas de apuestas sin inventar cuotas, configura ODDS_API_KEY en el panel Secrets de AI Studio.",
                    icon = Icons.Filled.AttachMoney
                )
            }
        } else if (filteredBets.isEmpty()) {
            item {
                EmptyDataNotice(
                    title = "SIN PICKS > 65% Y CUOTA ≥ 1.50",
                    subtitle = "No hay mercados razonables con probabilidad estimada superior al 65% y cuota real ≥ 1.50 para este filtro en este momento.",
                    icon = Icons.Filled.AttachMoney
                )
            }
        } else {
            if (confirmed.isEmpty()) {
                item {
                    Text(
                        text = "NO HAY PICKS CON VALOR MATEMÁTICO CONFIRMADO",
                        style = MaterialTheme.typography.titleMedium,
                        color = AmberAlert
                    )
                }
            } else {
                item {
                    ConfidenceSectionHeader(
                        title = "Value Bets Confirmados (> 65% • Mayor a Menor) (${confirmed.size})",
                        accent = NeonPitchGreen,
                        icon = Icons.Filled.Verified
                    )
                }
                items(confirmed, key = { "vb_${it.matchId}_${it.marketName}_${it.selection}" }) { vb ->
                    ValueBetCard(opportunity = vb, onLogValueBet = { onLogValueBet(vb) })
                }
            }

            if (rejected.isNotEmpty()) {
                item {
                    Text(
                        text = "Mercados > 65% y ≥ 1.50 Sin Ventaja EV (${rejected.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = SlateText
                    )
                }
                items(rejected.take(12), key = { "rej_${it.matchId}_${it.marketName}_${it.selection}" }) { vb ->
                    ValueBetCard(opportunity = vb, onLogValueBet = { onLogValueBet(vb) })
                }
            }
        }
    }
}

@Composable
private fun ConfidenceLegendBox(
    title: String,
    detail: String,
    accent: Color,
    container: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = container,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = CrispWhite.copy(alpha = 0.85f)
            )
        }
    }
}

@Composable
private fun ConfidenceSectionHeader(
    title: String,
    accent: Color,
    icon: ImageVector
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = accent
        )
    }
}
