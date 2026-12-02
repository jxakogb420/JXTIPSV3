package com.example.domain.model

enum class DataProviderSource(val label: String) {
    API_FOOTBALL("API-Football v3"),
    SPORTMONKS("Sportmonks v3"),
    SPORTRADAR("Sportradar v4"),
    ESPN_LIVE("ESPN Live Feed"),
    OPEN_LIGA_DB("OpenLigaDB"),
    CACHED("Caché Local (Room)"),
    NONE("Sin proveedor conectado")
}

enum class ConnectionStatus(val label: String) {
    CONNECTED("CONECTADO"),
    SYNCING("ACTUALIZANDO"),
    RATE_LIMITED("LÍMITE DE CUOTA"),
    OFFLINE("SIN CONEXIÓN"),
    ERROR("ERROR DE CONEXIÓN")
}

enum class MatchStatus(val label: String) {
    LIVE("EN VIVO"),
    HALFTIME("DESCANSO"),
    SCHEDULED("PENDIENTE"),
    POSTPONED("APLAZADO"),
    FINISHED("FINALIZADO")
}

enum class HalfFilter(val label: String) {
    FULL_MATCH("Partido completo"),
    FIRST_HALF("1er tiempo"),
    SECOND_HALF("2do tiempo")
}

enum class TeamSide(val label: String) {
    HOME("Local"),
    AWAY("Visitante"),
    NEUTRAL("Equilibrado")
}

data class TeamStats(
    val possessionPct: Int? = null,
    val shotsTotal: Int? = null,
    val shotsOnTarget: Int? = null,
    val shotsOffTarget: Int? = null,
    val shotsBlocked: Int? = null,
    val cornersTotal: Int? = null,
    val cornersFirstHalf: Int? = null,
    val cornersSecondHalf: Int? = null,
    val yellowCards: Int? = null,
    val redCards: Int? = null,
    val fouls: Int? = null,
    val attacks: Int? = null,
    val dangerousAttacks: Int? = null,
    val crosses: Int? = null,
    val freeKicks: Int? = null,
    val penalties: Int? = null,
    val substitutions: Int? = null,
    val expectedGoals: Double? = null,
    val territorialPressurePct: Int? = null
)

enum class MatchEventType(val label: String) {
    GOAL("Gol"),
    YELLOW_CARD("Tarjeta amarilla"),
    RED_CARD("Tarjeta roja"),
    SUBSTITUTION("Sustitución"),
    PENALTY("Penal"),
    CORNER("Córner")
}

data class MatchEvent(
    val minute: Int,
    val type: MatchEventType,
    val side: TeamSide,
    val playerName: String? = null,
    val detail: String = ""
)

data class BookmakerOdds(
    val bookmakerName: String,
    val sourceName: String,
    val updatedAtEpochMs: Long,
    val homeWin: Double? = null,
    val draw: Double? = null,
    val awayWin: Double? = null,
    val over15: Double? = null,
    val under15: Double? = null,
    val over25: Double? = null,
    val under25: Double? = null,
    val over35: Double? = null,
    val under35: Double? = null,
    val bttsYes: Double? = null,
    val bttsNo: Double? = null,
    val cornersOver95: Double? = null,
    val cornersUnder95: Double? = null
)

data class RefereeInfo(
    val name: String,
    val avgCardsPerMatch: Double? = null
)

data class PlayerDisciplineStat(
    val playerName: String,
    val teamSide: TeamSide,
    val foulsCommitted: Int? = null,
    val yellowCards: Int = 0,
    val redCards: Int = 0
)

data class MatchTimePoint(
    val minute: Int,
    val homeCorners: Int,
    val awayCorners: Int,
    val homeShots: Int,
    val awayShots: Int,
    val homeDangerousAttacks: Int,
    val awayDangerousAttacks: Int,
    val homePressureIndex: Float,
    val awayPressureIndex: Float,
    val homeFouls: Int? = null,
    val awayFouls: Int? = null,
    val homeCards: Int? = null,
    val awayCards: Int? = null
)

