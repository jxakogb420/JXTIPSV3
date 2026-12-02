package com.example.domain.engine

import com.example.data.firebase.PredictionLog
import com.example.data.firebase.PredictionStatus
import com.example.domain.model.*
import kotlin.math.*

/**
 * Motor estadístico modular para análisis probabilístico de fútbol en tiempo real.
 *
 * Modela cada mercado con distribuciones independientes y sin promedios genéricos por defecto:
 * - Goles y Resultado 1X2 / DNB / 1X / X2: Poisson bivariado con ajuste Dixon-Coles para marcadores bajos.
 * - Córners, Remates, Remates a Puerta y Tarjetas: Binomial Negativa (Gamma-Poisson) para capturar sobredispersión.
 * - Value Bets: Comparación matemática estricta contra cuotas decimales reales (1 / cuota, EV = P * cuota - 1).
 * - Selección Inteligente: Eliminación de mercados correlacionados/redundantes y descarte por falta de evidencia individual.
 */
object StatisticalPredictionEngine {

    const val MIN_VALUE_BET_EV = 0.03
    const val MIN_MARKET_ODDS = 1.50
    const val MIN_HIT_PROBABILITY = 0.65
    const val MAX_REASONABLE_MARKET_PROB = 0.90

    fun isAboveMinHitRate(probability: Double): Boolean =
        probability > MIN_HIT_PROBABILITY && (probability * 100.0).roundToInt() > 65

    fun generateRadarPredictions(
        match: MatchSnapshot,
        window: PredictionWindow,
        recentSnapshots: List<MatchTimePoint>
    ): List<RadarPrediction> {
        if (match.status != MatchStatus.LIVE && match.status != MatchStatus.HALFTIME) {
            return emptyList()
        }

        val elapsedMin = match.minute.coerceIn(5, 120).toDouble()
        val dt = window.minutes.toDouble()
        val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
        val compName = match.competition.name

        val homeGoals = match.homeScore ?: 0
        val awayGoals = match.awayScore ?: 0
        val goalDiff = abs(homeGoals - awayGoals)

        val homePoss = match.statsHome.possessionPct ?: 50
        val awayPoss = match.statsAway.possessionPct ?: (100 - homePoss)

        val homeShots = match.statsHome.shotsTotal
        val awayShots = match.statsAway.shotsTotal
        val homeSot = match.statsHome.shotsOnTarget
        val awaySot = match.statsAway.shotsOnTarget
        val homeCorners = match.statsHome.cornersTotal
        val awayCorners = match.statsAway.cornersTotal
        val homeFouls = match.statsHome.fouls
        val awayFouls = match.statsAway.fouls
        val homeReds = match.statsHome.redCards ?: 0
        val awayReds = match.statsAway.redCards ?: 0
        val homeDangerous = match.statsHome.dangerousAttacks
        val awayDangerous = match.statsAway.dangerousAttacks

        val lateGameMultiplier = when {
            elapsedMin >= 72.0 && goalDiff <= 1 -> 1.24
            elapsedMin >= 58.0 -> 1.10
            else -> 1.0
        }

        val delta10 = computeDelta(recentSnapshots, windowMinutes = 10)
        val delta15 = computeDelta(recentSnapshots, windowMinutes = 15)
        val predictions = mutableListOf<RadarPrediction>()

        // 1. PRÓXIMO CÓRNER (solo si hay datos reales en vivo)
        if (homeCorners != null && awayCorners != null) {
            val obsRate = (homeCorners + awayCorners).toDouble() / elapsedMin
            val recentCornerBoost = if (delta15 != null && (delta15.homeCorners + delta15.awayCorners) >= 3) 1.25 else 1.0
            val lambdaCorner = max(0.02, obsRate * lateGameMultiplier * recentCornerBoost)

            val probCorner = poissonAtLeastOne(lambdaCorner, dt).coerceIn(0.05, 0.94)
            val homeShare = shareFromStats(
                homeVal = homeCorners + (homeShots ?: 0) * 0.35 + homePoss * 0.06,
                awayVal = awayCorners + (awayShots ?: 0) * 0.35 + awayPoss * 0.06
            )
            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.NEXT_CORNER,
                probability = probCorner,
                favoredSide = favoredSideFromShare(homeShare),
                window = window,
                confidence = confidenceFromSample(elapsedMin, hasRichStats = true, signalStrength = lambdaCorner * dt),
                recentTrend = delta10?.let { "+${it.homeCorners + it.awayCorners} córners en 10 min" }
                    ?: "Ritmo real: ${formatRate(lambdaCorner * 90)} córners/90'",
                justifications = buildList {
                    add("Córners acumulados reales: $homeCorners Local / $awayCorners Visitante")
                    add("Tasa proyectada λ=${formatRate(lambdaCorner * 90)} córners/90 min")
                    add("Posesión territorial: $homePoss% vs $awayPoss%")
                },
                methodology = "Poisson no homogéneo de córners (λ=${formatRate(lambdaCorner)}/min)"
            )
        }

        // 2. PRÓXIMO REMATE Y REMATE A PUERTA
        if (homeShots != null && awayShots != null) {
            val shotRate = max(0.04, ((homeShots + awayShots).toDouble() / elapsedMin) * lateGameMultiplier)
            val probShot = poissonAtLeastOne(shotRate, dt).coerceIn(0.12, 0.96)
            val homeShotShare = shareFromStats(homeShots.toDouble(), awayShots.toDouble())

            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.NEXT_SHOT,
                probability = probShot,
                favoredSide = favoredSideFromShare(homeShotShare),
                window = window,
                confidence = confidenceFromSample(elapsedMin, hasRichStats = true, signalStrength = shotRate * dt),
                recentTrend = delta10?.let { "+${it.homeShots + it.awayShots} remates en 10 min" }
                    ?: "Frecuencia actual: ${formatRate(shotRate * 90)} remates/90'",
                justifications = buildList {
                    add("Remates totales reales: $homeShots Local vs $awayShots Visitante")
                    add("Dominio ofensivo: ${(homeShotShare * 100).roundToInt()}% Local")
                    add("Intensidad proyectada: ${formatRate(shotRate * dt)} remates esperados en ${window.minutes} min")
                },
                methodology = "Poisson dinámico de remates (λ=${formatRate(shotRate)}/min)"
            )

