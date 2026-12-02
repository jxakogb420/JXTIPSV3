package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.firebase.TrackedMatch
import com.example.data.remote.DateWindowFilter
import com.example.data.remote.FeedDiagnostics
import com.example.domain.engine.StatisticalPredictionEngine
import com.example.domain.model.*
import com.example.ui.FirestoreStreamState
import com.example.ui.MatchFilters
import com.example.ui.components.*
import com.example.ui.theme.*
import kotlin.math.roundToInt

@Composable
fun DashboardScreen(
    diagnostics: FeedDiagnostics,
    allMatches: List<MatchSnapshot>,
    radarPredictions: List<RadarPrediction>,
    momentumAlerts: List<MomentumAlert>,
    valueBets: List<ValueBetOpportunity>,
    trackedMatchesState: FirestoreStreamState<List<TrackedMatch>>,
    modelPerformance: ModelPerformanceSummary,
    onRefresh: () -> Unit,
    onOpenMatch: (String) -> Unit,
    onNavigateToRoute: (String) -> Unit,
    onLogPrediction: (RadarPrediction) -> Unit,
    onTogglePin: (MatchSnapshot, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    allMarkets: List<MarketAnalysis> = emptyList(),
    onLogMarket: (MarketAnalysis) -> Unit = {},
    probabilitySurges: List<ProbabilitySurgeEvent> = emptyList(),
    onDismissSurgeAlert: (String) -> Unit = {}
) {
    val liveCount = remember(allMatches) {
        allMatches.count { it.status == MatchStatus.LIVE || it.status == MatchStatus.HALFTIME }
    }
    val confirmedVbs = remember(valueBets) { valueBets.count { it.isConfirmedValueBet } }
    val pinnedIds = remember(trackedMatchesState) {
        (trackedMatchesState as? FirestoreStreamState.Success)?.data?.map { it.matchId }?.toSet() ?: emptySet()
    }
    val highHitRadarPicks = remember(radarPredictions) {
        radarPredictions
            .filter { StatisticalPredictionEngine.isAboveMinHitRate(it.probability) }
            .sortedByDescending { it.probability }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(145.dp)
                    .clip(MaterialTheme.shapes.extraLarge)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_radar_hero),
                    contentDescription = "Banner Football Radar AI",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                listOf(ObsidianBlack.copy(alpha = 0.92f), ObsidianBlack.copy(alpha = 0.35f))
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(18.dp)
                ) {
                    Text(
                        text = "CENTRO DE INTELIGENCIA",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonPitchGreen
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Football Radar AI",
                        style = MaterialTheme.typography.headlineMedium,
                        color = CrispWhite
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${CompetitionCatalog.allCompetitions.size} competiciones • Modelos Poisson y Logísticos en vivo",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText
                    )
                }
            }
        }

        item {
            ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
        }

        if (probabilitySurges.isNotEmpty()) {
            item {
                PriorityAlertBannerDeck(
                    alerts = probabilitySurges,
                    onOpenMatch = onOpenMatch,
                    onDismissAlert = onDismissSurgeAlert
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KpiCard(
                    title = "En vivo",
                    value = liveCount.toString(),
                    accent = NeonPitchGreen,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onNavigateToRoute("live") }
                )
                KpiCard(
                    title = "Alertas",
                    value = momentumAlerts.size.toString(),
                    accent = AmberAlert,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onNavigateToRoute("radar") }
                )
                KpiCard(
                    title = "Value Bets",
                    value = confirmedVbs.toString(),
                    accent = ElectricCyan,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onNavigateToRoute("value_bets") }
                )
                KpiCard(
                    title = "Brier",
                    value = modelPerformance.brierScore?.let { "%.3f".format(it) } ?: "N/D",
                    accent = CrispWhite,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onNavigateToRoute("performance") }
                )
            }
        }

        // Módulos rápidos de mercado
        item {
            Text("Análisis Especializados", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickModuleChip("Córners", Icons.Filled.Flag) { onNavigateToRoute("corners") }
                QuickModuleChip("Remates", Icons.Filled.SportsSoccer) { onNavigateToRoute("shots") }
                QuickModuleChip("Goles", Icons.Filled.TrendingUp) { onNavigateToRoute("goals") }
                QuickModuleChip("Tarjetas", Icons.Filled.Style) { onNavigateToRoute("cards") }
                QuickModuleChip("Historial", Icons.Filled.History) { onNavigateToRoute("history") }
                QuickModuleChip("Rendimiento", Icons.Filled.Analytics) { onNavigateToRoute("performance") }
            }
        }

        if (momentumAlerts.isNotEmpty()) {
            item {
                Text("Radar de Cambios de Ritmo", style = MaterialTheme.typography.titleMedium, color = AmberAlert)
            }
            items(momentumAlerts.take(3), key = { it.id }) { alert ->
                MomentumAlertCard(alert = alert, onClick = { onOpenMatch(alert.matchId) })
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Picks en Vivo (> 65% Acierto)", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                TextButton(onClick = { onNavigateToRoute("radar") }) {
                    Text("Ver todo", color = NeonPitchGreen)
                }
            }
        }

        if (highHitRadarPicks.isEmpty()) {
            item {
                EmptyDataNotice(
                    title = if (radarPredictions.isEmpty()) "Sin partidos en directo en este instante" else "Sin picks > 65% de acierto en vivo",
                    subtitle = if (radarPredictions.isEmpty()) "Revisa los Mejores Picks del Día debajo o sincroniza en vivo." else "El motor espera situaciones con probabilidad superior al 65%.",
                    icon = Icons.Filled.Radar
                )
            }
        } else {
            items(highHitRadarPicks.take(3), key = { "${it.matchId}_${it.eventType}" }) { pred ->
                RadarPredictionCard(
                    prediction = pred,
                    onLogPrediction = { onLogPrediction(pred) }
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Mejores Picks del Día (> 65%)", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                TextButton(onClick = { onNavigateToRoute("goals") }) {
                    Text("Explorar mercados", color = NeonPitchGreen)
                }
            }
        }

        if (allMarkets.isEmpty()) {
            item {
                EmptyDataNotice(
                    title = "Sin picks con > 65% de acierto confirmado",
                    subtitle = "El motor analiza forma reciente, localía, córners, remates y tarjetas sin forzar selecciones predeterminadas.",
                    icon = Icons.Filled.Analytics
                )
            }
        } else {
            items(allMarkets.take(6), key = { "dash_mk_${it.matchId}_${it.marketName}_${it.selection}" }) { mk ->
                MarketAnalysisCard(
                    market = mk,
                    onLogMarket = { onLogMarket(mk) },
                    onOpenMatch = { onOpenMatch(mk.matchId) }
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Partidos Destacados", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                TextButton(onClick = { onNavigateToRoute("live") }) {
                    Text("Calendario completo", color = NeonPitchGreen)
                }
            }
        }

        if (allMatches.isEmpty()) {
            item {
                EmptyDataNotice(
                    title = "Sin partidos para mostrar",
                    subtitle = "No hay encuentros devueltos por las fuentes reales para la ventana de fecha actual.",
                    icon = Icons.Filled.SportsSoccer
                )
            }
        } else {
            items(allMatches.take(6), key = { it.id }) { match ->
                val isPinned = match.id in pinnedIds
                MatchSummaryCard(
                    match = match,
                    isPinned = isPinned,
                    onTogglePin = { onTogglePin(match, isPinned) },
                    onClick = { onOpenMatch(match.id) }
                )
            }
        }
    }
}

