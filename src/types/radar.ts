export type CompetitionTier =
  | 'BIG_FIVE_LEAGUE'
  | 'TOP_EUROPEAN_LEAGUE'
  | 'DOMESTIC_CUP'
  | 'EUROPEAN_CLUB'
  | 'INTERNATIONAL_CUP'
  | 'AMERICAS_LEAGUE'
  | 'CHILEAN_FOOTBALL';

export interface CompetitionInfo {
  id: string;
  name: string;
  shortName: string;
  country: string;
  tier: CompetitionTier;
  espnSlug: string;
  apiFootballId: number;
  oddsApiSportKey: string | null;
  isKnockoutDefault?: boolean;
}

export type DataProviderSource =
  | 'API-Football v3'
  | 'Sportmonks v3'
  | 'Sportradar v4'
  | 'ESPN Live Feed'
  | 'Caché Local (Browser)'
  | 'Sin proveedor conectado';

export type ConnectionStatus =
  | 'CONECTADO'
  | 'ACTUALIZANDO'
  | 'LÍMITE DE CUOTA'
  | 'SIN CONEXIÓN'
  | 'ERROR DE CONEXIÓN';

export type MatchStatus =
  | 'LIVE'
  | 'HALFTIME'
  | 'SCHEDULED'
  | 'POSTPONED'
  | 'FINISHED';

export type HalfFilter = 'FULL_MATCH' | 'FIRST_HALF' | 'SECOND_HALF';
export type TeamSide = 'HOME' | 'AWAY' | 'NEUTRAL';

export interface TeamStats {
  possessionPct?: number | null;
  shotsTotal?: number | null;
  shotsOnTarget?: number | null;
  shotsOffTarget?: number | null;
  shotsBlocked?: number | null;
  cornersTotal?: number | null;
  cornersFirstHalf?: number | null;
  cornersSecondHalf?: number | null;
  yellowCards?: number | null;
  redCards?: number | null;
  fouls?: number | null;
  attacks?: number | null;
  dangerousAttacks?: number | null;
  crosses?: number | null;
  freeKicks?: number | null;
  penalties?: number | null;
  substitutions?: number | null;
  expectedGoals?: number | null;
  territorialPressurePct?: number | null;
}

export type MatchEventType =
  | 'GOAL'
  | 'YELLOW_CARD'
  | 'RED_CARD'
  | 'SUBSTITUTION'
  | 'PENALTY'
  | 'CORNER';

export interface MatchEvent {
  minute: number;
  type: MatchEventType;
  side: TeamSide;
  playerName?: string | null;
  detail: string;
}

export interface BookmakerOdds {
  bookmakerName: string;
  sourceName: string;
  updatedAtEpochMs: number;
  homeWin?: number | null;
  draw?: number | null;
  awayWin?: number | null;
  over15?: number | null;
  under15?: number | null;
  over25?: number | null;
  under25?: number | null;
  over35?: number | null;
  under35?: number | null;
  bttsYes?: number | null;
  bttsNo?: number | null;
  cornersOver95?: number | null;
  cornersUnder95?: number | null;
}

export interface RefereeInfo {
  name: string;
  avgCardsPerMatch?: number | null;
}

export interface PlayerDisciplineStat {
  playerName: string;
  teamSide: TeamSide;
  foulsCommitted?: number | null;
  yellowCards: number;
  redCards: number;
}

export interface MatchTimePoint {
  minute: number;
  homeCorners: number;
  awayCorners: number;
  homeShots: number;
  awayShots: number;
  homeDangerousAttacks: number;
  awayDangerousAttacks: number;
  homePressureIndex: number;
  awayPressureIndex: number;
  homeFouls?: number | null;
  awayFouls?: number | null;
  homeCards?: number | null;
  awayCards?: number | null;
}

export type AbsencePosition = 'GOALKEEPER' | 'DEFENSE' | 'MIDFIELD' | 'ATTACK' | 'UNKNOWN';