            if (homeSot != null && awaySot != null) {
                val lambdaSot = max(0.02, ((homeSot + awaySot).toDouble() / elapsedMin) * lateGameMultiplier)
                val probSot = poissonAtLeastOne(lambdaSot, dt).coerceIn(0.05, 0.88)
                val sotShare = shareFromStats(homeSot + 0.5, awaySot + 0.5)
                predictions += RadarPrediction(
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = compName,
                    minute = match.minute,
                    eventType = RadarEventType.NEXT_SHOT_ON_TARGET,
                    probability = probSot,
                    favoredSide = favoredSideFromShare(sotShare),
                    window = window,
                    confidence = confidenceFromSample(elapsedMin, hasRichStats = true, signalStrength = lambdaSot * dt),
                    recentTrend = "Precisión: $homeSot/$homeShots Local • $awaySot/$awayShots Visit.",
                    justifications = listOf(
                        "Remates a puerta reales: $homeSot vs $awaySot",
                        "Tasa proyectada a puerta: ${formatRate(lambdaSot * 90)} por 90 min"
                    ),
                    methodology = "Poisson de remates a puerta (λ=${formatRate(lambdaSot)}/min)"
                )
            }
        }

        // 3. PRÓXIMO GOL (solo si hay señal ofensiva real: xG o remates a puerta/totales)
        val homeXg = match.statsHome.expectedGoals
        val awayXg = match.statsAway.expectedGoals
        if (homeXg != null || homeSot != null || homeShots != null) {
            val homeAttackSignal = homeXg
                ?: ((homeSot ?: 0) * 0.29 + ((homeShots ?: 0) - (homeSot ?: 0)).coerceAtLeast(0) * 0.055)
            val awayAttackSignal = awayXg
                ?: ((awaySot ?: 0) * 0.29 + ((awayShots ?: 0) - (awaySot ?: 0)).coerceAtLeast(0) * 0.055)

            val obsGoalSignal = max(0.008, (homeAttackSignal + awayAttackSignal) / max(10.0, elapsedMin))
            val redGoalMod = if (homeReds != awayReds) 1.18 else 1.0
            val lambdaGoalTotal = obsGoalSignal * lateGameMultiplier * redGoalMod
            val probNextGoal = poissonAtLeastOne(lambdaGoalTotal, dt).coerceIn(0.03, 0.82)

            val homeGoalShare = shareFromStats(
                homeVal = max(0.05, homeAttackSignal) * (1.0 + awayReds * 0.24),
                awayVal = max(0.05, awayAttackSignal) * (1.0 + homeReds * 0.24)
            )
            val lambdaHomeGoal = lambdaGoalTotal * homeGoalShare
            val lambdaAwayGoal = lambdaGoalTotal * (1.0 - homeGoalShare)

            val goalJustifications = buildList {
                if (homeXg != null && awayXg != null) {
                    add("xG en vivo: ${formatRate(homeXg)} Local vs ${formatRate(awayXg)} Visitante")
                } else {
                    add("Señal ofensiva real: ${homeSot ?: 0} vs ${awaySot ?: 0} remates a puerta (${homeShots ?: 0}-${awayShots ?: 0} totales)")
                }
                add("Marcador actual $homeGoals - $awayGoals al minuto ${match.minute}'")
                if (homeReds + awayReds > 0) add("Expulsiones activas: $homeReds Local / $awayReds Visitante")
            }

            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.NEXT_GOAL,
                probability = probNextGoal,
                favoredSide = favoredSideFromShare(homeGoalShare),
                window = window,
                confidence = confidenceFromSample(elapsedMin, homeXg != null || homeSot != null, lambdaGoalTotal * dt),
                recentTrend = "Intensidad ofensiva real: ${formatRate(lambdaGoalTotal * 90)} goles/90'",
                justifications = goalJustifications,
                methodology = "Poisson dinámico por xG/remates a puerta reales y estado de marcador"
            )

            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.HOME_GOAL,
                probability = poissonAtLeastOne(lambdaHomeGoal, dt).coerceIn(0.02, 0.72),
                favoredSide = TeamSide.HOME,
                window = window,
                confidence = confidenceFromSample(elapsedMin, homeSot != null, lambdaHomeGoal * dt),
                recentTrend = "Cuota ofensiva Local: ${(homeGoalShare * 100).roundToInt()}%",
                justifications = goalJustifications,
                methodology = "Poisson específico equipo local (λ_H=${formatRate(lambdaHomeGoal)}/min)"
            )

            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.AWAY_GOAL,
                probability = poissonAtLeastOne(lambdaAwayGoal, dt).coerceIn(0.02, 0.72),
                favoredSide = TeamSide.AWAY,
                window = window,
                confidence = confidenceFromSample(elapsedMin, awaySot != null, lambdaAwayGoal * dt),
                recentTrend = "Cuota ofensiva Visitante: ${((1.0 - homeGoalShare) * 100).roundToInt()}%",
                justifications = goalJustifications,
                methodology = "Poisson específico equipo visitante (λ_A=${formatRate(lambdaAwayGoal)}/min)"
            )
        }

        // 4. MODELO INDEPENDIENTE DE DISCIPLINA (Próxima Tarjeta y Próxima Falta)
        val cardForecast = NextCardPredictionEngine.analyzeNextCard(
            match = match,
            window = window,
            recentSnapshots = recentSnapshots
        )
        if (cardForecast.hasSufficientData && cardForecast.anyCardProbability != null) {
            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.NEXT_CARD,
                probability = cardForecast.anyCardProbability,
                favoredSide = cardForecast.highestRiskSide,
                window = window,
                confidence = cardForecast.confidence,
                recentTrend = cardForecast.recentTrendLabel,
                justifications = cardForecast.indicators.take(4).map { "${it.label}: ${it.value}" },
                methodology = cardForecast.methodology
            )
        }

        if (homeFouls != null && awayFouls != null) {
            val foulRate = (homeFouls + awayFouls).toDouble() / elapsedMin
            val probFoul = poissonAtLeastOne(
                foulRate * (if (goalDiff <= 1 && elapsedMin > 65) 1.15 else 1.0),
                dt
            ).coerceIn(0.15, 0.96)
            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.NEXT_FOUL,
                probability = probFoul,
                favoredSide = favoredSideFromShare(shareFromStats(homeFouls.toDouble(), awayFouls.toDouble())),
                window = window,
                confidence = confidenceFromSample(elapsedMin, true, foulRate * dt),
                recentTrend = "Frecuencia: ${formatRate(foulRate * 90)} faltas/90'",
                justifications = listOf(
                    "Faltas Local: $homeFouls | Visitante: $awayFouls",
                    "Ritmo medio cada ${formatRate(1.0 / foulRate.coerceAtLeast(0.05))} min"
                ),
                methodology = "Supervivencia exponencial de faltas (λ=${formatRate(foulRate)}/min)"
            )
        }

        // 5. ATAQUE PELIGROSO
        if (homeDangerous != null && awayDangerous != null) {
            val dangerRate = ((homeDangerous + awayDangerous).toDouble() / elapsedMin) * lateGameMultiplier
            val probDanger = poissonAtLeastOne(dangerRate, dt).coerceIn(0.15, 0.96)
            predictions += RadarPrediction(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                minute = match.minute,
                eventType = RadarEventType.DANGEROUS_ATTACK,
                probability = probDanger,
                favoredSide = favoredSideFromShare(shareFromStats(homeDangerous.toDouble(), awayDangerous.toDouble())),
                window = window,
                confidence = ConfidenceLevel.ALTA,
                recentTrend = "$homeDangerous Local vs $awayDangerous Visitante ataques peligrosos",
                justifications = listOf(
                    "Ataques peligrosos medidos: $homeDangerous - $awayDangerous",
                    "Posesión territorial: $homePoss% - $awayPoss%"
                ),
                methodology = "Poisson de presión territorial directa"
            )
        }

        // 6. COMPLEMENTO DE CALMA
        val maxRelevantProb = predictions.maxOfOrNull { it.probability } ?: 0.25
        val quietProb = (1.0 - maxRelevantProb).coerceIn(0.04, 0.88)
        predictions += RadarPrediction(
            matchId = match.id,
            matchTitle = matchTitle,
            competitionName = compName,
            minute = match.minute,
            eventType = RadarEventType.NO_RELEVANT_EVENT,
            probability = quietProb,
            favoredSide = TeamSide.NEUTRAL,
            window = window,
            confidence = if (elapsedMin >= 20) ConfidenceLevel.MEDIA else ConfidenceLevel.BAJA,
            recentTrend = if (quietProb > 0.5) "Ritmo bajo / posesión de control" else "Alta actividad esperada",
            justifications = listOf(
                "Complemento probabilístico frente al evento dominante (${(maxRelevantProb * 100).roundToInt()}%)",
                "Ventana analizada: ${window.label}"
            ),
            methodology = "Complemento de supervivencia conjunta sin evento crítico"
        )

        return predictions.sortedByDescending {
            if (it.eventType == RadarEventType.NO_RELEVANT_EVENT) -1.0 else it.probability
        }
    }

    /**
     * Analiza cada partido desde cero evaluando todos los mercados disponibles con modelos independientes.
     * Nunca sustituye la falta de datos individuales con promedios genéricos por defecto.
     */
    fun analyzeMarkets(
        match: MatchSnapshot,
        homeHistory: TeamHistoricalProfile? = null,
        awayHistory: TeamHistoricalProfile? = null
    ): List<MarketAnalysis> {
        val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
        val compName = match.competition.name
        val isLive = match.status == MatchStatus.LIVE || match.status == MatchStatus.HALFTIME
        val elapsed = if (isLive) match.minute.coerceIn(1, 120).toDouble() else 0.0
        val remaining = (90.0 - elapsed).coerceAtLeast(2.0)
        val firstHalfRemaining = if (isLive) (45.0 - elapsed).coerceAtLeast(0.0) else 45.0

        val hg = match.homeScore ?: 0
        val ag = match.awayScore ?: 0
        val hShots = match.statsHome.shotsTotal
        val aShots = match.statsAway.shotsTotal
        val hSot = match.statsHome.shotsOnTarget
        val aSot = match.statsAway.shotsOnTarget
        val hCor = match.statsHome.cornersTotal
        val aCor = match.statsAway.cornersTotal
        val hPoss = match.statsHome.possessionPct
        val aPoss = match.statsAway.possessionPct
        val hReds = match.statsHome.redCards ?: 0
        val aReds = match.statsAway.redCards ?: 0
        val hXg = match.statsHome.expectedGoals
        val aXg = match.statsAway.expectedGoals

        val markets = mutableListOf<MarketAnalysis>()

        // =====================================================================
        // 1. GOLES & RESULTADO (Poisson + Dixon-Coles bivariado)
        // =====================================================================
        val preMatchHomeGoals = buildGoalTeamExpectation(
            teamHist = homeHistory,
            oppHist = awayHistory,
            isHomeTeam = true,
            recordSelf = match.homeRecord,
            recordOpp = match.awayRecord
        )
        val preMatchAwayGoals = buildGoalTeamExpectation(
            teamHist = awayHistory,
            oppHist = homeHistory,
            isHomeTeam = false,
            recordSelf = match.awayRecord,
            recordOpp = match.homeRecord
        )
        val hasLiveGoalSignal = isLive && elapsed >= 6.0 &&
            (hXg != null || aXg != null || (hSot != null && aSot != null) || (hShots != null && aShots != null))
        val hasGoalEvidence = (preMatchHomeGoals != null && preMatchAwayGoals != null) || hasLiveGoalSignal

        if (hasGoalEvidence) {
            val koFactor = if (match.isKnockout && hg == ag && elapsed < 70.0) 0.93 else 1.0

            var liveRateH: Double? = null
            var liveRateA: Double? = null
            if (hasLiveGoalSignal) {
                val sigH = hXg ?: ((hSot ?: 0) * 0.29 + max(0, (hShots ?: 0) - (hSot ?: 0)) * 0.055)
                val sigA = aXg ?: ((aSot ?: 0) * 0.29 + max(0, (aShots ?: 0) - (aSot ?: 0)) * 0.055)
                val scoreWeightH = hg * 0.22
                val scoreWeightA = ag * 0.22
                var rH = max(0.15, ((sigH + scoreWeightH) / max(8.0, elapsed)) * 90.0)
                var rA = max(0.15, ((sigA + scoreWeightA) / max(8.0, elapsed)) * 90.0)
                if (aReds > hReds) {
                    rH *= 1.22
                    rA *= 0.82
                } else if (hReds > aReds) {
                    rA *= 1.22
                    rH *= 0.82
                }
                if (elapsed >= 58.0 && hg < ag && (ag - hg) == 1) rH *= 1.15
                if (elapsed >= 58.0 && ag < hg && (hg - ag) == 1) rA *= 1.15
                liveRateH = rH
                liveRateA = rA
            }

            val wLive = if (isLive) elapsed / (elapsed + 32.0) else 0.0
            val rate90H = when {
                preMatchHomeGoals != null && liveRateH != null -> (1.0 - wLive) * preMatchHomeGoals + wLive * liveRateH
                liveRateH != null -> liveRateH
                else -> preMatchHomeGoals ?: 0.0
            }
            val rate90A = when {
                preMatchAwayGoals != null && liveRateA != null -> (1.0 - wLive) * preMatchAwayGoals + wLive * liveRateA
                liveRateA != null -> liveRateA
                else -> preMatchAwayGoals ?: 0.0
            }

            val expRemH = (rate90H * (remaining / 90.0) * koFactor).coerceIn(0.04, 4.5)
            val expRemA = (rate90A * (remaining / 90.0) * koFactor).coerceIn(0.04, 4.5)
            val expRemTotal = expRemH + expRemA
            val curGoals = hg + ag
            val projTotalGoals = curGoals + expRemTotal
            val projHomeGoals = hg + expRemH
            val projAwayGoals = ag + expRemA

            val minHistSample = if (homeHistory != null && awayHistory != null) {
                min(homeHistory.sampleSize, awayHistory.sampleSize)
            } else 0
            val goalConf = when {
                (isLive && elapsed >= 18.0 && (hXg != null || hSot != null)) || minHistSample >= 5 -> ConfidenceLevel.ALTA
                (isLive && elapsed >= 10.0 && hasLiveGoalSignal) ||
                    (match.homeRecord != null && match.awayRecord != null) ||
                    minHistSample >= 2 -> ConfidenceLevel.MEDIA
                else -> ConfidenceLevel.BAJA
            }

            val goalDrivers = buildList {
                if (homeHistory != null && awayHistory != null) {
                    add(
                        "Histórico individual (${homeHistory.sampleSize}P/${awayHistory.sampleSize}P): " +
                            "${match.homeShortName} ${formatRate(homeHistory.avgGoalsFor)} GF / ${formatRate(homeHistory.avgGoalsAgainst)} GC • " +
                            "${match.awayShortName} ${formatRate(awayHistory.avgGoalsFor)} GF / ${formatRate(awayHistory.avgGoalsAgainst)} GC"
                    )
                    if (homeHistory.last5AvgGoalsFor != null && awayHistory.last5AvgGoalsFor != null) {
                        add(
                            "Forma reciente (5P): ${formatRate(homeHistory.last5AvgGoalsFor)} vs ${formatRate(awayHistory.last5AvgGoalsFor)} goles/p"
                        )
                    }
                }
                if (!match.homeFormSummary.isNullOrBlank() && !match.awayFormSummary.isNullOrBlank()) {
                    add("Balance liga: ${match.homeShortName} (${match.homeFormSummary}) vs ${match.awayShortName} (${match.awayFormSummary})")
                }
                if (isLive) {
                    add(
                        if (hXg != null && aXg != null) {
                            "Marcador $hg-$ag (${elapsed.toInt()}') • xG real ${formatRate(hXg)} vs ${formatRate(aXg)}"
                        } else {
                            "Marcador $hg-$ag (${elapsed.toInt()}') • Remates a puerta ${hSot ?: "-"} vs ${aSot ?: "-"}"
                        }
                    )
                }
                add("Proyección total del encuentro: ${formatRate(projTotalGoals)} goles (${formatRate(projHomeGoals)} - ${formatRate(projAwayGoals)})")
            }

            val goalRisks = buildList {
                if (match.isKnockout && hg == ag) add("Contexto eliminatorio empatado puede moderar riesgos ofensivos")
                if (!match.absencesNote.isNullOrBlank()) add("Bajas reportadas: ${match.absencesNote}")
                if (!isLive && homeHistory == null) add("Sin historial de 10P; estimación basada en récord de tabla")
                if (isEmpty()) add("Varianza natural de eficacia en definición frente a portería")
            }

            // Goles totales: 0.5, 1.5, 2.5, 3.5, 4.5
            listOf(0.5, 1.5, 2.5, 3.5, 4.5).forEach { line ->
                val needed = (ceil(line).toInt() - curGoals).coerceAtLeast(0)
                if (needed == 0) return@forEach
                val pOver = poissonAtLeastK(expRemTotal, needed).coerceIn(0.03, 0.94)
                val pUnder = (1.0 - pOver).coerceIn(0.03, 0.94)
                val realOverOdds = when (line) {
                    1.5 -> match.odds?.over15
                    2.5 -> match.odds?.over25
                    3.5 -> match.odds?.over35
                    else -> null
                }
                val realUnderOdds = when (line) {
                    1.5 -> match.odds?.under15
                    2.5 -> match.odds?.under25
                    3.5 -> match.odds?.under35
                    else -> null
                }

                if (projTotalGoals >= line - 0.15 || (realOverOdds != null && pOver > MIN_HIT_PROBABILITY)) {
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.GOALS,
                            marketName = "Más/Menos goles",
                            selection = "Más de $line",
                            modelProbability = pOver,
                            fairOdds = 1.0 / pOver,
                            realDecimalOdds = realOverOdds,
                            confidence = goalConf,
                            methodology = "Poisson ajustado por fuerza ofensiva/defensiva individual y xG/SOT",
                            statisticalDrivers = goalDrivers,
                            mainRisks = goalRisks,
                            correlationGroup = "GOALS_TOTAL",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = projTotalGoals,
                        lineValue = line,
                        direction = Direction.OVER
                    )
                }

                if (line >= 1.5 && (projTotalGoals <= line + 0.15 || (realUnderOdds != null && pUnder > MIN_HIT_PROBABILITY))) {
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.GOALS,
                            marketName = "Más/Menos goles",
                            selection = "Menos de $line",
                            modelProbability = pUnder,
                            fairOdds = 1.0 / pUnder,
                            realDecimalOdds = realUnderOdds,
                            confidence = goalConf,
                            methodology = "Poisson ajustado por solidez defensiva y ritmo real",
                            statisticalDrivers = goalDrivers,
                            mainRisks = goalRisks,
                            correlationGroup = "GOALS_TOTAL",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = projTotalGoals,
                        lineValue = line,
                        direction = Direction.UNDER
                    )
                }
            }

            // Goles por equipo (Local y Visitante)
            val teamGoalSpecs = listOf(
                Triple(match.homeShortName, hg to expRemH, projHomeGoals to "HOME_GOALS"),
                Triple(match.awayShortName, ag to expRemA, projAwayGoals to "AWAY_GOALS")
            )
            teamGoalSpecs.forEach { (sideLabel, curAndRem, projAndGrp) ->
                val (curSideGoals, expSideRem) = curAndRem
                val (projSide, grpId) = projAndGrp
                listOf(0.5, 1.5, 2.5).forEach { line ->
                    val needed = (ceil(line).toInt() - curSideGoals).coerceAtLeast(0)
                    if (needed == 0) return@forEach
                    val pOver = poissonAtLeastK(expSideRem, needed).coerceIn(0.03, 0.94)
                    val pUnder = (1.0 - pOver).coerceIn(0.03, 0.94)
                    if (projSide >= line) {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.GOALS,
                                marketName = "Goles $sideLabel",
                                selection = "Más de $line",
                                modelProbability = pOver,
                                fairOdds = 1.0 / pOver,
                                confidence = goalConf,
                                methodology = "Poisson ofensivo individual frente a defensa rival",
                                statisticalDrivers = listOf("Goles actuales $sideLabel: $curSideGoals • Proyección: ${formatRate(projSide)}") +
                                    goalDrivers.take(2),
                                mainRisks = goalRisks,
                                correlationGroup = grpId,
                                hasIndividualEvidence = true
                            ),
                            projectedValue = projSide,
                            lineValue = line,
                            direction = Direction.OVER
                        )
                    } else if (line >= 1.5) {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.GOALS,
                                marketName = "Goles $sideLabel",
                                selection = "Menos de $line",
                                modelProbability = pUnder,
                                fairOdds = 1.0 / pUnder,
                                confidence = goalConf,
                                methodology = "Poisson ofensivo individual frente a defensa rival",
                                statisticalDrivers = listOf("Goles actuales $sideLabel: $curSideGoals • Proyección: ${formatRate(projSide)}") +
                                    goalDrivers.take(2),
                                mainRisks = goalRisks,
                                correlationGroup = grpId,
                                hasIndividualEvidence = true
                            ),
                            projectedValue = projSide,
                            lineValue = line,
                            direction = Direction.UNDER
                        )
                    }
                }
            }

            // Ambos equipos marcan (BTTS)
            if (!(hg > 0 && ag > 0)) {
                val pHomeScores = if (hg > 0) 1.0 else (1.0 - exp(-expRemH))
                val pAwayScores = if (ag > 0) 1.0 else (1.0 - exp(-expRemA))
                val pBttsYes = (pHomeScores * pAwayScores).coerceIn(0.04, 0.92)
                val pBttsNo = (1.0 - pBttsYes).coerceIn(0.04, 0.92)

                markets += enrichMarketFields(
                    base = MarketAnalysis(
                        matchId = match.id,
                        matchTitle = matchTitle,
                        competitionName = compName,
                        category = MarketCategory.GOALS,
                        marketName = "Ambos equipos marcan (BTTS)",
                        selection = "Sí",
                        modelProbability = pBttsYes,
                        fairOdds = 1.0 / pBttsYes,
                        realDecimalOdds = match.odds?.bttsYes,
                        confidence = goalConf,
                        methodology = "Supervivencia independiente Poisson ataque vs defensa rival",
                        statisticalDrivers = listOf(
                            "Prob. anotar ${match.homeShortName}: ${(pHomeScores * 100).roundToInt()}% • ${match.awayShortName}: ${(pAwayScores * 100).roundToInt()}%"
                        ) + goalDrivers.take(1),
                        mainRisks = listOf("Un gol temprano desequilibrante puede cerrar el partido tácticamente"),
                        correlationGroup = "BTTS",
                        hasIndividualEvidence = true
                    ),
                    projectedValue = if (projHomeGoals > 0.9 && projAwayGoals > 0.9) 1.0 else 0.0,
                    lineValue = null,
                    direction = Direction.OUTCOME
                )

                markets += enrichMarketFields(
                    base = MarketAnalysis(
                        matchId = match.id,
                        matchTitle = matchTitle,
                        competitionName = compName,
                        category = MarketCategory.GOALS,
                        marketName = "Ambos equipos marcan (BTTS)",
                        selection = "No",
                        modelProbability = pBttsNo,
                        fairOdds = 1.0 / pBttsNo,
                        realDecimalOdds = match.odds?.bttsNo,
                        confidence = goalConf,
                        methodology = "Supervivencia independiente Poisson ataque vs defensa rival",
                        statisticalDrivers = listOf(
                            "Prob. portería a cero: ${match.homeShortName} ${((1.0 - pAwayScores) * 100).roundToInt()}% • ${match.awayShortName} ${((1.0 - pHomeScores) * 100).roundToInt()}%"
                        ),
                        mainRisks = listOf("Un penalti o balón parado puede romper la portería a cero"),
                        correlationGroup = "BTTS",
                        hasIndividualEvidence = true
                    ),
                    projectedValue = if (projHomeGoals < 0.8 || projAwayGoals < 0.8) 1.0 else 0.0,
                    lineValue = null,
                    direction = Direction.OUTCOME
                )
            }

            // Goles 1er tiempo y gol por equipo en 1T
            if (!isLive || elapsed < 44.0) {
                val share1H = 0.44
                val frac1H = if (isLive) firstHalfRemaining / 45.0 else 1.0
                val rem1HH = (rate90H * share1H * frac1H).coerceIn(0.03, 2.2)
                val rem1HA = (rate90A * share1H * frac1H).coerceIn(0.03, 2.2)
                val rem1HTotal = rem1HH + rem1HA
                val proj1HTotal = curGoals + rem1HTotal

                listOf(0.5, 1.5).forEach { line ->
                    val needed1H = (ceil(line).toInt() - curGoals).coerceAtLeast(0)
                    if (needed1H == 0) return@forEach
                    val pOver1H = poissonAtLeastK(rem1HTotal, needed1H).coerceIn(0.04, 0.92)
                    val pUnder1H = (1.0 - pOver1H).coerceIn(0.04, 0.92)
                    if (proj1HTotal >= line) {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.GOALS,
                                marketName = "Goles 1er tiempo",
                                selection = "Más de $line (1T)",
                                modelProbability = pOver1H,
                                fairOdds = 1.0 / pOver1H,
                                confidence = goalConf,
                                methodology = "Poisson segmentado de 1ra mitad (factor ritmo inicial 44%)",
                                statisticalDrivers = listOf("Proyección 1er tiempo: ${formatRate(proj1HTotal)} goles"),
                                mainRisks = listOf("Arranque conservador de estudio en los primeros 20 minutos"),
                                correlationGroup = "GOALS_1H",
                                hasIndividualEvidence = true
                            ),
                            projectedValue = proj1HTotal,
                            lineValue = line,
                            direction = Direction.OVER
                        )
                    } else {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.GOALS,
                                marketName = "Goles 1er tiempo",
                                selection = "Menos de $line (1T)",
                                modelProbability = pUnder1H,
                                fairOdds = 1.0 / pUnder1H,
                                confidence = goalConf,
                                methodology = "Poisson segmentado de 1ra mitad (factor ritmo inicial 44%)",
                                statisticalDrivers = listOf("Proyección 1er tiempo: ${formatRate(proj1HTotal)} goles"),
                                mainRisks = listOf("Gol temprano por error defensivo o transición rápida"),
                                correlationGroup = "GOALS_1H",
                                hasIndividualEvidence = true
                            ),
                            projectedValue = proj1HTotal,
                            lineValue = line,
                            direction = Direction.UNDER
                        )
                    }
                }

                if (hg == 0 && rem1HH >= 0.45) {
                    val pH1T = (1.0 - exp(-rem1HH)).coerceIn(0.05, 0.90)
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.GOALS,
                            marketName = "Gol ${match.homeShortName} (1T)",
                            selection = "Más de 0.5 (1T)",
                            modelProbability = pH1T,
                            fairOdds = 1.0 / pH1T,
                            confidence = goalConf,
                            methodology = "Poisson 1er tiempo por equipo",
                            statisticalDrivers = listOf("Gol esperado Local en 1T: ${formatRate(rem1HH)}"),
                            mainRisks = listOf("Planteamiento defensivo visitante en el primer acto"),
                            correlationGroup = "HOME_GOALS_1H",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = rem1HH,
                        lineValue = 0.5,
                        direction = Direction.OVER
                    )
                }
                if (ag == 0 && rem1HA >= 0.45) {
                    val pA1T = (1.0 - exp(-rem1HA)).coerceIn(0.05, 0.90)
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.GOALS,
                            marketName = "Gol ${match.awayShortName} (1T)",
                            selection = "Más de 0.5 (1T)",
                            modelProbability = pA1T,
                            fairOdds = 1.0 / pA1T,
                            confidence = goalConf,
                            methodology = "Poisson 1er tiempo por equipo",
                            statisticalDrivers = listOf("Gol esperado Visitante en 1T: ${formatRate(rem1HA)}"),
                            mainRisks = listOf("Control territorial inicial del equipo local"),
                            correlationGroup = "AWAY_GOALS_1H",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = rem1HA,
                        lineValue = 0.5,
                        direction = Direction.OVER
                    )
                }
            }

            // Resultado: 1X2, Empate no apuesta (DNB), Doble Oportunidad (solo si hay ventaja real >= 14 pp)
            val (pHome, pDraw, pAway) = computeDixonColes1x2(hg, ag, expRemH, expRemA)
            val outcomeDrivers = listOf(
                "Modelo Dixon-Coles → 1: ${(pHome * 100).roundToInt()}% • X: ${(pDraw * 100).roundToInt()}% • 2: ${(pAway * 100).roundToInt()}%"
            ) + goalDrivers.take(1)

            markets += enrichMarketFields(
                base = MarketAnalysis(
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = compName,
                    category = MarketCategory.OTHER,
                    marketName = "Resultado del partido (1X2)",
                    selection = "${match.homeShortName} (1)",
                    modelProbability = pHome,
                    fairOdds = 1.0 / pHome.coerceAtLeast(0.02),
                    realDecimalOdds = match.odds?.homeWin,
                    confidence = goalConf,
                    methodology = "Matriz Poisson-Dixon-Coles (0..8 goles)",
                    statisticalDrivers = outcomeDrivers,
                    mainRisks = listOf("Empate tardío o falta de contundencia en el área"),
                    correlationGroup = "HOME_OUTCOME",
                    hasIndividualEvidence = true
                ),
                projectedValue = pHome,
                lineValue = null,
                direction = Direction.OUTCOME
            )
            markets += enrichMarketFields(
                base = MarketAnalysis(
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = compName,
                    category = MarketCategory.OTHER,
                    marketName = "Resultado del partido (1X2)",
                    selection = "Empate (X)",
                    modelProbability = pDraw,
                    fairOdds = 1.0 / pDraw.coerceAtLeast(0.02),
                    realDecimalOdds = match.odds?.draw,
                    confidence = goalConf,
                    methodology = "Matriz Poisson-Dixon-Coles (0..8 goles)",
                    statisticalDrivers = outcomeDrivers,
                    mainRisks = listOf("Desequilibrio individual en tramo final"),
                    correlationGroup = "DRAW_OUTCOME",
                    hasIndividualEvidence = true
                ),
                projectedValue = pDraw,
                lineValue = null,
                direction = Direction.OUTCOME
            )
            markets += enrichMarketFields(
                base = MarketAnalysis(
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = compName,
                    category = MarketCategory.OTHER,
                    marketName = "Resultado del partido (1X2)",
                    selection = "${match.awayShortName} (2)",
                    modelProbability = pAway,
                    fairOdds = 1.0 / pAway.coerceAtLeast(0.02),
                    realDecimalOdds = match.odds?.awayWin,
                    confidence = goalConf,
                    methodology = "Matriz Poisson-Dixon-Coles (0..8 goles)",
                    statisticalDrivers = outcomeDrivers,
                    mainRisks = listOf("Empuje local y factor estadio"),
                    correlationGroup = "AWAY_OUTCOME",
                    hasIndividualEvidence = true
                ),
                projectedValue = pAway,
                lineValue = null,
                direction = Direction.OUTCOME
            )

            val sparseCupSample = !isLive && minHistSample in 1..4
            val bookieFavorsAway = (match.odds?.awayWin ?: 99.0) < 1.85
            val bookieFavorsHome = (match.odds?.homeWin ?: 99.0) < 1.85
            val pDnbHome = (pHome / (pHome + pAway).coerceAtLeast(1e-6)).coerceIn(0.04, 0.94)
            val pDnbAway = (pAway / (pHome + pAway).coerceAtLeast(1e-6)).coerceIn(0.04, 0.94)
            if (pHome - pAway >= 0.08 && !(sparseCupSample && bookieFavorsAway)) {
                markets += enrichMarketFields(
                    base = MarketAnalysis(
                        matchId = match.id,
                        matchTitle = matchTitle,
                        competitionName = compName,
                        category = MarketCategory.OTHER,
                        marketName = "Empate no apuesta (DNB)",
                        selection = "${match.homeShortName} (DNB)",
                        modelProbability = pDnbHome,
                        fairOdds = 1.0 / pDnbHome,
                        confidence = goalConf,
                        methodology = "Probabilidad condicional sin empate P(1)/(P(1)+P(2))",
                        statisticalDrivers = outcomeDrivers,
                        mainRisks = listOf("Empate devuelve la apuesta; derrota local anula el pick"),
                        correlationGroup = "HOME_OUTCOME",
                        hasIndividualEvidence = true
                    ),
                    projectedValue = pDnbHome,
                    lineValue = null,
                    direction = Direction.OUTCOME
                )
            }
            if (pAway - pHome >= 0.08 && !(sparseCupSample && bookieFavorsHome)) {
                markets += enrichMarketFields(
                    base = MarketAnalysis(
                        matchId = match.id,
                        matchTitle = matchTitle,
                        competitionName = compName,
                        category = MarketCategory.OTHER,
                        marketName = "Empate no apuesta (DNB)",
                        selection = "${match.awayShortName} (DNB)",
                        modelProbability = pDnbAway,
                        fairOdds = 1.0 / pDnbAway,
                        confidence = goalConf,
                        methodology = "Probabilidad condicional sin empate P(2)/(P(1)+P(2))",
                        statisticalDrivers = outcomeDrivers,
                        mainRisks = listOf("Empate devuelve la apuesta; reacción local anula el pick"),
                        correlationGroup = "AWAY_OUTCOME",
                        hasIndividualEvidence = true
                    ),
                    projectedValue = pDnbAway,
                    lineValue = null,
                    direction = Direction.OUTCOME
                )
            }

            // Solo emitimos Doble Oportunidad si hay diferencial claro >= 14 pp
            val p1X = (pHome + pDraw).coerceIn(0.05, 0.94)
            val pX2 = (pDraw + pAway).coerceIn(0.05, 0.94)
            if (pHome - pAway >= 0.14 && !(sparseCupSample && bookieFavorsAway)) {
                markets += enrichMarketFields(
                    base = MarketAnalysis(
                        matchId = match.id,
                        matchTitle = matchTitle,
                        competitionName = compName,
                        category = MarketCategory.OTHER,
                        marketName = "Doble oportunidad",
                        selection = "1X (${match.homeShortName} o Empate)",
                        modelProbability = p1X,
                        fairOdds = 1.0 / p1X,
                        confidence = goalConf,
                        methodology = "Suma matriz Dixon-Coles P(Local)+P(Empate) con superioridad local verificada",
                        statisticalDrivers = outcomeDrivers,
                        mainRisks = listOf("Victoria visitante por efectividad en contragolpes"),
                        correlationGroup = "HOME_OUTCOME",
                        hasIndividualEvidence = true
                    ),
                    projectedValue = p1X,
                    lineValue = null,
                    direction = Direction.OUTCOME
                )
            }
            if (pAway - pHome >= 0.14 && !(sparseCupSample && bookieFavorsHome)) {
                markets += enrichMarketFields(
                    base = MarketAnalysis(
                        matchId = match.id,
                        matchTitle = matchTitle,
                        competitionName = compName,
                        category = MarketCategory.OTHER,
                        marketName = "Doble oportunidad",
                        selection = "X2 (Empate o ${match.awayShortName})",
                        modelProbability = pX2,
                        fairOdds = 1.0 / pX2,
                        confidence = goalConf,
                        methodology = "Suma matriz Dixon-Coles P(Empate)+P(Visitante) con superioridad visitante verificada",
                        statisticalDrivers = outcomeDrivers,
                        mainRisks = listOf("Remontada local por balón parado o expulsión"),
                        correlationGroup = "AWAY_OUTCOME",
                        hasIndividualEvidence = true
                    ),
                    projectedValue = pX2,
                    lineValue = null,
                    direction = Direction.OUTCOME
                )
            }
        }

        // =====================================================================
        // 2. CÓRNERS (Binomial Negativa / Gamma-Poisson; sin valores genéricos)
        // =====================================================================
        val hasLiveCorners = isLive && elapsed >= 6.0 && hCor != null && aCor != null
        val hasHistCorners = homeHistory?.avgCorners != null && awayHistory?.avgCorners != null

        if (hasLiveCorners || hasHistCorners) {
            val curCorH = hCor ?: 0
            val curCorA = aCor ?: 0
            val curCorTotal = curCorH + curCorA
            val histHCor = homeHistory?.avgCorners
            val histACor = awayHistory?.avgCorners
            val wCorLive = if (hasLiveCorners) (if (hasHistCorners) elapsed / (elapsed + 26.0) else 1.0) else 0.0

            val urgH = if (isLive && elapsed >= 55.0 && hg < ag && (ag - hg) <= 2) 1.16 else 1.0
            val urgA = if (isLive && elapsed >= 55.0 && ag < hg && (hg - ag) <= 2) 1.16 else 1.0
            val liveHCor90 = if (hasLiveCorners) ((curCorH + 0.15) / elapsed) * 90.0 * urgH else 0.0
            val liveACor90 = if (hasLiveCorners) ((curCorA + 0.15) / elapsed) * 90.0 * urgA else 0.0

            val rateH90 = when {
                histHCor != null && hasLiveCorners -> (1.0 - wCorLive) * histHCor + wCorLive * liveHCor90
                hasLiveCorners -> liveHCor90
                else -> histHCor ?: 0.0
            }
            val rateA90 = when {
                histACor != null && hasLiveCorners -> (1.0 - wCorLive) * histACor + wCorLive * liveACor90
                hasLiveCorners -> liveACor90
                else -> histACor ?: 0.0
            }

            val expRemCorH = rateH90 * (remaining / 90.0)
            val expRemCorA = rateA90 * (remaining / 90.0)
            val expRemCorTotal = max(0.1, expRemCorH + expRemCorA)
            val projCorTotal = curCorTotal + expRemCorTotal
            val projCorH = curCorH + expRemCorH
            val projCorA = curCorA + expRemCorA

            val cornerConf = when {
                (hasLiveCorners && elapsed >= 20.0) || (hasHistCorners && !isLive) -> ConfidenceLevel.ALTA
                (hasLiveCorners && elapsed >= 10.0) || hasHistCorners -> ConfidenceLevel.MEDIA
                else -> ConfidenceLevel.BAJA
            }

            val cornerDrivers = buildList {
                add(
                    if (hasLiveCorners) {
                        "Córners en vivo: $curCorH ${match.homeShortName} / $curCorA ${match.awayShortName} (${elapsed.toInt()}')"
                    } else {
                        "Promedio histórico de córners: ${formatRate(histHCor ?: 0.0)} vs ${formatRate(histACor ?: 0.0)}"
                    }
                )
                add("Proyección Gamma-Poisson: ${formatRate(projCorTotal)} córners totales (${formatRate(projCorH)} - ${formatRate(projCorA)})")
                if (hPoss != null && aPoss != null) add("Posesión territorial: $hPoss% vs $aPoss%")
            }
            val cornerRisks = listOf(
                "Ventaja amplia en el marcador reduce la presión por bandas",
                "Alta sobredispersión natural en rachas de saques de esquina"
            )

            listOf(5.5, 6.5, 7.5, 8.5, 9.5, 10.5, 11.5, 12.5).forEach { line ->
                val needed = (ceil(line).toInt() - curCorTotal).coerceAtLeast(0)
                if (needed == 0) return@forEach
                val pOver = negBinAtLeastK(expRemCorTotal, 0.14, needed).coerceIn(0.03, 0.94)
                val pUnder = (1.0 - pOver).coerceIn(0.03, 0.94)
                val realOverOdds = if (line == 9.5) match.odds?.cornersOver95 else null
                val realUnderOdds = if (line == 9.5) match.odds?.cornersUnder95 else null

                if (projCorTotal >= line - 0.1 || (realOverOdds != null && pOver > MIN_HIT_PROBABILITY)) {
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.CORNERS,
                            marketName = "Total de córners",
                            selection = "Más de $line",
                            modelProbability = pOver,
                            fairOdds = 1.0 / pOver,
                            realDecimalOdds = realOverOdds,
                            confidence = cornerConf,
                            methodology = "Binomial Negativa de córners (proyección=${formatRate(projCorTotal)}, k=0.14)",
                            statisticalDrivers = cornerDrivers,
                            mainRisks = cornerRisks,
                            correlationGroup = "CORNERS_TOTAL",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = projCorTotal,
                        lineValue = line,
                        direction = Direction.OVER
                    )
                }

                if (projCorTotal <= line + 0.1 || (realUnderOdds != null && pUnder > MIN_HIT_PROBABILITY)) {
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.CORNERS,
                            marketName = "Total de córners",
                            selection = "Menos de $line",
                            modelProbability = pUnder,
                            fairOdds = 1.0 / pUnder,
                            realDecimalOdds = realUnderOdds,
                            confidence = cornerConf,
                            methodology = "Binomial Negativa de córners (proyección=${formatRate(projCorTotal)}, k=0.14)",
                            statisticalDrivers = cornerDrivers,
                            mainRisks = cornerRisks,
                            correlationGroup = "CORNERS_TOTAL",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = projCorTotal,
                        lineValue = line,
                        direction = Direction.UNDER
                    )
                }
            }

            // Córners por equipo
            data class TeamCornerSpec(
                val label: String,
                val cur: Int,
                val expRem: Double,
                val proj: Double,
                val lines: List<Double>,
                val grp: String
            )
            listOf(
                TeamCornerSpec(match.homeShortName, curCorH, expRemCorH, projCorH, listOf(3.5, 4.5, 5.5, 6.5), "HOME_CORNERS"),
                TeamCornerSpec(match.awayShortName, curCorA, expRemCorA, projCorA, listOf(2.5, 3.5, 4.5, 5.5), "AWAY_CORNERS")
            ).forEach { spec ->
                spec.lines.forEach { line ->
                    val needed = (ceil(line).toInt() - spec.cur).coerceAtLeast(0)
                    if (needed == 0) return@forEach
                    val pOver = negBinAtLeastK(max(0.05, spec.expRem), 0.15, needed).coerceIn(0.04, 0.94)
                    val pUnder = (1.0 - pOver).coerceIn(0.04, 0.94)
                    if (spec.proj >= line) {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.CORNERS,
                                marketName = "Córners ${spec.label}",
                                selection = "Más de $line",
                                modelProbability = pOver,
                                fairOdds = 1.0 / pOver,
                                confidence = cornerConf,
                                methodology = "Binomial Negativa por equipo",
                                statisticalDrivers = listOf("Córners ${spec.label}: ${spec.cur} actual • Proyección: ${formatRate(spec.proj)}"),
                                mainRisks = cornerRisks,
                                correlationGroup = spec.grp,
                                hasIndividualEvidence = true
                            ),
                            projectedValue = spec.proj,
                            lineValue = line,
                            direction = Direction.OVER
                        )
                    } else {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.CORNERS,
                                marketName = "Córners ${spec.label}",
                                selection = "Menos de $line",
                                modelProbability = pUnder,
                                fairOdds = 1.0 / pUnder,
                                confidence = cornerConf,
                                methodology = "Binomial Negativa por equipo",
                                statisticalDrivers = listOf("Córners ${spec.label}: ${spec.cur} actual • Proyección: ${formatRate(spec.proj)}"),
                                mainRisks = cornerRisks,
                                correlationGroup = spec.grp,
                                hasIndividualEvidence = true
                            ),
                            projectedValue = spec.proj,
                            lineValue = line,
                            direction = Direction.UNDER
                        )
                    }
                }
            }

            // Córners 1er tiempo
            if (!isLive || elapsed < 44.0) {
                val cur1H = (match.statsHome.cornersFirstHalf ?: if (elapsed <= 45.0) curCorH else 0) +
                    (match.statsAway.cornersFirstHalf ?: if (elapsed <= 45.0) curCorA else 0)
                val h1Rate = homeHistory?.avgCornersFirstHalf ?: (rateH90 * 0.46)
                val a1Rate = awayHistory?.avgCornersFirstHalf ?: (rateA90 * 0.46)
                val expRem1HC = if (isLive) max(0.08, (cur1H / max(6.0, elapsed)) * firstHalfRemaining) else (h1Rate + a1Rate)
                val proj1HC = cur1H + expRem1HC

                listOf(3.5, 4.5, 5.5).forEach { line ->
                    val needed = (ceil(line).toInt() - cur1H).coerceAtLeast(0)
                    if (needed == 0) return@forEach
                    val pOver = negBinAtLeastK(expRem1HC, 0.14, needed).coerceIn(0.04, 0.93)
                    val pUnder = (1.0 - pOver).coerceIn(0.04, 0.93)
                    if (proj1HC >= line) {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.CORNERS,
                                marketName = "Córners 1er tiempo",
                                selection = "Más de $line (1T)",
                                modelProbability = pOver,
                                fairOdds = 1.0 / pOver,
                                confidence = cornerConf,
                                methodology = "Binomial Negativa segmentada 1er tiempo",
                                statisticalDrivers = listOf("Córners 1T actuales: $cur1H • Proyección 1T: ${formatRate(proj1HC)}"),
                                mainRisks = cornerRisks,
                                correlationGroup = "CORNERS_1H",
                                hasIndividualEvidence = true
                            ),
                            projectedValue = proj1HC,
                            lineValue = line,
                            direction = Direction.OVER
                        )
                    } else {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.CORNERS,
                                marketName = "Córners 1er tiempo",
                                selection = "Menos de $line (1T)",
                                modelProbability = pUnder,
                                fairOdds = 1.0 / pUnder,
                                confidence = cornerConf,
                                methodology = "Binomial Negativa segmentada 1er tiempo",
                                statisticalDrivers = listOf("Córners 1T actuales: $cur1H • Proyección 1T: ${formatRate(proj1HC)}"),
                                mainRisks = cornerRisks,
                                correlationGroup = "CORNERS_1H",
                                hasIndividualEvidence = true
                            ),
                            projectedValue = proj1HC,
                            lineValue = line,
                            direction = Direction.UNDER
                        )
                    }
                }
            }
        }

        // =====================================================================
        // 3. REMATES TOTALES Y A PUERTA (Binomial Negativa; sin líneas fijas)
        // =====================================================================
        val hasLiveShots = isLive && elapsed >= 6.0 && hShots != null && aShots != null
        val hasHistShots = homeHistory?.avgShots != null && awayHistory?.avgShots != null

        if (hasLiveShots || hasHistShots) {
            val curSH = hShots ?: 0
            val curSA = aShots ?: 0
            val curSTotal = curSH + curSA
            val histSH = homeHistory?.avgShots
            val histSA = awayHistory?.avgShots
            val wSLive = if (hasLiveShots) (if (hasHistShots) elapsed / (elapsed + 24.0) else 1.0) else 0.0

            val rateSH90 = when {
                histSH != null && hasLiveShots -> (1.0 - wSLive) * histSH + wSLive * ((curSH / elapsed) * 90.0)
                hasLiveShots -> (curSH / elapsed) * 90.0
                else -> histSH ?: 0.0
            }
            val rateSA90 = when {
                histSA != null && hasLiveShots -> (1.0 - wSLive) * histSA + wSLive * ((curSA / elapsed) * 90.0)
                hasLiveShots -> (curSA / elapsed) * 90.0
                else -> histSA ?: 0.0
            }

            val expRemSH = max(0.2, rateSH90 * (remaining / 90.0))
            val expRemSA = max(0.2, rateSA90 * (remaining / 90.0))
            val expRemSTotal = expRemSH + expRemSA
            val projSTotal = curSTotal + expRemSTotal
            val projSH = curSH + expRemSH
            val projSA = curSA + expRemSA

            val shotsConf = when {
                (hasLiveShots && elapsed >= 16.0) || (hasHistShots && !isLive) -> ConfidenceLevel.ALTA
                (hasLiveShots && elapsed >= 8.0) || hasHistShots -> ConfidenceLevel.MEDIA
                else -> ConfidenceLevel.BAJA
            }
            val shotDrivers = listOf(
                if (hasLiveShots) {
                    "Remates reales en vivo: $curSH ${match.homeShortName} / $curSA ${match.awayShortName} (${elapsed.toInt()}')"
                } else {
                    "Promedio histórico de remates: ${formatRate(histSH ?: 0.0)} vs ${formatRate(histSA ?: 0.0)}"
                },
                "Proyección final de volumen ofensivo: ${formatRate(projSTotal)} remates"
            )
            val shotRisks = listOf("Bloque defensivo bajo si el favorito toma ventaja cómoda")

            listOf(16.5, 18.5, 20.5, 22.5, 24.5, 26.5, 28.5).forEach { line ->
                val needed = (ceil(line).toInt() - curSTotal).coerceAtLeast(0)
                if (needed == 0) return@forEach
                val pOver = negBinAtLeastK(expRemSTotal, 0.09, needed).coerceIn(0.03, 0.94)
                val pUnder = (1.0 - pOver).coerceIn(0.03, 0.94)
                if (projSTotal >= line) {
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.SHOTS,
                            marketName = "Remates totales",
                            selection = "Más de $line",
                            modelProbability = pOver,
                            fairOdds = 1.0 / pOver,
                            confidence = shotsConf,
                            methodology = "Binomial Negativa de volumen ofensivo (proyección=${formatRate(projSTotal)})",
                            statisticalDrivers = shotDrivers,
                            mainRisks = shotRisks,
                            correlationGroup = "SHOTS_TOTAL",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = projSTotal,
                        lineValue = line,
                        direction = Direction.OVER
                    )
                } else {
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.SHOTS,
                            marketName = "Remates totales",
                            selection = "Menos de $line",
                            modelProbability = pUnder,
                            fairOdds = 1.0 / pUnder,
                            confidence = shotsConf,
                            methodology = "Binomial Negativa de volumen ofensivo (proyección=${formatRate(projSTotal)})",
                            statisticalDrivers = shotDrivers,
                            mainRisks = shotRisks,
                            correlationGroup = "SHOTS_TOTAL",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = projSTotal,
                        lineValue = line,
                        direction = Direction.UNDER
                    )
                }
            }

            data class TeamShotSpec(val label: String, val cur: Int, val expRem: Double, val proj: Double, val lines: List<Double>, val grp: String)
            listOf(
                TeamShotSpec(match.homeShortName, curSH, expRemSH, projSH, listOf(8.5, 10.5, 12.5, 14.5), "HOME_SHOTS"),
                TeamShotSpec(match.awayShortName, curSA, expRemSA, projSA, listOf(6.5, 8.5, 10.5, 12.5), "AWAY_SHOTS")
            ).forEach { spec ->
                spec.lines.forEach { line ->
                    val needed = (ceil(line).toInt() - spec.cur).coerceAtLeast(0)
                    if (needed == 0) return@forEach
                    val pOver = negBinAtLeastK(spec.expRem, 0.10, needed).coerceIn(0.04, 0.94)
                    val pUnder = (1.0 - pOver).coerceIn(0.04, 0.94)
                    if (spec.proj >= line) {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.SHOTS,
                                marketName = "Remates ${spec.label}",
                                selection = "Más de $line",
                                modelProbability = pOver,
                                fairOdds = 1.0 / pOver,
                                confidence = shotsConf,
                                methodology = "Binomial Negativa de remates por equipo",
                                statisticalDrivers = listOf("Remates ${spec.label}: ${spec.cur} actual • Proyección: ${formatRate(spec.proj)}"),
                                mainRisks = shotRisks,
                                correlationGroup = spec.grp,
                                hasIndividualEvidence = true
                            ),
                            projectedValue = spec.proj,
                            lineValue = line,
                            direction = Direction.OVER
                        )
                    } else {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.SHOTS,
                                marketName = "Remates ${spec.label}",
                                selection = "Menos de $line",
                                modelProbability = pUnder,
                                fairOdds = 1.0 / pUnder,
                                confidence = shotsConf,
                                methodology = "Binomial Negativa de remates por equipo",
                                statisticalDrivers = listOf("Remates ${spec.label}: ${spec.cur} actual • Proyección: ${formatRate(spec.proj)}"),
                                mainRisks = shotRisks,
                                correlationGroup = spec.grp,
                                hasIndividualEvidence = true
                            ),
                            projectedValue = spec.proj,
                            lineValue = line,
                            direction = Direction.UNDER
                        )
                    }
                }
            }
        }

        val hasLiveSot = isLive && elapsed >= 6.0 && hSot != null && aSot != null
        val hasHistSot = homeHistory?.avgShotsOnTarget != null && awayHistory?.avgShotsOnTarget != null

        if (hasLiveSot || hasHistSot) {
            val curSotH = hSot ?: 0
            val curSotA = aSot ?: 0
            val curSotTotal = curSotH + curSotA
            val histSotH = homeHistory?.avgShotsOnTarget
            val histSotA = awayHistory?.avgShotsOnTarget
            val wSot = if (hasLiveSot) (if (hasHistSot) elapsed / (elapsed + 24.0) else 1.0) else 0.0

            val rateSotH90 = when {
                histSotH != null && hasLiveSot -> (1.0 - wSot) * histSotH + wSot * ((curSotH / elapsed) * 90.0)
                hasLiveSot -> (curSotH / elapsed) * 90.0
                else -> histSotH ?: 0.0
            }
            val rateSotA90 = when {
                histSotA != null && hasLiveSot -> (1.0 - wSot) * histSotA + wSot * ((curSotA / elapsed) * 90.0)
                hasLiveSot -> (curSotA / elapsed) * 90.0
                else -> histSotA ?: 0.0
            }

            val expRemSotH = max(0.1, rateSotH90 * (remaining / 90.0))
            val expRemSotA = max(0.1, rateSotA90 * (remaining / 90.0))
            val expRemSotTotal = expRemSotH + expRemSotA
            val projSotTotal = curSotTotal + expRemSotTotal
            val projSotH = curSotH + expRemSotH
            val projSotA = curSotA + expRemSotA

            val sotConf = when {
                (hasLiveSot && elapsed >= 16.0) || (hasHistSot && !isLive) -> ConfidenceLevel.ALTA
                (hasLiveSot && elapsed >= 8.0) || hasHistSot -> ConfidenceLevel.MEDIA
                else -> ConfidenceLevel.BAJA
            }

            listOf(5.5, 6.5, 7.5, 8.5, 9.5, 10.5, 11.5).forEach { line ->
                val needed = (ceil(line).toInt() - curSotTotal).coerceAtLeast(0)
                if (needed == 0) return@forEach
                val pOver = negBinAtLeastK(expRemSotTotal, 0.11, needed).coerceIn(0.04, 0.94)
                val pUnder = (1.0 - pOver).coerceIn(0.04, 0.94)
                if (projSotTotal >= line) {
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.SHOTS,
                            marketName = "Remates a puerta",
                            selection = "Más de $line",
                            modelProbability = pOver,
                            fairOdds = 1.0 / pOver,
                            confidence = sotConf,
                            methodology = "Binomial Negativa de remates entre los tres palos (proy=${formatRate(projSotTotal)})",
                            statisticalDrivers = listOf(
                                "A puerta actuales: $curSotH Local / $curSotA Visitante",
                                "Proyección final: ${formatRate(projSotTotal)} a puerta"
                            ),
                            mainRisks = listOf("Baja eficacia de puntería o remates bloqueados en bloque medio"),
                            correlationGroup = "SOT_TOTAL",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = projSotTotal,
                        lineValue = line,
                        direction = Direction.OVER
                    )
                } else {
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.SHOTS,
                            marketName = "Remates a puerta",
                            selection = "Menos de $line",
                            modelProbability = pUnder,
                            fairOdds = 1.0 / pUnder,
                            confidence = sotConf,
                            methodology = "Binomial Negativa de remates entre los tres palos (proy=${formatRate(projSotTotal)})",
                            statisticalDrivers = listOf(
                                "A puerta actuales: $curSotH Local / $curSotA Visitante",
                                "Proyección final: ${formatRate(projSotTotal)} a puerta"
                            ),
                            mainRisks = listOf("Cambios ofensivos en el último tercio"),
                            correlationGroup = "SOT_TOTAL",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = projSotTotal,
                        lineValue = line,
                        direction = Direction.UNDER
                    )
                }
            }

            data class TeamSotSpec(val label: String, val cur: Int, val expRem: Double, val proj: Double, val grp: String)
            listOf(
                TeamSotSpec(match.homeShortName, curSotH, expRemSotH, projSotH, "HOME_SOT"),
                TeamSotSpec(match.awayShortName, curSotA, expRemSotA, projSotA, "AWAY_SOT")
            ).forEach { spec ->
                listOf(2.5, 3.5, 4.5, 5.5).forEach { line ->
                    val needed = (ceil(line).toInt() - spec.cur).coerceAtLeast(0)
                    if (needed == 0) return@forEach
                    val pOver = negBinAtLeastK(spec.expRem, 0.12, needed).coerceIn(0.04, 0.93)
                    val pUnder = (1.0 - pOver).coerceIn(0.04, 0.93)
                    if (spec.proj >= line) {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.SHOTS,
                                marketName = "Remates a puerta ${spec.label}",
                                selection = "Más de $line",
                                modelProbability = pOver,
                                fairOdds = 1.0 / pOver,
                                confidence = sotConf,
                                methodology = "Binomial Negativa de precisión a puerta por equipo",
                                statisticalDrivers = listOf("A puerta ${spec.label}: ${spec.cur} • Proyección: ${formatRate(spec.proj)}"),
                                mainRisks = listOf("Rotación o repliegue tras adelantarse"),
                                correlationGroup = spec.grp,
                                hasIndividualEvidence = true
                            ),
                            projectedValue = spec.proj,
                            lineValue = line,
                            direction = Direction.OVER
                        )
                    } else {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.SHOTS,
                                marketName = "Remates a puerta ${spec.label}",
                                selection = "Menos de $line",
                                modelProbability = pUnder,
                                fairOdds = 1.0 / pUnder,
                                confidence = sotConf,
                                methodology = "Binomial Negativa de precisión a puerta por equipo",
                                statisticalDrivers = listOf("A puerta ${spec.label}: ${spec.cur} • Proyección: ${formatRate(spec.proj)}"),
                                mainRisks = listOf("Aumento de disparos lejanos por urgencia de marcador"),
                                correlationGroup = spec.grp,
                                hasIndividualEvidence = true
                            ),
                            projectedValue = spec.proj,
                            lineValue = line,
                            direction = Direction.UNDER
                        )
                    }
                }
            }
        }

        // =====================================================================
        // 4. TARJETAS & DISCIPLINA (Faltas reales + Árbitro + Tensión marcador)
        // =====================================================================
        val hasLiveCardStats = isLive && elapsed >= 10.0 &&
            match.statsHome.yellowCards != null &&
            match.statsAway.yellowCards != null &&
            match.statsHome.fouls != null &&
            match.statsAway.fouls != null
        val hasHistCardStats = homeHistory?.avgCards != null && awayHistory?.avgCards != null

        if (hasLiveCardStats || hasHistCardStats) {
            val hY = match.statsHome.yellowCards ?: 0
            val aY = match.statsAway.yellowCards ?: 0
            val hR = match.statsHome.redCards ?: 0
            val aR = match.statsAway.redCards ?: 0
            val curCardsH = hY + hR
            val curCardsA = aY + aR
            val curCards = curCardsH + curCardsA
            val foulsH = match.statsHome.fouls ?: 0
            val foulsA = match.statsAway.fouls ?: 0

            val tightnessBonus = if (abs(hg - ag) <= 1) 1.15 else 0.84
            val koCardBonus = if (match.isKnockout) 1.10 else 1.0
            val refMult = match.referee?.avgCardsPerMatch?.let { (it / 4.2).coerceIn(0.75, 1.35) } ?: 1.0

            val liveRateH90 = if (hasLiveCardStats) {
                ((curCardsH * 0.55 + 0.45 * (foulsH * 0.14 * refMult)) / elapsed) * 90.0 * tightnessBonus * koCardBonus
            } else 0.0
            val liveRateA90 = if (hasLiveCardStats) {
                ((curCardsA * 0.55 + 0.45 * (foulsA * 0.14 * refMult)) / elapsed) * 90.0 * tightnessBonus * koCardBonus
            } else 0.0

            val wCards = if (hasLiveCardStats) (if (hasHistCardStats) elapsed / (elapsed + 25.0) else 1.0) else 0.0
            val rateCH90 = when {
                homeHistory?.avgCards != null && hasLiveCardStats -> (1.0 - wCards) * homeHistory.avgCards + wCards * liveRateH90
                hasLiveCardStats -> liveRateH90
                else -> homeHistory?.avgCards ?: 0.0
            }
            val rateCA90 = when {
                awayHistory?.avgCards != null && hasLiveCardStats -> (1.0 - wCards) * awayHistory.avgCards + wCards * liveRateA90
                hasLiveCardStats -> liveRateA90
                else -> awayHistory?.avgCards ?: 0.0
            }

            val expRemCH = max(0.08, rateCH90 * (remaining / 90.0))
            val expRemCA = max(0.08, rateCA90 * (remaining / 90.0))
            val expRemCTotal = expRemCH + expRemCA
            val projCTotal = curCards + expRemCTotal
            val projCH = curCardsH + expRemCH
            val projCA = curCardsA + expRemCA

            val cardsConf = when {
                (hasLiveCardStats && elapsed >= 20.0) || (hasHistCardStats && !isLive) -> ConfidenceLevel.ALTA
                hasLiveCardStats || hasHistCardStats -> ConfidenceLevel.MEDIA
                else -> ConfidenceLevel.BAJA
            }

            val cardDrivers = listOf(
                if (hasLiveCardStats) {
                    "Tarjetas $curCards (${hY + aY}A/${hR + aR}R) • Faltas $foulsH-$foulsA (${elapsed.toInt()}')"
                } else {
                    "Promedio disciplinario histórico: ${formatRate(homeHistory?.avgCards ?: 0.0)} + ${formatRate(awayHistory?.avgCards ?: 0.0)}"
                },
                "Proyección disciplinaria: ${formatRate(projCTotal)} tarjetas" +
                    (match.referee?.let { " • Árbitro: ${it.name}" } ?: "")
            )
            val cardRisks = listOf("Criterio arbitral permisivo o resolución temprana del marcador")

            listOf(2.5, 3.5, 4.5, 5.5, 6.5, 7.5, 8.5).forEach { line ->
                val needed = (ceil(line).toInt() - curCards).coerceAtLeast(0)
                if (needed == 0) return@forEach
                val pOver = negBinAtLeastK(expRemCTotal, 0.16, needed).coerceIn(0.04, 0.94)
                val pUnder = (1.0 - pOver).coerceIn(0.04, 0.94)
                if (projCTotal >= line) {
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.CARDS,
                            marketName = "Total de tarjetas",
                            selection = "Más de $line",
                            modelProbability = pOver,
                            fairOdds = 1.0 / pOver,
                            confidence = cardsConf,
                            methodology = "Modelo disciplinario por faltas, tensión del marcador y árbitro",
                            statisticalDrivers = cardDrivers,
                            mainRisks = cardRisks,
                            correlationGroup = "CARDS_TOTAL",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = projCTotal,
                        lineValue = line,
                        direction = Direction.OVER
                    )
                } else {
                    markets += enrichMarketFields(
                        base = MarketAnalysis(
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = MarketCategory.CARDS,
                            marketName = "Total de tarjetas",
                            selection = "Menos de $line",
                            modelProbability = pUnder,
                            fairOdds = 1.0 / pUnder,
                            confidence = cardsConf,
                            methodology = "Modelo disciplinario por faltas, tensión del marcador y árbitro",
                            statisticalDrivers = cardDrivers,
                            mainRisks = cardRisks,
                            correlationGroup = "CARDS_TOTAL",
                            hasIndividualEvidence = true
                        ),
                        projectedValue = projCTotal,
                        lineValue = line,
                        direction = Direction.UNDER
                    )
                }
            }

            data class TeamCardSpec(val label: String, val cur: Int, val expRem: Double, val proj: Double, val grp: String)
            listOf(
                TeamCardSpec(match.homeShortName, curCardsH, expRemCH, projCH, "HOME_CARDS"),
                TeamCardSpec(match.awayShortName, curCardsA, expRemCA, projCA, "AWAY_CARDS")
            ).forEach { spec ->
                listOf(1.5, 2.5, 3.5).forEach { line ->
                    val needed = (ceil(line).toInt() - spec.cur).coerceAtLeast(0)
                    if (needed == 0) return@forEach
                    val pOver = negBinAtLeastK(spec.expRem, 0.16, needed).coerceIn(0.04, 0.93)
                    val pUnder = (1.0 - pOver).coerceIn(0.04, 0.93)
                    if (spec.proj >= line) {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.CARDS,
                                marketName = "Tarjetas ${spec.label}",
                                selection = "Más de $line",
                                modelProbability = pOver,
                                fairOdds = 1.0 / pOver,
                                confidence = cardsConf,
                                methodology = "Modelo disciplinario individual por equipo",
                                statisticalDrivers = listOf("Tarjetas ${spec.label}: ${spec.cur} actual • Proyección: ${formatRate(spec.proj)}"),
                                mainRisks = cardRisks,
                                correlationGroup = spec.grp,
                                hasIndividualEvidence = true
                            ),
                            projectedValue = spec.proj,
                            lineValue = line,
                            direction = Direction.OVER
                        )
                    } else {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.CARDS,
                                marketName = "Tarjetas ${spec.label}",
                                selection = "Menos de $line",
                                modelProbability = pUnder,
                                fairOdds = 1.0 / pUnder,
                                confidence = cardsConf,
                                methodology = "Modelo disciplinario individual por equipo",
                                statisticalDrivers = listOf("Tarjetas ${spec.label}: ${spec.cur} actual • Proyección: ${formatRate(spec.proj)}"),
                                mainRisks = cardRisks,
                                correlationGroup = spec.grp,
                                hasIndividualEvidence = true
                            ),
                            projectedValue = spec.proj,
                            lineValue = line,
                            direction = Direction.UNDER
                        )
                    }
                }
            }

            if (!isLive || elapsed < 44.0) {
                val rem1HCards = max(0.1, (rateCH90 + rateCA90) * 0.41 * (firstHalfRemaining / 90.0))
                val proj1HCards = curCards + rem1HCards
                listOf(1.5, 2.5).forEach { line ->
                    val needed = (ceil(line).toInt() - curCards).coerceAtLeast(0)
                    if (needed == 0) return@forEach
                    val pOver = negBinAtLeastK(rem1HCards, 0.16, needed).coerceIn(0.04, 0.92)
                    val pUnder = (1.0 - pOver).coerceIn(0.04, 0.92)
                    if (proj1HCards >= line) {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.CARDS,
                                marketName = "Tarjetas 1er tiempo",
                                selection = "Más de $line (1T)",
                                modelProbability = pOver,
                                fairOdds = 1.0 / pOver,
                                confidence = cardsConf,
                                methodology = "Modelo disciplinario segmentado 1er tiempo",
                                statisticalDrivers = listOf("Tarjetas 1T actuales: $curCards • Proyección 1T: ${formatRate(proj1HCards)}"),
                                mainRisks = cardRisks,
                                correlationGroup = "CARDS_1H",
                                hasIndividualEvidence = true
                            ),
                            projectedValue = proj1HCards,
                            lineValue = line,
                            direction = Direction.OVER
                        )
                    } else {
                        markets += enrichMarketFields(
                            base = MarketAnalysis(
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = MarketCategory.CARDS,
                                marketName = "Tarjetas 1er tiempo",
                                selection = "Menos de $line (1T)",
                                modelProbability = pUnder,
                                fairOdds = 1.0 / pUnder,
                                confidence = cardsConf,
                                methodology = "Modelo disciplinario segmentado 1er tiempo",
                                statisticalDrivers = listOf("Tarjetas 1T actuales: $curCards • Proyección 1T: ${formatRate(proj1HCards)}"),
                                mainRisks = cardRisks,
                                correlationGroup = "CARDS_1H",
                                hasIndividualEvidence = true
                            ),
                            projectedValue = proj1HCards,
                            lineValue = line,
                            direction = Direction.UNDER
                        )
                    }
                }
            }
        }

        return markets.sortedByDescending { it.modelProbability }
    }

    /**
     * Selector inteligente de picks no correlacionados y con evidencia individual real.
     * Permite 0, 1, 2, 3 o hasta [maxPicks] selecciones; NUNCA fuerza picks repetitivos por defecto.
     */
    fun selectSmartMatchPicks(
        markets: List<MarketAnalysis>,
        maxPicks: Int = 4
    ): List<MarketAnalysis> {
        val candidates = markets.filter {
            it.hasIndividualEvidence &&
                it.confidence != ConfidenceLevel.BAJA &&
                isAboveMinHitRate(it.modelProbability) &&
                it.modelProbability <= MAX_REASONABLE_MARKET_PROB &&
                (it.realDecimalOdds == null || it.realDecimalOdds >= MIN_MARKET_ODDS) &&
                it.selectionRankScore > 0.40
        }

        val bestByGroup = linkedMapOf<String, MarketAnalysis>()
        for (c in candidates) {
            val grp = c.correlationGroup.ifBlank { "${c.category}_${c.marketName}" }
            val existing = bestByGroup[grp]
            if (existing == null || c.selectionRankScore > existing.selectionRankScore) {
                bestByGroup[grp] = c
            }
        }

        val deduped = bestByGroup.values.sortedWith(
            compareByDescending<MarketAnalysis> { it.selectionRankScore }
                .thenByDescending { it.modelProbability }
        )

        val selected = mutableListOf<MarketAnalysis>()
        val usedMacro = mutableSetOf<String>()

        for (item in deduped) {
            val grp = item.correlationGroup
            val macro = when (grp) {
                "HOME_OUTCOME", "AWAY_OUTCOME", "DRAW_OUTCOME" -> "MATCH_RESULT"
                "GOALS_TOTAL", "GOALS_1H" -> "TOTAL_GOALS_FAMILY"
                "CORNERS_TOTAL", "CORNERS_1H" -> "TOTAL_CORNERS_FAMILY"
                "SHOTS_TOTAL", "SOT_TOTAL" -> "TOTAL_SHOTS_FAMILY"
                "CARDS_TOTAL", "CARDS_1H" -> "TOTAL_CARDS_FAMILY"
                else -> grp
            }
            if (macro.isNotEmpty() && !usedMacro.add(macro)) continue
            selected += item
            if (selected.size >= maxPicks) break
        }

        return selected.sortedWith(
            compareByDescending<MarketAnalysis> { it.expectedValue ?: -1.0 }
                .thenByDescending { it.modelProbability }
        )
    }

    /**
     * Detector estricto de Picks > 65% con valor contra cuotas reales >= 1.50.
     * Nunca inventa cuotas ni incluye selecciones sin evidencia individual.
     */
    fun detectValueBets(match: MatchSnapshot, markets: List<MarketAnalysis>): List<ValueBetOpportunity> {
        val odds = match.odds ?: return emptyList()
        val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
        val compName = match.competition.name
        val results = mutableListOf<ValueBetOpportunity>()

        fun evaluate(
            marketName: String,
            selection: String,
            realOdds: Double?,
            modelProb: Double,
            conf: ConfidenceLevel,
            methodology: String,
            supportingStats: List<String>,
            mainRisks: List<String>,
            hasEvidence: Boolean,
            radarCategory: ValueRadarCategory
        ) {
            if (!hasEvidence || realOdds == null || realOdds < MIN_MARKET_ODDS) return
            if (!isAboveMinHitRate(modelProb) || conf == ConfidenceLevel.BAJA) return
            val implied = 1.0 / realOdds
            val diff = modelProb - implied
            val ev = (modelProb * realOdds) - 1.0
            val safetyMargin = when (conf) {
                ConfidenceLevel.ALTA -> 0.03
                ConfidenceLevel.MEDIA -> 0.05
                ConfidenceLevel.BAJA -> 0.08
            }
            val confirmed = ev >= MIN_VALUE_BET_EV && diff >= safetyMargin
            results += ValueBetOpportunity(
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = compName,
                marketName = marketName,
                selection = selection,
                bookmaker = odds.bookmakerName,
                oddsUpdatedAtMs = odds.updatedAtEpochMs,
                realDecimalOdds = realOdds,
                impliedProbability = implied,
                modelProbability = modelProb,
                probabilityDifference = diff,
                expectedValue = ev,
                safetyMargin = safetyMargin,
                confidence = conf,
                isConfirmedValueBet = confirmed,
                statusLabel = if (confirmed) "VALUE BET CONFIRMADO" else "PICK > 65% SIN EV EXTRA",
                methodology = methodology,
                supportingStats = supportingStats,
                mainRisks = mainRisks,
                radarCategory = radarCategory
            )
        }

        fun findMarket(prefix: String, sel: String): MarketAnalysis? =
            markets.firstOrNull { it.marketName.startsWith(prefix) && it.selection === sel || (it.marketName.startsWith(prefix) && it.selection == sel) }

        data class ValueCandidate(
            val market: MarketAnalysis?,
            val label: String,
            val selection: String,
            val realOdds: Double?,
            val radarCategory: ValueRadarCategory
        )

        val candidates = listOf(
            ValueCandidate(markets.firstOrNull { it.marketName == "Resultado del partido (1X2)" && it.selection.endsWith("(1)") }, "Resultado 1X2", "${match.homeShortName} (1)", odds.homeWin, ValueRadarCategory.DOUBLE_CHANCE),
            ValueCandidate(markets.firstOrNull { it.marketName == "Resultado del partido (1X2)" && it.selection.endsWith("(X)") }, "Resultado 1X2", "Empate (X)", odds.draw, ValueRadarCategory.DOUBLE_CHANCE),
            ValueCandidate(markets.firstOrNull { it.marketName == "Resultado del partido (1X2)" && it.selection.endsWith("(2)") }, "Resultado 1X2", "${match.awayShortName} (2)", odds.awayWin, ValueRadarCategory.DOUBLE_CHANCE),
            ValueCandidate(findMarket("Más/Menos goles", "Más de 1.5"), "Más/Menos 1.5 Goles", "Más de 1.5", odds.over15, ValueRadarCategory.GOALS),
            ValueCandidate(findMarket("Más/Menos goles", "Menos de 1.5"), "Más/Menos 1.5 Goles", "Menos de 1.5", odds.under15, ValueRadarCategory.GOALS),
            ValueCandidate(findMarket("Más/Menos goles", "Más de 2.5"), "Más/Menos 2.5 Goles", "Más de 2.5", odds.over25, ValueRadarCategory.GOALS),
            ValueCandidate(findMarket("Más/Menos goles", "Menos de 2.5"), "Más/Menos 2.5 Goles", "Menos de 2.5", odds.under25, ValueRadarCategory.GOALS),
            ValueCandidate(findMarket("Más/Menos goles", "Más de 3.5"), "Más/Menos 3.5 Goles", "Más de 3.5", odds.over35, ValueRadarCategory.GOALS),
            ValueCandidate(findMarket("Más/Menos goles", "Menos de 3.5"), "Más/Menos 3.5 Goles", "Menos de 3.5", odds.under35, ValueRadarCategory.GOALS),
            ValueCandidate(findMarket("Ambos equipos marcan", "Sí"), "Ambos Marcan", "Sí", odds.bttsYes, ValueRadarCategory.GOALS),
            ValueCandidate(findMarket("Ambos equipos marcan", "No"), "Ambos Marcan", "No", odds.bttsNo, ValueRadarCategory.GOALS),
            ValueCandidate(findMarket("Total de córners", "Más de 9.5"), "Córners 9.5", "Más de 9.5", odds.cornersOver95, ValueRadarCategory.CORNERS),
            ValueCandidate(findMarket("Total de córners", "Menos de 9.5"), "Córners 9.5", "Menos de 9.5", odds.cornersUnder95, ValueRadarCategory.CORNERS)
        )

        candidates.forEach { c ->
            val market = c.market
            if (market != null) {
                evaluate(
                    marketName = c.label,
                    selection = c.selection,
                    realOdds = c.realOdds,
                    modelProb = market.modelProbability,
                    conf = market.confidence,
                    methodology = market.methodology,
                    supportingStats = market.statisticalDrivers,
                    mainRisks = market.mainRisks,
                    hasEvidence = market.hasIndividualEvidence,
                    radarCategory = c.radarCategory
                )
            }
        }

        return results.sortedWith(
            compareByDescending<ValueBetOpportunity> { it.isConfirmedValueBet }
                .thenByDescending { it.expectedValue }
                .thenByDescending { it.modelProbability }
        )
    }

    /**
     * Selección exclusiva para la sección PICKS IA.
     * Solo incluye picks con evidencia estadística individual, > 65% estimado,
     * y si existen cuotas reales para ese mercado exige cuota >= 1.50 y EV >= 0.
     */
    fun selectPicksIa(
        matches: List<MatchSnapshot>,
        historiesByMatchId: Map<String, Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>>,
        maxPerMatch: Int = 3
    ): List<MarketAnalysis> {
        return matches
            .filter { it.status != MatchStatus.FINISHED && it.status != MatchStatus.POSTPONED }
            .sortedBy { if (it.status == MatchStatus.LIVE || it.status == MatchStatus.HALFTIME) 0 else 1 }
            .take(40)
            .flatMap { m ->
                val pair = historiesByMatchId[m.id]
                val raw = analyzeMarkets(m, pair?.first, pair?.second)
                selectSmartMatchPicks(raw, maxPicks = maxPerMatch)
            }
            .filter { pick ->
                val odds = pick.realDecimalOdds
                val ev = pick.expectedValue
                if (odds != null) {
                    odds >= MIN_MARKET_ODDS && (ev == null || ev >= 0.0)
                } else {
                    true
                }
            }
            .sortedWith(
                compareByDescending<MarketAnalysis> { (it.expectedValue ?: -1.0) >= MIN_VALUE_BET_EV }
                    .thenByDescending { it.edgePointsPct ?: -100.0 }
                    .thenByDescending { it.modelProbability }
            )
    }

    /**
     * Radar de Valor ordenado estrictamente de mayor a menor ventaja matemática (edge).
     * Evalúa únicamente oportunidades respaldadas por datos reales y cuotas reales de casas.
     */
    fun buildRadarDeValor(
        matches: List<MatchSnapshot>,
        historiesByMatchId: Map<String, Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>>
    ): List<ValueBetOpportunity> {
        val opportunities = mutableListOf<ValueBetOpportunity>()

        for (match in matches) {
            if (match.status == MatchStatus.FINISHED || match.status == MatchStatus.POSTPONED) continue
            val odds = match.odds ?: continue
            val pair = historiesByMatchId[match.id]
            val rawMarkets = analyzeMarkets(match, pair?.first, pair?.second)
                .filter { it.hasIndividualEvidence && it.confidence != ConfidenceLevel.BAJA }

            val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
            val compName = match.competition.name

            // Evaluar mercados con cuota real directa en MatchSnapshot.odds (sin inventar cuotas)
            fun checkRealMarket(
                market: MarketAnalysis?,
                label: String,
                selection: String,
                realOdds: Double?,
                cat: ValueRadarCategory
            ) {
                if (market == null || realOdds == null || realOdds < MIN_MARKET_ODDS) return
                val implied = 1.0 / realOdds
                val edge = market.modelProbability - implied
                val ev = (market.modelProbability * realOdds) - 1.0
                val safetyMargin = if (market.confidence == ConfidenceLevel.ALTA) 0.03 else 0.05
                if (edge < 0.02 || ev < MIN_VALUE_BET_EV) return
                opportunities += ValueBetOpportunity(
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = compName,
                    marketName = label,
                    selection = selection,
                    bookmaker = odds.bookmakerName,
                    oddsUpdatedAtMs = odds.updatedAtEpochMs,
                    realDecimalOdds = realOdds,
                    impliedProbability = implied,
                    modelProbability = market.modelProbability,
                    probabilityDifference = edge,
                    expectedValue = ev,
                    safetyMargin = safetyMargin,
                    confidence = market.confidence,
                    isConfirmedValueBet = true,
                    statusLabel = "EDGE +${"%.1f".format(edge * 100)} pp",
                    methodology = market.methodology,
                    supportingStats = market.statisticalDrivers,
                    mainRisks = market.mainRisks,
                    radarCategory = cat
                )
            }

            fun findM(prefix: String, sel: String) =
                rawMarkets.firstOrNull { it.marketName.startsWith(prefix) && it.selection == sel }

            checkRealMarket(
                rawMarkets.firstOrNull { it.marketName == "Resultado del partido (1X2)" && it.selection.endsWith("(1)") },
                "Resultado 1X2", "${match.homeShortName} (1)", odds.homeWin, ValueRadarCategory.DOUBLE_CHANCE
            )
            checkRealMarket(
                rawMarkets.firstOrNull { it.marketName == "Resultado del partido (1X2)" && it.selection.endsWith("(X)") },
                "Resultado 1X2", "Empate (X)", odds.draw, ValueRadarCategory.DOUBLE_CHANCE
            )
            checkRealMarket(
                rawMarkets.firstOrNull { it.marketName == "Resultado del partido (1X2)" && it.selection.endsWith("(2)") },
                "Resultado 1X2", "${match.awayShortName} (2)", odds.awayWin, ValueRadarCategory.DOUBLE_CHANCE
            )
            checkRealMarket(findM("Más/Menos goles", "Más de 1.5"), "Más/Menos 1.5 Goles", "Más de 1.5", odds.over15, ValueRadarCategory.GOALS)
            checkRealMarket(findM("Más/Menos goles", "Menos de 1.5"), "Más/Menos 1.5 Goles", "Menos de 1.5", odds.under15, ValueRadarCategory.GOALS)
            checkRealMarket(findM("Más/Menos goles", "Más de 2.5"), "Más/Menos 2.5 Goles", "Más de 2.5", odds.over25, ValueRadarCategory.GOALS)
            checkRealMarket(findM("Más/Menos goles", "Menos de 2.5"), "Más/Menos 2.5 Goles", "Menos de 2.5", odds.under25, ValueRadarCategory.GOALS)
            checkRealMarket(findM("Más/Menos goles", "Más de 3.5"), "Más/Menos 3.5 Goles", "Más de 3.5", odds.over35, ValueRadarCategory.GOALS)
            checkRealMarket(findM("Más/Menos goles", "Menos de 3.5"), "Más/Menos 3.5 Goles", "Menos de 3.5", odds.under35, ValueRadarCategory.GOALS)
            checkRealMarket(findM("Ambos equipos marcan", "Sí"), "Ambos Marcan", "Sí", odds.bttsYes, ValueRadarCategory.GOALS)
            checkRealMarket(findM("Ambos equipos marcan", "No"), "Ambos Marcan", "No", odds.bttsNo, ValueRadarCategory.GOALS)
            checkRealMarket(findM("Total de córners", "Más de 9.5"), "Córners 9.5", "Más de 9.5", odds.cornersOver95, ValueRadarCategory.CORNERS)
            checkRealMarket(findM("Total de córners", "Menos de 9.5"), "Córners 9.5", "Menos de 9.5", odds.cornersUnder95, ValueRadarCategory.CORNERS)
        }

        return opportunities.sortedWith(
            compareByDescending<ValueBetOpportunity> { it.probabilityDifference }
                .thenByDescending { it.expectedValue }
                .thenByDescending { it.modelProbability }
        )
    }

    /**
     * Ranking diario TOP 10 de tendencias estadísticas entre todos los equipos activos.
     * Garantiza estrictamente que cada equipo aparezca una sola vez con su tendencia más sólida.
     */
    fun computeTop10TeamTrends(
        matches: List<MatchSnapshot>,
        historiesByMatchId: Map<String, Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>>
    ): List<DailyTeamTrend> {
        val bestByTeamId = linkedMapOf<String, DailyTeamTrend>()

        fun considerCandidate(candidate: DailyTeamTrend) {
            val prev = bestByTeamId[candidate.teamId]
            if (prev == null || candidate.strengthScore > prev.strengthScore) {
                bestByTeamId[candidate.teamId] = candidate
            }
        }

        for (match in matches) {
            if (match.status == MatchStatus.FINISHED || match.status == MatchStatus.POSTPONED) continue
            val pair = historiesByMatchId[match.id] ?: continue
            val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
            val compName = match.competition.name

            listOf(
                Triple(match.homeTeamId, pair.first, true),
                Triple(match.awayTeamId, pair.second, false)
            ).forEach { (teamId, profile, isHomeInMatch) ->
                if (profile == null || profile.sampleSize < 3) return@forEach
                val n = profile.sampleSize

                // 1. Tendencia de córners
                profile.avgCorners?.let { avgC ->
                    if (avgC >= 5.5) {
                        val score = ((avgC - 4.7) / 1.4).coerceIn(0.1, 3.0) + (n.coerceAtMost(10) * 0.04)
                        considerCandidate(
                            DailyTeamTrend(
                                teamId = teamId,
                                teamName = profile.teamName,
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = TeamTrendCategory.CORNERS,
                                headline = "Alto volumen de córners a favor",
                                metricValue = "${formatRate(avgC)} / p",
                                contextDetail = "Promedio verificado en sus últimos $n partidos oficiales",
                                sampleSize = n,
                                strengthScore = score
                            )
                        )
                    }
                }

                // 2. Tendencia de 1er tiempo (córners 1T)
                profile.avgCornersFirstHalf?.let { c1h ->
                    if (c1h >= 2.6) {
                        val score = ((c1h - 2.1) / 0.8).coerceIn(0.1, 2.9) + (n.coerceAtMost(10) * 0.04)
                        considerCandidate(
                            DailyTeamTrend(
                                teamId = teamId,
                                teamName = profile.teamName,
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = TeamTrendCategory.FIRST_HALF,
                                headline = "Presión temprana de córners en 1T",
                                metricValue = "${formatRate(c1h)} (1T)",
                                contextDetail = "Producción sostenida en primeras mitades ($n PJ)",
                                sampleSize = n,
                                strengthScore = score
                            )
                        )
                    }
                }

                // 3. Tendencia de goles (ataque propio o partidos abiertos)
                val totalGoalTempo = profile.avgGoalsFor + profile.avgGoalsAgainst
                if (profile.avgGoalsFor >= 1.85) {
                    val score = ((profile.avgGoalsFor - 1.35) / 0.65).coerceIn(0.1, 3.0) + (n.coerceAtMost(10) * 0.04)
                    considerCandidate(
                        DailyTeamTrend(
                            teamId = teamId,
                            teamName = profile.teamName,
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = TeamTrendCategory.GOALS,
                            headline = "Producción ofensiva destacada",
                            metricValue = "${formatRate(profile.avgGoalsFor)} GF/p",
                            contextDetail = "Encaja ${formatRate(profile.avgGoalsAgainst)} GC/p en $n partidos",
                            sampleSize = n,
                            strengthScore = score
                        )
                    )
                } else if (totalGoalTempo >= 3.15) {
                    val score = ((totalGoalTempo - 2.55) / 0.75).coerceIn(0.1, 2.8) + (n.coerceAtMost(10) * 0.04)
                    considerCandidate(
                        DailyTeamTrend(
                            teamId = teamId,
                            teamName = profile.teamName,
                            matchId = match.id,
                            matchTitle = matchTitle,
                            competitionName = compName,
                            category = TeamTrendCategory.GOALS,
                            headline = "Partidos de alta frecuencia goleadora",
                            metricValue = "${formatRate(totalGoalTempo)} goles/p",
                            contextDetail = "${formatRate(profile.avgGoalsFor)} GF + ${formatRate(profile.avgGoalsAgainst)} GC ($n PJ)",
                            sampleSize = n,
                            strengthScore = score
                        )
                    )
                }

                // 4. Tendencia de tarjetas
                profile.avgCards?.let { avgCd ->
                    if (avgCd >= 2.4) {
                        val score = ((avgCd - 1.85) / 0.7).coerceIn(0.1, 2.85) + (n.coerceAtMost(10) * 0.04)
                        considerCandidate(
                            DailyTeamTrend(
                                teamId = teamId,
                                teamName = profile.teamName,
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = TeamTrendCategory.CARDS,
                                headline = "Alta carga disciplinaria",
                                metricValue = "${formatRate(avgCd)} tarj/p",
                                contextDetail = "Promedio disciplinario propio en muestra real ($n PJ)",
                                sampleSize = n,
                                strengthScore = score
                            )
                        )
                    }
                }

                // 5. Rendimiento reciente (últimos 5 partidos)
                if (profile.matches.size >= 4) {
                    val recent = profile.matches.take(5)
                    val wins = recent.count { it.goalsFor > it.goalsAgainst }
                    val draws = recent.count { it.goalsFor == it.goalsAgainst }
                    val ppg = (wins * 3 + draws).toDouble() / recent.size.toDouble()
                    if (ppg >= 2.15) {
                        val score = ((ppg - 1.45) / 0.65).coerceIn(0.1, 2.95) + (recent.size * 0.05)
                        considerCandidate(
                            DailyTeamTrend(
                                teamId = teamId,
                                teamName = profile.teamName,
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = TeamTrendCategory.RECENT_FORM,
                                headline = "Racha sobresaliente últimos ${recent.size}P",
                                metricValue = "${formatRate(ppg)} pts/p",
                                contextDetail = "$wins victorias y $draws empates en sus últimos ${recent.size} partidos",
                                sampleSize = recent.size,
                                strengthScore = score
                            )
                        )
                    }
                }

                // 6. Diferencia Local vs Visitante
                val hAvg = profile.homeAvgGoalsFor
                val aAvg = profile.awayAvgGoalsFor
                if (hAvg != null && aAvg != null) {
                    val delta = abs(hAvg - aAvg)
                    val venueRelevant = (isHomeInMatch && hAvg > aAvg) || (!isHomeInMatch && aAvg > hAvg)
                    if (delta >= 0.75 && venueRelevant) {
                        val score = ((delta - 0.35) / 0.65).coerceIn(0.1, 2.75) + (n.coerceAtMost(10) * 0.03)
                        considerCandidate(
                            DailyTeamTrend(
                                teamId = teamId,
                                teamName = profile.teamName,
                                matchId = match.id,
                                matchTitle = matchTitle,
                                competitionName = compName,
                                category = TeamTrendCategory.HOME_AWAY_SPLIT,
                                headline = if (isHomeInMatch) "Fuerte diferencial jugando de local" else "Rendimiento ofensivo superior de visita",
                                metricValue = "${formatRate(hAvg)} L / ${formatRate(aAvg)} V",
                                contextDetail = "Goles a favor por condición ($n PJ totales)",
                                sampleSize = n,
                                strengthScore = score
                            )
                        )
                    }
                }
            }
        }

        return bestByTeamId.values
            .sortedByDescending { it.strengthScore }
            .take(10)
    }

    /**
     * Radar de cambios de ritmo basado exclusivamente en deltas reales de ventanas de 5, 10 y 15 minutos.
     */
    fun detectMomentumAlerts(
        match: MatchSnapshot,
        snapshots: List<MatchTimePoint>
    ): List<MomentumAlert> {
        if (match.status != MatchStatus.LIVE || snapshots.size < 2) return emptyList()
        val matchTitle = "${match.homeShortName} vs ${match.awayShortName}"
        val alerts = mutableListOf<MomentumAlert>()
        val delta10 = computeDelta(snapshots, 10)
        val delta15 = computeDelta(snapshots, 15)

        if (delta10 != null) {
            val homeBurst = delta10.homeShots + delta10.homeDangerousAttacks / 3
            val awayBurst = delta10.awayShots + delta10.awayDangerousAttacks / 3

            if (homeBurst >= 4 && homeBurst >= awayBurst * 2) {
                alerts += MomentumAlert(
                    id = "${match.id}_mom_h_10",
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = match.competition.name,
                    windowMinutes = 10,
                    title = "ALERTA DE PRESIÓN OFENSIVA",
                    description = "${match.homeTeamName} aceleró su producción ofensiva en los últimos 10 minutos (+${delta10.homeShots} remates).",
                    favoredSide = TeamSide.HOME,
                    severity = if (homeBurst >= 6) AlertSeverity.HIGH else AlertSeverity.MODERATE,
                    statisticalBasis = listOf(
                        "+${delta10.homeShots} remates locales en 10 min",
                        "+${delta10.homeCorners} córners locales en 10 min"
                    ),
                    detectedAtMs = System.currentTimeMillis()
                )
            } else if (awayBurst >= 4 && awayBurst >= homeBurst * 2) {
                alerts += MomentumAlert(
                    id = "${match.id}_mom_a_10",
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = match.competition.name,
                    windowMinutes = 10,
                    title = "ALERTA DE PRESIÓN OFENSIVA",
                    description = "${match.awayTeamName} aumentó sus remates y presión territorial durante los últimos 10 minutos (+${delta10.awayShots} remates).",
                    favoredSide = TeamSide.AWAY,
                    severity = if (awayBurst >= 6) AlertSeverity.HIGH else AlertSeverity.MODERATE,
                    statisticalBasis = listOf(
                        "+${delta10.awayShots} remates visitantes en 10 min",
                        "+${delta10.awayCorners} córners visitantes en 10 min"
                    ),
                    detectedAtMs = System.currentTimeMillis()
                )
            }
        }

        if (delta15 != null) {
            val totalNewCorners = delta15.homeCorners + delta15.awayCorners
            if (totalNewCorners >= 4) {
                val side = if (delta15.homeCorners >= delta15.awayCorners) TeamSide.HOME else TeamSide.AWAY
                alerts += MomentumAlert(
                    id = "${match.id}_cor_15",
                    matchId = match.id,
                    matchTitle = matchTitle,
                    competitionName = match.competition.name,
                    windowMinutes = 15,
                    title = "AUMENTO SIGNIFICATIVO DE CÓRNERS",
                    description = "Se registraron $totalNewCorners córners en los últimos 15 minutos (${delta15.homeCorners} Local / ${delta15.awayCorners} Visitante).",
                    favoredSide = side,
                    severity = AlertSeverity.HIGH,
                    statisticalBasis = listOf(
                        "$totalNewCorners córners en ventana de 15 min",
                        "Presión por bandas sostenida"
                    ),
                    detectedAtMs = System.currentTimeMillis()
                )
            }
        }

        val homePoss = match.statsHome.possessionPct
        if (homePoss != null && match.minute >= 20 && (homePoss >= 65 || homePoss <= 35)) {
            val domSide = if (homePoss >= 65) TeamSide.HOME else TeamSide.AWAY
            val domTeam = if (homePoss >= 65) match.homeTeamName else match.awayTeamName
            val domPct = max(homePoss, 100 - homePoss)
            alerts += MomentumAlert(
                id = "${match.id}_dom_${match.minute / 10}",
                matchId = match.id,
                matchTitle = matchTitle,
                competitionName = match.competition.name,
                windowMinutes = 15,
                title = "DOMINIO TERRITORIAL MARCADO",
                description = "$domTeam mantiene el $domPct% de posesión efectiva al minuto ${match.minute}'.",
                favoredSide = domSide,
                severity = AlertSeverity.INFO,
                statisticalBasis = listOf(
                    "Posesión $domPct% vs ${100 - domPct}%",
                    "Control sostenido de campo"
                ),
                detectedAtMs = System.currentTimeMillis()
            )
        }

        val cardForecast5m = NextCardPredictionEngine.analyzeNextCard(
            match = match,
            window = PredictionWindow.MIN_5,
            recentSnapshots = snapshots
        )
        alerts += NextCardPredictionEngine.detectDisciplinaryAlerts(
            match = match,
            snapshots = snapshots,
            forecast5m = cardForecast5m
        )

        return alerts
    }

    /**
     * Calcula métricas reales de calibración y validación a partir de predicciones registradas en Firestore.
     */
    fun computeModelPerformance(logs: List<PredictionLog>): ModelPerformanceSummary {
        val settled = logs.filter {
            val st = it.statusEnum()
            (st == PredictionStatus.WON || st == PredictionStatus.LOST) && it.outcome != null
        }
        val pendingCount = logs.count { it.statusEnum() == PredictionStatus.PENDING }
        val wonCount = settled.count { it.statusEnum() == PredictionStatus.WON }
        val lostCount = settled.count { it.statusEnum() == PredictionStatus.LOST }

        val brier = if (settled.isNotEmpty()) {
            settled.map { log ->
                val y = (log.outcome ?: 0L).toDouble()
                val p = log.modelProbability.coerceIn(0.0, 1.0)
                (p - y).pow(2.0)
            }.average()
        } else null

        val logLoss = if (settled.isNotEmpty()) {
            settled.map { log ->
                val y = (log.outcome ?: 0L).toDouble()
                val p = log.modelProbability.coerceIn(1e-6, 1.0 - 1e-6)
                -(y * ln(p) + (1.0 - y) * ln(1.0 - p))
            }.average()
        } else null

        val hitRate = if (settled.isNotEmpty()) wonCount.toDouble() / settled.size else 0.0
        val evLogs = logs.mapNotNull { it.expectedValue }
        val avgEv = if (evLogs.isNotEmpty()) evLogs.average() else null

        val settledWithOdds = settled.filter { it.decimalOdds != null && it.decimalOdds > 1.0 }
        val roi = if (settledWithOdds.isNotEmpty()) {
            val profit = settledWithOdds.sumOf { log ->
                if (log.statusEnum() == PredictionStatus.WON) (log.decimalOdds!! - 1.0) else -1.0
            }
            (profit / settledWithOdds.size.toDouble()) * 100.0
        } else null

        val bucketRanges = listOf(
            0.0 to 0.2,
            0.2 to 0.4,
            0.4 to 0.6,
            0.6 to 0.8,
            0.8 to 1.01
        )
        val buckets = bucketRanges.map { (low, high) ->
            val inBucket = settled.filter { it.modelProbability >= low && it.modelProbability < high }
            val label = "${(low * 100).toInt()}-${min(100, (high * 100).toInt())}%"
            val actual = if (inBucket.isNotEmpty()) {
                inBucket.map { (it.outcome ?: 0L).toDouble() }.average()
            } else 0.0
            CalibrationBucket(
                label = label,
                midpointProb = (low + min(1.0, high)) / 2.0,
                actualHitRate = actual,
                sampleCount = inBucket.size
            )
        }

        return ModelPerformanceSummary(
            totalLogged = logs.size,
            settledCount = settled.size,
            pendingCount = pendingCount,
            wonCount = wonCount,
            lostCount = lostCount,
            hitRate = hitRate,
            brierScore = brier,
            logLoss = logLoss,
            averageExpectedValue = avgEv,
            simulatedRoiPct = roi,
            calibrationBuckets = buckets
        )
    }

    // --- FUNCIONES MATEMÁTICAS AUXILIARES ---

    private enum class Direction { OVER, UNDER, OUTCOME }

    private fun enrichMarketFields(
        base: MarketAnalysis,
        projectedValue: Double,
        lineValue: Double?,
        direction: Direction
    ): MarketAnalysis {
        val realOdds = base.realDecimalOdds
        val implied = if (realOdds != null && realOdds > 1.0) 1.0 / realOdds else null
        val ev = if (realOdds != null && realOdds > 1.0) (base.modelProbability * realOdds) - 1.0 else null
        val edgePts = if (implied != null) (base.modelProbability - implied) * 100.0 else null

        val coherenceBonus = if (lineValue != null) {
            when (direction) {
                Direction.OVER -> {
                    val margin = projectedValue - lineValue
                    when {
                        margin >= 0.35 -> 0.08
                        margin >= 0.0 -> 0.03
                        else -> -0.25
                    }
                }
                Direction.UNDER -> {
                    val margin = lineValue - projectedValue
                    when {
                        margin >= 0.35 -> 0.08
                        margin >= 0.0 -> 0.03
                        else -> -0.25
                    }
                }
                Direction.OUTCOME -> 0.0
            }
        } else 0.0

        val sweetSpot = when {
            base.modelProbability in 0.67..0.82 -> 0.05
            base.modelProbability > 0.86 && realOdds == null -> -0.07
            else -> 0.0
        }

        val evBonus = if (ev != null && realOdds != null && realOdds >= MIN_MARKET_ODDS && ev >= MIN_VALUE_BET_EV) {
            min(0.28, 0.14 + ev * 0.5)
        } else 0.0
        val confBonus = when (base.confidence) {
            ConfidenceLevel.ALTA -> 0.04
            ConfidenceLevel.MEDIA -> 0.0
            ConfidenceLevel.BAJA -> -0.35
        }
        val evidencePenalty = if (!base.hasIndividualEvidence) -1.0 else 0.0

        return base.copy(
            impliedProbability = implied,
            expectedValue = ev,
            edgePointsPct = edgePts,
            selectionRankScore = base.modelProbability * 0.72 + coherenceBonus + sweetSpot + evBonus + confBonus + evidencePenalty
        )
    }

    private fun buildGoalTeamExpectation(
        teamHist: TeamHistoricalProfile?,
        oppHist: TeamHistoricalProfile?,
        isHomeTeam: Boolean,
        recordSelf: SeasonRecord?,
        recordOpp: SeasonRecord?
    ): Double? {
        if (teamHist != null && teamHist.sampleSize > 0) {
            val overallFor = teamHist.avgGoalsFor
            val recentFor = teamHist.last5AvgGoalsFor ?: overallFor
            val venueFor = if (isHomeTeam) {
                teamHist.homeAvgGoalsFor ?: overallFor
            } else {
                teamHist.awayAvgGoalsFor ?: overallFor
            }
            val rawAttack = 0.35 * overallFor + 0.30 * recentFor + 0.35 * venueFor

            if (oppHist != null && oppHist.sampleSize > 0) {
                val oppOverallAg = oppHist.avgGoalsAgainst
                val oppRecentAg = oppHist.last5AvgGoalsAgainst ?: oppOverallAg
                val oppVenueAg = if (isHomeTeam) {
                    oppHist.awayAvgGoalsAgainst ?: oppOverallAg
                } else {
                    oppHist.homeAvgGoalsAgainst ?: oppOverallAg
                }
                val oppConceded = 0.35 * oppOverallAg + 0.30 * oppRecentAg + 0.35 * oppVenueAg
                return (0.56 * rawAttack + 0.44 * oppConceded).coerceIn(0.25, 4.2)
            }
            return rawAttack.coerceIn(0.25, 4.2)
        }

        if (recordSelf != null && recordOpp != null) {
            val gSelf = max(1, recordSelf.wins + recordSelf.draws + recordSelf.losses).toDouble()
            val gOpp = max(1, recordOpp.wins + recordOpp.draws + recordOpp.losses).toDouble()
            val ppgSelf = (recordSelf.wins * 3 + recordSelf.draws) / gSelf
            val ppgOpp = (recordOpp.wins * 3 + recordOpp.draws) / gOpp
            val venueBoost = if (isHomeTeam) 0.14 else -0.10
            return (1.22 + (ppgSelf - 1.35) * 0.42 + (1.35 - ppgOpp) * 0.26 + venueBoost).coerceIn(0.45, 3.2)
        }

        return null
    }

    private fun computeDixonColes1x2(
        curH: Int,
        curA: Int,
        lambdaH: Double,
        lambdaA: Double,
        rho: Double = -0.09
    ): Triple<Double, Double, Double> {
        val lH = max(0.02, lambdaH)
        val lA = max(0.02, lambdaA)
        var pHome = 0.0
        var pDraw = 0.0
        var pAway = 0.0
        for (i in 0..8) {
            for (j in 0..8) {
                var tau = 1.0
                if (curH == 0 && curA == 0) {
                    tau = when {
                        i == 0 && j == 0 -> max(0.1, 1.0 - lH * lA * rho)
                        i == 0 && j == 1 -> max(0.1, 1.0 + lH * rho)
                        i == 1 && j == 0 -> max(0.1, 1.0 + lA * rho)
                        i == 1 && j == 1 -> max(0.1, 1.0 - rho)
                        else -> 1.0
                    }
                }
                val joint = poissonPmf(lH, i) * poissonPmf(lA, j) * tau
                val fh = curH + i
                val fa = curA + j
                when {
                    fh > fa -> pHome += joint
                    fh == fa -> pDraw += joint
                    else -> pAway += joint
                }
            }
        }
        val total = max(1e-8, pHome + pDraw + pAway)
        return Triple(pHome / total, pDraw / total, pAway / total)
    }

    private fun poissonAtLeastOne(lambdaPerMin: Double, minutes: Double): Double {
        val mu = (lambdaPerMin * minutes).coerceAtLeast(0.0)
        return 1.0 - exp(-mu)
    }

    private fun logGamma(z: Double): Double {
        val p = doubleArrayOf(
            0.99999999999980993, 676.5203681218851, -1259.1392167224028, 771.32342877765313,
            -176.61502916214059, 12.507343278686905, -0.13857109526572012, 9.9843695780195716e-6,
            1.5056327351493116e-7
        )
        if (z < 0.5) {
            return ln(PI) - ln(sin(PI * z)) - logGamma(1.0 - z)
        }
        val zm = z - 1.0
        var x = p[0]
        for (i in 1 until 9) {
            x += p[i] / (zm + i)
        }
        val t = zm + 7.5
        return 0.5 * ln(2.0 * PI) + (zm + 0.5) * ln(t) - t + ln(x)
    }

    private fun logFactorial(n: Int): Double {
        if (n <= 1) return 0.0
        var s = 0.0
        for (i in 2..n) s += ln(i.toDouble())
        return s
    }

    private fun poissonAtLeastK(mean: Double, kMin: Int): Double {
        if (kMin <= 0) return 1.0
        if (mean <= 0.0) return 0.0
        var sumLess = 0.0
        for (k in 0 until kMin) {
            sumLess += poissonPmf(mean, k)
        }
        return (1.0 - sumLess).coerceIn(0.0, 1.0)
    }

    private fun negBinAtLeastK(mean: Double, dispersion: Double, kMin: Int): Double {
        if (kMin <= 0) return 1.0
        if (mean <= 0.0) return 0.0
        if (dispersion <= 0.005) return poissonAtLeastK(mean, kMin)

        val r = 1.0 / dispersion
        val p = r / (r + mean)
        var sumLess = 0.0
        for (k in 0 until kMin) {
            val logPmf = logGamma(k + r) - logGamma(r) - logFactorial(k) +
                r * ln(p) + k * ln(1.0 - p)
            sumLess += exp(logPmf)
        }
        return (1.0 - sumLess).coerceIn(0.0, 1.0)
    }

    private fun poissonPmf(mu: Double, k: Int): Double {
        if (mu <= 0.0) return if (k == 0) 1.0 else 0.0
        return exp(k * ln(mu) - mu - logFactorial(k))
    }

    private fun shareFromStats(homeVal: Double, awayVal: Double): Double {
        val total = homeVal + awayVal
        return if (total <= 0.001) 0.5 else (homeVal / total).coerceIn(0.15, 0.85)
    }

    private fun favoredSideFromShare(homeShare: Double): TeamSide = when {
        homeShare >= 0.54 -> TeamSide.HOME
        homeShare <= 0.46 -> TeamSide.AWAY
        else -> TeamSide.NEUTRAL
    }

    private fun confidenceFromSample(
        elapsedMin: Double,
        hasRichStats: Boolean,
        signalStrength: Double
    ): ConfidenceLevel {
        if (hasRichStats && elapsedMin >= 20.0 && signalStrength >= 0.25) return ConfidenceLevel.ALTA
        if (hasRichStats || elapsedMin >= 10.0) return ConfidenceLevel.MEDIA
        return ConfidenceLevel.BAJA
    }

    private data class SnapshotDelta(
        val homeCorners: Int,
        val awayCorners: Int,
        val homeShots: Int,
        val awayShots: Int,
        val homeDangerousAttacks: Int,
        val awayDangerousAttacks: Int
    )

    private fun computeDelta(snapshots: List<MatchTimePoint>, windowMinutes: Int): SnapshotDelta? {
        if (snapshots.size < 2) return null
        val sorted = snapshots.sortedBy { it.minute }
        val latest = sorted.last()
        val targetMinute = (latest.minute - windowMinutes).coerceAtLeast(0)
        val baseline = sorted.lastOrNull { it.minute <= targetMinute } ?: sorted.first()
        if (latest.minute - baseline.minute < 2) return null
        return SnapshotDelta(
            homeCorners = (latest.homeCorners - baseline.homeCorners).coerceAtLeast(0),
            awayCorners = (latest.awayCorners - baseline.awayCorners).coerceAtLeast(0),
            homeShots = (latest.homeShots - baseline.homeShots).coerceAtLeast(0),
            awayShots = (latest.awayShots - baseline.awayShots).coerceAtLeast(0),
            homeDangerousAttacks = (latest.homeDangerousAttacks - baseline.homeDangerousAttacks).coerceAtLeast(0),
            awayDangerousAttacks = (latest.awayDangerousAttacks - baseline.awayDangerousAttacks).coerceAtLeast(0)
        )
    }

    private fun formatRate(value: Double): String =
        ((value * 100.0).roundToInt() / 100.0).toString()
}
