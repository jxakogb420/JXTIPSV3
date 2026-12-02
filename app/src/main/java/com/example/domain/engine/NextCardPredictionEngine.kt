package com.example.domain.engine

import com.example.data.firebase.PredictionLog
import com.example.data.firebase.PredictionStatus
import com.example.domain.model.*
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Motor predictivo independiente de disciplina y PRÓXIMA TARJETA.
 *
 * Combina:
 * - Supervivencia de riesgos en competencia (Competing-Risks Hazard Model) por equipo (Local vs Visitante)
 * - Regresión logística de riesgo disciplinario calibrada por frecuencia de faltas, aceleración temporal
 *   (ventanas reales de 5, 10 y 15 min), árbitro, jugadores amonestados, estado del marcador y minuto.
 *
 * Control estricto de calidad:
 * - Nunca fabrica faltas, tarjetas, árbitros ni estadísticas de jugadores.
 * - Cuando faltan tanto datos de faltas como de tarjetas/eventos, reporta `hasSufficientData = false`
 *   ("DATOS INSUFICIENTES") sin emitir porcentajes inventados.
 */
object NextCardPredictionEngine {

    private const val BASE_TEAM_CARD_RATE_PER_MIN = 0.022 // ~3.96 tarjetas / 90 min combinadas

    fun analyzeNextCard(
        match: MatchSnapshot,
        window: PredictionWindow,
        recentSnapshots: List<MatchTimePoint>,
        homeHistory: TeamHistoricalProfile? = null,
        awayHistory: TeamHistoricalProfile? = null,
        contextReport: MatchContextReport? = null
    ): NextCardForecast {
        val ctxAdj = contextReport ?: SituationalContextEngine.evaluateMatchContext(match, homeHistory, awayHistory)
        val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
        val dedupEvents = deduplicateMatchEvents(match.events)
        val bookedPlayers = extractBookedPlayersFromEvents(match, dedupEvents)
        val topFoulPlayers = match.playerDiscipline
            .filter { (it.foulsCommitted ?: 0) > 0 }
            .sortedByDescending { it.foulsCommitted ?: 0 }

        val homeFouls = match.statsHome.fouls
        val awayFouls = match.statsAway.fouls
        val hasFouls = homeFouls != null && awayFouls != null

        val hasCardStats = match.statsHome.yellowCards != null && match.statsAway.yellowCards != null
        val cardEvents = dedupEvents.filter {
            it.type == MatchEventType.YELLOW_CARD || it.type == MatchEventType.RED_CARD
        }
        val hasCardEvents = cardEvents.isNotEmpty()

        val homeYellows = match.statsHome.yellowCards
            ?: if (hasCardEvents) cardEvents.count { it.side == TeamSide.HOME && it.type == MatchEventType.YELLOW_CARD } else null
        val awayYellows = match.statsAway.yellowCards
            ?: if (hasCardEvents) cardEvents.count { it.side == TeamSide.AWAY && it.type == MatchEventType.YELLOW_CARD } else null
        val homeReds = match.statsHome.redCards
            ?: if (hasCardEvents) cardEvents.count { it.side == TeamSide.HOME && it.type == MatchEventType.RED_CARD } else null
        val awayReds = match.statsAway.redCards
            ?: if (hasCardEvents) cardEvents.count { it.side == TeamSide.AWAY && it.type == MatchEventType.RED_CARD } else null

        val hasAnyRealDisciplineTelemetry = hasFouls || hasCardStats || hasCardEvents

        val foulDelta5 = computeFoulDelta(recentSnapshots, 5)
        val foulDelta10 = computeFoulDelta(recentSnapshots, 10)
        val foulDelta15 = computeFoulDelta(recentSnapshots, 15)

        val missingNotes = buildMissingTelemetryNotes(
            match = match,
            hasFouls = hasFouls,
            hasCards = hasCardStats || hasCardEvents,
            hasWindowDeltas = foulDelta10 != null,
            hasTopFoulPlayers = topFoulPlayers.isNotEmpty()
        )

        val refereeLabel = match.referee?.let { ref ->
            val avgPart = ref.avgCardsPerMatch?.let { " (${formatOneDecimal(it)} tarj/p)" } ?: ""
            "${ref.name}$avgPart"
        } ?: "No provisto por ${match.dataSource.label}"

        val cardsSummaryValue = if (homeYellows != null && awayYellows != null) {
            val hR = homeReds ?: 0
            val aR = awayReds ?: 0
            val redTxt = if (hR + aR > 0) " • Rojas: $hR-$aR" else ""
            "Amarillas: $homeYellows-$awayYellows$redTxt"
        } else {
            "No provistas por ${match.dataSource.label}"
        }

        if (!hasAnyRealDisciplineTelemetry) {
            val indicators = listOf(
                CardIndicatorItem("Faltas últimos 10 min", "DATOS INSUFICIENTES", isAvailable = false),
                CardIndicatorItem("Intensidad disciplinaria", "DATOS INSUFICIENTES", isAvailable = false),
                CardIndicatorItem("Árbitro", refereeLabel, isAvailable = match.referee != null),
                CardIndicatorItem("Tarjetas acumuladas", cardsSummaryValue, isAvailable = false),
                CardIndicatorItem("Tendencia reciente", "Sin datos de faltas ni eventos", isAvailable = false)
            )
            return NextCardForecast(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = match.competition.name,
                minute = match.minute,
                window = window,
                hasSufficientData = false,
                anyCardProbability = null,
                homeCardProbability = null,
                awayCardProbability = null,
                noCardProbability = null,
                highestRiskSide = TeamSide.NEUTRAL,
                confidence = ConfidenceLevel.BAJA,
                disciplinaryIntensityLabel = "DATOS INSUFICIENTES",
                recentTrendLabel = "El proveedor (${match.dataSource.label}) no entrega faltas ni eventos de tarjetas",
                refereeLabel = refereeLabel,
                totalFoulsHome = null,
                totalFoulsAway = null,
                foulsLast5Home = null,
                foulsLast5Away = null,
                foulsLast10Home = null,
                foulsLast10Away = null,
                foulsLast15Home = null,
                foulsLast15Away = null,
                yellowCardsHome = null,
                yellowCardsAway = null,
                redCardsHome = null,
                redCardsAway = null,
                bookedPlayers = bookedPlayers,
                topFoulPlayers = topFoulPlayers,
                indicators = indicators,
                automaticExplanation = "DATOS INSUFICIENTES: El proveedor deportivo (${match.dataSource.label}) no ha suministrado estadísticas en vivo de faltas ni eventos de tarjetas para este partido.",
                missingTelemetryNotes = missingNotes,
                windowBreakdown = emptyList(),
                methodology = "Modelo en espera de telemetría disciplinaria real",
                dataSource = match.dataSource,
                lastUpdatedMs = match.lastUpdatedMs
            )
        }

        val elapsed = match.minute.coerceIn(1, 120).toDouble()
        val homeGoals = match.homeScore ?: 0
        val awayGoals = match.awayScore ?: 0
        val goalDiff = abs(homeGoals - awayGoals)

        // Tasas reales observadas por equipo (solo cuando existen datos)
        val homeFoulRate = homeFouls?.let { it / max(elapsed, 4.0) }
        val awayFoulRate = awayFouls?.let { it / max(elapsed, 4.0) }

        val homeAccel = computeFoulAcceleration(
            totalTeamFouls = homeFouls,
            elapsedMin = elapsed,
            recentFouls = foulDelta10?.homeFouls,
            recentSpanMin = foulDelta10?.spanMinutes
        )
        val awayAccel = computeFoulAcceleration(
            totalTeamFouls = awayFouls,
            elapsedMin = elapsed,
            recentFouls = foulDelta10?.awayFouls,
            recentSpanMin = foulDelta10?.spanMinutes
        )

        val homeBookedActive = bookedPlayers.count { it.teamSide == TeamSide.HOME && it.yellowCards == 1 && it.redCards == 0 }
        val awayBookedActive = bookedPlayers.count { it.teamSide == TeamSide.AWAY && it.yellowCards == 1 && it.redCards == 0 }

        val recentCardsLast10Home = countCardsInLastMinutes(cardEvents, TeamSide.HOME, match.minute, 10)
        val recentCardsLast10Away = countCardsInLastMinutes(cardEvents, TeamSide.AWAY, match.minute, 10)

        // Factor del árbitro (solo si el proveedor entrega promedio real)
        val zRef = match.referee?.avgCardsPerMatch?.let { avg ->
            ((avg - 4.0) * 0.18).coerceIn(-0.35, 0.45)
        } ?: 0.0

        // Prior histórico de disciplina (solo como regularizador bayesiano decreciente con el minuto)
        val liveWeight = elapsed / (elapsed + 25.0)
        val priorHomeZ = homeHistory?.avgCards?.let { ((it - 2.0) * 0.16).coerceIn(-0.3, 0.35) * (1.0 - liveWeight) } ?: 0.0
        val priorAwayZ = awayHistory?.avgCards?.let { ((it - 2.0) * 0.16).coerceIn(-0.3, 0.35) * (1.0 - liveWeight) } ?: 0.0

        // Estado del marcador y curva de supervivencia temporal del partido
        val scoreTensionZ = when {
            goalDiff == 0 -> 0.24
            goalDiff == 1 -> 0.18
            else -> -0.18
        }
        val minuteHazardZ = when {
            elapsed in 40.0..46.0 -> 0.22
            elapsed >= 76.0 && goalDiff <= 1 -> 0.40
            elapsed >= 65.0 && goalDiff <= 1 -> 0.22
            elapsed < 15.0 -> -0.25
            else -> 0.05
        }
        // Equipo que defiende ventaja mínima sufre mayor presión de faltas tácticas al final
        val homeTrailingPressure = if (awayGoals > homeGoals && goalDiff == 1 && elapsed >= 60.0) 0.12 else 0.0
        val awayTrailingPressure = if (homeGoals > awayGoals && goalDiff == 1 && elapsed >= 60.0) 0.12 else 0.0

        val hFoulZ = homeFoulRate?.let { ((it - 0.125) / 0.075).coerceIn(-0.55, 0.85) } ?: 0.0
        val aFoulZ = awayFoulRate?.let { ((it - 0.125) / 0.075).coerceIn(-0.55, 0.85) } ?: 0.0

        val hCardMomentumZ = ((homeYellows ?: 0) * 0.06 + (recentCardsLast10Home * 0.15)).coerceAtMost(0.45)
        val aCardMomentumZ = ((awayYellows ?: 0) * 0.06 + (recentCardsLast10Away * 0.15)).coerceAtMost(0.45)

        val ctxCardLog = ln(ctxAdj.marketAdjustments.cardsMultiplier.coerceIn(0.78, 1.35)) * 0.55

        val etaHome = (0.36 * hFoulZ) +
            homeAccel.logBoost +
            zRef +
            (homeBookedActive * 0.07).coerceAtMost(0.28) +
            scoreTensionZ +
            minuteHazardZ +
            homeTrailingPressure +
            hCardMomentumZ +
            priorHomeZ +
            ctxCardLog

        val etaAway = (0.36 * aFoulZ) +
            awayAccel.logBoost +
            zRef +
            (awayBookedActive * 0.07).coerceAtMost(0.28) +
            scoreTensionZ +
            minuteHazardZ +
            awayTrailingPressure +
            aCardMomentumZ +
            priorAwayZ +
            ctxCardLog

        val lambdaHome = BASE_TEAM_CARD_RATE_PER_MIN * exp(etaHome.coerceIn(-1.15, 1.35))
        val lambdaAway = BASE_TEAM_CARD_RATE_PER_MIN * exp(etaAway.coerceIn(-1.15, 1.35))
        val lambdaTotal = (lambdaHome + lambdaAway).coerceAtLeast(0.008)

        val homeShare = (lambdaHome / lambdaTotal).coerceIn(0.15, 0.85)
        val highestRiskSide = when {
            homeShare >= 0.54 -> TeamSide.HOME
            homeShare <= 0.46 -> TeamSide.AWAY
            else -> TeamSide.NEUTRAL
        }

        val breakdown = PredictionWindow.entries.map { w ->
            val rawAny = 1.0 - exp(-lambdaTotal * w.minutes.toDouble())
            // Contracción leve hacia prior si el muestreo es parcial (<15 min o sin faltas)
            val calibrationFactor = when {
                hasFouls && elapsed >= 15.0 -> 1.0
                hasFouls -> 0.92
                else -> 0.85
            }
            val anyP = (rawAny * calibrationFactor).coerceIn(0.03, 0.92)
            val noP = (1.0 - anyP).coerceIn(0.08, 0.97)
            val hP = (anyP * homeShare).coerceIn(0.01, anyP)
            val aP = (anyP - hP).coerceIn(0.01, anyP)
            CardWindowProbabilities(
                window = w,
                anyCardProbability = anyP,
                homeCardProbability = hP,
                awayCardProbability = aP,
                noCardProbability = noP
            )
        }

        val selectedWin = breakdown.first { it.window == window }
        val totalCardsNow = (homeYellows ?: 0) + (awayYellows ?: 0) + (homeReds ?: 0) + (awayReds ?: 0)
        val totalFoulsRate90 = if (hasFouls) ((homeFouls!! + awayFouls!!) / elapsed) * 90.0 else null

        val intensityLabel = when {
            totalFoulsRate90 != null && (totalFoulsRate90 >= 30.0 || (foulDelta10 != null && foulDelta10.totalFouls >= 6)) -> "Muy Alta"
            (totalFoulsRate90 != null && totalFoulsRate90 >= 23.0) || totalCardsNow >= 4 -> "Alta"
            (totalFoulsRate90 != null && totalFoulsRate90 >= 16.0) || totalCardsNow >= 2 -> "Moderada"
            else -> "Baja"
        }

        val confidence = computeCardConfidence(
            elapsedMin = elapsed,
            hasFouls = hasFouls,
            hasCardStats = hasCardStats || hasCardEvents,
            hasWindowDelta = foulDelta10 != null,
            hasReferee = match.referee != null
        )

        val fouls10Value = if (foulDelta10 != null) {
            "${foulDelta10.homeFouls} Local / ${foulDelta10.awayFouls} Visit. (${foulDelta10.totalFouls} total)"
        } else if (hasFouls) {
            "En recopilación (${homeFouls}-${awayFouls} totales)"
        } else {
            "No provistas por ${match.dataSource.label}"
        }

        val trendText = buildTrendLabel(
            match = match,
            foulDelta10 = foulDelta10,
            homeAccel = homeAccel,
            awayAccel = awayAccel,
            totalFoulsRate90 = totalFoulsRate90,
            recentCards10 = recentCardsLast10Home + recentCardsLast10Away
        )

        val explanation = buildAutomaticExplanation(
            match = match,
            window = window,
            anyCardProb = selectedWin.anyCardProbability,
            highestRiskSide = highestRiskSide,
            homeFouls = homeFouls,
            awayFouls = awayFouls,
            foulDelta10 = foulDelta10,
            homeYellows = homeYellows,
            awayYellows = awayYellows,
            bookedPlayersCount = homeBookedActive + awayBookedActive,
            goalDiff = goalDiff,
            homeAccel = homeAccel,
            awayAccel = awayAccel
        )

        val indicators = listOf(
            CardIndicatorItem("Faltas últimos 10 min", fouls10Value, isAvailable = foulDelta10 != null || hasFouls),
            CardIndicatorItem("Intensidad disciplinaria", intensityLabel, isAvailable = true),
            CardIndicatorItem("Árbitro", refereeLabel, isAvailable = match.referee != null),
            CardIndicatorItem("Tarjetas acumuladas", cardsSummaryValue, isAvailable = hasCardStats || hasCardEvents),
            CardIndicatorItem("Tendencia reciente", trendText, isAvailable = true)
        )

        return NextCardForecast(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = match.competition.name,
            minute = match.minute,
            window = window,
            hasSufficientData = true,
            anyCardProbability = selectedWin.anyCardProbability,
            homeCardProbability = selectedWin.homeCardProbability,
            awayCardProbability = selectedWin.awayCardProbability,
            noCardProbability = selectedWin.noCardProbability,
            highestRiskSide = highestRiskSide,
            confidence = confidence,
            disciplinaryIntensityLabel = intensityLabel,
            recentTrendLabel = trendText,
            refereeLabel = refereeLabel,
            totalFoulsHome = homeFouls,
            totalFoulsAway = awayFouls,
            foulsLast5Home = foulDelta5?.homeFouls,
            foulsLast5Away = foulDelta5?.awayFouls,
            foulsLast10Home = foulDelta10?.homeFouls,
            foulsLast10Away = foulDelta10?.awayFouls,
            foulsLast15Home = foulDelta15?.homeFouls,
            foulsLast15Away = foulDelta15?.awayFouls,
            yellowCardsHome = homeYellows,
            yellowCardsAway = awayYellows,
            redCardsHome = homeReds,
            redCardsAway = awayReds,
            bookedPlayers = bookedPlayers,
            topFoulPlayers = topFoulPlayers,
            indicators = indicators,
            automaticExplanation = explanation,
            missingTelemetryNotes = missingNotes,
            windowBreakdown = breakdown,
            methodology = "Supervivencia de riesgos en competencia + Regresión logística (λ=${formatTwoDecimals(lambdaTotal)}/min)",
            dataSource = match.dataSource,
            lastUpdatedMs = match.lastUpdatedMs
        )
    }

