package com.example.data.remote

import com.squareup.moshi.FromJson
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import com.squareup.moshi.ToJson

/**
 * Representa valores JSON polimórficos (p. ej. `14`, `"58%"`, `1.45`, `{"value": 2}` o `null`)
 * frecuentes en estadísticas en vivo de API-Football, Sportmonks y ESPN.
 */
data class FlexibleScalar(val raw: String?) {
    fun asInt(): Int? = raw?.replace("%", "")?.trim()?.toDoubleOrNull()?.toInt()
    fun asDouble(): Double? = raw?.replace("%", "")?.trim()?.toDoubleOrNull()
    fun asText(): String? = raw?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
}

class FlexibleScalarJsonAdapter {
    @FromJson
    fun fromJson(reader: JsonReader): FlexibleScalar? {
        return when (reader.peek()) {
            JsonReader.Token.NULL -> {
                reader.nextNull<Unit>()
                null
            }
            JsonReader.Token.STRING -> FlexibleScalar(reader.nextString())
            JsonReader.Token.NUMBER -> FlexibleScalar(reader.nextString())
            JsonReader.Token.BOOLEAN -> FlexibleScalar(reader.nextBoolean().toString())
            JsonReader.Token.BEGIN_OBJECT -> {
                var extracted: String? = null
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "value", "displayValue", "total", "goals" -> {
                            extracted = readPrimitiveAsString(reader)
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                FlexibleScalar(extracted)
            }
            else -> {
                reader.skipValue()
                null
            }
        }
    }

    @ToJson
    fun toJson(writer: JsonWriter, value: FlexibleScalar?) {
        if (value?.raw == null) {
            writer.nullValue()
        } else {
            writer.value(value.raw)
        }
    }

    private fun readPrimitiveAsString(reader: JsonReader): String? = when (reader.peek()) {
        JsonReader.Token.NULL -> {
            reader.nextNull<Unit>()
            null
        }
        JsonReader.Token.STRING -> reader.nextString()
        JsonReader.Token.NUMBER -> reader.nextString()
        JsonReader.Token.BOOLEAN -> reader.nextBoolean().toString()
        else -> {
            reader.skipValue()
            null
        }
    }
}

// ============================================================================
// 1. API-FOOTBALL v3 DTOs (https://v3.football.api-sports.io/)
// ============================================================================

@JsonClass(generateAdapter = true)
data class ApiFootballFixturesResponseDto(
    val results: Int? = null,
    val response: List<ApiFootballFixtureItemDto>? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballFixtureItemDto(
    val fixture: ApiFootballFixtureDto? = null,
    val league: ApiFootballLeagueDto? = null,
    val teams: ApiFootballTeamsDto? = null,
    val goals: ApiFootballGoalsDto? = null,
    val score: ApiFootballScoreDto? = null,
    val events: List<ApiFootballEventDto>? = null,
    val statistics: List<ApiFootballTeamStatsEntryDto>? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballFixtureDto(
    val id: Int? = null,
    val referee: String? = null,
    val date: String? = null,
    val timestamp: Long? = null,
    val status: ApiFootballStatusDto? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballStatusDto(
    val long: String? = null,
    val short: String? = null,
    val elapsed: Int? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballLeagueDto(
    val id: Int? = null,
    val name: String? = null,
    val country: String? = null,
    val season: Int? = null,
    val round: String? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballTeamsDto(
    val home: ApiFootballTeamDto? = null,
    val away: ApiFootballTeamDto? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballTeamDto(
    val id: Int? = null,
    val name: String? = null,
    val logo: String? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballGoalsDto(
    val home: Int? = null,
    val away: Int? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballScoreDto(
    val halftime: ApiFootballGoalsDto? = null,
    val fulltime: ApiFootballGoalsDto? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballStatisticsResponseDto(
    val results: Int? = null,
    val response: List<ApiFootballTeamStatsEntryDto>? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballTeamStatsEntryDto(
    val team: ApiFootballTeamDto? = null,
    val statistics: List<ApiFootballStatItemDto>? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballStatItemDto(
    val type: String? = null,
    val value: FlexibleScalar? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballEventsResponseDto(
    val results: Int? = null,
    val response: List<ApiFootballEventDto>? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballEventDto(
    val time: ApiFootballEventTimeDto? = null,
    val team: ApiFootballTeamDto? = null,
    val player: ApiFootballEventPlayerDto? = null,
    val type: String? = null,
    val detail: String? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballEventTimeDto(
    val elapsed: Int? = null,
    val extra: Int? = null
)

@JsonClass(generateAdapter = true)
data class ApiFootballEventPlayerDto(
    val id: Int? = null,
    val name: String? = null
)

// ============================================================================
// 2. SPORTMONKS v3 DTOs (https://api.sportmonks.com/v3/football/)
// ============================================================================

@JsonClass(generateAdapter = true)
data class SportmonksLivescoresResponseDto(
    val data: List<SportmonksFixtureDto>? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksFixtureDto(
    val id: Long? = null,
    @Json(name = "league_id") val leagueId: Int? = null,
    @Json(name = "season_id") val seasonId: Int? = null,
    val name: String? = null,
    @Json(name = "starting_at") val startingAt: String? = null,
    @Json(name = "starting_at_timestamp") val startingAtTimestamp: Long? = null,
    val state: SportmonksStateDto? = null,
    val league: SportmonksLeagueDto? = null,
    val participants: List<SportmonksParticipantDto>? = null,
    val scores: List<SportmonksScoreEntryDto>? = null,
    val statistics: List<SportmonksStatEntryDto>? = null,
    val events: List<SportmonksEventDto>? = null,
    val periods: List<SportmonksPeriodDto>? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksStateDto(
    val id: Int? = null,
    val state: String? = null,
    @Json(name = "short_name") val shortName: String? = null,
    val name: String? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksLeagueDto(
    val id: Int? = null,
    val name: String? = null,
    @Json(name = "short_code") val shortCode: String? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksParticipantDto(
    val id: Long? = null,
    val name: String? = null,
    @Json(name = "short_code") val shortCode: String? = null,
    @Json(name = "image_path") val imagePath: String? = null,
    val meta: SportmonksParticipantMetaDto? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksParticipantMetaDto(
    val location: String? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksScoreEntryDto(
    @Json(name = "participant_id") val participantId: Long? = null,
    val description: String? = null,
    val score: SportmonksScoreDetailDto? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksScoreDetailDto(
    val goals: Int? = null,
    val participant: String? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksStatEntryDto(
    @Json(name = "type_id") val typeId: Int? = null,
    @Json(name = "participant_id") val participantId: Long? = null,
    val location: String? = null,
    val data: SportmonksStatDataDto? = null,
    val type: SportmonksStatTypeDto? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksStatDataDto(
    val value: FlexibleScalar? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksStatTypeDto(
    val id: Int? = null,
    val name: String? = null,
    val code: String? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksEventDto(
    @Json(name = "participant_id") val participantId: Long? = null,
    val minute: Int? = null,
    @Json(name = "extra_minute") val extraMinute: Int? = null,
    @Json(name = "player_name") val playerName: String? = null,
    @Json(name = "addition") val addition: String? = null,
    val info: String? = null,
    val type: SportmonksStatTypeDto? = null
)

@JsonClass(generateAdapter = true)
data class SportmonksPeriodDto(
    val ticking: Boolean? = null,
    val minutes: Int? = null
)

// ============================================================================
// 3. SPORTRADAR SOCCER v4 DTOs (https://api.sportradar.com/soccer/trial/v4/)
// ============================================================================

@JsonClass(generateAdapter = true)
data class SportradarLiveSummariesResponseDto(
    val summaries: List<SportradarSummaryDto>? = null
)

@JsonClass(generateAdapter = true)
data class SportradarSummaryDto(
    @Json(name = "sport_event") val sportEvent: SportradarSportEventDto? = null,
    @Json(name = "sport_event_status") val sportEventStatus: SportradarSportEventStatusDto? = null,
    val statistics: SportradarStatisticsDto? = null
)

@JsonClass(generateAdapter = true)
data class SportradarSportEventDto(
    val id: String? = null,
    @Json(name = "start_time") val startTime: String? = null,
    @Json(name = "sport_event_context") val context: SportradarContextDto? = null,
    val competitors: List<SportradarCompetitorDto>? = null
)

@JsonClass(generateAdapter = true)
data class SportradarContextDto(
    val competition: SportradarCompetitionDto? = null,
    val season: SportradarSeasonDto? = null,
    val round: SportradarRoundDto? = null
)

@JsonClass(generateAdapter = true)
data class SportradarCompetitionDto(
    val id: String? = null,
    val name: String? = null
)

@JsonClass(generateAdapter = true)
data class SportradarSeasonDto(
    val id: String? = null,
    val name: String? = null,
    val year: String? = null
)

@JsonClass(generateAdapter = true)
data class SportradarRoundDto(
    val number: Int? = null,
    val name: String? = null
)

@JsonClass(generateAdapter = true)
data class SportradarCompetitorDto(
    val id: String? = null,
    val name: String? = null,
    val abbreviation: String? = null,
    val qualifier: String? = null
)

@JsonClass(generateAdapter = true)
data class SportradarSportEventStatusDto(
    val status: String? = null,
    @Json(name = "match_status") val matchStatus: String? = null,
    @Json(name = "home_score") val homeScore: Int? = null,
    @Json(name = "away_score") val awayScore: Int? = null,
    val clock: SportradarClockDto? = null,
    @Json(name = "period_scores") val periodScores: List<SportradarPeriodScoreDto>? = null
)

@JsonClass(generateAdapter = true)
data class SportradarClockDto(
    val played: String? = null
)

@JsonClass(generateAdapter = true)
data class SportradarPeriodScoreDto(
    @Json(name = "home_score") val homeScore: Int? = null,
    @Json(name = "away_score") val awayScore: Int? = null,
    val type: String? = null,
    val number: Int? = null
)

@JsonClass(generateAdapter = true)
data class SportradarStatisticsDto(
    val totals: SportradarTotalsDto? = null
)

@JsonClass(generateAdapter = true)
data class SportradarTotalsDto(
    val competitors: List<SportradarStatCompetitorDto>? = null
)

@JsonClass(generateAdapter = true)
data class SportradarStatCompetitorDto(
    val id: String? = null,
    val qualifier: String? = null,
    val statistics: SportradarTeamStatsValuesDto? = null
)

@JsonClass(generateAdapter = true)
data class SportradarTeamStatsValuesDto(
    @Json(name = "ball_possession") val ballPossession: Int? = null,
    @Json(name = "shots_total") val shotsTotal: Int? = null,
    @Json(name = "shots_on_target") val shotsOnTarget: Int? = null,
    @Json(name = "shots_off_target") val shotsOffTarget: Int? = null,
    @Json(name = "shots_blocked") val shotsBlocked: Int? = null,
    @Json(name = "corner_kicks") val cornerKicks: Int? = null,
    @Json(name = "yellow_cards") val yellowCards: Int? = null,
    @Json(name = "red_cards") val redCards: Int? = null,
    val fouls: Int? = null,
    @Json(name = "dangerous_attacks") val dangerousAttacks: Int? = null,
    val attacks: Int? = null,
    @Json(name = "free_kicks") val freeKicks: Int? = null,
    val substitutions: Int? = null
)

// ============================================================================
// 4. THE ODDS API v4 DTOs (https://api.the-odds-api.com/v4/)
// ============================================================================

@JsonClass(generateAdapter = true)
data class OddsEventDto(
    val id: String? = null,
    @Json(name = "home_team") val homeTeam: String? = null,
    @Json(name = "away_team") val awayTeam: String? = null,
    val bookmakers: List<OddsBookmakerDto>? = null
)

@JsonClass(generateAdapter = true)
data class OddsBookmakerDto(
    val key: String? = null,
    val title: String? = null,
    val markets: List<OddsMarketDto>? = null
)

@JsonClass(generateAdapter = true)
data class OddsMarketDto(
    val key: String? = null,
    val outcomes: List<OddsOutcomeDto>? = null
)

@JsonClass(generateAdapter = true)
data class OddsOutcomeDto(
    val name: String? = null,
    val price: Double? = null,
    val point: Double? = null
)

// ============================================================================
// 5. ESPN LIVE SOCCER DTOs (https://site.api.espn.com/)
// ============================================================================

@JsonClass(generateAdapter = true)
data class EspnScoreboardDto(
    val leagues: List<EspnLeagueDto>? = null,
    val events: List<EspnEventDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnTeamScheduleDto(
    val events: List<EspnEventDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnLeagueDto(
    val season: EspnSeasonDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnSeasonDto(
    val displayName: String? = null,
    val slug: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnLeagueMetaDto(
    val id: String? = null,
    val abbreviation: String? = null,
    val shortName: String? = null,
    val slug: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnEventDto(
    val id: String? = null,
    val date: String? = null,
    val season: EspnSeasonDto? = null,
    val league: EspnLeagueMetaDto? = null,
    val competitions: List<EspnCompetitionDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnCompetitionDto(
    val status: EspnStatusDto? = null,
    val competitors: List<EspnCompetitorDto>? = null,
    val notes: List<EspnNoteDto>? = null,
    val venue: EspnVenueDto? = null,
    val odds: List<EspnPickcenterItemDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnNoteDto(
    val headline: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnVenueDto(
    val fullName: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnStatusDto(
    val displayClock: String? = null,
    val type: EspnStatusTypeDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnStatusTypeDto(
    val name: String? = null,
    val state: String? = null,
    val shortDetail: String? = null,
    val completed: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class EspnCompetitorDto(
    val homeAway: String? = null,
    val score: FlexibleScalar? = null,
    val team: EspnTeamDto? = null,
    val statistics: List<EspnStatItemDto>? = null,
    val records: List<EspnRecordDto>? = null,
    val linescores: List<EspnLinescoreDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnRecordDto(
    val name: String? = null,
    val type: String? = null,
    val summary: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnLinescoreDto(
    val value: FlexibleScalar? = null,
    val period: Int? = null
)

@JsonClass(generateAdapter = true)
data class EspnTeamDto(
    val id: String? = null,
    val displayName: String? = null,
    val shortDisplayName: String? = null,
    val abbreviation: String? = null,
    val logo: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnStatItemDto(
    val name: String? = null,
    val displayValue: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnSummaryDto(
    val boxscore: EspnBoxscoreDto? = null,
    val keyEvents: List<EspnKeyEventDto>? = null,
    val gameInfo: EspnGameInfoDto? = null,
    val injuries: List<EspnTeamInjuriesDto>? = null,
    val headToHeadGames: List<EspnH2HGroupDto>? = null,
    val pickcenter: List<EspnPickcenterItemDto>? = null,
    val odds: List<EspnPickcenterItemDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnTeamDetailResponseDto(
    val team: EspnTeamDetailDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnTeamDetailDto(
    val id: String? = null,
    val defaultLeague: EspnTeamDefaultLeagueDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnTeamDefaultLeagueDto(
    val slug: String? = null,
    val name: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnPickcenterItemDto(
    val provider: EspnPickcenterProviderDto? = null,
    val homeTeamOdds: EspnTeamOddsSideDto? = null,
    val awayTeamOdds: EspnTeamOddsSideDto? = null,
    val drawOdds: EspnTeamOddsSideDto? = null,
    val moneyline: EspnMoneylineDto? = null,
    val overUnder: Double? = null,
    val overOdds: FlexibleScalar? = null,
    val underOdds: FlexibleScalar? = null,
    val total: EspnTotalDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnPickcenterProviderDto(
    val name: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnTeamOddsSideDto(
    val moneyLine: FlexibleScalar? = null
)

@JsonClass(generateAdapter = true)
data class EspnMoneylineDto(
    val home: EspnMoneylineSideDto? = null,
    val away: EspnMoneylineSideDto? = null,
    val draw: EspnMoneylineSideDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnMoneylineSideDto(
    val close: EspnOddsValueHolderDto? = null,
    val open: EspnOddsValueHolderDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnTotalDto(
    val over: EspnTotalSideDto? = null,
    val under: EspnTotalSideDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnTotalSideDto(
    val close: EspnOddsValueHolderDto? = null,
    val open: EspnOddsValueHolderDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnOddsValueHolderDto(
    val odds: FlexibleScalar? = null,
    val line: FlexibleScalar? = null
)

@JsonClass(generateAdapter = true)
data class EspnGameInfoDto(
    val officials: List<EspnOfficialDto>? = null,
    val venue: EspnVenueDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnOfficialDto(
    val displayName: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnTeamInjuriesDto(
    val team: EspnTeamDto? = null,
    val injuries: List<EspnInjuryEntryDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnInjuryEntryDto(
    val status: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnH2HGroupDto(
    val events: List<EspnH2HEventDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnH2HEventDto(
    val score: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnBoxscoreDto(
    val teams: List<EspnBoxscoreTeamDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnBoxscoreTeamDto(
    val team: EspnTeamDto? = null,
    val statistics: List<EspnStatItemDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnKeyEventDto(
    val clock: EspnClockDto? = null,
    val type: EspnKeyEventTypeDto? = null,
    val team: EspnTeamDto? = null,
    val text: String? = null,
    val participants: List<EspnParticipantDto>? = null
)

@JsonClass(generateAdapter = true)
data class EspnClockDto(
    val displayValue: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnKeyEventTypeDto(
    val text: String? = null
)

@JsonClass(generateAdapter = true)
data class EspnParticipantDto(
    val athlete: EspnAthleteDto? = null
)

@JsonClass(generateAdapter = true)
data class EspnAthleteDto(
    val displayName: String? = null
)
