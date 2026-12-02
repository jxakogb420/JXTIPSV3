import {
  CalibrationBucket,
  ConfidenceLevel,
  DailyTeamTrend,
  MarketAnalysis,
  MatchSnapshot,
  MatchTimePoint,
  ModelPerformanceSummary,
  MomentumAlert,
  PredictionLog,
  PredictionWindow,
  RadarPrediction,
  TeamHistoricalProfile,
  TeamSide,
  ValueBetOpportunity,
  ValueRadarCategory
} from '../types/radar';
import { analyzeNextCard, detectDisciplinaryAlerts } from './nextCardEngine';
import { evaluateMatchContext } from './situationalContextEngine';

export const MIN_VALUE_BET_EV = 0.03;
export const MIN_MARKET_ODDS = 1.5;
export const MIN_HIT_PROBABILITY = 0.65;
export const MAX_REASONABLE_MARKET_PROB = 0.9;

export const isAboveMinHitRate = (probability: number): boolean =>
  probability > MIN_HIT_PROBABILITY && Math.round(probability * 100) > 65;

const clamp = (v: number, lo: number, hi: number) => Math.max(lo, Math.min(hi, v));
const fmt = (v: number) => v.toFixed(2);
const poissonAtLeastOne = (lambdaPerMin: number, dt: number) =>
  1 - Math.exp(-Math.max(0, lambdaPerMin) * dt);

function logGamma(z: number): number {
  const g = 7;
  const p = [
    0.99999999999980993, 676.5203681218851, -1259.1392167224028, 771.32342877765313,
    -176.61502916214059, 12.507343278686905, -0.13857109526572012, 9.9843695780195716e-6,
    1.5056327351493116e-7
  ];
  if (z < 0.5) {
    return Math.log(Math.PI) - Math.log(Math.sin(Math.PI * z)) - logGamma(1 - z);
  }
  const zm = z - 1;
  let x = p[0];
  for (let i = 1; i < g + 2; i++) {
    x += p[i] / (zm + i);
  }
  const t = zm + g + 0.5;
  return 0.5 * Math.log(2 * Math.PI) + (zm + 0.5) * Math.log(t) - t + Math.log(x);
}

function logFactorial(n: number): number {
  if (n <= 1) return 0;
  let s = 0;
  for (let i = 2; i <= n; i++) s += Math.log(i);
  return s;
}

function poissonPmf(lambda: number, k: number): number {
  if (lambda <= 0) return k === 0 ? 1 : 0;
  return Math.exp(k * Math.log(lambda) - lambda - logFactorial(k));
}

function poissonAtLeastK(lambda: number, kMin: number): number {
  if (kMin <= 0) return 1;
  let sumLess = 0;
  for (let k = 0; k < kMin; k++) sumLess += poissonPmf(lambda, k);
  return clamp(1 - sumLess, 0, 1);
}

/**
 * Negative Binomial (Gamma-Poisson) tail probability P(X >= kMin)
 * Handles overdispersion present in football corners, shots, and cards.
 */
function negBinAtLeastK(mean: number, dispersion: number, kMin: number): number {
  if (kMin <= 0) return 1;
  if (mean <= 0) return 0;
  if (dispersion <= 0.005) return poissonAtLeastK(mean, kMin);

  const r = 1 / dispersion;
  const p = r / (r + mean);
  let sumLess = 0;
  for (let k = 0; k < kMin; k++) {
    const logPmf =
      logGamma(k + r) -
      logGamma(r) -
      logFactorial(k) +
      r * Math.log(p) +
      k * Math.log(1 - p);
    sumLess += Math.exp(logPmf);
  }
  return clamp(1 - sumLess, 0, 1);
}

function shareFromStats(homeVal: number, awayVal: number): number {
  const total = homeVal + awayVal;
  if (total <= 0) return 0.5;
  return clamp(homeVal / total, 0.15, 0.85);
}

function favoredSideFromShare(homeShare: number): TeamSide {
  if (homeShare >= 0.54) return 'HOME';
  if (homeShare <= 0.46) return 'AWAY';
  return 'NEUTRAL';
}

function confidenceFromSample(
  elapsedMin: number,
  hasDirectMetric: boolean,
  expectedEventsInWindow: number
): ConfidenceLevel {
  if (hasDirectMetric && elapsedMin >= 20 && expectedEventsInWindow >= 0.25) return 'Alta';
  if (hasDirectMetric || elapsedMin >= 10) return 'Media';
  return 'Baja';
}

function computeDelta(snapshots: MatchTimePoint[], windowMin: number) {
  if (snapshots.length < 2) return null;
  const sorted = [...snapshots].sort((a, b) => a.minute - b.minute);
  const latest = sorted[sorted.length - 1];
  const target = Math.max(0, latest.minute - windowMin);
  let base = sorted[0];
  for (const s of sorted) {
    if (s.minute <= target) base = s;
  }
  const span = latest.minute - base.minute;
  if (span < 2) return null;
  return {
    homeCorners: Math.max(0, latest.homeCorners - base.homeCorners),
    awayCorners: Math.max(0, latest.awayCorners - base.awayCorners),
    homeShots: Math.max(0, latest.homeShots - base.homeShots),
    awayShots: Math.max(0, latest.awayShots - base.awayShots),
    homeDangerousAttacks: Math.max(0, latest.homeDangerousAttacks - base.homeDangerousAttacks),
    awayDangerousAttacks: Math.max(0, latest.awayDangerousAttacks - base.awayDangerousAttacks),
    spanMinutes: span
  };
}

export function generateRadarPredictions(
  match: MatchSnapshot,
  window: PredictionWindow,
  recentSnapshots: MatchTimePoint[]
): RadarPrediction[] {
  if (match.status !== 'LIVE' && match.status !== 'HALFTIME') return [];

  const elapsedMin = Math.max(5, match.minute);
  const dt = window;
  const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;
  const compName = match.competition.name;

  const homeShots = match.statsHome.shotsTotal ?? null;
  const awayShots = match.statsAway.shotsTotal ?? null;
  const homeSot = match.statsHome.shotsOnTarget ?? null;
  const awaySot = match.statsAway.shotsOnTarget ?? null;
  const homeCorners = match.statsHome.cornersTotal ?? null;
  const awayCorners = match.statsAway.cornersTotal ?? null;
  const homeFouls = match.statsHome.fouls ?? null;
  const awayFouls = match.statsAway.fouls ?? null;
  const homeReds = match.statsHome.redCards ?? 0;
  const awayReds = match.statsAway.redCards ?? 0;
  const homeDangerous = match.statsHome.dangerousAttacks ?? null;
  const awayDangerous = match.statsAway.dangerousAttacks ?? null;
  const homePoss = match.statsHome.possessionPct ?? 50;
  const awayPoss = match.statsAway.possessionPct ?? 100 - homePoss;

  const homeGoals = match.homeScore ?? 0;
  const awayGoals = match.awayScore ?? 0;
  const goalDiff = Math.abs(homeGoals - awayGoals);
  const lateGameMultiplier = elapsedMin >= 72 && goalDiff <= 1 ? 1.24 : elapsedMin >= 58 ? 1.1 : 1.0;

  const delta10 = computeDelta(recentSnapshots, 10);
  const predictions: RadarPrediction[] = [];

  // 1. Próximo córner (solo si hay datos reales de córners en vivo o tiros)
  if (homeCorners != null && awayCorners != null) {
    const observedCornerRate = (homeCorners + awayCorners) / elapsedMin;
    const cornerWindowBoost =
      delta10 && delta10.homeCorners + delta10.awayCorners >= 3 ? 1.25 : 1.0;
    const lambdaCorner = Math.max(0.02, observedCornerRate * lateGameMultiplier * cornerWindowBoost);
    const probNextCorner = clamp(poissonAtLeastOne(lambdaCorner, dt), 0.05, 0.94);
    const homeCornerShare = shareFromStats(
      homeCorners + (homeShots ?? 0) * 0.35 + homePoss * 0.06,
      awayCorners + (awayShots ?? 0) * 0.35 + awayPoss * 0.06
    );

    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'NEXT_CORNER',
      probability: probNextCorner,
      favoredSide: favoredSideFromShare(homeCornerShare),
      window,
      confidence: confidenceFromSample(elapsedMin, true, lambdaCorner * dt),
      recentTrend: delta10
        ? `+${delta10.homeCorners + delta10.awayCorners} córners en últimos ${delta10.spanMinutes} min`
        : `Ritmo real: ${fmt(lambdaCorner * 90)} córners/90'`,
      justifications: [
        `Córners acumulados reales: ${homeCorners} Local / ${awayCorners} Visitante`,
        `Tasa proyectada λ=${fmt(lambdaCorner * 90)} córners/90 min`,
        `Posesión territorial: ${homePoss}% vs ${awayPoss}%`
      ],
      methodology: `Poisson no homogéneo de córners (λ=${fmt(lambdaCorner)}/min)`
    });
  }

  // 2. Próximo remate y remate a puerta
  if (homeShots != null && awayShots != null) {
    const shotRate = Math.max(0.04, ((homeShots + awayShots) / elapsedMin) * lateGameMultiplier);
    const probShot = clamp(poissonAtLeastOne(shotRate, dt), 0.12, 0.96);
    const homeShotShare = shareFromStats(homeShots, awayShots);

    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'NEXT_SHOT',
      probability: probShot,
      favoredSide: favoredSideFromShare(homeShotShare),
      window,
      confidence: confidenceFromSample(elapsedMin, true, shotRate * dt),
      recentTrend: delta10
        ? `+${delta10.homeShots + delta10.awayShots} remates en últimos ${delta10.spanMinutes} min`
        : `Frecuencia actual: ${fmt(shotRate * 90)} remates/90'`,
      justifications: [
        `Remates totales: ${homeShots} Local vs ${awayShots} Visitante`,
        `Dominio de remates: ${Math.round(homeShotShare * 100)}% Local`,
        `Intensidad proyectada: ${fmt(shotRate * dt)} remates esperados en ${dt} min`
      ],
      methodology: `Poisson dinámico de remates (λ=${fmt(shotRate)}/min)`
    });

    if (homeSot != null && awaySot != null) {
      const lambdaSot = Math.max(0.02, ((homeSot + awaySot) / elapsedMin) * lateGameMultiplier);
      const probSot = clamp(poissonAtLeastOne(lambdaSot, dt), 0.05, 0.88);
      const sotShare = shareFromStats(homeSot + 0.5, awaySot + 0.5);

      predictions.push({
        matchId: match.id,
        matchTitle,
        competitionName: compName,
        minute: match.minute,
        eventType: 'NEXT_SHOT_ON_TARGET',
        probability: probSot,
        favoredSide: favoredSideFromShare(sotShare),
        window,
        confidence: confidenceFromSample(elapsedMin, true, lambdaSot * dt),
        recentTrend: `Precisión: ${homeSot}/${homeShots} Local • ${awaySot}/${awayShots} Visit.`,
        justifications: [
          `Remates a puerta reales: ${homeSot} vs ${awaySot}`,
          `Tasa proyectada a puerta: ${fmt(lambdaSot * 90)} por 90 min`
        ],
        methodology: `Poisson de remates a puerta (λ=${fmt(lambdaSot)}/min)`
      });
    }
  }

  // 3. Modelo de goles (solo si hay señal ofensiva real: xG o remates a puerta/totales)
  const homeXg = match.statsHome.expectedGoals ?? null;
  const awayXg = match.statsAway.expectedGoals ?? null;
  if (homeXg != null || homeSot != null || homeShots != null) {
    const homeAttackSignal =
      homeXg ?? (homeSot ?? 0) * 0.29 + Math.max(0, (homeShots ?? 0) - (homeSot ?? 0)) * 0.055;
    const awayAttackSignal =
      awayXg ?? (awaySot ?? 0) * 0.29 + Math.max(0, (awayShots ?? 0) - (awaySot ?? 0)) * 0.055;
    const obsGoalSignal = Math.max(
      0.008,
      (homeAttackSignal + awayAttackSignal) / Math.max(10, elapsedMin)
    );
    const redMod = homeReds !== awayReds ? 1.18 : 1.0;
    const lambdaGoalTotal = obsGoalSignal * lateGameMultiplier * redMod;
    const probNextGoal = clamp(poissonAtLeastOne(lambdaGoalTotal, dt), 0.03, 0.82);

    const homeGoalShare = shareFromStats(
      Math.max(0.05, homeAttackSignal) * (1 + awayReds * 0.24),
      Math.max(0.05, awayAttackSignal) * (1 + homeReds * 0.24)
    );
    const lambdaHomeGoal = lambdaGoalTotal * homeGoalShare;
    const lambdaAwayGoal = lambdaGoalTotal * (1 - homeGoalShare);

    const goalJustifications = [
      homeXg != null && awayXg != null
        ? `xG en vivo: ${fmt(homeXg)} Local vs ${fmt(awayXg)} Visitante`
        : `Señal ofensiva real: ${homeSot ?? 0} vs ${awaySot ?? 0} remates a puerta (${homeShots ?? 0}-${awayShots ?? 0} totales)`,
      `Marcador actual ${homeGoals} - ${awayGoals} al minuto ${match.minute}'`
    ];
    if (homeReds + awayReds > 0) {
      goalJustifications.push(`Expulsiones activas: ${homeReds} Local / ${awayReds} Visitante`);
    }

    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'NEXT_GOAL',
      probability: probNextGoal,
      favoredSide: favoredSideFromShare(homeGoalShare),
      window,
      confidence: confidenceFromSample(elapsedMin, homeXg != null || homeSot != null, lambdaGoalTotal * dt),
      recentTrend: `Intensidad ofensiva real: ${fmt(lambdaGoalTotal * 90)} goles/90'`,
      justifications: goalJustifications,
      methodology: 'Poisson dinámico por xG/remates a puerta reales y estado de marcador'
    });

    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'HOME_GOAL',
      probability: clamp(poissonAtLeastOne(lambdaHomeGoal, dt), 0.02, 0.72),
      favoredSide: 'HOME',
      window,
      confidence: confidenceFromSample(elapsedMin, homeSot != null, lambdaHomeGoal * dt),
      recentTrend: `Cuota ofensiva Local: ${Math.round(homeGoalShare * 100)}%`,
      justifications: goalJustifications,
      methodology: `Poisson específico equipo local (λ_H=${fmt(lambdaHomeGoal)}/min)`
    });

    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'AWAY_GOAL',
      probability: clamp(poissonAtLeastOne(lambdaAwayGoal, dt), 0.02, 0.72),
      favoredSide: 'AWAY',
      window,
      confidence: confidenceFromSample(elapsedMin, awaySot != null, lambdaAwayGoal * dt),
      recentTrend: `Cuota ofensiva Visitante: ${Math.round((1 - homeGoalShare) * 100)}%`,
      justifications: goalJustifications,
      methodology: `Poisson específico equipo visitante (λ_A=${fmt(lambdaAwayGoal)}/min)`
    });
  }

  // 4. Modelo independiente de Próxima Tarjeta y Faltas
  const cardForecast = analyzeNextCard(match, window, recentSnapshots);
  if (cardForecast.hasSufficientData && cardForecast.anyCardProbability != null) {
    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'NEXT_CARD',
      probability: cardForecast.anyCardProbability,
      favoredSide: cardForecast.highestRiskSide,
      window,
      confidence: cardForecast.confidence,
      recentTrend: cardForecast.recentTrendLabel,
      justifications: cardForecast.indicators.slice(0, 4).map((i) => `${i.label}: ${i.value}`),
      methodology: cardForecast.methodology
    });
  }

  if (homeFouls != null && awayFouls != null) {
    const foulRate = (homeFouls + awayFouls) / elapsedMin;
    const probFoul = clamp(
      poissonAtLeastOne(foulRate * (goalDiff <= 1 && elapsedMin > 65 ? 1.15 : 1), dt),
      0.15,
      0.96
    );
    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'NEXT_FOUL',
      probability: probFoul,
      favoredSide: favoredSideFromShare(shareFromStats(homeFouls, awayFouls)),
      window,
      confidence: confidenceFromSample(elapsedMin, true, foulRate * dt),
      recentTrend: `Frecuencia: ${fmt(foulRate * 90)} faltas/90'`,
      justifications: [
        `Faltas Local: ${homeFouls} | Visitante: ${awayFouls}`,
        `Ritmo medio cada ${fmt(1 / Math.max(0.05, foulRate))} min`
      ],
      methodology: `Supervivencia exponencial de faltas (λ=${fmt(foulRate)}/min)`
    });
  }

  if (homeDangerous != null && awayDangerous != null) {
    const dangerRate = ((homeDangerous + awayDangerous) / elapsedMin) * lateGameMultiplier;
    const probDanger = clamp(poissonAtLeastOne(dangerRate, dt), 0.15, 0.96);
    predictions.push({
      matchId: match.id,
      matchTitle,
      competitionName: compName,
      minute: match.minute,
      eventType: 'DANGEROUS_ATTACK',
      probability: probDanger,
      favoredSide: favoredSideFromShare(shareFromStats(homeDangerous, awayDangerous)),
      window,
      confidence: 'Alta',
      recentTrend: `${homeDangerous} Local vs ${awayDangerous} Visitante ataques peligrosos`,
      justifications: [
        `Ataques peligrosos medidos: ${homeDangerous} - ${awayDangerous}`,
        `Posesión territorial: ${homePoss}% - ${awayPoss}%`
      ],
      methodology: 'Poisson de presión territorial directa'
    });
  }

  return predictions.sort((a, b) => b.probability - a.probability);
}

