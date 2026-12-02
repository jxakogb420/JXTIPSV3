package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ai.AiInsightState
import com.example.domain.model.*
import com.example.ui.MatchDetailState
import com.example.ui.components.*
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatchDetailScreen(
    detailState: MatchDetailState,
    onBack: () -> Unit,
    onRefreshDetail: () -> Unit,
    onSetHalfFilter: (HalfFilter) -> Unit,
    onSetRadarWindow: (PredictionWindow) -> Unit,
    onRequestGeminiInsight: () -> Unit,
    onLogCardForecast: (NextCardForecast) -> Unit,
    onLogRadarPrediction: (RadarPrediction) -> Unit,
    onLogValueBet: (ValueBetOpportunity) -> Unit,
    modifier: Modifier = Modifier,
    onLogMarket: (MarketAnalysis) -> Unit = {}
) {
    val match = detailState.match
    var showGeminiAssistant by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_match_detail"),
        containerColor = ObsidianBlack,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = match?.let { "${it.homeShortName} vs ${it.awayShortName}" } ?: "Detalle del Partido",
                        style = MaterialTheme.typography.titleLarge,
                        color = CrispWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("detail_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Volver",
                            tint = CrispWhite
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showGeminiAssistant = !showGeminiAssistant },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "Asistente Táctico IA",
                            tint = if (showGeminiAssistant) ElectricCyan else SlateText
                        )
                    }
                    IconButton(
                        onClick = onRefreshDetail,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("detail_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Actualizar ficha",
                            tint = NeonPitchGreen
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PitchSurface)
            )
        }
    ) { padding ->
        if (match == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = NeonPitchGreen)
            }
            return@Scaffold
        }

        val updatedText = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(match.lastUpdatedMs))
        val goalsMarkets = remember(detailState.allMarkets) {
            detailState.allMarkets.filter { it.category == MarketCategory.GOALS }.take(6)
        }
        val cornersMarkets = remember(detailState.allMarkets) {
            detailState.allMarkets.filter { it.category == MarketCategory.CORNERS }.take(6)
        }
        val shotsMarkets = remember(detailState.allMarkets) {
            detailState.allMarkets.filter { it.category == MarketCategory.SHOTS }.take(6)
        }
        val cardsMarkets = remember(detailState.allMarkets) {
            detailState.allMarkets.filter { it.category == MarketCategory.CARDS }.take(6)
        }
        val pace5 = remember(match.timeline) { computeTimelineDelta(match.timeline, 5) }
        val pace10 = remember(match.timeline) { computeTimelineDelta(match.timeline, 10) }
        val pace15 = remember(match.timeline) { computeTimelineDelta(match.timeline, 15) }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // BLOQUE 1: Resumen del partido
            item {
                MatchHeaderSummaryBlock(
                    match = match,
                    updatedText = updatedText,
                    homeHist = detailState.homeHistory,
                    awayHist = detailState.awayHistory
                )
            }

            detailState.contextReport?.let { report ->
                item {
                    SituationalContextCard(
                        report = report,
                        homeShort = match.homeShortName,
                        awayShort = match.awayShortName
                    )
                }
            }

            if (showGeminiAssistant || detailState.aiInsight !is AiInsightState.Idle) {
                item {
                    GeminiMatchAssistantCard(
                        aiState = detailState.aiInsight,
                        onAnalyze = onRequestGeminiInsight
                    )
                }
            }

            // BLOQUE 2: Estadísticas actuales
            item {
                SectionHeading("2. Estadísticas actuales")
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HalfFilter.entries.forEach { hf ->
                        FilterChip(
                            selected = detailState.halfFilter == hf,
                            onClick = { onSetHalfFilter(hf) },
                            label = { Text(hf.label) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                LiveStatsBreakdownCard(match = match, halfFilter = detailState.halfFilter)
            }

            // BLOQUE 3: Ritmo 5 / 10 / 15 min y predicción del próximo evento + alertas
            item {
                SectionHeading("3. Ritmo 5 / 10 / 15 min y próximo evento")
                Spacer(modifier = Modifier.height(8.dp))
                PaceWindowsSummaryCard(
                    match = match,
                    pace5 = pace5,
                    pace10 = pace10,
                    pace15 = pace15
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PredictionWindow.entries.forEach { w ->
                        FilterChip(
                            selected = detailState.radarWindow == w,
                            onClick = { onSetRadarWindow(w) },
                            label = { Text(w.label) }
                        )
                    }
                }
            }

            if (detailState.alerts.isNotEmpty()) {
                items(detailState.alerts, key = { "alert_${it.id}" }) { alert ->
                    MomentumAlertCard(alert = alert, onClick = {})
                }
            }

            val cardForecast = detailState.nextCardForecast
            if (cardForecast != null) {
                item {
                    NextCardPredictionCard(
                        forecast = cardForecast,
                        onLogForecast = { onLogCardForecast(cardForecast) }
                    )
                }
            }

            val nextEventPredictions = detailState.radarPredictions.filter {
                it.eventType != RadarEventType.NO_RELEVANT_EVENT &&
                    (cardForecast == null || it.eventType != RadarEventType.NEXT_CARD)
            }
            if (nextEventPredictions.isEmpty() && cardForecast == null) {
                item {
                    EmptyDataNotice(
                        title = "Radar en espera",
                        subtitle = if (match.status == MatchStatus.LIVE || match.status == MatchStatus.HALFTIME) {
                            "DATOS INSUFICIENTES para proyectar eventos de corto plazo en esta ventana."
                        } else {
                            "Las probabilidades de próximo evento (3, 5, 10 y 15 min) se activan cuando el partido inicia."
                        }
                    )
                }
            } else {
                items(nextEventPredictions, key = { "rad_${it.eventType}_${it.window}" }) { pred ->
                    RadarPredictionCard(
                        prediction = pred,
                        onLogPrediction = { onLogRadarPrediction(pred) }
                    )
                }
            }

            // BLOQUE 4: Análisis de goles
            item { SectionHeading("4. Análisis de goles") }
            if (goalsMarkets.isEmpty()) {
                item {
                    InsufficientSectionCard("DATOS INSUFICIENTES para proyectar mercados de goles con respaldo individual.")
                }
            } else {
                items(goalsMarkets, key = { "goal_${it.marketName}_${it.selection}" }) { market ->
                    CompactMarketAnalysisCard(
                        market = market,
                        onLogMarket = { onLogMarket(market) }
                    )
                }
            }

            // BLOQUE 5: Análisis de córners
            item { SectionHeading("5. Análisis de córners") }
            if (cornersMarkets.isEmpty()) {
                item {
                    InsufficientSectionCard("DATOS INSUFICIENTES para estimar líneas de córners (sin historial ni conteo en vivo).")
                }
            } else {
                items(cornersMarkets, key = { "cor_${it.marketName}_${it.selection}" }) { market ->
                    CompactMarketAnalysisCard(
                        market = market,
                        onLogMarket = { onLogMarket(market) }
                    )
                }
            }

            // BLOQUE 6: Análisis de remates
            item { SectionHeading("6. Análisis de remates") }
            if (shotsMarkets.isEmpty()) {
                item {
                    InsufficientSectionCard("DATOS INSUFICIENTES para estimar remates totales o al arco.")
                }
            } else {
                items(shotsMarkets, key = { "shot_${it.marketName}_${it.selection}" }) { market ->
                    CompactMarketAnalysisCard(
                        market = market,
                        onLogMarket = { onLogMarket(market) }
                    )
                }
            }

            // BLOQUE 7: Análisis de tarjetas
            item { SectionHeading("7. Análisis de tarjetas y disciplina") }
            if (match.referee != null || (match.statsHome.fouls ?: 0) + (match.statsAway.fouls ?: 0) > 0) {
                item {
                    DisciplineSummaryLine(match = match)
                }
            }
            if (cardsMarkets.isEmpty()) {
                item {
                    InsufficientSectionCard("DATOS INSUFICIENTES para mercados de tarjetas (faltan datos arbitrales/disciplinarios).")
                }
            } else {
                items(cardsMarkets, key = { "card_${it.marketName}_${it.selection}" }) { market ->
                    CompactMarketAnalysisCard(
                        market = market,
                        onLogMarket = { onLogMarket(market) }
                    )
                }
            }

            // BLOQUE 8: Oportunidades de valor
            item { SectionHeading("8. Oportunidades de valor") }
            if (match.odds == null) {
                item {
                    EmptyDataNotice(
                        title = "Sin cuotas reales disponibles",
                        subtitle = "No hay cuotas decimales de casas para comparar contra el modelo. No se fabrican cuotas."
                    )
                }
            } else if (detailState.valueBets.isEmpty()) {
                item {
                    EmptyDataNotice(
                        title = "NO SE DETECTARON PICKS CON VALOR",
                        subtitle = "Las cuotas reales actuales no ofrecen ventaja matemática positiva ni EV suficiente."
                    )
                }
            } else {
                items(detailState.valueBets, key = { "vb_${it.marketName}_${it.selection}" }) { vb ->
                    ValueBetCard(opportunity = vb, onLogValueBet = { onLogValueBet(vb) })
                }
            }

            // Cronología compacta de eventos reales (si existen)
            if (match.events.isNotEmpty()) {
                item { SectionHeading("Cronología reciente") }
                items(match.events.take(10)) { ev ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = TacticalCard
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${ev.minute}'", style = MaterialTheme.typography.labelLarge, color = NeonPitchGreen)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "${ev.type.label} (${ev.side.label})${ev.playerName?.let { " - $it" } ?: ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = CrispWhite,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = CrispWhite
    )
}

@Composable
private fun InsufficientSectionCard(message: String) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = TacticalCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = SlateText,
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        )
    }
}

