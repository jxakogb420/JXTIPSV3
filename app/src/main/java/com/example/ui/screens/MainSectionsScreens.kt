package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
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
import com.example.data.firebase.TrackedMatch
import com.example.data.remote.DateWindowFilter
import com.example.data.remote.FeedDiagnostics
import com.example.domain.model.*
import com.example.ui.FirestoreStreamState
import com.example.ui.MatchFilters
import com.example.ui.MatchStatusFilter
import com.example.ui.components.*
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 1. EN VIVO: Pantalla inicial simplificada.
 * - Estado de conexión y última actualización
 * - Acceso rápido a las 4 secciones
 * - Resumen de mejores oportunidades del momento
 * - Listado limpio de partidos que se están jugando actualmente
 */
@Composable
fun EnVivoScreen(
    diagnostics: FeedDiagnostics,
    liveMatches: List<MatchSnapshot>,
    upcomingMatches: List<MatchSnapshot>,
    allMatchesCount: Int,
    historiesByMatchId: Map<String, Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>>,
    picksIa: List<MarketAnalysis>,
    radarDeValor: List<ValueBetOpportunity>,
    top10Trends: List<DailyTeamTrend>,
    probabilitySurges: List<ProbabilitySurgeEvent>,
    trackedMatchesState: FirestoreStreamState<List<TrackedMatch>>,
    onRefresh: () -> Unit,
    onNavigateSection: (String) -> Unit,
    onOpenMatch: (String) -> Unit,
    onTogglePin: (MatchSnapshot, Boolean) -> Unit,
    onDismissSurgeAlert: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var teamQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }

    val pinnedIds = remember(trackedMatchesState) {
        (trackedMatchesState as? FirestoreStreamState.Success)?.data?.map { it.matchId }?.toSet() ?: emptySet()
    }
    val surgeMatchIds = remember(probabilitySurges) {
        probabilitySurges.map { it.matchId }.toSet()
    }
    val visibleLiveMatches = remember(liveMatches, teamQuery) {
        val q = teamQuery.trim()
        if (q.isEmpty()) liveMatches
        else liveMatches.filter {
            it.homeTeamName.contains(q, ignoreCase = true) ||
                it.awayTeamName.contains(q, ignoreCase = true) ||
                it.competition.name.contains(q, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_en_vivo"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Estado de conexión y última actualización
        item {
            ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
        }

        // 2. Acceso rápido a las 4 secciones principales
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickSectionPill(
                    label = "En Vivo (${liveMatches.size})",
                    accent = NeonPitchGreen,
                    selected = true,
                    onClick = { onNavigateSection("en_vivo") }
                )
                QuickSectionPill(
                    label = "Partidos ($allMatchesCount)",
                    accent = ElectricCyan,
                    selected = false,
                    onClick = { onNavigateSection("todos_partidos") }
                )
                QuickSectionPill(
                    label = "Picks IA (${picksIa.size})",
                    accent = ElectricCyan,
                    selected = false,
                    onClick = { onNavigateSection("picks_ia") }
                )
                QuickSectionPill(
                    label = "Radar Valor (${radarDeValor.size})",
                    accent = NeonPitchGreen,
                    selected = false,
                    onClick = { onNavigateSection("radar_valor") }
                )
                QuickSectionPill(
                    label = "Top 10 (${top10Trends.size})",
                    accent = AmberAlert,
                    selected = false,
                    onClick = { onNavigateSection("top_10") }
                )
            }
        }

        // Alertas estadísticas activas (si ocurre una oportunidad en vivo)
        if (probabilitySurges.isNotEmpty()) {
            item {
                PriorityAlertBannerDeck(
                    alerts = probabilitySurges.take(2),
                    onOpenMatch = onOpenMatch,
                    onDismissAlert = onDismissSurgeAlert
                )
            }
        }

        // 3. Resumen compacto de las mejores oportunidades del momento
        item {
            OpportunitiesSummaryCard(
                picksIa = picksIa,
                radarDeValor = radarDeValor,
                onOpenMatch = onOpenMatch,
                onNavigateSection = onNavigateSection
            )
        }

        // Cabecera de Partidos en Vivo + filtro de búsqueda opcional
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (liveMatches.isNotEmpty()) NeonPitchGreen else MutedSlate)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Partidos en Vivo (${visibleLiveMatches.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = CrispWhite
                    )
                }
                IconButton(
                    onClick = {
                        showSearch = !showSearch
                        if (!showSearch) teamQuery = ""
                    },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = if (showSearch) Icons.Filled.Close else Icons.Filled.Search,
                        contentDescription = "Buscar partido en vivo",
                        tint = SlateText
                    )
                }
            }
        }

        if (showSearch) {
            item {
                OutlinedTextField(
                    value = teamQuery,
                    onValueChange = { teamQuery = it },
                    placeholder = { Text("Filtrar por equipo o liga...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonPitchGreen,
                        unfocusedBorderColor = SubtleBorder,
                        focusedTextColor = CrispWhite,
                        unfocusedTextColor = CrispWhite
                    )
                )
            }
        }

        if (visibleLiveMatches.isEmpty()) {
            item {
                EmptyDataNotice(
                    title = "Sin partidos en vivo en este momento",
                    subtitle = if (upcomingMatches.isNotEmpty()) {
                        "No hay encuentros en juego ahora mismo. Abajo tienes próximos partidos analizados con historial 5P/10P, forma y contexto situacional."
                    } else {
                        "No hay encuentros disputándose ahora mismo en las competiciones conectadas."
                    },
                    icon = Icons.Filled.SportsSoccer
                )
            }

            if (upcomingMatches.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Próximos partidos analizados (${upcomingMatches.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = CrispWhite,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { onNavigateSection("todos_partidos") },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text("Ver todos ($allMatchesCount)", color = ElectricCyan)
                        }
                    }
                }
                items(upcomingMatches.take(6), key = { "up_${it.id}" }) { match ->
                    val pair = historiesByMatchId[match.id]
                    FixtureMatchRowCard(
                        match = match,
                        homeHistory = pair?.first,
                        awayHistory = pair?.second,
                        hasLiveAlert = false,
                        isPinned = match.id in pinnedIds,
                        onTogglePin = { onTogglePin(match, match.id in pinnedIds) },
                        onClick = { onOpenMatch(match.id) }
                    )
                }
            }
        } else {
            items(visibleLiveMatches, key = { it.id }) { match ->
                val pair = historiesByMatchId[match.id]
                FixtureMatchRowCard(
                    match = match,
                    homeHistory = pair?.first,
                    awayHistory = pair?.second,
                    hasLiveAlert = match.id in surgeMatchIds,
                    isPinned = match.id in pinnedIds,
                    onTogglePin = { onTogglePin(match, match.id in pinnedIds) },
                    onClick = { onOpenMatch(match.id) }
                )
            }
        }
    }
}

