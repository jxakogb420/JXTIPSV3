import {
  MatchContextReport,
  MatchSnapshot,
  TeamAvailabilityContext,
  TeamHistoricalProfile
} from '../types/radar';

const clamp = (v: number, lo: number, hi: number) => Math.max(lo, Math.min(hi, v));
const fmt1 = (v: number) => v.toFixed(1);
const fmt2 = (v: number) => v.toFixed(2);

const RIVALRY_PAIRS: Array<[string[], string[]]> = [
  [['real madrid'], ['barcelona']],
  [['real madrid'], ['atletico']],
  [['barcelona'], ['espanyol']],
  [['sevilla'], ['betis']],
  [['athletic'], ['real sociedad']],
  [['arsenal'], ['tottenham']],
  [['liverpool'], ['everton', 'manchester united']],
  [['manchester united'], ['manchester city']],
  [['chelsea'], ['arsenal', 'tottenham']],
  [['inter', 'internazionale'], ['milan', 'ac milan', 'juventus']],
  [['roma'], ['lazio']],
  [['bayern'], ['dortmund']],
  [['psg', 'paris saint'], ['marseille']],
  [['ajax'], ['feyenoord', 'psv']],
  [['benfica'], ['porto', 'sporting']],
  [['celtic'], ['rangers']],
  [['boca'], ['river']],
  [['flamengo'], ['fluminense', 'vasco', 'palmeiras']],
  [['colo-colo', 'colo colo'], ['universidad de chile', 'u. de chile', 'universidad catolica']],
  [['america'], ['guadalajara', 'chivas', 'cruz azul', 'pumas']]
];

function detectDerbyOrRivalry(match: MatchSnapshot): boolean {
  const h = match.homeTeamName.toLowerCase();
  const a = match.awayTeamName.toLowerCase();
  for (const [grp1, grp2] of RIVALRY_PAIRS) {
    const hIn1 = grp1.some((k) => h.includes(k));
    const aIn2 = grp2.some((k) => a.includes(k));
    const hIn2 = grp2.some((k) => h.includes(k));
    const aIn1 = grp1.some((k) => a.includes(k));
    if ((hIn1 && aIn2) || (hIn2 && aIn1)) return true;
  }
  const sameCity =
    match.venueContext?.city &&
    h.includes(match.venueContext.city.toLowerCase()) &&
    a.includes(match.venueContext.city.toLowerCase());
  return Boolean(sameCity);
}

interface FormEvaluation {
  label: string;
  attackMod: number;
  defenseMod: number;
  cardsSignal: boolean;
}

export function analyzeFormProfile(
  shortName: string,
  profile: TeamHistoricalProfile | null | undefined,
  isHomeTeam: boolean,
  record?: { wins: number; draws: number; losses: number } | null
): FormEvaluation {
  if (!profile || profile.sampleSize === 0) {
    if (record) {
      const played = record.wins + record.draws + record.losses;
      const ppg = played > 0 ? (record.wins * 3 + record.draws) / played : 0;
      const attackMod = clamp(1 + (ppg - 1.35) * 0.08, 0.9, 1.12);
      return {
        label: `Récord ${record.wins}G-${record.draws}E-${record.losses}P (${fmt2(ppg)} pts/p)`,
        attackMod,
        defenseMod: 1.0,
        cardsSignal: false
      };
    }
    return {
      label: `Sin historial de partidos reciente para ${shortName}`,
      attackMod: 1.0,
      defenseMod: 1.0,
      cardsSignal: false
    };
  }

  const last5 = profile.matches.slice(0, 5);
  const w5 = last5.filter((m) => m.goalsFor > m.goalsAgainst).length;
  const d5 = last5.filter((m) => m.goalsFor === m.goalsAgainst).length;
  const l5 = last5.length - w5 - d5;
  const recentFor = profile.last5AvgGoalsFor ?? profile.avgGoalsFor;
  const recentAg = profile.last5AvgGoalsAgainst ?? profile.avgGoalsAgainst;
  const splitFor = isHomeTeam ? profile.homeAvgGoalsFor : profile.awayAvgGoalsFor;
  const splitLabel =
    splitFor != null
      ? ` • ${isHomeTeam ? 'Local' : 'Visita'}: ${fmt1(splitFor)} GF/p`
      : '';

  const formDelta = recentFor - profile.avgGoalsFor;
  const defDelta = recentAg - profile.avgGoalsAgainst;
  const attackMod = clamp(1 + formDelta * 0.14, 0.86, 1.18);
  const defenseMod = clamp(1 + defDelta * 0.12, 0.86, 1.18);
  const trendArrow = formDelta >= 0.35 ? ' (al alza)' : formDelta <= -0.35 ? ' (a la baja)' : '';

  return {
    label: `Últ.${last5.length}P: ${w5}G-${d5}E-${l5}P • ${fmt1(recentFor)} GF / ${fmt1(recentAg)} GC${trendArrow}${splitLabel}`,
    attackMod,
    defenseMod,
    cardsSignal: (profile.avgCards ?? 0) >= 2.3
  };
}

