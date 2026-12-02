package com.example.data.remote

import com.example.domain.model.*
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Mapeadores puros desde los DTO tipados (Moshi) de cada proveedor configurado en `.env`
 * hacia los modelos de dominio de Football Radar AI.
 *
 * Nunca fabrica estadísticas ni rellena métricas ausentes cuando un proveedor no las envía.
 */
object LiveMatchMapper {

    // ========================================================================
    // API-FOOTBALL v3
    // ========================================================================

    fun mapApiFootballFixture(
        item: ApiFootballFixtureItemDto,
        targetCompetitionsByAfId: Map<Int, CompetitionInfo>,
        nowMs: Long = System.currentTimeMillis()
    ): MatchSnapshot? {
        val league = item.league ?: return null
        val leagueId = league.id ?: return null
        val comp = targetCompetitionsByAfId[leagueId] ?: return null
        val fixture = item.fixture ?: return null
        val fixId = fixture.id?.toString() ?: return null
        val teams = item.teams ?: return null

        val shortStatus = fixture.status?.short ?: "NS"
        val elapsed = fixture.status?.elapsed ?: 0
        val matchStatus = when (shortStatus) {
            "1H", "2H", "ET", "P", "LIVE" -> MatchStatus.LIVE
            "HT", "BT" -> MatchStatus.HALFTIME
            "PST", "CANC", "ABD", "SUSP" -> MatchStatus.POSTPONED
            "FT", "AET", "PEN" -> MatchStatus.FINISHED
            else -> MatchStatus.SCHEDULED
        }

        val homeT = teams.home
        val awayT = teams.away
        val dateIso = fixture.date.orEmpty()
        val startMs = fixture.timestamp?.times(1000L) ?: parseIsoDateMillis(dateIso)

        val homeId = homeT?.id?.toString().orEmpty()
        val awayId = awayT?.id?.toString().orEmpty()
        val statsByTeamId = item.statistics.orEmpty().associateBy { it.team?.id?.toString().orEmpty() }
        val statsHome = parseApiFootballStatItems(statsByTeamId[homeId]?.statistics)
        val statsAway = parseApiFootballStatItems(statsByTeamId[awayId]?.statistics)
        val mappedEvents = deduplicateEvents(mapApiFootballEvents(item.events, homeId, awayId))
        val refereeInfo = fixture.referee?.trim()?.takeIf { it.isNotEmpty() }?.let { RefereeInfo(name = it) }

        return MatchSnapshot(
            id = "af_${comp.id}_$fixId",
            competition = comp,
            season = (league.season ?: 2026).toString(),
            roundOrMatchday = league.round ?: "Jornada",
            isKnockout = comp.isKnockoutDefault || (league.round?.contains("Final", ignoreCase = true) == true),
            status = matchStatus,
            minute = elapsed,
            clockDisplay = formatClockDisplay(matchStatus, elapsed, startMs),
            homeTeamId = homeId,
            homeTeamName = homeT?.name ?: "Local",
            homeShortName = (homeT?.name ?: "Local").take(12),
            homeLogoUrl = homeT?.logo?.takeIf { it.isNotBlank() },
            awayTeamId = awayId,
            awayTeamName = awayT?.name ?: "Visitante",
            awayShortName = (awayT?.name ?: "Visitante").take(12),
            awayLogoUrl = awayT?.logo?.takeIf { it.isNotBlank() },
            homeScore = item.goals?.home,
            awayScore = item.goals?.away,
            halfTimeHomeScore = item.score?.halftime?.home,
            halfTimeAwayScore = item.score?.halftime?.away,
            startTimeIso = dateIso,
            startTimeEpochMs = startMs,
            statsHome = statsHome,
            statsAway = statsAway,
            events = mappedEvents,
            timeline = emptyList(),
            odds = null,
            lastUpdatedMs = nowMs,
            dataSource = DataProviderSource.API_FOOTBALL,
            missingMetrics = buildMissingMetricsList(statsHome, statsAway, matchStatus),
            referee = refereeInfo,
            playerDiscipline = extractBookedPlayers(mappedEvents)
        )
    }

    fun parseApiFootballStatItems(items: List<ApiFootballStatItemDto>?): TeamStats {
        if (items.isNullOrEmpty()) return TeamStats()
        val map = items.mapNotNull { entry ->
            val key = entry.type?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            key to entry.value
        }.toMap()

        return TeamStats(
            possessionPct = map["Ball Possession"]?.asInt(),
            shotsTotal = map["Total Shots"]?.asInt(),
            shotsOnTarget = map["Shots on Goal"]?.asInt(),
            shotsOffTarget = map["Shots off Goal"]?.asInt(),
            shotsBlocked = map["Blocked Shots"]?.asInt(),
            cornersTotal = map["Corner Kicks"]?.asInt(),
            fouls = map["Fouls"]?.asInt(),
            yellowCards = map["Yellow Cards"]?.asInt(),
            redCards = map["Red Cards"]?.asInt(),
            expectedGoals = map["expected_goals"]?.asDouble()
        )
    }

    fun mapApiFootballEvents(
        events: List<ApiFootballEventDto>?,
        homeTeamId: String,
        awayTeamId: String
    ): List<MatchEvent> {
        if (events.isNullOrEmpty()) return emptyList()
        return events.mapNotNull { ev ->
            val tId = ev.team?.id?.toString()
            val side = when (tId) {
                homeTeamId -> TeamSide.HOME
                awayTeamId -> TeamSide.AWAY
                else -> TeamSide.NEUTRAL
            }
            val rawType = ev.type.orEmpty()
            val rawDetail = ev.detail.orEmpty()
            val evType = when {
                rawType.equals("Goal", ignoreCase = true) -> MatchEventType.GOAL
                rawDetail.contains("Red", ignoreCase = true) -> MatchEventType.RED_CARD
                rawType.equals("Card", ignoreCase = true) ||
                    rawDetail.contains("Yellow", ignoreCase = true) -> MatchEventType.YELLOW_CARD
                rawType.equals("subst", ignoreCase = true) -> MatchEventType.SUBSTITUTION
                rawDetail.contains("Penalty", ignoreCase = true) -> MatchEventType.PENALTY
                else -> return@mapNotNull null
            }
            MatchEvent(
                minute = ev.time?.elapsed ?: 0,
                type = evType,
                side = side,
                playerName = ev.player?.name,
                detail = rawDetail.ifBlank { rawType }
            )
        }.sortedByDescending { it.minute }
    }

