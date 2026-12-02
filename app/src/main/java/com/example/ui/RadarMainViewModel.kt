package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiInsightState
import com.example.data.ai.GeminiTacticalAssistant
import com.example.data.firebase.PredictionAuditRepository
import com.example.data.firebase.PredictionLog
import com.example.data.firebase.PredictionStatus
import com.example.data.firebase.TrackedMatch
import com.example.data.remote.DateWindowFilter
import com.example.data.remote.FeedDiagnostics
import com.example.data.remote.SportsDataRepository
import com.example.domain.engine.NextCardPredictionEngine
import com.example.domain.engine.ProbabilitySurgeDetector
import com.example.domain.engine.SituationalContextEngine
import com.example.domain.engine.StatisticalPredictionEngine
import com.example.domain.model.*
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface FirestoreStreamState<out T> {
    data object Loading : FirestoreStreamState<Nothing>
    data class Success<T>(val data: T) : FirestoreStreamState<T>
    data class Error(val message: String) : FirestoreStreamState<Nothing>
}

enum class MatchStatusFilter(val label: String) {
    ALL("Todos"),
    SCHEDULED("Próximos"),
    LIVE("En Vivo"),
    FINISHED("Finalizados")
}

data class MatchFilters(
    val selectedCountry: String = "Todos",
    val selectedCompetitionId: String? = null,
    val teamQuery: String = "",
    val dateWindow: DateWindowFilter = DateWindowFilter.TODAY,
    val statusFilter: MatchStatusFilter = MatchStatusFilter.ALL,
    val liveOnly: Boolean = false,
    val knockoutOnly: Boolean = false,
    val postponedOnly: Boolean = false
)

data class MatchDetailState(
    val match: MatchSnapshot? = null,
    val isLoadingDetail: Boolean = false,
    val halfFilter: HalfFilter = HalfFilter.FULL_MATCH,
    val radarWindow: PredictionWindow = PredictionWindow.MIN_5,
    val contextReport: MatchContextReport? = null,
    val nextCardForecast: NextCardForecast? = null,
    val radarPredictions: List<RadarPrediction> = emptyList(),
    val markets: List<MarketAnalysis> = emptyList(),
    val allMarkets: List<MarketAnalysis> = emptyList(),
    val valueBets: List<ValueBetOpportunity> = emptyList(),
    val alerts: List<MomentumAlert> = emptyList(),
    val homeHistory: TeamHistoricalProfile? = null,
    val awayHistory: TeamHistoricalProfile? = null,
    val aiInsight: AiInsightState = AiInsightState.Idle
)

