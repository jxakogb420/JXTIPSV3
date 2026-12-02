package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.remote.FeedDiagnostics
import com.example.domain.engine.StatisticalPredictionEngine
import com.example.domain.model.ConfidenceLevel
import com.example.domain.model.MarketAnalysis
import com.example.domain.model.MarketCategory
import com.example.domain.model.NextCardForecast
import com.example.ui.components.ConnectionTelemetryBanner
import com.example.ui.components.EmptyDataNotice
import com.example.ui.components.NextCardPredictionCard
import com.example.ui.components.TagPill
import com.example.ui.theme.*
import kotlin.math.roundToInt

@Composable
fun SpecializedMarketScreen(
    category: MarketCategory,
    title: String,
    subtitle: String,
    diagnostics: FeedDiagnostics,
    allMarkets: List<MarketAnalysis>,
    onRefresh: () -> Unit,
    onLogMarket: (MarketAnalysis) -> Unit,
    onOpenMatch: (String) -> Unit,
    modifier: Modifier = Modifier,
    cardForecasts: List<NextCardForecast> = emptyList(),
    onLogCardForecast: (NextCardForecast) -> Unit = {}
) {
    val filtered = allMarkets
        .filter {
            it.category == category &&
                it.confidence != ConfidenceLevel.BAJA &&
                StatisticalPredictionEngine.isAboveMinHitRate(it.modelProbability) &&
                it.modelProbability <= StatisticalPredictionEngine.MAX_REASONABLE_MARKET_PROB &&
                (it.realDecimalOdds == null || it.realDecimalOdds >= StatisticalPredictionEngine.MIN_MARKET_ODDS)
        }
        .sortedByDescending { it.modelProbability }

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
                border = BorderStroke(1.dp, SubtleBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = title, style = MaterialTheme.typography.titleLarge, color = CrispWhite)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = SlateText)
                    Spacer(modifier = Modifier.height(8.dp))
                    TagPill("Filtro activo: > 65% Acierto • Mayor a Menor • Cuotas ≥ 1.50", NeonPitchGreen)
                }
            }
        }

        if (category == MarketCategory.CARDS && cardForecasts.isNotEmpty()) {
            item {
                Text(
                    text = "Radar en Vivo: Próxima Tarjeta (${cardForecasts.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = CrispWhite
                )
            }
            items(cardForecasts, key = { "spec_card_${it.matchId}_${it.window.name}" }) { forecast ->
                NextCardPredictionCard(
                    forecast = forecast,
                    onLogForecast = { onLogCardForecast(forecast) },
                    onOpenMatch = { onOpenMatch(forecast.matchId) }
                )
            }
        }

        if (filtered.isEmpty() && (category != MarketCategory.CARDS || cardForecasts.isEmpty())) {
            item {
                EmptyDataNotice(
                    title = "Sin mercados > 65% de acierto en ${category.label}",
                    subtitle = "Solo se muestran mercados razonables con más de 65% de probabilidad de acierto (cuotas reales ≥ 1.50), ordenados de mayor a menor.",
                    icon = Icons.Filled.Analytics
                )
            }
        } else if (filtered.isNotEmpty()) {
            items(filtered, key = { "${it.matchId}_${it.marketName}_${it.selection}" }) { market ->
                MarketAnalysisCard(
                    market = market,
                    onLogMarket = { onLogMarket(market) },
                    onOpenMatch = { onOpenMatch(market.matchId) }
                )
            }
        }
    }
}

@Composable
fun MarketAnalysisCard(
    market: MarketAnalysis,
    onLogMarket: () -> Unit,
    onOpenMatch: () -> Unit,
    modifier: Modifier = Modifier,
    showOpenMatchButton: Boolean = true
) {
    val pct = (market.modelProbability * 100).roundToInt()
    val accent = when {
        pct >= 75 -> NeonPitchGreen
        pct > 65 -> ElectricCyan
        else -> AmberAlert
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = TacticalCard),
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${market.matchTitle} • ${market.competitionName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = SlateText
                    )
                    Text(
                        text = "${market.marketName} — ${market.selection}",
                        style = MaterialTheme.typography.titleMedium,
                        color = CrispWhite
                    )
                }
                Surface(
                    color = accent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.titleLarge,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TagPill("$pct% Acierto", accent)
                TagPill(
                    "Confianza: ${market.confidence.label}",
                    if (market.confidence == ConfidenceLevel.ALTA) NeonPitchGreen else ElectricCyan
                )
                TagPill("Justa: ${"%.2f".format(market.fairOdds)}", ElectricCyan)
            }

            if (market.realDecimalOdds != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TagPill("Cuota casa: ${"%.2f".format(market.realDecimalOdds)}", NeonPitchGreen)
                    market.impliedProbability?.let { imp ->
                        TagPill("Implícita: ${(imp * 100).roundToInt()}%", SlateText)
                    }
                    market.expectedValue?.let { ev ->
                        TagPill(
                            "EV: ${if (ev >= 0) "+" else ""}${"%.1f".format(ev * 100)}%",
                            if (ev >= 0.03) NeonPitchGreen else AmberAlert
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            market.statisticalDrivers.forEach { d ->
                Text("• $d", style = MaterialTheme.typography.bodySmall, color = SlateText)
            }

            market.mainRisks.firstOrNull()?.let { risk ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Riesgo principal: $risk",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberAlert
                )
            }

            if (market.dataSufficiencyNote != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Nota de datos: ${market.dataSufficiencyNote}",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberAlert
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = market.methodology,
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSlate,
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (showOpenMatchButton) {
                        TextButton(onClick = onOpenMatch) {
                            Text("Ficha", color = ElectricCyan)
                        }
                    }
                    OutlinedButton(
                        onClick = onLogMarket,
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("Registrar", style = MaterialTheme.typography.labelMedium, color = accent)
                    }
                }
            }
        }
    }
}