    // ========================================================================
    // SPORTMONKS v3
    // ========================================================================

    fun mapSportmonksFixture(
        dto: SportmonksFixtureDto,
        selectedCompetitions: List<CompetitionInfo>,
        nowMs: Long = System.currentTimeMillis()
    ): MatchSnapshot? {
        val fixId = dto.id?.toString() ?: return null
        val comp = matchCompetitionByName(dto.league?.name, selectedCompetitions) ?: return null
        val participants = dto.participants.orEmpty()
        if (participants.size < 2) return null

        val homeP = participants.firstOrNull { it.meta?.location.equals("home", ignoreCase = true) }
            ?: participants[0]
        val awayP = participants.firstOrNull { it.meta?.location.equals("away", ignoreCase = true) }
            ?: participants[1]

        val stateCode = (dto.state?.shortName ?: dto.state?.state).orEmpty().uppercase(Locale.US)
        val matchStatus = when {
            stateCode in setOf("HT", "BREAK") -> MatchStatus.HALFTIME
            stateCode in setOf("FT", "AET", "FT_PEN") -> MatchStatus.FINISHED
            stateCode in setOf("POSTP", "CANC", "ABAND", "SUSP") -> MatchStatus.POSTPONED
            stateCode in setOf("INPLAY_1ST_HALF", "INPLAY_2ND_HALF", "INPLAY_ET", "LIVE", "1H", "2H", "ET") ->
                MatchStatus.LIVE
            else -> MatchStatus.SCHEDULED
        }

        val currentMin = dto.periods.orEmpty().firstOrNull { it.ticking == true }?.minutes
            ?: dto.periods.orEmpty().maxOfOrNull { it.minutes ?: 0 }
            ?: when (matchStatus) {
                MatchStatus.HALFTIME -> 45
                MatchStatus.FINISHED -> 90
                else -> 0
            }

        val homeId = homeP.id?.toString().orEmpty()
        val awayId = awayP.id?.toString().orEmpty()
        val currentScores = dto.scores.orEmpty().filter {
            it.description.equals("CURRENT", ignoreCase = true)
        }
        val htScores = dto.scores.orEmpty().filter {
            it.description.equals("1ST_HALF", ignoreCase = true)
        }

        val homeScore = currentScores.firstOrNull { it.participantId == homeP.id }?.score?.goals
        val awayScore = currentScores.firstOrNull { it.participantId == awayP.id }?.score?.goals
        val htHome = htScores.firstOrNull { it.participantId == homeP.id }?.score?.goals
        val htAway = htScores.firstOrNull { it.participantId == awayP.id }?.score?.goals

        val statsHome = parseSportmonksStats(dto.statistics.orEmpty(), homeP.id, "home")
        val statsAway = parseSportmonksStats(dto.statistics.orEmpty(), awayP.id, "away")
        val startMs = dto.startingAtTimestamp?.times(1000L) ?: parseIsoDateMillis(dto.startingAt.orEmpty())

        val events = deduplicateEvents(
            dto.events.orEmpty().mapNotNull { ev ->
                val typeStr = (ev.type?.code ?: ev.type?.name).orEmpty()
                val evType = when {
                    typeStr.contains("goal", ignoreCase = true) -> MatchEventType.GOAL
                    typeStr.contains("red", ignoreCase = true) -> MatchEventType.RED_CARD
                    typeStr.contains("yellow", ignoreCase = true) -> MatchEventType.YELLOW_CARD
                    typeStr.contains("subst", ignoreCase = true) -> MatchEventType.SUBSTITUTION
                    typeStr.contains("pen", ignoreCase = true) -> MatchEventType.PENALTY
                    else -> return@mapNotNull null
                }
                val side = when (ev.participantId) {
                    homeP.id -> TeamSide.HOME
                    awayP.id -> TeamSide.AWAY
                    else -> TeamSide.NEUTRAL
                }
                MatchEvent(
                    minute = ev.minute ?: 0,
                    type = evType,
                    side = side,
                    playerName = ev.playerName,
                    detail = ev.info ?: ev.addition ?: evType.label
                )
            }
        )

        return MatchSnapshot(
            id = "sm_${comp.id}_$fixId",
            competition = comp,
            season = dto.seasonId?.toString() ?: "2026/27",
            roundOrMatchday = "En vivo Sportmonks",
            isKnockout = comp.isKnockoutDefault,
            status = matchStatus,
            minute = currentMin,
            clockDisplay = formatClockDisplay(matchStatus, currentMin, startMs),
            homeTeamId = homeId,
            homeTeamName = homeP.name ?: "Local",
            homeShortName = homeP.shortCode ?: (homeP.name ?: "Local").take(12),
            homeLogoUrl = homeP.imagePath?.takeIf { it.isNotBlank() },
            awayTeamId = awayId,
            awayTeamName = awayP.name ?: "Visitante",
            awayShortName = awayP.shortCode ?: (awayP.name ?: "Visitante").take(12),
            awayLogoUrl = awayP.imagePath?.takeIf { it.isNotBlank() },
            homeScore = homeScore,
            awayScore = awayScore,
            halfTimeHomeScore = htHome,
            halfTimeAwayScore = htAway,
            startTimeIso = dto.startingAt.orEmpty(),
            startTimeEpochMs = startMs,
            statsHome = statsHome,
            statsAway = statsAway,
            events = events,
            timeline = emptyList(),
            odds = null,
            lastUpdatedMs = nowMs,
            dataSource = DataProviderSource.SPORTMONKS,
            missingMetrics = buildMissingMetricsList(statsHome, statsAway, matchStatus),
            playerDiscipline = extractBookedPlayers(events)
        )
    }