/**
 * 1B. TODOS LOS PARTIDOS Y PRÓXIMOS: Cartelera completa con filtros de fecha, estado, país y búsqueda.
 */
@Composable
fun TodosPartidosScreen(
    diagnostics: FeedDiagnostics,
    matches: List<MatchSnapshot>,
    availableCountries: List<String>,
    filters: MatchFilters,
    historiesByMatchId: Map<String, Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>>,
    trackedMatchesState: FirestoreStreamState<List<TrackedMatch>>,
    onRefresh: () -> Unit,
    onUpdateFilters: ((MatchFilters) -> MatchFilters) -> Unit,
    onOpenMatch: (String) -> Unit,
    onTogglePin: (MatchSnapshot, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val pinnedIds = remember(trackedMatchesState) {
        (trackedMatchesState as? FirestoreStreamState.Success)?.data?.map { it.matchId }?.toSet() ?: emptySet()
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_todos_partidos"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
        }

        item {
            Column {
                Text(
                    text = "Todos los Partidos y Próximos (${matches.size})",
                    style = MaterialTheme.typography.titleLarge,
                    color = CrispWhite
                )
                Text(
                    text = "Cartelera completa analizada con historial 5P/10P, récord previo y contexto situacional.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateText
                )
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    DateWindowFilter.TODAY to "Hoy",
                    DateWindowFilter.TOMORROW to "Mañana",
                    DateWindowFilter.WEEK to "Semana"
                ).forEach { (dw, label) ->
                    FilterChip(
                        selected = filters.dateWindow == dw,
                        onClick = { onUpdateFilters { it.copy(dateWindow = dw) } },
                        label = { Text(label) }
                    )
                }
                MatchStatusFilter.entries.forEach { sf ->
                    FilterChip(
                        selected = filters.statusFilter == sf,
                        onClick = { onUpdateFilters { it.copy(statusFilter = sf) } },
                        label = { Text(sf.label) }
                    )
                }
            }
        }

        if (availableCountries.size > 1) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableCountries.forEach { country ->
                        FilterChip(
                            selected = filters.selectedCountry == country,
                            onClick = { onUpdateFilters { it.copy(selectedCountry = country) } },
                            label = { Text(country) }
                        )
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = filters.teamQuery,
                onValueChange = { q -> onUpdateFilters { it.copy(teamQuery = q) } },
                placeholder = { Text("Buscar equipo o competición...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NeonPitchGreen,
                    unfocusedBorderColor = SubtleBorder,
                    focusedTextColor = CrispWhite,
                    unfocusedTextColor = CrispWhite
                )
            )
        }

        if (matches.isEmpty()) {
            item {
                EmptyDataNotice(
                    title = "Sin partidos en este filtro",
                    subtitle = "Prueba cambiar la ventana de fechas (Hoy / Mañana / Semana), el estado o la competición seleccionada.",
                    icon = Icons.Filled.CalendarMonth
                )
            }
        } else {
            items(matches, key = { it.id }) { match ->
                val pair = historiesByMatchId[match.id]
                FixtureMatchRowCard(
                    match = match,
                    homeHistory = pair?.first,
                    awayHistory = pair?.second,
                    hasLiveAlert = false,
                    isPinned = match.id in pinnedIds,
                    onTogglePin = { onTogglePin(match, match.id in pinnedIds) },
                    onClick = { onOpenMatch(match.id) }
                )
            }
        }
    }
}