/**
 * Matriz de resultados 1X2 con ajuste bivariado de Dixon-Coles para marcadores bajos (0-0, 1-0, 0-1, 1-1).
 */
function computeDixonColes1x2(
  curH: number,
  curA: number,
  lambdaH: number,
  lambdaA: number,
  rho: number = -0.09
): { pHome: number; pDraw: number; pAway: number } {
  const lH = Math.max(0.02, lambdaH);
  const lA = Math.max(0.02, lambdaA);
  let pHome = 0;
  let pDraw = 0;
  let pAway = 0;
  for (let i = 0; i <= 8; i++) {
    for (let j = 0; j <= 8; j++) {
      let tau = 1;
      if (curH === 0 && curA === 0) {
        if (i === 0 && j === 0) tau = Math.max(0.1, 1 - lH * lA * rho);
        else if (i === 0 && j === 1) tau = Math.max(0.1, 1 + lH * rho);
        else if (i === 1 && j === 0) tau = Math.max(0.1, 1 + lA * rho);
        else if (i === 1 && j === 1) tau = Math.max(0.1, 1 - rho);
      }
      const joint = poissonPmf(lH, i) * poissonPmf(lA, j) * tau;
      const fh = curH + i;
      const fa = curA + j;
      if (fh > fa) pHome += joint;
      else if (fh === fa) pDraw += joint;
      else pAway += joint;
    }
  }
  const sum = Math.max(1e-8, pHome + pDraw + pAway);
  return { pHome: pHome / sum, pDraw: pDraw / sum, pAway: pAway / sum };
}

function enrichMarketFields(
  base: Omit<MarketAnalysis, 'impliedProbability' | 'expectedValue' | 'edgePointsPct' | 'selectionRankScore'>,
  projectedValue: number,
  lineValue: number | null,
  direction: 'OVER' | 'UNDER' | 'OUTCOME'
): MarketAnalysis {
  const realOdds = base.realDecimalOdds ?? null;
  const implied = realOdds != null && realOdds > 1 ? 1 / realOdds : null;
  const ev = realOdds != null && realOdds > 1 ? base.modelProbability * realOdds - 1 : null;
  const edgePts = implied != null ? (base.modelProbability - implied) * 100 : null;

  // Coherence check: Over picks must project >= line (unless strong verified EV); Under must project <= line
  let coherenceBonus = 0;
  if (lineValue != null) {
    if (direction === 'OVER') {
      const margin = projectedValue - lineValue;
      coherenceBonus = margin >= 0.35 ? 0.08 : margin >= 0 ? 0.03 : -0.25;
    } else if (direction === 'UNDER') {
      const margin = lineValue - projectedValue;
      coherenceBonus = margin >= 0.35 ? 0.08 : margin >= 0 ? 0.03 : -0.25;
    }
  }

  // Sharpness bonus: reward realistic 67%-82% lines over trivial 88%+ safety lines without odds
  const sweetSpot =
    base.modelProbability >= 0.67 && base.modelProbability <= 0.82
      ? 0.05
      : base.modelProbability > 0.86 && realOdds == null
        ? -0.07
        : 0;

  const evBonus =
    ev != null && realOdds != null && realOdds >= MIN_MARKET_ODDS && ev >= MIN_VALUE_BET_EV
      ? Math.min(0.28, 0.14 + ev * 0.5)
      : 0;
  const confBonus = base.confidence === 'Alta' ? 0.04 : base.confidence === 'Media' ? 0 : -0.35;
  const evidencePenalty = base.hasIndividualEvidence === false ? -1.0 : 0;

  return {
    ...base,
    impliedProbability: implied,
    expectedValue: ev,
    edgePointsPct: edgePts,
    selectionRankScore:
      base.modelProbability * 0.72 + coherenceBonus + sweetSpot + evBonus + confBonus + evidencePenalty
  };
}

function buildGoalTeamExpectation(
  teamHist: TeamHistoricalProfile | null | undefined,
  oppHist: TeamHistoricalProfile | null | undefined,
  isHomeTeam: boolean,
  recordSelf?: { wins: number; draws: number; losses: number } | null,
  recordOpp?: { wins: number; draws: number; losses: number } | null
): number | null {
  if (teamHist && teamHist.sampleSize > 0) {
    const overallFor = teamHist.avgGoalsFor;
    const recentFor = teamHist.last5AvgGoalsFor ?? overallFor;
    const venueFor = isHomeTeam
      ? teamHist.homeAvgGoalsFor ?? overallFor
      : teamHist.awayAvgGoalsFor ?? overallFor;
    const rawAttack = 0.35 * overallFor + 0.3 * recentFor + 0.35 * venueFor;

    if (oppHist && oppHist.sampleSize > 0) {
      const oppOverallAg = oppHist.avgGoalsAgainst;
      const oppRecentAg = oppHist.last5AvgGoalsAgainst ?? oppOverallAg;
      const oppVenueAg = isHomeTeam
        ? oppHist.awayAvgGoalsAgainst ?? oppOverallAg
        : oppHist.homeAvgGoalsAgainst ?? oppOverallAg;
      const oppConceded = 0.35 * oppOverallAg + 0.3 * oppRecentAg + 0.35 * oppVenueAg;
      // Blend individual attacking rate with opponent's actual defensive vulnerability
      return clamp(0.56 * rawAttack + 0.44 * oppConceded, 0.25, 4.2);
    }
    return clamp(rawAttack, 0.25, 4.2);
  }

  // If no historical schedule yet, check real W-D-L season records if available
  if (recordSelf && recordOpp) {
    const gSelf = Math.max(1, recordSelf.wins + recordSelf.draws + recordSelf.losses);
    const gOpp = Math.max(1, recordOpp.wins + recordOpp.draws + recordOpp.losses);
    const ppgSelf = (recordSelf.wins * 3 + recordSelf.draws) / gSelf;
    const ppgOpp = (recordOpp.wins * 3 + recordOpp.draws) / gOpp;
    const venueBoost = isHomeTeam ? 0.14 : -0.1;
    return clamp(1.22 + (ppgSelf - 1.35) * 0.42 + (1.35 - ppgOpp) * 0.26 + venueBoost, 0.45, 3.2);
  }

  return null;
}

