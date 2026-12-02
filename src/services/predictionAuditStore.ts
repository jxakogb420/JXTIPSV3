import { PredictionLog, PredictionStatus } from '../types/radar';

const LOGS_STORAGE_KEY = 'football_radar_ai_prediction_logs_v1';
const PINNED_STORAGE_KEY = 'football_radar_ai_pinned_matches_v1';

export function loadPredictionLogs(): PredictionLog[] {
  try {
    const raw = localStorage.getItem(LOGS_STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

export function savePredictionLogs(logs: PredictionLog[]): void {
  try {
    localStorage.setItem(LOGS_STORAGE_KEY, JSON.stringify(logs));
  } catch {
    // ignore storage quota errors
  }
}

export function appendPredictionLog(log: Omit<PredictionLog, 'id' | 'createdAtMs'>): PredictionLog[] {
  const newLog: PredictionLog = {
    ...log,
    id: `log_${Date.now()}_${Math.random().toString(36).slice(2, 7)}`,
    createdAtMs: Date.now()
  };
  const next = [newLog, ...loadPredictionLogs()];
  savePredictionLogs(next);
  return next;
}

export function updatePredictionStatus(logId: string, status: PredictionStatus): PredictionLog[] {
  const next = loadPredictionLogs().map((log) => {
    if (log.id !== logId) return log;
    const outcome = status === 'WON' ? 1 : status === 'LOST' ? 0 : null;
    const brierContribution =
      outcome != null ? Math.pow(log.modelProbability - outcome, 2) : null;
    return { ...log, status, outcome, brierContribution };
  });
  savePredictionLogs(next);
  return next;
}

export function removePredictionLog(logId: string): PredictionLog[] {
  const next = loadPredictionLogs().filter((l) => l.id !== logId);
  savePredictionLogs(next);
  return next;
}

export function loadPinnedMatchIds(): string[] {
  try {
    const raw = localStorage.getItem(PINNED_STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

export function togglePinnedMatchId(matchId: string): string[] {
  const current = new Set(loadPinnedMatchIds());
  if (current.has(matchId)) current.delete(matchId);
  else current.add(matchId);
  const next = Array.from(current);
  try {
    localStorage.setItem(PINNED_STORAGE_KEY, JSON.stringify(next));
  } catch {
    // ignore
  }
  return next;
}