@Composable
private fun MatchHeaderSummaryBlock(
    match: MatchSnapshot,
    updatedText: String,
    homeHist: TeamHistoricalProfile?,
    awayHist: TeamHistoricalProfile?
) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = TacticalCard,
        border = BorderStroke(1.dp, NeonPitchGreen.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "1. Resumen del partido • ${match.competition.name} (${match.roundOrMatchday})",
                style = MaterialTheme.typography.labelMedium,
                color = ElectricCyan
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    TeamCrest(match.homeTeamName, match.homeLogoUrl, sizeDp = 42)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(match.homeTeamName, style = MaterialTheme.typography.titleSmall, color = CrispWhite)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (match.homeScore != null && match.awayScore != null) {
                            "${match.homeScore} - ${match.awayScore}"
                        } else "vs",
                        style = MaterialTheme.typography.displaySmall,
                        color = CrispWhite
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        color = DeepEmeraldContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "${match.status.label} • ${match.clockDisplay}",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonPitchGreen,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    TeamCrest(match.awayTeamName, match.awayLogoUrl, sizeDp = 42)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(match.awayTeamName, style = MaterialTheme.typography.titleSmall, color = CrispWhite)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Fuente: ${match.dataSource.label} • Act: $updatedText",
                style = MaterialTheme.typography.labelSmall,
                color = SlateText
            )
            if (homeHist != null || awayHist != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Muestra real: ${match.homeShortName} (${homeHist?.sampleSize ?: 0} PJ) vs ${match.awayShortName} (${awayHist?.sampleSize ?: 0} PJ)",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateText
                )
            }
            val contextBits = listOfNotNull(
                match.venueName?.let { "Estadio: $it" },
                if (!match.homeFormSummary.isNullOrBlank() && !match.awayFormSummary.isNullOrBlank()) {
                    "Récord: ${match.homeShortName} ${match.homeFormSummary} vs ${match.awayShortName} ${match.awayFormSummary}"
                } else null,
                match.headToHeadSummary,
                match.absencesNote?.let { "Bajas: $it" }
            )
            if (contextBits.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = contextBits.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = ElectricCyan
                )
            }
        }
    }
}