export function analyzeMarkets(
  match: MatchSnapshot,
  homeHistory?: TeamHistoricalProfile | null,
  awayHistory?: TeamHistoricalProfile | null
): MarketAnalysis[] {
  const contextReport = evaluateMatchContext(match, homeHistory, awayHistory);
  const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;
  const compName = match.competition.name;
  const isLive = match.status === 'LIVE' || match.status === 'HALFTIME';
  const elapsed = isLive ? clamp(match.minute, 1, 120) : 0;
  const remaining = Math.max(2, 90 - elapsed);
  const firstHalfRemaining = isLive ? Math.max(0, 45 - elapsed) : 45;
  const markets: MarketAnalysis[] = [];

  const hg = match.homeScore ?? 0;
  const ag = match.awayScore ?? 0;
  const hShots = match.statsHome.shotsTotal ?? null;
  const aShots = match.statsAway.shotsTotal ?? null;
  const hSot = match.statsHome.shotsOnTarget ?? null;
  const aSot = match.statsAway.shotsOnTarget ?? null;
  const hCor = match.statsHome.cornersTotal ?? null;
  const aCor = match.statsAway.cornersTotal ?? null;
  const hPoss = match.statsHome.possessionPct ?? null;
  const aPoss = match.statsAway.possessionPct ?? null;
  const hReds = match.statsHome.redCards ?? 0;
  const aReds = match.statsAway.redCards ?? 0;
  const hXg = match.statsHome.expectedGoals ?? null;
  const aXg = match.statsAway.expectedGoals ?? null;

  // ============================================================================
  // 1. GOLES & RESULTADO (Análisis individual desde cero; sin promedios falsos)
  // ============================================================================
  const preMatchHomeGoals = buildGoalTeamExpectation(
    homeHistory,
    awayHistory,
    true,
    match.homeRecord,
    match.awayRecord
  );
  const preMatchAwayGoals = buildGoalTeamExpectation(
    awayHistory,
    homeHistory,
    false,
    match.awayRecord,
    match.homeRecord
  );
  const hasLiveGoalSignal =
    isLive &&
    elapsed >= 6 &&
    (hXg != null || aXg != null || (hSot != null && aSot != null) || (hShots != null && aShots != null));
  const hasGoalEvidence =
    (preMatchHomeGoals != null && preMatchAwayGoals != null) || hasLiveGoalSignal;

  if (hasGoalEvidence) {
    const koFactor = match.isKnockout && Math.abs(hg - ag) === 0 && elapsed < 70 ? 0.93 : 1.0;

    let liveRateH: number | null = null;
    let liveRateA: number | null = null;
    if (hasLiveGoalSignal) {
      const sigH =
        hXg ?? (hSot ?? 0) * 0.29 + Math.max(0, (hShots ?? 0) - (hSot ?? 0)) * 0.055;
      const sigA =
        aXg ?? (aSot ?? 0) * 0.29 + Math.max(0, (aShots ?? 0) - (aSot ?? 0)) * 0.055;
      // Blend actual score momentum slightly + red card/score state
      const scoreWeightH = hg * 0.22;
      const scoreWeightA = ag * 0.22;
      liveRateH = Math.max(0.15, ((sigH + scoreWeightH) / Math.max(8, elapsed)) * 90);
      liveRateA = Math.max(0.15, ((sigA + scoreWeightA) / Math.max(8, elapsed)) * 90);
      if (aReds > hReds) {
        liveRateH *= 1.22;
        liveRateA *= 0.82;
      } else if (hReds > aReds) {
        liveRateA *= 1.22;
        liveRateH *= 0.82;
      }
      if (elapsed >= 58 && hg < ag && ag - hg === 1) liveRateH *= 1.15;
      if (elapsed >= 58 && ag < hg && hg - ag === 1) liveRateA *= 1.15;
    }

    const wLive = isLive ? elapsed / (elapsed + 32) : 0;
    const rate90H =
      preMatchHomeGoals != null && liveRateH != null
        ? (1 - wLive) * preMatchHomeGoals + wLive * liveRateH
        : liveRateH ?? preMatchHomeGoals ?? 0;
    const rate90A =
      preMatchAwayGoals != null && liveRateA != null
        ? (1 - wLive) * preMatchAwayGoals + wLive * liveRateA
        : liveRateA ?? preMatchAwayGoals ?? 0;

    const expRemH = clamp(
      rate90H * (remaining / 90) * koFactor * contextReport.homeGoalMultiplier,
      0.04,
      4.5
    );
    const expRemA = clamp(
      rate90A * (remaining / 90) * koFactor * contextReport.awayGoalMultiplier,
      0.04,
      4.5
    );
    const expRemTotal = expRemH + expRemA;
    const projTotalGoals = hg + ag + expRemTotal;
    const projHomeGoals = hg + expRemH;
    const projAwayGoals = ag + expRemA;

    const minHistSample =
      homeHistory != null && awayHistory != null
        ? Math.min(homeHistory.sampleSize, awayHistory.sampleSize)
        : 0;
    const goalConf: ConfidenceLevel =
      (isLive && elapsed >= 18 && (hXg != null || hSot != null)) ||
      minHistSample >= 5
        ? 'Alta'
        : (isLive && elapsed >= 10 && hasLiveGoalSignal) ||
            (match.homeRecord != null && match.awayRecord != null) ||
            minHistSample >= 2
          ? 'Media'
          : 'Baja';

    const goalDrivers: string[] = [];
    if (homeHistory && awayHistory) {
      goalDrivers.push(
        `Histórico individual (${homeHistory.sampleSize}P/${awayHistory.sampleSize}P): ${match.homeShortName} ${fmt(homeHistory.avgGoalsFor)} GF / ${fmt(homeHistory.avgGoalsAgainst)} GC • ${match.awayShortName} ${fmt(awayHistory.avgGoalsFor)} GF / ${fmt(awayHistory.avgGoalsAgainst)} GC`
      );
      if (homeHistory.last5AvgGoalsFor != null && awayHistory.last5AvgGoalsFor != null) {
        goalDrivers.push(
          `Forma reciente (5P): ${fmt(homeHistory.last5AvgGoalsFor)} vs ${fmt(awayHistory.last5AvgGoalsFor)} goles/p`
        );
      }
    }
    if (match.homeFormSummary && match.awayFormSummary) {
      goalDrivers.push(`Balance liga: ${match.homeShortName} (${match.homeFormSummary}) vs ${match.awayShortName} (${match.awayFormSummary})`);
    }
    if (isLive) {
      goalDrivers.push(
        hXg != null && aXg != null
          ? `Marcador ${hg}-${ag} (${elapsed}') • xG real ${fmt(hXg)} vs ${fmt(aXg)}`
          : `Marcador ${hg}-${ag} (${elapsed}') • Remates a puerta ${hSot ?? '-'} vs ${aSot ?? '-'}`
      );
    }
    goalDrivers.push(`Proyección total del encuentro: ${fmt(projTotalGoals)} goles (${fmt(projHomeGoals)} - ${fmt(projAwayGoals)})`);

    const goalRisks: string[] = [];
    if (match.isKnockout && Math.abs(hg - ag) === 0) {
      goalRisks.push('Contexto eliminatorio empatado puede moderar riesgos ofensivos');
    }
    if (match.absencesNote) goalRisks.push(`Bajas reportadas: ${match.absencesNote}`);
    if (!isLive && !homeHistory) goalRisks.push('Sin historial reciente de 10P; estimación apoyada en récord de tabla');
    if (goalRisks.length === 0) goalRisks.push('Varianza de eficacia en definición frente a portería');

    // Total goals lines: 0.5, 1.5, 2.5, 3.5, 4.5
    const curGoals = hg + ag;
    for (const line of [0.5, 1.5, 2.5, 3.5, 4.5]) {
      const needed = Math.max(0, Math.ceil(line) - curGoals);
      if (needed === 0) continue; // already settled Over

      const pOver = clamp(poissonAtLeastK(expRemTotal, needed), 0.03, 0.94);
      const pUnder = clamp(1 - pOver, 0.03, 0.94);
      const realOverOdds =
        line === 1.5
          ? match.odds?.over15 ?? null
          : line === 2.5
            ? match.odds?.over25 ?? null
            : line === 3.5
              ? match.odds?.over35 ?? null
              : null;
      const realUnderOdds =
        line === 1.5
          ? match.odds?.under15 ?? null
          : line === 2.5
            ? match.odds?.under25 ?? null
            : line === 3.5
              ? match.odds?.under35 ?? null
              : null;

      if (projTotalGoals >= line - 0.15 || (realOverOdds != null && pOver > MIN_HIT_PROBABILITY)) {
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'GOALS',
              marketName: 'Más/Menos goles',
              selection: `Más de ${line}`,
              modelProbability: pOver,
              fairOdds: 1 / pOver,
              realDecimalOdds: realOverOdds,
              confidence: goalConf,
              methodology: 'Poisson ajustado por fuerza ofensiva/defensiva individual y xG/SOT',
              statisticalDrivers: goalDrivers,
              mainRisks: goalRisks,
              correlationGroup: 'GOALS_TOTAL',
              hasIndividualEvidence: true
            },
            projTotalGoals,
            line,
            'OVER'
          )
        );
      }

      if (line >= 1.5 && (projTotalGoals <= line + 0.15 || (realUnderOdds != null && pUnder > MIN_HIT_PROBABILITY))) {
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'GOALS',
              marketName: 'Más/Menos goles',
              selection: `Menos de ${line}`,
              modelProbability: pUnder,
              fairOdds: 1 / pUnder,
              realDecimalOdds: realUnderOdds,
              confidence: goalConf,
              methodology: 'Poisson ajustado por solidez defensiva y ritmo real',
              statisticalDrivers: goalDrivers,
              mainRisks: goalRisks,
              correlationGroup: 'GOALS_TOTAL',
              hasIndividualEvidence: true
            },
            projTotalGoals,
            line,
            'UNDER'
          )
        );
      }
    }

    // Team goals (Home & Away)
    for (const [sideLabel, curSideGoals, expSideRem, projSide, groupId] of [
      [match.homeShortName, hg, expRemH, projHomeGoals, 'HOME_GOALS'] as const,
      [match.awayShortName, ag, expRemA, projAwayGoals, 'AWAY_GOALS'] as const
    ]) {
      for (const line of [0.5, 1.5, 2.5]) {
        const needed = Math.max(0, Math.ceil(line) - curSideGoals);
        if (needed === 0) continue;
        const pOver = clamp(poissonAtLeastK(expSideRem, needed), 0.03, 0.94);
        const pUnder = clamp(1 - pOver, 0.03, 0.94);
        if (projSide >= line) {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'GOALS',
                marketName: `Goles ${sideLabel}`,
                selection: `Más de ${line}`,
                modelProbability: pOver,
                fairOdds: 1 / pOver,
                confidence: goalConf,
                methodology: 'Poisson ofensivo individual frente a defensa rival',
                statisticalDrivers: [
                  `Goles actuales ${sideLabel}: ${curSideGoals} • Proyección final: ${fmt(projSide)}`,
                  ...goalDrivers.slice(0, 2)
                ],
                mainRisks: goalRisks,
                correlationGroup: groupId,
                hasIndividualEvidence: true
              },
              projSide,
              line,
              'OVER'
            )
          );
        }
        if (line >= 1.5 && projSide <= line) {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'GOALS',
                marketName: `Goles ${sideLabel}`,
                selection: `Menos de ${line}`,
                modelProbability: pUnder,
                fairOdds: 1 / pUnder,
                confidence: goalConf,
                methodology: 'Poisson ofensivo individual frente a defensa rival',
                statisticalDrivers: [
                  `Goles actuales ${sideLabel}: ${curSideGoals} • Proyección final: ${fmt(projSide)}`,
                  ...goalDrivers.slice(0, 2)
                ],
                mainRisks: goalRisks,
                correlationGroup: groupId,
                hasIndividualEvidence: true
              },
              projSide,
              line,
              'UNDER'
            )
          );
        }
      }
    }

    // BTTS
    if (!(hg > 0 && ag > 0)) {
      const pHomeScores = hg > 0 ? 1 : 1 - Math.exp(-expRemH);
      const pAwayScores = ag > 0 ? 1 : 1 - Math.exp(-expRemA);
      const pBttsYes = clamp(pHomeScores * pAwayScores, 0.04, 0.92);
      const pBttsNo = clamp(1 - pBttsYes, 0.04, 0.92);

      markets.push(
        enrichMarketFields(
          {
            matchId: match.id,
            matchTitle,
            competitionName: compName,
            category: 'GOALS',
            marketName: 'Ambos equipos marcan (BTTS)',
            selection: 'Sí',
            modelProbability: pBttsYes,
            fairOdds: 1 / pBttsYes,
            realDecimalOdds: match.odds?.bttsYes ?? null,
            confidence: goalConf,
            methodology: 'Supervivencia independiente Poisson ataque vs defensa rival',
            statisticalDrivers: [
              `Prob. anotar ${match.homeShortName}: ${Math.round(pHomeScores * 100)}% • ${match.awayShortName}: ${Math.round(pAwayScores * 100)}%`,
              ...goalDrivers.slice(0, 1)
            ],
            mainRisks: ['Un gol temprano desequilibrante puede cerrar el partido tácticamente'],
            correlationGroup: 'BTTS',
            hasIndividualEvidence: true
          },
          projHomeGoals > 0.9 && projAwayGoals > 0.9 ? 1 : 0,
          null,
          'OUTCOME'
        )
      );

      markets.push(
        enrichMarketFields(
          {
            matchId: match.id,
            matchTitle,
            competitionName: compName,
            category: 'GOALS',
            marketName: 'Ambos equipos marcan (BTTS)',
            selection: 'No',
            modelProbability: pBttsNo,
            fairOdds: 1 / pBttsNo,
            realDecimalOdds: match.odds?.bttsNo ?? null,
            confidence: goalConf,
            methodology: 'Supervivencia independiente Poisson ataque vs defensa rival',
            statisticalDrivers: [
              `Prob. portería a cero: ${match.homeShortName} ${Math.round((1 - pAwayScores) * 100)}% • ${match.awayShortName} ${Math.round((1 - pHomeScores) * 100)}%`
            ],
            mainRisks: ['Un penalti o balón parado puede romper la portería a cero'],
            correlationGroup: 'BTTS',
            hasIndividualEvidence: true
          },
          projHomeGoals < 0.8 || projAwayGoals < 0.8 ? 1 : 0,
          null,
          'OUTCOME'
        )
      );
    }

    // First-half goals (only pre-match or during 1st half)
    if (!isLive || elapsed < 44) {
      const share1H = 0.44;
      const frac1H = isLive ? firstHalfRemaining / 45 : 1;
      const rem1HH = clamp(rate90H * share1H * frac1H, 0.03, 2.2);
      const rem1HA = clamp(rate90A * share1H * frac1H, 0.03, 2.2);
      const rem1HTotal = rem1HH + rem1HA;
      const proj1HTotal = curGoals + rem1HTotal;

      for (const line of [0.5, 1.5]) {
        const needed1H = Math.max(0, Math.ceil(line) - curGoals);
        if (needed1H === 0) continue;
        const pOver1H = clamp(poissonAtLeastK(rem1HTotal, needed1H), 0.04, 0.92);
        const pUnder1H = clamp(1 - pOver1H, 0.04, 0.92);
        if (proj1HTotal >= line) {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'GOALS',
                marketName: 'Goles 1er tiempo',
                selection: `Más de ${line} (1T)`,
                modelProbability: pOver1H,
                fairOdds: 1 / pOver1H,
                confidence: goalConf,
                methodology: 'Poisson segmentado de 1ra mitad (factor ritmo inicial 44%)',
                statisticalDrivers: [`Proyección 1er tiempo: ${fmt(proj1HTotal)} goles`],
                mainRisks: ['Arranque conservador de estudio en los primeros 20 minutos'],
                correlationGroup: 'GOALS_1H',
                hasIndividualEvidence: true
              },
              proj1HTotal,
              line,
              'OVER'
            )
          );
        } else {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'GOALS',
                marketName: 'Goles 1er tiempo',
                selection: `Menos de ${line} (1T)`,
                modelProbability: pUnder1H,
                fairOdds: 1 / pUnder1H,
                confidence: goalConf,
                methodology: 'Poisson segmentado de 1ra mitad (factor ritmo inicial 44%)',
                statisticalDrivers: [`Proyección 1er tiempo: ${fmt(proj1HTotal)} goles`],
                mainRisks: ['Gol temprano por error defensivo o transición rápida'],
                correlationGroup: 'GOALS_1H',
                hasIndividualEvidence: true
              },
              proj1HTotal,
              line,
              'UNDER'
            )
          );
        }
      }

      if (hg === 0 && rem1HH >= 0.45) {
        const pH1T = clamp(1 - Math.exp(-rem1HH), 0.05, 0.9);
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'GOALS',
              marketName: `Gol ${match.homeShortName} (1T)`,
              selection: 'Más de 0.5 (1T)',
              modelProbability: pH1T,
              fairOdds: 1 / pH1T,
              confidence: goalConf,
              methodology: 'Poisson 1er tiempo por equipo',
              statisticalDrivers: [`Gol esperado Local en 1T: ${fmt(rem1HH)}`],
              mainRisks: ['Planteamiento defensivo visitante en el primer acto'],
              correlationGroup: 'HOME_GOALS_1H',
              hasIndividualEvidence: true
            },
            rem1HH,
            0.5,
            'OVER'
          )
        );
      }
      if (ag === 0 && rem1HA >= 0.45) {
        const pA1T = clamp(1 - Math.exp(-rem1HA), 0.05, 0.9);
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'GOALS',
              marketName: `Gol ${match.awayShortName} (1T)`,
              selection: 'Más de 0.5 (1T)',
              modelProbability: pA1T,
              fairOdds: 1 / pA1T,
              confidence: goalConf,
              methodology: 'Poisson 1er tiempo por equipo',
              statisticalDrivers: [`Gol esperado Visitante en 1T: ${fmt(rem1HA)}`],
              mainRisks: ['Control territorial inicial del equipo local'],
              correlationGroup: 'AWAY_GOALS_1H',
              hasIndividualEvidence: true
            },
            rem1HA,
            0.5,
            'OVER'
          )
        );
      }
    }

    // Match Result: 1X2, 1X, X2, Draw No Bet (DNB)
    const { pHome, pDraw, pAway } = computeDixonColes1x2(hg, ag, expRemH, expRemA);
    const outcomeDrivers = [
      `Modelo Dixon-Coles → 1: ${Math.round(pHome * 100)}% • X: ${Math.round(pDraw * 100)}% • 2: ${Math.round(pAway * 100)}%`,
      ...goalDrivers.slice(0, 1)
    ];

    markets.push(
      enrichMarketFields(
        {
          matchId: match.id,
          matchTitle,
          competitionName: compName,
          category: 'OTHER',
          marketName: 'Resultado del partido (1X2)',
          selection: `${match.homeShortName} (1)`,
          modelProbability: pHome,
          fairOdds: 1 / Math.max(0.02, pHome),
          realDecimalOdds: match.odds?.homeWin ?? null,
          confidence: goalConf,
          methodology: 'Matriz Poisson-Dixon-Coles (0..8 goles)',
          statisticalDrivers: outcomeDrivers,
          mainRisks: ['Empate tardío o falta de contundencia en el área'],
          correlationGroup: 'HOME_OUTCOME',
          hasIndividualEvidence: true
        },
        pHome,
        null,
        'OUTCOME'
      ),
      enrichMarketFields(
        {
          matchId: match.id,
          matchTitle,
          competitionName: compName,
          category: 'OTHER',
          marketName: 'Resultado del partido (1X2)',
          selection: 'Empate (X)',
          modelProbability: pDraw,
          fairOdds: 1 / Math.max(0.02, pDraw),
          realDecimalOdds: match.odds?.draw ?? null,
          confidence: goalConf,
          methodology: 'Matriz Poisson-Dixon-Coles (0..8 goles)',
          statisticalDrivers: outcomeDrivers,
          mainRisks: ['Desequilibrio individual en tramo final'],
          correlationGroup: 'DRAW_OUTCOME',
          hasIndividualEvidence: true
        },
        pDraw,
        null,
        'OUTCOME'
      ),
      enrichMarketFields(
        {
          matchId: match.id,
          matchTitle,
          competitionName: compName,
          category: 'OTHER',
          marketName: 'Resultado del partido (1X2)',
          selection: `${match.awayShortName} (2)`,
          modelProbability: pAway,
          fairOdds: 1 / Math.max(0.02, pAway),
          realDecimalOdds: match.odds?.awayWin ?? null,
          confidence: goalConf,
          methodology: 'Matriz Poisson-Dixon-Coles (0..8 goles)',
          statisticalDrivers: outcomeDrivers,
          mainRisks: ['Empuje local y factor estadio'],
          correlationGroup: 'AWAY_OUTCOME',
          hasIndividualEvidence: true
        },
        pAway,
        null,
        'OUTCOME'
      )
    );

    const sparseCupSample = !isLive && minHistSample > 0 && minHistSample < 5;
    const bookieFavorsAway = (match.odds?.awayWin ?? 99) < 1.85;
    const bookieFavorsHome = (match.odds?.homeWin ?? 99) < 1.85;
    const pDnbHome = clamp(pHome / Math.max(1e-6, pHome + pAway), 0.04, 0.94);
    const pDnbAway = clamp(pAway / Math.max(1e-6, pHome + pAway), 0.04, 0.94);
    if (pHome - pAway >= 0.08 && !(sparseCupSample && bookieFavorsAway)) {
      markets.push(
        enrichMarketFields(
          {
            matchId: match.id,
            matchTitle,
            competitionName: compName,
            category: 'OTHER',
            marketName: 'Empate no apuesta (DNB)',
            selection: `${match.homeShortName} (DNB)`,
            modelProbability: pDnbHome,
            fairOdds: 1 / pDnbHome,
            confidence: goalConf,
            methodology: 'Probabilidad condicional sin empate P(1)/(P(1)+P(2))',
            statisticalDrivers: outcomeDrivers,
            mainRisks: ['Empate devuelve la apuesta; derrota visitante anula el pick'],
            correlationGroup: 'HOME_OUTCOME',
            hasIndividualEvidence: true
          },
          pDnbHome,
          null,
          'OUTCOME'
        )
      );
    }
    if (pAway - pHome >= 0.08 && !(sparseCupSample && bookieFavorsHome)) {
      markets.push(
        enrichMarketFields(
          {
            matchId: match.id,
            matchTitle,
            competitionName: compName,
            category: 'OTHER',
            marketName: 'Empate no apuesta (DNB)',
            selection: `${match.awayShortName} (DNB)`,
            modelProbability: pDnbAway,
            fairOdds: 1 / pDnbAway,
            confidence: goalConf,
            methodology: 'Probabilidad condicional sin empate P(2)/(P(1)+P(2))',
            statisticalDrivers: outcomeDrivers,
            mainRisks: ['Empate devuelve la apuesta; reacción local anula el pick'],
            correlationGroup: 'AWAY_OUTCOME',
            hasIndividualEvidence: true
          },
          pDnbAway,
          null,
          'OUTCOME'
        )
      );
    }

    // Only emit Double Chance when actual dominance differential exists (prevents generic 1X on even teams)
    const p1X = clamp(pHome + pDraw, 0.05, 0.94);
    const pX2 = clamp(pDraw + pAway, 0.05, 0.94);
    if (pHome - pAway >= 0.14 && !(sparseCupSample && bookieFavorsAway)) {
      markets.push(
        enrichMarketFields(
          {
            matchId: match.id,
            matchTitle,
            competitionName: compName,
            category: 'OTHER',
            marketName: 'Doble oportunidad',
            selection: `1X (${match.homeShortName} o Empate)`,
            modelProbability: p1X,
            fairOdds: 1 / p1X,
            confidence: goalConf,
            methodology: 'Suma matriz Dixon-Coles P(Local)+P(Empate) con superioridad local verificada',
            statisticalDrivers: outcomeDrivers,
            mainRisks: ['Victoria visitante por efectividad en contragolpes'],
            correlationGroup: 'HOME_OUTCOME',
            hasIndividualEvidence: true
          },
          p1X,
          null,
          'OUTCOME'
        )
      );
    }
    if (pAway - pHome >= 0.14 && !(sparseCupSample && bookieFavorsHome)) {
      markets.push(
        enrichMarketFields(
          {
            matchId: match.id,
            matchTitle,
            competitionName: compName,
            category: 'OTHER',
            marketName: 'Doble oportunidad',
            selection: `X2 (Empate o ${match.awayShortName})`,
            modelProbability: pX2,
            fairOdds: 1 / pX2,
            confidence: goalConf,
            methodology: 'Suma matriz Dixon-Coles P(Empate)+P(Visitante) con superioridad visitante verificada',
            statisticalDrivers: outcomeDrivers,
            mainRisks: ['Remontada local por balón parado o expulsión'],
            correlationGroup: 'AWAY_OUTCOME',
            hasIndividualEvidence: true
          },
          pX2,
          null,
          'OUTCOME'
        )
      );
    }
  }

  // ============================================================================
  // 2. CÓRNERS (Binomial Negativa / Gamma-Poisson; NUNCA valores fijos de liga)
  // ============================================================================
  const hasLiveCorners = isLive && elapsed >= 6 && hCor != null && aCor != null;
  const hasHistCorners = homeHistory?.avgCorners != null && awayHistory?.avgCorners != null;

  if (hasLiveCorners || hasHistCorners) {
    const curCorH = hCor ?? 0;
    const curCorA = aCor ?? 0;
    const curCorTotal = curCorH + curCorA;

    const histHCor = homeHistory?.avgCorners ?? null;
    const histACor = awayHistory?.avgCorners ?? null;
    const wCorLive = hasLiveCorners ? (hasHistCorners ? elapsed / (elapsed + 26) : 1) : 0;

    // Score-state urgency for corners (trailing side pushes wide)
    const urgH = isLive && elapsed >= 55 && hg < ag && ag - hg <= 2 ? 1.16 : 1.0;
    const urgA = isLive && elapsed >= 55 && ag < hg && hg - ag <= 2 ? 1.16 : 1.0;
    const liveHCor90 = hasLiveCorners ? ((curCorH + 0.15) / elapsed) * 90 * urgH : 0;
    const liveACor90 = hasLiveCorners ? ((curCorA + 0.15) / elapsed) * 90 * urgA : 0;

    const rateH90 =
      histHCor != null && hasLiveCorners
        ? (1 - wCorLive) * histHCor + wCorLive * liveHCor90
        : hasLiveCorners
          ? liveHCor90
          : histHCor ?? 0;
    const rateA90 =
      histACor != null && hasLiveCorners
        ? (1 - wCorLive) * histACor + wCorLive * liveACor90
        : hasLiveCorners
          ? liveACor90
          : histACor ?? 0;

    const expRemCorH = rateH90 * (remaining / 90) * contextReport.cornersMultiplier;
    const expRemCorA = rateA90 * (remaining / 90) * contextReport.cornersMultiplier;
    const expRemCorTotal = Math.max(0.1, expRemCorH + expRemCorA);
    const projCorTotal = curCorTotal + expRemCorTotal;
    const projCorH = curCorH + expRemCorH;
    const projCorA = curCorA + expRemCorA;

    const cornerConf: ConfidenceLevel =
      (hasLiveCorners && elapsed >= 20) || (hasHistCorners && !isLive)
        ? 'Alta'
        : (hasLiveCorners && elapsed >= 10) || hasHistCorners
          ? 'Media'
          : 'Baja';

    const cornerDrivers = [
      hasLiveCorners
        ? `Córners en vivo: ${curCorH} ${match.homeShortName} / ${curCorA} ${match.awayShortName} (${elapsed}')`
        : `Promedio histórico de córners: ${fmt(histHCor ?? 0)} vs ${fmt(histACor ?? 0)}`,
      `Proyección Gamma-Poisson: ${fmt(projCorTotal)} córners totales (${fmt(projCorH)} - ${fmt(projCorA)})`
    ];
    if (hPoss != null && aPoss != null) {
      cornerDrivers.push(`Posesión territorial: ${hPoss}% vs ${aPoss}%`);
    }
    const cornerRisks = [
      'Ventaja amplia en el marcador reduce la presión por bandas',
      'Alta sobredispersión natural en rachas de saques de esquina'
    ];

    for (const line of [5.5, 6.5, 7.5, 8.5, 9.5, 10.5, 11.5, 12.5]) {
      const needed = Math.max(0, Math.ceil(line) - curCorTotal);
      if (needed === 0) continue;
      const pOver = clamp(negBinAtLeastK(expRemCorTotal, 0.14, needed), 0.03, 0.94);
      const pUnder = clamp(1 - pOver, 0.03, 0.94);
      const realOverOdds = line === 9.5 ? match.odds?.cornersOver95 ?? null : null;
      const realUnderOdds = line === 9.5 ? match.odds?.cornersUnder95 ?? null : null;

      if (projCorTotal >= line - 0.1 || (realOverOdds != null && pOver > MIN_HIT_PROBABILITY)) {
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'CORNERS',
              marketName: 'Total de córners',
              selection: `Más de ${line}`,
              modelProbability: pOver,
              fairOdds: 1 / pOver,
              realDecimalOdds: realOverOdds,
              confidence: cornerConf,
              methodology: `Binomial Negativa de córners (proyección=${fmt(projCorTotal)}, k=0.14)`,
              statisticalDrivers: cornerDrivers,
              mainRisks: cornerRisks,
              correlationGroup: 'CORNERS_TOTAL',
              hasIndividualEvidence: true
            },
            projCorTotal,
            line,
            'OVER'
          )
        );
      }

      if (projCorTotal <= line + 0.1 || (realUnderOdds != null && pUnder > MIN_HIT_PROBABILITY)) {
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'CORNERS',
              marketName: 'Total de córners',
              selection: `Menos de ${line}`,
              modelProbability: pUnder,
              fairOdds: 1 / pUnder,
              realDecimalOdds: realUnderOdds,
              confidence: cornerConf,
              methodology: `Binomial Negativa de córners (proyección=${fmt(projCorTotal)}, k=0.14)`,
              statisticalDrivers: cornerDrivers,
              mainRisks: cornerRisks,
              correlationGroup: 'CORNERS_TOTAL',
              hasIndividualEvidence: true
            },
            projCorTotal,
            line,
            'UNDER'
          )
        );
      }
    }

    // Corners by team
    for (const [label, curT, expRemT, projT, lines, grp] of [
      [match.homeShortName, curCorH, expRemCorH, projCorH, [3.5, 4.5, 5.5, 6.5], 'HOME_CORNERS'] as const,
      [match.awayShortName, curCorA, expRemCorA, projCorA, [2.5, 3.5, 4.5, 5.5], 'AWAY_CORNERS'] as const
    ]) {
      for (const line of lines) {
        const needed = Math.max(0, Math.ceil(line) - curT);
        if (needed === 0) continue;
        const pOver = clamp(negBinAtLeastK(Math.max(0.05, expRemT), 0.15, needed), 0.04, 0.94);
        const pUnder = clamp(1 - pOver, 0.04, 0.94);
        if (projT >= line) {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'CORNERS',
                marketName: `Córners ${label}`,
                selection: `Más de ${line}`,
                modelProbability: pOver,
                fairOdds: 1 / pOver,
                confidence: cornerConf,
                methodology: 'Binomial Negativa por equipo',
                statisticalDrivers: [
                  `Córners ${label}: ${curT} actual • Proyección: ${fmt(projT)}`
                ],
                mainRisks: cornerRisks,
                correlationGroup: grp,
                hasIndividualEvidence: true
              },
              projT,
              line,
              'OVER'
            )
          );
        } else {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'CORNERS',
                marketName: `Córners ${label}`,
                selection: `Menos de ${line}`,
                modelProbability: pUnder,
                fairOdds: 1 / pUnder,
                confidence: cornerConf,
                methodology: 'Binomial Negativa por equipo',
                statisticalDrivers: [
                  `Córners ${label}: ${curT} actual • Proyección: ${fmt(projT)}`
                ],
                mainRisks: cornerRisks,
                correlationGroup: grp,
                hasIndividualEvidence: true
              },
              projT,
              line,
              'UNDER'
            )
          );
        }
      }
    }

    // First-half corners
    if (!isLive || elapsed < 44) {
      const cur1H =
        (match.statsHome.cornersFirstHalf ?? (elapsed <= 45 ? curCorH : 0)) +
        (match.statsAway.cornersFirstHalf ?? (elapsed <= 45 ? curCorA : 0));
      const h1Rate = homeHistory?.avgCornersFirstHalf ?? rateH90 * 0.46;
      const a1Rate = awayHistory?.avgCornersFirstHalf ?? rateA90 * 0.46;
      const expRem1HC = isLive
        ? Math.max(0.08, (cur1H / Math.max(6, elapsed)) * firstHalfRemaining)
        : h1Rate + a1Rate;
      const proj1HC = cur1H + expRem1HC;
      for (const line of [3.5, 4.5, 5.5]) {
        const needed = Math.max(0, Math.ceil(line) - cur1H);
        if (needed === 0) continue;
        const pOver = clamp(negBinAtLeastK(expRem1HC, 0.14, needed), 0.04, 0.93);
        const pUnder = clamp(1 - pOver, 0.04, 0.93);
        if (proj1HC >= line) {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'CORNERS',
                marketName: 'Córners 1er tiempo',
                selection: `Más de ${line} (1T)`,
                modelProbability: pOver,
                fairOdds: 1 / pOver,
                confidence: cornerConf,
                methodology: 'Binomial Negativa segmentada 1er tiempo',
                statisticalDrivers: [`Córners 1T actuales: ${cur1H} • Proyección 1T: ${fmt(proj1HC)}`],
                mainRisks: cornerRisks,
                correlationGroup: 'CORNERS_1H',
                hasIndividualEvidence: true
              },
              proj1HC,
              line,
              'OVER'
            )
          );
        } else {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'CORNERS',
                marketName: 'Córners 1er tiempo',
                selection: `Menos de ${line} (1T)`,
                modelProbability: pUnder,
                fairOdds: 1 / pUnder,
                confidence: cornerConf,
                methodology: 'Binomial Negativa segmentada 1er tiempo',
                statisticalDrivers: [`Córners 1T actuales: ${cur1H} • Proyección 1T: ${fmt(proj1HC)}`],
                mainRisks: cornerRisks,
                correlationGroup: 'CORNERS_1H',
                hasIndividualEvidence: true
              },
              proj1HC,
              line,
              'UNDER'
            )
          );
        }
      }
    }
  }

  // ============================================================================
  // 3. REMATES TOTALES Y A PUERTA (Binomial Negativa; sin líneas predeterminadas)
  // ============================================================================
  const hasLiveShots = isLive && elapsed >= 6 && hShots != null && aShots != null;
  const hasHistShots = homeHistory?.avgShots != null && awayHistory?.avgShots != null;

  if (hasLiveShots || hasHistShots) {
    const curSH = hShots ?? 0;
    const curSA = aShots ?? 0;
    const curSTotal = curSH + curSA;

    const histSH = homeHistory?.avgShots ?? null;
    const histSA = awayHistory?.avgShots ?? null;
    const wSLive = hasLiveShots ? (hasHistShots ? elapsed / (elapsed + 24) : 1) : 0;

    const rateSH90 =
      histSH != null && hasLiveShots
        ? (1 - wSLive) * histSH + wSLive * ((curSH / elapsed) * 90)
        : hasLiveShots
          ? (curSH / elapsed) * 90
          : histSH ?? 0;
    const rateSA90 =
      histSA != null && hasLiveShots
        ? (1 - wSLive) * histSA + wSLive * ((curSA / elapsed) * 90)
        : hasLiveShots
          ? (curSA / elapsed) * 90
          : histSA ?? 0;

    const expRemSH = Math.max(0.2, rateSH90 * (remaining / 90) * contextReport.shotsMultiplier);
    const expRemSA = Math.max(0.2, rateSA90 * (remaining / 90) * contextReport.shotsMultiplier);
    const expRemSTotal = expRemSH + expRemSA;
    const projSTotal = curSTotal + expRemSTotal;
    const projSH = curSH + expRemSH;
    const projSA = curSA + expRemSA;

    const shotsConf: ConfidenceLevel =
      (hasLiveShots && elapsed >= 16) || (hasHistShots && !isLive)
        ? 'Alta'
        : (hasLiveShots && elapsed >= 8) || hasHistShots
          ? 'Media'
          : 'Baja';
    const shotDrivers = [
      hasLiveShots
        ? `Remates reales en vivo: ${curSH} ${match.homeShortName} / ${curSA} ${match.awayShortName} (${elapsed}')`
        : `Promedio histórico de remates: ${fmt(histSH ?? 0)} vs ${fmt(histSA ?? 0)}`,
      `Proyección final de volumen ofensivo: ${fmt(projSTotal)} remates`
    ];
    const shotRisks = ['Bloque defensivo bajo si el favorito toma ventaja cómoda'];

    for (const line of [16.5, 18.5, 20.5, 22.5, 24.5, 26.5, 28.5]) {
      const needed = Math.max(0, Math.ceil(line) - curSTotal);
      if (needed === 0) continue;
      const pOver = clamp(negBinAtLeastK(expRemSTotal, 0.09, needed), 0.03, 0.94);
      const pUnder = clamp(1 - pOver, 0.03, 0.94);
      if (projSTotal >= line) {
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'SHOTS',
              marketName: 'Remates totales',
              selection: `Más de ${line}`,
              modelProbability: pOver,
              fairOdds: 1 / pOver,
              confidence: shotsConf,
              methodology: `Binomial Negativa de volumen ofensivo (proyección=${fmt(projSTotal)})`,
              statisticalDrivers: shotDrivers,
              mainRisks: shotRisks,
              correlationGroup: 'SHOTS_TOTAL',
              hasIndividualEvidence: true
            },
            projSTotal,
            line,
            'OVER'
          )
        );
      } else {
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'SHOTS',
              marketName: 'Remates totales',
              selection: `Menos de ${line}`,
              modelProbability: pUnder,
              fairOdds: 1 / pUnder,
              confidence: shotsConf,
              methodology: `Binomial Negativa de volumen ofensivo (proyección=${fmt(projSTotal)})`,
              statisticalDrivers: shotDrivers,
              mainRisks: shotRisks,
              correlationGroup: 'SHOTS_TOTAL',
              hasIndividualEvidence: true
            },
            projSTotal,
            line,
            'UNDER'
          )
        );
      }
    }

    for (const [label, curT, expRemT, projT, lines, grp] of [
      [match.homeShortName, curSH, expRemSH, projSH, [8.5, 10.5, 12.5, 14.5], 'HOME_SHOTS'] as const,
      [match.awayShortName, curSA, expRemSA, projSA, [6.5, 8.5, 10.5, 12.5], 'AWAY_SHOTS'] as const
    ]) {
      for (const line of lines) {
        const needed = Math.max(0, Math.ceil(line) - curT);
        if (needed === 0) continue;
        const pOver = clamp(negBinAtLeastK(expRemT, 0.1, needed), 0.04, 0.94);
        const pUnder = clamp(1 - pOver, 0.04, 0.94);
        if (projT >= line) {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'SHOTS',
                marketName: `Remates ${label}`,
                selection: `Más de ${line}`,
                modelProbability: pOver,
                fairOdds: 1 / pOver,
                confidence: shotsConf,
                methodology: 'Binomial Negativa de remates por equipo',
                statisticalDrivers: [`Remates ${label}: ${curT} actual • Proyección: ${fmt(projT)}`],
                mainRisks: shotRisks,
                correlationGroup: grp,
                hasIndividualEvidence: true
              },
              projT,
              line,
              'OVER'
            )
          );
        } else {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'SHOTS',
                marketName: `Remates ${label}`,
                selection: `Menos de ${line}`,
                modelProbability: pUnder,
                fairOdds: 1 / pUnder,
                confidence: shotsConf,
                methodology: 'Binomial Negativa de remates por equipo',
                statisticalDrivers: [`Remates ${label}: ${curT} actual • Proyección: ${fmt(projT)}`],
                mainRisks: shotRisks,
                correlationGroup: grp,
                hasIndividualEvidence: true
              },
              projT,
              line,
              'UNDER'
            )
          );
        }
      }
    }
  }

  const hasLiveSot = isLive && elapsed >= 6 && hSot != null && aSot != null;
  const hasHistSot = homeHistory?.avgShotsOnTarget != null && awayHistory?.avgShotsOnTarget != null;

  if (hasLiveSot || hasHistSot) {
    const curSotH = hSot ?? 0;
    const curSotA = aSot ?? 0;
    const curSotTotal = curSotH + curSotA;
    const histSotH = homeHistory?.avgShotsOnTarget ?? null;
    const histSotA = awayHistory?.avgShotsOnTarget ?? null;
    const wSot = hasLiveSot ? (hasHistSot ? elapsed / (elapsed + 24) : 1) : 0;

    const rateSotH90 =
      histSotH != null && hasLiveSot
        ? (1 - wSot) * histSotH + wSot * ((curSotH / elapsed) * 90)
        : hasLiveSot
          ? (curSotH / elapsed) * 90
          : histSotH ?? 0;
    const rateSotA90 =
      histSotA != null && hasLiveSot
        ? (1 - wSot) * histSotA + wSot * ((curSotA / elapsed) * 90)
        : hasLiveSot
          ? (curSotA / elapsed) * 90
          : histSotA ?? 0;

    const expRemSotH = Math.max(0.1, rateSotH90 * (remaining / 90) * contextReport.shotsMultiplier);
    const expRemSotA = Math.max(0.1, rateSotA90 * (remaining / 90) * contextReport.shotsMultiplier);
    const expRemSotTotal = expRemSotH + expRemSotA;
    const projSotTotal = curSotTotal + expRemSotTotal;
    const projSotH = curSotH + expRemSotH;
    const projSotA = curSotA + expRemSotA;

    const sotConf: ConfidenceLevel =
      (hasLiveSot && elapsed >= 16) || (hasHistSot && !isLive)
        ? 'Alta'
        : (hasLiveSot && elapsed >= 8) || hasHistSot
          ? 'Media'
          : 'Baja';

    for (const line of [5.5, 6.5, 7.5, 8.5, 9.5, 10.5, 11.5]) {
      const needed = Math.max(0, Math.ceil(line) - curSotTotal);
      if (needed === 0) continue;
      const pOver = clamp(negBinAtLeastK(expRemSotTotal, 0.11, needed), 0.04, 0.94);
      const pUnder = clamp(1 - pOver, 0.04, 0.94);
      if (projSotTotal >= line) {
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'SHOTS',
              marketName: 'Remates a puerta',
              selection: `Más de ${line}`,
              modelProbability: pOver,
              fairOdds: 1 / pOver,
              confidence: sotConf,
              methodology: `Binomial Negativa de remates entre los tres palos (proy=${fmt(projSotTotal)})`,
              statisticalDrivers: [
                `A puerta actuales: ${curSotH} Local / ${curSotA} Visitante`,
                `Proyección final: ${fmt(projSotTotal)} a puerta`
              ],
              mainRisks: ['Baja eficacia de puntería o remates bloqueados en bloque medio'],
              correlationGroup: 'SOT_TOTAL',
              hasIndividualEvidence: true
            },
            projSotTotal,
            line,
            'OVER'
          )
        );
      } else {
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'SHOTS',
              marketName: 'Remates a puerta',
              selection: `Menos de ${line}`,
              modelProbability: pUnder,
              fairOdds: 1 / pUnder,
              confidence: sotConf,
              methodology: `Binomial Negativa de remates entre los tres palos (proy=${fmt(projSotTotal)})`,
              statisticalDrivers: [
                `A puerta actuales: ${curSotH} Local / ${curSotA} Visitante`,
                `Proyección final: ${fmt(projSotTotal)} a puerta`
              ],
              mainRisks: ['Cambios ofensivos en el último tercio'],
              correlationGroup: 'SOT_TOTAL',
              hasIndividualEvidence: true
            },
            projSotTotal,
            line,
            'UNDER'
          )
        );
      }
    }

    for (const [label, curT, expRemT, projT, grp] of [
      [match.homeShortName, curSotH, expRemSotH, projSotH, 'HOME_SOT'] as const,
      [match.awayShortName, curSotA, expRemSotA, projSotA, 'AWAY_SOT'] as const
    ]) {
      for (const line of [2.5, 3.5, 4.5, 5.5]) {
        const needed = Math.max(0, Math.ceil(line) - curT);
        if (needed === 0) continue;
        const pOver = clamp(negBinAtLeastK(expRemT, 0.12, needed), 0.04, 0.93);
        const pUnder = clamp(1 - pOver, 0.04, 0.93);
        if (projT >= line) {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'SHOTS',
                marketName: `Remates a puerta ${label}`,
                selection: `Más de ${line}`,
                modelProbability: pOver,
                fairOdds: 1 / pOver,
                confidence: sotConf,
                methodology: 'Binomial Negativa de precisión a puerta por equipo',
                statisticalDrivers: [`A puerta ${label}: ${curT} • Proyección: ${fmt(projT)}`],
                mainRisks: ['Rotación o repliegue tras adelantarse'],
                correlationGroup: grp,
                hasIndividualEvidence: true
              },
              projT,
              line,
              'OVER'
            )
          );
        } else {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'SHOTS',
                marketName: `Remates a puerta ${label}`,
                selection: `Menos de ${line}`,
                modelProbability: pUnder,
                fairOdds: 1 / pUnder,
                confidence: sotConf,
                methodology: 'Binomial Negativa de precisión a puerta por equipo',
                statisticalDrivers: [`A puerta ${label}: ${curT} • Proyección: ${fmt(projT)}`],
                mainRisks: ['Aumento de disparos lejanos por urgencia de marcador'],
                correlationGroup: grp,
                hasIndividualEvidence: true
              },
              projT,
              line,
              'UNDER'
            )
          );
        }
      }
    }
  }

  // ============================================================================
  // 4. TARJETAS & DISCIPLINA (Faltas reales + Árbitro + Tensión marcador)
  // ============================================================================
  const hasLiveCardStats =
    isLive &&
    elapsed >= 10 &&
    match.statsHome.yellowCards != null &&
    match.statsAway.yellowCards != null &&
    match.statsHome.fouls != null &&
    match.statsAway.fouls != null;
  const hasHistCardStats = homeHistory?.avgCards != null && awayHistory?.avgCards != null;

  if (hasLiveCardStats || hasHistCardStats) {
    const hY = match.statsHome.yellowCards ?? 0;
    const aY = match.statsAway.yellowCards ?? 0;
    const hR = match.statsHome.redCards ?? 0;
    const aR = match.statsAway.redCards ?? 0;
    const curCardsH = hY + hR;
    const curCardsA = aY + aR;
    const curCards = curCardsH + curCardsA;
    const foulsH = match.statsHome.fouls ?? 0;
    const foulsA = match.statsAway.fouls ?? 0;

    const tightnessBonus = Math.abs(hg - ag) <= 1 ? 1.15 : 0.84;
    const koCardBonus = match.isKnockout ? 1.1 : 1.0;
    const refMult =
      match.referee?.avgCardsPerMatch != null
        ? clamp(match.referee.avgCardsPerMatch / 4.2, 0.75, 1.35)
        : 1.0;

    const liveRateH90 = hasLiveCardStats
      ? (((curCardsH * 0.55 + 0.45 * (foulsH * 0.14 * refMult)) / elapsed) * 90 * tightnessBonus * koCardBonus)
      : 0;
    const liveRateA90 = hasLiveCardStats
      ? (((curCardsA * 0.55 + 0.45 * (foulsA * 0.14 * refMult)) / elapsed) * 90 * tightnessBonus * koCardBonus)
      : 0;

    const wCards = hasLiveCardStats ? (hasHistCardStats ? elapsed / (elapsed + 25) : 1) : 0;
    const rateCH90 =
      homeHistory?.avgCards != null && hasLiveCardStats
        ? (1 - wCards) * homeHistory.avgCards + wCards * liveRateH90
        : hasLiveCardStats
          ? liveRateH90
          : homeHistory?.avgCards ?? 0;
    const rateCA90 =
      awayHistory?.avgCards != null && hasLiveCardStats
        ? (1 - wCards) * awayHistory.avgCards + wCards * liveRateA90
        : hasLiveCardStats
          ? liveRateA90
          : awayHistory?.avgCards ?? 0;

    const expRemCH = Math.max(0.08, rateCH90 * (remaining / 90) * contextReport.cardsMultiplier);
    const expRemCA = Math.max(0.08, rateCA90 * (remaining / 90) * contextReport.cardsMultiplier);
    const expRemCTotal = expRemCH + expRemCA;
    const projCTotal = curCards + expRemCTotal;
    const projCH = curCardsH + expRemCH;
    const projCA = curCardsA + expRemCA;

    const cardsConf: ConfidenceLevel =
      (hasLiveCardStats && elapsed >= 20) || (hasHistCardStats && !isLive)
        ? 'Alta'
        : hasLiveCardStats || hasHistCardStats
          ? 'Media'
          : 'Baja';

    const cardDrivers = [
      hasLiveCardStats
        ? `Tarjetas ${curCards} (${hY + aY}A/${hR + aR}R) • Faltas ${foulsH}-${foulsA} (${elapsed}')`
        : `Promedio disciplinario histórico: ${fmt(homeHistory?.avgCards ?? 0)} + ${fmt(awayHistory?.avgCards ?? 0)}`,
      `Proyección disciplinaria: ${fmt(projCTotal)} tarjetas${match.referee ? ` • Árbitro: ${match.referee.name}` : ''}`
    ];
    const cardRisks = ['Criterio arbitral permisivo o resolución temprana del marcador'];

    for (const line of [2.5, 3.5, 4.5, 5.5, 6.5, 7.5, 8.5]) {
      const needed = Math.max(0, Math.ceil(line) - curCards);
      if (needed === 0) continue;
      const pOver = clamp(negBinAtLeastK(expRemCTotal, 0.16, needed), 0.04, 0.94);
      const pUnder = clamp(1 - pOver, 0.04, 0.94);
      if (projCTotal >= line) {
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'CARDS',
              marketName: 'Total de tarjetas',
              selection: `Más de ${line}`,
              modelProbability: pOver,
              fairOdds: 1 / pOver,
              confidence: cardsConf,
              methodology: 'Modelo disciplinario por faltas, tensión del marcador y árbitro',
              statisticalDrivers: cardDrivers,
              mainRisks: cardRisks,
              correlationGroup: 'CARDS_TOTAL',
              hasIndividualEvidence: true
            },
            projCTotal,
            line,
            'OVER'
          )
        );
      } else {
        markets.push(
          enrichMarketFields(
            {
              matchId: match.id,
              matchTitle,
              competitionName: compName,
              category: 'CARDS',
              marketName: 'Total de tarjetas',
              selection: `Menos de ${line}`,
              modelProbability: pUnder,
              fairOdds: 1 / pUnder,
              confidence: cardsConf,
              methodology: 'Modelo disciplinario por faltas, tensión del marcador y árbitro',
              statisticalDrivers: cardDrivers,
              mainRisks: cardRisks,
              correlationGroup: 'CARDS_TOTAL',
              hasIndividualEvidence: true
            },
            projCTotal,
            line,
            'UNDER'
          )
        );
      }
    }

    for (const [label, curT, expRemT, projT, grp] of [
      [match.homeShortName, curCardsH, expRemCH, projCH, 'HOME_CARDS'] as const,
      [match.awayShortName, curCardsA, expRemCA, projCA, 'AWAY_CARDS'] as const
    ]) {
      for (const line of [1.5, 2.5, 3.5]) {
        const needed = Math.max(0, Math.ceil(line) - curT);
        if (needed === 0) continue;
        const pOver = clamp(negBinAtLeastK(expRemT, 0.16, needed), 0.04, 0.93);
        const pUnder = clamp(1 - pOver, 0.04, 0.93);
        if (projT >= line) {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'CARDS',
                marketName: `Tarjetas ${label}`,
                selection: `Más de ${line}`,
                modelProbability: pOver,
                fairOdds: 1 / pOver,
                confidence: cardsConf,
                methodology: 'Modelo disciplinario individual por equipo',
                statisticalDrivers: [`Tarjetas ${label}: ${curT} actual • Proyección: ${fmt(projT)}`],
                mainRisks: cardRisks,
                correlationGroup: grp,
                hasIndividualEvidence: true
              },
              projT,
              line,
              'OVER'
            )
          );
        } else {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'CARDS',
                marketName: `Tarjetas ${label}`,
                selection: `Menos de ${line}`,
                modelProbability: pUnder,
                fairOdds: 1 / pUnder,
                confidence: cardsConf,
                methodology: 'Modelo disciplinario individual por equipo',
                statisticalDrivers: [`Tarjetas ${label}: ${curT} actual • Proyección: ${fmt(projT)}`],
                mainRisks: cardRisks,
                correlationGroup: grp,
                hasIndividualEvidence: true
              },
              projT,
              line,
              'UNDER'
            )
          );
        }
      }
    }

    if (!isLive || elapsed < 44) {
      const rem1HCards = Math.max(0.1, (rateCH90 + rateCA90) * 0.41 * (firstHalfRemaining / 90));
      const proj1HCards = curCards + rem1HCards;
      for (const line of [1.5, 2.5]) {
        const needed = Math.max(0, Math.ceil(line) - curCards);
        if (needed === 0) continue;
        const pOver = clamp(negBinAtLeastK(rem1HCards, 0.16, needed), 0.04, 0.92);
        const pUnder = clamp(1 - pOver, 0.04, 0.92);
        if (proj1HCards >= line) {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'CARDS',
                marketName: 'Tarjetas 1er tiempo',
                selection: `Más de ${line} (1T)`,
                modelProbability: pOver,
                fairOdds: 1 / pOver,
                confidence: cardsConf,
                methodology: 'Modelo disciplinario segmentado 1er tiempo',
                statisticalDrivers: [`Tarjetas 1T actuales: ${curCards} • Proyección 1T: ${fmt(proj1HCards)}`],
                mainRisks: cardRisks,
                correlationGroup: 'CARDS_1H',
                hasIndividualEvidence: true
              },
              proj1HCards,
              line,
              'OVER'
            )
          );
        } else {
          markets.push(
            enrichMarketFields(
              {
                matchId: match.id,
                matchTitle,
                competitionName: compName,
                category: 'CARDS',
                marketName: 'Tarjetas 1er tiempo',
                selection: `Menos de ${line} (1T)`,
                modelProbability: pUnder,
                fairOdds: 1 / pUnder,
                confidence: cardsConf,
                methodology: 'Modelo disciplinario segmentado 1er tiempo',
                statisticalDrivers: [`Tarjetas 1T actuales: ${curCards} • Proyección 1T: ${fmt(proj1HCards)}`],
                mainRisks: cardRisks,
                correlationGroup: 'CARDS_1H',
                hasIndividualEvidence: true
              },
              proj1HCards,
              line,
              'UNDER'
            )
          );
        }
      }
    }
  }

  return markets.sort((a, b) => b.modelProbability - a.modelProbability);
}