@Composable
private fun QuickSectionPill(
    label: String,
    accent: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) accent.copy(alpha = 0.16f) else TacticalCard,
        border = BorderStroke(1.dp, if (selected) accent else SubtleBorder),
        modifier = Modifier.heightIn(min = 38.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) accent else CrispWhite
            )
        }
    }
}

@Composable
private fun OpportunitiesSummaryCard(
    picksIa: List<MarketAnalysis>,
    radarDeValor: List<ValueBetOpportunity>,
    onOpenMatch: (String) -> Unit,
    onNavigateSection: (String) -> Unit
) {
    val bestValue = radarDeValor.firstOrNull()
    val bestPick = picksIa.firstOrNull()

    Surface(
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Mejores Oportunidades",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = CrispWhite
                )
                TextButton(
                    onClick = { onNavigateSection(if (bestValue != null) "radar_valor" else "picks_ia") },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("Ver radar", color = NeonPitchGreen, style = MaterialTheme.typography.labelMedium)
                }
            }

            if (bestValue == null && bestPick == null) {
                Text(
                    text = "NO SE DETECTARON PICKS CON VALOR en este corte. Se requiere respaldo estadístico individual.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateText
                )
            } else {
                if (bestValue != null) {
                    CompactOpportunityRow(
                        tag = "VALOR +${"%.1f".format(bestValue.probabilityDifference * 100)} pp",
                        accent = NeonPitchGreen,
                        title = "${bestValue.matchTitle} • ${bestValue.marketName}: ${bestValue.selection}",
                        trailing = "Cuota ${"%.2f".format(bestValue.realDecimalOdds)}",
                        onClick = { onOpenMatch(bestValue.matchId) }
                    )
                }
                if (bestPick != null && bestPick.matchId != bestValue?.matchId) {
                    Spacer(modifier = Modifier.height(6.dp))
                    CompactOpportunityRow(
                        tag = "PICK ${(bestPick.modelProbability * 100).roundToInt()}%",
                        accent = ElectricCyan,
                        title = "${bestPick.matchTitle} • ${bestPick.marketName}: ${bestPick.selection}",
                        trailing = bestPick.realDecimalOdds?.let { "Cuota ${"%.2f".format(it)}" } ?: bestPick.confidence.label,
                        onClick = { onOpenMatch(bestPick.matchId) }
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactOpportunityRow(
    tag: String,
    accent: Color,
    title: String,
    trailing: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = PitchSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                color = accent.copy(alpha = 0.14f),
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = tag,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = CrispWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = SlateText
            )
        }
    }
}