@Composable
fun LiveMatchesScreen(
    diagnostics: FeedDiagnostics,
    matches: List<MatchSnapshot>,
    filters: MatchFilters,
    trackedMatchesState: FirestoreStreamState<List<TrackedMatch>>,
    onUpdateFilters: ((MatchFilters) -> MatchFilters) -> Unit,
    onRefresh: () -> Unit,
    onOpenMatch: (String) -> Unit,
    onTogglePin: (MatchSnapshot, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val pinnedIds = remember(trackedMatchesState) {
        (trackedMatchesState as? FirestoreStreamState.Success)?.data?.map { it.matchId }?.toSet() ?: emptySet()
    }
    var showCompDialog by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
            }

            item {
                OutlinedTextField(
                    value = filters.teamQuery,
                    onValueChange = { q -> onUpdateFilters { it.copy(teamQuery = q) } },
                    placeholder = { Text("Filtrar por equipo...", color = MutedSlate) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = NeonPitchGreen) },
                    trailingIcon = {
                        if (filters.teamQuery.isNotBlank()) {
                            IconButton(onClick = { onUpdateFilters { it.copy(teamQuery = "") } }) {
                                Icon(Icons.Filled.Close, contentDescription = "Limpiar búsqueda", tint = SlateText)
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonPitchGreen,
                        unfocusedBorderColor = SubtleBorder,
                        focusedContainerColor = TacticalCard,
                        unfocusedContainerColor = TacticalCard
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("team_search_input")
                )
            }

            // Filtro de fecha
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DateWindowFilter.entries.forEach { df ->
                        FilterChip(
                            selected = filters.dateWindow == df,
                            onClick = { onUpdateFilters { it.copy(dateWindow = df) } },
                            label = { Text(df.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DeepEmeraldContainer,
                                selectedLabelColor = NeonPitchGreen
                            )
                        )
                    }
                }
            }

            // Filtro por país
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompetitionCatalog.countries.forEach { country ->
                        FilterChip(
                            selected = filters.selectedCountry == country,
                            onClick = {
                                onUpdateFilters {
                                    it.copy(
                                        selectedCountry = country,
                                        selectedCompetitionId = null
                                    )
                                }
                            },
                            label = { Text(country) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DeepCyanContainer,
                                selectedLabelColor = ElectricCyan
                            )
                        )
                    }
                }
            }

            // Selector de competición y estado
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AssistChip(
                        onClick = { showCompDialog = true },
                        label = {
                            val name = filters.selectedCompetitionId?.let { CompetitionCatalog.byId(it)?.shortName }
                                ?: "Todas (${CompetitionCatalog.allCompetitions.size})"
                            Text("Competición: $name")
                        },
                        leadingIcon = { Icon(Icons.Filled.EmojiEvents, contentDescription = null, tint = NeonPitchGreen, modifier = Modifier.size(16.dp)) }
                    )
                    FilterChip(
                        selected = filters.liveOnly,
                        onClick = { onUpdateFilters { it.copy(liveOnly = !it.liveOnly) } },
                        label = { Text("En directo") }
                    )
                    FilterChip(
                        selected = filters.knockoutOnly,
                        onClick = { onUpdateFilters { it.copy(knockoutOnly = !it.knockoutOnly) } },
                        label = { Text("Eliminatorias") }
                    )
                    FilterChip(
                        selected = filters.postponedOnly,
                        onClick = { onUpdateFilters { it.copy(postponedOnly = !it.postponedOnly) } },
                        label = { Text("Aplazados") }
                    )
                }
            }

            if (matches.isEmpty()) {
                item {
                    EmptyDataNotice(
                        title = "Sin coincidencias en fuentes reales",
                        subtitle = "Ajusta el filtro de país, competición o fecha para consultar otros encuentros.",
                        icon = Icons.Filled.FilterListOff
                    )
                }
            } else {
                items(matches, key = { it.id }) { match ->
                    val isPinned = match.id in pinnedIds
                    MatchSummaryCard(
                        match = match,
                        isPinned = isPinned,
                        onTogglePin = { onTogglePin(match, isPinned) },
                        onClick = { onOpenMatch(match.id) }
                    )
                }
            }
        }
    }

    if (showCompDialog) {
        AlertDialog(
            onDismissRequest = { showCompDialog = false },
            containerColor = TacticalCard,
            title = { Text("Seleccionar Competición (${CompetitionCatalog.allCompetitions.size})", color = CrispWhite) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                    item {
                        ListItem(
                            headlineContent = { Text("Todas las competiciones", color = NeonPitchGreen) },
                            modifier = Modifier.clickable {
                                onUpdateFilters { it.copy(selectedCompetitionId = null, selectedCountry = "Todos") }
                                showCompDialog = false
                            }
                        )
                    }
                    items(CompetitionCatalog.allCompetitions) { comp ->
                        ListItem(
                            headlineContent = { Text(comp.name, color = CrispWhite) },
                            supportingContent = { Text("${comp.country} • ${comp.tier.name}", color = SlateText) },
                            modifier = Modifier.clickable {
                                onUpdateFilters { it.copy(selectedCompetitionId = comp.id, selectedCountry = comp.country) }
                                showCompDialog = false
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCompDialog = false }) {
                    Text("Cerrar", color = NeonPitchGreen)
                }
            }
        )
    }
}