/**
 * Selector inteligente de picks no correlacionados y con evidencia real.
 * Permite 0, 1, 2, 3 o hasta maxPicks selecciones; NUNCA rellena picks forzados ni repetitivos.
 */
export function selectSmartMatchPicks(
  markets: MarketAnalysis[],
  maxPicks: number = 4
): MarketAnalysis[] {
  const candidates = markets.filter(
    (m) =>
      m.hasIndividualEvidence !== false &&
      m.confidence !== 'Baja' &&
      isAboveMinHitRate(m.modelProbability) &&
      m.modelProbability <= MAX_REASONABLE_MARKET_PROB &&
      (m.realDecimalOdds == null || m.realDecimalOdds >= MIN_MARKET_ODDS) &&
      (m.selectionRankScore ?? m.modelProbability) > 0.4
  );

  // Deduplicate within each correlationGroup keeping the sharpest/highest-ranked option
  const bestByGroup = new Map<string, MarketAnalysis>();
  for (const c of candidates) {
    const grp = c.correlationGroup || `${c.category}_${c.marketName}`;
    const existing = bestByGroup.get(grp);
    const cScore = c.selectionRankScore ?? c.modelProbability;
    const eScore = existing ? existing.selectionRankScore ?? existing.modelProbability : -Infinity;
    if (!existing || cScore > eScore) {
      bestByGroup.set(grp, c);
    }
  }

  // Prevent macro cross-group redundancy (e.g., HOME_OUTCOME vs AWAY_OUTCOME or GOALS_1H vs GOALS_TOTAL)
  const deduped = Array.from(bestByGroup.values()).sort(
    (a, b) =>
      (b.selectionRankScore ?? b.modelProbability) - (a.selectionRankScore ?? a.modelProbability) ||
      b.modelProbability - a.modelProbability
  );

  const selected: MarketAnalysis[] = [];
  const usedMacro = new Set<string>();

  for (const item of deduped) {
    const grp = item.correlationGroup ?? '';
    const macro =
      grp === 'HOME_OUTCOME' || grp === 'AWAY_OUTCOME' || grp === 'DRAW_OUTCOME'
        ? 'MATCH_RESULT'
        : grp === 'GOALS_TOTAL' || grp === 'GOALS_1H'
          ? 'TOTAL_GOALS_FAMILY'
          : grp === 'CORNERS_TOTAL' || grp === 'CORNERS_1H'
            ? 'TOTAL_CORNERS_FAMILY'
            : grp === 'SHOTS_TOTAL' || grp === 'SOT_TOTAL'
              ? 'TOTAL_SHOTS_FAMILY'
              : grp === 'CARDS_TOTAL' || grp === 'CARDS_1H'
                ? 'TOTAL_CARDS_FAMILY'
                : grp;

    if (usedMacro.has(macro)) continue;
    usedMacro.add(macro);
    selected.push(item);
    if (selected.length >= maxPicks) break;
  }

  return selected.sort(
    (a, b) =>
      (b.expectedValue ?? -1) - (a.expectedValue ?? -1) ||
      b.modelProbability - a.modelProbability
  );
}

