package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.firebase.PredictionLog
import com.example.data.firebase.PredictionStatus
import com.example.domain.model.MatchSnapshot
import com.example.domain.model.ModelPerformanceSummary
import com.example.domain.model.TeamHistoricalProfile
import com.example.ui.FirestoreStreamState
import com.example.ui.components.CalibrationCurveChart
import com.example.ui.components.EmptyDataNotice
import com.example.ui.components.MetricBox
import com.example.ui.theme.*
import kotlin.math.roundToInt

@Composable
fun HistoricalStatsScreen(
    matches: List<MatchSnapshot>,
    selectedMatchId: String?,
    sampleSize: Int,
    historyPair: Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>,
    isLoading: Boolean,
    onLoadHistory: (String, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var showPicker by remember { mutableStateOf(false) }
    val activeMatch = matches.firstOrNull { it.id == selectedMatchId } ?: matches.firstOrNull()

    LaunchedEffect(activeMatch?.id, sampleSize) {
        if (activeMatch != null && activeMatch.id != selectedMatchId) {
            onLoadHistory(activeMatch.id, sampleSize)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = TacticalCard,
                border = BorderStroke(1.dp, SubtleBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Estadísticas Históricas y Tendencias", style = MaterialTheme.typography.titleLarge, color = CrispWhite)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Comparativa real de rendimiento reciente (últimos 5, 10 y 15 partidos) y splits local/visitante.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { showPicker = true },
                            enabled = matches.isNotEmpty()
                        ) {
                            Text(
                                text = activeMatch?.let { "${it.homeShortName} vs ${it.awayShortName}" } ?: "Sin partidos",
                                color = NeonPitchGreen
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(5, 10, 15).forEach { n ->
                                FilterChip(
                                    selected = sampleSize == n,
                                    onClick = {
                                        if (activeMatch != null) onLoadHistory(activeMatch.id, n)
                                    },
                                    label = { Text("${n}P") }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isLoading) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = NeonPitchGreen)
                }
            }
        } else {
            val (homeProf, awayProf) = historyPair
            if (homeProf == null && awayProf == null) {
                item {
                    EmptyDataNotice(
                        title = "Selecciona un partido para consultar historial",
                        subtitle = "Los promedios se calculan en vivo desde el calendario real de partidos finalizados de cada club.",
                        icon = Icons.Filled.History
                    )
                }
            } else {
                item {
                    TeamHistoricalComparisonCard(home = homeProf, away = awayProf)
                }
                if (homeProf != null) {
                    item {
                        TeamRecentMatchesCard(profile = homeProf)
                    }
                }
                if (awayProf != null) {
                    item {
                        TeamRecentMatchesCard(profile = awayProf)
                    }
                }
            }
        }
    }

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            containerColor = TacticalCard,
            title = { Text("Elegir Partido para Historial", color = CrispWhite) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(matches.take(30), key = { it.id }) { m ->
                        ListItem(
                            headlineContent = { Text("${m.homeTeamName} vs ${m.awayTeamName}", color = CrispWhite) },
                            supportingContent = { Text(m.competition.name, color = SlateText) },
                            modifier = Modifier.clickable {
                                onLoadHistory(m.id, sampleSize)
                                showPicker = false
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPicker = false }) { Text("Cerrar", color = NeonPitchGreen) }
            }
        )
    }
}

