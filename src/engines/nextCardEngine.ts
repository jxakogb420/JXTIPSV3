import {
  CardIndicatorItem,
  CardWindowProbabilities,
  ConfidenceLevel,
  MatchContextReport,
  MatchEvent,
  MatchSnapshot,
  MatchTimePoint,
  MomentumAlert,
  NextCardForecast,
  PlayerDisciplineStat,
  PredictionLog,
  PredictionStatus,
  PredictionWindow,
  TeamHistoricalProfile,
  TeamSide
} from '../types/radar';
import { evaluateMatchContext } from './situationalContextEngine';

const BASE_TEAM_CARD_RATE_PER_MIN = 0.022;
const WINDOWS: PredictionWindow[] = [3, 5, 10, 15];

interface FoulDelta {
  homeFouls: number;
  awayFouls: number;
  spanMinutes: number;
  totalFouls: number;
}

interface AccelerationResult {
  ratio: number;
  logBoost: number;
}

export function deduplicateMatchEvents(events: MatchEvent[]): MatchEvent[] {
  const seen = new Set<string>();
  const out: MatchEvent[] = [];
  for (const ev of events) {
    const key = `${ev.minute}|${ev.type}|${ev.side}|${(ev.playerName ?? '').trim().toLowerCase()}`;
    if (!seen.has(key)) {
      seen.add(key);
      out.push(ev);
    }
  }
  return out.sort((a, b) => b.minute - a.minute);
}

export function extractBookedPlayersFromEvents(
  match: MatchSnapshot,
  dedupEvents: MatchEvent[]
): PlayerDisciplineStat[] {
  if (match.playerDiscipline.length > 0) {
    return match.playerDiscipline.filter((p) => p.yellowCards > 0 || p.redCards > 0);
  }
  const grouped = new Map<string, PlayerDisciplineStat>();
  for (const ev of dedupEvents) {
    if (ev.type !== 'YELLOW_CARD' && ev.type !== 'RED_CARD') continue;
    const pName = (ev.playerName ?? '').trim();
    if (!pName) continue;
    const key = `${pName}::${ev.side}`;
    const prev = grouped.get(key) ?? {
      playerName: pName,
      teamSide: ev.side,
      yellowCards: 0,
      redCards: 0
    };
    grouped.set(key, {
      ...prev,
      yellowCards: ev.type === 'YELLOW_CARD' ? prev.yellowCards + 1 : prev.yellowCards,
      redCards: ev.type === 'RED_CARD' ? prev.redCards + 1 : prev.redCards
    });
  }
  return Array.from(grouped.values()).sort(
    (a, b) => b.redCards - a.redCards || b.yellowCards - a.yellowCards
  );
}

function computeFoulDelta(snapshots: MatchTimePoint[], windowMinutes: number): FoulDelta | null {
  const byMin = new Map<number, MatchTimePoint>();
  for (const s of snapshots) {
    if (s.homeFouls != null && s.awayFouls != null) {
      byMin.set(s.minute, s);
    }
  }
  const foulSnaps = Array.from(byMin.values()).sort((a, b) => a.minute - b.minute);
  if (foulSnaps.length < 2) return null;
  const latest = foulSnaps[foulSnaps.length - 1];
  const targetMin = Math.max(0, latest.minute - windowMinutes);
  let baseline = foulSnaps[0];
  for (const s of foulSnaps) {
    if (s.minute <= targetMin) baseline = s;
  }
  const span = latest.minute - baseline.minute;
  if (span < 2) return null;
  const dh = Math.max(0, (latest.homeFouls ?? 0) - (baseline.homeFouls ?? 0));
  const da = Math.max(0, (latest.awayFouls ?? 0) - (baseline.awayFouls ?? 0));
  return {
    homeFouls: dh,
    awayFouls: da,
    spanMinutes: span,
    totalFouls: dh + da
  };
}