@Composable
private fun FixtureMatchRowCard(
    match: MatchSnapshot,
    homeHistory: TeamHistoricalProfile?,
    awayHistory: TeamHistoricalProfile?,
    hasLiveAlert: Boolean,
    isPinned: Boolean,
    onTogglePin: () -> Unit,
    onClick: () -> Unit
) {
    val isLive = match.status == MatchStatus.LIVE || match.status == MatchStatus.HALFTIME
    val statusAccent = when (match.status) {
        MatchStatus.LIVE -> NeonPitchGreen
        MatchStatus.HALFTIME -> ElectricCyan
        MatchStatus.POSTPONED -> AmberAlert
        MatchStatus.SCHEDULED -> ElectricCyan
        MatchStatus.FINISHED -> SlateText
    }
    val hasStats = match.statsHome.shotsTotal != null ||
        match.statsHome.cornersTotal != null ||
        match.statsHome.possessionPct != null

    val kickoffLabel = remember(match.startTimeEpochMs, match.clockDisplay) {
        if (match.startTimeEpochMs > 0L) {
            SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(match.startTimeEpochMs))
        } else {
            match.clockDisplay
        }
    }
    val homeHistTag = homeHistory?.let {
        val gf = it.last5AvgGoalsFor ?: it.avgGoalsFor
        "Hist ${it.sampleSize}P: ${"%.1f".format(gf)} GF"
    } ?: match.homeFormSummary?.let { "Récord $it" }

    val awayHistTag = awayHistory?.let {
        val gf = it.last5AvgGoalsFor ?: it.avgGoalsFor
        "Hist ${it.sampleSize}P: ${"%.1f".format(gf)} GF"
    } ?: match.awayFormSummary?.let { "Récord $it" }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("match_card_${match.id}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = TacticalCard),
        border = BorderStroke(
            width = if (hasLiveAlert) 1.2.dp else 1.dp,
            color = when {
                hasLiveAlert -> AmberAlert.copy(alpha = 0.7f)
                isLive -> NeonPitchGreen.copy(alpha = 0.4f)
                else -> SubtleBorder
            }
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${match.competition.country} • ${match.competition.shortName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (hasLiveAlert) {
                        TagPill("ALERTA", AmberAlert)
                    }
                    Surface(
                        color = statusAccent.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "${match.status.label} ${match.clockDisplay}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = statusAccent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    IconButton(
                        onClick = onTogglePin,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = if (isPinned) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                            contentDescription = "Fijar partido",
                            tint = if (isPinned) NeonPitchGreen else SlateText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TeamCrest(name = match.homeTeamName, logoUrl = match.homeLogoUrl, sizeDp = 26)
                    Text(
                        text = match.homeTeamName,
                        style = MaterialTheme.typography.titleSmall,
                        color = CrispWhite,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 10.dp)
                ) {
                    Text(
                        text = if (match.homeScore != null && match.awayScore != null) {
                            "${match.homeScore} : ${match.awayScore}"
                        } else {
                            "vs"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (isLive) NeonPitchGreen else CrispWhite
                    )
                    Text(
                        text = match.roundOrMatchday,
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSlate,
                        maxLines = 1
                    )
                }

                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        text = match.awayTeamName,
                        style = MaterialTheme.typography.titleSmall,
                        color = CrispWhite,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    TeamCrest(name = match.awayTeamName, logoUrl = match.awayLogoUrl, sizeDp = 26)
                }
            }

            if (hasStats) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = SubtleBorder, thickness = 0.5.dp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    CompactActivityStat("REM", "${match.statsHome.shotsTotal ?: "-"}-${match.statsAway.shotsTotal ?: "-"}")
                    CompactActivityStat("A PTA", "${match.statsHome.shotsOnTarget ?: "-"}-${match.statsAway.shotsOnTarget ?: "-"}")
                    CompactActivityStat("COR", "${match.statsHome.cornersTotal ?: "-"}-${match.statsAway.cornersTotal ?: "-"}")
                    CompactActivityStat("TAR", "${match.statsHome.yellowCards ?: 0}-${match.statsAway.yellowCards ?: 0}")
                    CompactActivityStat("POS", "${match.statsHome.possessionPct ?: "-"}%")
                }
            } else {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = SubtleBorder, thickness = 0.5.dp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = kickoffLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan
                    )
                    Text(
                        text = if (homeHistTag != null || awayHistTag != null) {
                            "${match.homeShortName} ${homeHistTag ?: "N/D"} • ${match.awayShortName} ${awayHistTag ?: "N/D"}"
                        } else {
                            "Análisis previo al abrir ficha"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactActivityStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MutedSlate)
        Text(text = value, style = MaterialTheme.typography.labelMedium, color = CrispWhite)
    }
}

