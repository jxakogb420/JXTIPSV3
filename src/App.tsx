import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  BarChart3,
  Calendar,
  KeyRound,
  Radar,
  RefreshCw,
  Search,
  TrendingUp,
  Tv
} from './components/icons';
import { ALL_COMPETITIONS } from './data/competitions';
import {
  analyzeNextCard,
  evaluatePendingRadarOutcomes
} from './engines/nextCardEngine';
import { evaluateProbabilitySurges } from './engines/probabilitySurgeDetector';
import {
  buildRadarDeValor,
  computeTop10TeamTrends,
  detectMomentumAlerts,
  generateRadarPredictions,
  selectPicksIa
} from './engines/statisticalEngine';
import {
  appendPredictionLog,
  loadPinnedMatchIds,
  loadPredictionLogs,
  togglePinnedMatchId,
  updatePredictionStatus
} from './services/predictionAuditStore';
import {
  enrichEspnMatchSummary,
  fetchLiveCompetitions,
  fetchTeamHistoriesForMatches,
  fetchTeamHistory,
  getServerProvidersStatus,
  loadProviderKeys,
  probeServerProviders,
  saveProviderKeys
} from './services/sportsDataService';
import {
  AppRoute,
  DailyTeamTrend,
  DateWindowFilter,
  FeedDiagnostics,
  MarketAnalysis,
  MatchSnapshot,
  MatchStatus,
  NextCardForecast,
  PredictionLog,
  ProbabilitySurgeEvent,
  RadarPrediction,
  TeamHistoricalProfile,
  TeamTrendCategory,
  ValueBetOpportunity,
  ValueRadarCategory
} from './types/radar';
import {
  ConnectionTelemetryBanner,
  EmptyDataNotice,
  MatchSummaryCard
} from './components/MatchAndMarketCards';
import {
  PriorityAlertBannerDeck,
  ProbabilitySurgeSnackbarStack,
  ToastNotificationItem
} from './components/ProbabilityAlertComponents';
import { MatchDetailView } from './pages/MatchDetailView';

const PRIMARY_NAV: Array<{
  route: Exclude<AppRoute, 'match_detail'>;
  label: string;
  icon: React.ReactNode;
}> = [
  { route: 'live', label: 'En Vivo', icon: <Tv size={16} /> },
  { route: 'matches', label: 'Partidos', icon: <Calendar size={16} /> },
  { route: 'picks', label: 'Picks IA', icon: <Radar size={16} /> },
  { route: 'value_radar', label: 'Radar Valor', icon: <TrendingUp size={16} /> },
  { route: 'top10', label: 'Top 10', icon: <BarChart3 size={16} /> }
];

type MatchStatusFilter = 'ALL' | 'SCHEDULED' | 'LIVE' | 'FINISHED';

const MATCH_STATUS_FILTERS: Array<{ id: MatchStatusFilter; label: string }> = [
  { id: 'ALL', label: 'Todos' },
  { id: 'SCHEDULED', label: 'Próximos' },
  { id: 'LIVE', label: 'En Vivo' },
  { id: 'FINISHED', label: 'Finalizados' }
];

const DATE_WINDOW_FILTERS: Array<{ id: DateWindowFilter; label: string }> = [
  { id: 'TODAY', label: 'Hoy' },
  { id: 'TOMORROW', label: 'Mañana' },
  { id: 'WEEK', label: 'Semana' }
];

const VALUE_CATEGORIES: Array<{ id: ValueRadarCategory; label: string }> = [
  { id: 'ALL', label: 'Todos' },
  { id: 'CORNERS', label: 'Córners' },
  { id: 'GOALS', label: 'Goles' },
  { id: 'SHOTS', label: 'Remates' },
  { id: 'CARDS', label: 'Tarjetas' },
  { id: 'DOUBLE_CHANCE', label: 'Doble Oportunidad' }
];

const TREND_CATEGORY_META: Record<TeamTrendCategory, { label: string; color: string }> = {
  CORNERS: { label: 'Córners', color: 'var(--cyan)' },
  FIRST_HALF: { label: '1er Tiempo', color: 'var(--cyan)' },
  GOALS: { label: 'Goles', color: 'var(--neon-green)' },
  RECENT_FORM: { label: 'Forma 5P', color: 'var(--neon-green)' },
  CARDS: { label: 'Tarjetas', color: 'var(--amber)' },
  HOME_AWAY_SPLIT: { label: 'Local vs Visitante', color: 'var(--crisp-white)' }
};