    /**
     * Sistema de alertas disciplinarias basado únicamente en cambios reales observados en el partido.
     */
    fun detectDisciplinaryAlerts(
        match: MatchSnapshot,
        snapshots: List<MatchTimePoint>,
        forecast5m: NextCardForecast
    ): List<MomentumAlert> {
        if (match.status != MatchStatus.LIVE || !forecast5m.hasSufficientData) return emptyList()
        val p5 = forecast5m.anyCardProbability ?: return emptyList()
        val delta10 = computeFoulDelta(snapshots, 10)
        val alerts = mutableListOf<MomentumAlert>()

        if (delta10 != null) {
            val homeFouls10 = delta10.homeFouls
            val awayFouls10 = delta10.awayFouls
            val homeRate = homeFouls10.toDouble() / delta10.spanMinutes.coerceAtLeast(2)
            val awayRate = awayFouls10.toDouble() / delta10.spanMinutes.coerceAtLeast(2)

            if (homeFouls10 >= 4 && homeFouls10 >= awayFouls10) {
                alerts += MomentumAlert(
                    id = "${match.id}_disc_home_${match.minute / 5}",
                    matchId = match.id,
                    matchTitle = forecast5m.matchTitle,
                    competitionName = match.competition.name,
                    windowMinutes = 5,
                    title = "ALERTA DISCIPLINARIA",
                    description = "${match.homeTeamName} acumula $homeFouls10 faltas en los últimos ${delta10.spanMinutes} minutos. Su intensidad disciplinaria ha aumentado y la probabilidad estimada de tarjeta en los próximos 5 minutos alcanza ${(p5 * 100).roundToInt()}%.",
                    favoredSide = TeamSide.HOME,
                    severity = if (homeFouls10 >= 5 || p5 >= 0.42) AlertSeverity.HIGH else AlertSeverity.MODERATE,
                    statisticalBasis = listOf(
                        "$homeFouls10 faltas locales en ${delta10.spanMinutes} min (${formatTwoDecimals(homeRate * 10)} faltas/10')",
                        "Probabilidad 5 min: ${(p5 * 100).roundToInt()}% • Intensidad: ${forecast5m.disciplinaryIntensityLabel}"
                    ),
                    detectedAtMs = System.currentTimeMillis()
                )
            } else if (awayFouls10 >= 4) {
                alerts += MomentumAlert(
                    id = "${match.id}_disc_away_${match.minute / 5}",
                    matchId = match.id,
                    matchTitle = forecast5m.matchTitle,
                    competitionName = match.competition.name,
                    windowMinutes = 5,
                    title = "ALERTA DISCIPLINARIA",
                    description = "${match.awayTeamName} acumula $awayFouls10 faltas en los últimos ${delta10.spanMinutes} minutos. Su intensidad disciplinaria ha aumentado y la probabilidad estimada de tarjeta en los próximos 5 minutos alcanza ${(p5 * 100).roundToInt()}%.",
                    favoredSide = TeamSide.AWAY,
                    severity = if (awayFouls10 >= 5 || p5 >= 0.42) AlertSeverity.HIGH else AlertSeverity.MODERATE,
                    statisticalBasis = listOf(
                        "$awayFouls10 faltas visitantes en ${delta10.spanMinutes} min (${formatTwoDecimals(awayRate * 10)} faltas/10')",
                        "Probabilidad 5 min: ${(p5 * 100).roundToInt()}% • Intensidad: ${forecast5m.disciplinaryIntensityLabel}"
                    ),
                    detectedAtMs = System.currentTimeMillis()
                )
            }
        } else if (p5 >= 0.36 && match.minute >= 60 && abs((match.homeScore ?: 0) - (match.awayScore ?: 0)) <= 1) {
            val totalFouls = (match.statsHome.fouls ?: 0) + (match.statsAway.fouls ?: 0)
            if (totalFouls >= 18) {
                alerts += MomentumAlert(
                    id = "${match.id}_disc_late_${match.minute / 5}",
                    matchId = match.id,
                    matchTitle = forecast5m.matchTitle,
                    competitionName = match.competition.name,
                    windowMinutes = 5,
                    title = "ALERTA DISCIPLINARIA",
                    description = "Ritmo alto de infracciones ($totalFouls faltas totales al min ${match.minute}') con marcador cerrado (${match.homeScore ?: 0}-${match.awayScore ?: 0}). Probabilidad de tarjeta en 5 min: ${(p5 * 100).roundToInt()}%.",
                    favoredSide = forecast5m.highestRiskSide,
                    severity = AlertSeverity.MODERATE,
                    statisticalBasis = listOf(
                        "$totalFouls faltas totales acumuladas",
                        "Probabilidad 5 min: ${(p5 * 100).roundToInt()}% • Riesgo mayor: ${forecast5m.highestRiskSide.label}"
                    ),
                    detectedAtMs = System.currentTimeMillis()
                )
            }
        }

        return alerts
    }