export interface AbsenceEntry {
  playerName: string;
  position: AbsencePosition;
  status: string;
}

export interface TeamAvailabilityContext {
  confirmedFormation?: string | null;
  lineupConfirmed: boolean;
  startersCount: number;
  absences: AbsenceEntry[];
}

export interface VenueContext {
  name?: string | null;
  city?: string | null;
  country?: string | null;
  isArtificialTurf?: boolean | null;
  attendance?: number | null;
  weatherNote?: string | null;
}

export interface UpcomingFixtureSummary {
  matchId: string;
  dateEpochMs: number;
  competitionName: string;
  isHigherPriorityCup: boolean;
}

export interface MatchContextReport {
  isDerbyOrRivalry: boolean;
  dataCompletenessPct: number;
  competitionProfileLabel: string;
  homeFormSummaryLabel: string;
  awayFormSummaryLabel: string;
  venueHomeAdvantageLabel: string;
  refereeSummaryLabel: string;
  lineupsAvailabilityLabel: string;
  tacticalMatchupLabel: string;
  scheduleFatigueLabel: string;
  specialContextLabel: string;
  relevantDrivers: string[];
  missingContextNotes: string[];
  goalsMultiplier: number;
  homeGoalMultiplier: number;
  awayGoalMultiplier: number;
  cornersMultiplier: number;
  shotsMultiplier: number;
  cardsMultiplier: number;
  cardsDrivers: string[];
}

export interface MatchSnapshot {
  id: string;
  competition: CompetitionInfo;
  season: string;
  roundOrMatchday: string;
  isKnockout: boolean;
  status: MatchStatus;
  minute: number;
  clockDisplay: string;
  homeTeamId: string;
  homeTeamName: string;
  homeShortName: string;
  homeLogoUrl?: string | null;
  awayTeamId: string;
  awayTeamName: string;
  awayShortName: string;
  awayLogoUrl?: string | null;
  homeScore?: number | null;
  awayScore?: number | null;
  halfTimeHomeScore?: number | null;
  halfTimeAwayScore?: number | null;
  startTimeIso: string;
  startTimeEpochMs: number;
  statsHome: TeamStats;
  statsAway: TeamStats;
  events: MatchEvent[];
  timeline: MatchTimePoint[];
  odds?: BookmakerOdds | null;
  lastUpdatedMs: number;
  dataSource: DataProviderSource;
  missingMetrics: string[];
  referee?: RefereeInfo | null;
  playerDiscipline: PlayerDisciplineStat[];
  homeFormSummary?: string | null;
  awayFormSummary?: string | null;
  homeRecord?: { wins: number; draws: number; losses: number } | null;
  awayRecord?: { wins: number; draws: number; losses: number } | null;
  venueName?: string | null;
  venueContext?: VenueContext | null;
  homeLeagueRank?: number | null;
  awayLeagueRank?: number | null;
  tieAggregateNote?: string | null;
  homeAvailability?: TeamAvailabilityContext | null;
  awayAvailability?: TeamAvailabilityContext | null;
  headToHeadSummary?: string | null;
  absencesNote?: string | null;
}

export interface HistoricalMatchSummary {
  matchId: string;
  dateIso: string;
  competitionName: string;
  opponentName: string;
  isHome: boolean;
  goalsFor: number;
  goalsAgainst: number;
  cornersFor?: number | null;
  shotsFor?: number | null;
  shotsOnTargetFor?: number | null;
  cardsFor?: number | null;
  eventEpochMs?: number | null;
}

export interface TeamHistoricalProfile {
  teamId: string;
  teamName: string;
  sampleSize: number;
  matches: HistoricalMatchSummary[];
  avgGoalsFor: number;
  avgGoalsAgainst: number;
  last5AvgGoalsFor?: number | null;
  last5AvgGoalsAgainst?: number | null;
  homeAvgGoalsFor?: number | null;
  homeAvgGoalsAgainst?: number | null;
  awayAvgGoalsFor?: number | null;
  awayAvgGoalsAgainst?: number | null;
  avgCorners?: number | null;
  avgCornersFirstHalf?: number | null;
  avgShots?: number | null;
  avgShotsOnTarget?: number | null;
  avgCards?: number | null;
  dataSource: DataProviderSource;
  missingNote?: string | null;
  upcomingFixtures?: UpcomingFixtureSummary[];
}