@Composable
private fun TeamHistoricalComparisonCard(
    home: TeamHistoricalProfile?,
    away: TeamHistoricalProfile?
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("Comparativa Cuantitativa", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
            Spacer(modifier = Modifier.height(10.dp))
            ComparisonRow("Muestra", "${home?.sampleSize ?: 0} PJ", "${away?.sampleSize ?: 0} PJ")
            ComparisonRow(
                "Goles a favor / p",
                home?.avgGoalsFor?.let { "%.2f".format(it) } ?: "N/D",
                away?.avgGoalsFor?.let { "%.2f".format(it) } ?: "N/D"
            )
            ComparisonRow(
                "Goles en contra / p",
                home?.avgGoalsAgainst?.let { "%.2f".format(it) } ?: "N/D",
                away?.avgGoalsAgainst?.let { "%.2f".format(it) } ?: "N/D"
            )
            ComparisonRow(
                "Prom. goles Local",
                home?.homeAvgGoalsFor?.let { "%.2f".format(it) } ?: "N/D",
                away?.homeAvgGoalsFor?.let { "%.2f".format(it) } ?: "N/D"
            )
            ComparisonRow(
                "Prom. goles Visitante",
                home?.awayAvgGoalsFor?.let { "%.2f".format(it) } ?: "N/D",
                away?.awayAvgGoalsFor?.let { "%.2f".format(it) } ?: "N/D"
            )
            ComparisonRow(
                "Córners / p",
                home?.avgCorners?.let { "%.1f".format(it) } ?: "N/D (API Pro)",
                away?.avgCorners?.let { "%.1f".format(it) } ?: "N/D (API Pro)"
            )
            val note = home?.missingNote ?: away?.missingNote
            if (note != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = note, style = MaterialTheme.typography.labelSmall, color = AmberAlert)
            }
        }
    }
}

@Composable
private fun ComparisonRow(label: String, homeVal: String, awayVal: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = homeVal, style = MaterialTheme.typography.labelLarge, color = NeonPitchGreen, modifier = Modifier.weight(1f))
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = SlateText)
        Text(
            text = awayVal,
            style = MaterialTheme.typography.labelLarge,
            color = ElectricCyan,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
    }
}