    /**
     * Comprueba automáticamente si una predicción registrada en ventana corta (3, 5, 10 o 15 min)
     * ocurrió en tiempo real utilizando eventos y snapshots reales del partido.
     */
    fun evaluatePendingRadarOutcomes(
        pendingLogs: List<PredictionLog>,
        matchesById: Map<String, MatchSnapshot>
    ): List<Pair<PredictionLog, PredictionStatus>> {
        val decisions = mutableListOf<Pair<PredictionLog, PredictionStatus>>()
        for (log in pendingLogs) {
            if (log.statusEnum() != PredictionStatus.PENDING || log.id.isBlank()) continue
            val match = matchesById[log.matchId] ?: continue
            val windowMin = parseWindowMinutes(log.selection) ?: continue
            val startMin = log.minute.toInt()
            val endMin = startMin + windowMin
            val dedupEvents = deduplicateMatchEvents(match.events)

            when (log.market) {
                RadarEventType.NEXT_CARD.name -> {
                    val cardOccurredInEvents = dedupEvents.any { ev ->
                        (ev.type == MatchEventType.YELLOW_CARD || ev.type == MatchEventType.RED_CARD) &&
                            ev.minute in (startMin + 1)..endMin
                    }
                    val cardSnaps = match.timeline.filter { it.homeCards != null && it.awayCards != null }.sortedBy { it.minute }
                    val cardOccurredInTimeline = if (cardSnaps.size >= 2) {
                        val base = cardSnaps.lastOrNull { it.minute <= startMin }
                        val after = cardSnaps.lastOrNull { it.minute in (startMin + 1)..endMin }
                        base != null && after != null &&
                            ((after.homeCards!! + after.awayCards!!) > (base.homeCards!! + base.awayCards!!))
                    } else false

                    if (cardOccurredInEvents || cardOccurredInTimeline) {
                        decisions += log to PredictionStatus.WON
                    } else if ((match.status == MatchStatus.FINISHED || match.minute > endMin + 1) &&
                        (match.statsHome.yellowCards != null || dedupEvents.isNotEmpty())
                    ) {
                        decisions += log to PredictionStatus.LOST
                    }
                }
                RadarEventType.NEXT_GOAL.name,
                RadarEventType.HOME_GOAL.name,
                RadarEventType.AWAY_GOAL.name -> {
                    val targetSide = when (log.market) {
                        RadarEventType.HOME_GOAL.name -> TeamSide.HOME
                        RadarEventType.AWAY_GOAL.name -> TeamSide.AWAY
                        else -> null
                    }
                    val goalOccurred = dedupEvents.any { ev ->
                        ev.type == MatchEventType.GOAL &&
                            ev.minute in (startMin + 1)..endMin &&
                            (targetSide == null || ev.side == targetSide)
                    }
                    if (goalOccurred) {
                        decisions += log to PredictionStatus.WON
                    } else if ((match.status == MatchStatus.FINISHED || match.minute > endMin + 1) &&
                        dedupEvents.isNotEmpty()
                    ) {
                        decisions += log to PredictionStatus.LOST
                    }
                }
            }
        }
        return decisions
    }