@Composable
private fun SituationalContextCard(
    report: MatchContextReport,
    homeShort: String,
    awayShort: String
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Contexto situacional (10 factores)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = CrispWhite,
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (report.isDerbyOrRivalry) {
                        TagPill("DERBI", AmberAlert)
                    }
                    TagPill(
                        text = "${report.dataCompletenessPct}% cobertura",
                        color = if (report.dataCompletenessPct >= 60) NeonPitchGreen else ElectricCyan
                    )
                }
            }

            listOf(
                "Competición" to report.competitionProfileLabel,
                "Forma $homeShort" to report.homeFormSummaryLabel,
                "Forma $awayShort" to report.awayFormSummaryLabel,
                "Cancha y localía" to report.venueHomeAdvantageLabel,
                "Árbitro" to report.refereeSummaryLabel,
                "Alineaciones y bajas" to report.lineupsAvailabilityLabel,
                "Encaje táctico" to report.tacticalMatchupLabel,
                "Calendario y fatiga" to report.scheduleFatigueLabel,
                "Contexto especial" to report.specialContextLabel
            ).forEach { (label, value) ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = PitchSurface,
                    border = BorderStroke(0.75.dp, SubtleBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(label, style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(value, style = MaterialTheme.typography.bodySmall, color = CrispWhite)
                    }
                }
            }

            if (report.relevantDrivers.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    report.relevantDrivers.take(5).forEach { driver ->
                        Text(
                            text = "• $driver",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateText
                        )
                    }
                }
            }

            if (report.missingContextNotes.isNotEmpty()) {
                Text(
                    text = "No confirmado / N/D: ${report.missingContextNotes.joinToString(" • ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberAlert
                )
            }
        }
    }
}