/**
 * 2. PICKS IA: Únicamente las mejores selecciones respaldadas por el modelo.
 * Si no hay oportunidades con valor/respaldo suficiente, muestra exactamente:
 * "NO SE DETECTARON PICKS CON VALOR".
 */
@Composable
fun PicksIaScreen(
    diagnostics: FeedDiagnostics,
    picksIa: List<MarketAnalysis>,
    onRefresh: () -> Unit,
    onOpenMatch: (String) -> Unit,
    onLogMarket: (MarketAnalysis) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_picks_ia"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
        }

        item {
            Column {
                Text(
                    text = "Picks IA (${picksIa.size})",
                    style = MaterialTheme.typography.titleLarge,
                    color = CrispWhite
                )
                Text(
                    text = "Selecciones filtradas por análisis individual por partido, sin líneas genéricas ni picks forzados.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateText
                )
            }
        }

        if (picksIa.isEmpty()) {
            item {
                EmptyDataNotice(
                    title = "NO SE DETECTARON PICKS CON VALOR",
                    subtitle = "El modelo no obliga selecciones. Solo aparecen picks con respaldo estadístico individual (> 65%) y sin valor esperado negativo.",
                    icon = Icons.Filled.AutoAwesome
                )
            }
        } else {
            items(picksIa, key = { "pick_${it.matchId}_${it.marketName}_${it.selection}" }) { pick ->
                PickIaCard(
                    pick = pick,
                    onOpenMatch = { onOpenMatch(pick.matchId) },
                    onLogPick = { onLogMarket(pick) }
                )
            }
        }
    }
}