    private fun parseWindowMinutes(selection: String): Int? {
        val match = Regex("(\\d+)\\s*min", RegexOption.IGNORE_CASE).find(selection) ?: return null
        val mins = match.groupValues.getOrNull(1)?.toIntOrNull() ?: return null
        return mins.takeIf { it in setOf(3, 5, 10, 15) }
    }

    // ========================================================================
    // HELPERS PRIVADOS
    // ========================================================================

    private data class FoulDelta(
        val homeFouls: Int,
        val awayFouls: Int,
        val spanMinutes: Int
    ) {
        val totalFouls: Int get() = homeFouls + awayFouls
    }

    private data class AccelerationResult(
        val ratio: Double,
        val logBoost: Double
    )

    private fun computeFoulDelta(snapshots: List<MatchTimePoint>, windowMinutes: Int): FoulDelta? {
        val foulSnaps = snapshots
            .filter { it.homeFouls != null && it.awayFouls != null }
            .distinctBy { it.minute }
            .sortedBy { it.minute }
        if (foulSnaps.size < 2) return null
        val latest = foulSnaps.last()
        val targetMin = (latest.minute - windowMinutes).coerceAtLeast(0)
        val baseline = foulSnaps.lastOrNull { it.minute <= targetMin } ?: foulSnaps.first()
        val span = latest.minute - baseline.minute
        if (span < 2) return null
        val dh = ((latest.homeFouls ?: 0) - (baseline.homeFouls ?: 0)).coerceAtLeast(0)
        val da = ((latest.awayFouls ?: 0) - (baseline.awayFouls ?: 0)).coerceAtLeast(0)
        return FoulDelta(homeFouls = dh, awayFouls = da, spanMinutes = span)
    }