export function detectValueBets(
  match: MatchSnapshot,
  markets: MarketAnalysis[]
): ValueBetOpportunity[] {
  const odds = match.odds;
  if (!odds) return [];
  const results: ValueBetOpportunity[] = [];
  const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;

  const evaluate = (
    marketName: string,
    selection: string,
    realOdds: number | null | undefined,
    modelProb: number,
    conf: ConfidenceLevel,
    methodology: string,
    supportingStats: string[] = [],
    mainRisks: string[] = [],
    hasEvidence: boolean = true,
    radarCategory: ValueRadarCategory = 'GOALS'
  ) => {
    if (!hasEvidence || realOdds == null || realOdds < MIN_MARKET_ODDS) return;
    if (!isAboveMinHitRate(modelProb) || conf === 'Baja') return;
    const implied = 1 / realOdds;
    const ev = modelProb * realOdds - 1;
    const safetyMargin = conf === 'Alta' ? 0.03 : 0.05;
    const diff = modelProb - implied;
    const confirmed = ev >= MIN_VALUE_BET_EV && diff >= safetyMargin;
    results.push({
      matchId: match.id,
      matchTitle,
      competitionName: match.competition.name,
      marketName,
      selection,
      bookmaker: odds.bookmakerName,
      oddsUpdatedAtMs: odds.updatedAtEpochMs,
      realDecimalOdds: realOdds,
      impliedProbability: implied,
      modelProbability: modelProb,
      probabilityDifference: diff,
      expectedValue: ev,
      safetyMargin,
      confidence: conf,
      isConfirmedValueBet: confirmed,
      statusLabel: confirmed ? 'VALUE BET CONFIRMADO' : 'PICK > 65% SIN EV EXTRA',
      methodology,
      supportingStats,
      mainRisks,
      radarCategory
    });
  };

  const findMarket = (prefix: string, sel: string) =>
    markets.find((m) => m.marketName.startsWith(prefix) && m.selection === sel);

  const over15 = findMarket('Más/Menos goles', 'Más de 1.5');
  const under15 = findMarket('Más/Menos goles', 'Menos de 1.5');
  const over25 = findMarket('Más/Menos goles', 'Más de 2.5');
  const under25 = findMarket('Más/Menos goles', 'Menos de 2.5');
  const over35 = findMarket('Más/Menos goles', 'Más de 3.5');
  const under35 = findMarket('Más/Menos goles', 'Menos de 3.5');
  const home1 = markets.find(
    (m) => m.marketName === 'Resultado del partido (1X2)' && m.selection.endsWith('(1)')
  );
  const drawX = markets.find(
    (m) => m.marketName === 'Resultado del partido (1X2)' && m.selection.endsWith('(X)')
  );
  const away2 = markets.find(
    (m) => m.marketName === 'Resultado del partido (1X2)' && m.selection.endsWith('(2)')
  );
  const cornersOver95 = findMarket('Total de córners', 'Más de 9.5');
  const cornersUnder95 = findMarket('Total de córners', 'Menos de 9.5');
  const bttsYes = findMarket('Ambos equipos marcan', 'Sí');
  const bttsNo = findMarket('Ambos equipos marcan', 'No');

  for (const [m, label, sel, o, cat] of [
    [home1, 'Resultado 1X2', `${match.homeShortName} (1)`, odds.homeWin, 'DOUBLE_CHANCE'] as const,
    [drawX, 'Resultado 1X2', 'Empate (X)', odds.draw, 'DOUBLE_CHANCE'] as const,
    [away2, 'Resultado 1X2', `${match.awayShortName} (2)`, odds.awayWin, 'DOUBLE_CHANCE'] as const,
    [over15, 'Más/Menos 1.5 Goles', 'Más de 1.5', odds.over15, 'GOALS'] as const,
    [under15, 'Más/Menos 1.5 Goles', 'Menos de 1.5', odds.under15, 'GOALS'] as const,
    [over25, 'Más/Menos 2.5 Goles', 'Más de 2.5', odds.over25, 'GOALS'] as const,
    [under25, 'Más/Menos 2.5 Goles', 'Menos de 2.5', odds.under25, 'GOALS'] as const,
    [over35, 'Más/Menos 3.5 Goles', 'Más de 3.5', odds.over35, 'GOALS'] as const,
    [under35, 'Más/Menos 3.5 Goles', 'Menos de 3.5', odds.under35, 'GOALS'] as const,
    [bttsYes, 'Ambos Marcan', 'Sí', odds.bttsYes, 'GOALS'] as const,
    [bttsNo, 'Ambos Marcan', 'No', odds.bttsNo, 'GOALS'] as const,
    [cornersOver95, 'Córners 9.5', 'Más de 9.5', odds.cornersOver95, 'CORNERS'] as const,
    [cornersUnder95, 'Córners 9.5', 'Menos de 9.5', odds.cornersUnder95, 'CORNERS'] as const
  ]) {
    if (m) {
      evaluate(
        label,
        sel,
        o,
        m.modelProbability,
        m.confidence,
        m.methodology,
        m.statisticalDrivers,
        m.mainRisks ?? [],
        m.hasIndividualEvidence !== false,
        cat
      );
    }
  }

  return results.sort(
    (a, b) =>
      Number(b.isConfirmedValueBet) - Number(a.isConfirmedValueBet) ||
      b.expectedValue - a.expectedValue ||
      b.modelProbability - a.modelProbability
  );
}