@Composable
private fun PickIaCard(
    pick: MarketAnalysis,
    onOpenMatch: () -> Unit,
    onLogPick: () -> Unit
) {
    val modelPct = (pick.modelProbability * 100).roundToInt()
    val impliedPct = pick.impliedProbability?.let { (it * 100).roundToInt() }
    val edgePp = pick.edgePointsPct
    val evPct = pick.expectedValue?.let { it * 100.0 }
    val accent = when {
        (evPct ?: 0.0) >= 3.0 -> NeonPitchGreen
        modelPct >= 75 -> ElectricCyan
        else -> CrispWhite
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenMatch)
            .testTag("pick_ia_card_${pick.matchId}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = TacticalCard),
        border = BorderStroke(1.dp, if ((evPct ?: 0.0) >= 3.0) NeonPitchGreen.copy(alpha = 0.5f) else SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "${pick.matchTitle} • ${pick.competitionName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateText
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${pick.marketName} — ${pick.selection}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = CrispWhite
                    )
                }
                TagPill(text = "Confianza ${pick.confidence.label}", color = accent)
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricBox(
                    label = "Cuota real",
                    value = pick.realDecimalOdds?.let { "%.2f".format(it) } ?: "N/D",
                    valueColor = if (pick.realDecimalOdds != null) CrispWhite else MutedSlate
                )
                MetricBox(
                    label = "Prob. IA",
                    value = "$modelPct%",
                    valueColor = ElectricCyan
                )
                MetricBox(
                    label = "Implícita",
                    value = impliedPct?.let { "$it%" } ?: "N/D",
                    valueColor = SlateText
                )
                MetricBox(
                    label = "Edge / EV",
                    value = when {
                        edgePp != null && evPct != null -> "${if (edgePp >= 0) "+" else ""}${"%.1f".format(edgePp)}pp / ${if (evPct >= 0) "+" else ""}${"%.1f".format(evPct)}%"
                        else -> "Sin cuota"
                    },
                    valueColor = if ((evPct ?: 0.0) > 0.0) NeonPitchGreen else SlateText
                )
            }

            pick.statisticalDrivers.firstOrNull()?.let { justification ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = justification,
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateText
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onOpenMatch) {
                    Text("Ver partido", color = ElectricCyan)
                }
                TextButton(onClick = onLogPick) {
                    Text("Auditar", color = NeonPitchGreen)
                }
            }
        }
    }
}

/**
 * 3. RADAR DE VALOR: Oportunidades con datos reales + cuotas reales ordenadas de mayor a menor edge.
 */
@Composable
fun RadarValorScreen(
    diagnostics: FeedDiagnostics,
    opportunities: List<ValueBetOpportunity>,
    onRefresh: () -> Unit,
    onOpenMatch: (String) -> Unit,
    onLogValueBet: (ValueBetOpportunity) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedCategory by remember { mutableStateOf(ValueRadarCategory.ALL) }

    val filtered = remember(opportunities, selectedCategory) {
        if (selectedCategory == ValueRadarCategory.ALL) opportunities
        else opportunities.filter { it.radarCategory == selectedCategory }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_radar_valor"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
        }

        item {
            Column {
                Text(
                    text = "Radar de Valor (${filtered.size})",
                    style = MaterialTheme.typography.titleLarge,
                    color = CrispWhite
                )
                Text(
                    text = "Ordenado de mayor a menor ventaja matemática (edge) sobre cuotas reales disponibles.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateText
                )
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ValueRadarCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.label) }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                val msg = when {
                    !diagnostics.oddsApiConfigured -> "No hay cuotas reales disponibles de casas para evaluar ventaja matemática."
                    selectedCategory in listOf(ValueRadarCategory.SHOTS, ValueRadarCategory.CARDS) ->
                        "El proveedor actual no entrega cuotas decimales de casas para ${selectedCategory.label}."
                    else -> "No se detectaron oportunidades con ventaja matemática positiva y respaldo real en ${selectedCategory.label}."
                }
                EmptyDataNotice(
                    title = if (selectedCategory == ValueRadarCategory.ALL) "NO SE DETECTARON PICKS CON VALOR" else "DATOS INSUFICIENTES",
                    subtitle = msg,
                    icon = Icons.AutoMirrored.Filled.TrendingUp
                )
            }
        } else {
            items(filtered, key = { "rv_${it.matchId}_${it.marketName}_${it.selection}" }) { opp ->
                RadarValorOpportunityCard(
                    opportunity = opp,
                    onOpenMatch = { onOpenMatch(opp.matchId) },
                    onLogValueBet = { onLogValueBet(opp) }
                )
            }
        }
    }
}