class RadarMainViewModel(
    private val sportsRepository: SportsDataRepository,
    private val auditRepository: PredictionAuditRepository,
    private val geminiAssistant: GeminiTacticalAssistant,
    private val currentUserId: String
) : ViewModel() {

    private val _filters = MutableStateFlow(MatchFilters())
    val filters: StateFlow<MatchFilters> = _filters.asStateFlow()

    private val _selectedRadarWindow = MutableStateFlow(PredictionWindow.MIN_5)
    val selectedRadarWindow: StateFlow<PredictionWindow> = _selectedRadarWindow.asStateFlow()

    private val _selectedRadarMarketFilter = MutableStateFlow(RadarMarketFilter.ALL)
    val selectedRadarMarketFilter: StateFlow<RadarMarketFilter> = _selectedRadarMarketFilter.asStateFlow()

    private val _pollingIntervalSec = MutableStateFlow(30)
    val pollingIntervalSec: StateFlow<Int> = _pollingIntervalSec.asStateFlow()

    private val _detailState = MutableStateFlow(MatchDetailState())
    val detailState: StateFlow<MatchDetailState> = _detailState.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _selectedHistoryMatchId = MutableStateFlow<String?>(null)
    val selectedHistoryMatchId: StateFlow<String?> = _selectedHistoryMatchId.asStateFlow()

    private val _historySampleSize = MutableStateFlow(10)
    val historySampleSize: StateFlow<Int> = _historySampleSize.asStateFlow()

    private val _historyPair = MutableStateFlow<Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>>(null to null)
    val historyPair: StateFlow<Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>> = _historyPair.asStateFlow()

    private val _historiesByMatchId =
        MutableStateFlow<Map<String, Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>>>(emptyMap())
    val historiesByMatchId: StateFlow<Map<String, Pair<TeamHistoricalProfile?, TeamHistoricalProfile?>>> =
        _historiesByMatchId.asStateFlow()

    private val _isLoadingHistory = MutableStateFlow(false)
    val isLoadingHistory: StateFlow<Boolean> = _isLoadingHistory.asStateFlow()

    val diagnostics: StateFlow<FeedDiagnostics> = sportsRepository.diagnostics
    val allMatches: StateFlow<List<MatchSnapshot>> = sportsRepository.matches

    val upcomingMatches: StateFlow<List<MatchSnapshot>> = allMatches
        .map { matches ->
            matches.filter { it.status == MatchStatus.SCHEDULED }
                .sortedBy { it.startTimeEpochMs }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val filteredMatches: StateFlow<List<MatchSnapshot>> = combine(
        allMatches,
        _filters
    ) { matches, f ->
        fun statusPriority(status: MatchStatus): Int = when (status) {
            MatchStatus.LIVE -> 0
            MatchStatus.HALFTIME -> 1
            MatchStatus.SCHEDULED -> 2
            MatchStatus.FINISHED -> 3
            MatchStatus.POSTPONED -> 4
        }
        matches.filter { m ->
            val countryOk = f.selectedCountry == "Todos" || m.competition.country == f.selectedCountry
            val compOk = f.selectedCompetitionId == null || m.competition.id == f.selectedCompetitionId
            val teamOk = f.teamQuery.isBlank() ||
                m.homeTeamName.contains(f.teamQuery, ignoreCase = true) ||
                m.awayTeamName.contains(f.teamQuery, ignoreCase = true) ||
                m.competition.name.contains(f.teamQuery, ignoreCase = true)
            val statusOk = when (f.statusFilter) {
                MatchStatusFilter.ALL -> true
                MatchStatusFilter.SCHEDULED -> m.status == MatchStatus.SCHEDULED
                MatchStatusFilter.LIVE -> m.status == MatchStatus.LIVE || m.status == MatchStatus.HALFTIME
                MatchStatusFilter.FINISHED -> m.status == MatchStatus.FINISHED
            }
            val liveOk = !f.liveOnly || m.status == MatchStatus.LIVE || m.status == MatchStatus.HALFTIME
            val koOk = !f.knockoutOnly || m.isKnockout
            val postOk = !f.postponedOnly || m.status == MatchStatus.POSTPONED
            countryOk && compOk && teamOk && statusOk && liveOk && koOk && postOk
        }.sortedWith(
            compareBy<MatchSnapshot> { statusPriority(it.status) }
                .thenBy {
                    if (it.status == MatchStatus.FINISHED) -it.startTimeEpochMs else it.startTimeEpochMs
                }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val liveCardForecasts: StateFlow<List<NextCardForecast>> = combine(
        allMatches,
        _selectedRadarWindow
    ) { matches, window ->
        matches.filter { it.status == MatchStatus.LIVE || it.status == MatchStatus.HALFTIME }
            .map { m ->
                NextCardPredictionEngine.analyzeNextCard(
                    match = m,
                    window = window,
                    recentSnapshots = m.timeline
                )
            }
            .sortedWith(
                compareByDescending<NextCardForecast> { it.hasSufficientData }
                    .thenByDescending { it.anyCardProbability ?: -1.0 }
            )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val liveRadarPredictions: StateFlow<List<RadarPrediction>> = combine(
        allMatches,
        _selectedRadarWindow,
        _selectedRadarMarketFilter
    ) { matches, window, marketFilter ->
        matches.filter { it.status == MatchStatus.LIVE || it.status == MatchStatus.HALFTIME }
            .flatMap { m ->
                StatisticalPredictionEngine.generateRadarPredictions(m, window, m.timeline)
                    .filter { it.eventType != RadarEventType.NO_RELEVANT_EVENT }
                    .filter { pred ->
                        when (marketFilter) {
                            RadarMarketFilter.ALL -> true
                            RadarMarketFilter.CARDS -> pred.eventType == RadarEventType.NEXT_CARD || pred.eventType == RadarEventType.NEXT_FOUL
                            RadarMarketFilter.CORNERS -> pred.eventType == RadarEventType.NEXT_CORNER
                            RadarMarketFilter.SHOTS -> pred.eventType == RadarEventType.NEXT_SHOT || pred.eventType == RadarEventType.NEXT_SHOT_ON_TARGET
                            RadarMarketFilter.GOALS -> pred.eventType == RadarEventType.NEXT_GOAL || pred.eventType == RadarEventType.HOME_GOAL || pred.eventType == RadarEventType.AWAY_GOAL
                        }
                    }
            }
            .sortedByDescending { it.probability }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val momentumAlerts: StateFlow<List<MomentumAlert>> = allMatches
        .map { matches ->
            matches.filter { it.status == MatchStatus.LIVE }
                .flatMap { m -> StatisticalPredictionEngine.detectMomentumAlerts(m, m.timeline) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val liveMatches: StateFlow<List<MatchSnapshot>> = allMatches
        .map { matches ->
            matches.filter { it.status == MatchStatus.LIVE || it.status == MatchStatus.HALFTIME }
                .sortedWith(compareByDescending<MatchSnapshot> { it.status == MatchStatus.LIVE }.thenByDescending { it.minute })
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val picksIa: StateFlow<List<MarketAnalysis>> = combine(
        allMatches,
        _historiesByMatchId
    ) { matches, histories ->
        StatisticalPredictionEngine.selectPicksIa(matches, histories, maxPerMatch = 3)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val radarDeValor: StateFlow<List<ValueBetOpportunity>> = combine(
        allMatches,
        _historiesByMatchId
    ) { matches, histories ->
        StatisticalPredictionEngine.buildRadarDeValor(matches, histories)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val top10Trends: StateFlow<List<DailyTeamTrend>> = combine(
        allMatches,
        _historiesByMatchId
    ) { matches, histories ->
        StatisticalPredictionEngine.computeTop10TeamTrends(matches, histories)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val allMarketAnalyses: StateFlow<List<MarketAnalysis>> = picksIa

    val allValueBets: StateFlow<List<ValueBetOpportunity>> = combine(
        allMatches,
        _historiesByMatchId
    ) { matches, histories ->
        matches.filter { it.odds != null }
            .flatMap { m ->
                val pair = histories[m.id]
                val eligibleMarkets = StatisticalPredictionEngine.analyzeMarkets(m, pair?.first, pair?.second)
                    .filter { it.confidence != ConfidenceLevel.BAJA }
                StatisticalPredictionEngine.detectValueBets(m, eligibleMarkets)
            }
            .filter {
                it.confidence != ConfidenceLevel.BAJA &&
                    StatisticalPredictionEngine.isAboveMinHitRate(it.modelProbability) &&
                    it.realDecimalOdds >= StatisticalPredictionEngine.MIN_MARKET_ODDS
            }
            .sortedWith(
                compareByDescending<ValueBetOpportunity> { it.isConfirmedValueBet }
                    .thenByDescending { it.expectedValue }
                    .thenByDescending { it.modelProbability }
            )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val predictionLogsState: StateFlow<FirestoreStreamState<List<PredictionLog>>> =
        auditRepository.observePredictionLogs(currentUserId)
            .map<List<PredictionLog>, FirestoreStreamState<List<PredictionLog>>> {
                FirestoreStreamState.Success(it)
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing predictionLogs", rootError)
                emit(FirestoreStreamState.Error(rootError.message ?: "Error al cargar historial de predicciones."))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), FirestoreStreamState.Loading)

    val trackedMatchesState: StateFlow<FirestoreStreamState<List<TrackedMatch>>> =
        auditRepository.observeTrackedMatches(currentUserId)
            .map<List<TrackedMatch>, FirestoreStreamState<List<TrackedMatch>>> {
                FirestoreStreamState.Success(it)
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing trackedMatches", rootError)
                emit(FirestoreStreamState.Error(rootError.message ?: "Error al cargar partidos fijados."))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), FirestoreStreamState.Loading)

    val modelPerformance: StateFlow<ModelPerformanceSummary> = predictionLogsState
        .map { state ->
            val logs = (state as? FirestoreStreamState.Success)?.data ?: emptyList()
            StatisticalPredictionEngine.computeModelPerformance(logs)
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000L),
            StatisticalPredictionEngine.computeModelPerformance(emptyList())
        )

    private val _probabilitySurges = MutableStateFlow<List<ProbabilitySurgeEvent>>(emptyList())
    val probabilitySurges: StateFlow<List<ProbabilitySurgeEvent>> = _probabilitySurges.asStateFlow()

    private val _pendingSnackbarSurge = MutableStateFlow<ProbabilitySurgeEvent?>(null)
    val pendingSnackbarSurge: StateFlow<ProbabilitySurgeEvent?> = _pendingSnackbarSurge.asStateFlow()

    private val _dismissedSurgeIds = MutableStateFlow<Set<String>>(emptySet())
    private var baselineSurgeProbs: Map<ProbabilitySurgeDetector.SurgeKey, Double> = emptyMap()
    private val notifiedSurgeIds = mutableSetOf<String>()

    private var pollingJob: Job? = null
    private var aiJob: Job? = null
    private val autoSettledLogIds = mutableSetOf<String>()

    init {
        startLivePolling()
        observeOutcomeVerification()
        observeProbabilitySurges()
    }

    private fun observeProbabilitySurges() {
        viewModelScope.launch {
            combine(
                liveRadarPredictions,
                liveCardForecasts,
                momentumAlerts,
                _dismissedSurgeIds
            ) { preds, cards, momAlerts, dismissed ->
                ProbabilitySurgeDetector.evaluate(
                    previousBaseline = baselineSurgeProbs,
                    livePredictions = preds,
                    cardForecasts = cards,
                    momentumAlerts = momAlerts,
                    alreadyNotifiedIds = notifiedSurgeIds,
                    dismissedIds = dismissed
                )
            }.collect { output ->
                baselineSurgeProbs = output.updatedBaseline
                _probabilitySurges.value = output.priorityAlerts
                val candidate = output.snackbarCandidate
                if (candidate != null && candidate.id !in notifiedSurgeIds) {
                    notifiedSurgeIds += candidate.id
                    _pendingSnackbarSurge.value = candidate
                }
            }
        }
    }

    private fun observeOutcomeVerification() {
        viewModelScope.launch {
            combine(allMatches, predictionLogsState) { matches, logsState ->
                val logs = (logsState as? FirestoreStreamState.Success)?.data ?: emptyList()
                matches to logs
            }.collect { (matches, logs) ->
                if (matches.isEmpty() || logs.isEmpty()) return@collect
                val matchesById = matches.associateBy { it.id }
                val pending = logs.filter {
                    it.statusEnum() == PredictionStatus.PENDING && it.id !in autoSettledLogIds
                }
                if (pending.isEmpty()) return@collect
                val decisions = NextCardPredictionEngine.evaluatePendingRadarOutcomes(pending, matchesById)
                decisions.forEach { (log, targetStatus) ->
                    autoSettledLogIds += log.id
                    auditRepository.settlePrediction(log, targetStatus)
                }
            }
        }
    }

    private fun startLivePolling() {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive) {
                refreshNow(force = false)
                delay(_pollingIntervalSec.value * 1000L)
            }
        }
    }

    fun refreshNow(force: Boolean = true) {
        viewModelScope.launch {
            val f = _filters.value
            val comps = when {
                f.selectedCompetitionId != null ->
                    listOfNotNull(CompetitionCatalog.byId(f.selectedCompetitionId))
                f.selectedCountry != "Todos" ->
                    CompetitionCatalog.allCompetitions.filter { it.country == f.selectedCountry }
                else -> CompetitionCatalog.allCompetitions
            }
            sportsRepository.refreshCompetitions(
                competitions = comps,
                dateWindow = f.dateWindow,
                force = force
            )
            val currentMatches = allMatches.value
            if (currentMatches.isNotEmpty()) {
                val preloaded = sportsRepository.preloadHistoriesForMatches(currentMatches, maxMatches = 40)
                if (preloaded.isNotEmpty()) {
                    _historiesByMatchId.update { it + preloaded }
                }
            }
            // Si hay un partido abierto en detalle, refrescar su ficha también
            val openMatchId = _detailState.value.match?.id
            if (openMatchId != null) {
                val updated = allMatches.value.firstOrNull { it.id == openMatchId }
                if (updated != null) {
                    val cachedPair = _historiesByMatchId.value[openMatchId]
                    recomputeDetail(
                        updated,
                        _detailState.value.homeHistory ?: cachedPair?.first,
                        _detailState.value.awayHistory ?: cachedPair?.second
                    )
                }
            }
        }
    }

    fun updateFilters(transform: (MatchFilters) -> MatchFilters) {
        val old = _filters.value
        val updated = transform(old)
        _filters.value = updated
        if (old.dateWindow != updated.dateWindow ||
            old.selectedCountry != updated.selectedCountry ||
            old.selectedCompetitionId != updated.selectedCompetitionId
        ) {
            refreshNow(force = true)
        }
    }

    fun selectRadarWindow(window: PredictionWindow) {
        _selectedRadarWindow.value = window
    }

    fun selectRadarMarketFilter(filter: RadarMarketFilter) {
        _selectedRadarMarketFilter.value = filter
    }

    fun setPollingInterval(seconds: Int) {
        _pollingIntervalSec.value = seconds.coerceIn(15, 120)
        startLivePolling()
    }

    fun openMatchDetail(matchId: String) {
        aiJob?.cancel()
        val initial = allMatches.value.firstOrNull { it.id == matchId }
        val cachedPair = _historiesByMatchId.value[matchId]
        _detailState.value = MatchDetailState(
            match = initial,
            isLoadingDetail = true,
            homeHistory = cachedPair?.first,
            awayHistory = cachedPair?.second,
            aiInsight = AiInsightState.Idle
        )
        if (initial != null) {
            recomputeDetail(initial, cachedPair?.first, cachedPair?.second)
        }
        viewModelScope.launch {
            val fresh = sportsRepository.fetchMatchDetail(matchId) ?: initial
            if (fresh != null) {
                val homeHist = sportsRepository.fetchTeamHistory(
                    fresh.competition, fresh.homeTeamId, fresh.homeTeamName, 10, enrichBoxscores = true
                ) ?: cachedPair?.first
                val awayHist = sportsRepository.fetchTeamHistory(
                    fresh.competition, fresh.awayTeamId, fresh.awayTeamName, 10, enrichBoxscores = true
                ) ?: cachedPair?.second
                _historiesByMatchId.update { it + (fresh.id to (homeHist to awayHist)) }
                recomputeDetail(fresh, homeHist, awayHist)
            } else {
                _detailState.update { it.copy(isLoadingDetail = false) }
            }
        }
    }

    fun setDetailHalfFilter(filter: HalfFilter) {
        _detailState.update { it.copy(halfFilter = filter) }
    }

    fun setDetailRadarWindow(window: PredictionWindow) {
        _detailState.update { it.copy(radarWindow = window) }
        val current = _detailState.value.match ?: return
        recomputeDetail(current, _detailState.value.homeHistory, _detailState.value.awayHistory)
    }

    private fun recomputeDetail(
        match: MatchSnapshot,
        homeHist: TeamHistoricalProfile?,
        awayHist: TeamHistoricalProfile?
    ) {
        val window = _detailState.value.radarWindow
        val contextReport = SituationalContextEngine.evaluateMatchContext(match, homeHist, awayHist)
        val nextCardForecast = if (match.status == MatchStatus.LIVE || match.status == MatchStatus.HALFTIME) {
            NextCardPredictionEngine.analyzeNextCard(
                match = match,
                window = window,
                recentSnapshots = match.timeline,
                homeHistory = homeHist,
                awayHistory = awayHist,
                contextReport = contextReport
            )
        } else null
        val radar = StatisticalPredictionEngine.generateRadarPredictions(match, window, match.timeline)
        val rawMarkets = StatisticalPredictionEngine.analyzeMarkets(match, homeHist, awayHist)
        val markets = StatisticalPredictionEngine.selectSmartMatchPicks(rawMarkets, maxPicks = 4)
            .sortedByDescending { it.modelProbability }
        val valueBets = StatisticalPredictionEngine.buildRadarDeValor(
            matches = listOf(match),
            historiesByMatchId = mapOf(match.id to (homeHist to awayHist))
        )
        val alerts = StatisticalPredictionEngine.detectMomentumAlerts(match, match.timeline)

        _detailState.update {
            it.copy(
                match = match,
                isLoadingDetail = false,
                contextReport = contextReport,
                nextCardForecast = nextCardForecast,
                radarPredictions = radar,
                markets = markets,
                allMarkets = rawMarkets,
                valueBets = valueBets,
                alerts = alerts,
                homeHistory = homeHist,
                awayHistory = awayHist
            )
        }
    }

    fun requestGeminiInsight() {
        val state = _detailState.value
        val match = state.match ?: return
        aiJob?.cancel()
        aiJob = viewModelScope.launch {
            geminiAssistant.streamMatchInterpretation(
                match = match,
                radarPredictions = state.radarPredictions,
                markets = state.markets,
                valueBets = state.valueBets,
                alerts = state.alerts
            ).collect { aiState ->
                _detailState.update { it.copy(aiInsight = aiState) }
            }
        }
    }

    fun loadHistoricalComparison(matchId: String, sampleSize: Int) {
        _selectedHistoryMatchId.value = matchId
        _historySampleSize.value = sampleSize
        val match = allMatches.value.firstOrNull { it.id == matchId } ?: return
        _isLoadingHistory.value = true
        viewModelScope.launch {
            val h = sportsRepository.fetchTeamHistory(
                match.competition, match.homeTeamId, match.homeTeamName, sampleSize, enrichBoxscores = true
            )
            val a = sportsRepository.fetchTeamHistory(
                match.competition, match.awayTeamId, match.awayTeamName, sampleSize, enrichBoxscores = true
            )
            _historyPair.value = h to a
            _isLoadingHistory.value = false
        }
    }

    fun logNextCardForecast(forecast: NextCardForecast) {
        val prob = forecast.anyCardProbability ?: return
        viewModelScope.launch {
            val log = PredictionLog(
                userId = currentUserId,
                matchId = forecast.matchId,
                matchTitle = forecast.matchTitle,
                competitionName = forecast.competitionName,
                minute = forecast.minute.toLong(),
                market = RadarEventType.NEXT_CARD.name,
                selection = "Riesgo ${forecast.highestRiskSide.label} (${forecast.window.label})",
                modelProbability = prob,
                methodology = forecast.methodology,
                status = PredictionStatus.PENDING.name
            )
            val result = auditRepository.logPrediction(log)
            _actionMessage.value = if (result.isSuccess) {
                "Próxima Tarjeta registrada para verificación automática (${forecast.window.label})."
            } else {
                "No se pudo guardar: ${result.exceptionOrNull()?.localizedMessage ?: "error"}"
            }
        }
    }

    fun logRadarPrediction(prediction: RadarPrediction) {
        viewModelScope.launch {
            val log = PredictionLog(
                userId = currentUserId,
                matchId = prediction.matchId,
                matchTitle = prediction.matchTitle,
                competitionName = prediction.competitionName,
                minute = prediction.minute.toLong(),
                market = prediction.eventType.name,
                selection = "${prediction.favoredSide.label} (${prediction.window.label})",
                modelProbability = prediction.probability,
                methodology = prediction.methodology,
                status = PredictionStatus.PENDING.name
            )
            val result = auditRepository.logPrediction(log)
            _actionMessage.value = if (result.isSuccess) {
                "Predicción registrada en auditoría (${prediction.eventType.label})."
            } else {
                "No se pudo guardar: ${result.exceptionOrNull()?.localizedMessage ?: "error"}"
            }
        }
    }

    fun logMarketPrediction(market: MarketAnalysis, odds: Double? = null, ev: Double? = null) {
        viewModelScope.launch {
            val log = PredictionLog(
                userId = currentUserId,
                matchId = market.matchId,
                matchTitle = market.matchTitle,
                competitionName = market.competitionName,
                minute = allMatches.value.firstOrNull { it.id == market.matchId }?.minute?.toLong() ?: 0L,
                market = market.marketName,
                selection = market.selection,
                modelProbability = market.modelProbability,
                decimalOdds = odds,
                expectedValue = ev,
                methodology = market.methodology,
                status = PredictionStatus.PENDING.name
            )
            val result = auditRepository.logPrediction(log)
            _actionMessage.value = if (result.isSuccess) {
                "Mercado registrado para validación (${market.selection})."
            } else {
                "Error al registrar: ${result.exceptionOrNull()?.localizedMessage ?: "desconocido"}"
            }
        }
    }

    fun settlePrediction(log: PredictionLog, targetStatus: PredictionStatus) {
        viewModelScope.launch {
            val result = auditRepository.settlePrediction(log, targetStatus)
            _actionMessage.value = if (result.isSuccess) {
                "Predicción liquidada como ${targetStatus.name}."
            } else {
                "Error al liquidar: ${result.exceptionOrNull()?.localizedMessage ?: "error"}"
            }
        }
    }

    fun deletePrediction(logId: String) {
        viewModelScope.launch {
            val result = auditRepository.deletePrediction(logId, userId = currentUserId)
            if (result.isFailure) {
                _actionMessage.value = "Error al eliminar: ${result.exceptionOrNull()?.localizedMessage}"
            }
        }
    }

    fun togglePinMatch(match: MatchSnapshot, currentlyPinned: Boolean) {
        viewModelScope.launch {
            val result = if (currentlyPinned) {
                auditRepository.unpinMatch(match.id, userId = currentUserId)
            } else {
                auditRepository.pinMatch(
                    matchId = match.id,
                    competitionId = match.competition.id,
                    homeTeam = match.homeTeamName,
                    awayTeam = match.awayTeamName,
                    userId = currentUserId
                )
            }
            _actionMessage.value = if (result.isSuccess) {
                if (currentlyPinned) "Partido removido de seguimiento." else "Partido fijado en Radar."
            } else {
                "Error de seguimiento: ${result.exceptionOrNull()?.localizedMessage}"
            }
        }
    }

    fun dismissProbabilitySurge(alertId: String) {
        _dismissedSurgeIds.update { it + alertId }
    }

    fun consumeSnackbarSurge() {
        _pendingSnackbarSurge.value = null
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    private companion object {
        const val TAG = "RadarMainVM"
    }
}