export default function App() {
  const [route, setRoute] = useState<AppRoute>('live');
  const [previousRoute, setPreviousRoute] = useState<Exclude<AppRoute, 'match_detail'>>('live');
  const [selectedMatchId, setSelectedMatchId] = useState<string | null>(null);
  const [showSettingsModal, setShowSettingsModal] = useState(false);

  const [matches, setMatches] = useState<MatchSnapshot[]>([]);
  const [isSyncing, setIsSyncing] = useState(false);
  const [diagnostics, setDiagnostics] = useState<FeedDiagnostics>({
    connectionStatus: 'ACTUALIZANDO',
    primarySource: 'ESPN Live Feed',
    oddsSource: 'Comprobando proveedores...',
    lastUpdatedMs: 0,
    statusDetail: 'Conectando con competiciones en tiempo real...',
    apiFootballConfigured: false,
    sportmonksConfigured: false,
    oddsApiConfigured: false
  });

  const [pollingSec, setPollingSec] = useState<number>(30);
  const [liveQuery, setLiveQuery] = useState('');
  const [showLiveSearch, setShowLiveSearch] = useState(false);
  const [dateWindow, setDateWindow] = useState<DateWindowFilter>('TODAY');
  const [matchStatusFilter, setMatchStatusFilter] = useState<MatchStatusFilter>('ALL');
  const [selectedCountry, setSelectedCountry] = useState<string>('Todos');
  const [matchesQuery, setMatchesQuery] = useState('');
  const [valueCategory, setValueCategory] = useState<ValueRadarCategory>('ALL');

  const [logs, setLogs] = useState<PredictionLog[]>(() => loadPredictionLogs());
  const [pinnedIds, setPinnedIds] = useState<string[]>(() => loadPinnedMatchIds());
  const [toasts, setToasts] = useState<ToastNotificationItem[]>([]);

  const baselineProbsRef = useRef<Record<string, number>>({});
  const notifiedSurgeIdsRef = useRef<Set<string>>(new Set());
  const [dismissedSurgeIds, setDismissedSurgeIds] = useState<Set<string>>(new Set());
  const [probabilitySurges, setProbabilitySurges] = useState<ProbabilitySurgeEvent[]>([]);

  const [historiesByMatchId, setHistoriesByMatchId] = useState<
    Record<string, { home: TeamHistoricalProfile | null; away: TeamHistoricalProfile | null }>
  >({});

  const pushToast = useCallback((item: ToastNotificationItem) => {
    setToasts((prev) => [item, ...prev].slice(0, 3));
    window.setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== item.id));
    }, 6500);
  }, []);

  const refreshFeed = useCallback(async () => {
    setIsSyncing(true);
    const result = await fetchLiveCompetitions(ALL_COMPETITIONS, dateWindow);
    setMatches(result.matches);
    setDiagnostics(result.diagnostics);
    setIsSyncing(false);

    if (result.matches.length > 0) {
      fetchTeamHistoriesForMatches(result.matches, 40).then((loaded) => {
        setHistoriesByMatchId((prev) => ({ ...prev, ...loaded }));
      });
    }
  }, [dateWindow]);

  useEffect(() => {
    refreshFeed();
  }, [refreshFeed]);

  useEffect(() => {
    const timer = window.setInterval(() => {
      refreshFeed();
    }, pollingSec * 1000);
    return () => window.clearInterval(timer);
  }, [pollingSec, refreshFeed]);

  // 1. Partidos en vivo exclusivamente
  const liveMatches = useMemo(
    () =>
      matches
        .filter((m) => m.status === 'LIVE' || m.status === 'HALFTIME')
        .sort(
          (a, b) =>
            Number(b.status === 'LIVE') - Number(a.status === 'LIVE') || b.minute - a.minute
        ),
    [matches]
  );

  const visibleLiveMatches = useMemo(() => {
    const q = liveQuery.trim().toLowerCase();
    if (!q) return liveMatches;
    return liveMatches.filter(
      (m) =>
        m.homeTeamName.toLowerCase().includes(q) ||
        m.awayTeamName.toLowerCase().includes(q) ||
        m.competition.name.toLowerCase().includes(q)
    );
  }, [liveMatches, liveQuery]);

  // Todos los partidos y próximos (analizados con historial y forma previa/actual)
  const upcomingMatches = useMemo(
    () =>
      matches
        .filter((m) => m.status === 'SCHEDULED')
        .sort((a, b) => a.startTimeEpochMs - b.startTimeEpochMs),
    [matches]
  );

  const availableCountries = useMemo(() => {
    const set = new Set(matches.map((m) => m.competition.country));
    return ['Todos', ...Array.from(set).sort((a, b) => a.localeCompare(b, 'es'))];
  }, [matches]);

  const filteredAllMatches = useMemo(() => {
    const q = matchesQuery.trim().toLowerCase();
    const statusPriority = (s: MatchStatus): number =>
      s === 'LIVE' ? 0 : s === 'HALFTIME' ? 1 : s === 'SCHEDULED' ? 2 : s === 'FINISHED' ? 3 : 4;

    return matches
      .filter((m) => {
        if (matchStatusFilter === 'LIVE' && m.status !== 'LIVE' && m.status !== 'HALFTIME') {
          return false;
        }
        if (matchStatusFilter === 'SCHEDULED' && m.status !== 'SCHEDULED') {
          return false;
        }
        if (matchStatusFilter === 'FINISHED' && m.status !== 'FINISHED') {
          return false;
        }
        if (selectedCountry !== 'Todos' && m.competition.country !== selectedCountry) {
          return false;
        }
        if (q) {
          const hit =
            m.homeTeamName.toLowerCase().includes(q) ||
            m.awayTeamName.toLowerCase().includes(q) ||
            m.competition.name.toLowerCase().includes(q);
          if (!hit) return false;
        }
        return true;
      })
      .sort((a, b) => {
        const pa = statusPriority(a.status);
        const pb = statusPriority(b.status);
        if (pa !== pb) return pa - pb;
        if (a.status === 'FINISHED') return b.startTimeEpochMs - a.startTimeEpochMs;
        return a.startTimeEpochMs - b.startTimeEpochMs;
      });
  }, [matches, matchStatusFilter, selectedCountry, matchesQuery]);

  // Radar en vivo interno para detección de alertas estadísticas
  const liveCardForecasts = useMemo(
    () => liveMatches.map((m) => analyzeNextCard(m, 5, m.timeline)),
    [liveMatches]
  );

  const liveRadarPredictions = useMemo(
    () =>
      liveMatches
        .flatMap((m) =>
          generateRadarPredictions(m, 5, m.timeline).filter(
            (p) => p.eventType !== 'NO_RELEVANT_EVENT'
          )
        )
        .sort((a, b) => b.probability - a.probability),
    [liveMatches]
  );

  const momentumAlerts = useMemo(
    () =>
      liveMatches
        .filter((m) => m.status === 'LIVE')
        .flatMap((m) => detectMomentumAlerts(m, m.timeline)),
    [liveMatches]
  );

  // 2. Picks IA
  const picksIa = useMemo(
    () => selectPicksIa(matches, historiesByMatchId, 3),
    [matches, historiesByMatchId]
  );

  // 3. Radar de Valor
  const radarDeValor = useMemo(
    () => buildRadarDeValor(matches, historiesByMatchId),
    [matches, historiesByMatchId]
  );

  const filteredRadarDeValor = useMemo(
    () =>
      valueCategory === 'ALL'
        ? radarDeValor
        : radarDeValor.filter((v) => v.radarCategory === valueCategory),
    [radarDeValor, valueCategory]
  );

  // 4. Top 10 tendencias del día (1 entrada única por equipo)
  const top10Trends = useMemo(
    () => computeTop10TeamTrends(matches, historiesByMatchId),
    [matches, historiesByMatchId]
  );

  // Alertas de incremento de probabilidad en vivo
  useEffect(() => {
    const out = evaluateProbabilitySurges({
      previousBaseline: baselineProbsRef.current,
      livePredictions: liveRadarPredictions,
      cardForecasts: liveCardForecasts,
      momentumAlerts,
      alreadyNotifiedIds: notifiedSurgeIdsRef.current,
      dismissedIds: dismissedSurgeIds
    });
    baselineProbsRef.current = out.updatedBaseline;
    setProbabilitySurges(out.priorityAlerts);

    if (out.snackbarCandidate && !notifiedSurgeIdsRef.current.has(out.snackbarCandidate.id)) {
      notifiedSurgeIdsRef.current.add(out.snackbarCandidate.id);
      pushToast({
        id: `toast_${out.snackbarCandidate.id}_${Date.now()}`,
        surge: out.snackbarCandidate
      });
    }
  }, [liveRadarPredictions, liveCardForecasts, momentumAlerts, dismissedSurgeIds, pushToast]);

  // Verificación automática en segundo plano
  useEffect(() => {
    if (matches.length === 0 || logs.length === 0) return;
    const byId = new Map(matches.map((m) => [m.id, m]));
    const pending = logs.filter((l) => l.status === 'PENDING');
    if (pending.length === 0) return;
    const decisions = evaluatePendingRadarOutcomes(pending, byId);
    if (decisions.length > 0) {
      let updated = logs;
      for (const d of decisions) {
        updated = updatePredictionStatus(d.log.id, d.status);
      }
      setLogs(updated);
    }
  }, [matches, logs]);

  const openMatchDetail = useCallback(
    async (matchId: string) => {
      if (route !== 'match_detail') {
        setPreviousRoute(route);
      }
      setSelectedMatchId(matchId);
      setRoute('match_detail');
      const found = matches.find((m) => m.id === matchId);
      if (found) {
        const [updated, homeH, awayH] = await Promise.all([
          enrichEspnMatchSummary(found),
          fetchTeamHistory(found.competition, found.homeTeamId, found.homeTeamName, 10, true),
          fetchTeamHistory(found.competition, found.awayTeamId, found.awayTeamName, 10, true)
        ]);
        setMatches((prev) => prev.map((m) => (m.id === matchId ? updated : m)));
        setHistoriesByMatchId((prev) => ({
          ...prev,
          [matchId]: { home: homeH, away: awayH }
        }));
      }
    },
    [matches, route]
  );

  const handleLogCardForecast = (f: NextCardForecast) => {
    if (!f.hasSufficientData || f.anyCardProbability == null) {
      pushToast({ id: `t_${Date.now()}`, message: 'Datos insuficientes para auditar.' });
      return;
    }
    setLogs(
      appendPredictionLog({
        matchId: f.matchId,
        matchTitle: f.matchTitle,
        competitionName: f.competitionName,
        minute: f.minute,
        market: 'NEXT_CARD',
        selection: `Próxima tarjeta (${f.window} min) • ${f.highestRiskSide}`,
        modelProbability: f.anyCardProbability,
        methodology: f.methodology,
        status: 'PENDING'
      })
    );
    pushToast({ id: `t_${Date.now()}`, message: `Auditada Próxima Tarjeta (${f.matchTitle}).` });
  };

  const handleLogRadarPrediction = (p: RadarPrediction) => {
    setLogs(
      appendPredictionLog({
        matchId: p.matchId,
        matchTitle: p.matchTitle,
        competitionName: p.competitionName,
        minute: p.minute,
        market: p.eventType,
        selection: `${p.favoredSide} (${p.window} min)`,
        modelProbability: p.probability,
        methodology: p.methodology,
        status: 'PENDING'
      })
    );
    pushToast({ id: `t_${Date.now()}`, message: `Predicción auditada (${p.matchTitle}).` });
  };

  const handleLogMarket = (m: MarketAnalysis, odds?: number, ev?: number) => {
    const min = matches.find((x) => x.id === m.matchId)?.minute ?? 0;
    setLogs(
      appendPredictionLog({
        matchId: m.matchId,
        matchTitle: m.matchTitle,
        competitionName: m.competitionName,
        minute: min,
        market: m.marketName,
        selection: m.selection,
        modelProbability: m.modelProbability,
        decimalOdds: odds ?? m.realDecimalOdds ?? null,
        expectedValue: ev ?? m.expectedValue ?? null,
        methodology: m.methodology,
        status: 'PENDING'
      })
    );
    pushToast({ id: `t_${Date.now()}`, message: `Pick auditado (${m.selection}).` });
  };

  const handleLogValueBet = (vb: ValueBetOpportunity) => {
    const min = matches.find((x) => x.id === vb.matchId)?.minute ?? 0;
    setLogs(
      appendPredictionLog({
        matchId: vb.matchId,
        matchTitle: vb.matchTitle,
        competitionName: vb.competitionName,
        minute: min,
        market: vb.marketName,
        selection: vb.selection,
        modelProbability: vb.modelProbability,
        decimalOdds: vb.realDecimalOdds,
        expectedValue: vb.expectedValue,
        methodology: vb.methodology,
        status: 'PENDING'
      })
    );
    pushToast({ id: `t_${Date.now()}`, message: `Valor auditado (${vb.selection}).` });
  };

  const selectedMatch = matches.find((m) => m.id === selectedMatchId) ?? null;

  return (
    <div className="app-shell">
      {/* Topbar Minimalista */}
      <header className="topbar">
        <div className="topbar-inner">
          <div className="topbar-left">
            <h1 className="topbar-brand">FOOTBALL RADAR AI</h1>
            <span
              className="pill"
              style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}
            >
              {liveMatches.length} EN VIVO
            </span>
          </div>

          <nav className="top-nav" aria-label="Secciones principales">
            {PRIMARY_NAV.map((item) => (
              <button
                key={item.route}
                type="button"
                className={`top-nav-btn ${route === item.route ? 'active' : ''}`}
                onClick={() => setRoute(item.route)}
              >
                {item.icon}
                <span>{item.label}</span>
              </button>
            ))}
          </nav>

          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            <button
              type="button"
              className="btn-icon"
              aria-label="Sincronizar"
              onClick={refreshFeed}
              title="Sincronizar ahora"
            >
              <RefreshCw size={16} color="var(--neon-green)" />
            </button>
            <button
              type="button"
              className="btn-icon"
              aria-label="Ajustes y claves API"
              onClick={() => setShowSettingsModal(true)}
              title="Ajustes"
            >
              <KeyRound size={16} color="var(--slate)" />
            </button>
          </div>
        </div>
      </header>

      <main className="content-wrap">
        {/* A. EN VIVO */}
        {route === 'live' && (
          <>
            <ConnectionTelemetryBanner
              diagnostics={diagnostics}
              isSyncing={isSyncing}
              onRefresh={refreshFeed}
            />

            {/* Acceso rápido a las secciones principales */}
            <div className="chip-row">
              <button type="button" className="chip selected" onClick={() => setRoute('live')}>
                En Vivo ({liveMatches.length})
              </button>
              <button type="button" className="chip" onClick={() => setRoute('matches')}>
                Partidos ({matches.length})
              </button>
              <button type="button" className="chip" onClick={() => setRoute('picks')}>
                Picks IA ({picksIa.length})
              </button>
              <button type="button" className="chip" onClick={() => setRoute('value_radar')}>
                Radar Valor ({radarDeValor.length})
              </button>
              <button type="button" className="chip" onClick={() => setRoute('top10')}>
                Top 10 ({top10Trends.length})
              </button>
            </div>

            {probabilitySurges.length > 0 && (
              <PriorityAlertBannerDeck
                alerts={probabilitySurges.slice(0, 2)}
                onOpenMatch={openMatchDetail}
                onDismissAlert={(id) =>
                  setDismissedSurgeIds((prev) => new Set([...prev, id]))
                }
              />
            )}

            {/* Resumen de las mejores oportunidades del momento */}
            <OpportunitiesSummaryCard
              picksIa={picksIa}
              radarDeValor={radarDeValor}
              onOpenMatch={openMatchDetail}
              onNavigate={setRoute}
            />

            {/* Cabecera Partidos en Vivo + buscador opcional */}
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <div className="display" style={{ fontSize: 17, fontWeight: 700 }}>
                Partidos en Vivo ({visibleLiveMatches.length})
              </div>
              <button
                type="button"
                className="btn-icon"
                aria-label="Buscar partido en vivo"
                onClick={() => {
                  setShowLiveSearch((v) => !v);
                  if (showLiveSearch) setLiveQuery('');
                }}
              >
                <Search size={16} color="var(--slate)" />
              </button>
            </div>

            {showLiveSearch && (
              <input
                type="text"
                className="input"
                placeholder="Filtrar por equipo o competición..."
                value={liveQuery}
                onChange={(e) => setLiveQuery(e.target.value)}
                style={{ width: '100%' }}
              />
            )}

            {visibleLiveMatches.length === 0 ? (
              <>
                <EmptyDataNotice
                  title="Sin partidos en vivo en este momento"
                  subtitle={
                    upcomingMatches.length > 0
                      ? 'No hay encuentros en juego ahora mismo. Abajo tienes próximos partidos analizados con historial, forma 5P/10P y contexto situacional.'
                      : 'No hay encuentros disputándose ahora mismo en las competiciones conectadas.'
                  }
                />

                {upcomingMatches.length > 0 && (
                  <>
                    <div
                      style={{
                        display: 'flex',
                        justifyContent: 'space-between',
                        alignItems: 'center',
                        gap: 8,
                        flexWrap: 'wrap'
                      }}
                    >
                      <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
                        Próximos partidos analizados con historial y forma ({upcomingMatches.length})
                      </div>
                      <button
                        type="button"
                        className="btn"
                        style={{ borderColor: 'var(--cyan)', color: 'var(--cyan)' }}
                        onClick={() => setRoute('matches')}
                      >
                        Ver todos los partidos ({matches.length})
                      </button>
                    </div>
                    <div className="cards-grid-2">
                      {upcomingMatches.slice(0, 6).map((m) => (
                        <MatchSummaryCard
                          key={m.id}
                          match={m}
                          homeHistory={historiesByMatchId[m.id]?.home ?? null}
                          awayHistory={historiesByMatchId[m.id]?.away ?? null}
                          isPinned={pinnedIds.includes(m.id)}
                          onTogglePin={() => setPinnedIds(togglePinnedMatchId(m.id))}
                          onOpen={() => openMatchDetail(m.id)}
                        />
                      ))}
                    </div>
                  </>
                )}
              </>
            ) : (
              <div className="cards-grid-2">
                {visibleLiveMatches.map((m) => (
                  <MatchSummaryCard
                    key={m.id}
                    match={m}
                    homeHistory={historiesByMatchId[m.id]?.home ?? null}
                    awayHistory={historiesByMatchId[m.id]?.away ?? null}
                    isPinned={pinnedIds.includes(m.id)}
                    onTogglePin={() => setPinnedIds(togglePinnedMatchId(m.id))}
                    onOpen={() => openMatchDetail(m.id)}
                  />
                ))}
              </div>
            )}
          </>
        )}

        {/* A2. TODOS LOS PARTIDOS Y PRÓXIMOS */}
        {route === 'matches' && (
          <>
            <ConnectionTelemetryBanner
              diagnostics={diagnostics}
              isSyncing={isSyncing}
              onRefresh={() => refreshFeed()}
            />

            <div>
              <div className="display" style={{ fontSize: 19, fontWeight: 700 }}>
                Todos los Partidos y Próximos ({filteredAllMatches.length})
              </div>
              <div style={{ fontSize: 12, color: 'var(--slate)', marginTop: 2 }}>
                Cartelera completa con análisis previo basado en historial 5P/10P, localía y contexto situacional.
              </div>
            </div>

            <div className="chip-row">
              {DATE_WINDOW_FILTERS.map((dw) => (
                <button
                  key={dw.id}
                  type="button"
                  className={`chip ${dateWindow === dw.id ? 'selected' : ''}`}
                  onClick={() => setDateWindow(dw.id)}
                >
                  {dw.label}
                </button>
              ))}
              {MATCH_STATUS_FILTERS.map((sf) => (
                <button
                  key={sf.id}
                  type="button"
                  className={`chip ${matchStatusFilter === sf.id ? 'selected' : ''}`}
                  onClick={() => setMatchStatusFilter(sf.id)}
                >
                  {sf.label}
                </button>
              ))}
            </div>

            {availableCountries.length > 1 && (
              <div className="chip-row">
                {availableCountries.map((country) => (
                  <button
                    key={country}
                    type="button"
                    className={`chip ${selectedCountry === country ? 'selected' : ''}`}
                    onClick={() => setSelectedCountry(country)}
                  >
                    {country}
                  </button>
                ))}
              </div>
            )}

            <input
              type="text"
              className="input"
              placeholder="Buscar equipo o competición..."
              value={matchesQuery}
              onChange={(e) => setMatchesQuery(e.target.value)}
              style={{ width: '100%' }}
            />

            {filteredAllMatches.length === 0 ? (
              <EmptyDataNotice
                title="Sin partidos en este filtro"
                subtitle="Prueba cambiar el rango de fechas (Hoy / Mañana / Semana), el estado o la competición seleccionada."
              />
            ) : (
              <div className="cards-grid-2">
                {filteredAllMatches.map((m) => (
                  <MatchSummaryCard
                    key={m.id}
                    match={m}
                    homeHistory={historiesByMatchId[m.id]?.home ?? null}
                    awayHistory={historiesByMatchId[m.id]?.away ?? null}
                    isPinned={pinnedIds.includes(m.id)}
                    onTogglePin={() => setPinnedIds(togglePinnedMatchId(m.id))}
                    onOpen={() => openMatchDetail(m.id)}
                  />
                ))}
              </div>
            )}
          </>
        )}

        {/* B. PICKS IA */}
        {route === 'picks' && (
          <>
            <ConnectionTelemetryBanner
              diagnostics={diagnostics}
              isSyncing={isSyncing}
              onRefresh={refreshFeed}
            />

            <div>
              <div className="display" style={{ fontSize: 19, fontWeight: 700 }}>
                Picks IA ({picksIa.length})
              </div>
              <div style={{ fontSize: 12, color: 'var(--slate)', marginTop: 2 }}>
                Selecciones individuales con respaldo estadístico verificado. Sin líneas repetitivas ni picks forzados.
              </div>
            </div>

            {picksIa.length === 0 ? (
              <EmptyDataNotice
                title="NO SE DETECTARON PICKS CON VALOR"
                subtitle="El modelo no obliga recomendaciones. Solo aparecen picks individuales (> 65%) sin valor esperado negativo."
              />
            ) : (
              <div className="cards-grid-2">
                {picksIa.map((pick) => (
                  <PickIaRowCard
                    key={`pick_${pick.matchId}_${pick.marketName}_${pick.selection}`}
                    pick={pick}
                    onOpenMatch={() => openMatchDetail(pick.matchId)}
                    onLog={() =>
                      handleLogMarket(
                        pick,
                        pick.realDecimalOdds ?? undefined,
                        pick.expectedValue ?? undefined
                      )
                    }
                  />
                ))}
              </div>
            )}
          </>
        )}

        {/* C. RADAR DE VALOR */}
        {route === 'value_radar' && (
          <>
            <ConnectionTelemetryBanner
              diagnostics={diagnostics}
              isSyncing={isSyncing}
              onRefresh={refreshFeed}
            />

            <div>
              <div className="display" style={{ fontSize: 19, fontWeight: 700 }}>
                Radar de Valor ({filteredRadarDeValor.length})
              </div>
              <div style={{ fontSize: 12, color: 'var(--slate)', marginTop: 2 }}>
                Oportunidades respaldadas por datos y cuotas reales, ordenadas de mayor a menor ventaja matemática (edge).
              </div>
            </div>

            <div className="chip-row">
              {VALUE_CATEGORIES.map((cat) => (
                <button
                  key={cat.id}
                  type="button"
                  className={`chip ${valueCategory === cat.id ? 'selected' : ''}`}
                  onClick={() => setValueCategory(cat.id)}
                >
                  {cat.label}
                </button>
              ))}
            </div>

            {filteredRadarDeValor.length === 0 ? (
              <EmptyDataNotice
                title={
                  valueCategory === 'ALL'
                    ? 'NO SE DETECTARON PICKS CON VALOR'
                    : 'DATOS INSUFICIENTES'
                }
                subtitle={
                  !diagnostics.oddsApiConfigured
                    ? 'No hay cuotas reales disponibles de casas para comparar contra el modelo.'
                    : valueCategory === 'SHOTS' || valueCategory === 'CARDS'
                      ? 'El proveedor actual no entrega cuotas decimales de casas para esta categoría.'
                      : 'No existen oportunidades con ventaja matemática positiva y respaldo real en este filtro.'
                }
              />
            ) : (
              <div className="cards-grid-2">
                {filteredRadarDeValor.map((opp) => (
                  <RadarValorRowCard
                    key={`rv_${opp.matchId}_${opp.marketName}_${opp.selection}`}
                    opportunity={opp}
                    onOpenMatch={() => openMatchDetail(opp.matchId)}
                    onLog={() => handleLogValueBet(opp)}
                  />
                ))}
              </div>
            )}
          </>
        )}

        {/* D. TOP 10 */}
        {route === 'top10' && (
          <>
            <ConnectionTelemetryBanner
              diagnostics={diagnostics}
              isSyncing={isSyncing}
              onRefresh={refreshFeed}
            />

            <div>
              <div className="display" style={{ fontSize: 19, fontWeight: 700 }}>
                Top 10 Tendencias del Día
              </div>
              <div style={{ fontSize: 12, color: 'var(--slate)', marginTop: 2 }}>
                Ranking diario de las mejores tendencias estadísticas. Cada equipo aparece una sola vez con su tendencia más sólida.
              </div>
            </div>

            {top10Trends.length === 0 ? (
              <EmptyDataNotice
                title="DATOS INSUFICIENTES"
                subtitle="No hay equipos activos con muestra mínima verificada (≥ 3 partidos) para generar el Top 10 en este corte."
              />
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                {top10Trends.map((trend, idx) => (
                  <Top10TrendRowCard
                    key={trend.teamId}
                    rank={idx + 1}
                    trend={trend}
                    onOpenMatch={() => openMatchDetail(trend.matchId)}
                  />
                ))}
              </div>
            )}
          </>
        )}

        {/* DETALLE DEL PARTIDO */}
        {route === 'match_detail' && selectedMatch && (
          <MatchDetailView
            match={selectedMatch}
            homeHistory={historiesByMatchId[selectedMatch.id]?.home ?? null}
            awayHistory={historiesByMatchId[selectedMatch.id]?.away ?? null}
            onBack={() => setRoute(previousRoute)}
            onRefreshMatch={() => openMatchDetail(selectedMatch.id)}
            onLogCardForecast={handleLogCardForecast}
            onLogRadarPrediction={handleLogRadarPrediction}
            onLogMarket={handleLogMarket}
            onLogValueBet={handleLogValueBet}
          />
        )}
      </main>

      {/* Bottom Navigation (Móvil / 4 secciones) */}
      {route !== 'match_detail' && (
        <nav className="bottom-nav" aria-label="Navegación móvil">
          {PRIMARY_NAV.map((item) => (
            <button
              key={item.route}
              type="button"
              className={`bottom-nav-btn ${route === item.route ? 'active' : ''}`}
              onClick={() => setRoute(item.route)}
            >
              {item.icon}
              <span>{item.label}</span>
            </button>
          ))}
        </nav>
      )}

      {/* Snackbars de alertas en tiempo real */}
      <ProbabilitySurgeSnackbarStack
        items={toasts}
        onOpenMatch={openMatchDetail}
        onDismiss={(id) => setToasts((prev) => prev.filter((t) => t.id !== id))}
      />

      {showSettingsModal && (
        <SettingsAndKeysModal
          pollingSec={pollingSec}
          onChangePolling={setPollingSec}
          onClose={() => setShowSettingsModal(false)}
          onSaved={() => {
            setShowSettingsModal(false);
            refreshFeed();
          }}
        />
      )}
    </div>
  );
}