function computeFoulAcceleration(
  totalTeamFouls: number | null,
  elapsedMin: number,
  recentFouls: number | null,
  recentSpanMin: number | null
): AccelerationResult {
  if (totalTeamFouls == null || recentFouls == null || recentSpanMin == null || recentSpanMin < 2) {
    return { ratio: 1.0, logBoost: 0.0 };
  }
  const recentRate = recentFouls / recentSpanMin;
  const earlierMin = Math.max(0, elapsedMin - recentSpanMin);
  const earlierRate =
    earlierMin >= 5 ? Math.max(0, totalTeamFouls - recentFouls) / earlierMin : 0.125;
  const ratio = (recentRate + 0.04) / (earlierRate + 0.04);
  const extraBurst = Math.max(0, recentFouls - 2) * 0.16;
  const logBoost = Math.max(-0.35, Math.min(0.9, Math.log(ratio) * 0.72 + extraBurst));
  return { ratio, logBoost };
}

function countCardsInLastMinutes(
  cardEvents: MatchEvent[],
  side: TeamSide,
  currentMinute: number,
  windowMinutes: number
): number {
  const minBound = Math.max(0, currentMinute - windowMinutes);
  return cardEvents.filter(
    (ev) => ev.side === side && ev.minute > minBound && ev.minute <= currentMinute
  ).length;
}

function computeCardConfidence(
  elapsedMin: number,
  hasFouls: boolean,
  hasCardStats: boolean,
  hasWindowDelta: boolean,
  hasReferee: boolean
): ConfidenceLevel {
  let score = 0;
  if (hasFouls) score += 2;
  if (hasCardStats) score += 1;
  if (hasWindowDelta) score += 1;
  if (elapsedMin >= 20) score += 1;
  if (hasReferee) score += 1;
  if (score >= 4) return 'Alta';
  if (score >= 2) return 'Media';
  return 'Baja';
}

const fmt1 = (v: number) => (Math.round(v * 10) / 10).toFixed(1);
const fmt2 = (v: number) => (Math.round(v * 100) / 100).toFixed(2);
const clamp = (v: number, lo: number, hi: number) => Math.max(lo, Math.min(hi, v));