data class SeasonRecord(
    val wins: Int,
    val draws: Int,
    val losses: Int
)

enum class AbsencePosition {
    GOALKEEPER,
    DEFENSE,
    MIDFIELD,
    ATTACK,
    UNKNOWN
}

data class AbsenceEntry(
    val playerName: String,
    val position: AbsencePosition,
    val status: String
)

data class TeamAvailabilityContext(
    val confirmedFormation: String? = null,
    val lineupConfirmed: Boolean = false,
    val startersCount: Int = 0,
    val absences: List<AbsenceEntry> = emptyList()
)

data class VenueContext(
    val name: String? = null,
    val city: String? = null,
    val country: String? = null,
    val isArtificialTurf: Boolean? = null,
    val attendance: Int? = null,
    val weatherNote: String? = null
)

data class UpcomingFixtureSummary(
    val matchId: String,
    val dateEpochMs: Long,
    val competitionName: String,
    val isHigherPriorityCup: Boolean
)

data class MatchSnapshot(
    val id: String,
    val competition: CompetitionInfo,
    val season: String,
    val roundOrMatchday: String,
    val isKnockout: Boolean,
    val status: MatchStatus,
    val minute: Int,
    val clockDisplay: String,
    val homeTeamId: String,
    val homeTeamName: String,
    val homeShortName: String,
    val homeLogoUrl: String?,
    val awayTeamId: String,
    val awayTeamName: String,
    val awayShortName: String,
    val awayLogoUrl: String?,
    val homeScore: Int?,
    val awayScore: Int?,
    val halfTimeHomeScore: Int?,
    val halfTimeAwayScore: Int?,
    val startTimeIso: String,
    val startTimeEpochMs: Long,
    val statsHome: TeamStats,
    val statsAway: TeamStats,
    val events: List<MatchEvent>,
    val timeline: List<MatchTimePoint>,
    val odds: BookmakerOdds?,
    val lastUpdatedMs: Long,
    val dataSource: DataProviderSource,
    val missingMetrics: List<String>,
    val referee: RefereeInfo? = null,
    val playerDiscipline: List<PlayerDisciplineStat> = emptyList(),
    val homeRecord: SeasonRecord? = null,
    val awayRecord: SeasonRecord? = null,
    val homeFormSummary: String? = null,
    val awayFormSummary: String? = null,
    val venueName: String? = null,
    val venueContext: VenueContext? = null,
    val homeLeagueRank: Int? = null,
    val awayLeagueRank: Int? = null,
    val tieAggregateNote: String? = null,
    val homeAvailability: TeamAvailabilityContext? = null,
    val awayAvailability: TeamAvailabilityContext? = null,
    val headToHeadSummary: String? = null,
    val absencesNote: String? = null
)

data class HistoricalMatchSummary(
    val matchId: String,
    val dateIso: String,
    val competitionName: String,
    val opponentName: String,
    val isHome: Boolean,
    val goalsFor: Int,
    val goalsAgainst: Int,
    val cornersFor: Int?,
    val shotsFor: Int?,
    val shotsOnTargetFor: Int?,
    val cardsFor: Int?,
    val eventEpochMs: Long? = null
)

data class TeamHistoricalProfile(
    val teamId: String,
    val teamName: String,
    val sampleSize: Int,
    val matches: List<HistoricalMatchSummary>,
    val avgGoalsFor: Double,
    val avgGoalsAgainst: Double,
    val last5AvgGoalsFor: Double? = null,
    val last5AvgGoalsAgainst: Double? = null,
    val homeAvgGoalsFor: Double?,
    val homeAvgGoalsAgainst: Double? = null,
    val awayAvgGoalsFor: Double?,
    val awayAvgGoalsAgainst: Double? = null,
    val avgCorners: Double?,
    val avgCornersFirstHalf: Double?,
    val avgShots: Double?,
    val avgShotsOnTarget: Double?,
    val avgCards: Double?,
    val dataSource: DataProviderSource,
    val missingNote: String?,
    val upcomingFixtures: List<UpcomingFixtureSummary> = emptyList()
)
