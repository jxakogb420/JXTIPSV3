package com.example.domain.model

enum class PredictionWindow(val minutes: Int, val label: String) {
    MIN_3(3, "Próximos 3 min"),
    MIN_5(5, "Próximos 5 min"),
    MIN_10(10, "Próximos 10 min"),
    MIN_15(15, "Próximos 15 min")
}

enum class RadarEventType(val label: String) {
    NEXT_CORNER("Próximo córner"),
    NEXT_GOAL("Próximo gol"),
    NEXT_SHOT("Próximo remate"),
    NEXT_SHOT_ON_TARGET("Próximo remate a puerta"),
    NEXT_CARD("Próxima tarjeta"),
    NEXT_FOUL("Próxima falta"),
    DANGEROUS_ATTACK("Ataque peligroso"),
    HOME_GOAL("Gol del equipo local"),
    AWAY_GOAL("Gol del equipo visitante"),
    NO_RELEVANT_EVENT("Ningún acontecimiento relevante")
}

enum class ConfidenceLevel(val label: String) {
    ALTA("Alta"),
    MEDIA("Media"),
    BAJA("Baja")
}

data class RadarPrediction(
    val matchId: String,
    val matchTitle: String,
    val competitionName: String,
    val minute: Int,
    val eventType: RadarEventType,
    val probability: Double,
    val favoredSide: TeamSide,
    val window: PredictionWindow,
    val confidence: ConfidenceLevel,
    val recentTrend: String,
    val justifications: List<String>,
    val methodology: String
)

enum class MarketCategory(val label: String) {
    CORNERS("Córners"),
    SHOTS("Remates"),
    GOALS("Goles"),
    CARDS("Disciplina"),
    OTHER("Otros mercados")
}

data class MarketAnalysis(
    val matchId: String,
    val matchTitle: String,
    val competitionName: String,
    val category: MarketCategory,
    val marketName: String,
    val selection: String,
    val modelProbability: Double,
    val fairOdds: Double,
    val realDecimalOdds: Double? = null,
    val impliedProbability: Double? = null,
    val expectedValue: Double? = null,
    val edgePointsPct: Double? = null,
    val confidence: ConfidenceLevel,
    val methodology: String,
    val statisticalDrivers: List<String>,
    val mainRisks: List<String> = emptyList(),
    val correlationGroup: String = "",
    val selectionRankScore: Double = modelProbability,
    val hasIndividualEvidence: Boolean = true,
    val dataSufficiencyNote: String? = null
)

enum class ValueRadarCategory(val label: String) {
    ALL("Todos"),
    CORNERS("Córners"),
    GOALS("Goles"),
    SHOTS("Remates"),
    CARDS("Tarjetas"),
    DOUBLE_CHANCE("Doble Oportunidad")
}

data class ValueBetOpportunity(
    val matchId: String,
    val matchTitle: String,
    val competitionName: String,
    val marketName: String,
    val selection: String,
    val bookmaker: String,
    val oddsUpdatedAtMs: Long,
    val realDecimalOdds: Double,
    val impliedProbability: Double,
    val modelProbability: Double,
    val probabilityDifference: Double,
    val expectedValue: Double,
    val safetyMargin: Double,
    val confidence: ConfidenceLevel,
    val isConfirmedValueBet: Boolean,
    val statusLabel: String,
    val methodology: String,
    val supportingStats: List<String> = emptyList(),
    val mainRisks: List<String> = emptyList(),
    val radarCategory: ValueRadarCategory = ValueRadarCategory.GOALS
)

enum class TeamTrendCategory(val label: String) {
    CORNERS("Córners"),
    GOALS("Goles"),
    CARDS("Tarjetas"),
    FIRST_HALF("1er Tiempo"),
    RECENT_FORM("Forma 5P"),
    HOME_AWAY_SPLIT("Local vs Visitante")
}

data class DailyTeamTrend(
    val teamId: String,
    val teamName: String,
    val matchId: String,
    val matchTitle: String,
    val competitionName: String,
    val category: TeamTrendCategory,
    val headline: String,
    val metricValue: String,
    val contextDetail: String,
    val sampleSize: Int,
    val strengthScore: Double
)

enum class AlertSeverity {
    INFO,
    MODERATE,
    HIGH
}