export function hasHighDisciplinaryTeamSignal(
  profile: TeamHistoricalProfile | null | undefined
): boolean {
  return Boolean(profile?.avgCards != null && profile.avgCards >= 2.4);
}

export function computeScheduleLoad(
  match: MatchSnapshot,
  profile: TeamHistoricalProfile | null | undefined
): { label: string; fatigueMultiplier: number; restDays: number | null; cupRotationRisk: boolean } {
  const refMs = match.startTimeEpochMs > 0 ? match.startTimeEpochMs : Date.now();
  let restDays: number | null = null;
  if (profile?.matches?.length) {
    const prevEpochs = profile.matches
      .map((m) => m.eventEpochMs ?? (m.dateIso ? Date.parse(m.dateIso) : NaN))
      .filter((t) => Number.isFinite(t) && t < refMs - 6 * 3_600_000)
      .sort((a, b) => b - a);
    if (prevEpochs.length > 0) {
      restDays = (refMs - prevEpochs[0]) / 86_400_000;
    }
  }

  const nextPriorityCup = (profile?.upcomingFixtures ?? []).find(
    (u) => u.isHigherPriorityCup && u.dateEpochMs > refMs && u.dateEpochMs - refMs <= 4.5 * 86_400_000
  );

  let fatigueMultiplier = 1.0;
  const notes: string[] = [];
  if (restDays != null) {
    notes.push(`${fmt1(restDays)}d descanso`);
    if (restDays < 3.2) fatigueMultiplier *= 0.96;
    else if (restDays >= 6) fatigueMultiplier *= 1.02;
  }
  if (nextPriorityCup) {
    fatigueMultiplier *= 0.96;
    notes.push(`próxima ${nextPriorityCup.competitionName}`);
  }

  return {
    label: notes.length > 0 ? notes.join(' • ') : 'Calendario estándar / N/D',
    fatigueMultiplier,
    restDays,
    cupRotationRisk: Boolean(nextPriorityCup)
  };
}

function summarizeAvailability(
  shortName: string,
  avail: TeamAvailabilityContext | null | undefined
): { text: string; atkMod: number; defMod: number } {
  if (!avail) {
    return { text: `${shortName}: sin bajas/once confirmado`, atkMod: 1.0, defMod: 1.0 };
  }
  const confirmed = avail.lineupConfirmed
    ? `XI confirmado${avail.confirmedFormation ? ` (${avail.confirmedFormation})` : ''}`
    : 'XI pendiente';
  const outCount = avail.absences.length;
  const atkOut = avail.absences.filter((a) => a.position === 'ATTACK').length;
  const defOut = avail.absences.filter((a) => a.position === 'DEFENSE' || a.position === 'GOALKEEPER').length;

  const atkMod = clamp(1 - atkOut * 0.055, 0.84, 1.0);
  const defMod = clamp(1 + defOut * 0.055, 1.0, 1.18);

  return {
    text: `${shortName}: ${confirmed}${outCount > 0 ? `, ${outCount} bajas/dudas` : ''}`,
    atkMod,
    defMod
  };
}

