import {
  AlertSeverity,
  MomentumAlert,
  NextCardForecast,
  PredictionWindow,
  ProbabilitySurgeEvent,
  RadarEventType,
  RadarPrediction
} from '../types/radar';

export const MIN_SURGE_DELTA = 0.05;
export const HIGH_SURGE_DELTA = 0.12;

export function makeSurgeKey(
  matchId: string,
  eventType: RadarEventType,
  window: PredictionWindow
): string {
  return `${matchId}::${eventType}::${window}`;
}

export interface SurgeDetectionOutput {
  updatedBaseline: Record<string, number>;
  priorityAlerts: ProbabilitySurgeEvent[];
  snackbarCandidate: ProbabilitySurgeEvent | null;
}

const SEVERITY_RANK: Record<AlertSeverity, number> = {
  INFO: 0,
  MODERATE: 1,
  HIGH: 2
};

export function evaluateProbabilitySurges(params: {
  previousBaseline: Record<string, number>;
  livePredictions: RadarPrediction[];
  cardForecasts: NextCardForecast[];
  momentumAlerts: MomentumAlert[];
  alreadyNotifiedIds: Set<string>;
  dismissedIds: Set<string>;
  nowMs?: number;
}): SurgeDetectionOutput {
  const {
    previousBaseline,
    livePredictions,
    cardForecasts,
    momentumAlerts,
    alreadyNotifiedIds,
    dismissedIds,
    nowMs = Date.now()
  } = params;

  const nextBaseline: Record<string, number> = { ...previousBaseline };
  const surges = new Map<string, ProbabilitySurgeEvent>();

  for (const pred of livePredictions) {
    if (pred.eventType === 'NO_RELEVANT_EVENT') continue;
    const key = makeSurgeKey(pred.matchId, pred.eventType, pred.window);
    const prev = previousBaseline[key];
    nextBaseline[key] = pred.probability;

    if (prev != null) {
      const delta = pred.probability - prev;
      if (delta >= MIN_SURGE_DELTA && pred.probability >= 0.25) {
        const severity: AlertSeverity =
          delta >= HIGH_SURGE_DELTA || pred.probability >= 0.65 ? 'HIGH' : 'MODERATE';
        const alertId = `surge_${pred.matchId}_${pred.eventType}_${pred.window}_${Math.round(pred.probability * 20)}`;
        surges.set(`${pred.matchId}::${pred.eventType}`, {
          id: alertId,
          matchId: pred.matchId,
          matchTitle: pred.matchTitle,
          competitionName: pred.competitionName,
          minute: pred.minute,
          eventType: pred.eventType,
          window: pred.window,
          previousProbability: prev,
          currentProbability: pred.probability,
          deltaProbability: delta,
          favoredSide: pred.favoredSide,
          severity,
          title: `PROB. EN AUMENTO • ${eventTypeLabel(pred.eventType).toUpperCase()}`,
          reason: pred.justifications[0] ?? pred.recentTrend,
          detectedAtMs: nowMs
        });
      }
    }
  }

  for (const card of cardForecasts) {
    if (!card.hasSufficientData || card.anyCardProbability == null) continue;
    const key = makeSurgeKey(card.matchId, 'NEXT_CARD', card.window);
    const prev = previousBaseline[key];
    nextBaseline[key] = card.anyCardProbability;

    if (prev != null) {
      const delta = card.anyCardProbability - prev;
      if (delta >= MIN_SURGE_DELTA && card.anyCardProbability >= 0.28) {
        const severity: AlertSeverity =
          delta >= HIGH_SURGE_DELTA || card.anyCardProbability >= 0.5 ? 'HIGH' : 'MODERATE';
        const alertId = `surge_${card.matchId}_NEXT_CARD_${card.window}_${Math.round(card.anyCardProbability * 20)}`;
        surges.set(`${card.matchId}::NEXT_CARD`, {
          id: alertId,
          matchId: card.matchId,
          matchTitle: card.matchTitle,
          competitionName: card.competitionName,
          minute: card.minute,
          eventType: 'NEXT_CARD',
          window: card.window,
          previousProbability: prev,
          currentProbability: card.anyCardProbability,
          deltaProbability: delta,
          favoredSide: card.highestRiskSide,
          severity,
          title: 'SUBIDA DE RIESGO DE TARJETA',
          reason: card.recentTrendLabel,
          detectedAtMs: nowMs
        });
      }
    }
  }

  const cardsByMatch = new Map(cardForecasts.map((c) => [c.matchId, c]));
  const predsByKey = new Map(livePredictions.map((p) => [`${p.matchId}::${p.eventType}`, p]));

  for (const mom of momentumAlerts) {
    if (mom.severity === 'INFO') continue;
    const mappedType: RadarEventType = mom.title.includes('DISCIPLINARIA')
      ? 'NEXT_CARD'
      : mom.title.includes('CÓRNERS')
        ? 'NEXT_CORNER'
        : mom.title.includes('PRESIÓN')
          ? 'NEXT_SHOT'
          : 'DANGEROUS_ATTACK';
    const mapKey = `${mom.matchId}::${mappedType}`;
    if (surges.has(mapKey)) continue;

    const currentProb =
      mappedType === 'NEXT_CARD'
        ? cardsByMatch.get(mom.matchId)?.anyCardProbability
        : predsByKey.get(mapKey)?.probability;
    if (currentProb == null) continue;

    const window =
      mappedType === 'NEXT_CARD'
        ? cardsByMatch.get(mom.matchId)?.window ?? 5
        : predsByKey.get(mapKey)?.window ?? 5;
    const minute =
      cardsByMatch.get(mom.matchId)?.minute ?? predsByKey.get(mapKey)?.minute ?? 0;

    surges.set(mapKey, {
      id: mom.id,
      matchId: mom.matchId,
      matchTitle: mom.matchTitle,
      competitionName: mom.competitionName,
      minute,
      eventType: mappedType,
      window,
      previousProbability: null,
      currentProbability: currentProb,
      deltaProbability: null,
      favoredSide: mom.favoredSide,
      severity: mom.severity,
      title: mom.title,
      reason: mom.description,
      detectedAtMs: mom.detectedAtMs
    });
  }

  const priorityAlerts = Array.from(surges.values())
    .filter((a) => !dismissedIds.has(a.id))
    .sort(
      (a, b) =>
        SEVERITY_RANK[b.severity] - SEVERITY_RANK[a.severity] ||
        (b.deltaProbability ?? 0) - (a.deltaProbability ?? 0) ||
        b.currentProbability - a.currentProbability
    );

  const snackbarCandidate =
    priorityAlerts.find(
      (a) =>
        !alreadyNotifiedIds.has(a.id) &&
        (a.severity === 'HIGH' || (a.deltaProbability ?? 0) >= MIN_SURGE_DELTA)
    ) ?? null;

  return {
    updatedBaseline: nextBaseline,
    priorityAlerts,
    snackbarCandidate
  };
}

export function eventTypeLabel(t: RadarEventType): string {
  switch (t) {
    case 'NEXT_CORNER':
      return 'Próximo córner';
    case 'NEXT_GOAL':
      return 'Próximo gol';
    case 'NEXT_SHOT':
      return 'Próximo remate';
    case 'NEXT_SHOT_ON_TARGET':
      return 'Próximo remate a puerta';
    case 'NEXT_CARD':
      return 'Próxima tarjeta';
    case 'NEXT_FOUL':
      return 'Próxima falta';
    case 'DANGEROUS_ATTACK':
      return 'Ataque peligroso';
    case 'HOME_GOAL':
      return 'Gol del equipo local';
    case 'AWAY_GOAL':
      return 'Gol del equipo visitante';
    case 'NO_RELEVANT_EVENT':
      return 'Ningún acontecimiento relevante';
  }
}