data class MomentumAlert(
    val id: String,
    val matchId: String,
    val matchTitle: String,
    val competitionName: String,
    val windowMinutes: Int,
    val title: String,
    val description: String,
    val favoredSide: TeamSide,
    val severity: AlertSeverity,
    val statisticalBasis: List<String>,
    val detectedAtMs: Long
)

data class CalibrationBucket(
    val label: String,
    val midpointProb: Double,
    val actualHitRate: Double,
    val sampleCount: Int
)

data class ModelPerformanceSummary(
    val totalLogged: Int,
    val settledCount: Int,
    val pendingCount: Int,
    val wonCount: Int,
    val lostCount: Int,
    val hitRate: Double,
    val brierScore: Double?,
    val logLoss: Double?,
    val averageExpectedValue: Double?,
    val simulatedRoiPct: Double?,
    val calibrationBuckets: List<CalibrationBucket>
)

enum class RadarMarketFilter(val label: String) {
    ALL("Todos"),
    CARDS("Tarjetas"),
    CORNERS("Córners"),
    SHOTS("Remates"),
    GOALS("Goles")
}

data class CardWindowProbabilities(
    val window: PredictionWindow,
    val anyCardProbability: Double,
    val homeCardProbability: Double,
    val awayCardProbability: Double,
    val noCardProbability: Double
)

data class CardIndicatorItem(
    val label: String,
    val value: String,
    val isAvailable: Boolean = true
)

data class NextCardForecast(
    val matchId: String,
    val matchTitle: String,
    val competitionName: String,
    val minute: Int,
    val window: PredictionWindow,
    val hasSufficientData: Boolean,
    val anyCardProbability: Double?,
    val homeCardProbability: Double?,
    val awayCardProbability: Double?,
    val noCardProbability: Double?,
    val highestRiskSide: TeamSide,
    val confidence: ConfidenceLevel,
    val disciplinaryIntensityLabel: String,
    val recentTrendLabel: String,
    val refereeLabel: String,
    val totalFoulsHome: Int?,
    val totalFoulsAway: Int?,
    val foulsLast5Home: Int?,
    val foulsLast5Away: Int?,
    val foulsLast10Home: Int?,
    val foulsLast10Away: Int?,
    val foulsLast15Home: Int?,
    val foulsLast15Away: Int?,
    val yellowCardsHome: Int?,
    val yellowCardsAway: Int?,
    val redCardsHome: Int?,
    val redCardsAway: Int?,
    val bookedPlayers: List<PlayerDisciplineStat>,
    val topFoulPlayers: List<PlayerDisciplineStat>,
    val indicators: List<CardIndicatorItem>,
    val automaticExplanation: String,
    val missingTelemetryNotes: List<String>,
    val windowBreakdown: List<CardWindowProbabilities>,
    val methodology: String,
    val dataSource: DataProviderSource,
    val lastUpdatedMs: Long
)

data class ProbabilitySurgeEvent(
    val id: String,
    val matchId: String,
    val matchTitle: String,
    val competitionName: String,
    val minute: Int,
    val eventType: RadarEventType,
    val window: PredictionWindow,
    val previousProbability: Double?,
    val currentProbability: Double,
    val deltaProbability: Double?,
    val favoredSide: TeamSide,
    val severity: AlertSeverity,
    val title: String,
    val reason: String,
    val detectedAtMs: Long
)

data class MatchContextAdjustments(
    val goalsHomeMultiplier: Double = 1.0,
    val goalsAwayMultiplier: Double = 1.0,
    val cornersMultiplier: Double = 1.0,
    val shotsMultiplier: Double = 1.0,
    val cardsMultiplier: Double = 1.0,
    val homeStrengthLogitShift: Double = 0.0,
    val riskWarnings: List<String> = emptyList(),
    val cardsDrivers: List<String> = emptyList()
)

data class MatchContextReport(
    val isDerbyOrRivalry: Boolean,
    val dataCompletenessPct: Int,
    val competitionProfileLabel: String,
    val homeFormSummaryLabel: String,
    val awayFormSummaryLabel: String,
    val venueHomeAdvantageLabel: String,
    val refereeSummaryLabel: String,
    val lineupsAvailabilityLabel: String,
    val tacticalMatchupLabel: String,
    val scheduleFatigueLabel: String,
    val specialContextLabel: String,
    val relevantDrivers: List<String>,
    val missingContextNotes: List<String>,
    val marketAdjustments: MatchContextAdjustments
)