export function analyzeNextCard(
  match: MatchSnapshot,
  window: PredictionWindow,
  recentSnapshots: MatchTimePoint[],
  homeHistory?: TeamHistoricalProfile | null,
  awayHistory?: TeamHistoricalProfile | null,
  contextReport?: MatchContextReport | null
): NextCardForecast {
  const ctxAdj = contextReport ?? evaluateMatchContext(match, homeHistory, awayHistory);
  const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;
  const dedupEvents = deduplicateMatchEvents(match.events);
  const bookedPlayers = extractBookedPlayersFromEvents(match, dedupEvents);
  const topFoulPlayers = match.playerDiscipline
    .filter((p) => (p.foulsCommitted ?? 0) > 0)
    .sort((a, b) => (b.foulsCommitted ?? 0) - (a.foulsCommitted ?? 0));

  const homeFouls = match.statsHome.fouls ?? null;
  const awayFouls = match.statsAway.fouls ?? null;
  const hasFouls = homeFouls != null && awayFouls != null;

  const hasCardStats = match.statsHome.yellowCards != null && match.statsAway.yellowCards != null;
  const cardEvents = dedupEvents.filter(
    (ev) => ev.type === 'YELLOW_CARD' || ev.type === 'RED_CARD'
  );
  const hasCardEvents = cardEvents.length > 0;

  const homeYellows =
    match.statsHome.yellowCards ??
    (hasCardEvents
      ? cardEvents.filter((e) => e.side === 'HOME' && e.type === 'YELLOW_CARD').length
      : null);
  const awayYellows =
    match.statsAway.yellowCards ??
    (hasCardEvents
      ? cardEvents.filter((e) => e.side === 'AWAY' && e.type === 'YELLOW_CARD').length
      : null);
  const homeReds =
    match.statsHome.redCards ??
    (hasCardEvents
      ? cardEvents.filter((e) => e.side === 'HOME' && e.type === 'RED_CARD').length
      : null);
  const awayReds =
    match.statsAway.redCards ??
    (hasCardEvents
      ? cardEvents.filter((e) => e.side === 'AWAY' && e.type === 'RED_CARD').length
      : null);

  const hasAnyRealDisciplineTelemetry = hasFouls || hasCardStats || hasCardEvents;

  const foulDelta5 = computeFoulDelta(recentSnapshots, 5);
  const foulDelta10 = computeFoulDelta(recentSnapshots, 10);
  const foulDelta15 = computeFoulDelta(recentSnapshots, 15);

  const missingNotes: string[] = [];
  if (!hasFouls) missingNotes.push(`Faltas por equipo no provistas por ${match.dataSource}`);
  if (!hasCardStats && !hasCardEvents)
    missingNotes.push(`Tarjetas amarillas/rojas en vivo no provistas por ${match.dataSource}`);
  if (hasFouls && !foulDelta10)
    missingNotes.push('Faltas por ventana (5/10/15 min) requieren al menos 2 capturas temporales en vivo');
  if (!match.referee) missingNotes.push('Árbitro y su promedio de tarjetas no disponibles en el feed actual');
  if (topFoulPlayers.length === 0)
    missingNotes.push('Ranking de faltas individuales por jugador no provisto por el proveedor');

  const refereeLabel = match.referee
    ? `${match.referee.name}${match.referee.avgCardsPerMatch != null ? ` (${fmt1(match.referee.avgCardsPerMatch)} tarj/p)` : ''}`
    : `No provisto por ${match.dataSource}`;

  const cardsSummaryValue =
    homeYellows != null && awayYellows != null
      ? `Amarillas: ${homeYellows}-${awayYellows}${(homeReds ?? 0) + (awayReds ?? 0) > 0 ? ` • Rojas: ${homeReds ?? 0}-${awayReds ?? 0}` : ''}`
      : `No provistas por ${match.dataSource}`;

  if (!hasAnyRealDisciplineTelemetry) {
    const indicators: CardIndicatorItem[] = [
      { label: 'Faltas últimos 10 min', value: 'DATOS INSUFICIENTES', isAvailable: false },
      { label: 'Intensidad disciplinaria', value: 'DATOS INSUFICIENTES', isAvailable: false },
      { label: 'Árbitro', value: refereeLabel, isAvailable: match.referee != null },
      { label: 'Tarjetas acumuladas', value: cardsSummaryValue, isAvailable: false },
      { label: 'Tendencia reciente', value: 'Sin datos de faltas ni eventos', isAvailable: false }
    ];
    return {
      matchId: match.id,
      matchTitle,
      competitionName: match.competition.name,
      minute: match.minute,
      window,
      hasSufficientData: false,
      anyCardProbability: null,
      homeCardProbability: null,
      awayCardProbability: null,
      noCardProbability: null,
      highestRiskSide: 'NEUTRAL',
      confidence: 'Baja',
      disciplinaryIntensityLabel: 'DATOS INSUFICIENTES',
      recentTrendLabel: `El proveedor (${match.dataSource}) no entrega faltas ni eventos de tarjetas`,
      refereeLabel,
      totalFoulsHome: null,
      totalFoulsAway: null,
      foulsLast5Home: null,
      foulsLast5Away: null,
      foulsLast10Home: null,
      foulsLast10Away: null,
      foulsLast15Home: null,
      foulsLast15Away: null,
      yellowCardsHome: null,
      yellowCardsAway: null,
      redCardsHome: null,
      redCardsAway: null,
      bookedPlayers,
      topFoulPlayers,
      indicators,
      automaticExplanation: `DATOS INSUFICIENTES: El proveedor deportivo (${match.dataSource}) no ha suministrado estadísticas en vivo de faltas ni eventos de tarjetas para este partido.`,
      missingTelemetryNotes: missingNotes,
      windowBreakdown: [],
      methodology: 'Modelo en espera de telemetría disciplinaria real',
      dataSource: match.dataSource,
      lastUpdatedMs: match.lastUpdatedMs
    };
  }

  const elapsed = clamp(match.minute, 1, 120);
  const homeGoals = match.homeScore ?? 0;
  const awayGoals = match.awayScore ?? 0;
  const goalDiff = Math.abs(homeGoals - awayGoals);

  const homeFoulRate = homeFouls != null ? homeFouls / Math.max(elapsed, 4) : null;
  const awayFoulRate = awayFouls != null ? awayFouls / Math.max(elapsed, 4) : null;

  const homeAccel = computeFoulAcceleration(
    homeFouls,
    elapsed,
    foulDelta10?.homeFouls ?? null,
    foulDelta10?.spanMinutes ?? null
  );
  const awayAccel = computeFoulAcceleration(
    awayFouls,
    elapsed,
    foulDelta10?.awayFouls ?? null,
    foulDelta10?.spanMinutes ?? null
  );

  const homeBookedActive = bookedPlayers.filter(
    (p) => p.teamSide === 'HOME' && p.yellowCards === 1 && p.redCards === 0
  ).length;
  const awayBookedActive = bookedPlayers.filter(
    (p) => p.teamSide === 'AWAY' && p.yellowCards === 1 && p.redCards === 0
  ).length;

  const recentCards10Home = countCardsInLastMinutes(cardEvents, 'HOME', match.minute, 10);
  const recentCards10Away = countCardsInLastMinutes(cardEvents, 'AWAY', match.minute, 10);

  const zRef =
    match.referee?.avgCardsPerMatch != null
      ? clamp((match.referee.avgCardsPerMatch - 4.0) * 0.18, -0.35, 0.45)
      : 0;

  const liveWeight = elapsed / (elapsed + 25);
  const priorHomeZ =
    homeHistory?.avgCards != null
      ? clamp((homeHistory.avgCards - 2.0) * 0.16, -0.3, 0.35) * (1 - liveWeight)
      : 0;
  const priorAwayZ =
    awayHistory?.avgCards != null
      ? clamp((awayHistory.avgCards - 2.0) * 0.16, -0.3, 0.35) * (1 - liveWeight)
      : 0;

  const scoreTensionZ = goalDiff === 0 ? 0.24 : goalDiff === 1 ? 0.18 : -0.18;
  const minuteHazardZ =
    elapsed >= 40 && elapsed <= 46
      ? 0.22
      : elapsed >= 76 && goalDiff <= 1
        ? 0.4
        : elapsed >= 65 && goalDiff <= 1
          ? 0.22
          : elapsed < 15
            ? -0.25
            : 0.05;

  const homeTrailingPressure = awayGoals > homeGoals && goalDiff === 1 && elapsed >= 60 ? 0.12 : 0;
  const awayTrailingPressure = homeGoals > awayGoals && goalDiff === 1 && elapsed >= 60 ? 0.12 : 0;

  const hFoulZ = homeFoulRate != null ? clamp((homeFoulRate - 0.125) / 0.075, -0.55, 0.85) : 0;
  const aFoulZ = awayFoulRate != null ? clamp((awayFoulRate - 0.125) / 0.075, -0.55, 0.85) : 0;

  const hCardMomZ = Math.min(0.45, (homeYellows ?? 0) * 0.06 + recentCards10Home * 0.15);
  const aCardMomZ = Math.min(0.45, (awayYellows ?? 0) * 0.06 + recentCards10Away * 0.15);

  const ctxCardLog = Math.log(clamp(ctxAdj.cardsMultiplier, 0.78, 1.35)) * 0.55;

  const etaHome =
    0.36 * hFoulZ +
    homeAccel.logBoost +
    zRef +
    Math.min(0.28, homeBookedActive * 0.07) +
    scoreTensionZ +
    minuteHazardZ +
    homeTrailingPressure +
    hCardMomZ +
    priorHomeZ +
    ctxCardLog;

  const etaAway =
    0.36 * aFoulZ +
    awayAccel.logBoost +
    zRef +
    Math.min(0.28, awayBookedActive * 0.07) +
    scoreTensionZ +
    minuteHazardZ +
    awayTrailingPressure +
    aCardMomZ +
    priorAwayZ +
    ctxCardLog;

  const lambdaHome = BASE_TEAM_CARD_RATE_PER_MIN * Math.exp(clamp(etaHome, -1.15, 1.35));
  const lambdaAway = BASE_TEAM_CARD_RATE_PER_MIN * Math.exp(clamp(etaAway, -1.15, 1.35));
  const lambdaTotal = Math.max(0.008, lambdaHome + lambdaAway);

  const homeShare = clamp(lambdaHome / lambdaTotal, 0.15, 0.85);
  const highestRiskSide: TeamSide =
    homeShare >= 0.54 ? 'HOME' : homeShare <= 0.46 ? 'AWAY' : 'NEUTRAL';

  const calibrationFactor =
    hasFouls && elapsed >= 15 ? 1.0 : hasFouls ? 0.92 : 0.85;

  const breakdown: CardWindowProbabilities[] = WINDOWS.map((w) => {
    const rawAny = 1 - Math.exp(-lambdaTotal * w);
    const anyP = clamp(rawAny * calibrationFactor, 0.03, 0.92);
    const noP = clamp(1 - anyP, 0.08, 0.97);
    const hP = clamp(anyP * homeShare, 0.01, anyP);
    const aP = clamp(anyP - hP, 0.01, anyP);
    return {
      window: w,
      anyCardProbability: anyP,
      homeCardProbability: hP,
      awayCardProbability: aP,
      noCardProbability: noP
    };
  });

  const selectedWin = breakdown.find((b) => b.window === window) ?? breakdown[1];
  const totalCardsNow =
    (homeYellows ?? 0) + (awayYellows ?? 0) + (homeReds ?? 0) + (awayReds ?? 0);
  const totalFoulsRate90 =
    hasFouls && homeFouls != null && awayFouls != null
      ? ((homeFouls + awayFouls) / elapsed) * 90
      : null;

  const intensityLabel =
    totalFoulsRate90 != null &&
    (totalFoulsRate90 >= 30 || (foulDelta10 != null && foulDelta10.totalFouls >= 6))
      ? 'Muy Alta'
      : (totalFoulsRate90 != null && totalFoulsRate90 >= 23) || totalCardsNow >= 4
        ? 'Alta'
        : (totalFoulsRate90 != null && totalFoulsRate90 >= 16) || totalCardsNow >= 2
          ? 'Moderada'
          : 'Baja';

  const confidence = computeCardConfidence(
    elapsed,
    hasFouls,
    hasCardStats || hasCardEvents,
    foulDelta10 != null,
    match.referee != null
  );

  const fouls10Value = foulDelta10
    ? `${foulDelta10.homeFouls} Local / ${foulDelta10.awayFouls} Visit. (${foulDelta10.totalFouls} total)`
    : hasFouls
      ? `En recopilación (${homeFouls}-${awayFouls} totales)`
      : `No provistas por ${match.dataSource}`;

  let trendText = 'Tendencia en recopilación con eventos en vivo';
  if (foulDelta10 && foulDelta10.totalFouls > 0) {
    const leadTeam =
      foulDelta10.homeFouls >= foulDelta10.awayFouls ? match.homeShortName : match.awayShortName;
    const leadAccel = Math.max(homeAccel.ratio, awayAccel.ratio);
    const accelStr = leadAccel >= 1.35 ? ` (aceleración x${fmt1(leadAccel)})` : '';
    trendText = `+${foulDelta10.totalFouls} faltas en ${foulDelta10.spanMinutes} min • Mayor carga: ${leadTeam}${accelStr}`;
  } else if (recentCards10Home + recentCards10Away > 0) {
    trendText = `${recentCards10Home + recentCards10Away} tarjeta(s) en los últimos 10 min`;
  } else if (totalFoulsRate90 != null) {
    trendText = `Ritmo acumulado: ${fmt1(totalFoulsRate90)} faltas/90'`;
  }

  const pct = Math.round(selectedWin.anyCardProbability * 100);
  const teamRiskName =
    highestRiskSide === 'HOME'
      ? match.homeTeamName
      : highestRiskSide === 'AWAY'
        ? match.awayTeamName
        : 'ambos equipos de forma equilibrada';
  const parts: string[] = [
    `El modelo estima un ${pct}% de probabilidad de tarjeta en próximos ${window} min, con mayor exposición para ${teamRiskName}.`
  ];
  if (foulDelta10) {
    parts.push(
      `En los últimos ${foulDelta10.spanMinutes} minutos se registraron ${foulDelta10.homeFouls} faltas de ${match.homeShortName} y ${foulDelta10.awayFouls} de ${match.awayShortName}.`
    );
    const maxAccel = Math.max(homeAccel.ratio, awayAccel.ratio);
    if (maxAccel >= 1.45) {
      parts.push(
        `La frecuencia de faltas recientes aceleró x${fmt1(maxAccel)} respecto al tramo previo.`
      );
    }
  } else if (hasFouls) {
    parts.push(
      `Faltas acumuladas al minuto ${match.minute}': ${match.homeShortName} ${homeFouls} vs ${match.awayShortName} ${awayFouls}.`
    );
  }
  if (homeYellows != null && awayYellows != null) {
    const activeCount = homeBookedActive + awayBookedActive;
    parts.push(
      `Tarjetas amarillas acumuladas: ${homeYellows}-${awayYellows}${activeCount > 0 ? ` (${activeCount} jugadores amonestados activos).` : '.'}`
    );
  }
  if (goalDiff <= 1 && match.minute >= 60) {
    parts.push(
      `El marcador ajustado (${homeGoals}-${awayGoals}) en tramo decisivo eleva el riesgo de faltas tácticas.`
    );
  }
  if (ctxAdj.cardsDrivers.length > 0) {
    parts.push(`Contexto: ${ctxAdj.cardsDrivers[0]}.`);
  }

  const indicators: CardIndicatorItem[] = [
    { label: 'Faltas últimos 10 min', value: fouls10Value, isAvailable: foulDelta10 != null || hasFouls },
    { label: 'Intensidad disciplinaria', value: intensityLabel, isAvailable: true },
    { label: 'Árbitro', value: refereeLabel, isAvailable: match.referee != null },
    { label: 'Tarjetas acumuladas', value: cardsSummaryValue, isAvailable: hasCardStats || hasCardEvents },
    { label: 'Tendencia reciente', value: trendText, isAvailable: true }
  ];

  return {
    matchId: match.id,
    matchTitle,
    competitionName: match.competition.name,
    minute: match.minute,
    window,
    hasSufficientData: true,
    anyCardProbability: selectedWin.anyCardProbability,
    homeCardProbability: selectedWin.homeCardProbability,
    awayCardProbability: selectedWin.awayCardProbability,
    noCardProbability: selectedWin.noCardProbability,
    highestRiskSide,
    confidence,
    disciplinaryIntensityLabel: intensityLabel,
    recentTrendLabel: trendText,
    refereeLabel,
    totalFoulsHome: homeFouls,
    totalFoulsAway: awayFouls,
    foulsLast5Home: foulDelta5?.homeFouls ?? null,
    foulsLast5Away: foulDelta5?.awayFouls ?? null,
    foulsLast10Home: foulDelta10?.homeFouls ?? null,
    foulsLast10Away: foulDelta10?.awayFouls ?? null,
    foulsLast15Home: foulDelta15?.homeFouls ?? null,
    foulsLast15Away: foulDelta15?.awayFouls ?? null,
    yellowCardsHome: homeYellows,
    yellowCardsAway: awayYellows,
    redCardsHome: homeReds,
    redCardsAway: awayReds,
    bookedPlayers,
    topFoulPlayers,
    indicators,
    automaticExplanation: parts.join(' '),
    missingTelemetryNotes: missingNotes,
    windowBreakdown: breakdown,
    methodology: `Supervivencia de riesgos en competencia + Regresión logística (λ=${fmt2(lambdaTotal)}/min)`,
    dataSource: match.dataSource,
    lastUpdatedMs: match.lastUpdatedMs
  };
}