    private fun parseSportmonksStats(
        stats: List<SportmonksStatEntryDto>,
        participantId: Long?,
        locationFallback: String
    ): TeamStats {
        val teamStats = stats.filter {
            (participantId != null && it.participantId == participantId) ||
                it.location.equals(locationFallback, ignoreCase = true)
        }
        if (teamStats.isEmpty()) return TeamStats()

        fun findByType(typeId: Int, vararg codeKeywords: String): FlexibleScalar? {
            return teamStats.firstOrNull { entry ->
                entry.typeId == typeId ||
                    codeKeywords.any { kw ->
                        entry.type?.code?.contains(kw, ignoreCase = true) == true ||
                            entry.type?.name?.contains(kw, ignoreCase = true) == true
                    }
            }?.data?.value
        }

        return TeamStats(
            possessionPct = findByType(45, "possession")?.asInt(),
            shotsTotal = findByType(42, "shots-total", "total_shots")?.asInt(),
            shotsOnTarget = findByType(86, "shots-on-target", "on_target")?.asInt(),
            shotsOffTarget = findByType(41, "shots-off-target", "off_target")?.asInt(),
            shotsBlocked = findByType(58, "shots-blocked", "blocked")?.asInt(),
            cornersTotal = findByType(34, "corners")?.asInt(),
            yellowCards = findByType(84, "yellowcards", "yellow_cards")?.asInt(),
            redCards = findByType(83, "redcards", "red_cards")?.asInt(),
            fouls = findByType(56, "fouls")?.asInt(),
            attacks = findByType(43, "attacks")?.asInt(),
            dangerousAttacks = findByType(44, "dangerous-attacks", "dangerous_attacks")?.asInt(),
            crosses = findByType(98, "crosses")?.asInt(),
            freeKicks = findByType(55, "free-kicks", "free_kicks")?.asInt(),
            expectedGoals = findByType(5304, "expected-goals", "xg")?.asDouble()
        )
    }

    // ========================================================================
    // SPORTRADAR SOCCER v4
    // ========================================================================

    fun mapSportradarSummary(
        dto: SportradarSummaryDto,
        selectedCompetitions: List<CompetitionInfo>,
        nowMs: Long = System.currentTimeMillis()
    ): MatchSnapshot? {
        val event = dto.sportEvent ?: return null
        val evId = event.id ?: return null
        val comp = matchCompetitionByName(event.context?.competition?.name, selectedCompetitions) ?: return null
        val competitors = event.competitors.orEmpty()
        if (competitors.size < 2) return null

        val homeC = competitors.firstOrNull { it.qualifier.equals("home", ignoreCase = true) } ?: competitors[0]
        val awayC = competitors.firstOrNull { it.qualifier.equals("away", ignoreCase = true) } ?: competitors[1]
        val statusObj = dto.sportEventStatus
        val rawStatus = (statusObj?.matchStatus ?: statusObj?.status).orEmpty().lowercase(Locale.US)

        val matchStatus = when {
            rawStatus in setOf("halftime", "pause") -> MatchStatus.HALFTIME
            rawStatus in setOf("ended", "closed", "aet", "ap") -> MatchStatus.FINISHED
            rawStatus in setOf("postponed", "cancelled", "abandoned", "suspended") -> MatchStatus.POSTPONED
            rawStatus in setOf("live", "1st_half", "2nd_half", "overtime", "started") -> MatchStatus.LIVE
            else -> MatchStatus.SCHEDULED
        }

        val playedMin = statusObj?.clock?.played?.substringBefore(":")?.toIntOrNull()
            ?: when (matchStatus) {
                MatchStatus.HALFTIME -> 45
                MatchStatus.FINISHED -> 90
                else -> 0
            }
        val startMs = parseIsoDateMillis(event.startTime.orEmpty())

        val statCompetitors = dto.statistics?.totals?.competitors.orEmpty()
        val homeStats = parseSportradarTeamStats(
            statCompetitors.firstOrNull { it.qualifier == "home" || it.id == homeC.id }?.statistics
        )
        val awayStats = parseSportradarTeamStats(
            statCompetitors.firstOrNull { it.qualifier == "away" || it.id == awayC.id }?.statistics
        )
        val firstHalf = statusObj?.periodScores.orEmpty().firstOrNull { it.number == 1 }

        return MatchSnapshot(
            id = "sr_${comp.id}_$evId",
            competition = comp,
            season = event.context?.season?.year ?: event.context?.season?.name ?: "2026/27",
            roundOrMatchday = event.context?.round?.name
                ?: event.context?.round?.number?.let { "Jornada $it" }
                ?: "En vivo Sportradar",
            isKnockout = comp.isKnockoutDefault,
            status = matchStatus,
            minute = playedMin,
            clockDisplay = formatClockDisplay(matchStatus, playedMin, startMs),
            homeTeamId = homeC.id.orEmpty(),
            homeTeamName = homeC.name ?: "Local",
            homeShortName = homeC.abbreviation ?: (homeC.name ?: "Local").take(12),
            homeLogoUrl = null,
            awayTeamId = awayC.id.orEmpty(),
            awayTeamName = awayC.name ?: "Visitante",
            awayShortName = awayC.abbreviation ?: (awayC.name ?: "Visitante").take(12),
            awayLogoUrl = null,
            homeScore = statusObj?.homeScore,
            awayScore = statusObj?.awayScore,
            halfTimeHomeScore = firstHalf?.homeScore,
            halfTimeAwayScore = firstHalf?.awayScore,
            startTimeIso = event.startTime.orEmpty(),
            startTimeEpochMs = startMs,
            statsHome = homeStats,
            statsAway = awayStats,
            events = emptyList(),
            timeline = emptyList(),
            odds = null,
            lastUpdatedMs = nowMs,
            dataSource = DataProviderSource.SPORTRADAR,
            missingMetrics = buildMissingMetricsList(homeStats, awayStats, matchStatus)
        )
    }

    private fun parseSportradarTeamStats(v: SportradarTeamStatsValuesDto?): TeamStats {
        if (v == null) return TeamStats()
        return TeamStats(
            possessionPct = v.ballPossession,
            shotsTotal = v.shotsTotal,
            shotsOnTarget = v.shotsOnTarget,
            shotsOffTarget = v.shotsOffTarget,
            shotsBlocked = v.shotsBlocked,
            cornersTotal = v.cornerKicks,
            yellowCards = v.yellowCards,
            redCards = v.redCards,
            fouls = v.fouls,
            attacks = v.attacks,
            dangerousAttacks = v.dangerousAttacks,
            freeKicks = v.freeKicks,
            substitutions = v.substitutions
        )
    }