const OpportunitiesSummaryCard: React.FC<{
  picksIa: MarketAnalysis[];
  radarDeValor: ValueBetOpportunity[];
  onOpenMatch: (matchId: string) => void;
  onNavigate: (r: AppRoute) => void;
}> = ({ picksIa, radarDeValor, onOpenMatch, onNavigate }) => {
  const bestValue = radarDeValor[0] ?? null;
  const bestPick = picksIa[0] ?? null;

  return (
    <div className="card">
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 8 }}>
        <span className="display" style={{ fontSize: 15, fontWeight: 700 }}>
          Mejores Oportunidades
        </span>
        <button
          type="button"
          className="btn btn-ghost"
          style={{ color: 'var(--neon-green)', minHeight: 28, padding: '2px 8px' }}
          onClick={() => onNavigate(bestValue ? 'value_radar' : 'picks')}
        >
          Ver todo
        </button>
      </div>

      {!bestValue && !bestPick ? (
        <div style={{ fontSize: 12, color: 'var(--slate)' }}>
          NO SE DETECTARON PICKS CON VALOR en este corte. Se requiere respaldo estadístico individual.
        </div>
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
          {bestValue && (
            <button
              type="button"
              onClick={() => onOpenMatch(bestValue.matchId)}
              style={{
                width: '100%',
                display: 'flex',
                alignItems: 'center',
                gap: 8,
                padding: '8px 10px',
                borderRadius: 10,
                background: 'var(--pitch)',
                border: '1px solid var(--border)',
                color: 'var(--crisp-white)',
                cursor: 'pointer',
                textAlign: 'left'
              }}
            >
              <span className="pill" style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}>
                VALOR +{(bestValue.probabilityDifference * 100).toFixed(1)} pp
              </span>
              <span style={{ fontSize: 12, flex: 1, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                {bestValue.matchTitle} • {bestValue.marketName}: {bestValue.selection}
              </span>
              <span className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
                Cuota {bestValue.realDecimalOdds.toFixed(2)}
              </span>
            </button>
          )}
          {bestPick && bestPick.matchId !== bestValue?.matchId && (
            <button
              type="button"
              onClick={() => onOpenMatch(bestPick.matchId)}
              style={{
                width: '100%',
                display: 'flex',
                alignItems: 'center',
                gap: 8,
                padding: '8px 10px',
                borderRadius: 10,
                background: 'var(--pitch)',
                border: '1px solid var(--border)',
                color: 'var(--crisp-white)',
                cursor: 'pointer',
                textAlign: 'left'
              }}
            >
              <span className="pill" style={{ background: 'var(--deep-cyan)', color: 'var(--cyan)' }}>
                PICK {Math.round(bestPick.modelProbability * 100)}%
              </span>
              <span style={{ fontSize: 12, flex: 1, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                {bestPick.matchTitle} • {bestPick.marketName}: {bestPick.selection}
              </span>
              <span className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
                {bestPick.realDecimalOdds != null
                  ? `Cuota ${bestPick.realDecimalOdds.toFixed(2)}`
                  : bestPick.confidence}
              </span>
            </button>
          )}
        </div>
      )}
    </div>
  );
};

const PickIaRowCard: React.FC<{
  pick: MarketAnalysis;
  onOpenMatch: () => void;
  onLog: () => void;
}> = ({ pick, onOpenMatch, onLog }) => {
  const modelPct = Math.round(pick.modelProbability * 100);
  const impliedPct = pick.impliedProbability != null ? Math.round(pick.impliedProbability * 100) : null;
  const edgePp = pick.edgePointsPct ?? null;
  const evPct = pick.expectedValue != null ? pick.expectedValue * 100 : null;
  const accent =
    (evPct ?? 0) >= 3
      ? 'var(--neon-green)'
      : modelPct >= 75
        ? 'var(--cyan)'
        : 'var(--crisp-white)';

  return (
    <div
      className="card"
      onClick={onOpenMatch}
      style={{
        cursor: 'pointer',
        borderColor: (evPct ?? 0) >= 3 ? 'rgba(0, 255, 135, 0.45)' : 'var(--border)'
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 10 }}>
        <div>
          <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
            {pick.matchTitle} • {pick.competitionName}
          </div>
          <div className="display" style={{ fontSize: 16, fontWeight: 700, marginTop: 2 }}>
            {pick.marketName} — {pick.selection}
          </div>
        </div>
        <span className="pill" style={{ background: 'rgba(255,255,255,0.06)', color: accent }}>
          Confianza {pick.confidence}
        </span>
      </div>

      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(4, minmax(0, 1fr))',
          gap: 8,
          marginTop: 12
        }}
      >
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>Cuota real</div>
          <div className="display" style={{ fontSize: 15, fontWeight: 700 }}>
            {pick.realDecimalOdds != null ? pick.realDecimalOdds.toFixed(2) : 'N/D'}
          </div>
        </div>
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>Prob. IA</div>
          <div className="display" style={{ fontSize: 15, fontWeight: 700, color: 'var(--cyan)' }}>
            {modelPct}%
          </div>
        </div>
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>Implícita</div>
          <div className="display" style={{ fontSize: 15, fontWeight: 700, color: 'var(--slate)' }}>
            {impliedPct != null ? `${impliedPct}%` : 'N/D'}
          </div>
        </div>
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>Edge / EV</div>
          <div
            className="display"
            style={{
              fontSize: 14,
              fontWeight: 700,
              color: (evPct ?? 0) > 0 ? 'var(--neon-green)' : 'var(--slate)'
            }}
          >
            {edgePp != null && evPct != null
              ? `${edgePp >= 0 ? '+' : ''}${edgePp.toFixed(1)}pp / ${evPct >= 0 ? '+' : ''}${evPct.toFixed(1)}%`
              : 'Sin cuota'}
          </div>
        </div>
      </div>

      {pick.statisticalDrivers[0] && (
        <div style={{ marginTop: 8, fontSize: 12, color: 'var(--slate)' }}>
          {pick.statisticalDrivers[0]}
        </div>
      )}

      <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8, marginTop: 8 }}>
        <button
          type="button"
          className="btn btn-ghost"
          style={{ color: 'var(--cyan)' }}
          onClick={(e) => {
            e.stopPropagation();
            onOpenMatch();
          }}
        >
          Ver partido
        </button>
        <button
          type="button"
          className="btn btn-ghost"
          style={{ color: 'var(--neon-green)' }}
          onClick={(e) => {
            e.stopPropagation();
            onLog();
          }}
        >
          Auditar
        </button>
      </div>
    </div>
  );
};