export function evaluateMatchContext(
  match: MatchSnapshot,
  homeHistory?: TeamHistoricalProfile | null,
  awayHistory?: TeamHistoricalProfile | null
): MatchContextReport {
  const isDerby = detectDerbyOrRivalry(match);
  const tier = match.competition.tier;

  // 1. Competition profile
  const koText = match.isKnockout ? 'Eliminatoria directa' : 'Liga / Fase regular';
  const rankText =
    match.homeLeagueRank != null && match.awayLeagueRank != null
      ? ` • Posiciones: ${match.homeLeagueRank}º vs ${match.awayLeagueRank}º`
      : '';
  const compIntensity =
    tier === 'EUROPEAN_CLUB' || tier === 'INTERNATIONAL_CUP'
      ? 1.05
      : tier === 'DOMESTIC_CUP' && match.isKnockout
        ? 0.96
        : 1.0;
  const competitionProfileLabel = `${match.competition.name} (${koText})${rankText}`;

  // 2-3. Recent form & venue splits
  const homeForm = analyzeFormProfile(match.homeShortName, homeHistory, true, match.homeRecord);
  const awayForm = analyzeFormProfile(match.awayShortName, awayHistory, false, match.awayRecord);

  // 4. Venue & home advantage
  const venueParts: string[] = [];
  if (match.venueName) venueParts.push(match.venueName);
  if (match.venueContext?.city) venueParts.push(match.venueContext.city);
  if (match.venueContext?.isArtificialTurf === true) venueParts.push('Césped artificial');
  else if (match.venueContext?.isArtificialTurf === false) venueParts.push('Césped natural');
  if (match.venueContext?.attendance) venueParts.push(`${match.venueContext.attendance.toLocaleString()} esp.`);
  if (match.venueContext?.weatherNote) venueParts.push(match.venueContext.weatherNote);
  const venueHomeAdvantageLabel =
    venueParts.length > 0 ? venueParts.join(' • ') : 'Estadio / condiciones no confirmadas';

  // 5. Referee
  const refereeSummaryLabel = match.referee
    ? `${match.referee.name}${match.referee.avgCardsPerMatch != null ? ` (${fmt2(match.referee.avgCardsPerMatch)} tarj/p)` : ''}`
    : 'Árbitro no confirmado por el feed';

  // 6. Lineups & absences
  const homeAvail = summarizeAvailability(match.homeShortName, match.homeAvailability);
  const awayAvail = summarizeAvailability(match.awayShortName, match.awayAvailability);
  const lineupsAvailabilityLabel =
    match.homeAvailability || match.awayAvailability
      ? `${homeAvail.text} | ${awayAvail.text}`
      : match.absencesNote
        ? match.absencesNote
        : 'Alineaciones y bajas aún no publicadas';

  // 7. Tactical matchup
  const possH = match.statsHome.possessionPct;
  const possA = match.statsAway.possessionPct;
  const sotH = homeHistory?.avgShotsOnTarget;
  const sotA = awayHistory?.avgShotsOnTarget;
  const tacticalMatchupLabel =
    possH != null && possA != null
      ? `Posesión ${possH}%-${possA}% • Ritmo en vivo ${match.statsHome.shotsTotal ?? 0}-${match.statsAway.shotsTotal ?? 0} rem.`
      : sotH != null && sotA != null
        ? `Puntería previa: ${fmt1(sotH)} vs ${fmt1(sotA)} rem. a puerta/p`
        : match.headToHeadSummary
          ? match.headToHeadSummary
          : 'Balance táctico sujeto a apertura del encuentro';

  // 8. Schedule & fatigue
  const homeSched = computeScheduleLoad(match, homeHistory);
  const awaySched = computeScheduleLoad(match, awayHistory);
  const scheduleFatigueLabel = `${match.homeShortName}: ${homeSched.label} | ${match.awayShortName}: ${awaySched.label}`;

  // 9. Special context
  const specialItems: string[] = [];
  if (isDerby) specialItems.push('Clásico / Derbi de alta tensión');
  if (match.tieAggregateNote) specialItems.push(match.tieAggregateNote);
  if (match.isKnockout) specialItems.push('Cruce eliminatorio decisivo');
  const specialContextLabel =
    specialItems.length > 0 ? specialItems.join(' • ') : 'Partido regular sin condicionante extra';

  // Multipliers
  const homeGoalMultiplier = clamp(
    homeForm.attackMod * awayForm.defenseMod * homeAvail.atkMod * awayAvail.defMod * homeSched.fatigueMultiplier * compIntensity,
    0.78,
    1.28
  );
  const awayGoalMultiplier = clamp(
    awayForm.attackMod * homeForm.defenseMod * awayAvail.atkMod * homeAvail.defMod * awaySched.fatigueMultiplier * compIntensity,
    0.78,
    1.28
  );
  const goalsMultiplier = clamp((homeGoalMultiplier + awayGoalMultiplier) / 2, 0.8, 1.25);

  const cornersMultiplier = clamp(
    (match.venueContext?.isArtificialTurf ? 1.03 : 1.0) *
      (isDerby ? 1.05 : 1.0) *
      ((homeSched.fatigueMultiplier + awaySched.fatigueMultiplier) / 2),
    0.9,
    1.14
  );
  const shotsMultiplier = clamp(
    (goalsMultiplier * 0.6 + 0.4) * (isDerby ? 1.04 : 1.0),
    0.88,
    1.16
  );

  let cardsMult = 1.0;
  const cardsDrivers: string[] = [];
  if (isDerby) {
    cardsMult *= 1.16;
    cardsDrivers.push('Derbi/rivalidad directa eleva fricción e intensidad');
  }
  if (match.isKnockout) {
    cardsMult *= 1.09;
    cardsDrivers.push('Partido eliminatorio eleva tensión táctica');
  }
  if (match.referee?.avgCardsPerMatch != null) {
    const refRatio = clamp(match.referee.avgCardsPerMatch / 4.2, 0.82, 1.25);
    cardsMult *= refRatio;
    cardsDrivers.push(`Árbitro ${match.referee.name}: ${fmt2(match.referee.avgCardsPerMatch)} tarj/p`);
  }
  if (hasHighDisciplinaryTeamSignal(homeHistory) || hasHighDisciplinaryTeamSignal(awayHistory)) {
    cardsMult *= 1.08;
    cardsDrivers.push('Historial disciplinario elevado en al menos un equipo');
  }
  const cardsMultiplier = clamp(cardsMult, 0.82, 1.32);

  // Drivers & completeness
  const relevantDrivers: string[] = [];
  if (isDerby) relevantDrivers.push('Factor Derbi/Rivalidad: mayor intensidad en duelos, faltas y tarjetas.');
  if (match.tieAggregateNote) relevantDrivers.push(`Serie eliminatoria: ${match.tieAggregateNote}.`);
  if (homeHistory && awayHistory) {
    relevantDrivers.push(
      `Forma reciente: ${match.homeShortName} (${fmt1(homeHistory.last5AvgGoalsFor ?? homeHistory.avgGoalsFor)} GF/p) vs ${match.awayShortName} (${fmt1(awayHistory.last5AvgGoalsFor ?? awayHistory.avgGoalsFor)} GF/p).`
    );
  }
  if (homeSched.restDays != null && homeSched.restDays < 3.5) {
    relevantDrivers.push(`Carga de calendario corta para ${match.homeShortName} (${fmt1(homeSched.restDays)} días).`);
  }
  if (awaySched.restDays != null && awaySched.restDays < 3.5) {
    relevantDrivers.push(`Carga de calendario corta para ${match.awayShortName} (${fmt1(awaySched.restDays)} días).`);
  }
  if (match.homeAvailability?.absences.length || match.awayAvailability?.absences.length) {
    relevantDrivers.push(`Bajas reportadas en plantilla afectan ajuste ofensivo/defensivo.`);
  }
  if (match.headToHeadSummary) {
    relevantDrivers.push(match.headToHeadSummary);
  }

  const missingContextNotes: string[] = [];
  if (!homeHistory || !awayHistory) missingContextNotes.push('Historial completo 5P/10P de ambos equipos');
  if (!match.referee) missingContextNotes.push('Árbitro y media de tarjetas');
  if (!match.homeAvailability?.lineupConfirmed || !match.awayAvailability?.lineupConfirmed) {
    missingContextNotes.push('Alineaciones titulares confirmadas');
  }
  if (!match.venueContext?.weatherNote) missingContextNotes.push('Clima en estadio');

  let signalsPresent = 1; // competition always known
  const totalSignals = 8;
  if (homeHistory && awayHistory) signalsPresent++;
  if (match.homeRecord && match.awayRecord) signalsPresent++;
  if (match.venueName) signalsPresent++;
  if (match.referee) signalsPresent++;
  if (match.homeAvailability || match.awayAvailability || match.absencesNote) signalsPresent++;
  if (homeSched.restDays != null || awaySched.restDays != null) signalsPresent++;
  if (match.headToHeadSummary || match.odds != null) signalsPresent++;

  const dataCompletenessPct = Math.round((signalsPresent / totalSignals) * 100);

  return {
    isDerbyOrRivalry: isDerby,
    dataCompletenessPct,
    competitionProfileLabel,
    homeFormSummaryLabel: homeForm.label,
    awayFormSummaryLabel: awayForm.label,
    venueHomeAdvantageLabel,
    refereeSummaryLabel,
    lineupsAvailabilityLabel,
    tacticalMatchupLabel,
    scheduleFatigueLabel,
    specialContextLabel,
    relevantDrivers,
    missingContextNotes,
    goalsMultiplier,
    homeGoalMultiplier,
    awayGoalMultiplier,
    cornersMultiplier,
    shotsMultiplier,
    cardsMultiplier,
    cardsDrivers
  };
}