    // ========================================================================
    // ESPN LIVE FEED
    // ========================================================================

    fun mapEspnScoreboard(
        dto: EspnScoreboardDto,
        comp: CompetitionInfo,
        nowMs: Long = System.currentTimeMillis()
    ): List<MatchSnapshot> {
        val seasonStr = dto.leagues?.firstOrNull()?.season?.displayName ?: "2026/27"
        return dto.events.orEmpty().mapNotNull { ev ->
            val evId = ev.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val compObj = ev.competitions?.firstOrNull() ?: return@mapNotNull null
            val competitors = compObj.competitors.orEmpty()
            if (competitors.size < 2) return@mapNotNull null

            val homeObj = competitors.firstOrNull { it.homeAway == "home" } ?: return@mapNotNull null
            val awayObj = competitors.firstOrNull { it.homeAway == "away" } ?: return@mapNotNull null

            val statusType = compObj.status?.type
            val stateStr = statusType?.state ?: "pre"
            val detailStr = statusType?.shortDetail.orEmpty()
            val nameStr = statusType?.name.orEmpty()
            val displayClock = compObj.status?.displayClock ?: "0'"

            val matchStatus = when {
                nameStr.contains("POSTPONED", ignoreCase = true) ||
                    detailStr.contains("Postponed", ignoreCase = true) -> MatchStatus.POSTPONED
                nameStr.contains("HALFTIME", ignoreCase = true) -> MatchStatus.HALFTIME
                stateStr == "in" -> MatchStatus.LIVE
                stateStr == "post" -> MatchStatus.FINISHED
                else -> MatchStatus.SCHEDULED
            }

            val minute = parseMinuteFromClock(displayClock, matchStatus)
            val startIso = ev.date.orEmpty()
            val startMs = parseIsoDateMillis(startIso)
            val roundLabel = ev.season?.slug?.takeIf { it.isNotBlank() }
                ?: compObj.notes?.firstOrNull()?.headline?.takeIf { it.isNotBlank() }
                ?: if (comp.isKnockoutDefault) "Fase eliminatoria" else "Temporada regular"

            val statsHome = parseEspnStatItems(homeObj.statistics)
            val statsAway = parseEspnStatItems(awayObj.statistics)
            val hideScores = matchStatus == MatchStatus.SCHEDULED || matchStatus == MatchStatus.POSTPONED
            val homeRecRaw = extractEspnRecord(homeObj.records)
            val awayRecRaw = extractEspnRecord(awayObj.records)
            val htHome = if (hideScores) null else homeObj.linescores?.firstOrNull { it.period == 1 }?.value?.asInt()
            val htAway = if (hideScores) null else awayObj.linescores?.firstOrNull { it.period == 1 }?.value?.asInt()
            val venueName = compObj.venue?.fullName?.trim()?.takeIf { it.isNotEmpty() }
            val sbOdds = parseEspnPickcenterOdds(compObj.odds, nowMs)

            MatchSnapshot(
                id = "espn_${comp.id}_$evId",
                competition = comp,
                season = seasonStr,
                roundOrMatchday = roundLabel,
                isKnockout = comp.isKnockoutDefault,
                status = matchStatus,
                minute = minute,
                clockDisplay = formatClockDisplay(matchStatus, minute, startMs),
                homeTeamId = homeObj.team?.id.orEmpty(),
                homeTeamName = homeObj.team?.displayName ?: "Local",
                homeShortName = homeObj.team?.shortDisplayName ?: homeObj.team?.abbreviation ?: "LOC",
                homeLogoUrl = homeObj.team?.logo?.takeIf { it.isNotBlank() },
                awayTeamId = awayObj.team?.id.orEmpty(),
                awayTeamName = awayObj.team?.displayName ?: "Visitante",
                awayShortName = awayObj.team?.shortDisplayName ?: awayObj.team?.abbreviation ?: "VIS",
                awayLogoUrl = awayObj.team?.logo?.takeIf { it.isNotBlank() },
                homeScore = if (hideScores) null else homeObj.score?.asInt(),
                awayScore = if (hideScores) null else awayObj.score?.asInt(),
                halfTimeHomeScore = htHome,
                halfTimeAwayScore = htAway,
                startTimeIso = startIso,
                startTimeEpochMs = startMs,
                statsHome = statsHome,
                statsAway = statsAway,
                events = emptyList(),
                timeline = emptyList(),
                odds = sbOdds,
                lastUpdatedMs = nowMs,
                dataSource = DataProviderSource.ESPN_LIVE,
                missingMetrics = buildMissingMetricsList(statsHome, statsAway, matchStatus),
                homeRecord = homeRecRaw?.first,
                awayRecord = awayRecRaw?.first,
                homeFormSummary = homeRecRaw?.second,
                awayFormSummary = awayRecRaw?.second,
                venueName = venueName
            )
        }
    }