export function selectPicksIa(
  matches: MatchSnapshot[],
  historiesByMatchId: Record<string, { home: TeamHistoricalProfile | null; away: TeamHistoricalProfile | null }>,
  maxPerMatch: number = 3
): MarketAnalysis[] {
  return matches
    .filter((m) => m.status !== 'FINISHED' && m.status !== 'POSTPONED')
    .sort((a, b) => (a.status === 'LIVE' || a.status === 'HALFTIME' ? 0 : 1) - (b.status === 'LIVE' || b.status === 'HALFTIME' ? 0 : 1))
    .slice(0, 40)
    .flatMap((m) => {
      const hist = historiesByMatchId[m.id];
      const raw = analyzeMarkets(m, hist?.home, hist?.away);
      return selectSmartMatchPicks(raw, maxPerMatch);
    })
    .filter((pick) => {
      if (pick.realDecimalOdds != null) {
        return pick.realDecimalOdds >= MIN_MARKET_ODDS && (pick.expectedValue == null || pick.expectedValue >= 0);
      }
      return true;
    })
    .sort(
      (a, b) =>
        Number((b.expectedValue ?? -1) >= MIN_VALUE_BET_EV) -
          Number((a.expectedValue ?? -1) >= MIN_VALUE_BET_EV) ||
        (b.edgePointsPct ?? -100) - (a.edgePointsPct ?? -100) ||
        b.modelProbability - a.modelProbability
    );
}