    private fun computeFoulAcceleration(
        totalTeamFouls: Int?,
        elapsedMin: Double,
        recentFouls: Int?,
        recentSpanMin: Int?
    ): AccelerationResult {
        if (totalTeamFouls == null || recentFouls == null || recentSpanMin == null || recentSpanMin < 2) {
            return AccelerationResult(ratio = 1.0, logBoost = 0.0)
        }
        val recentRate = recentFouls.toDouble() / recentSpanMin.toDouble()
        val earlierMin = (elapsedMin - recentSpanMin).coerceAtLeast(0.0)
        val earlierRate = if (earlierMin >= 5.0) {
            (totalTeamFouls - recentFouls).coerceAtLeast(0).toDouble() / earlierMin
        } else {
            0.125
        }
        val ratio = (recentRate + 0.04) / (earlierRate + 0.04)
        val extraBurst = max(0, recentFouls - 2) * 0.16
        val boost = (ln(ratio) * 0.72 + extraBurst).coerceIn(-0.35, 0.90)
        return AccelerationResult(ratio = ratio, logBoost = boost)
    }

    private fun computeCardConfidence(
        elapsedMin: Double,
        hasFouls: Boolean,
        hasCardStats: Boolean,
        hasWindowDelta: Boolean,
        hasReferee: Boolean
    ): ConfidenceLevel {
        var score = 0
        if (hasFouls) score += 2
        if (hasCardStats) score += 1
        if (hasWindowDelta) score += 1
        if (elapsedMin >= 20.0) score += 1
        if (hasReferee) score += 1
        return when {
            score >= 4 -> ConfidenceLevel.ALTA
            score >= 2 -> ConfidenceLevel.MEDIA
            else -> ConfidenceLevel.BAJA
        }
    }

