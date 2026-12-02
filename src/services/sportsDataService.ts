import {
  AbsenceEntry,
  AbsencePosition,
  BookmakerOdds,
  CompetitionInfo,
  DataProviderSource,
  DateWindowFilter,
  FeedDiagnostics,
  HistoricalMatchSummary,
  MatchEvent,
  MatchEventType,
  MatchSnapshot,
  MatchStatus,
  MatchTimePoint,
  RefereeInfo,
  TeamAvailabilityContext,
  TeamHistoricalProfile,
  TeamSide,
  TeamStats,
  UpcomingFixtureSummary,
  VenueContext
} from '../types/radar';
import { deduplicateMatchEvents, extractBookedPlayersFromEvents } from '../engines/nextCardEngine';

const TIMELINE_STORAGE_KEY = 'football_radar_ai_timelines_v1';
const CACHE_STORAGE_KEY = 'football_radar_ai_matches_cache_v1';
const KEYS_STORAGE_KEY = 'football_radar_ai_provider_keys_v1';
const TEAM_HISTORY_CACHE_TTL_MS = 10 * 60 * 1000;
const teamHistoryMemoryCache = new Map<
  string,
  { fetchedAt: number; profile: TeamHistoricalProfile | null }
>();
const espnBoxscoreMemoryCache = new Map<
  string,
  { fetchedAt: number; teamsById: Record<string, TeamStats> }
>();

export interface ProviderApiKeys {
  apiFootballKey: string;
  oddsApiKey: string;
  sportmonksToken?: string;
  sportradarKey?: string;
}

export interface ServerProvidersStatus {
  serverProxy: boolean;
  apiFootball: boolean;
  oddsApi: boolean;
  sportmonks: boolean;
  sportradar: boolean;
}

const SERVER_STATUS_TTL_MS = 60_000;
let cachedServerProviders: { checkedAt: number; status: ServerProvidersStatus } | null = null;

export function getServerProvidersStatus(): ServerProvidersStatus {
  return (
    cachedServerProviders?.status ?? {
      serverProxy: false,
      apiFootball: false,
      oddsApi: false,
      sportmonks: false,
      sportradar: false
    }
  );
}

export async function probeServerProviders(force = false): Promise<ServerProvidersStatus> {
  if (
    !force &&
    cachedServerProviders &&
    Date.now() - cachedServerProviders.checkedAt < SERVER_STATUS_TTL_MS
  ) {
    return cachedServerProviders.status;
  }
  const fallback: ServerProvidersStatus = {
    serverProxy: false,
    apiFootball: false,
    oddsApi: false,
    sportmonks: false,
    sportradar: false
  };
  try {
    const controller = new AbortController();
    const timer = window.setTimeout(() => controller.abort(), 3000);
    const resp = await fetch('/api/providers', {
      signal: controller.signal,
      headers: { Accept: 'application/json' }
    });
    window.clearTimeout(timer);
    const ctype = resp.headers.get('content-type') ?? '';
    if (!resp.ok || !ctype.includes('application/json')) {
      cachedServerProviders = { checkedAt: Date.now(), status: fallback };
      return fallback;
    }
    const data = await resp.json();
    if (!data || data.serverProxy !== true) {
      cachedServerProviders = { checkedAt: Date.now(), status: fallback };
      return fallback;
    }
    const status: ServerProvidersStatus = {
      serverProxy: true,
      apiFootball: Boolean(data.apiFootball),
      oddsApi: Boolean(data.oddsApi),
      sportmonks: Boolean(data.sportmonks),
      sportradar: Boolean(data.sportradar)
    };
    cachedServerProviders = { checkedAt: Date.now(), status };
    return status;
  } catch {
    cachedServerProviders = { checkedAt: Date.now(), status: fallback };
    return fallback;
  }
}

export function loadProviderKeys(): ProviderApiKeys {
  let stored: Partial<ProviderApiKeys> = {};
  try {
    const raw = localStorage.getItem(KEYS_STORAGE_KEY);
    if (raw) stored = JSON.parse(raw);
  } catch {
    // ignore
  }
  const env = (import.meta as unknown as { env?: Record<string, string | undefined> }).env ?? {};
  return {
    apiFootballKey: stored.apiFootballKey?.trim() || env.VITE_API_FOOTBALL_KEY?.trim() || '',
    oddsApiKey: stored.oddsApiKey?.trim() || env.VITE_ODDS_API_KEY?.trim() || '',
    sportmonksToken: stored.sportmonksToken?.trim() || env.VITE_SPORTMONKS_API_TOKEN?.trim() || '',
    sportradarKey: stored.sportradarKey?.trim() || env.VITE_SPORTRADAR_API_KEY?.trim() || ''
  };
}

export function saveProviderKeys(keys: ProviderApiKeys): void {
  try {
    localStorage.setItem(KEYS_STORAGE_KEY, JSON.stringify(keys));
  } catch {
    // ignore
  }
}

async function fetchWithTimeout(
  url: string,
  options?: RequestInit,
  timeoutMs: number = 8000
): Promise<Response> {
  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, { ...options, signal: controller.signal });
  } finally {
    window.clearTimeout(timer);
  }
}

async function mapWithConcurrency<T, R>(
  items: T[],
  concurrency: number,
  fn: (item: T, index: number) => Promise<R>
): Promise<R[]> {
  if (items.length === 0) return [];
  const results = new Array<R>(items.length);
  let nextIdx = 0;
  const workers = Array.from({ length: Math.min(concurrency, items.length) }, async () => {
    while (nextIdx < items.length) {
      const idx = nextIdx++;
      results[idx] = await fn(items[idx], idx);
    }
  });
  await Promise.all(workers);
  return results;
}

function isValidCachedMatch(raw: unknown): raw is MatchSnapshot {
  if (!raw || typeof raw !== 'object') return false;
  const m = raw as Partial<MatchSnapshot>;
  return Boolean(
    typeof m.id === 'string' &&
      m.competition &&
      typeof m.competition.country === 'string' &&
      typeof m.competition.name === 'string' &&
      typeof m.homeTeamName === 'string' &&
      typeof m.awayTeamName === 'string' &&
      m.statsHome &&
      m.statsAway &&
      Array.isArray(m.events) &&
      Array.isArray(m.timeline) &&
      Array.isArray(m.missingMetrics)
  );
}

async function fetchEspnJson(
  espnPath: string,
  params?: Record<string, string>
): Promise<any | null> {
  const cleanPath = espnPath.replace(/^\/+/, '');
  const query = new URLSearchParams(params ?? {});
  const qs = query.toString();
  const directUrl = `https://site.api.espn.com/apis/site/v2/sports/soccer/${cleanPath}${qs ? `?${qs}` : ''}`;

  try {
    const resp = await fetchWithTimeout(directUrl, undefined, 7500);
    if (resp.ok) {
      return await resp.json();
    }
  } catch {
    // fallback to Vercel proxy if direct call failed
  }

  const server = getServerProvidersStatus();
  if (server.serverProxy) {
    try {
      const proxyParams = new URLSearchParams({ path: cleanPath, ...(params ?? {}) });
      const resp = await fetchWithTimeout(`/api/espn?${proxyParams.toString()}`, undefined, 8000);
      const ctype = resp.headers.get('content-type') ?? '';
      if (resp.ok && ctype.includes('application/json')) {
        return await resp.json();
      }
    } catch {
      // ignore proxy error
    }
  }
  return null;
}

function formatDateParam(window: DateWindowFilter): string {
  const now = new Date();
  const fmt = (d: Date) =>
    `${d.getFullYear()}${String(d.getMonth() + 1).padStart(2, '0')}${String(d.getDate()).padStart(2, '0')}`;
  if (window === 'YESTERDAY') {
    const d = new Date(now.getTime() - 86400000);
    return fmt(d);
  }
  if (window === 'TOMORROW') {
    const d = new Date(now.getTime() + 86400000);
    return fmt(d);
  }
  if (window === 'WEEK') {
    const end = new Date(now.getTime() + 6 * 86400000);
    return `${fmt(now)}-${fmt(end)}`;
  }
  return fmt(now);
}

