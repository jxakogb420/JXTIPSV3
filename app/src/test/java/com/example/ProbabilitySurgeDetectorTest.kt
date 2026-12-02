package com.example

import com.example.domain.engine.ProbabilitySurgeDetector
import com.example.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class ProbabilitySurgeDetectorTest {

    private fun radarPred(
        matchId: String = "m1",
        eventType: RadarEventType = RadarEventType.NEXT_CORNER,
        probability: Double,
        window: PredictionWindow = PredictionWindow.MIN_5
    ) = RadarPrediction(
        matchId = matchId,
        matchTitle = "ARS vs CHE",
        competitionName = "Premier League",
        minute = 64,
        eventType = eventType,
        probability = probability,
        favoredSide = TeamSide.HOME,
        window = window,
        confidence = ConfidenceLevel.ALTA,
        recentTrend = "Aumento de ataques por banda",
        justifications = listOf("3 córners en los últimos 5 min"),
        methodology = "Poisson dinámico"
    )

    @Test
    fun `significant probability increase emits HIGH priority banner and snackbar candidate`() {
        val baseline = mapOf(
            ProbabilitySurgeDetector.SurgeKey("m1", RadarEventType.NEXT_CORNER, PredictionWindow.MIN_5) to 0.26
        )

        val result = ProbabilitySurgeDetector.evaluate(
            previousBaseline = baseline,
            livePredictions = listOf(radarPred(probability = 0.41)),
            cardForecasts = emptyList(),
            momentumAlerts = emptyList(),
            alreadyNotifiedIds = emptySet(),
            dismissedIds = emptySet(),
            nowMs = 1_700_000_000_000L
        )

        assertEquals(1, result.priorityAlerts.size)
        val alert = result.priorityAlerts.first()
        assertEquals(AlertSeverity.HIGH, alert.severity)
        assertEquals(0.26, alert.previousProbability ?: 0.0, 1e-6)
        assertEquals(0.41, alert.currentProbability, 1e-6)
        assertEquals(0.15, alert.deltaProbability ?: 0.0, 1e-6)
        assertNotNull(result.snackbarCandidate)
        assertEquals(alert.id, result.snackbarCandidate?.id)
    }

    @Test
    fun `minor fluctuations below threshold do not trigger surge banners`() {
        val baseline = mapOf(
            ProbabilitySurgeDetector.SurgeKey("m1", RadarEventType.NEXT_CORNER, PredictionWindow.MIN_5) to 0.32
        )

        val result = ProbabilitySurgeDetector.evaluate(
            previousBaseline = baseline,
            livePredictions = listOf(radarPred(probability = 0.35)),
            cardForecasts = emptyList(),
            momentumAlerts = emptyList(),
            alreadyNotifiedIds = emptySet(),
            dismissedIds = emptySet()
        )

        assertTrue(result.priorityAlerts.isEmpty())
        assertNull(result.snackbarCandidate)
    }

    @Test
    fun `dismissed alert ids are filtered out cleanly`() {
        val baseline = mapOf(
            ProbabilitySurgeDetector.SurgeKey("m1", RadarEventType.NEXT_CORNER, PredictionWindow.MIN_5) to 0.25
        )
        val firstRun = ProbabilitySurgeDetector.evaluate(
            previousBaseline = baseline,
            livePredictions = listOf(radarPred(probability = 0.40)),
            cardForecasts = emptyList(),
            momentumAlerts = emptyList(),
            alreadyNotifiedIds = emptySet(),
            dismissedIds = emptySet()
        )
        val alertId = firstRun.priorityAlerts.first().id

        val secondRun = ProbabilitySurgeDetector.evaluate(
            previousBaseline = baseline,
            livePredictions = listOf(radarPred(probability = 0.40)),
            cardForecasts = emptyList(),
            momentumAlerts = emptyList(),
            alreadyNotifiedIds = setOf(alertId),
            dismissedIds = setOf(alertId)
        )

        assertTrue(secondRun.priorityAlerts.isEmpty())
        assertNull(secondRun.snackbarCandidate)
    }

    @Test
    fun `disciplinary momentum alert maps without fabricating previous probability`() {
        val cardForecast = NextCardForecast(
            matchId = "m_card",
            matchTitle = "RMA vs SEV",
            competitionName = "LaLiga",
            minute = 71,
            window = PredictionWindow.MIN_5,
            hasSufficientData = true,
            anyCardProbability = 0.46,
            homeCardProbability = 0.14,
            awayCardProbability = 0.32,
            noCardProbability = 0.54,
            highestRiskSide = TeamSide.AWAY,
            confidence = ConfidenceLevel.ALTA,
            disciplinaryIntensityLabel = "Muy Alta",
            recentTrendLabel = "+5 faltas en 10 min",
            refereeLabel = "Gil Manzano",
            totalFoulsHome = 8,
            totalFoulsAway = 15,
            foulsLast5Home = 1,
            foulsLast5Away = 3,
            foulsLast10Home = 1,
            foulsLast10Away = 5,
            foulsLast15Home = 2,
            foulsLast15Away = 7,
            yellowCardsHome = 1,
            yellowCardsAway = 3,
            redCardsHome = 0,
            redCardsAway = 0,
            bookedPlayers = emptyList(),
            topFoulPlayers = emptyList(),
            indicators = emptyList(),
            automaticExplanation = "Aumento de faltas visitantes.",
            missingTelemetryNotes = emptyList(),
            windowBreakdown = emptyList(),
            methodology = "Competing risks",
            dataSource = DataProviderSource.API_FOOTBALL,
            lastUpdatedMs = 1_700_000_000_000L
        )
        val momAlert = MomentumAlert(
            id = "m_card_disc_away_14",
            matchId = "m_card",
            matchTitle = "RMA vs SEV",
            competitionName = "LaLiga",
            windowMinutes = 5,
            title = "ALERTA DISCIPLINARIA",
            description = "Sevilla acumula 5 faltas en los últimos 10 minutos.",
            favoredSide = TeamSide.AWAY,
            severity = AlertSeverity.HIGH,
            statisticalBasis = listOf("5 faltas en 10 min"),
            detectedAtMs = 1_700_000_000_000L
        )

        val result = ProbabilitySurgeDetector.evaluate(
            previousBaseline = emptyMap(),
            livePredictions = emptyList(),
            cardForecasts = listOf(cardForecast),
            momentumAlerts = listOf(momAlert),
            alreadyNotifiedIds = emptySet(),
            dismissedIds = emptySet()
        )

        assertEquals(1, result.priorityAlerts.size)
        val alert = result.priorityAlerts.first()
        assertEquals(RadarEventType.NEXT_CARD, alert.eventType)
        assertNull(alert.previousProbability)
        assertNull(alert.deltaProbability)
        assertEquals(0.46, alert.currentProbability, 1e-6)
        assertNotNull(result.snackbarCandidate)
    }
}