export function buildRadarDeValor(
  matches: MatchSnapshot[],
  historiesByMatchId: Record<string, { home: TeamHistoricalProfile | null; away: TeamHistoricalProfile | null }>
): ValueBetOpportunity[] {
  const opportunities: ValueBetOpportunity[] = [];

  for (const match of matches) {
    if (match.status === 'FINISHED' || match.status === 'POSTPONED') continue;
    const odds = match.odds;
    if (!odds) continue;

    const hist = historiesByMatchId[match.id];
    const rawMarkets = analyzeMarkets(match, hist?.home, hist?.away).filter(
      (m) => m.hasIndividualEvidence !== false && m.confidence !== 'Baja'
    );

    const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;
    const compName = match.competition.name;

    const checkRealMarket = (
      market: MarketAnalysis | undefined,
      label: string,
      selection: string,
      realOdds: number | null | undefined,
      cat: ValueRadarCategory
    ) => {
      if (!market || realOdds == null || realOdds < MIN_MARKET_ODDS) return;
      const implied = 1 / realOdds;
      const edge = market.modelProbability - implied;
      const ev = market.modelProbability * realOdds - 1;
      const safetyMargin = market.confidence === 'Alta' ? 0.03 : 0.05;
      if (edge < 0.02 || ev < MIN_VALUE_BET_EV) return;
      opportunities.push({
        matchId: match.id,
        matchTitle,
        competitionName: compName,
        marketName: label,
        selection,
        bookmaker: odds.bookmakerName,
        oddsUpdatedAtMs: odds.updatedAtEpochMs,
        realDecimalOdds: realOdds,
        impliedProbability: implied,
        modelProbability: market.modelProbability,
        probabilityDifference: edge,
        expectedValue: ev,
        safetyMargin,
        confidence: market.confidence,
        isConfirmedValueBet: true,
        statusLabel: `EDGE +${(edge * 100).toFixed(1)} pp`,
        methodology: market.methodology,
        supportingStats: market.statisticalDrivers,
        mainRisks: market.mainRisks ?? [],
        radarCategory: cat
      });
    };

    const findM = (prefix: string, sel: string) =>
      rawMarkets.find((m) => m.marketName.startsWith(prefix) && m.selection === sel);

    checkRealMarket(
      rawMarkets.find((m) => m.marketName === 'Resultado del partido (1X2)' && m.selection.endsWith('(1)')),
      'Resultado 1X2',
      `${match.homeShortName} (1)`,
      odds.homeWin,
      'DOUBLE_CHANCE'
    );
    checkRealMarket(
      rawMarkets.find((m) => m.marketName === 'Resultado del partido (1X2)' && m.selection.endsWith('(X)')),
      'Resultado 1X2',
      'Empate (X)',
      odds.draw,
      'DOUBLE_CHANCE'
    );
    checkRealMarket(
      rawMarkets.find((m) => m.marketName === 'Resultado del partido (1X2)' && m.selection.endsWith('(2)')),
      'Resultado 1X2',
      `${match.awayShortName} (2)`,
      odds.awayWin,
      'DOUBLE_CHANCE'
    );
    checkRealMarket(findM('Más/Menos goles', 'Más de 1.5'), 'Más/Menos 1.5 Goles', 'Más de 1.5', odds.over15, 'GOALS');
    checkRealMarket(findM('Más/Menos goles', 'Menos de 1.5'), 'Más/Menos 1.5 Goles', 'Menos de 1.5', odds.under15, 'GOALS');
    checkRealMarket(findM('Más/Menos goles', 'Más de 2.5'), 'Más/Menos 2.5 Goles', 'Más de 2.5', odds.over25, 'GOALS');
    checkRealMarket(findM('Más/Menos goles', 'Menos de 2.5'), 'Más/Menos 2.5 Goles', 'Menos de 2.5', odds.under25, 'GOALS');
    checkRealMarket(findM('Más/Menos goles', 'Más de 3.5'), 'Más/Menos 3.5 Goles', 'Más de 3.5', odds.over35, 'GOALS');
    checkRealMarket(findM('Más/Menos goles', 'Menos de 3.5'), 'Más/Menos 3.5 Goles', 'Menos de 3.5', odds.under35, 'GOALS');
    checkRealMarket(findM('Ambos equipos marcan', 'Sí'), 'Ambos Marcan', 'Sí', odds.bttsYes, 'GOALS');
    checkRealMarket(findM('Ambos equipos marcan', 'No'), 'Ambos Marcan', 'No', odds.bttsNo, 'GOALS');
    checkRealMarket(findM('Total de córners', 'Más de 9.5'), 'Córners 9.5', 'Más de 9.5', odds.cornersOver95, 'CORNERS');
    checkRealMarket(findM('Total de córners', 'Menos de 9.5'), 'Córners 9.5', 'Menos de 9.5', odds.cornersUnder95, 'CORNERS');
  }

  return opportunities.sort(
    (a, b) =>
      b.probabilityDifference - a.probabilityDifference ||
      b.expectedValue - a.expectedValue ||
      b.modelProbability - a.modelProbability
  );
}