    fun applyEspnSummary(match: MatchSnapshot, summary: EspnSummaryDto): MatchSnapshot {
        var homeStats = match.statsHome
        var awayStats = match.statsAway
        summary.boxscore?.teams.orEmpty().forEach { teamEntry ->
            val parsed = parseEspnStatItems(teamEntry.statistics)
            when (teamEntry.team?.id) {
                match.homeTeamId -> homeStats = mergeStats(homeStats, parsed)
                match.awayTeamId -> awayStats = mergeStats(awayStats, parsed)
            }
        }

        val eventsList = deduplicateEvents(
            summary.keyEvents.orEmpty().mapNotNull { ke ->
                val clockText = ke.clock?.displayValue ?: "0'"
                val min = clockText.replace("'", "").substringBefore("+").toIntOrNull() ?: 0
                val typeText = ke.type?.text.orEmpty()
                val side = when (ke.team?.id) {
                    match.homeTeamId -> TeamSide.HOME
                    match.awayTeamId -> TeamSide.AWAY
                    else -> TeamSide.NEUTRAL
                }
                val evType = when {
                    typeText.contains("Goal", ignoreCase = true) -> MatchEventType.GOAL
                    typeText.contains("Red", ignoreCase = true) -> MatchEventType.RED_CARD
                    typeText.contains("Yellow", ignoreCase = true) -> MatchEventType.YELLOW_CARD
                    typeText.contains("Substitution", ignoreCase = true) -> MatchEventType.SUBSTITUTION
                    typeText.contains("Penalty", ignoreCase = true) -> MatchEventType.PENALTY
                    else -> return@mapNotNull null
                }
                val player = ke.participants?.firstOrNull()?.athlete?.displayName
                MatchEvent(
                    minute = min,
                    type = evType,
                    side = side,
                    playerName = player,
                    detail = ke.text?.takeIf { it.isNotBlank() } ?: typeText
                )
            }
        )
        val refereeInfo = summary.gameInfo?.officials?.firstOrNull()?.displayName?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { RefereeInfo(name = it) } ?: match.referee
        val venueName = summary.gameInfo?.venue?.fullName?.trim()?.takeIf { it.isNotEmpty() } ?: match.venueName

        var htHome = match.halfTimeHomeScore
        var htAway = match.halfTimeAwayScore
        if ((htHome == null || htAway == null) && match.minute >= 45 && eventsList.isNotEmpty()) {
            htHome = eventsList.count { it.type == MatchEventType.GOAL && it.side == TeamSide.HOME && it.minute <= 45 }
            htAway = eventsList.count { it.type == MatchEventType.GOAL && it.side == TeamSide.AWAY && it.minute <= 45 }
        }

        val injuryNotes = summary.injuries.orEmpty().mapNotNull { ti ->
            val tName = ti.team?.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val cnt = ti.injuries.orEmpty().size
            if (cnt > 0) "$tName: $cnt bajas/dudas" else null
        }
        val absencesNote = if (injuryNotes.isNotEmpty()) injuryNotes.joinToString(" • ") else match.absencesNote

        val h2hScores = summary.headToHeadGames.orEmpty().firstOrNull()?.events.orEmpty()
            .take(5)
            .mapNotNull { it.score?.trim()?.takeIf { s -> s.isNotEmpty() } }
        val headToHeadSummary = if (h2hScores.isNotEmpty()) {
            "Últimos ${h2hScores.size} H2H: ${h2hScores.joinToString(", ")}"
        } else {
            match.headToHeadSummary
        }

        val espnOdds = match.odds
            ?: parseEspnPickcenterOdds(summary.pickcenter)
            ?: parseEspnPickcenterOdds(summary.odds)

        return match.copy(
            statsHome = homeStats,
            statsAway = awayStats,
            halfTimeHomeScore = htHome,
            halfTimeAwayScore = htAway,
            events = eventsList,
            odds = espnOdds,
            lastUpdatedMs = System.currentTimeMillis(),
            missingMetrics = buildMissingMetricsList(homeStats, awayStats, match.status),
            referee = refereeInfo,
            playerDiscipline = extractBookedPlayers(eventsList),
            venueName = venueName,
            absencesNote = absencesNote,
            headToHeadSummary = headToHeadSummary
        )
    }

    fun deduplicateEvents(events: List<MatchEvent>): List<MatchEvent> {
        return events
            .distinctBy { ev ->
                Triple(ev.minute, ev.type, ev.side to (ev.playerName?.trim()?.lowercase(Locale.US) ?: ""))
            }
            .sortedByDescending { it.minute }
    }

    fun extractBookedPlayers(events: List<MatchEvent>): List<PlayerDisciplineStat> {
        val grouped = mutableMapOf<Pair<String, TeamSide>, PlayerDisciplineStat>()
        for (ev in events) {
            if (ev.type != MatchEventType.YELLOW_CARD && ev.type != MatchEventType.RED_CARD) continue
            val name = ev.playerName?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val key = name to ev.side
            val current = grouped[key] ?: PlayerDisciplineStat(playerName = name, teamSide = ev.side)
            grouped[key] = if (ev.type == MatchEventType.YELLOW_CARD) {
                current.copy(yellowCards = current.yellowCards + 1)
            } else {
                current.copy(redCards = current.redCards + 1)
            }
        }
        return grouped.values.sortedWith(compareByDescending<PlayerDisciplineStat> { it.redCards }.thenByDescending { it.yellowCards })
    }

    fun parseOddsScalarToDecimal(raw: FlexibleScalar?): Double? {
        val text = raw?.asText()?.uppercase(Locale.US) ?: return null
        if (text == "EVEN" || text == "EV") return 2.0
        if ("/" in text) {
            val parts = text.split("/")
            val num = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
            val den = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
            if (num != null && den != null && den > 0.0) {
                return ((1.0 + num / den) * 100.0).toLong() / 100.0
            }
        }
        val numeric = text.removePrefix("+").toDoubleOrNull() ?: return null
        if (numeric == 0.0) return null
        return when {
            numeric >= 100.0 -> ((1.0 + numeric / 100.0) * 100.0).toLong() / 100.0
            numeric <= -100.0 -> ((1.0 + 100.0 / abs(numeric)) * 100.0).toLong() / 100.0
            numeric > 1.01 && numeric < 50.0 -> (numeric * 100.0).toLong() / 100.0
            else -> null
        }
    }

