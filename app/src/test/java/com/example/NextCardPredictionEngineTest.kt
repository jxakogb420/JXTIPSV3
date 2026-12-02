package com.example

import com.example.data.firebase.PredictionLog
import com.example.data.firebase.PredictionStatus
import com.example.domain.engine.NextCardPredictionEngine
import com.example.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class NextCardPredictionEngineTest {

    private fun buildMatch(
        id: String = "match_cards_1",
        minute: Int = 62,
        status: MatchStatus = MatchStatus.LIVE,
        homeScore: Int = 1,
        awayScore: Int = 1,
        statsHome: TeamStats = TeamStats(fouls = 10, yellowCards = 2, redCards = 0),
        statsAway: TeamStats = TeamStats(fouls = 14, yellowCards = 3, redCards = 0),
        events: List<MatchEvent> = emptyList(),
        timeline: List<MatchTimePoint> = emptyList(),
        referee: RefereeInfo? = RefereeInfo(name = "M. Oliver", avgCardsPerMatch = 4.6)
    ): MatchSnapshot {
        val comp = CompetitionCatalog.byId("eng_1")!!
        return MatchSnapshot(
            id = id,
            competition = comp,
            season = "2026/27",
            roundOrMatchday = "J24",
            isKnockout = false,
            status = status,
            minute = minute,
            clockDisplay = "$minute'",
            homeTeamId = "1",
            homeTeamName = "Arsenal",
            homeShortName = "ARS",
            homeLogoUrl = null,
            awayTeamId = "2",
            awayTeamName = "Chelsea",
            awayShortName = "CHE",
            awayLogoUrl = null,
            homeScore = homeScore,
            awayScore = awayScore,
            halfTimeHomeScore = 0,
            halfTimeAwayScore = 1,
            startTimeIso = "",
            startTimeEpochMs = 0L,
            statsHome = statsHome,
            statsAway = statsAway,
            events = events,
            timeline = timeline,
            odds = null,
            lastUpdatedMs = 1_700_000_000_000L,
            dataSource = DataProviderSource.API_FOOTBALL,
            missingMetrics = emptyList(),
            referee = referee
        )
    }

    private fun timePoint(minute: Int, homeFouls: Int, awayFouls: Int, homeCards: Int = 1, awayCards: Int = 1): MatchTimePoint {
        return MatchTimePoint(
            minute = minute,
            homeCorners = 3,
            awayCorners = 2,
            homeShots = 6,
            awayShots = 5,
            homeDangerousAttacks = 20,
            awayDangerousAttacks = 18,
            homePressureIndex = 52f,
            awayPressureIndex = 48f,
            homeFouls = homeFouls,
            awayFouls = awayFouls,
            homeCards = homeCards,
            awayCards = awayCards
        )
    }

    @Test
    fun `competing risks probabilities sum to one and scale monotonically across windows`() {
        val timeline = listOf(
            timePoint(minute = 50, homeFouls = 8, awayFouls = 9),
            timePoint(minute = 55, homeFouls = 9, awayFouls = 11),
            timePoint(minute = 60, homeFouls = 10, awayFouls = 14)
        )
        val match = buildMatch(minute = 60, timeline = timeline)

        val forecast = NextCardPredictionEngine.analyzeNextCard(
            match = match,
            window = PredictionWindow.MIN_5,
            recentSnapshots = timeline
        )

        assertTrue(forecast.hasSufficientData)
        assertNotNull(forecast.anyCardProbability)
        assertNotNull(forecast.homeCardProbability)
        assertNotNull(forecast.awayCardProbability)
        assertNotNull(forecast.noCardProbability)

        assertEquals(4, forecast.windowBreakdown.size)
        forecast.windowBreakdown.forEach { w ->
            val sum = w.homeCardProbability + w.awayCardProbability + w.noCardProbability
            assertEquals("Competing risks must sum to 1.0 for ${w.window}", 1.0, sum, 1e-6)
            assertEquals(w.anyCardProbability, w.homeCardProbability + w.awayCardProbability, 1e-6)
        }

        val sortedProbs = forecast.windowBreakdown.sortedBy { it.window.minutes }.map { it.anyCardProbability }
        for (i in 0 until sortedProbs.lastIndex) {
            assertTrue(
                "Window probability should increase monotonically (${sortedProbs[i]} < ${sortedProbs[i + 1]})",
                sortedProbs[i] < sortedProbs[i + 1]
            )
        }
    }

    @Test
    fun `real foul spike increases card probability and triggers disciplinary alert for offending side`() {
        val calmTimeline = listOf(
            timePoint(minute = 52, homeFouls = 8, awayFouls = 7),
            timePoint(minute = 62, homeFouls = 9, awayFouls = 8)
        )
        val calmMatch = buildMatch(
            minute = 62,
            statsHome = TeamStats(fouls = 9, yellowCards = 1),
            statsAway = TeamStats(fouls = 8, yellowCards = 1),
            timeline = calmTimeline
        )
        val calmForecast = NextCardPredictionEngine.analyzeNextCard(calmMatch, PredictionWindow.MIN_5, calmTimeline)

        // El visitante comete 6 faltas en los últimos 10 minutos (8 -> 14)
        val spikeTimeline = listOf(
            timePoint(minute = 52, homeFouls = 8, awayFouls = 8),
            timePoint(minute = 57, homeFouls = 8, awayFouls = 11),
            timePoint(minute = 62, homeFouls = 9, awayFouls = 14)
        )
        val spikeMatch = buildMatch(
            minute = 62,
            statsHome = TeamStats(fouls = 9, yellowCards = 1),
            statsAway = TeamStats(fouls = 14, yellowCards = 2),
            timeline = spikeTimeline
        )
        val spikeForecast = NextCardPredictionEngine.analyzeNextCard(spikeMatch, PredictionWindow.MIN_5, spikeTimeline)

        assertTrue(spikeForecast.anyCardProbability!! > calmForecast.anyCardProbability!!)
        assertEquals(TeamSide.AWAY, spikeForecast.highestRiskSide)
        assertEquals(6, spikeForecast.foulsLast10Away)
        assertEquals(3, spikeForecast.foulsLast5Away)

        val alerts = NextCardPredictionEngine.detectDisciplinaryAlerts(spikeMatch, spikeTimeline, spikeForecast)
        assertEquals(1, alerts.size)
        assertEquals("ALERTA DISCIPLINARIA", alerts.first().title)
        assertEquals(TeamSide.AWAY, alerts.first().favoredSide)
        assertTrue(alerts.first().description.contains("6 faltas"))
    }

    @Test
    fun `missing fouls and card telemetry returns DATOS INSUFICIENTES without fake percentages`() {
        val matchNoDiscipline = buildMatch(
            minute = 48,
            statsHome = TeamStats(possessionPct = 54, shotsTotal = 6, cornersTotal = 3),
            statsAway = TeamStats(possessionPct = 46, shotsTotal = 4, cornersTotal = 2),
            events = emptyList(),
            timeline = emptyList(),
            referee = null
        )

        val forecast = NextCardPredictionEngine.analyzeNextCard(
            match = matchNoDiscipline,
            window = PredictionWindow.MIN_5,
            recentSnapshots = emptyList()
        )

        assertFalse(forecast.hasSufficientData)
        assertNull(forecast.anyCardProbability)
        assertNull(forecast.homeCardProbability)
        assertNull(forecast.awayCardProbability)
        assertNull(forecast.noCardProbability)
        assertEquals("DATOS INSUFICIENTES", forecast.disciplinaryIntensityLabel)
        assertTrue(forecast.automaticExplanation.contains("DATOS INSUFICIENTES"))
        assertTrue(forecast.windowBreakdown.isEmpty())

        val alerts = NextCardPredictionEngine.detectDisciplinaryAlerts(matchNoDiscipline, emptyList(), forecast)
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun `duplicate card events are deduplicated before counting booked players`() {
        val duplicateEvents = listOf(
            MatchEvent(minute = 34, type = MatchEventType.YELLOW_CARD, side = TeamSide.HOME, playerName = "Declan Rice", detail = "Foul"),
            MatchEvent(minute = 34, type = MatchEventType.YELLOW_CARD, side = TeamSide.HOME, playerName = " declan rice ", detail = "Duplicate feed"),
            MatchEvent(minute = 51, type = MatchEventType.YELLOW_CARD, side = TeamSide.AWAY, playerName = "Caicedo", detail = "Tactical foul")
        )
        val match = buildMatch(
            minute = 55,
            statsHome = TeamStats(fouls = 7),
            statsAway = TeamStats(fouls = 9),
            events = duplicateEvents
        )

        val forecast = NextCardPredictionEngine.analyzeNextCard(match, PredictionWindow.MIN_5, emptyList())
        assertTrue(forecast.hasSufficientData)
        assertEquals(1, forecast.yellowCardsHome)
        assertEquals(1, forecast.yellowCardsAway)
        val rice = forecast.bookedPlayers.first { it.playerName.equals("Declan Rice", ignoreCase = true) }
        assertEquals(1, rice.yellowCards)
    }

    @Test
    fun `evaluatePendingRadarOutcomes settles NEXT_CARD as WON on real card and LOST after window passes`() {
        val pendingWonLog = PredictionLog(
            id = "log_won_1",
            matchId = "m_1",
            market = RadarEventType.NEXT_CARD.name,
            selection = "Próxima tarjeta (5 min)",
            minute = 60L,
            modelProbability = 0.34,
            status = PredictionStatus.PENDING.name
        )
        val pendingLostLog = PredictionLog(
            id = "log_lost_1",
            matchId = "m_2",
            market = RadarEventType.NEXT_CARD.name,
            selection = "Próxima tarjeta (5 min)",
            minute = 60L,
            modelProbability = 0.28,
            status = PredictionStatus.PENDING.name
        )

        val matchWithCard = buildMatch(
            id = "m_1",
            minute = 65,
            events = listOf(
                MatchEvent(minute = 64, type = MatchEventType.YELLOW_CARD, side = TeamSide.AWAY, playerName = "Enzo", detail = "Falta")
            )
        )
        val matchWithoutCardAfterWindow = buildMatch(
            id = "m_2",
            minute = 68,
            statsHome = TeamStats(fouls = 8, yellowCards = 1),
            statsAway = TeamStats(fouls = 9, yellowCards = 1),
            events = listOf(
                MatchEvent(minute = 22, type = MatchEventType.YELLOW_CARD, side = TeamSide.HOME, playerName = "Saliba", detail = "Falta")
            )
        )

        val decisions = NextCardPredictionEngine.evaluatePendingRadarOutcomes(
            pendingLogs = listOf(pendingWonLog, pendingLostLog),
            matchesById = mapOf("m_1" to matchWithCard, "m_2" to matchWithoutCardAfterWindow)
        )

        assertEquals(2, decisions.size)
        val byId = decisions.associate { it.first.id to it.second }
        assertEquals(PredictionStatus.WON, byId["log_won_1"])
        assertEquals(PredictionStatus.LOST, byId["log_lost_1"])
    }
}