@Composable
private fun TeamRecentMatchesCard(profile: TeamHistoricalProfile) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = TacticalCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "${profile.teamName} — Últimos ${profile.sampleSize} partidos",
                style = MaterialTheme.typography.titleMedium,
                color = CrispWhite
            )
            Spacer(modifier = Modifier.height(8.dp))
            profile.matches.forEach { m ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${m.dateIso} • ${if (m.isHome) "vs" else "@"} ${m.opponentName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${m.goalsFor} - ${m.goalsAgainst}",
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            m.goalsFor > m.goalsAgainst -> NeonPitchGreen
                            m.goalsFor == m.goalsAgainst -> AmberAlert
                            else -> CrimsonAlert
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun ModelPerformanceScreen(
    performance: ModelPerformanceSummary,
    logsState: FirestoreStreamState<List<PredictionLog>>,
    onSettlePrediction: (PredictionLog, PredictionStatus) -> Unit,
    onDeletePrediction: (String) -> Unit,
    isGuestMode: Boolean = false,
    onConnectGoogle: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isGuestMode) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = DeepEmeraldContainer,
                    border = BorderStroke(1.dp, NeonPitchGreen.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Modo Invitado (Almacenamiento local)",
                                style = MaterialTheme.typography.titleSmall,
                                color = NeonPitchGreen
                            )
                            Text(
                                text = "Tu auditoría se guarda en este dispositivo. Conecta Google cuando quieras sincronizar en la nube.",
                                style = MaterialTheme.typography.bodySmall,
                                color = CrispWhite
                            )
                        }
                        OutlinedButton(
                            onClick = onConnectGoogle,
                            border = BorderStroke(1.dp, NeonPitchGreen)
                        ) {
                            Text("Conectar", color = NeonPitchGreen, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = TacticalCard,
                border = BorderStroke(1.dp, SubtleBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Rendimiento y Calibración del Modelo", style = MaterialTheme.typography.titleLarge, color = CrispWhite)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        MetricBox("Registradas", "${performance.totalLogged}", CrispWhite)
                        MetricBox("Acierto", if (performance.settledCount > 0) "${(performance.hitRate * 100).roundToInt()}%" else "N/D", NeonPitchGreen)
                        MetricBox("Brier Score", performance.brierScore?.let { "%.4f".format(it) } ?: "N/D", ElectricCyan)
                        MetricBox("Log Loss", performance.logLoss?.let { "%.4f".format(it) } ?: "N/D", AmberAlert)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Pendientes: ${performance.pendingCount} • Liquidadas: ${performance.settledCount} (${performance.wonCount}W / ${performance.lostCount}L) • ROI simulado: ${performance.simulatedRoiPct?.let { "${"%.1f".format(it)}%" } ?: "Requiere cuotas"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateText
                    )
                }
            }
        }

        item {
            CalibrationCurveChart(buckets = performance.calibrationBuckets)
        }

        when (logsState) {
            is FirestoreStreamState.Loading -> {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = NeonPitchGreen)
                    }
                }
            }
            is FirestoreStreamState.Error -> {
                item {
                    EmptyDataNotice(
                        title = "Error al cargar auditoría",
                        subtitle = logsState.message,
                        icon = Icons.Filled.Analytics
                    )
                }
            }
            is FirestoreStreamState.Success -> {
                val logs = logsState.data
                if (logs.isEmpty()) {
                    item {
                        EmptyDataNotice(
                            title = "Sin predicciones registradas todavía",
                            subtitle = "Pulsa 'Registrar' en cualquier tarjeta del Radar Predictivo, Mercados o Value Bets para auditar el rendimiento real del modelo.",
                            icon = Icons.Filled.Analytics
                        )
                    }
                } else {
                    item {
                        Text("Auditoría de Predicciones (${logs.size})", style = MaterialTheme.typography.titleMedium, color = CrispWhite)
                    }
                    items(logs, key = { it.id }) { log ->
                        PredictionAuditCard(
                            log = log,
                            onSettle = { status -> onSettlePrediction(log, status) },
                            onDelete = { onDeletePrediction(log.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PredictionAuditCard(
    log: PredictionLog,
    onSettle: (PredictionStatus) -> Unit,
    onDelete: () -> Unit
) {
    val st = log.statusEnum()
    val statusColor = when (st) {
        PredictionStatus.WON -> NeonPitchGreen
        PredictionStatus.LOST -> CrimsonAlert
        PredictionStatus.VOID -> SlateText
        PredictionStatus.PENDING -> AmberAlert
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = TacticalCard),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${log.matchTitle} • Min ${log.minute}'",
                        style = MaterialTheme.typography.labelMedium,
                        color = SlateText
                    )
                    Text(
                        text = "${log.market}: ${log.selection}",
                        style = MaterialTheme.typography.titleSmall,
                        color = CrispWhite
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(st.name, style = MaterialTheme.typography.labelMedium, color = statusColor)
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Delete, contentDescription = "Eliminar registro", tint = MutedSlate, modifier = Modifier.size(16.dp))
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Prob. IA: ${(log.modelProbability * 100).roundToInt()}% ${log.decimalOdds?.let { "• Cuota: $it" } ?: ""} ${log.brierContribution?.let { "• Brier: ${"%.4f".format(it)}" } ?: ""}",
                style = MaterialTheme.typography.labelMedium,
                color = ElectricCyan
            )
            Text(text = log.methodology, style = MaterialTheme.typography.labelSmall, color = MutedSlate)

            if (st == PredictionStatus.PENDING) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onSettle(PredictionStatus.WON) },
                        border = BorderStroke(1.dp, NeonPitchGreen.copy(alpha = 0.6f))
                    ) {
                        Text("Marcar Acierto", color = NeonPitchGreen, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { onSettle(PredictionStatus.LOST) },
                        border = BorderStroke(1.dp, CrimsonAlert.copy(alpha = 0.6f))
                    ) {
                        Text("Marcar Fallo", color = CrimsonAlert, style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(onClick = { onSettle(PredictionStatus.VOID) }) {
                        Text("Anular", color = SlateText, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