private data class TimelineDeltaSummary(
    val shotsTotal: Int,
    val cornersTotal: Int,
    val foulsTotal: Int,
    val cardsTotal: Int,
    val hasSamples: Boolean
)

private fun computeTimelineDelta(points: List<MatchTimePoint>, windowMin: Int): TimelineDeltaSummary {
    if (points.size < 2) return TimelineDeltaSummary(0, 0, 0, 0, hasSamples = false)
    val sorted = points.sortedBy { it.minute }
    val latest = sorted.last()
    val cutoff = (latest.minute - windowMin).coerceAtLeast(0)
    val base = sorted.lastOrNull { it.minute <= cutoff } ?: sorted.first()
    if (latest.minute == base.minute) return TimelineDeltaSummary(0, 0, 0, 0, hasSamples = false)

    val shots = ((latest.homeShots - base.homeShots) + (latest.awayShots - base.awayShots)).coerceAtLeast(0)
    val corners = ((latest.homeCorners - base.homeCorners) + (latest.awayCorners - base.awayCorners)).coerceAtLeast(0)
    val fouls = (((latest.homeFouls ?: 0) - (base.homeFouls ?: 0)) +
        ((latest.awayFouls ?: 0) - (base.awayFouls ?: 0))).coerceAtLeast(0)
    val cards = (((latest.homeCards ?: 0) - (base.homeCards ?: 0)) +
        ((latest.awayCards ?: 0) - (base.awayCards ?: 0))).coerceAtLeast(0)
    return TimelineDeltaSummary(shots, corners, fouls, cards, hasSamples = true)
}