export type PredictionWindow = 3 | 5 | 10 | 15;

export type RadarEventType =
  | 'NEXT_CORNER'
  | 'NEXT_GOAL'
  | 'NEXT_SHOT'
  | 'NEXT_SHOT_ON_TARGET'
  | 'NEXT_CARD'
  | 'NEXT_FOUL'
  | 'DANGEROUS_ATTACK'
  | 'HOME_GOAL'
  | 'AWAY_GOAL'
  | 'NO_RELEVANT_EVENT';

export type ConfidenceLevel = 'Alta' | 'Media' | 'Baja';

export interface RadarPrediction {
  matchId: string;
  matchTitle: string;
  competitionName: string;
  minute: number;
  eventType: RadarEventType;
  probability: number;
  favoredSide: TeamSide;
  window: PredictionWindow;
  confidence: ConfidenceLevel;
  recentTrend: string;
  justifications: string[];
  methodology: string;
}

export type MarketCategory = 'CORNERS' | 'SHOTS' | 'GOALS' | 'CARDS' | 'OTHER';

export interface MarketAnalysis {
  matchId: string;
  matchTitle: string;
  competitionName: string;
  category: MarketCategory;
  marketName: string;
  selection: string;
  modelProbability: number;
  fairOdds: number;
  realDecimalOdds?: number | null;
  impliedProbability?: number | null;
  expectedValue?: number | null;
  edgePointsPct?: number | null;
  confidence: ConfidenceLevel;
  methodology: string;
  statisticalDrivers: string[];
  mainRisks?: string[];
  correlationGroup?: string;
  selectionRankScore?: number;
  hasIndividualEvidence?: boolean;
  dataSufficiencyNote?: string | null;
}

export type ValueRadarCategory =
  | 'ALL'
  | 'CORNERS'
  | 'GOALS'
  | 'SHOTS'
  | 'CARDS'
  | 'DOUBLE_CHANCE';

export interface ValueBetOpportunity {
  matchId: string;
  matchTitle: string;
  competitionName: string;
  marketName: string;
  selection: string;
  bookmaker: string;
  oddsUpdatedAtMs: number;
  realDecimalOdds: number;
  impliedProbability: number;
  modelProbability: number;
  probabilityDifference: number;
  expectedValue: number;
  safetyMargin: number;
  confidence: ConfidenceLevel;
  isConfirmedValueBet: boolean;
  statusLabel: string;
  methodology: string;
  supportingStats?: string[];
  mainRisks?: string[];
  radarCategory?: ValueRadarCategory;
}

export type TeamTrendCategory =
  | 'CORNERS'
  | 'GOALS'
  | 'CARDS'
  | 'FIRST_HALF'
  | 'RECENT_FORM'
  | 'HOME_AWAY_SPLIT';

export interface DailyTeamTrend {
  teamId: string;
  teamName: string;
  matchId: string;
  matchTitle: string;
  competitionName: string;
  category: TeamTrendCategory;
  headline: string;
  metricValue: string;
  contextDetail: string;
  sampleSize: number;
  strengthScore: number;
}

export type AlertSeverity = 'INFO' | 'MODERATE' | 'HIGH';

export interface MomentumAlert {
  id: string;
  matchId: string;
  matchTitle: string;
  competitionName: string;
  windowMinutes: number;
  title: string;
  description: string;
  favoredSide: TeamSide;
  severity: AlertSeverity;
  statisticalBasis: string[];
  detectedAtMs: number;
}