    private fun deduplicateMatchEvents(events: List<MatchEvent>): List<MatchEvent> {
        return events.distinctBy { ev ->
            Triple(ev.minute, ev.type, ev.side to (ev.playerName?.trim()?.lowercase().orEmpty()))
        }
    }

    private fun extractBookedPlayersFromEvents(
        match: MatchSnapshot,
        dedupEvents: List<MatchEvent>
    ): List<PlayerDisciplineStat> {
        if (match.playerDiscipline.isNotEmpty()) {
            return match.playerDiscipline.filter { it.yellowCards > 0 || it.redCards > 0 }
        }
        val grouped = mutableMapOf<Pair<String, TeamSide>, PlayerDisciplineStat>()
        for (ev in dedupEvents) {
            if (ev.type != MatchEventType.YELLOW_CARD && ev.type != MatchEventType.RED_CARD) continue
            val pName = ev.playerName?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val key = pName to ev.side
            val prev = grouped[key] ?: PlayerDisciplineStat(pName, ev.side)
            grouped[key] = if (ev.type == MatchEventType.YELLOW_CARD) {
                prev.copy(yellowCards = prev.yellowCards + 1)
            } else {
                prev.copy(redCards = prev.redCards + 1)
            }
        }
        return grouped.values.sortedWith(
            compareByDescending<PlayerDisciplineStat> { it.redCards }.thenByDescending { it.yellowCards }
        )
    }