export function computeTop10TeamTrends(
  matches: MatchSnapshot[],
  historiesByMatchId: Record<string, { home: TeamHistoricalProfile | null; away: TeamHistoricalProfile | null }>
): DailyTeamTrend[] {
  const bestByTeamId = new Map<string, DailyTeamTrend>();

  const consider = (cand: DailyTeamTrend) => {
    const prev = bestByTeamId.get(cand.teamId);
    if (!prev || cand.strengthScore > prev.strengthScore) {
      bestByTeamId.set(cand.teamId, cand);
    }
  };

  for (const match of matches) {
    if (match.status === 'FINISHED' || match.status === 'POSTPONED') continue;
    const hist = historiesByMatchId[match.id];
    if (!hist) continue;
    const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;
    const compName = match.competition.name;

    for (const [teamId, profile, isHomeInMatch] of [
      [match.homeTeamId, hist.home, true] as const,
      [match.awayTeamId, hist.away, false] as const
    ]) {
      if (!profile || profile.sampleSize < 3) continue;
      const n = profile.sampleSize;

      if (profile.avgCorners != null && profile.avgCorners >= 5.5) {
        const score = clamp((profile.avgCorners - 4.7) / 1.4, 0.1, 3.0) + Math.min(n, 10) * 0.04;
        consider({
          teamId,
          teamName: profile.teamName,
          matchId: match.id,
          matchTitle,
          competitionName: compName,
          category: 'CORNERS',
          headline: 'Alto volumen de córners a favor',
          metricValue: `${fmt(profile.avgCorners)} / p`,
          contextDetail: `Promedio verificado en sus últimos ${n} partidos oficiales`,
          sampleSize: n,
          strengthScore: score
        });
      }

      if (profile.avgCornersFirstHalf != null && profile.avgCornersFirstHalf >= 2.6) {
        const score = clamp((profile.avgCornersFirstHalf - 2.1) / 0.8, 0.1, 2.9) + Math.min(n, 10) * 0.04;
        consider({
          teamId,
          teamName: profile.teamName,
          matchId: match.id,
          matchTitle,
          competitionName: compName,
          category: 'FIRST_HALF',
          headline: 'Presión temprana de córners en 1T',
          metricValue: `${fmt(profile.avgCornersFirstHalf)} (1T)`,
          contextDetail: `Producción sostenida en primeras mitades (${n} PJ)`,
          sampleSize: n,
          strengthScore: score
        });
      }

      const totalGoalTempo = profile.avgGoalsFor + profile.avgGoalsAgainst;
      if (profile.avgGoalsFor >= 1.85) {
        const score = clamp((profile.avgGoalsFor - 1.35) / 0.65, 0.1, 3.0) + Math.min(n, 10) * 0.04;
        consider({
          teamId,
          teamName: profile.teamName,
          matchId: match.id,
          matchTitle,
          competitionName: compName,
          category: 'GOALS',
          headline: 'Producción ofensiva destacada',
          metricValue: `${fmt(profile.avgGoalsFor)} GF/p`,
          contextDetail: `Encaja ${fmt(profile.avgGoalsAgainst)} GC/p en ${n} partidos`,
          sampleSize: n,
          strengthScore: score
        });
      } else if (totalGoalTempo >= 3.15) {
        const score = clamp((totalGoalTempo - 2.55) / 0.75, 0.1, 2.8) + Math.min(n, 10) * 0.04;
        consider({
          teamId,
          teamName: profile.teamName,
          matchId: match.id,
          matchTitle,
          competitionName: compName,
          category: 'GOALS',
          headline: 'Partidos de alta frecuencia goleadora',
          metricValue: `${fmt(totalGoalTempo)} goles/p`,
          contextDetail: `${fmt(profile.avgGoalsFor)} GF + ${fmt(profile.avgGoalsAgainst)} GC (${n} PJ)`,
          sampleSize: n,
          strengthScore: score
        });
      }

      if (profile.avgCards != null && profile.avgCards >= 2.4) {
        const score = clamp((profile.avgCards - 1.85) / 0.7, 0.1, 2.85) + Math.min(n, 10) * 0.04;
        consider({
          teamId,
          teamName: profile.teamName,
          matchId: match.id,
          matchTitle,
          competitionName: compName,
          category: 'CARDS',
          headline: 'Alta carga disciplinaria',
          metricValue: `${fmt(profile.avgCards)} tarj/p`,
          contextDetail: `Promedio disciplinario propio en muestra real (${n} PJ)`,
          sampleSize: n,
          strengthScore: score
        });
      }

      if (profile.matches.length >= 4) {
        const recent = profile.matches.slice(0, 5);
        const wins = recent.filter((m) => m.goalsFor > m.goalsAgainst).length;
        const draws = recent.filter((m) => m.goalsFor === m.goalsAgainst).length;
        const ppg = (wins * 3 + draws) / recent.length;
        if (ppg >= 2.15) {
          const score = clamp((ppg - 1.45) / 0.65, 0.1, 2.95) + recent.length * 0.05;
          consider({
            teamId,
            teamName: profile.teamName,
            matchId: match.id,
            matchTitle,
            competitionName: compName,
            category: 'RECENT_FORM',
            headline: `Racha sobresaliente últimos ${recent.length}P`,
            metricValue: `${fmt(ppg)} pts/p`,
            contextDetail: `${wins} victorias y ${draws} empates en sus últimos ${recent.length} partidos`,
            sampleSize: recent.length,
            strengthScore: score
          });
        }
      }

      if (profile.homeAvgGoalsFor != null && profile.awayAvgGoalsFor != null) {
        const delta = Math.abs(profile.homeAvgGoalsFor - profile.awayAvgGoalsFor);
        const venueRelevant =
          (isHomeInMatch && profile.homeAvgGoalsFor > profile.awayAvgGoalsFor) ||
          (!isHomeInMatch && profile.awayAvgGoalsFor > profile.homeAvgGoalsFor);
        if (delta >= 0.75 && venueRelevant) {
          const score = clamp((delta - 0.35) / 0.65, 0.1, 2.75) + Math.min(n, 10) * 0.03;
          consider({
            teamId,
            teamName: profile.teamName,
            matchId: match.id,
            matchTitle,
            competitionName: compName,
            category: 'HOME_AWAY_SPLIT',
            headline: isHomeInMatch
              ? 'Fuerte diferencial jugando de local'
              : 'Rendimiento ofensivo superior de visita',
            metricValue: `${fmt(profile.homeAvgGoalsFor)} L / ${fmt(profile.awayAvgGoalsFor)} V`,
            contextDetail: `Goles a favor por condición (${n} PJ totales)`,
            sampleSize: n,
            strengthScore: score
          });
        }
      }
    }
  }

  return Array.from(bestByTeamId.values())
    .sort((a, b) => b.strengthScore - a.strengthScore)
    .slice(0, 10);
}

export function detectMomentumAlerts(
  match: MatchSnapshot,
  snapshots: MatchTimePoint[]
): MomentumAlert[] {
  if (match.status !== 'LIVE') return [];
  const matchTitle = `${match.homeShortName} vs ${match.awayShortName}`;
  const alerts: MomentumAlert[] = [];
  const delta10 = computeDelta(snapshots, 10);
  const delta15 = computeDelta(snapshots, 15);

  if (delta10) {
    const homeBurst = delta10.homeShots + Math.floor(delta10.homeDangerousAttacks / 3);
    const awayBurst = delta10.awayShots + Math.floor(delta10.awayDangerousAttacks / 3);

    if (homeBurst >= 4 && homeBurst >= awayBurst * 2) {
      alerts.push({
        id: `${match.id}_mom_h_10`,
        matchId: match.id,
        matchTitle,
        competitionName: match.competition.name,
        windowMinutes: 10,
        title: 'ALERTA DE PRESIÓN OFENSIVA',
        description: `${match.homeTeamName} aceleró su producción ofensiva en los últimos 10 minutos (+${delta10.homeShots} remates).`,
        favoredSide: 'HOME',
        severity: homeBurst >= 6 ? 'HIGH' : 'MODERATE',
        statisticalBasis: [
          `+${delta10.homeShots} remates locales en 10 min`,
          `+${delta10.homeCorners} córners locales en 10 min`
        ],
        detectedAtMs: Date.now()
      });
    } else if (awayBurst >= 4 && awayBurst >= homeBurst * 2) {
      alerts.push({
        id: `${match.id}_mom_a_10`,
        matchId: match.id,
        matchTitle,
        competitionName: match.competition.name,
        windowMinutes: 10,
        title: 'ALERTA DE PRESIÓN OFENSIVA',
        description: `${match.awayTeamName} aumentó sus remates y presión territorial durante los últimos 10 minutos (+${delta10.awayShots} remates).`,
        favoredSide: 'AWAY',
        severity: awayBurst >= 6 ? 'HIGH' : 'MODERATE',
        statisticalBasis: [
          `+${delta10.awayShots} remates visitantes en 10 min`,
          `+${delta10.awayCorners} córners visitantes en 10 min`
        ],
        detectedAtMs: Date.now()
      });
    }
  }

  if (delta15) {
    const totalCorners = delta15.homeCorners + delta15.awayCorners;
    if (totalCorners >= 4) {
      const side: TeamSide = delta15.homeCorners >= delta15.awayCorners ? 'HOME' : 'AWAY';
      alerts.push({
        id: `${match.id}_cor_15`,
        matchId: match.id,
        matchTitle,
        competitionName: match.competition.name,
        windowMinutes: 15,
        title: 'AUMENTO SIGNIFICATIVO DE CÓRNERS',
        description: `Se registraron ${totalCorners} córners en los últimos 15 minutos (${delta15.homeCorners} Local / ${delta15.awayCorners} Visitante).`,
        favoredSide: side,
        severity: 'HIGH',
        statisticalBasis: [`${totalCorners} córners en ventana de 15 min`, 'Presión por bandas sostenida'],
        detectedAtMs: Date.now()
      });
    }
  }

  const homePoss = match.statsHome.possessionPct;
  if (homePoss != null && match.minute >= 20 && (homePoss >= 65 || homePoss <= 35)) {
    const domSide: TeamSide = homePoss >= 65 ? 'HOME' : 'AWAY';
    const domTeam = homePoss >= 65 ? match.homeTeamName : match.awayTeamName;
    const domPct = Math.max(homePoss, 100 - homePoss);
    alerts.push({
      id: `${match.id}_dom_${Math.floor(match.minute / 10)}`,
      matchId: match.id,
      matchTitle,
      competitionName: match.competition.name,
      windowMinutes: 15,
      title: 'DOMINIO TERRITORIAL MARCADO',
      description: `${domTeam} mantiene el ${domPct}% de posesión efectiva al minuto ${match.minute}'.`,
      favoredSide: domSide,
      severity: 'INFO',
      statisticalBasis: [`Posesión ${domPct}% vs ${100 - domPct}%`, 'Control sostenido de campo'],
      detectedAtMs: Date.now()
    });
  }

  const cardForecast5m = analyzeNextCard(match, 5, snapshots);
  alerts.push(...detectDisciplinaryAlerts(match, snapshots, cardForecast5m));

  return alerts;
}

export function computeModelPerformance(logs: PredictionLog[]): ModelPerformanceSummary {
  const settled = logs.filter(
    (l) => (l.status === 'WON' || l.status === 'LOST') && l.outcome != null
  );
  const pendingCount = logs.filter((l) => l.status === 'PENDING').length;
  const wonCount = settled.filter((l) => l.status === 'WON').length;
  const lostCount = settled.filter((l) => l.status === 'LOST').length;

  const brierScore =
    settled.length > 0
      ? settled.reduce((acc, l) => {
          const y = l.outcome ?? 0;
          const p = clamp(l.modelProbability, 0, 1);
          return acc + Math.pow(p - y, 2);
        }, 0) / settled.length
      : null;

  const logLoss =
    settled.length > 0
      ? settled.reduce((acc, l) => {
          const y = l.outcome ?? 0;
          const p = clamp(l.modelProbability, 1e-6, 1 - 1e-6);
          return acc - (y * Math.log(p) + (1 - y) * Math.log(1 - p));
        }, 0) / settled.length
      : null;

  const hitRate = settled.length > 0 ? wonCount / settled.length : 0;
  const evLogs = logs.map((l) => l.expectedValue).filter((v): v is number => v != null);
  const averageExpectedValue =
    evLogs.length > 0 ? evLogs.reduce((a, b) => a + b, 0) / evLogs.length : null;

  const withOdds = settled.filter((l) => l.decimalOdds != null && l.decimalOdds > 1);
  const simulatedRoiPct =
    withOdds.length > 0
      ? (withOdds.reduce(
          (acc, l) => acc + (l.status === 'WON' ? l.decimalOdds! - 1 : -1),
          0
        ) /
          withOdds.length) *
        100
      : null;

  const ranges: Array<[number, number]> = [
    [0, 0.2],
    [0.2, 0.4],
    [0.4, 0.6],
    [0.6, 0.8],
    [0.8, 1.01]
  ];
  const calibrationBuckets: CalibrationBucket[] = ranges.map(([low, high]) => {
    const inBucket = settled.filter(
      (l) => l.modelProbability >= low && l.modelProbability < high
    );
    return {
      label: `${Math.round(low * 100)}-${Math.min(100, Math.round(high * 100))}%`,
      midpointProb: (low + Math.min(1, high)) / 2,
      actualHitRate:
        inBucket.length > 0
          ? inBucket.reduce((acc, l) => acc + (l.outcome ?? 0), 0) / inBucket.length
          : 0,
      sampleCount: inBucket.length
    };
  });

  return {
    totalLogged: logs.length,
    settledCount: settled.length,
    pendingCount,
    wonCount,
    lostCount,
    hitRate,
    brierScore,
    logLoss,
    averageExpectedValue,
    simulatedRoiPct,
    calibrationBuckets
  };
}