function formatIsoDate(window: DateWindowFilter): string {
  const now = new Date();
  const offset = window === 'YESTERDAY' ? -1 : window === 'TOMORROW' ? 1 : 0;
  const d = new Date(now.getTime() + offset * 86400000);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

function parseMinuteFromClock(clockDisplay: string, status: MatchStatus): number {
  if (status === 'HALFTIME') return 45;
  if (status === 'FINISHED') return 90;
  if (status === 'SCHEDULED' || status === 'POSTPONED') return 0;
  const base = clockDisplay.replace("'", '').split('+')[0]?.trim();
  const n = Number(base);
  return Number.isFinite(n) && n >= 0 ? Math.round(n) : 1;
}

function formatClockDisplay(status: MatchStatus, minute: number, startMs: number): string {
  if (status === 'LIVE') return `${minute}'`;
  if (status === 'HALFTIME') return 'ET';
  if (status === 'FINISHED') return 'FIN';
  if (status === 'POSTPONED') return 'APL';
  if (!startMs) return 'PROG';
  return new Date(startMs).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

function buildMissingMetricsList(home: TeamStats, away: TeamStats, status: MatchStatus): string[] {
  if (status === 'SCHEDULED' || status === 'POSTPONED') return [];
  const missing: string[] = [];
  if (home.possessionPct == null || away.possessionPct == null) missing.push('Posesión');
  if (home.shotsTotal == null || away.shotsTotal == null) missing.push('Remates');
  if (home.cornersTotal == null || away.cornersTotal == null) missing.push('Córners');
  if (home.fouls == null || away.fouls == null) missing.push('Faltas');
  if (home.expectedGoals == null || away.expectedGoals == null) missing.push('xG');
  return missing;
}

function parseEspnStats(items: Array<{ name?: string; displayValue?: string }> | undefined): TeamStats {
  if (!items || items.length === 0) return {};
  const stats: TeamStats = {};
  for (const it of items) {
    const raw = (it.displayValue ?? '').replace('%', '').trim();
    const num = Number(raw);
    if (!Number.isFinite(num)) continue;
    switch (it.name) {
      case 'possessionPct':
        stats.possessionPct = Math.round(num);
        break;
      case 'totalShots':
        stats.shotsTotal = Math.round(num);
        break;
      case 'shotsOnTarget':
        stats.shotsOnTarget = Math.round(num);
        break;
      case 'blockedShots':
        stats.shotsBlocked = Math.round(num);
        break;
      case 'wonCorners':
        stats.cornersTotal = Math.round(num);
        break;
      case 'foulsCommitted':
        stats.fouls = Math.round(num);
        break;
      case 'yellowCards':
        stats.yellowCards = Math.round(num);
        break;
      case 'redCards':
        stats.redCards = Math.round(num);
        break;
      case 'totalCrosses':
        stats.crosses = Math.round(num);
        break;
    }
  }
  if (stats.shotsTotal != null && stats.shotsOnTarget != null) {
    stats.shotsOffTarget = Math.max(0, stats.shotsTotal - stats.shotsOnTarget - (stats.shotsBlocked ?? 0));
  }
  return stats;
}

function mergeStats(base: TeamStats, incoming: TeamStats): TeamStats {
  return {
    possessionPct: incoming.possessionPct ?? base.possessionPct,
    shotsTotal: incoming.shotsTotal ?? base.shotsTotal,
    shotsOnTarget: incoming.shotsOnTarget ?? base.shotsOnTarget,
    shotsOffTarget: incoming.shotsOffTarget ?? base.shotsOffTarget,
    shotsBlocked: incoming.shotsBlocked ?? base.shotsBlocked,
    cornersTotal: incoming.cornersTotal ?? base.cornersTotal,
    cornersFirstHalf: incoming.cornersFirstHalf ?? base.cornersFirstHalf,
    cornersSecondHalf: incoming.cornersSecondHalf ?? base.cornersSecondHalf,
    yellowCards: incoming.yellowCards ?? base.yellowCards,
    redCards: incoming.redCards ?? base.redCards,
    fouls: incoming.fouls ?? base.fouls,
    attacks: incoming.attacks ?? base.attacks,
    dangerousAttacks: incoming.dangerousAttacks ?? base.dangerousAttacks,
    crosses: incoming.crosses ?? base.crosses,
    expectedGoals: incoming.expectedGoals ?? base.expectedGoals
  };
}

function loadTimelinesMap(): Record<string, MatchTimePoint[]> {
  try {
    const raw = localStorage.getItem(TIMELINE_STORAGE_KEY);
    return raw ? JSON.parse(raw) : {};
  } catch {
    return {};
  }
}

function saveTimelinesMap(map: Record<string, MatchTimePoint[]>): void {
  try {
    // keep recent 80 matches max
    const entries = Object.entries(map).slice(-80);
    localStorage.setItem(TIMELINE_STORAGE_KEY, JSON.stringify(Object.fromEntries(entries)));
  } catch {
    // ignore
  }
}

function recordLiveSnapshot(match: MatchSnapshot, map: Record<string, MatchTimePoint[]>): MatchTimePoint[] {
  const existing = [...(map[match.id] ?? [])];
  const hShots = match.statsHome.shotsTotal ?? 0;
  const aShots = match.statsAway.shotsTotal ?? 0;
  const totShots = Math.max(1, hShots + aShots);
  const hPoss = match.statsHome.possessionPct ?? 50;
  const hPressure = Math.max(10, Math.min(90, hPoss * 0.5 + (hShots / totShots) * 50));

  const homeCards =
    match.statsHome.yellowCards != null || match.statsHome.redCards != null
      ? (match.statsHome.yellowCards ?? 0) + (match.statsHome.redCards ?? 0)
      : null;
  const awayCards =
    match.statsAway.yellowCards != null || match.statsAway.redCards != null
      ? (match.statsAway.yellowCards ?? 0) + (match.statsAway.redCards ?? 0)
      : null;

  const pt: MatchTimePoint = {
    minute: match.minute,
    homeCorners: match.statsHome.cornersTotal ?? 0,
    awayCorners: match.statsAway.cornersTotal ?? 0,
    homeShots: hShots,
    awayShots: aShots,
    homeDangerousAttacks: match.statsHome.dangerousAttacks ?? hShots * 3,
    awayDangerousAttacks: match.statsAway.dangerousAttacks ?? aShots * 3,
    homePressureIndex: hPressure,
    awayPressureIndex: 100 - hPressure,
    homeFouls: match.statsHome.fouls ?? null,
    awayFouls: match.statsAway.fouls ?? null,
    homeCards,
    awayCards
  };

  const idx = existing.findIndex((p) => p.minute === pt.minute);
  if (idx >= 0) existing[idx] = pt;
  else existing.push(pt);
  existing.sort((a, b) => a.minute - b.minute);
  map[match.id] = existing;
  return existing;
}

function parseEspnRecord(competitor: any): {
  summary: string | null;
  record: { wins: number; draws: number; losses: number } | null;
} {
  const recs: any[] = competitor?.records ?? [];
  const overall = recs.find((r) => /total|overall/i.test(String(r?.type ?? r?.name ?? ''))) ?? recs[0];
  const summary = overall?.summary ? String(overall.summary).trim() : null;
  if (!summary) return { summary: null, record: null };
  const parts = summary.split('-').map((p) => Number(p.trim()));
  if (parts.length >= 3 && parts.every((n) => Number.isFinite(n) && n >= 0)) {
    return {
      summary,
      record: { wins: parts[0], draws: parts[1], losses: parts[2] }
    };
  }
  return { summary, record: null };
}

function parseOddsScalarToDecimal(raw: unknown): number | null {
  if (raw == null) return null;
  if (typeof raw === 'number' && Number.isFinite(raw)) {
    if (raw === 0) return null;
    if (raw >= 100) return Number((1 + raw / 100).toFixed(2));
    if (raw <= -100) return Number((1 + 100 / Math.abs(raw)).toFixed(2));
    if (raw > 1.01 && raw < 50) return Number(raw.toFixed(2));
    return null;
  }
  const s = String(raw).trim().toUpperCase();
  if (!s) return null;
  if (s === 'EVEN' || s === 'EV') return 2.0;
  if (s.includes('/')) {
    const [numStr, denStr] = s.split('/');
    const num = Number(numStr);
    const den = Number(denStr);
    if (Number.isFinite(num) && Number.isFinite(den) && den > 0) {
      return Number((1 + num / den).toFixed(2));
    }
  }
  const numeric = Number(s.replace(/^\+/, ''));
  if (!Number.isFinite(numeric) || numeric === 0) return null;
  if (numeric >= 100) return Number((1 + numeric / 100).toFixed(2));
  if (numeric <= -100) return Number((1 + 100 / Math.abs(numeric)).toFixed(2));
  if (numeric > 1.01 && numeric < 50) return Number(numeric.toFixed(2));
  return null;
}

function parseEspnPickcenterOdds(entries: any[] | undefined): BookmakerOdds | null {
  if (!Array.isArray(entries) || entries.length === 0) return null;
  for (const p of entries) {
    const homeWin =
      parseOddsScalarToDecimal(p?.homeTeamOdds?.moneyLine) ??
      parseOddsScalarToDecimal(p?.moneyline?.home?.close?.odds) ??
      parseOddsScalarToDecimal(p?.moneyline?.home?.open?.odds);
    const awayWin =
      parseOddsScalarToDecimal(p?.awayTeamOdds?.moneyLine) ??
      parseOddsScalarToDecimal(p?.moneyline?.away?.close?.odds) ??
      parseOddsScalarToDecimal(p?.moneyline?.away?.open?.odds);
    const draw =
      parseOddsScalarToDecimal(p?.drawOdds?.moneyLine) ??
      parseOddsScalarToDecimal(p?.moneyline?.draw?.close?.odds) ??
      parseOddsScalarToDecimal(p?.moneyline?.draw?.open?.odds);

    const parseLineNum = (rawLine: unknown): number | null => {
      if (typeof rawLine === 'number' && Number.isFinite(rawLine)) return rawLine;
      const m = String(rawLine ?? '').match(/(\d+(?:\.\d+)?)/);
      return m ? Number(m[1]) : null;
    };

    let over15: number | null = null;
    let under15: number | null = null;
    let over25: number | null = null;
    let under25: number | null = null;
    let over35: number | null = null;
    let under35: number | null = null;

    const assignTotal = (lineVal: number | null, ov: number | null, un: number | null) => {
      if (lineVal == null) return;
      if (Math.abs(lineVal - 1.5) < 0.05) {
        if (ov != null && over15 == null) over15 = ov;
        if (un != null && under15 == null) under15 = un;
      } else if (Math.abs(lineVal - 2.5) < 0.05) {
        if (ov != null && over25 == null) over25 = ov;
        if (un != null && under25 == null) under25 = un;
      } else if (Math.abs(lineVal - 3.5) < 0.05) {
        if (ov != null && over35 == null) over35 = ov;
        if (un != null && under35 == null) under35 = un;
      }
    };

    assignTotal(
      Number.isFinite(Number(p?.overUnder)) ? Number(p.overUnder) : parseLineNum(p?.total?.over?.close?.line),
      parseOddsScalarToDecimal(p?.overOdds) ?? parseOddsScalarToDecimal(p?.total?.over?.close?.odds),
      parseOddsScalarToDecimal(p?.underOdds) ?? parseOddsScalarToDecimal(p?.total?.under?.close?.odds)
    );
    assignTotal(
      parseLineNum(p?.total?.over?.open?.line) ?? parseLineNum(p?.total?.under?.open?.line),
      parseOddsScalarToDecimal(p?.total?.over?.open?.odds),
      parseOddsScalarToDecimal(p?.total?.under?.open?.odds)
    );

    if (
      homeWin != null ||
      draw != null ||
      awayWin != null ||
      over25 != null ||
      under25 != null ||
      over15 != null ||
      over35 != null
    ) {
      const provName = String(p?.provider?.name ?? 'DraftKings').trim() || 'DraftKings';
      return {
        bookmakerName: provName,
        sourceName: `ESPN Pickcenter (${provName})`,
        updatedAtEpochMs: Date.now(),
        homeWin,
        draw,
        awayWin,
        over15,
        under15,
        over25,
        under25,
        over35,
        under35
      };
    }
  }
  return null;
}

function parseFirstHalfGoals(competitor: any): number | null {
  const linescores: any[] = competitor?.linescores ?? [];
  const firstHalf = linescores.find((l) => Number(l?.period) === 1);
  if (firstHalf?.value != null && Number.isFinite(Number(firstHalf.value))) {
    return Number(firstHalf.value);
  }
  return null;
}

async function fetchEspnScoreboard(
  comp: CompetitionInfo,
  dateParam: string
): Promise<{ success: boolean; matches: MatchSnapshot[] }> {
  try {
    const data = await fetchEspnJson(`${comp.espnSlug}/scoreboard`, { dates: dateParam });
    if (!data) return { success: false, matches: [] };
    const seasonStr = data?.leagues?.[0]?.season?.displayName ?? '2026/27';
    const events: any[] = data?.events ?? [];
    const nowMs = Date.now();

    const mapped: MatchSnapshot[] = [];
    for (const ev of events) {
      const evId = ev?.id;
      const compObj = ev?.competitions?.[0];
      const competitors: any[] = compObj?.competitors ?? [];
      if (!evId || competitors.length < 2) continue;

      const homeObj = competitors.find((c) => c.homeAway === 'home');
      const awayObj = competitors.find((c) => c.homeAway === 'away');
      if (!homeObj || !awayObj) continue;

      const statusType = compObj?.status?.type;
      const stateStr = statusType?.state ?? 'pre';
      const detailStr = String(statusType?.shortDetail ?? '');
      const nameStr = String(statusType?.name ?? '');
      const displayClock = String(compObj?.status?.displayClock ?? "0'");

      let matchStatus: MatchStatus = 'SCHEDULED';
      if (/postponed/i.test(nameStr) || /postponed/i.test(detailStr)) matchStatus = 'POSTPONED';
      else if (/halftime/i.test(nameStr)) matchStatus = 'HALFTIME';
      else if (stateStr === 'in') matchStatus = 'LIVE';
      else if (stateStr === 'post') matchStatus = 'FINISHED';

      const minute = parseMinuteFromClock(displayClock, matchStatus);
      const startIso = String(ev?.date ?? '');
      const startMs = startIso ? Date.parse(startIso) || 0 : 0;
      const hideScores = matchStatus === 'SCHEDULED' || matchStatus === 'POSTPONED';
      const statsHome = parseEspnStats(homeObj.statistics);
      const statsAway = parseEspnStats(awayObj.statistics);
      if (matchStatus === 'LIVE' && minute <= 45) {
        if (statsHome.cornersTotal != null && statsHome.cornersFirstHalf == null) {
          statsHome.cornersFirstHalf = statsHome.cornersTotal;
        }
        if (statsAway.cornersTotal != null && statsAway.cornersFirstHalf == null) {
          statsAway.cornersFirstHalf = statsAway.cornersTotal;
        }
      }

      const homeRec = parseEspnRecord(homeObj);
      const awayRec = parseEspnRecord(awayObj);
      const htHome = hideScores ? null : parseFirstHalfGoals(homeObj);
      const htAway = hideScores ? null : parseFirstHalfGoals(awayObj);
      const venueName = compObj?.venue?.fullName ? String(compObj.venue.fullName) : null;
      const venueContext: VenueContext | null = compObj?.venue
        ? {
            name: venueName,
            city: compObj.venue?.address?.city ?? null,
            country: compObj.venue?.address?.country ?? null,
            isArtificialTurf: typeof compObj.venue?.grass === 'boolean' ? !compObj.venue.grass : null
          }
        : null;
      const sbOdds = parseEspnPickcenterOdds(compObj?.odds);
      const tieAggregateNote = compObj?.notes?.[0]?.headline?.trim() || null;
      const homeLeagueRank = homeObj?.curatedRank?.current ?? homeObj?.rank ?? null;
      const awayLeagueRank = awayObj?.curatedRank?.current ?? awayObj?.rank ?? null;

      mapped.push({
        id: `espn_${comp.id}_${evId}`,
        competition: comp,
        season: seasonStr,
        roundOrMatchday:
          ev?.season?.slug ||
          compObj?.notes?.[0]?.headline ||
          (comp.isKnockoutDefault ? 'Fase eliminatoria' : 'Temporada regular'),
        isKnockout: Boolean(comp.isKnockoutDefault),
        status: matchStatus,
        minute,
        clockDisplay: formatClockDisplay(matchStatus, minute, startMs),
        homeTeamId: String(homeObj.team?.id ?? ''),
        homeTeamName: String(homeObj.team?.displayName ?? 'Local'),
        homeShortName: String(
          homeObj.team?.shortDisplayName ?? homeObj.team?.abbreviation ?? 'LOC'
        ),
        homeLogoUrl: homeObj.team?.logo || null,
        awayTeamId: String(awayObj.team?.id ?? ''),
        awayTeamName: String(awayObj.team?.displayName ?? 'Visitante'),
        awayShortName: String(
          awayObj.team?.shortDisplayName ?? awayObj.team?.abbreviation ?? 'VIS'
        ),
        awayLogoUrl: awayObj.team?.logo || null,
        homeScore: hideScores ? null : Number(homeObj.score ?? 0),
        awayScore: hideScores ? null : Number(awayObj.score ?? 0),
        halfTimeHomeScore: htHome,
        halfTimeAwayScore: htAway,
        startTimeIso: startIso,
        startTimeEpochMs: startMs,
        statsHome,
        statsAway,
        events: [],
        timeline: [],
        odds: sbOdds,
        lastUpdatedMs: nowMs,
        dataSource: 'ESPN Live Feed',
        missingMetrics: buildMissingMetricsList(statsHome, statsAway, matchStatus),
        referee: null,
        playerDiscipline: [],
        homeFormSummary: homeRec.summary,
        awayFormSummary: awayRec.summary,
        homeRecord: homeRec.record,
        awayRecord: awayRec.record,
        venueName,
        venueContext,
        homeLeagueRank: typeof homeLeagueRank === 'number' ? homeLeagueRank : null,
        awayLeagueRank: typeof awayLeagueRank === 'number' ? awayLeagueRank : null,
        tieAggregateNote
      });
    }

    return { success: true, matches: mapped };
  } catch {
    return { success: false, matches: [] };
  }
}

export async function enrichEspnMatchSummary(match: MatchSnapshot): Promise<MatchSnapshot> {
  if (match.dataSource === 'API-Football v3') {
    return enrichApiFootballMatchStats(match);
  }
  const rawEventId = match.id.split('_').pop();
  if (!rawEventId) return match;
  try {
    const summary = await fetchEspnJson(`${match.competition.espnSlug}/summary`, { event: rawEventId });
    if (!summary) return match;

    let statsHome = { ...match.statsHome };
    let statsAway = { ...match.statsAway };

    for (const entry of summary?.boxscore?.teams ?? []) {
      const parsed = parseEspnStats(entry?.statistics);
      if (String(entry?.team?.id) === match.homeTeamId) statsHome = mergeStats(statsHome, parsed);
      if (String(entry?.team?.id) === match.awayTeamId) statsAway = mergeStats(statsAway, parsed);
    }

    if ((match.status === 'LIVE' || match.status === 'HALFTIME') && match.minute <= 45) {
      if (statsHome.cornersTotal != null && statsHome.cornersFirstHalf == null) {
        statsHome.cornersFirstHalf = statsHome.cornersTotal;
      }
      if (statsAway.cornersTotal != null && statsAway.cornersFirstHalf == null) {
        statsAway.cornersFirstHalf = statsAway.cornersTotal;
      }
    } else if (match.status === 'LIVE' && match.minute > 45) {
      if (statsHome.cornersTotal != null && statsHome.cornersFirstHalf != null) {
        statsHome.cornersSecondHalf = Math.max(0, statsHome.cornersTotal - statsHome.cornersFirstHalf);
      }
      if (statsAway.cornersTotal != null && statsAway.cornersFirstHalf != null) {
        statsAway.cornersSecondHalf = Math.max(0, statsAway.cornersTotal - statsAway.cornersFirstHalf);
      }
    }

    const rawEvents: MatchEvent[] = [];
    for (const ke of summary?.keyEvents ?? []) {
      const clockText = String(ke?.clock?.displayValue ?? "0'");
      const min = Number(clockText.replace("'", '').split('+')[0]) || 0;
      const typeText = String(ke?.type?.text ?? '');
      const side: TeamSide =
        String(ke?.team?.id) === match.homeTeamId
          ? 'HOME'
          : String(ke?.team?.id) === match.awayTeamId
            ? 'AWAY'
            : 'NEUTRAL';

      let evType: MatchEventType | null = null;
      if (/goal/i.test(typeText)) evType = 'GOAL';
      else if (/red/i.test(typeText)) evType = 'RED_CARD';
      else if (/yellow/i.test(typeText)) evType = 'YELLOW_CARD';
      else if (/substitution/i.test(typeText)) evType = 'SUBSTITUTION';
      else if (/penalty/i.test(typeText)) evType = 'PENALTY';
      if (!evType) continue;

      rawEvents.push({
        minute: min,
        type: evType,
        side,
        playerName: ke?.participants?.[0]?.athlete?.displayName ?? null,
        detail: ke?.text || typeText
      });
    }

    const dedup = deduplicateMatchEvents(rawEvents);
    const officialName = summary?.gameInfo?.officials?.[0]?.displayName?.trim();
    const referee: RefereeInfo | null = officialName ? { name: officialName } : match.referee ?? null;
    const sumVenue = summary?.gameInfo?.venue;
    const venueName = sumVenue?.fullName?.trim() || match.venueName || null;
    const mergedVenueContext: VenueContext = {
      name: venueName ?? match.venueContext?.name ?? null,
      city: sumVenue?.address?.city?.trim() || match.venueContext?.city || null,
      country: sumVenue?.address?.country?.trim() || match.venueContext?.country || null,
      isArtificialTurf:
        typeof sumVenue?.grass === 'boolean' ? !sumVenue.grass : match.venueContext?.isArtificialTurf ?? null,
      attendance: typeof summary?.gameInfo?.attendance === 'number' ? summary.gameInfo.attendance : match.venueContext?.attendance ?? null,
      weatherNote: match.venueContext?.weatherNote ?? null
    };

    // Extract 1H goals from events if not already provided
    let htHome = match.halfTimeHomeScore ?? null;
    let htAway = match.halfTimeAwayScore ?? null;
    if ((htHome == null || htAway == null) && match.minute >= 45 && dedup.length > 0) {
      htHome = dedup.filter((e) => e.type === 'GOAL' && e.side === 'HOME' && e.minute <= 45).length;
      htAway = dedup.filter((e) => e.type === 'GOAL' && e.side === 'AWAY' && e.minute <= 45).length;
    }

    // Extract injuries / absences & confirmed rosters when ESPN provides them
    const parsePos = (rawPos?: string | null): AbsencePosition => {
      const n = String(rawPos ?? '').toUpperCase();
      if (n.includes('GK') || n.includes('GOAL') || n.includes('KEEP')) return 'GOALKEEPER';
      if (n === 'D' || n.includes('DEF') || n.includes('BACK')) return 'DEFENSE';
      if (n === 'M' || n.includes('MID')) return 'MIDFIELD';
      if (n === 'F' || n === 'A' || n.includes('FORW') || n.includes('STRIK') || n.includes('ATT') || n.includes('WING')) {
        return 'ATTACK';
      }
      return 'UNKNOWN';
    };

    const buildAvail = (teamId: string): TeamAvailabilityContext | null => {
      if (!teamId) return null;
      const rosterTeam = (summary?.rosters ?? []).find((r: any) => String(r?.team?.id) === teamId);
      const startersCount = Array.isArray(rosterTeam?.roster)
        ? rosterTeam.roster.filter((item: any) => item?.starter === true).length
        : 0;
      const formation = rosterTeam?.formation ? String(rosterTeam.formation).trim() : null;
      const teamInjuries = (summary?.injuries ?? []).find((t: any) => String(t?.team?.id) === teamId)?.injuries ?? [];
      const absences: AbsenceEntry[] = teamInjuries
        .map((entry: any) => {
          const name = String(entry?.athlete?.displayName ?? '').trim();
          if (!name) return null;
          const posRaw = entry?.athlete?.position?.abbreviation ?? entry?.athlete?.position?.name ?? '';
          return {
            playerName: name,
            position: parsePos(posRaw),
            status: String(entry?.status ?? 'Out').trim() || 'Out'
          };
        })
        .filter((x: AbsenceEntry | null): x is AbsenceEntry => x != null);
      if (!rosterTeam && absences.length === 0) return null;
      return {
        confirmedFormation: formation,
        lineupConfirmed: startersCount >= 9,
        startersCount,
        absences
      };
    };

    const homeAvailability = buildAvail(match.homeTeamId) ?? match.homeAvailability ?? null;
    const awayAvailability = buildAvail(match.awayTeamId) ?? match.awayAvailability ?? null;

    const injuryItems: string[] = [];
    for (const teamInj of summary?.injuries ?? []) {
      const tName = teamInj?.team?.displayName ?? '';
      const count = Array.isArray(teamInj?.injuries) ? teamInj.injuries.length : 0;
      if (tName && count > 0) injuryItems.push(`${tName}: ${count} bajas/dudas`);
    }
    const absencesNote = injuryItems.length > 0 ? injuryItems.join(' • ') : match.absencesNote ?? null;

    // Extract concise H2H summary when ESPN provides recent meetings
    const h2hGames: any[] = summary?.headToHeadGames?.[0]?.events ?? [];
    let headToHeadSummary = match.headToHeadSummary ?? null;
    if (h2hGames.length > 0) {
      const sample = h2hGames.slice(0, 5);
      const scores = sample
        .map((g) => g?.score)
        .filter((s) => typeof s === 'string' && s.trim().length > 0);
      if (scores.length > 0) {
        headToHeadSummary = `Últimos ${scores.length} H2H: ${scores.join(', ')}`;
      }
    }

    const espnOdds =
      match.odds ??
      parseEspnPickcenterOdds(summary?.pickcenter) ??
      parseEspnPickcenterOdds(summary?.odds);

    return {
      ...match,
      statsHome,
      statsAway,
      halfTimeHomeScore: htHome,
      halfTimeAwayScore: htAway,
      events: dedup,
      odds: espnOdds,
      lastUpdatedMs: Date.now(),
      missingMetrics: buildMissingMetricsList(statsHome, statsAway, match.status),
      referee,
      playerDiscipline: extractBookedPlayersFromEvents(match, dedup),
      venueName,
      absencesNote,
      headToHeadSummary,
      venueContext: mergedVenueContext,
      homeAvailability,
      awayAvailability
    };
  } catch {
    return match;
  }
}

const TEAM_STOP_WORDS = new Set([
  'fc', 'cf', 'sc', 'ac', 'cd', 'ca', 'ud', 'rc', 'club', 'de', 'del', 'la', 'los', 'las', 'el',
  'afc', 'ssc', 'as', 'sv', 'fk', 'nk', 'sd', 'rcd', 'vfl', 'vfb', 'tsg', 'rb', 'ogc', 'osc'
]);

function normalizeTeamTokens(raw: string): string[] {
  return raw
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .split(/\s+/)
    .filter((t) => t.length >= 2 && !TEAM_STOP_WORDS.has(t));
}

function teamNamesMatch(a: string, b: string): boolean {
  const normA = a
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .trim();
  const normB = b
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .trim();
  if (!normA || !normB) return false;
  if (normA === normB || normA.includes(normB) || normB.includes(normA)) return true;

  const tokA = normalizeTeamTokens(a);
  const tokB = normalizeTeamTokens(b);
  if (tokA.length === 0 || tokB.length === 0) return false;
  const setB = new Set(tokB);
  const overlap = tokA.filter((t) => setB.has(t) || tokB.some((tb) => tb.startsWith(t) || t.startsWith(tb)));
  const minLen = Math.min(tokA.length, tokB.length);
  return overlap.length >= Math.max(1, minLen === 1 ? 1 : Math.ceil(minLen * 0.7));
}

async function fetchOddsForCompetitions(
  competitions: CompetitionInfo[],
  oddsApiKey: string,
  useServerProxy: boolean,
  serverOddsConfigured: boolean
): Promise<Map<string, BookmakerOdds>> {
  const oddsMap = new Map<string, BookmakerOdds>();
  const canUseProxy = useServerProxy && (serverOddsConfigured || Boolean(oddsApiKey));
  if (!oddsApiKey && !canUseProxy) return oddsMap;
  const sportKeys = Array.from(
    new Set(competitions.map((c) => c.oddsApiSportKey).filter((k): k is string => Boolean(k)))
  ).slice(0, 12);

  await mapWithConcurrency(sportKeys, 4, async (sportKey) => {
    try {
      let events: any[] = [];
      if (canUseProxy) {
        const headers: Record<string, string> = {};
        if (oddsApiKey) headers['x-odds-api-key'] = oddsApiKey;
        const resp = await fetchWithTimeout(
          `/api/odds?sportKey=${encodeURIComponent(sportKey)}`,
          { headers },
          8000
        );
        if (resp.ok) {
          const payload = await resp.json();
          if (Array.isArray(payload?.events)) events = payload.events;
        }
      } else if (oddsApiKey) {
        const url = `https://api.the-odds-api.com/v4/sports/${sportKey}/odds/?apiKey=${encodeURIComponent(oddsApiKey)}&regions=eu,uk&markets=h2h,totals&oddsFormat=decimal`;
        const resp = await fetchWithTimeout(url, undefined, 8000);
        if (resp.ok) {
          const data = await resp.json();
          if (Array.isArray(data)) events = data;
        }
      }

        const now = Date.now();
        for (const ev of events) {
          const home = String(ev?.home_team ?? '').trim();
          const away = String(ev?.away_team ?? '').trim();
          const bm = ev?.bookmakers?.[0];
          if (!home || !away || !bm) continue;
          const h2h = bm.markets?.find((m: any) => m.key === 'h2h')?.outcomes ?? [];
          const totals = bm.markets?.find((m: any) => m.key === 'totals')?.outcomes ?? [];
          const homeWin =
            h2h.find((o: any) => teamNamesMatch(String(o.name ?? ''), home))?.price ?? null;
          const awayWin =
            h2h.find((o: any) => teamNamesMatch(String(o.name ?? ''), away))?.price ?? null;
          const draw = h2h.find((o: any) => /draw/i.test(String(o.name ?? '')))?.price ?? null;
          const findTotal = (kind: 'over' | 'under', pt: number) =>
            totals.find(
              (o: any) =>
                new RegExp(`^${kind}$`, 'i').test(String(o.name ?? '').trim()) &&
                Math.abs(Number(o.point) - pt) < 0.01
            )?.price ?? null;

          oddsMap.set(`${home.toLowerCase()}_vs_${away.toLowerCase()}`, {
            bookmakerName: bm.title || 'Bookmaker',
            sourceName: 'The Odds API v4',
            updatedAtEpochMs: now,
            homeWin,
            draw,
            awayWin,
            over15: findTotal('over', 1.5),
            under15: findTotal('under', 1.5),
            over25: findTotal('over', 2.5),
            under25: findTotal('under', 2.5),
            over35: findTotal('over', 3.5),
            under35: findTotal('under', 3.5)
          });
        }
      } catch {
        // ignore network issues
      }
  });
  return oddsMap;
}

function parseApiFootballStats(items: any[] | undefined): TeamStats {
  if (!Array.isArray(items) || items.length === 0) return {};
  const map = new Map<string, unknown>();
  for (const entry of items) {
    if (entry?.type) map.set(String(entry.type).trim(), entry.value);
  }
  const toInt = (k: string): number | null => {
    const raw = map.get(k);
    if (raw == null) return null;
    const n = Number(String(raw).replace('%', '').trim());
    return Number.isFinite(n) ? Math.round(n) : null;
  };
  const toFloat = (k: string): number | null => {
    const raw = map.get(k);
    if (raw == null) return null;
    const n = Number(String(raw).trim());
    return Number.isFinite(n) ? n : null;
  };
  return {
    possessionPct: toInt('Ball Possession'),
    shotsTotal: toInt('Total Shots'),
    shotsOnTarget: toInt('Shots on Goal'),
    shotsOffTarget: toInt('Shots off Goal'),
    shotsBlocked: toInt('Blocked Shots'),
    cornersTotal: toInt('Corner Kicks'),
    fouls: toInt('Fouls'),
    yellowCards: toInt('Yellow Cards'),
    redCards: toInt('Red Cards'),
    expectedGoals: toFloat('expected_goals')
  };
}

function mapApiFootballEvents(events: any[] | undefined, homeId: string, awayId: string): MatchEvent[] {
  if (!Array.isArray(events)) return [];
  const mapped: MatchEvent[] = [];
  for (const ev of events) {
    const tId = String(ev?.team?.id ?? '');
    const side: TeamSide = tId === homeId ? 'HOME' : tId === awayId ? 'AWAY' : 'NEUTRAL';
    const rawType = String(ev?.type ?? '');
    const rawDetail = String(ev?.detail ?? '');
    let evType: MatchEventType | null = null;
    if (/^goal$/i.test(rawType)) evType = 'GOAL';
    else if (/red/i.test(rawDetail)) evType = 'RED_CARD';
    else if (/^card$/i.test(rawType) || /yellow/i.test(rawDetail)) evType = 'YELLOW_CARD';
    else if (/^subst$/i.test(rawType)) evType = 'SUBSTITUTION';
    else if (/penalty/i.test(rawDetail)) evType = 'PENALTY';
    if (!evType) continue;
    mapped.push({
      minute: Number(ev?.time?.elapsed ?? 0) || 0,
      type: evType,
      side,
      playerName: ev?.player?.name ?? null,
      detail: rawDetail || rawType
    });
  }
  return deduplicateMatchEvents(mapped);
}

async function fetchFromApiFootball(
  competitions: CompetitionInfo[],
  dateWindow: DateWindowFilter,
  apiFootballKey: string,
  useServerProxy: boolean
): Promise<{ success: boolean; rateLimited: boolean; matches: MatchSnapshot[] }> {
  if (!apiFootballKey && (!useServerProxy || !getServerProvidersStatus().apiFootball)) {
    return { success: false, rateLimited: false, matches: [] };
  }
  if (!useServerProxy) {
    return { success: false, rateLimited: false, matches: [] };
  }
  try {
    const isoDate = formatIsoDate(dateWindow);
    const headers: Record<string, string> = {};
    if (apiFootballKey) headers['x-api-football-key'] = apiFootballKey;
    const resp = await fetchWithTimeout(
      `/api/football?provider=api_football&endpoint=fixtures&date=${encodeURIComponent(isoDate)}`,
      { headers },
      8000
    );
    if (!resp.ok) return { success: false, rateLimited: false, matches: [] };
    const payload = await resp.json();
    if (payload?.rateLimited) return { success: false, rateLimited: true, matches: [] };
    if (!payload?.configured) return { success: false, rateLimited: false, matches: [] };

    const byAfId = new Map(competitions.map((c) => [c.apiFootballId, c]));
    const nowMs = Date.now();
    const mapped: MatchSnapshot[] = [];

    for (const item of payload?.response ?? []) {
      const league = item?.league;
      const comp = byAfId.get(Number(league?.id));
      const fixture = item?.fixture;
      const fixId = fixture?.id != null ? String(fixture.id) : '';
      const homeT = item?.teams?.home;
      const awayT = item?.teams?.away;
      if (!comp || !fixId || !homeT || !awayT) continue;

      const shortStatus = String(fixture?.status?.short ?? 'NS');
      const elapsed = Number(fixture?.status?.elapsed ?? 0) || 0;
      let matchStatus: MatchStatus = 'SCHEDULED';
      if (['1H', '2H', 'ET', 'P', 'LIVE'].includes(shortStatus)) matchStatus = 'LIVE';
      else if (['HT', 'BT'].includes(shortStatus)) matchStatus = 'HALFTIME';
      else if (['PST', 'CANC', 'ABD', 'SUSP'].includes(shortStatus)) matchStatus = 'POSTPONED';
      else if (['FT', 'AET', 'PEN'].includes(shortStatus)) matchStatus = 'FINISHED';

      const dateIso = String(fixture?.date ?? '');
      const startMs = fixture?.timestamp ? Number(fixture.timestamp) * 1000 : Date.parse(dateIso) || 0;
      const homeId = String(homeT.id ?? '');
      const awayId = String(awayT.id ?? '');
      const statsByTeamId = new Map<string, any>();
      for (const st of item?.statistics ?? []) {
        statsByTeamId.set(String(st?.team?.id ?? ''), st?.statistics);
      }
      const statsHome = parseApiFootballStats(statsByTeamId.get(homeId));
      const statsAway = parseApiFootballStats(statsByTeamId.get(awayId));
      const events = mapApiFootballEvents(item?.events, homeId, awayId);
      const refRaw = typeof fixture?.referee === 'string' ? fixture.referee.trim() : '';
      const hideScores = matchStatus === 'SCHEDULED' || matchStatus === 'POSTPONED';

      mapped.push({
        id: `af_${comp.id}_${fixId}`,
        competition: comp,
        season: String(league?.season ?? '2026'),
        roundOrMatchday: String(league?.round ?? 'Jornada'),
        isKnockout: Boolean(comp.isKnockoutDefault) || /final|quarter|semi/i.test(String(league?.round ?? '')),
        status: matchStatus,
        minute: elapsed,
        clockDisplay: formatClockDisplay(matchStatus, elapsed, startMs),
        homeTeamId: homeId,
        homeTeamName: String(homeT.name ?? 'Local'),
        homeShortName: String(homeT.name ?? 'Local').slice(0, 12),
        homeLogoUrl: homeT.logo || null,
        awayTeamId: awayId,
        awayTeamName: String(awayT.name ?? 'Visitante'),
        awayShortName: String(awayT.name ?? 'Visitante').slice(0, 12),
        awayLogoUrl: awayT.logo || null,
        homeScore: hideScores ? null : item?.goals?.home ?? null,
        awayScore: hideScores ? null : item?.goals?.away ?? null,
        halfTimeHomeScore: hideScores ? null : item?.score?.halftime?.home ?? null,
        halfTimeAwayScore: hideScores ? null : item?.score?.halftime?.away ?? null,
        startTimeIso: dateIso,
        startTimeEpochMs: startMs,
        statsHome,
        statsAway,
        events,
        timeline: [],
        odds: null,
        lastUpdatedMs: nowMs,
        dataSource: 'API-Football v3',
        missingMetrics: buildMissingMetricsList(statsHome, statsAway, matchStatus),
        referee: refRaw ? { name: refRaw } : null,
        playerDiscipline: [],
        venueName: fixture?.venue?.name ?? null,
        venueContext: fixture?.venue
          ? {
              name: fixture.venue?.name ?? null,
              city: fixture.venue?.city ?? null
            }
          : null
      });
    }
    return { success: true, rateLimited: false, matches: mapped };
  } catch {
    return { success: false, rateLimited: false, matches: [] };
  }
}

async function enrichApiFootballMatchStats(match: MatchSnapshot): Promise<MatchSnapshot> {
  const server = getServerProvidersStatus();
  const keys = loadProviderKeys();
  if (!server.serverProxy || (!server.apiFootball && !keys.apiFootballKey)) return match;
  const fixId = match.id.split('_').pop();
  if (!fixId || !/^[0-9]+$/.test(fixId)) return match;
  try {
    const headers: Record<string, string> = {};
    if (keys.apiFootballKey) headers['x-api-football-key'] = keys.apiFootballKey;
    const [statsResp, eventsResp] = await Promise.all([
      fetchWithTimeout(
        `/api/football?provider=api_football&endpoint=statistics&fixture=${encodeURIComponent(fixId)}`,
        { headers },
        8000
      ),
      fetchWithTimeout(
        `/api/football?provider=api_football&endpoint=events&fixture=${encodeURIComponent(fixId)}`,
        { headers },
        8000
      )
    ]);
    let statsHome = { ...match.statsHome };
    let statsAway = { ...match.statsAway };
    if (statsResp.ok) {
      const stJson = await statsResp.json();
      for (const entry of stJson?.response ?? []) {
        const tId = String(entry?.team?.id ?? '');
        const parsed = parseApiFootballStats(entry?.statistics);
        if (tId === match.homeTeamId) statsHome = mergeStats(statsHome, parsed);
        if (tId === match.awayTeamId) statsAway = mergeStats(statsAway, parsed);
      }
    }
    let events = match.events;
    if (eventsResp.ok) {
      const evJson = await eventsResp.json();
      const mapped = mapApiFootballEvents(evJson?.response, match.homeTeamId, match.awayTeamId);
      if (mapped.length > 0) events = mapped;
    }
    return {
      ...match,
      statsHome,
      statsAway,
      events,
      playerDiscipline: extractBookedPlayersFromEvents(match, events),
      lastUpdatedMs: Date.now(),
      missingMetrics: buildMissingMetricsList(statsHome, statsAway, match.status)
    };
  } catch {
    return match;
  }
}

function mergeProviderMatches(
  espnMatches: MatchSnapshot[],
  secondaryMatches: MatchSnapshot[]
): MatchSnapshot[] {
  if (secondaryMatches.length === 0) return espnMatches;
  const merged = [...espnMatches];
  for (const sec of secondaryMatches) {
    const idx = merged.findIndex(
      (base) =>
        base.competition.id === sec.competition.id &&
        teamNamesMatch(base.homeTeamName, sec.homeTeamName) &&
        teamNamesMatch(base.awayTeamName, sec.awayTeamName)
    );
    if (idx >= 0) {
      const base = merged[idx];
      merged[idx] = {
        ...base,
        statsHome: mergeStats(base.statsHome, sec.statsHome),
        statsAway: mergeStats(base.statsAway, sec.statsAway),
        referee: base.referee ?? sec.referee ?? null,
        venueName: base.venueName ?? sec.venueName ?? null,
        venueContext: base.venueContext ?? sec.venueContext ?? null,
        events: base.events.length > 0 ? base.events : sec.events
      };
    } else {
      merged.push(sec);
    }
  }
  return merged;
}

function attachRealOdds(match: MatchSnapshot, oddsMap: Map<string, BookmakerOdds>): MatchSnapshot {
  if (oddsMap.size === 0) return match;
  for (const [k, val] of oddsMap.entries()) {
    const [oh, oa] = k.split('_vs_');
    if (oh && oa && teamNamesMatch(match.homeTeamName, oh) && teamNamesMatch(match.awayTeamName, oa)) {
      return { ...match, odds: val };
    }
  }
  return match;
}

export async function fetchLiveCompetitions(
  competitions: CompetitionInfo[],
  dateWindow: DateWindowFilter
): Promise<{ matches: MatchSnapshot[]; diagnostics: FeedDiagnostics }> {
  const keys = loadProviderKeys();
  const serverStatus = await probeServerProviders();
  const dateParam = formatDateParam(dateWindow);

  const hasApiFootball = Boolean(keys.apiFootballKey || serverStatus.apiFootball);
  const hasSportmonks = Boolean(keys.sportmonksToken || serverStatus.sportmonks);
  const hasSportradar = Boolean(keys.sportradarKey || serverStatus.sportradar);
  const hasOddsApi = Boolean(keys.oddsApiKey || serverStatus.oddsApi);

  const [espnResults, afResult] = await Promise.all([
    mapWithConcurrency(competitions, 8, (c) => fetchEspnScoreboard(c, dateParam)),
    hasApiFootball
      ? fetchFromApiFootball(competitions, dateWindow, keys.apiFootballKey, serverStatus.serverProxy)
      : Promise.resolve({ success: false, rateLimited: false, matches: [] as MatchSnapshot[] })
  ]);

  let anySuccess = afResult.success;
  let rawCollected: MatchSnapshot[] = [];
  const existingIds = new Set<string>();
  const activeComps: CompetitionInfo[] = [];
  espnResults.forEach((res, idx) => {
    if (res.success) anySuccess = true;
    if (res.matches.length > 0) activeComps.push(competitions[idx]);
    for (const m of res.matches) {
      if (!existingIds.has(m.id)) {
        existingIds.add(m.id);
        rawCollected.push(m);
      }
    }
  });

  if (afResult.matches.length > 0) {
    rawCollected = mergeProviderMatches(rawCollected, afResult.matches);
    afResult.matches.forEach((m) => activeComps.push(m.competition));
  }

  // Ping optional live providers configured on Vercel so diagnostics & live stream coverage stay synced
  if (serverStatus.serverProxy && dateWindow === 'TODAY' && (hasSportmonks || hasSportradar)) {
    await Promise.all([
      hasSportmonks
        ? fetchWithTimeout(
            '/api/football?provider=sportmonks',
            { headers: keys.sportmonksToken ? { 'x-sportmonks-token': keys.sportmonksToken } : {} },
            6000
          ).catch(() => null)
        : Promise.resolve(null),
      hasSportradar
        ? fetchWithTimeout(
            '/api/football?provider=sportradar',
            { headers: keys.sportradarKey ? { 'x-sportradar-key': keys.sportradarKey } : {} },
            6000
          ).catch(() => null)
        : Promise.resolve(null)
    ]);
  }

  // If TODAY has < 4 LIVE/HALFTIME/SCHEDULED matches, automatically expand with TOMORROW / WEEK upcoming fixtures
  const countActiveOrUpcoming = () =>
    rawCollected.filter((m) => m.status === 'LIVE' || m.status === 'HALFTIME' || m.status === 'SCHEDULED').length;

  if (dateWindow === 'TODAY' && countActiveOrUpcoming() < 4) {
    const tomorrowParam = formatDateParam('TOMORROW');
    const tomorrowResults = await mapWithConcurrency(competitions, 8, (c) =>
      fetchEspnScoreboard(c, tomorrowParam)
    );
    tomorrowResults.forEach((res, idx) => {
      if (res.success) anySuccess = true;
      if (res.matches.length > 0) activeComps.push(competitions[idx]);
      for (const m of res.matches) {
        if (!existingIds.has(m.id)) {
          existingIds.add(m.id);
          rawCollected.push(m);
        }
      }
    });

    if (countActiveOrUpcoming() < 4) {
      const weekParam = formatDateParam('WEEK');
      const weekResults = await mapWithConcurrency(competitions.slice(0, 16), 6, (c) =>
        fetchEspnScoreboard(c, weekParam)
      );
      weekResults.forEach((res, idx) => {
        if (res.success) anySuccess = true;
        if (res.matches.length > 0) activeComps.push(competitions[idx]);
        for (const m of res.matches) {
          if (!existingIds.has(m.id)) {
            existingIds.add(m.id);
            rawCollected.push(m);
          }
        }
      });
    }
  }

  const dedupActiveComps = Array.from(new Map(activeComps.map((c) => [c.id, c])).values());

  // Prioritize Odds API calls strictly for competitions that actually have matches in this window
  const oddsMap = await fetchOddsForCompetitions(
    dedupActiveComps.length > 0 ? dedupActiveComps : competitions,
    keys.oddsApiKey,
    serverStatus.serverProxy,
    serverStatus.oddsApi
  );

  const statusOrder: Record<MatchStatus, number> = {
    LIVE: 0,
    HALFTIME: 1,
    SCHEDULED: 2,
    POSTPONED: 3,
    FINISHED: 4
  };
  const preSorted = rawCollected.sort(
    (a, b) => statusOrder[a.status] - statusOrder[b.status] || a.startTimeEpochMs - b.startTimeEpochMs
  );

  // Enrich LIVE, HALFTIME, and soonest SCHEDULED matches with bounded concurrency (details load on open too)
  const enriched = await mapWithConcurrency(preSorted, 6, async (m, idx) => {
    const withOdds = attachRealOdds(m, oddsMap);
    if (
      withOdds.status === 'LIVE' ||
      withOdds.status === 'HALFTIME' ||
      (withOdds.status === 'SCHEDULED' && idx < 14) ||
      (withOdds.status === 'FINISHED' && idx < 4)
    ) {
      return enrichEspnMatchSummary(withOdds);
    }
    return withOdds;
  });

  const timelines = loadTimelinesMap();
  const withTimelines = enriched.map((m) => {
    const pts =
      m.status === 'LIVE'
        ? recordLiveSnapshot(m, timelines)
        : timelines[m.id] ?? [];
    return { ...m, timeline: pts };
  });
  saveTimelinesMap(timelines);

  const sorted = withTimelines.sort(
    (a, b) => statusOrder[a.status] - statusOrder[b.status] || a.startTimeEpochMs - b.startTimeEpochMs
  );

  const hasPickcenterOdds = sorted.some((m) => m.odds != null);
  const resolvedOddsSource = hasOddsApi
    ? 'The Odds API v4 (activa)'
    : hasPickcenterOdds
      ? `ESPN Pickcenter (${sorted.find((m) => m.odds != null)?.odds?.bookmakerName ?? 'DraftKings'})`
      : 'Cuotas no disponibles para esta jornada';

  const activePrimarySource: DataProviderSource =
    hasApiFootball && afResult.matches.length > 0 ? 'API-Football v3' : 'ESPN Live Feed';

  const now = Date.now();
  if (anySuccess) {
    try {
      localStorage.setItem(CACHE_STORAGE_KEY, JSON.stringify(sorted.slice(0, 120)));
    } catch {
      // ignore
    }
    return {
      matches: sorted,
      diagnostics: {
        connectionStatus: afResult.rateLimited ? 'LÍMITE DE CUOTA' : 'CONECTADO',
        primarySource: activePrimarySource,
        oddsSource: resolvedOddsSource,
        lastUpdatedMs: now,
        statusDetail:
          sorted.length === 0
            ? `Conectado (${activePrimarySource}). Sin partidos programados para la fecha seleccionada.`
            : `Conectado (${activePrimarySource}${hasApiFootball && activePrimarySource === 'ESPN Live Feed' ? ' + API-Football' : ''}). ${sorted.length} partidos sincronizados.`,
        apiFootballConfigured: hasApiFootball,
        sportmonksConfigured: hasSportmonks,
        sportradarConfigured: hasSportradar,
        oddsApiConfigured: hasOddsApi || hasPickcenterOdds,
        serverProxyConnected: serverStatus.serverProxy
      }
    };
  }

  // Fallback to browser cache only if network failed
  let cached: MatchSnapshot[] = [];
  try {
    const raw = localStorage.getItem(CACHE_STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw);
      if (Array.isArray(parsed)) {
        cached = parsed.filter(isValidCachedMatch);
      }
    }
  } catch {
    cached = [];
  }

  return {
    matches: cached,
    diagnostics: {
      connectionStatus: 'SIN CONEXIÓN',
      primarySource: 'Caché Local (Browser)',
      oddsSource: hasOddsApi ? 'The Odds API v4' : 'Sin cuotas en caché',
      lastUpdatedMs: cached[0]?.lastUpdatedMs ?? 0,
      statusDetail:
        cached.length > 0
          ? `Sin conexión actual. Mostrando ${cached.length} registros reales en caché local.`
          : 'No se pudo conectar con la API deportiva. Verifica tu conexión o reintenta.',
      apiFootballConfigured: hasApiFootball,
      sportmonksConfigured: hasSportmonks,
      sportradarConfigured: hasSportradar,
      oddsApiConfigured: hasOddsApi,
      serverProxyConnected: serverStatus.serverProxy
    }
  };
}

async function fetchScheduleEventsForSlug(
  leagueSlug: string,
  teamId: string,
  fallbackCompName: string
): Promise<{ completed: HistoricalMatchSummary[]; upcoming: UpcomingFixtureSummary[] }> {
  try {
    const data = await fetchEspnJson(`${leagueSlug}/teams/${encodeURIComponent(teamId)}/schedule`);
    if (!data) return { completed: [], upcoming: [] };
    const completed: HistoricalMatchSummary[] = [];
    const upcoming: UpcomingFixtureSummary[] = [];
    const nowMs = Date.now();
    for (const ev of data?.events ?? []) {
      const compObj = ev?.competitions?.[0];
      const rawDate = String(ev?.date ?? '');
      const epochMs = rawDate ? Date.parse(rawDate) : NaN;
      const compLabel = String(ev?.league?.abbreviation ?? ev?.league?.shortName ?? fallbackCompName);
      if (!compObj?.status?.type?.completed) {
        if (Number.isFinite(epochMs) && epochMs > nowMs + 3_600_000) {
          const slugLower = `${ev?.league?.slug ?? ''} ${compLabel}`.toLowerCase();
          const isPriorityCup = ['champions', 'europa', 'libertadores', 'sudamericana', 'copa', 'cup', 'uefa', 'conmebol'].some(
            (kw) => slugLower.includes(kw)
          );
          upcoming.push({
            matchId: String(ev?.id ?? ''),
            dateEpochMs: epochMs,
            competitionName: compLabel,
            isHigherPriorityCup: isPriorityCup
          });
        }
        continue;
      }
      const competitors: any[] = compObj?.competitors ?? [];
      if (competitors.length < 2) continue;
      const selfComp = competitors.find((c) => String(c?.team?.id) === teamId);
      const oppComp = competitors.find((c) => String(c?.team?.id) !== teamId);
      if (!selfComp || !oppComp) continue;
      const gf = Number(selfComp.score?.value ?? selfComp.score);
      const ga = Number(oppComp.score?.value ?? oppComp.score);
      if (!Number.isFinite(gf) || !Number.isFinite(ga)) continue;

      completed.push({
        matchId: String(ev?.id ?? ''),
        dateIso: rawDate.slice(0, 10),
        competitionName: compLabel,
        opponentName: String(oppComp.team?.displayName ?? 'Rival'),
        isHome: selfComp.homeAway === 'home',
        goalsFor: gf,
        goalsAgainst: ga,
        eventEpochMs: Number.isFinite(epochMs) ? epochMs : null
      });
    }
    return { completed, upcoming };
  } catch {
    return { completed: [], upcoming: [] };
  }
}

async function fetchPastMatchTeamBoxscore(
  matchId: string,
  teamId: string
): Promise<TeamStats | null> {
  if (!matchId || !teamId) return null;
  const cached = espnBoxscoreMemoryCache.get(matchId);
  if (cached && Date.now() - cached.fetchedAt < TEAM_HISTORY_CACHE_TTL_MS) {
    return cached.teamsById[teamId] ?? null;
  }
  try {
    const summary = await fetchEspnJson('all/summary', { event: matchId });
    if (!summary) return null;
    const teamsById: Record<string, TeamStats> = {};
    for (const entry of summary?.boxscore?.teams ?? []) {
      const id = String(entry?.team?.id ?? '');
      if (!id) continue;
      teamsById[id] = parseEspnStats(entry?.statistics);
    }
    espnBoxscoreMemoryCache.set(matchId, { fetchedAt: Date.now(), teamsById });
    return teamsById[teamId] ?? null;
  } catch {
    return null;
  }
}

export async function fetchTeamHistory(
  competition: CompetitionInfo,
  teamId: string,
  teamName: string,
  limit: number = 10,
  enrichBoxscores: boolean = false
): Promise<TeamHistoricalProfile | null> {
  if (!teamId) return null;
  const cacheKey = `${competition.espnSlug}:${teamId}:${limit}:${enrichBoxscores ? 'full' : 'lite'}`;
  const cached = teamHistoryMemoryCache.get(cacheKey);
  if (cached && Date.now() - cached.fetchedAt < TEAM_HISTORY_CACHE_TTL_MS) {
    return cached.profile;
  }

  try {
    const byMatchId = new Map<string, HistoricalMatchSummary>();
    const upcomingById = new Map<string, UpcomingFixtureSummary>();
    const addScheduleRes = (res: { completed: HistoricalMatchSummary[]; upcoming: UpcomingFixtureSummary[] }) => {
      for (const item of res.completed) {
        if (item.matchId && !byMatchId.has(item.matchId)) {
          byMatchId.set(item.matchId, item);
        }
      }
      for (const up of res.upcoming) {
        if (up.matchId && !upcomingById.has(up.matchId)) {
          upcomingById.set(up.matchId, up);
        }
      }
    };

    // 1. Primary competition schedule
    addScheduleRes(await fetchScheduleEventsForSlug(competition.espnSlug, teamId, competition.shortName));

    // 2. If Cup or sparse (< 6 completed), query ESPN all-competitions schedule
    if (byMatchId.size < 6) {
      addScheduleRes(await fetchScheduleEventsForSlug('all', teamId, competition.shortName));
    }

    // 3. If still < 6 (e.g. Bayern in `all`), resolve team's default domestic league slug
    if (byMatchId.size < 6) {
      try {
        const teamJson = await fetchEspnJson(`all/teams/${encodeURIComponent(teamId)}`);
        if (teamJson) {
          const defSlug = String(teamJson?.team?.defaultLeague?.slug ?? '').trim();
          if (defSlug && defSlug !== competition.espnSlug) {
            addScheduleRes(await fetchScheduleEventsForSlug(defSlug, teamId, defSlug.toUpperCase()));
          }
        }
      } catch {
        // ignore optional defaultLeague lookup error
      }
    }

    const sortedAll = Array.from(byMatchId.values()).sort((a, b) => a.dateIso.localeCompare(b.dateIso));
    let recent = sortedAll.slice(-limit).reverse();
    if (recent.length === 0) {
      teamHistoryMemoryCache.set(cacheKey, { fetchedAt: Date.now(), profile: null });
      return null;
    }

    let avgCorners: number | null = null;
    let avgShots: number | null = null;
    let avgShotsOnTarget: number | null = null;
    let avgCards: number | null = null;

    if (enrichBoxscores) {
      const boxTargets = recent.slice(0, 4);
      const boxResults = await Promise.all(
        boxTargets.map((m) => fetchPastMatchTeamBoxscore(m.matchId, teamId))
      );
      const boxById = new Map<string, TeamStats>();
      boxTargets.forEach((m, idx) => {
        if (boxResults[idx]) boxById.set(m.matchId, boxResults[idx]!);
      });
      recent = recent.map((m) => {
        const st = boxById.get(m.matchId);
        if (!st) return m;
        const cards =
          st.yellowCards != null || st.redCards != null
            ? (st.yellowCards ?? 0) + (st.redCards ?? 0)
            : null;
        return {
          ...m,
          cornersFor: st.cornersTotal ?? null,
          shotsFor: st.shotsTotal ?? null,
          shotsOnTargetFor: st.shotsOnTarget ?? null,
          cardsFor: cards
        };
      });

      const cornersVals = recent.map((m) => m.cornersFor).filter((v): v is number => v != null);
      const shotsVals = recent.map((m) => m.shotsFor).filter((v): v is number => v != null);
      const sotVals = recent.map((m) => m.shotsOnTargetFor).filter((v): v is number => v != null);
      const cardsVals = recent.map((m) => m.cardsFor).filter((v): v is number => v != null);

      const avgOrNull = (arr: number[]) =>
        arr.length >= 2 ? arr.reduce((a, b) => a + b, 0) / arr.length : null;

      avgCorners = avgOrNull(cornersVals);
      avgShots = avgOrNull(shotsVals);
      avgShotsOnTarget = avgOrNull(sotVals);
      avgCards = avgOrNull(cardsVals);
    }

    const last5 = recent.slice(0, 5);
    const homeMatches = recent.filter((m) => m.isHome);
    const awayMatches = recent.filter((m) => !m.isHome);
    const avg = (arr: number[]) => arr.reduce((a, b) => a + b, 0) / arr.length;

    const upcomingSorted = Array.from(upcomingById.values())
      .sort((a, b) => a.dateEpochMs - b.dateEpochMs)
      .slice(0, 3);

    const profile: TeamHistoricalProfile = {
      teamId,
      teamName,
      sampleSize: recent.length,
      matches: recent,
      avgGoalsFor: avg(recent.map((m) => m.goalsFor)),
      avgGoalsAgainst: avg(recent.map((m) => m.goalsAgainst)),
      last5AvgGoalsFor: last5.length ? avg(last5.map((m) => m.goalsFor)) : null,
      last5AvgGoalsAgainst: last5.length ? avg(last5.map((m) => m.goalsAgainst)) : null,
      homeAvgGoalsFor: homeMatches.length ? avg(homeMatches.map((m) => m.goalsFor)) : null,
      homeAvgGoalsAgainst: homeMatches.length ? avg(homeMatches.map((m) => m.goalsAgainst)) : null,
      awayAvgGoalsFor: awayMatches.length ? avg(awayMatches.map((m) => m.goalsFor)) : null,
      awayAvgGoalsAgainst: awayMatches.length ? avg(awayMatches.map((m) => m.goalsAgainst)) : null,
      avgCorners,
      avgShots,
      avgShotsOnTarget,
      avgCards,
      dataSource: 'ESPN Live Feed',
      missingNote:
        avgCorners != null
          ? `Promedios completos desde ${recent.length}P oficiales y estadísticas reales recientes (córners/remates/tarjetas).`
          : 'El calendario histórico de ESPN provee goles, últimos 5/10 y localía/visita; abre la ficha del partido para cargar boxscores detallados.',
      upcomingFixtures: upcomingSorted
    };
    teamHistoryMemoryCache.set(cacheKey, { fetchedAt: Date.now(), profile });
    return profile;
  } catch {
    return null;
  }
}

export async function fetchTeamHistoriesForMatches(
  matches: MatchSnapshot[],
  maxMatches: number = 16
): Promise<Record<string, { home: TeamHistoricalProfile | null; away: TeamHistoricalProfile | null }>> {
  const targets = matches
    .filter((m) => m.status !== 'FINISHED' && m.status !== 'POSTPONED')
    .sort((a, b) => {
      const aLive = a.status === 'LIVE' || a.status === 'HALFTIME' ? 0 : 1;
      const bLive = b.status === 'LIVE' || b.status === 'HALFTIME' ? 0 : 1;
      return aLive - bLive || a.startTimeEpochMs - b.startTimeEpochMs;
    })
    .slice(0, maxMatches);
  const out: Record<string, { home: TeamHistoricalProfile | null; away: TeamHistoricalProfile | null }> = {};
  await mapWithConcurrency(targets, 4, async (m, idx) => {
    const enrichBoxes = idx < 4;
    const [home, away] = await Promise.all([
      fetchTeamHistory(m.competition, m.homeTeamId, m.homeTeamName, 10, enrichBoxes),
      fetchTeamHistory(m.competition, m.awayTeamId, m.awayTeamName, 10, enrichBoxes)
    ]);
    out[m.id] = { home, away };
  });
  return out;
}

export { formatIsoDate };