const RadarValorRowCard: React.FC<{
  opportunity: ValueBetOpportunity;
  onOpenMatch: () => void;
  onLog: () => void;
}> = ({ opportunity, onOpenMatch, onLog }) => {
  const edgePp = opportunity.probabilityDifference * 100;
  const evPct = opportunity.expectedValue * 100;

  return (
    <div
      className="card"
      onClick={onOpenMatch}
      style={{ cursor: 'pointer', borderColor: 'rgba(0, 255, 135, 0.4)' }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 10 }}>
        <div>
          <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
            {opportunity.matchTitle} • {opportunity.competitionName}
          </div>
          <div className="display" style={{ fontSize: 16, fontWeight: 700, marginTop: 2 }}>
            {opportunity.marketName}: {opportunity.selection}
          </div>
        </div>
        <span className="pill" style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}>
          Edge +{edgePp.toFixed(1)} pp
        </span>
      </div>

      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(4, minmax(0, 1fr))',
          gap: 8,
          marginTop: 12
        }}
      >
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>Cuota</div>
          <div className="display" style={{ fontSize: 15, fontWeight: 700 }}>
            {opportunity.realDecimalOdds.toFixed(2)}
          </div>
        </div>
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>Prob. IA</div>
          <div className="display" style={{ fontSize: 15, fontWeight: 700, color: 'var(--cyan)' }}>
            {Math.round(opportunity.modelProbability * 100)}%
          </div>
        </div>
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>Implícita</div>
          <div className="display" style={{ fontSize: 15, fontWeight: 700, color: 'var(--slate)' }}>
            {Math.round(opportunity.impliedProbability * 100)}%
          </div>
        </div>
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>EV</div>
          <div className="display" style={{ fontSize: 15, fontWeight: 700, color: 'var(--neon-green)' }}>
            +{evPct.toFixed(1)}%
          </div>
        </div>
      </div>

      <div className="mono" style={{ fontSize: 11, color: 'var(--muted)', marginTop: 8 }}>
        Casa: {opportunity.bookmaker} • Confianza {opportunity.confidence}
      </div>

      {opportunity.supportingStats?.[0] && (
        <div style={{ marginTop: 4, fontSize: 12, color: 'var(--slate)' }}>
          {opportunity.supportingStats[0]}
        </div>
      )}

      <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8, marginTop: 6 }}>
        <button
          type="button"
          className="btn btn-ghost"
          style={{ color: 'var(--cyan)' }}
          onClick={(e) => {
            e.stopPropagation();
            onOpenMatch();
          }}
        >
          Ver partido
        </button>
        <button
          type="button"
          className="btn btn-ghost"
          style={{ color: 'var(--neon-green)' }}
          onClick={(e) => {
            e.stopPropagation();
            onLog();
          }}
        >
          Auditar
        </button>
      </div>
    </div>
  );
};

