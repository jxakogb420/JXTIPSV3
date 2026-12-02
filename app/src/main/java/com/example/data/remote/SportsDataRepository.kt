package com.example.data.remote

import android.content.Context
import android.util.Log
import com.example.data.local.CachedMatchEntity
import com.example.data.local.RadarDao
import com.example.data.local.TimeSnapshotEntity
import com.example.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class FeedDiagnostics(
    val connectionStatus: ConnectionStatus = ConnectionStatus.SYNCING,
    val primarySource: DataProviderSource = DataProviderSource.ESPN_LIVE,
    val oddsSource: String = "Sin proveedor de cuotas configurado",
    val lastUpdatedMs: Long = 0L,
    val statusDetail: String = "Inicializando conexión con fuentes reales...",
    val apiFootballConfigured: Boolean = false,
    val sportmonksConfigured: Boolean = false,
    val sportradarConfigured: Boolean = false,
    val oddsApiConfigured: Boolean = false
)

enum class DateWindowFilter(val label: String) {
    TODAY("Hoy"),
    YESTERDAY("Ayer"),
    TOMORROW("Mañana"),
    WEEK("Semana")
}

class SportsDataRepository(
    private val dao: RadarDao
) {
    private val refreshMutex = Mutex()
    private var lastFetchEpochMs: Long = 0L
    private var lastOddsFetchEpochMs: Long = 0L
    private val oddsCache = mutableMapOf<String, BookmakerOdds>()
    private val teamHistoryCache = ConcurrentHashMap<String, Pair<Long, TeamHistoricalProfile?>>()
    private val espnBoxscoreCache = ConcurrentHashMap<String, Pair<Long, Map<String, TeamStats>>>()

    private val _matches = MutableStateFlow<List<MatchSnapshot>>(emptyList())
    val matches: StateFlow<List<MatchSnapshot>> = _matches.asStateFlow()

    private val _diagnostics = MutableStateFlow(buildInitialDiagnostics())
    val diagnostics: StateFlow<FeedDiagnostics> = _diagnostics.asStateFlow()

    private fun buildInitialDiagnostics(): FeedDiagnostics {
        val hasAf = ApiKeyConfig.hasApiFootballKey()
        val hasSm = ApiKeyConfig.hasSportmonksToken()
        val hasSr = ApiKeyConfig.hasSportradarKey()
        val hasOdds = ApiKeyConfig.hasOddsApiKey()
        val primary = when {
            hasAf -> DataProviderSource.API_FOOTBALL
            hasSm -> DataProviderSource.SPORTMONKS
            hasSr -> DataProviderSource.SPORTRADAR
            else -> DataProviderSource.ESPN_LIVE
        }
        return FeedDiagnostics(
            connectionStatus = ConnectionStatus.SYNCING,
            primarySource = primary,
            oddsSource = if (hasOdds) "The Odds API v4 (activa)" else "SIN CUOTAS (configure ODDS_API_KEY en Secrets)",
            apiFootballConfigured = hasAf,
            sportmonksConfigured = hasSm,
            sportradarConfigured = hasSr,
            oddsApiConfigured = hasOdds
        )
    }

    suspend fun refreshCompetitions(
        competitions: List<CompetitionInfo>,
        dateWindow: DateWindowFilter = DateWindowFilter.TODAY,
        force: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force && (now - lastFetchEpochMs) < 12_000L && _matches.value.isNotEmpty()) {
            return@withContext
        }

        refreshMutex.withLock {
            val currentDiag = buildInitialDiagnostics()
            _diagnostics.value = currentDiag.copy(
                connectionStatus = ConnectionStatus.SYNCING,
                statusDetail = "Consultando datos reales de ${competitions.size} competiciones..."
            )

            try {
                val dateParam = formatDateParam(dateWindow)

                val collected = mutableListOf<MatchSnapshot>()
                var anyNetworkSuccess = false
                var rateLimited = false

                // 1. API-Football v3 (cuando API_FOOTBALL_KEY está configurado en Secrets/.env)
                if (currentDiag.apiFootballConfigured) {
                    val afResult = fetchFromApiFootball(competitions, dateWindow)
                    if (afResult.rateLimited) rateLimited = true
                    if (afResult.success) {
                        anyNetworkSuccess = true
                        collected.addAll(afResult.matches)
                    }
                }

                // 2. Sportmonks v3 In-Play (cuando SPORTMONKS_API_TOKEN está configurado en Secrets/.env)
                if (currentDiag.sportmonksConfigured && dateWindow == DateWindowFilter.TODAY) {
                    val covered = collected.map { it.competition.id }.toSet()
                    val remaining = competitions.filter { it.id !in covered }
                    if (remaining.isNotEmpty()) {
                        val smResult = fetchFromSportmonks(remaining)
                        if (smResult.rateLimited) rateLimited = true
                        if (smResult.success) {
                            anyNetworkSuccess = true
                            collected.addAll(smResult.matches)
                        }
                    }
                }

                // 3. Sportradar Soccer v4 Live (cuando SPORTRADAR_API_KEY está configurado en Secrets/.env)
                if (currentDiag.sportradarConfigured && dateWindow == DateWindowFilter.TODAY) {
                    val covered = collected.map { it.competition.id }.toSet()
                    val remaining = competitions.filter { it.id !in covered }
                    if (remaining.isNotEmpty()) {
                        val srResult = fetchFromSportradar(remaining)
                        if (srResult.rateLimited) rateLimited = true
                        if (srResult.success) {
                            anyNetworkSuccess = true
                            collected.addAll(srResult.matches)
                        }
                    }
                }

                // 4. ESPN Live Feed real para competiciones pendientes de cobertura
                val coveredCompIds = collected.map { it.competition.id }.toSet()
                val remainingComps = competitions.filter { it.id !in coveredCompIds }
                if (remainingComps.isNotEmpty()) {
                    val espnResults = coroutineScope {
                        remainingComps.map { comp ->
                            async { fetchEspnScoreboard(comp, dateParam) }
                        }.awaitAll()
                    }
                    espnResults.forEach { res ->
                        if (res.success) anyNetworkSuccess = true
                        collected.addAll(res.matches)
                    }
                }

                // Priorizar The Odds API sobre competiciones con partidos reales activos en esta ventana
                if (currentDiag.oddsApiConfigured && (force || now - lastOddsFetchEpochMs > 60_000L)) {
                    val activeComps = collected.map { it.competition }.distinctBy { it.id }
                    refreshOddsForCompetitions(if (activeComps.isNotEmpty()) activeComps else competitions)
                    lastOddsFetchEpochMs = System.currentTimeMillis()
                }

                // Enriquecimiento en vivo y pre-partido (estadísticas, bajas, H2H, eventos y cuotas reales)
                val enriched = coroutineScope {
                    collected.mapIndexed { idx, match ->
                        async {
                            val withOdds = attachRealOddsIfAvailable(match)
                            val needsSummary = withOdds.status == MatchStatus.LIVE ||
                                withOdds.status == MatchStatus.HALFTIME ||
                                withOdds.status == MatchStatus.FINISHED ||
                                (withOdds.status == MatchStatus.SCHEDULED && idx < 24)
                            when {
                                !needsSummary -> withOdds
                                withOdds.dataSource == DataProviderSource.ESPN_LIVE ->
                                    enrichEspnMatchSummary(withOdds)
                                withOdds.dataSource == DataProviderSource.API_FOOTBALL &&
                                    withOdds.status == MatchStatus.LIVE ->
                                    enrichApiFootballMatchStats(withOdds)
                                else -> withOdds
                            }
                        }
                    }.awaitAll()
                }

                enriched.filter { it.status == MatchStatus.LIVE }.forEach { liveMatch ->
                    recordLiveTimeSnapshot(liveMatch)
                }

                val withTimelines = enriched.map { m ->
                    m.copy(timeline = buildTimePoints(dao.getSnapshotsOnce(m.id)))
                }

                val sorted = withTimelines.sortedWith(
                    compareBy<MatchSnapshot> {
                        when (it.status) {
                            MatchStatus.LIVE -> 0
                            MatchStatus.HALFTIME -> 1
                            MatchStatus.SCHEDULED -> 2
                            MatchStatus.POSTPONED -> 3
                            MatchStatus.FINISHED -> 4
                        }
                    }.thenBy { it.startTimeEpochMs }
                )

                val updateTime = System.currentTimeMillis()
                lastFetchEpochMs = updateTime
                val hasPickcenterOdds = sorted.any { it.odds != null }
                val resolvedOddsSource = when {
                    currentDiag.oddsApiConfigured && hasPickcenterOdds -> "The Odds API v4 + ESPN Pickcenter"
                    currentDiag.oddsApiConfigured -> "The Odds API v4 (activa)"
                    hasPickcenterOdds -> "ESPN Pickcenter (cuotas reales en vivo)"
                    else -> "SIN CUOTAS (sin proveedor disponible para esta fecha)"
                }

                if (anyNetworkSuccess) {
                    _matches.value = sorted
                    cacheMatchesInRoom(sorted)
                    val activeSrc = sorted.firstOrNull()?.dataSource ?: currentDiag.primarySource
                    _diagnostics.value = currentDiag.copy(
                        connectionStatus = if (rateLimited) ConnectionStatus.RATE_LIMITED else ConnectionStatus.CONNECTED,
                        primarySource = activeSrc,
                        oddsSource = resolvedOddsSource,
                        oddsApiConfigured = currentDiag.oddsApiConfigured || hasPickcenterOdds,
                        lastUpdatedMs = updateTime,
                        statusDetail = if (sorted.isEmpty()) {
                            "Conectado (${activeSrc.label}). Sin partidos programados en la fecha seleccionada."
                        } else {
                            "Conectado (${activeSrc.label}). ${sorted.size} partidos sincronizados."
                        }
                    )
                } else {
                    val cached = loadCachedMatches()
                    _matches.value = cached
                    _diagnostics.value = currentDiag.copy(
                        connectionStatus = ConnectionStatus.OFFLINE,
                        primarySource = DataProviderSource.CACHED,
                        lastUpdatedMs = cached.maxOfOrNull { it.lastUpdatedMs } ?: 0L,
                        statusDetail = if (cached.isEmpty()) {
                            "Sin conexión con proveedores deportivos. No hay datos almacenados."
                        } else {
                            "Sin conexión actual. Mostrando ${cached.size} registros en caché local."
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error refreshing competitions", e)
                val cached = loadCachedMatches()
                if (cached.isNotEmpty()) _matches.value = cached
                _diagnostics.value = currentDiag.copy(
                    connectionStatus = ConnectionStatus.ERROR,
                    lastUpdatedMs = System.currentTimeMillis(),
                    statusDetail = "Error de red: ${e.localizedMessage ?: "desconocido"}"
                )
            }
        }
    }

    suspend fun fetchMatchDetail(matchId: String): MatchSnapshot? = withContext(Dispatchers.IO) {
        val current = _matches.value.firstOrNull { it.id == matchId } ?: return@withContext null
        val updated = when (current.dataSource) {
            DataProviderSource.ESPN_LIVE -> enrichEspnMatchSummary(current)
            DataProviderSource.API_FOOTBALL -> enrichApiFootballMatchStats(current)
            else -> current
        }
        val withOdds = attachRealOddsIfAvailable(updated)
        if (withOdds.status == MatchStatus.LIVE) {
            recordLiveTimeSnapshot(withOdds)
        }
        val finalMatch = withOdds.copy(timeline = buildTimePoints(dao.getSnapshotsOnce(withOdds.id)))
        _matches.value = _matches.value.map { if (it.id == matchId) finalMatch else it }
        finalMatch
    }

    suspend fun getSnapshotsForMatch(matchId: String): List<MatchTimePoint> = withContext(Dispatchers.IO) {
        buildTimePoints(dao.getSnapshotsOnce(matchId))
    }

    private suspend fun fetchScheduleEventsForSlug(
        leagueSlug: String,
        teamId: String,
        fallbackCompName: String
    ): List<HistoricalMatchSummary> {
        return try {
            val response = NetworkClientFactory.espnService.getTeamSchedule(
                leagueSlug = leagueSlug,
                teamId = teamId
            )
            if (!response.isSuccessful) return emptyList()
            val dto = response.body() ?: return emptyList()
            LiveMatchMapper.extractEspnScheduleEvents(dto, fallbackCompName, teamId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun fetchPastMatchTeamBoxscore(
        matchId: String,
        teamId: String
    ): TeamStats? {
        if (matchId.isBlank() || teamId.isBlank()) return null
        val now = System.currentTimeMillis()
        val cached = espnBoxscoreCache[matchId]
        if (cached != null && (now - cached.first) < TEAM_HISTORY_CACHE_TTL_MS) {
            return cached.second[teamId]
        }
        return try {
            val response = NetworkClientFactory.espnService.getMatchSummary(
                leagueSlug = "all",
                eventId = matchId
            )
            if (!response.isSuccessful) return null
            val dto = response.body() ?: return null
            val byTeam = LiveMatchMapper.extractTeamBoxscoreById(dto)
            espnBoxscoreCache[matchId] = System.currentTimeMillis() to byTeam
            byTeam[teamId]
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchTeamHistory(
        competition: CompetitionInfo,
        teamId: String,
        teamName: String,
        limit: Int = 10,
        enrichBoxscores: Boolean = false
    ): TeamHistoricalProfile? = withContext(Dispatchers.IO) {
        if (teamId.isBlank()) return@withContext null
        val cacheKey = "${competition.espnSlug}:$teamId:$limit:${if (enrichBoxscores) "full" else "lite"}"
        val now = System.currentTimeMillis()
        val cached = teamHistoryCache[cacheKey]
        if (cached != null && (now - cached.first) < TEAM_HISTORY_CACHE_TTL_MS) {
            return@withContext cached.second
        }
        try {
            val byMatchId = linkedMapOf<String, HistoricalMatchSummary>()
            fun addAll(items: List<HistoricalMatchSummary>) {
                items.forEach { item ->
                    if (item.matchId.isNotBlank() && !byMatchId.containsKey(item.matchId)) {
                        byMatchId[item.matchId] = item
                    }
                }
            }

            // 1. Calendario de la competición actual
            addAll(fetchScheduleEventsForSlug(competition.espnSlug, teamId, competition.shortName))

            // 2. Si es copa o muestra escasa (< 6 PJ), consultar calendario global ESPN
            if (byMatchId.size < 6) {
                addAll(fetchScheduleEventsForSlug("all", teamId, competition.shortName))
            }

            // 3. Si sigue escaso (< 6 PJ), resolver defaultLeague doméstica del club
            if (byMatchId.size < 6) {
                try {
                    val teamResp = NetworkClientFactory.espnService.getTeamDetail("all", teamId)
                    val defSlug = teamResp.body()?.team?.defaultLeague?.slug?.trim().orEmpty()
                    if (defSlug.isNotEmpty() && defSlug != competition.espnSlug) {
                        addAll(fetchScheduleEventsForSlug(defSlug, teamId, defSlug.uppercase(Locale.US)))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }

            var recent = byMatchId.values
                .sortedBy { it.dateIso }
                .takeLast(limit)
                .reversed()

            if (recent.isEmpty()) {
                teamHistoryCache[cacheKey] = System.currentTimeMillis() to null
                return@withContext null
            }

            if (enrichBoxscores) {
                val boxTargets = recent.take(4)
                val boxResults = coroutineScope {
                    boxTargets.map { m ->
                        async { m.matchId to fetchPastMatchTeamBoxscore(m.matchId, teamId) }
                    }.awaitAll().toMap()
                }
                recent = recent.map { m ->
                    val st = boxResults[m.matchId] ?: return@map m
                    val cards = if (st.yellowCards != null || st.redCards != null) {
                        (st.yellowCards ?: 0) + (st.redCards ?: 0)
                    } else null
                    m.copy(
                        cornersFor = st.cornersTotal,
                        shotsFor = st.shotsTotal,
                        shotsOnTargetFor = st.shotsOnTarget,
                        cardsFor = cards
                    )
                }
            }

            val profile = LiveMatchMapper.buildHistoricalProfileFromSummaries(teamId, teamName, recent)
            teamHistoryCache[cacheKey] = System.currentTimeMillis() to profile
            profile
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed fetching team history for $teamName: ${e.message}")
            null
        }
    }

    suspend fun preloadHistoriesForMatches(
        matches: List<MatchSnapshot>,
        maxMatches: Int = 30
    ): Map<String, Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>> = withContext(Dispatchers.IO) {
        val targets = matches
            .filter { it.status != MatchStatus.FINISHED && it.status != MatchStatus.POSTPONED }
            .sortedWith(
                compareBy<MatchSnapshot> {
                    if (it.status == MatchStatus.LIVE || it.status == MatchStatus.HALFTIME) 0 else 1
                }.thenByDescending { if (it.odds != null) 1 else 0 }
            )
            .take(maxMatches)

        val entries = coroutineScope {
            targets.mapIndexed { idx, m ->
                async {
                    val enrichBoxes = idx < 10
                    val hDef = async { fetchTeamHistory(m.competition, m.homeTeamId, m.homeTeamName, 10, enrichBoxes) }
                    val aDef = async { fetchTeamHistory(m.competition, m.awayTeamId, m.awayTeamName, 10, enrichBoxes) }
                    m.id to (hDef.await() to aDef.await())
                }
            }.awaitAll()
        }
        entries.toMap()
    }

    // --- PROVEEDORES DE RED RETROFIT + MOSHI ---

    private data class ProviderFetchResult(
        val success: Boolean,
        val matches: List<MatchSnapshot>,
        val rateLimited: Boolean = false
    )

    private suspend fun fetchEspnScoreboard(
        comp: CompetitionInfo,
        dateParam: String?
    ): ProviderFetchResult {
        return try {
            val response = NetworkClientFactory.espnService.getScoreboard(
                leagueSlug = comp.espnSlug,
                dates = dateParam
            )
            if (!response.isSuccessful) return ProviderFetchResult(false, emptyList())
            val dto = response.body() ?: return ProviderFetchResult(false, emptyList())
            ProviderFetchResult(true, LiveMatchMapper.mapEspnScoreboard(dto, comp))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "ESPN scoreboard failed for ${comp.espnSlug}: ${e.message}")
            ProviderFetchResult(false, emptyList())
        }
    }

    private suspend fun enrichEspnMatchSummary(match: MatchSnapshot): MatchSnapshot {
        val rawEventId = match.id.substringAfterLast("_")
        return try {
            val response = NetworkClientFactory.espnService.getMatchSummary(
                leagueSlug = match.competition.espnSlug,
                eventId = rawEventId
            )
            if (!response.isSuccessful) return match
            val dto = response.body() ?: return match
            LiveMatchMapper.applyEspnSummary(match, dto)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "ESPN summary error for ${match.id}: ${e.message}")
            match
        }
    }

    private suspend fun fetchFromApiFootball(
        competitions: List<CompetitionInfo>,
        dateWindow: DateWindowFilter
    ): ProviderFetchResult {
        if (!ApiKeyConfig.hasApiFootballKey()) return ProviderFetchResult(false, emptyList())
        return try {
            val response = if (dateWindow == DateWindowFilter.TODAY) {
                NetworkClientFactory.apiFootballService.getFixtures(date = formatIsoDate(dateWindow))
            } else {
                NetworkClientFactory.apiFootballService.getFixtures(date = formatIsoDate(dateWindow))
            }
            if (response.code() == 429) {
                return ProviderFetchResult(false, emptyList(), rateLimited = true)
            }
            if (!response.isSuccessful) return ProviderFetchResult(false, emptyList())
            val items = response.body()?.response.orEmpty()
            val targetLeagueIds = competitions.associateBy { it.apiFootballId }
            val mapped = items.mapNotNull { item ->
                LiveMatchMapper.mapApiFootballFixture(item, targetLeagueIds)
            }
            ProviderFetchResult(true, mapped)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "API-Football error: ${e.message}")
            ProviderFetchResult(false, emptyList())
        }
    }

    private suspend fun enrichApiFootballMatchStats(match: MatchSnapshot): MatchSnapshot {
        if (!ApiKeyConfig.hasApiFootballKey()) return match
        val fixId = match.id.substringAfterLast("_")
        return try {
            coroutineScope {
                val statsDeferred = async {
                    NetworkClientFactory.apiFootballService.getFixtureStatistics(fixId)
                }
                val eventsDeferred = async {
                    NetworkClientFactory.apiFootballService.getFixtureEvents(fixId)
                }
                val statsResp = statsDeferred.await()
                val eventsResp = eventsDeferred.await()

                var homeStats = match.statsHome
                var awayStats = match.statsAway
                if (statsResp.isSuccessful) {
                    statsResp.body()?.response.orEmpty().forEach { entry ->
                        val tId = entry.team?.id?.toString()
                        val parsed = LiveMatchMapper.parseApiFootballStatItems(entry.statistics)
                        when (tId) {
                            match.homeTeamId -> homeStats = LiveMatchMapper.mergeStats(homeStats, parsed)
                            match.awayTeamId -> awayStats = LiveMatchMapper.mergeStats(awayStats, parsed)
                        }
                    }
                }

                val events = if (eventsResp.isSuccessful) {
                    LiveMatchMapper.deduplicateEvents(
                        LiveMatchMapper.mapApiFootballEvents(
                            eventsResp.body()?.response,
                            match.homeTeamId,
                            match.awayTeamId
                        )
                    )
                } else {
                    match.events
                }
                val finalEvents = if (events.isNotEmpty()) events else match.events

                match.copy(
                    statsHome = homeStats,
                    statsAway = awayStats,
                    events = finalEvents,
                    playerDiscipline = LiveMatchMapper.extractBookedPlayers(finalEvents),
                    lastUpdatedMs = System.currentTimeMillis(),
                    missingMetrics = LiveMatchMapper.buildMissingMetricsList(homeStats, awayStats, match.status)
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            match
        }
    }

    private suspend fun fetchFromSportmonks(
        competitions: List<CompetitionInfo>
    ): ProviderFetchResult {
        if (!ApiKeyConfig.hasSportmonksToken()) return ProviderFetchResult(false, emptyList())
        return try {
            val response = NetworkClientFactory.sportmonksService.getInPlayLivescores()
            if (response.code() == 429) {
                return ProviderFetchResult(false, emptyList(), rateLimited = true)
            }
            if (!response.isSuccessful) return ProviderFetchResult(false, emptyList())
            val fixtures = response.body()?.data.orEmpty()
            val mapped = fixtures.mapNotNull { fixture ->
                LiveMatchMapper.mapSportmonksFixture(fixture, competitions)
            }
            ProviderFetchResult(true, mapped)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sportmonks error: ${e.message}")
            ProviderFetchResult(false, emptyList())
        }
    }

    private suspend fun fetchFromSportradar(
        competitions: List<CompetitionInfo>
    ): ProviderFetchResult {
        if (!ApiKeyConfig.hasSportradarKey()) return ProviderFetchResult(false, emptyList())
        return try {
            val response = NetworkClientFactory.sportradarService.getLiveSummaries()
            if (response.code() == 429) {
                return ProviderFetchResult(false, emptyList(), rateLimited = true)
            }
            if (!response.isSuccessful) return ProviderFetchResult(false, emptyList())
            val summaries = response.body()?.summaries.orEmpty()
            val mapped = summaries.mapNotNull { summary ->
                LiveMatchMapper.mapSportradarSummary(summary, competitions)
            }
            ProviderFetchResult(true, mapped)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sportradar error: ${e.message}")
            ProviderFetchResult(false, emptyList())
        }
    }

    private suspend fun refreshOddsForCompetitions(competitions: List<CompetitionInfo>) {
        if (!ApiKeyConfig.hasOddsApiKey()) return
        val keys = competitions.mapNotNull { it.oddsApiSportKey }.distinct().take(12)
        for (sportKey in keys) {
            try {
                val resp = NetworkClientFactory.oddsApiService.getSportOdds(sportKey = sportKey)
                if (!resp.isSuccessful) continue
                val events = resp.body().orEmpty()
                oddsCache.putAll(LiveMatchMapper.mapOddsEvents(events))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Odds API error for $sportKey: ${e.message}")
            }
        }
    }

    private fun attachRealOddsIfAvailable(match: MatchSnapshot): MatchSnapshot {
        val found = oddsCache.entries.firstOrNull { (k, _) ->
            val parts = k.split("_vs_")
            parts.size == 2 &&
                LiveMatchMapper.teamNamesMatch(match.homeTeamName, parts[0]) &&
                LiveMatchMapper.teamNamesMatch(match.awayTeamName, parts[1])
        }?.value
        return if (found != null) match.copy(odds = found) else match
    }

    // --- ROOM CACHE & SNAPSHOT RECORDING ---

    private fun buildTimePoints(snapshots: List<TimeSnapshotEntity>): List<MatchTimePoint> {
        return snapshots.map { snap ->
            val totalShots = (snap.homeShots + snap.awayShots).coerceAtLeast(1).toFloat()
            val hIdx = (snap.homePossessionPct * 0.5f + (snap.homeShots / totalShots) * 50f).coerceIn(10f, 90f)
            val homeCardsSum = if (snap.homeYellowCards != null || snap.homeRedCards != null) {
                (snap.homeYellowCards ?: 0) + (snap.homeRedCards ?: 0)
            } else null
            val awayCardsSum = if (snap.awayYellowCards != null || snap.awayRedCards != null) {
                (snap.awayYellowCards ?: 0) + (snap.awayRedCards ?: 0)
            } else null
            MatchTimePoint(
                minute = snap.minute,
                homeCorners = snap.homeCorners,
                awayCorners = snap.awayCorners,
                homeShots = snap.homeShots,
                awayShots = snap.awayShots,
                homeDangerousAttacks = snap.homeDangerousAttacks,
                awayDangerousAttacks = snap.awayDangerousAttacks,
                homePressureIndex = hIdx,
                awayPressureIndex = 100f - hIdx,
                homeFouls = snap.homeFouls,
                awayFouls = snap.awayFouls,
                homeCards = homeCardsSum,
                awayCards = awayCardsSum
            )
        }
    }

    private suspend fun recordLiveTimeSnapshot(match: MatchSnapshot) {
        if (match.minute <= 0) return
        val existing = dao.getSnapshotsOnce(match.id)
        if (existing.any { it.minute == match.minute }) return
        dao.insertSnapshot(
            TimeSnapshotEntity(
                matchId = match.id,
                minute = match.minute,
                homeCorners = match.statsHome.cornersTotal ?: 0,
                awayCorners = match.statsAway.cornersTotal ?: 0,
                homeShots = match.statsHome.shotsTotal ?: 0,
                awayShots = match.statsAway.shotsTotal ?: 0,
                homeDangerousAttacks = match.statsHome.dangerousAttacks ?: 0,
                awayDangerousAttacks = match.statsAway.dangerousAttacks ?: 0,
                homePossessionPct = match.statsHome.possessionPct ?: 50,
                recordedAtMs = System.currentTimeMillis(),
                homeFouls = match.statsHome.fouls,
                awayFouls = match.statsAway.fouls,
                homeYellowCards = match.statsHome.yellowCards,
                awayYellowCards = match.statsAway.yellowCards,
                homeRedCards = match.statsHome.redCards,
                awayRedCards = match.statsAway.redCards
            )
        )
    }

    private suspend fun cacheMatchesInRoom(matches: List<MatchSnapshot>) {
        val entities = matches.map { m ->
            CachedMatchEntity(
                matchId = m.id,
                competitionId = m.competition.id,
                homeTeamName = m.homeTeamName,
                awayTeamName = m.awayTeamName,
                status = m.status.name,
                minute = m.minute,
                homeScore = m.homeScore,
                awayScore = m.awayScore,
                dataSource = m.dataSource.name,
                lastUpdatedMs = m.lastUpdatedMs,
                payloadJson = serializeBasicMatch(m)
            )
        }
        dao.upsertMatches(entities)
    }

    private suspend fun loadCachedMatches(): List<MatchSnapshot> {
        return dao.getAllCachedMatchesOnce().mapNotNull { entity ->
            val comp = CompetitionCatalog.byId(entity.competitionId) ?: return@mapNotNull null
            val st = MatchStatus.entries.firstOrNull { it.name == entity.status } ?: MatchStatus.SCHEDULED
            MatchSnapshot(
                id = entity.matchId,
                competition = comp,
                season = "2026/27",
                roundOrMatchday = "Caché local",
                isKnockout = comp.isKnockoutDefault,
                status = st,
                minute = entity.minute,
                clockDisplay = if (st == MatchStatus.LIVE) "${entity.minute}'" else st.label,
                homeTeamId = "",
                homeTeamName = entity.homeTeamName,
                homeShortName = entity.homeTeamName.take(12),
                homeLogoUrl = null,
                awayTeamId = "",
                awayTeamName = entity.awayTeamName,
                awayShortName = entity.awayTeamName.take(12),
                awayLogoUrl = null,
                homeScore = entity.homeScore,
                awayScore = entity.awayScore,
                halfTimeHomeScore = null,
                halfTimeAwayScore = null,
                startTimeIso = "",
                startTimeEpochMs = entity.lastUpdatedMs,
                statsHome = TeamStats(),
                statsAway = TeamStats(),
                events = emptyList(),
                timeline = emptyList(),
                odds = null,
                lastUpdatedMs = entity.lastUpdatedMs,
                dataSource = DataProviderSource.CACHED,
                missingMetrics = listOf("Modo caché sin conexión: estadísticas detalladas no actualizadas")
            )
        }
    }

    private fun serializeBasicMatch(m: MatchSnapshot): String = JSONObject().apply {
        put("id", m.id)
        put("home", m.homeTeamName)
        put("away", m.awayTeamName)
        put("score", "${m.homeScore ?: "-"}-${m.awayScore ?: "-"}")
    }.toString()

    private fun formatDateParam(window: DateWindowFilter): String {
        val cal = Calendar.getInstance()
        return when (window) {
            DateWindowFilter.TODAY -> SimpleDateFormat("yyyyMMdd", Locale.US).format(cal.time)
            DateWindowFilter.YESTERDAY -> {
                cal.add(Calendar.DAY_OF_YEAR, -1)
                SimpleDateFormat("yyyyMMdd", Locale.US).format(cal.time)
            }
            DateWindowFilter.TOMORROW -> {
                cal.add(Calendar.DAY_OF_YEAR, 1)
                SimpleDateFormat("yyyyMMdd", Locale.US).format(cal.time)
            }
            DateWindowFilter.WEEK -> {
                val endCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 6) }
                val startStr = SimpleDateFormat("yyyyMMdd", Locale.US).format(cal.time)
                val endStr = SimpleDateFormat("yyyyMMdd", Locale.US).format(endCal.time)
                "$startStr-$endStr"
            }
        }
    }

    private fun formatIsoDate(window: DateWindowFilter): String {
        val cal = Calendar.getInstance()
        when (window) {
            DateWindowFilter.YESTERDAY -> cal.add(Calendar.DAY_OF_YEAR, -1)
            DateWindowFilter.TOMORROW -> cal.add(Calendar.DAY_OF_YEAR, 1)
            else -> Unit
        }
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    companion object {
        private const val TAG = "SportsDataRepository"
        private const val TEAM_HISTORY_CACHE_TTL_MS = 10 * 60 * 1000L

        fun create(context: Context): SportsDataRepository {
            val db = com.example.data.local.RadarDatabase.getInstance(context)
            return SportsDataRepository(db.radarDao())
        }
    }
}