@Composable
fun KpiCard(
    title: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = TacticalCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = title, style = MaterialTheme.typography.labelSmall, color = SlateText, maxLines = 1)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = value, style = MaterialTheme.typography.headlineSmall, color = accent, maxLines = 1)
        }
    }
}

@Composable
private fun QuickModuleChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .clickable(onClick = onClick)
            .minimumInteractiveComponentSize(),
        shape = MaterialTheme.shapes.medium,
        color = ElevatedCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = NeonPitchGreen, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = label, style = MaterialTheme.typography.labelMedium, color = CrispWhite)
        }
    }
}

@Composable
fun MomentumAlertCard(
    alert: MomentumAlert,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = when (alert.severity) {
        AlertSeverity.HIGH -> CrimsonAlert
        AlertSeverity.MODERATE -> AmberAlert
        AlertSeverity.INFO -> ElectricCyan
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
        color = DeepAmberContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, borderColor.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = borderColor, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(alert.title, style = MaterialTheme.typography.labelMedium, color = borderColor)
                }
                Text("${alert.windowMinutes} min", style = MaterialTheme.typography.labelSmall, color = CrispWhite)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${alert.matchTitle} (${alert.competitionName})",
                style = MaterialTheme.typography.titleSmall,
                color = CrispWhite
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = alert.description, style = MaterialTheme.typography.bodySmall, color = SlateText)
            Spacer(modifier = Modifier.height(6.dp))
            alert.statisticalBasis.forEach { basis ->
                Text("• $basis", style = MaterialTheme.typography.labelSmall, color = CrispWhite)
            }
        }
    }
}