    fun parseEspnPickcenterOdds(
        entries: List<EspnPickcenterItemDto>?,
        nowMs: Long = System.currentTimeMillis()
    ): BookmakerOdds? {
        if (entries.isNullOrEmpty()) return null
        fun parseLineNum(rawLine: String?): Double? {
            if (rawLine.isNullOrBlank()) return null
            return Regex("(\\d+(?:\\.\\d+)?)").find(rawLine)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        }

        for (p in entries) {
            val homeWin = parseOddsScalarToDecimal(p.homeTeamOdds?.moneyLine)
                ?: parseOddsScalarToDecimal(p.moneyline?.home?.close?.odds)
                ?: parseOddsScalarToDecimal(p.moneyline?.home?.open?.odds)
            val awayWin = parseOddsScalarToDecimal(p.awayTeamOdds?.moneyLine)
                ?: parseOddsScalarToDecimal(p.moneyline?.away?.close?.odds)
                ?: parseOddsScalarToDecimal(p.moneyline?.away?.open?.odds)
            val draw = parseOddsScalarToDecimal(p.drawOdds?.moneyLine)
                ?: parseOddsScalarToDecimal(p.moneyline?.draw?.close?.odds)
                ?: parseOddsScalarToDecimal(p.moneyline?.draw?.open?.odds)

            var over15: Double? = null
            var under15: Double? = null
            var over25: Double? = null
            var under25: Double? = null
            var over35: Double? = null
            var under35: Double? = null

            fun assignTotal(lineVal: Double?, ov: Double?, un: Double?) {
                if (lineVal == null) return
                when {
                    abs(lineVal - 1.5) < 0.05 -> {
                        if (ov != null && over15 == null) over15 = ov
                        if (un != null && under15 == null) under15 = un
                    }
                    abs(lineVal - 2.5) < 0.05 -> {
                        if (ov != null && over25 == null) over25 = ov
                        if (un != null && under25 == null) under25 = un
                    }
                    abs(lineVal - 3.5) < 0.05 -> {
                        if (ov != null && over35 == null) over35 = ov
                        if (un != null && under35 == null) under35 = un
                    }
                }
            }

            assignTotal(
                p.overUnder ?: parseLineNum(p.total?.over?.close?.line?.asText()),
                parseOddsScalarToDecimal(p.overOdds) ?: parseOddsScalarToDecimal(p.total?.over?.close?.odds),
                parseOddsScalarToDecimal(p.underOdds) ?: parseOddsScalarToDecimal(p.total?.under?.close?.odds)
            )
            assignTotal(
                parseLineNum(p.total?.over?.open?.line?.asText())
                    ?: parseLineNum(p.total?.under?.open?.line?.asText()),
                parseOddsScalarToDecimal(p.total?.over?.open?.odds),
                parseOddsScalarToDecimal(p.total?.under?.open?.odds)
            )

            if (homeWin != null || draw != null || awayWin != null ||
                over25 != null || under25 != null || over15 != null || over35 != null
            ) {
                val provName = p.provider?.name?.trim()?.takeIf { it.isNotEmpty() } ?: "DraftKings"
                return BookmakerOdds(
                    bookmakerName = provName,
                    sourceName = "ESPN Pickcenter ($provName)",
                    updatedAtEpochMs = nowMs,
                    homeWin = homeWin,
                    draw = draw,
                    awayWin = awayWin,
                    over15 = over15,
                    under15 = under15,
                    over25 = over25,
                    under25 = under25,
                    over35 = over35,
                    under35 = under35
                )
            }
        }
        return null
    }

    fun extractTeamBoxscoreById(summary: EspnSummaryDto): Map<String, TeamStats> {
        val map = mutableMapOf<String, TeamStats>()
        summary.boxscore?.teams.orEmpty().forEach { entry ->
            val id = entry.team?.id?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            map[id] = parseEspnStatItems(entry.statistics)
        }
        return map
    }

    fun extractEspnScheduleEvents(
        schedule: EspnTeamScheduleDto,
        fallbackCompName: String,
        teamId: String
    ): List<HistoricalMatchSummary> {
        return schedule.events.orEmpty().mapNotNull { ev ->
            val compObj = ev.competitions?.firstOrNull() ?: return@mapNotNull null
            if (compObj.status?.type?.completed != true) return@mapNotNull null
            val competitors = compObj.competitors.orEmpty()
            if (competitors.size < 2) return@mapNotNull null

            val selfComp = competitors.firstOrNull { it.team?.id == teamId } ?: return@mapNotNull null
            val oppComp = competitors.firstOrNull { it.team?.id != teamId } ?: return@mapNotNull null
            val selfScore = selfComp.score?.asInt() ?: return@mapNotNull null
            val oppScore = oppComp.score?.asInt() ?: return@mapNotNull null
            val compLabel = ev.league?.abbreviation?.takeIf { it.isNotBlank() }
                ?: ev.league?.shortName?.takeIf { it.isNotBlank() }
                ?: fallbackCompName

            HistoricalMatchSummary(
                matchId = ev.id.orEmpty(),
                dateIso = ev.date.orEmpty().take(10),
                competitionName = compLabel,
                opponentName = oppComp.team?.displayName ?: "Rival",
                isHome = selfComp.homeAway == "home",
                goalsFor = selfScore,
                goalsAgainst = oppScore,
                cornersFor = null,
                shotsFor = null,
                shotsOnTargetFor = null,
                cardsFor = null
            )
        }
    }

    fun buildHistoricalProfileFromSummaries(
        teamId: String,
        teamName: String,
        recentSummaries: List<HistoricalMatchSummary>
    ): TeamHistoricalProfile? {
        if (recentSummaries.isEmpty()) return null
        val last5 = recentSummaries.take(5)
        val homeMatches = recentSummaries.filter { it.isHome }
        val awayMatches = recentSummaries.filter { !it.isHome }

        val cornersVals = recentSummaries.mapNotNull { it.cornersFor }
        val shotsVals = recentSummaries.mapNotNull { it.shotsFor }
        val sotVals = recentSummaries.mapNotNull { it.shotsOnTargetFor }
        val cardsVals = recentSummaries.mapNotNull { it.cardsFor }

        val avgCorners = if (cornersVals.size >= 2) cornersVals.average() else null
        val avgShots = if (shotsVals.size >= 2) shotsVals.average() else null
        val avgSot = if (sotVals.size >= 2) sotVals.average() else null
        val avgCards = if (cardsVals.size >= 2) cardsVals.average() else null

        return TeamHistoricalProfile(
            teamId = teamId,
            teamName = teamName,
            sampleSize = recentSummaries.size,
            matches = recentSummaries,
            avgGoalsFor = recentSummaries.map { it.goalsFor }.average(),
            avgGoalsAgainst = recentSummaries.map { it.goalsAgainst }.average(),
            last5AvgGoalsFor = if (last5.isNotEmpty()) last5.map { it.goalsFor }.average() else null,
            last5AvgGoalsAgainst = if (last5.isNotEmpty()) last5.map { it.goalsAgainst }.average() else null,
            homeAvgGoalsFor = if (homeMatches.isNotEmpty()) homeMatches.map { it.goalsFor }.average() else null,
            homeAvgGoalsAgainst = if (homeMatches.isNotEmpty()) homeMatches.map { it.goalsAgainst }.average() else null,
            awayAvgGoalsFor = if (awayMatches.isNotEmpty()) awayMatches.map { it.goalsFor }.average() else null,
            awayAvgGoalsAgainst = if (awayMatches.isNotEmpty()) awayMatches.map { it.goalsAgainst }.average() else null,
            avgCorners = avgCorners,
            avgCornersFirstHalf = null,
            avgShots = avgShots,
            avgShotsOnTarget = avgSot,
            avgCards = avgCards,
            dataSource = DataProviderSource.ESPN_LIVE,
            missingNote = if (avgCorners != null) {
                "Promedios completos desde ${recentSummaries.size}P oficiales y estadísticas reales recientes (córners/remates/tarjetas)."
            } else {
                "El calendario histórico de ESPN provee goles, últimos 5/10 y localía/visita; abre la ficha del partido para cargar boxscores detallados."
            }
        )
    }