    private fun countCardsInLastMinutes(
        cardEvents: List<MatchEvent>,
        side: TeamSide,
        currentMinute: Int,
        windowMinutes: Int
    ): Int {
        val minBound = (currentMinute - windowMinutes).coerceAtLeast(0)
        return cardEvents.count {
            it.side == side && it.minute in (minBound + 1)..currentMinute
        }
    }

    private fun buildTrendLabel(
        match: MatchSnapshot,
        foulDelta10: FoulDelta?,
        homeAccel: AccelerationResult,
        awayAccel: AccelerationResult,
        totalFoulsRate90: Double?,
        recentCards10: Int
    ): String {
        if (foulDelta10 != null && foulDelta10.totalFouls > 0) {
            val leadTeam = if (foulDelta10.homeFouls >= foulDelta10.awayFouls) match.homeShortName else match.awayShortName
            val leadAccel = max(homeAccel.ratio, awayAccel.ratio)
            val accelStr = if (leadAccel >= 1.35) " (aceleración x${formatOneDecimal(leadAccel)})" else ""
            return "+${foulDelta10.totalFouls} faltas en ${foulDelta10.spanMinutes} min • Mayor carga: $leadTeam$accelStr"
        }
        if (recentCards10 > 0) {
            return "$recentCards10 tarjeta(s) en los últimos 10 min"
        }
        return totalFoulsRate90?.let {
            "Ritmo acumulado: ${formatOneDecimal(it)} faltas/90'"
        } ?: "Tendencia en recopilación con eventos en vivo"
    }

