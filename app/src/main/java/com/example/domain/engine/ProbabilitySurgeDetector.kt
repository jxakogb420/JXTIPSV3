package com.example.domain.engine

import com.example.domain.model.*
import kotlin.math.roundToInt

/**
 * Detector de incrementos reales de probabilidad entre ciclos de telemetría en vivo
 * y sintetizador de alertas de prioridad para el Dashboard y notificaciones Snackbar.
 */
object ProbabilitySurgeDetector {

    const val MIN_SURGE_DELTA = 0.05 // +5 puntos porcentuales reales
    const val HIGH_SURGE_DELTA = 0.12 // +12 puntos porcentuales reales

    data class SurgeKey(
        val matchId: String,
        val eventType: RadarEventType,
        val window: PredictionWindow
    )

    data class DetectionOutput(
        val updatedBaseline: Map<SurgeKey, Double>,
        val priorityAlerts: List<ProbabilitySurgeEvent>,
        val snackbarCandidate: ProbabilitySurgeEvent?
    )

    fun evaluate(
        previousBaseline: Map<SurgeKey, Double>,
        livePredictions: List<RadarPrediction>,
        cardForecasts: List<NextCardForecast>,
        momentumAlerts: List<MomentumAlert>,
        alreadyNotifiedIds: Set<String>,
        dismissedIds: Set<String>,
        nowMs: Long = System.currentTimeMillis()
    ): DetectionOutput {
        val nextBaseline = previousBaseline.toMutableMap()
        val surgesByMatchAndEvent = LinkedHashMap<Pair<String, RadarEventType>, ProbabilitySurgeEvent>()

        // 1. Detectar aumentos reales respecto al ciclo previo en predicciones de radar
        for (pred in livePredictions) {
            if (pred.eventType == RadarEventType.NO_RELEVANT_EVENT) continue
            val key = SurgeKey(pred.matchId, pred.eventType, pred.window)
            val prev = previousBaseline[key]
            nextBaseline[key] = pred.probability

            if (prev != null) {
                val delta = pred.probability - prev
                if (delta >= MIN_SURGE_DELTA && pred.probability >= 0.25) {
                    val severity = when {
                        delta >= HIGH_SURGE_DELTA || pred.probability >= 0.65 -> AlertSeverity.HIGH
                        else -> AlertSeverity.MODERATE
                    }
                    val alertId = "surge_${pred.matchId}_${pred.eventType.name}_${pred.window.minutes}_${(pred.probability * 20).roundToInt()}"
                    val detail = pred.justifications.firstOrNull() ?: pred.recentTrend
                    surgesByMatchAndEvent[pred.matchId to pred.eventType] = ProbabilitySurgeEvent(
                        id = alertId,
                        matchId = pred.matchId,
                        matchTitle = pred.matchTitle,
                        competitionName = pred.competitionName,
                        minute = pred.minute,
                        eventType = pred.eventType,
                        window = pred.window,
                        previousProbability = prev,
                        currentProbability = pred.probability,
                        deltaProbability = delta,
                        favoredSide = pred.favoredSide,
                        severity = severity,
                        title = "PROB. EN AUMENTO • ${pred.eventType.label.uppercase()}",
                        reason = detail,
                        detectedAtMs = nowMs
                    )
                }
            }
        }

        // 2. Detectar aumentos reales en el motor independiente de Próxima Tarjeta
        for (card in cardForecasts) {
            if (!card.hasSufficientData || card.anyCardProbability == null) continue
            val key = SurgeKey(card.matchId, RadarEventType.NEXT_CARD, card.window)
            val prev = previousBaseline[key]
            nextBaseline[key] = card.anyCardProbability

            if (prev != null) {
                val delta = card.anyCardProbability - prev
                if (delta >= MIN_SURGE_DELTA && card.anyCardProbability >= 0.28) {
                    val severity = if (delta >= HIGH_SURGE_DELTA || card.anyCardProbability >= 0.50) {
                        AlertSeverity.HIGH
                    } else {
                        AlertSeverity.MODERATE
                    }
                    val alertId = "surge_${card.matchId}_NEXT_CARD_${card.window.minutes}_${(card.anyCardProbability * 20).roundToInt()}"
                    surgesByMatchAndEvent[card.matchId to RadarEventType.NEXT_CARD] = ProbabilitySurgeEvent(
                        id = alertId,
                        matchId = card.matchId,
                        matchTitle = card.matchTitle,
                        competitionName = card.competitionName,
                        minute = card.minute,
                        eventType = RadarEventType.NEXT_CARD,
                        window = card.window,
                        previousProbability = prev,
                        currentProbability = card.anyCardProbability,
                        deltaProbability = delta,
                        favoredSide = card.highestRiskSide,
                        severity = severity,
                        title = "SUBIDA DE RIESGO DE TARJETA",
                        reason = card.recentTrendLabel,
                        detectedAtMs = nowMs
                    )
                }
            }
        }

        // 3. Vincular alertas activas de ritmo/disciplina reales cuando aún no haya delta entre ciclos
        val cardsByMatch = cardForecasts.associateBy { it.matchId }
        val predsByMatchAndType = livePredictions.associateBy { it.matchId to it.eventType }

        for (mom in momentumAlerts) {
            if (mom.severity == AlertSeverity.INFO) continue
            val mappedType = when {
                mom.title.contains("DISCIPLINARIA", ignoreCase = true) -> RadarEventType.NEXT_CARD
                mom.title.contains("CÓRNERS", ignoreCase = true) -> RadarEventType.NEXT_CORNER
                mom.title.contains("PRESIÓN", ignoreCase = true) -> RadarEventType.NEXT_SHOT
                else -> RadarEventType.DANGEROUS_ATTACK
            }
            val mapKey = mom.matchId to mappedType
            if (surgesByMatchAndEvent.containsKey(mapKey)) continue

            val currentProb = when (mappedType) {
                RadarEventType.NEXT_CARD -> cardsByMatch[mom.matchId]?.anyCardProbability
                else -> predsByMatchAndType[mapKey]?.probability
            } ?: continue

            val window = when (mappedType) {
                RadarEventType.NEXT_CARD -> cardsByMatch[mom.matchId]?.window ?: PredictionWindow.MIN_5
                else -> predsByMatchAndType[mapKey]?.window ?: PredictionWindow.MIN_5
            }

            val minute = cardsByMatch[mom.matchId]?.minute
                ?: predsByMatchAndType[mapKey]?.minute
                ?: 0

            surgesByMatchAndEvent[mapKey] = ProbabilitySurgeEvent(
                id = mom.id,
                matchId = mom.matchId,
                matchTitle = mom.matchTitle,
                competitionName = mom.competitionName,
                minute = minute,
                eventType = mappedType,
                window = window,
                previousProbability = null,
                currentProbability = currentProb,
                deltaProbability = null,
                favoredSide = mom.favoredSide,
                severity = mom.severity,
                title = mom.title,
                reason = mom.description,
                detectedAtMs = mom.detectedAtMs
            )
        }

        val sortedAlerts = surgesByMatchAndEvent.values
            .filter { it.id !in dismissedIds }
            .sortedWith(
                compareByDescending<ProbabilitySurgeEvent> { it.severity.ordinal }
                    .thenByDescending { it.deltaProbability ?: 0.0 }
                    .thenByDescending { it.currentProbability }
            )

        val snackbarCandidate = sortedAlerts.firstOrNull { alert ->
            alert.id !in alreadyNotifiedIds &&
                (alert.severity == AlertSeverity.HIGH || (alert.deltaProbability ?: 0.0) >= MIN_SURGE_DELTA)
        }

        return DetectionOutput(
            updatedBaseline = nextBaseline,
            priorityAlerts = sortedAlerts,
            snackbarCandidate = snackbarCandidate
        )
    }
}