@Composable
private fun PaceWindowsSummaryCard(
    match: MatchSnapshot,
    pace5: TimelineDeltaSummary,
    pace10: TimelineDeltaSummary,
    pace15: TimelineDeltaSummary
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "Actividad reciente en ventanas de tiempo",
                style = MaterialTheme.typography.labelMedium,
                color = ElectricCyan
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (!pace5.hasSamples && !pace10.hasSamples && !pace15.hasSamples) {
                Text(
                    text = if (match.status == MatchStatus.LIVE || match.status == MatchStatus.HALFTIME) {
                        "Muestreando evolución minuto a minuto del partido (aún sin intervalos de 5/10/15 min acumulados)."
                    } else {
                        "Disponible únicamente cuando el encuentro está en juego."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateText
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PaceWindowCell("Últ. 5 min", pace5, Modifier.weight(1f))
                    PaceWindowCell("Últ. 10 min", pace10, Modifier.weight(1f))
                    PaceWindowCell("Últ. 15 min", pace15, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PaceWindowCell(
    title: String,
    delta: TimelineDeltaSummary,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = PitchSurface,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
            Spacer(modifier = Modifier.height(4.dp))
            if (!delta.hasSamples) {
                Text("N/D", style = MaterialTheme.typography.labelMedium, color = MutedSlate)
            } else {
                Text("Remates: +${delta.shotsTotal}", style = MaterialTheme.typography.bodySmall, color = CrispWhite)
                Text("Córners: +${delta.cornersTotal}", style = MaterialTheme.typography.bodySmall, color = NeonPitchGreen)
                Text("Faltas: +${delta.foulsTotal} • Tarj: +${delta.cardsTotal}", style = MaterialTheme.typography.labelSmall, color = SlateText)
            }
        }
    }
}

@Composable
private fun DisciplineSummaryLine(match: MatchSnapshot) {
    val ref = match.referee
    val totalFouls = (match.statsHome.fouls ?: 0) + (match.statsAway.fouls ?: 0)
    val totalCards = (match.statsHome.yellowCards ?: 0) + (match.statsAway.yellowCards ?: 0)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = TacticalCard,
        border = BorderStroke(1.dp, AmberAlert.copy(alpha = 0.35f))
    ) {
        Text(
            text = buildString {
                append("Faltas acumuladas: $totalFouls • Amarillas: $totalCards")
                if (ref != null) {
                    append(" • Árbitro: ${ref.name}")
                    ref.avgCardsPerMatch?.let { append(" (${"%.2f".format(it)} tarj/p)") }
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = AmberAlert,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        )
    }
}

@Composable
private fun CompactMarketAnalysisCard(
    market: MarketAnalysis,
    onLogMarket: () -> Unit
) {
    val hitPct = (market.modelProbability * 100).roundToInt()
    val accent: Color = when {
        hitPct >= 75 -> NeonPitchGreen
        hitPct > 65 -> ElectricCyan
        else -> AmberAlert
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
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
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(market.marketName, style = MaterialTheme.typography.labelSmall, color = SlateText)
                    Text(
                        text = market.selection,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = CrispWhite
                    )
                }
                TagPill(text = "$hitPct% Prob. IA", color = accent)
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TagPill(text = "Confianza ${market.confidence.label}", color = SlateText)
                TagPill(text = "Cuota justa ${"%.2f".format(market.fairOdds)}", color = ElectricCyan)
                market.realDecimalOdds?.let { odds ->
                    TagPill(text = "Real ${"%.2f".format(odds)}", color = NeonPitchGreen)
                }
            }

            market.statisticalDrivers.firstOrNull()?.let { driver ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = driver, style = MaterialTheme.typography.bodySmall, color = SlateText)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = market.methodology,
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSlate,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onLogMarket) {
                    Text("Auditar", color = accent)
                }
            }
        }
    }
}

@Composable
private fun LiveStatsBreakdownCard(match: MatchSnapshot, halfFilter: HalfFilter) {
    val h = match.statsHome
    val a = match.statsAway

    Surface(
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            StatComparisonBar("Posesión %", h.possessionPct, a.possessionPct)
            StatComparisonBar("Remates totales", h.shotsTotal, a.shotsTotal)
            StatComparisonBar("Remates a puerta", h.shotsOnTarget, a.shotsOnTarget)
            StatComparisonBar(
                "Córners",
                when (halfFilter) {
                    HalfFilter.FIRST_HALF -> h.cornersFirstHalf ?: h.cornersTotal
                    HalfFilter.SECOND_HALF -> h.cornersSecondHalf
                    HalfFilter.FULL_MATCH -> h.cornersTotal
                },
                when (halfFilter) {
                    HalfFilter.FIRST_HALF -> a.cornersFirstHalf ?: a.cornersTotal
                    HalfFilter.SECOND_HALF -> a.cornersSecondHalf
                    HalfFilter.FULL_MATCH -> a.cornersTotal
                }
            )
            StatComparisonBar("Faltas", h.fouls, a.fouls)
            StatComparisonBar("Tarjetas amarillas", h.yellowCards, a.yellowCards)
            StatComparisonBar("Tarjetas rojas", h.redCards, a.redCards)
            StatComparisonBarDouble("xG (Goles esperados)", h.expectedGoals, a.expectedGoals)

            if (match.missingMetrics.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Datos no provistos por ${match.dataSource.label}: ${match.missingMetrics.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberAlert
                )
            }
        }
    }
}