@Composable
private fun RadarValorOpportunityCard(
    opportunity: ValueBetOpportunity,
    onOpenMatch: () -> Unit,
    onLogValueBet: () -> Unit
) {
    val edgePp = opportunity.probabilityDifference * 100.0
    val evPct = opportunity.expectedValue * 100.0

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenMatch)
            .testTag("radar_valor_card_${opportunity.matchId}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = TacticalCard),
        border = BorderStroke(1.dp, NeonPitchGreen.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "${opportunity.matchTitle} • ${opportunity.competitionName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateText
                    )
                    Text(
                        text = "${opportunity.marketName}: ${opportunity.selection}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = CrispWhite
                    )
                }
                TagPill(text = "Edge +${"%.1f".format(edgePp)} pp", color = NeonPitchGreen)
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricBox("Cuota", "%.2f".format(opportunity.realDecimalOdds), CrispWhite)
                MetricBox("Prob. IA", "${(opportunity.modelProbability * 100).roundToInt()}%", ElectricCyan)
                MetricBox("Implícita", "${(opportunity.impliedProbability * 100).roundToInt()}%", SlateText)
                MetricBox("EV", "+${"%.1f".format(evPct)}%", NeonPitchGreen)
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Casa: ${opportunity.bookmaker} • Confianza ${opportunity.confidence.label}",
                style = MaterialTheme.typography.labelSmall,
                color = MutedSlate
            )
            opportunity.supportingStats.firstOrNull()?.let { st ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = st, style = MaterialTheme.typography.bodySmall, color = SlateText)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onOpenMatch) { Text("Ver partido", color = ElectricCyan) }
                TextButton(onClick = onLogValueBet) { Text("Auditar", color = NeonPitchGreen) }
            }
        }
    }
}

/**
 * 4. TOP 10: Ranking diario de las mejores tendencias estadísticas (máx. 1 entrada por equipo).
 */
@Composable
fun Top10Screen(
    diagnostics: FeedDiagnostics,
    trends: List<DailyTeamTrend>,
    onRefresh: () -> Unit,
    onOpenMatch: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_top_10"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ConnectionTelemetryBanner(diagnostics = diagnostics, onRefresh = onRefresh)
        }

        item {
            Column {
                Text(
                    text = "Top 10 Tendencias del Día",
                    style = MaterialTheme.typography.titleLarge,
                    color = CrispWhite
                )
                Text(
                    text = "Cada equipo aparece una sola vez asociado a su tendencia estadística más sólida.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateText
                )
            }
        }

        if (trends.isEmpty()) {
            item {
                EmptyDataNotice(
                    title = "DATOS INSUFICIENTES",
                    subtitle = "No hay equipos activos con muestra mínima verificada (≥ 3 partidos) para construir el ranking en este instante.",
                    icon = Icons.Filled.Leaderboard
                )
            }
        } else {
            itemsIndexed(trends, key = { _, item -> item.teamId }) { index, trend ->
                Top10TrendCard(
                    rank = index + 1,
                    trend = trend,
                    onClick = { onOpenMatch(trend.matchId) }
                )
            }
        }
    }
}

@Composable
private fun Top10TrendCard(
    rank: Int,
    trend: DailyTeamTrend,
    onClick: () -> Unit
) {
    val accent = when (trend.category) {
        TeamTrendCategory.CORNERS, TeamTrendCategory.FIRST_HALF -> ElectricCyan
        TeamTrendCategory.GOALS, TeamTrendCategory.RECENT_FORM -> NeonPitchGreen
        TeamTrendCategory.CARDS -> AmberAlert
        TeamTrendCategory.HOME_AWAY_SPLIT -> CrispWhite
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("top10_card_${trend.teamId}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = TacticalCard),
        border = BorderStroke(1.dp, if (rank <= 3) accent.copy(alpha = 0.45f) else SubtleBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "#$rank",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = trend.teamName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = CrispWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    TagPill(text = trend.category.label, color = accent)
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = trend.headline,
                    style = MaterialTheme.typography.bodySmall,
                    color = CrispWhite
                )
                Text(
                    text = "${trend.contextDetail} • ${trend.matchTitle} (${trend.competitionName})",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = trend.metricValue,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
                Text(
                    text = "${trend.sampleSize} PJ",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSlate
                )
            }
        }
    }
}