export interface ProbabilitySurgeEvent {
  id: string;
  matchId: string;
  matchTitle: string;
  competitionName: string;
  minute: number;
  eventType: RadarEventType;
  window: PredictionWindow;
  previousProbability: number | null;
  currentProbability: number;
  deltaProbability: number | null;
  favoredSide: TeamSide;
  severity: AlertSeverity;
  title: string;
  reason: string;
  detectedAtMs: number;
}

export type RadarMarketFilter = 'ALL' | 'CARDS' | 'CORNERS' | 'SHOTS' | 'GOALS';

export interface CardWindowProbabilities {
  window: PredictionWindow;
  anyCardProbability: number;
  homeCardProbability: number;
  awayCardProbability: number;
  noCardProbability: number;
}

export interface CardIndicatorItem {
  label: string;
  value: string;
  isAvailable: boolean;
}

export interface NextCardForecast {
  matchId: string;
  matchTitle: string;
  competitionName: string;
  minute: number;
  window: PredictionWindow;
  hasSufficientData: boolean;
  anyCardProbability: number | null;
  homeCardProbability: number | null;
  awayCardProbability: number | null;
  noCardProbability: number | null;
  highestRiskSide: TeamSide;
  confidence: ConfidenceLevel;
  disciplinaryIntensityLabel: string;
  recentTrendLabel: string;
  refereeLabel: string;
  totalFoulsHome: number | null;
  totalFoulsAway: number | null;
  foulsLast5Home: number | null;
  foulsLast5Away: number | null;
  foulsLast10Home: number | null;
  foulsLast10Away: number | null;
  foulsLast15Home: number | null;
  foulsLast15Away: number | null;
  yellowCardsHome: number | null;
  yellowCardsAway: number | null;
  redCardsHome: number | null;
  redCardsAway: number | null;
  bookedPlayers: PlayerDisciplineStat[];
  topFoulPlayers: PlayerDisciplineStat[];
  indicators: CardIndicatorItem[];
  automaticExplanation: string;
  missingTelemetryNotes: string[];
  windowBreakdown: CardWindowProbabilities[];
  methodology: string;
  dataSource: DataProviderSource;
  lastUpdatedMs: number;
}

export type PredictionStatus = 'PENDING' | 'WON' | 'LOST' | 'VOID';

export interface PredictionLog {
  id: string;
  matchId: string;
  matchTitle: string;
  competitionName: string;
  minute: number;
  market: string;
  selection: string;
  modelProbability: number;
  decimalOdds?: number | null;
  expectedValue?: number | null;
  methodology: string;
  status: PredictionStatus;
  outcome?: number | null;
  brierContribution?: number | null;
  createdAtMs: number;
}

export interface CalibrationBucket {
  label: string;
  midpointProb: number;
  actualHitRate: number;
  sampleCount: number;
}

export interface ModelPerformanceSummary {
  totalLogged: number;
  settledCount: number;
  pendingCount: number;
  wonCount: number;
  lostCount: number;
  hitRate: number;
  brierScore: number | null;
  logLoss: number | null;
  averageExpectedValue: number | null;
  simulatedRoiPct: number | null;
  calibrationBuckets: CalibrationBucket[];
}

export type DateWindowFilter = 'TODAY' | 'YESTERDAY' | 'TOMORROW' | 'WEEK';

export interface FeedDiagnostics {
  connectionStatus: ConnectionStatus;
  primarySource: DataProviderSource;
  oddsSource: string;
  lastUpdatedMs: number;
  statusDetail: string;
  apiFootballConfigured: boolean;
  sportmonksConfigured: boolean;
  sportradarConfigured?: boolean;
  oddsApiConfigured: boolean;
  serverProxyConnected?: boolean;
}

export interface MatchFilters {
  selectedCountry: string;
  selectedCompetitionId: string | null;
  teamQuery: string;
  dateWindow: DateWindowFilter;
  liveOnly: boolean;
  knockoutOnly: boolean;
  postponedOnly: boolean;
}

export type AppRoute =
  | 'live'
  | 'matches'
  | 'picks'
  | 'value_radar'
  | 'top10'
  | 'match_detail';