@Composable
private fun StatComparisonBar(label: String, homeVal: Int?, awayVal: Int?) {
    val total = ((homeVal ?: 0) + (awayVal ?: 0)).coerceAtLeast(1).toFloat()
    val homeFrac = if (homeVal != null && awayVal != null) (homeVal / total).coerceIn(0.05f, 0.95f) else 0.5f

    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(homeVal?.toString() ?: "N/D", style = MaterialTheme.typography.labelMedium, color = NeonPitchGreen)
            Text(label, style = MaterialTheme.typography.bodySmall, color = SlateText)
            Text(awayVal?.toString() ?: "N/D", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(ElevatedCard)
        ) {
            if (homeVal != null && awayVal != null) {
                Box(
                    modifier = Modifier
                        .weight(homeFrac)
                        .fillMaxHeight()
                        .background(NeonPitchGreen)
                )
                Box(
                    modifier = Modifier
                        .weight(1f - homeFrac)
                        .fillMaxHeight()
                        .background(ElectricCyan)
                )
            }
        }
    }
}

@Composable
private fun StatComparisonBarDouble(label: String, homeVal: Double?, awayVal: Double?) {
    val total = ((homeVal ?: 0.0) + (awayVal ?: 0.0)).coerceAtLeast(0.01).toFloat()
    val homeFrac = if (homeVal != null && awayVal != null) ((homeVal.toFloat()) / total).coerceIn(0.05f, 0.95f) else 0.5f

    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(homeVal?.let { "%.2f".format(it) } ?: "N/D", style = MaterialTheme.typography.labelMedium, color = NeonPitchGreen)
            Text(label, style = MaterialTheme.typography.bodySmall, color = SlateText)
            Text(awayVal?.let { "%.2f".format(it) } ?: "N/D", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(ElevatedCard)
        ) {
            if (homeVal != null && awayVal != null) {
                Box(
                    modifier = Modifier
                        .weight(homeFrac)
                        .fillMaxHeight()
                        .background(NeonPitchGreen)
                )
                Box(
                    modifier = Modifier
                        .weight(1f - homeFrac)
                        .fillMaxHeight()
                        .background(ElectricCyan)
                )
            }
        }
    }
}

@Composable
private fun GeminiMatchAssistantCard(
    aiState: AiInsightState,
    onAnalyze: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Asistente Táctico IA", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                }
                Button(
                    onClick = onAnalyze,
                    enabled = aiState !is AiInsightState.Loading,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBlack),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier
                        .height(34.dp)
                        .testTag("gemini_analyze_button")
                ) {
                    Text("Interpretar", style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            when (aiState) {
                is AiInsightState.Idle -> {
                    Text(
                        text = "Solicita una lectura táctica basada en las métricas reales y modelos Poisson/Logísticos de este partido.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText
                    )
                }
                is AiInsightState.Loading -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ElectricCyan, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Analizando modelos y telemetría...", style = MaterialTheme.typography.bodySmall, color = ElectricCyan)
                    }
                }
                is AiInsightState.Streaming -> {
                    Text(text = aiState.text, style = MaterialTheme.typography.bodyMedium, color = CrispWhite)
                }
                is AiInsightState.Success -> {
                    Text(text = aiState.text, style = MaterialTheme.typography.bodyMedium, color = CrispWhite)
                }
                is AiInsightState.Error -> {
                    Text(text = "Error de análisis: ${aiState.message}", style = MaterialTheme.typography.bodySmall, color = CrimsonAlert)
                }
            }
        }
    }
}