const Top10TrendRowCard: React.FC<{
  rank: number;
  trend: DailyTeamTrend;
  onOpenMatch: () => void;
}> = ({ rank, trend, onOpenMatch }) => {
  const meta = TREND_CATEGORY_META[trend.category];

  return (
    <div
      className="card"
      onClick={onOpenMatch}
      style={{
        cursor: 'pointer',
        display: 'flex',
        alignItems: 'center',
        gap: 12,
        borderColor: rank <= 3 ? 'rgba(0, 255, 135, 0.35)' : 'var(--border)'
      }}
    >
      <div
        className="display"
        style={{
          width: 38,
          height: 38,
          borderRadius: 10,
          background: 'rgba(255,255,255,0.06)',
          color: meta.color,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          fontWeight: 700,
          flexShrink: 0
        }}
      >
        #{rank}
      </div>

      <div style={{ flex: 1, minWidth: 0 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
          <span className="display" style={{ fontSize: 15, fontWeight: 700 }}>
            {trend.teamName}
          </span>
          <span className="pill" style={{ background: 'rgba(255,255,255,0.06)', color: meta.color }}>
            {meta.label}
          </span>
        </div>
        <div style={{ fontSize: 13, marginTop: 2 }}>{trend.headline}</div>
        <div style={{ fontSize: 11, color: 'var(--slate)', marginTop: 2 }}>
          {trend.contextDetail} • {trend.matchTitle} ({trend.competitionName})
        </div>
      </div>

      <div style={{ textAlign: 'right', flexShrink: 0 }}>
        <div className="display" style={{ fontSize: 16, fontWeight: 700, color: meta.color }}>
          {trend.metricValue}
        </div>
        <div className="mono" style={{ fontSize: 11, color: 'var(--muted)' }}>
          {trend.sampleSize} PJ
        </div>
      </div>
    </div>
  );
};

const SettingsAndKeysModal: React.FC<{
  pollingSec: number;
  onChangePolling: (sec: number) => void;
  onClose: () => void;
  onSaved: () => void;
}> = ({ pollingSec, onChangePolling, onClose, onSaved }) => {
  const initial = loadProviderKeys();
  const serverStatus = getServerProvidersStatus();
  const [oddsKey, setOddsKey] = useState(initial.oddsApiKey);
  const [afKey, setAfKey] = useState(initial.apiFootballKey);

  return (
    <div
      className="drawer-backdrop"
      style={{ display: 'flex', alignItems: 'center', justifyContent: 'center', padding: 16 }}
      onClick={onClose}
    >
      <div
        className="card"
        style={{ width: 'min(480px, 100%)', background: 'var(--elevated)' }}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="display" style={{ fontSize: 17, fontWeight: 700 }}>
          Ajustes y Proveedores API
        </div>

        <div
          style={{
            marginTop: 10,
            padding: '10px 12px',
            borderRadius: 10,
            background: 'var(--pitch)',
            border: '1px solid var(--border)',
            display: 'flex',
            flexDirection: 'column',
            gap: 6
          }}
        >
          <div className="mono" style={{ fontSize: 11, color: 'var(--cyan)', fontWeight: 600 }}>
            CONEXIÓN AUTOMÁTICA AL ABRIR LA WEB ({serverStatus.serverProxy ? 'PROXY VERCEL ACTIVO' : 'MODO DIRECTO'})
          </div>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
            <span className="pill" style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}>
              ESPN Live: Activa
            </span>
            <span
              className="pill"
              style={{
                background: serverStatus.oddsApi || oddsKey ? 'var(--deep-emerald)' : 'rgba(255,255,255,0.06)',
                color: serverStatus.oddsApi || oddsKey ? 'var(--neon-green)' : 'var(--slate)'
              }}
            >
              Odds API: {serverStatus.oddsApi ? 'Vercel Env' : oddsKey ? 'Local' : 'Sin clave'}
            </span>
            <span
              className="pill"
              style={{
                background: serverStatus.apiFootball || afKey ? 'var(--deep-emerald)' : 'rgba(255,255,255,0.06)',
                color: serverStatus.apiFootball || afKey ? 'var(--neon-green)' : 'var(--slate)'
              }}
            >
              API-Football: {serverStatus.apiFootball ? 'Vercel Env' : afKey ? 'Local' : 'Sin clave'}
            </span>
            {serverStatus.sportmonks && (
              <span className="pill" style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}>
                Sportmonks: Vercel Env
              </span>
            )}
            {serverStatus.sportradar && (
              <span className="pill" style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}>
                Sportradar: Vercel Env
              </span>
            )}
          </div>
        </div>

        <div style={{ marginTop: 12, marginBottom: 14 }}>
          <div className="mono" style={{ fontSize: 11, color: 'var(--slate)', marginBottom: 6 }}>
            FRECUENCIA DE ACTUALIZACIÓN EN VIVO
          </div>
          <div className="chip-row">
            {[15, 30, 60].map((sec) => (
              <button
                key={sec}
                type="button"
                className={`chip ${pollingSec === sec ? 'selected' : ''}`}
                onClick={() => onChangePolling(sec)}
              >
                {sec}s
              </button>
            ))}
          </div>
        </div>

        <label className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
          THE ODDS API v4 KEY (ODDS_API_KEY / VITE_ODDS_API_KEY)
        </label>
        <input
          type="password"
          className="input"
          value={oddsKey}
          onChange={(e) => setOddsKey(e.target.value)}
          placeholder={
            serverStatus.oddsApi
              ? 'Conectada automáticamente desde Vercel (opcional sobrescribir)'
              : 'Opcional: clave para cuotas reales de casas'
          }
          style={{ width: '100%', marginTop: 4, marginBottom: 12 }}
        />

        <label className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
          API-FOOTBALL v3 KEY (API_FOOTBALL_KEY / VITE_API_FOOTBALL_KEY)
        </label>
        <input
          type="password"
          className="input"
          value={afKey}
          onChange={(e) => setAfKey(e.target.value)}
          placeholder={
            serverStatus.apiFootball
              ? 'Conectada automáticamente desde Vercel (opcional sobrescribir)'
              : 'Opcional: clave API-Football'
          }
          style={{ width: '100%', marginTop: 4, marginBottom: 16 }}
        />

        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8 }}>
          <button type="button" className="btn" onClick={onClose}>
            Cancelar
          </button>
          <button
            type="button"
            className="btn btn-primary"
            onClick={async () => {
              saveProviderKeys({ oddsApiKey: oddsKey.trim(), apiFootballKey: afKey.trim() });
              await probeServerProviders(true);
              onSaved();
            }}
          >
            Guardar y sincronizar
          </button>
        </div>
      </div>
    </div>
  );
};