    fun mapEspnTeamScheduleToProfile(
        schedule: EspnTeamScheduleDto,
        competition: CompetitionInfo,
        teamId: String,
        teamName: String,
        limit: Int
    ): TeamHistoricalProfile? {
        val completed = extractEspnScheduleEvents(schedule, competition.shortName, teamId)
            .sortedBy { it.dateIso }
        val recent = completed.takeLast(limit).reversed()
        return buildHistoricalProfileFromSummaries(teamId, teamName, recent)
    }

    private fun extractEspnRecord(records: List<EspnRecordDto>?): Pair<SeasonRecord, String>? {
        if (records.isNullOrEmpty()) return null
        val overall = records.firstOrNull {
            it.type.equals("total", ignoreCase = true) || it.name.equals("overall", ignoreCase = true)
        } ?: records.firstOrNull() ?: return null
        val summary = overall.summary?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = summary.split("-").mapNotNull { it.trim().toIntOrNull() }
        if (parts.size != 3) return null
        return SeasonRecord(wins = parts[0], draws = parts[1], losses = parts[2]) to summary
    }

    private fun parseEspnStatItems(items: List<EspnStatItemDto>?): TeamStats {
        if (items.isNullOrEmpty()) return TeamStats()
        var poss: Int? = null
        var shots: Int? = null
        var sot: Int? = null
        var blocked: Int? = null
        var corners: Int? = null
        var corners1H: Int? = null
        var corners2H: Int? = null
        var fouls: Int? = null
        var yellows: Int? = null
        var reds: Int? = null
        var crosses: Int? = null

        for (item in items) {
            val valNum = item.displayValue?.replace("%", "")?.trim()?.toDoubleOrNull() ?: continue
            when (item.name) {
                "possessionPct" -> poss = valNum.toInt()
                "totalShots" -> shots = valNum.toInt()
                "shotsOnTarget" -> sot = valNum.toInt()
                "blockedShots" -> blocked = valNum.toInt()
                "wonCorners" -> corners = valNum.toInt()
                "firstHalfWonCorners" -> corners1H = valNum.toInt()
                "secondHalfWonCorners" -> corners2H = valNum.toInt()
                "foulsCommitted" -> fouls = valNum.toInt()
                "yellowCards" -> yellows = valNum.toInt()
                "redCards" -> reds = valNum.toInt()
                "totalCrosses" -> crosses = valNum.toInt()
            }
        }
        val offTarget = if (shots != null && sot != null) {
            (shots - sot - (blocked ?: 0)).coerceAtLeast(0)
        } else {
            null
        }
        return TeamStats(
            possessionPct = poss,
            shotsTotal = shots,
            shotsOnTarget = sot,
            shotsOffTarget = offTarget,
            shotsBlocked = blocked,
            cornersTotal = corners,
            cornersFirstHalf = corners1H,
            cornersSecondHalf = corners2H,
            fouls = fouls,
            yellowCards = yellows,
            redCards = reds,
            crosses = crosses
        )
    }

    // ========================================================================
    // THE ODDS API v4
    // ========================================================================

    private val teamStopWords = setOf(
        "fc", "cf", "sc", "ac", "cd", "ca", "ud", "rc", "club", "de", "del", "la", "los", "las", "el",
        "afc", "ssc", "as", "sv", "fk", "nk", "sd", "rcd", "vfl", "vfb", "tsg", "rb", "ogc", "osc"
    )