export function detectDisciplinaryAlerts(
  match: MatchSnapshot,
  snapshots: MatchTimePoint[],
  forecast5m: NextCardForecast
): MomentumAlert[] {
  if (match.status !== 'LIVE' || !forecast5m.hasSufficientData || forecast5m.anyCardProbability == null) {
    return [];
  }
  const p5 = forecast5m.anyCardProbability;
  const delta10 = computeFoulDelta(snapshots, 10);
  const alerts: MomentumAlert[] = [];

  if (delta10) {
    const h10 = delta10.homeFouls;
    const a10 = delta10.awayFouls;
    const hRate = h10 / Math.max(2, delta10.spanMinutes);
    const aRate = a10 / Math.max(2, delta10.spanMinutes);

    if (h10 >= 4 && h10 >= a10) {
      alerts.push({
        id: `${match.id}_disc_home_${Math.floor(match.minute / 5)}`,
        matchId: match.id,
        matchTitle: forecast5m.matchTitle,
        competitionName: match.competition.name,
        windowMinutes: 5,
        title: 'ALERTA DISCIPLINARIA',
        description: `${match.homeTeamName} acumula ${h10} faltas en los últimos ${delta10.spanMinutes} minutos. Su intensidad disciplinaria ha aumentado y la probabilidad estimada de tarjeta en los próximos 5 minutos alcanza ${Math.round(p5 * 100)}%.`,
        favoredSide: 'HOME',
        severity: h10 >= 5 || p5 >= 0.42 ? 'HIGH' : 'MODERATE',
        statisticalBasis: [
          `${h10} faltas locales en ${delta10.spanMinutes} min (${fmt2(hRate * 10)} faltas/10')`,
          `Probabilidad 5 min: ${Math.round(p5 * 100)}% • Intensidad: ${forecast5m.disciplinaryIntensityLabel}`
        ],
        detectedAtMs: Date.now()
      });
    } else if (a10 >= 4) {
      alerts.push({
        id: `${match.id}_disc_away_${Math.floor(match.minute / 5)}`,
        matchId: match.id,
        matchTitle: forecast5m.matchTitle,
        competitionName: match.competition.name,
        windowMinutes: 5,
        title: 'ALERTA DISCIPLINARIA',
        description: `${match.awayTeamName} acumula ${a10} faltas en los últimos ${delta10.spanMinutes} minutos. Su intensidad disciplinaria ha aumentado y la probabilidad estimada de tarjeta en los próximos 5 minutos alcanza ${Math.round(p5 * 100)}%.`,
        favoredSide: 'AWAY',
        severity: a10 >= 5 || p5 >= 0.42 ? 'HIGH' : 'MODERATE',
        statisticalBasis: [
          `${a10} faltas visitantes en ${delta10.spanMinutes} min (${fmt2(aRate * 10)} faltas/10')`,
          `Probabilidad 5 min: ${Math.round(p5 * 100)}% • Intensidad: ${forecast5m.disciplinaryIntensityLabel}`
        ],
        detectedAtMs: Date.now()
      });
    }
  } else if (p5 >= 0.36 && match.minute >= 60 && Math.abs((match.homeScore ?? 0) - (match.awayScore ?? 0)) <= 1) {
    const totalFouls = (match.statsHome.fouls ?? 0) + (match.statsAway.fouls ?? 0);
    if (totalFouls >= 18) {
      alerts.push({
        id: `${match.id}_disc_late_${Math.floor(match.minute / 5)}`,
        matchId: match.id,
        matchTitle: forecast5m.matchTitle,
        competitionName: match.competition.name,
        windowMinutes: 5,
        title: 'ALERTA DISCIPLINARIA',
        description: `Ritmo alto de infracciones (${totalFouls} faltas totales al min ${match.minute}') con marcador cerrado (${match.homeScore ?? 0}-${match.awayScore ?? 0}). Probabilidad de tarjeta en 5 min: ${Math.round(p5 * 100)}%.`,
        favoredSide: forecast5m.highestRiskSide,
        severity: 'MODERATE',
        statisticalBasis: [
          `${totalFouls} faltas totales acumuladas`,
          `Probabilidad 5 min: ${Math.round(p5 * 100)}% • Riesgo mayor: ${forecast5m.highestRiskSide}`
        ],
        detectedAtMs: Date.now()
      });
    }
  }

  return alerts;
}