    private fun buildAutomaticExplanation(
        match: MatchSnapshot,
        window: PredictionWindow,
        anyCardProb: Double,
        highestRiskSide: TeamSide,
        homeFouls: Int?,
        awayFouls: Int?,
        foulDelta10: FoulDelta?,
        homeYellows: Int?,
        awayYellows: Int?,
        bookedPlayersCount: Int,
        goalDiff: Int,
        homeAccel: AccelerationResult,
        awayAccel: AccelerationResult
    ): String {
        val pct = (anyCardProb * 100).roundToInt()
        val teamRiskName = when (highestRiskSide) {
            TeamSide.HOME -> match.homeTeamName
            TeamSide.AWAY -> match.awayTeamName
            TeamSide.NEUTRAL -> "ambos equipos de forma equilibrada"
        }
        val parts = mutableListOf<String>()
        parts += "El modelo estima un $pct% de probabilidad de tarjeta en ${window.label.lowercase()}, con mayor exposición para $teamRiskName."
        if (foulDelta10 != null) {
            parts += "En los últimos ${foulDelta10.spanMinutes} minutos se registraron ${foulDelta10.homeFouls} faltas de ${match.homeShortName} y ${foulDelta10.awayFouls} de ${match.awayShortName}."
            val maxAccel = max(homeAccel.ratio, awayAccel.ratio)
            if (maxAccel >= 1.45) {
                parts += "La frecuencia de faltas recientes aceleró x${formatOneDecimal(maxAccel)} respecto al tramo previo."
            }
        } else if (homeFouls != null && awayFouls != null) {
            parts += "Faltas acumuladas al minuto ${match.minute}': ${match.homeShortName} $homeFouls vs ${match.awayShortName} $awayFouls."
        }
        if (homeYellows != null && awayYellows != null) {
            parts += "Tarjetas amarillas acumuladas: $homeYellows-$awayYellows" +
                if (bookedPlayersCount > 0) " ($bookedPlayersCount jugadores amonestados activos)." else "."
        }
        if (goalDiff <= 1 && match.minute >= 60) {
            parts += "El marcador ajustado (${match.homeScore ?: 0}-${match.awayScore ?: 0}) en tramo decisivo eleva el riesgo de faltas tácticas."
        }
        return parts.joinToString(" ")
    }

    private fun buildMissingTelemetryNotes(
        match: MatchSnapshot,
        hasFouls: Boolean,
        hasCards: Boolean,
        hasWindowDeltas: Boolean,
        hasTopFoulPlayers: Boolean
    ): List<String> {
        val notes = mutableListOf<String>()
        if (!hasFouls) notes += "Faltas por equipo no provistas por ${match.dataSource.label}"
        if (!hasCards) notes += "Tarjetas amarillas/rojas en vivo no provistas por ${match.dataSource.label}"
        if (hasFouls && !hasWindowDeltas) notes += "Faltas por ventana (5/10/15 min) requieren al menos 2 capturas temporales en vivo"
        if (match.referee == null) notes += "Árbitro y su promedio de tarjetas no disponibles en el feed actual"
        if (!hasTopFoulPlayers) notes += "Ranking de faltas individuales por jugador no provisto por el proveedor"
        return notes
    }

    private fun formatOneDecimal(v: Double): String =
        ((v * 10.0).roundToInt() / 10.0).toString()

    private fun formatTwoDecimals(v: Double): String =
        ((v * 100.0).roundToInt() / 100.0).toString()
}