    private fun stripAccentsLower(raw: String): String {
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("[\\p{InCombiningDiacriticalMarks}]"), "")
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .trim()
    }

    private fun normalizeTeamTokens(raw: String): List<String> {
        return stripAccentsLower(raw)
            .split(Regex("\\s+"))
            .filter { it.length >= 2 && it !in teamStopWords }
    }

    fun teamNamesMatch(a: String, b: String): Boolean {
        val normA = stripAccentsLower(a)
        val normB = stripAccentsLower(b)
        if (normA.isEmpty() || normB.isEmpty()) return false
        if (normA == normB || normA.contains(normB) || normB.contains(normA)) return true

        val tokA = normalizeTeamTokens(a)
        val tokB = normalizeTeamTokens(b)
        if (tokA.isEmpty() || tokB.isEmpty()) return false
        val setB = tokB.toSet()
        val overlap = tokA.count { t -> t in setB || tokB.any { tb -> tb.startsWith(t) || t.startsWith(tb) } }
        val minLen = min(tokA.size, tokB.size)
        val required = max(1, if (minLen == 1) 1 else ceil(minLen * 0.7).toInt())
        return overlap >= required
    }

    fun mapOddsEvents(
        events: List<OddsEventDto>,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, BookmakerOdds> {
        val map = mutableMapOf<String, BookmakerOdds>()
        for (ev in events) {
            val home = ev.homeTeam?.trim().orEmpty()
            val away = ev.awayTeam?.trim().orEmpty()
            if (home.isEmpty() || away.isEmpty()) continue
            val firstBook = ev.bookmakers?.firstOrNull() ?: continue
            val bookName = firstBook.title ?: "Casa de apuestas"

            var hWin: Double? = null
            var draw: Double? = null
            var aWin: Double? = null
            var o15: Double? = null
            var u15: Double? = null
            var o25: Double? = null
            var u25: Double? = null
            var o35: Double? = null
            var u35: Double? = null

            for (market in firstBook.markets.orEmpty()) {
                when (market.key) {
                    "h2h" -> {
                        for (out in market.outcomes.orEmpty()) {
                            val outName = out.name?.trim().orEmpty()
                            val price = out.price ?: continue
                            when {
                                outName.equals("draw", ignoreCase = true) -> draw = price
                                teamNamesMatch(outName, home) -> hWin = price
                                teamNamesMatch(outName, away) -> aWin = price
                            }
                        }
                    }
                    "totals" -> {
                        for (out in market.outcomes.orEmpty()) {
                            val pt = out.point ?: continue
                            val nameLower = out.name?.lowercase(Locale.US)?.trim().orEmpty()
                            val price = out.price ?: continue
                            val isOver = nameLower == "over"
                            val isUnder = nameLower == "under"
                            when {
                                abs(pt - 1.5) < 0.01 -> if (isOver) o15 = price else if (isUnder) u15 = price
                                abs(pt - 2.5) < 0.01 -> if (isOver) o25 = price else if (isUnder) u25 = price
                                abs(pt - 3.5) < 0.01 -> if (isOver) o35 = price else if (isUnder) u35 = price
                            }
                        }
                    }
                }
            }

            map["${home.lowercase(Locale.US)}_vs_${away.lowercase(Locale.US)}"] = BookmakerOdds(
                bookmakerName = bookName,
                sourceName = "The Odds API v4",
                updatedAtEpochMs = nowMs,
                homeWin = hWin,
                draw = draw,
                awayWin = aWin,
                over15 = o15,
                under15 = u15,
                over25 = o25,
                under25 = u25,
                over35 = o35,
                under35 = u35
            )
        }
        return map
    }

    // ========================================================================
    // SHARED HELPERS
    // ========================================================================

    fun mergeStats(base: TeamStats, incoming: TeamStats): TeamStats = TeamStats(
        possessionPct = incoming.possessionPct ?: base.possessionPct,
        shotsTotal = incoming.shotsTotal ?: base.shotsTotal,
        shotsOnTarget = incoming.shotsOnTarget ?: base.shotsOnTarget,
        shotsOffTarget = incoming.shotsOffTarget ?: base.shotsOffTarget,
        shotsBlocked = incoming.shotsBlocked ?: base.shotsBlocked,
        cornersTotal = incoming.cornersTotal ?: base.cornersTotal,
        cornersFirstHalf = incoming.cornersFirstHalf ?: base.cornersFirstHalf,
        cornersSecondHalf = incoming.cornersSecondHalf ?: base.cornersSecondHalf,
        yellowCards = incoming.yellowCards ?: base.yellowCards,
        redCards = incoming.redCards ?: base.redCards,
        fouls = incoming.fouls ?: base.fouls,
        attacks = incoming.attacks ?: base.attacks,
        dangerousAttacks = incoming.dangerousAttacks ?: base.dangerousAttacks,
        crosses = incoming.crosses ?: base.crosses,
        freeKicks = incoming.freeKicks ?: base.freeKicks,
        penalties = incoming.penalties ?: base.penalties,
        substitutions = incoming.substitutions ?: base.substitutions,
        expectedGoals = incoming.expectedGoals ?: base.expectedGoals,
        territorialPressurePct = incoming.territorialPressurePct ?: base.territorialPressurePct
    )

    fun buildMissingMetricsList(
        home: TeamStats,
        away: TeamStats,
        status: MatchStatus
    ): List<String> {
        if (status == MatchStatus.SCHEDULED || status == MatchStatus.POSTPONED) {
            return listOf("Estadísticas en vivo pendientes de inicio del partido")
        }
        val missing = mutableListOf<String>()
        if (home.expectedGoals == null && away.expectedGoals == null) missing += "xG (goles esperados)"
        if (home.dangerousAttacks == null && away.dangerousAttacks == null) missing += "Ataques peligrosos"
        if (home.cornersFirstHalf == null && home.cornersSecondHalf == null) missing += "Córners desglosados por tiempo"
        if (home.crosses == null) missing += "Centros totales"
        if (home.freeKicks == null) missing += "Tiros libres"
        return missing
    }

    internal fun matchCompetitionByName(
        rawName: String?,
        candidates: List<CompetitionInfo>
    ): CompetitionInfo? {
        val norm = rawName?.lowercase(Locale.US)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return candidates.firstOrNull { comp ->
            val compNorm = comp.name.lowercase(Locale.US)
            val shortNorm = comp.shortName.lowercase(Locale.US)
            norm == compNorm || norm.contains(compNorm) || compNorm.contains(norm) || norm.contains(shortNorm)
        }
    }

    internal fun parseMinuteFromClock(clock: String, status: MatchStatus): Int {
        if (status == MatchStatus.HALFTIME) return 45
        if (status == MatchStatus.FINISHED) return 90
        if (status == MatchStatus.SCHEDULED || status == MatchStatus.POSTPONED) return 0
        val clean = clock.replace("'", "").trim()
        return clean.substringBefore("+").toIntOrNull() ?: 1
    }

    internal fun formatClockDisplay(status: MatchStatus, minute: Int, startMs: Long): String = when (status) {
        MatchStatus.LIVE -> "${minute}'"
        MatchStatus.HALFTIME -> "HT"
        MatchStatus.POSTPONED -> "APLAZADO"
        MatchStatus.FINISHED -> "FT"
        MatchStatus.SCHEDULED -> formatStartHour(startMs)
    }

    internal fun parseIsoDateMillis(iso: String): Long {
        if (iso.isBlank()) return System.currentTimeMillis()
        val formats = listOf(
            "yyyy-MM-dd'T'HH:mm'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (fmt in formats) {
            try {
                val sdf = SimpleDateFormat(fmt, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = sdf.parse(iso)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return System.currentTimeMillis()
    }

    private fun formatStartHour(epochMs: Long): String {
        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        return sdf.format(Date(epochMs))
    }
}