export function evaluatePendingRadarOutcomes(
  pendingLogs: PredictionLog[],
  matchesById: Map<string, MatchSnapshot>
): Array<{ log: PredictionLog; status: PredictionStatus }> {
  const decisions: Array<{ log: PredictionLog; status: PredictionStatus }> = [];
  for (const log of pendingLogs) {
    if (log.status !== 'PENDING') continue;
    const match = matchesById.get(log.matchId);
    if (!match) continue;
    const winMatch = log.selection.match(/(\d+)\s*min/i);
    const windowMin = winMatch ? Number(winMatch[1]) : null;
    if (!windowMin || ![3, 5, 10, 15].includes(windowMin)) continue;
    const startMin = log.minute;
    const endMin = startMin + windowMin;
    const dedupEvents = deduplicateMatchEvents(match.events);

    if (log.market === 'NEXT_CARD') {
      const cardInEvents = dedupEvents.some(
        (ev) =>
          (ev.type === 'YELLOW_CARD' || ev.type === 'RED_CARD') &&
          ev.minute > startMin &&
          ev.minute <= endMin
      );
      const cardSnaps = match.timeline
        .filter((s) => s.homeCards != null && s.awayCards != null)
        .sort((a, b) => a.minute - b.minute);
      let cardInTimeline = false;
      if (cardSnaps.length >= 2) {
        const base = [...cardSnaps].reverse().find((s) => s.minute <= startMin);
        const after = [...cardSnaps].reverse().find((s) => s.minute > startMin && s.minute <= endMin);
        if (base && after) {
          cardInTimeline =
            (after.homeCards ?? 0) + (after.awayCards ?? 0) >
            (base.homeCards ?? 0) + (base.awayCards ?? 0);
        }
      }
      if (cardInEvents || cardInTimeline) {
        decisions.push({ log, status: 'WON' });
      } else if (
        (match.status === 'FINISHED' || match.minute > endMin + 1) &&
        (match.statsHome.yellowCards != null || dedupEvents.length > 0)
      ) {
        decisions.push({ log, status: 'LOST' });
      }
    } else if (
      log.market === 'NEXT_GOAL' ||
      log.market === 'HOME_GOAL' ||
      log.market === 'AWAY_GOAL'
    ) {
      const targetSide: TeamSide | null =
        log.market === 'HOME_GOAL' ? 'HOME' : log.market === 'AWAY_GOAL' ? 'AWAY' : null;
      const goalOccurred = dedupEvents.some(
        (ev) =>
          ev.type === 'GOAL' &&
          ev.minute > startMin &&
          ev.minute <= endMin &&
          (targetSide == null || ev.side === targetSide)
      );
      if (goalOccurred) {
        decisions.push({ log, status: 'WON' });
      } else if (
        (match.status === 'FINISHED' || match.minute > endMin + 1) &&
        dedupEvents.length > 0
      ) {
        decisions.push({ log, status: 'LOST' });
      }
    }
  }
  return decisions;
}
