import React, { useMemo, useState } from 'react';
import { ArrowLeft, RefreshCw } from '../components/icons';
import {
  MarketAnalysis,
  MatchSnapshot,
  MatchTimePoint,
  NextCardForecast,
  PredictionWindow,
  RadarPrediction,
  TeamHistoricalProfile,
  ValueBetOpportunity
} from '../types/radar';
import { analyzeNextCard } from '../engines/nextCardEngine';
import { evaluateMatchContext } from '../engines/situationalContextEngine';
import {
  analyzeMarkets,
  buildRadarDeValor,
  detectMomentumAlerts,
  generateRadarPredictions
} from '../engines/statisticalEngine';
import { NextCardPredictionCard } from '../components/NextCardPredictionCard';
import {
  EmptyDataNotice,
  MomentumAlertCard,
  RadarPredictionCard,
  ValueBetCard
} from '../components/MatchAndMarketCards';

const WINDOWS: PredictionWindow[] = [3, 5, 10, 15];

interface PaceSummary {
  shots: number;
  corners: number;
  fouls: number;
  cards: number;
  hasSamples: boolean;
}

function computePaceWindow(points: MatchTimePoint[], windowMin: number): PaceSummary {
  if (points.length < 2) {
    return { shots: 0, corners: 0, fouls: 0, cards: 0, hasSamples: false };
  }
  const sorted = [...points].sort((a, b) => a.minute - b.minute);
  const latest = sorted[sorted.length - 1];
  const cutoff = Math.max(0, latest.minute - windowMin);
  let base = sorted[0];
  for (const pt of sorted) {
    if (pt.minute <= cutoff) base = pt;
  }
  if (latest.minute === base.minute) {
    return { shots: 0, corners: 0, fouls: 0, cards: 0, hasSamples: false };
  }
  return {
    shots: Math.max(0, latest.homeShots - base.homeShots + (latest.awayShots - base.awayShots)),
    corners: Math.max(0, latest.homeCorners - base.homeCorners + (latest.awayCorners - base.awayCorners)),
    fouls: Math.max(
      0,
      (latest.homeFouls ?? 0) - (base.homeFouls ?? 0) + ((latest.awayFouls ?? 0) - (base.awayFouls ?? 0))
    ),
    cards: Math.max(
      0,
      (latest.homeCards ?? 0) - (base.homeCards ?? 0) + ((latest.awayCards ?? 0) - (base.awayCards ?? 0))
    ),
    hasSamples: true
  };
}

const CompactMarketCard: React.FC<{
  market: MarketAnalysis;
  onLog: () => void;
}> = ({ market, onLog }) => {
  const pct = Math.round(market.modelProbability * 100);
  const accent = pct >= 75 ? 'var(--neon-green)' : pct > 65 ? 'var(--cyan)' : 'var(--amber)';

  return (
    <div className="card">
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10 }}>
        <div>
          <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
            {market.marketName}
          </div>
          <div className="display" style={{ fontSize: 16, fontWeight: 700, marginTop: 2 }}>
            {market.selection}
          </div>
        </div>
        <span
          className="pill"
          style={{ color: accent, background: 'rgba(255,255,255,0.06)', border: `1px solid ${accent}` }}
        >
          {pct}% Prob. IA
        </span>
      </div>

      <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginTop: 8 }}>
        <span className="pill" style={{ background: 'var(--elevated)', color: 'var(--slate)' }}>
          Confianza {market.confidence}
        </span>
        <span className="pill" style={{ background: 'var(--deep-cyan)', color: 'var(--cyan)' }}>
          Cuota justa {market.fairOdds.toFixed(2)}
        </span>
        {market.realDecimalOdds != null && (
          <span className="pill" style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}>
            Real {market.realDecimalOdds.toFixed(2)}
          </span>
        )}
      </div>

      {market.statisticalDrivers.length > 0 && (
        <div style={{ marginTop: 8, fontSize: 12, color: 'var(--slate)' }}>
          {market.statisticalDrivers[0]}
        </div>
      )}

      <div
        style={{
          marginTop: 8,
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          gap: 8
        }}
      >
        <span className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>
          {market.methodology}
        </span>
        <button type="button" className="btn btn-ghost" onClick={onLog} style={{ color: accent }}>
          Auditar
        </button>
      </div>
    </div>
  );
};

export const MatchDetailView: React.FC<{
  match: MatchSnapshot;
  homeHistory?: TeamHistoricalProfile | null;
  awayHistory?: TeamHistoricalProfile | null;
  onBack: () => void;
  onRefreshMatch: () => void;
  onLogCardForecast: (f: NextCardForecast) => void;
  onLogRadarPrediction: (p: RadarPrediction) => void;
  onLogMarket: (m: MarketAnalysis, odds?: number, ev?: number) => void;
  onLogValueBet: (v: ValueBetOpportunity) => void;
}> = ({
  match,
  homeHistory,
  awayHistory,
  onBack,
  onRefreshMatch,
  onLogCardForecast,
  onLogRadarPrediction,
  onLogMarket,
  onLogValueBet
}) => {
  const [windowMin, setWindowMin] = useState<PredictionWindow>(5);

  const contextReport = useMemo(
    () => evaluateMatchContext(match, homeHistory, awayHistory),
    [match, homeHistory, awayHistory]
  );

  const nextCardForecast = useMemo(
    () =>
      match.status === 'LIVE' || match.status === 'HALFTIME'
        ? analyzeNextCard(match, windowMin, match.timeline, homeHistory, awayHistory, contextReport)
        : null,
    [match, windowMin, homeHistory, awayHistory, contextReport]
  );

  const radarPredictions = useMemo(
    () =>
      generateRadarPredictions(match, windowMin, match.timeline).filter(
        (p) => p.eventType !== 'NEXT_CARD' && p.eventType !== 'NO_RELEVANT_EVENT'
      ),
    [match, windowMin]
  );

  const alerts = useMemo(() => detectMomentumAlerts(match, match.timeline), [match]);

  const allMarkets = useMemo(
    () => analyzeMarkets(match, homeHistory, awayHistory),
    [match, homeHistory, awayHistory]
  );

  const goalsMarkets = useMemo(() => allMarkets.filter((m) => m.category === 'GOALS').slice(0, 6), [allMarkets]);
  const cornersMarkets = useMemo(
    () => allMarkets.filter((m) => m.category === 'CORNERS').slice(0, 6),
    [allMarkets]
  );
  const shotsMarkets = useMemo(() => allMarkets.filter((m) => m.category === 'SHOTS').slice(0, 6), [allMarkets]);
  const cardsMarkets = useMemo(() => allMarkets.filter((m) => m.category === 'CARDS').slice(0, 6), [allMarkets]);

  const valueBets = useMemo(
    () =>
      buildRadarDeValor([match], {
        [match.id]: { home: homeHistory ?? null, away: awayHistory ?? null }
      }),
    [match, homeHistory, awayHistory]
  );

  const pace5 = useMemo(() => computePaceWindow(match.timeline, 5), [match.timeline]);
  const pace10 = useMemo(() => computePaceWindow(match.timeline, 10), [match.timeline]);
  const pace15 = useMemo(() => computePaceWindow(match.timeline, 15), [match.timeline]);

  const statRows: Array<{ label: string; h: string; a: string }> = [
    {
      label: 'Posesión',
      h: match.statsHome.possessionPct != null ? `${match.statsHome.possessionPct}%` : 'N/D',
      a: match.statsAway.possessionPct != null ? `${match.statsAway.possessionPct}%` : 'N/D'
    },
    {
      label: 'Remates totales',
      h: match.statsHome.shotsTotal != null ? String(match.statsHome.shotsTotal) : 'N/D',
      a: match.statsAway.shotsTotal != null ? String(match.statsAway.shotsTotal) : 'N/D'
    },
    {
      label: 'Remates a puerta',
      h: match.statsHome.shotsOnTarget != null ? String(match.statsHome.shotsOnTarget) : 'N/D',
      a: match.statsAway.shotsOnTarget != null ? String(match.statsAway.shotsOnTarget) : 'N/D'
    },
    {
      label: 'Córners',
      h: match.statsHome.cornersTotal != null ? String(match.statsHome.cornersTotal) : 'N/D',
      a: match.statsAway.cornersTotal != null ? String(match.statsAway.cornersTotal) : 'N/D'
    },
    {
      label: 'Faltas',
      h: match.statsHome.fouls != null ? String(match.statsHome.fouls) : 'N/D',
      a: match.statsAway.fouls != null ? String(match.statsAway.fouls) : 'N/D'
    },
    {
      label: 'Tarjetas amarillas',
      h: match.statsHome.yellowCards != null ? String(match.statsHome.yellowCards) : 'N/D',
      a: match.statsAway.yellowCards != null ? String(match.statsAway.yellowCards) : 'N/D'
    },
    {
      label: 'Tarjetas rojas',
      h: match.statsHome.redCards != null ? String(match.statsHome.redCards) : 'N/D',
      a: match.statsAway.redCards != null ? String(match.statsAway.redCards) : 'N/D'
    },
    {
      label: 'xG (Goles esperados)',
      h: match.statsHome.expectedGoals != null ? match.statsHome.expectedGoals.toFixed(2) : 'N/D',
      a: match.statsAway.expectedGoals != null ? match.statsAway.expectedGoals.toFixed(2) : 'N/D'
    }
  ];

  const totalFouls = (match.statsHome.fouls ?? 0) + (match.statsAway.fouls ?? 0);
  const totalYellows = (match.statsHome.yellowCards ?? 0) + (match.statsAway.yellowCards ?? 0);

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
        <button type="button" className="btn" onClick={onBack}>
          <ArrowLeft size={16} /> Volver
        </button>
        <button type="button" className="btn" onClick={onRefreshMatch}>
          <RefreshCw size={15} color="var(--neon-green)" /> Actualizar ficha
        </button>
      </div>

      {/* 1. Resumen del partido */}
      <div className="hero-banner">
        <div className="mono" style={{ fontSize: 11, color: 'var(--cyan)' }}>
          1. RESUMEN DEL PARTIDO • {match.competition.name} • {match.roundOrMatchday} • {match.dataSource}
        </div>
        <div
          style={{
            display: 'grid',
            gridTemplateColumns: '1fr auto 1fr',
            alignItems: 'center',
            gap: 14,
            marginTop: 14
          }}
        >
          <div>
            <div className="display" style={{ fontSize: 19, fontWeight: 700 }}>
              {match.homeTeamName}
            </div>
            <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
              Local{homeHistory ? ` (${homeHistory.sampleSize} PJ)` : ''}
            </div>
          </div>

          <div style={{ textAlign: 'center' }}>
            <div className="display" style={{ fontSize: 32, fontWeight: 700, color: 'var(--neon-green)' }}>
              {match.homeScore != null && match.awayScore != null
                ? `${match.homeScore} : ${match.awayScore}`
                : 'vs'}
            </div>
            <span className="pill" style={{ background: 'var(--deep-emerald)', color: 'var(--neon-green)' }}>
              {match.status} {match.clockDisplay}
            </span>
          </div>

          <div style={{ textAlign: 'right' }}>
            <div className="display" style={{ fontSize: 19, fontWeight: 700 }}>
              {match.awayTeamName}
            </div>
            <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
              Visitante{awayHistory ? ` (${awayHistory.sampleSize} PJ)` : ''}
            </div>
          </div>
        </div>
        {(match.venueName || match.homeFormSummary || match.headToHeadSummary || match.absencesNote) && (
          <div style={{ marginTop: 10, display: 'flex', flexDirection: 'column', gap: 4, fontSize: 11, color: 'var(--slate)' }}>
            {match.venueName && <div>Estadio: {match.venueName}</div>}
            {(match.homeFormSummary || match.awayFormSummary) && (
              <div>
                Forma liga: {match.homeShortName} ({match.homeFormSummary ?? 'N/D'}) • {match.awayShortName} ({match.awayFormSummary ?? 'N/D'})
              </div>
            )}
            {match.headToHeadSummary && <div>{match.headToHeadSummary}</div>}
            {match.absencesNote && <div style={{ color: 'var(--amber)' }}>Bajas: {match.absencesNote}</div>}
          </div>
        )}
      </div>

      {/* Contexto situacional (10 factores) */}
      <div className="card" style={{ borderColor: 'rgba(56, 189, 248, 0.3)' }}>
        <div
          style={{
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            gap: 8,
            flexWrap: 'wrap',
            marginBottom: 10
          }}
        >
          <div className="display" style={{ fontSize: 15, fontWeight: 700 }}>
            Contexto situacional (10 factores)
          </div>
          <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
            {contextReport.isDerbyOrRivalry && (
              <span className="pill" style={{ background: 'var(--deep-amber)', color: 'var(--amber)' }}>
                DERBI / RIVALIDAD
              </span>
            )}
            <span
              className="pill"
              style={{
                background: contextReport.dataCompletenessPct >= 60 ? 'var(--deep-emerald)' : 'var(--elevated)',
                color: contextReport.dataCompletenessPct >= 60 ? 'var(--neon-green)' : 'var(--cyan)'
              }}
            >
              {contextReport.dataCompletenessPct}% cobertura contextual
            </span>
          </div>
        </div>

        <div className="cards-grid-2" style={{ gap: 8 }}>
          {[
            { label: 'Competición', value: contextReport.competitionProfileLabel },
            { label: `Forma ${match.homeShortName}`, value: contextReport.homeFormSummaryLabel },
            { label: `Forma ${match.awayShortName}`, value: contextReport.awayFormSummaryLabel },
            { label: 'Cancha y localía', value: contextReport.venueHomeAdvantageLabel },
            { label: 'Árbitro', value: contextReport.refereeSummaryLabel },
            { label: 'Alineaciones y bajas', value: contextReport.lineupsAvailabilityLabel },
            { label: 'Encaje táctico', value: contextReport.tacticalMatchupLabel },
            { label: 'Calendario y fatiga', value: contextReport.scheduleFatigueLabel },
            { label: 'Contexto especial', value: contextReport.specialContextLabel }
          ].map((item: { label: string; value: string }) => (
            <div
              key={item.label}
              style={{
                padding: '7px 10px',
                borderRadius: 8,
                background: 'var(--pitch)',
                border: '1px solid var(--border)'
              }}
            >
              <div className="mono" style={{ fontSize: 10, color: 'var(--cyan)' }}>
                {item.label}
              </div>
              <div style={{ fontSize: 12, color: 'var(--crisp-white)', marginTop: 2 }}>
                {item.value}
              </div>
            </div>
          ))}
        </div>

        {contextReport.relevantDrivers.length > 0 && (
          <ul style={{ margin: '10px 0 0', paddingLeft: 18, fontSize: 12, color: 'var(--slate)' }}>
            {contextReport.relevantDrivers.slice(0, 5).map((d: string, idx: number) => (
              <li key={idx}>{d}</li>
            ))}
          </ul>
        )}

        {contextReport.missingContextNotes.length > 0 && (
          <div style={{ marginTop: 8, fontSize: 11, color: 'var(--amber)' }}>
            No confirmado / N/D: {contextReport.missingContextNotes.join(' • ')}
          </div>
        )}
      </div>

      {/* 2. Estadísticas actuales */}
      <div className="card">
        <div className="display" style={{ fontSize: 15, fontWeight: 700, marginBottom: 10 }}>
          2. Estadísticas actuales
        </div>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 7 }}>
          {statRows.map((row) => (
            <div
              key={row.label}
              style={{
                display: 'grid',
                gridTemplateColumns: '80px 1fr 80px',
                alignItems: 'center',
                padding: '6px 10px',
                borderRadius: 8,
                background: 'var(--pitch)'
              }}
            >
              <span className="mono" style={{ fontSize: 13, fontWeight: 700, color: 'var(--neon-green)' }}>
                {row.h}
              </span>
              <span style={{ fontSize: 12, color: 'var(--slate)', textAlign: 'center' }}>
                {row.label}
              </span>
              <span className="mono" style={{ fontSize: 13, fontWeight: 700, color: 'var(--cyan)', textAlign: 'right' }}>
                {row.a}
              </span>
            </div>
          ))}
        </div>
        {match.missingMetrics.length > 0 && (
          <div style={{ marginTop: 10, fontSize: 11, color: 'var(--amber)' }}>
            Métricas no provistas por el feed actual: {match.missingMetrics.join(', ')}
          </div>
        )}
      </div>

      {/* 3. Ritmo 5 / 10 / 15 min y predicción del próximo evento */}
      <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
        3. Ritmo 5 / 10 / 15 min y próximo evento
      </div>
      <div className="card">
        {!pace5.hasSamples && !pace10.hasSamples && !pace15.hasSamples ? (
          <div style={{ fontSize: 12, color: 'var(--slate)' }}>
            {match.status === 'LIVE' || match.status === 'HALFTIME'
              ? 'Muestreando evolución minuto a minuto del partido (aún sin intervalos de 5/10/15 min).'
              : 'El ritmo de 5, 10 y 15 minutos se activa cuando el encuentro está en juego.'}
          </div>
        ) : (
          <div className="pace-grid-3">
            {[
              { title: 'Últ. 5 min', p: pace5 },
              { title: 'Últ. 10 min', p: pace10 },
              { title: 'Últ. 15 min', p: pace15 }
            ].map(({ title, p }) => (
              <div key={title} className="card-elevated" style={{ background: 'var(--pitch)' }}>
                <div className="mono" style={{ fontSize: 11, color: 'var(--cyan)', marginBottom: 4 }}>
                  {title}
                </div>
                {!p.hasSamples ? (
                  <div className="mono" style={{ fontSize: 12, color: 'var(--muted)' }}>
                    N/D
                  </div>
                ) : (
                  <div style={{ fontSize: 12, display: 'flex', flexDirection: 'column', gap: 2 }}>
                    <span>Remates: +{p.shots}</span>
                    <span style={{ color: 'var(--neon-green)' }}>Córners: +{p.corners}</span>
                    <span style={{ color: 'var(--slate)' }}>
                      Faltas: +{p.fouls} • Tarj: +{p.cards}
                    </span>
                  </div>
                )}
              </div>
            ))}
          </div>
        )}
      </div>

      <div className="chip-row">
        <span className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
          Ventana de próximo evento:
        </span>
        {WINDOWS.map((w) => (
          <button
            key={w}
            type="button"
            className={`chip ${windowMin === w ? 'selected' : ''}`}
            onClick={() => setWindowMin(w)}
          >
            {w} min
          </button>
        ))}
      </div>

      {alerts.length > 0 && (
        <div className="cards-grid-2">
          {alerts.map((a) => (
            <MomentumAlertCard key={a.id} alert={a} onClick={() => {}} />
          ))}
        </div>
      )}

      {nextCardForecast && (
        <NextCardPredictionCard
          forecast={nextCardForecast}
          onLogForecast={() => onLogCardForecast(nextCardForecast)}
        />
      )}

      {radarPredictions.length > 0 ? (
        <div className="cards-grid-2">
          {radarPredictions.map((p) => (
            <RadarPredictionCard
              key={`${p.matchId}_${p.eventType}_${p.window}`}
              prediction={p}
              onLogPrediction={() => onLogRadarPrediction(p)}
            />
          ))}
        </div>
      ) : (
        !nextCardForecast && (
          <EmptyDataNotice
            title="Radar en espera"
            subtitle={
              match.status === 'LIVE' || match.status === 'HALFTIME'
                ? 'DATOS INSUFICIENTES para proyectar eventos inmediatos en esta ventana.'
                : 'Las probabilidades minuto a minuto se activan cuando el partido inicia.'
            }
          />
        )
      )}

      {/* 4. Análisis de goles */}
      <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
        4. Análisis de goles
      </div>
      {goalsMarkets.length === 0 ? (
        <div className="card" style={{ fontSize: 12, color: 'var(--slate)' }}>
          DATOS INSUFICIENTES para proyectar mercados de goles con respaldo individual.
        </div>
      ) : (
        <div className="cards-grid-2">
          {goalsMarkets.map((m) => (
            <CompactMarketCard
              key={`goal_${m.marketName}_${m.selection}`}
              market={m}
              onLog={() => onLogMarket(m, m.realDecimalOdds ?? undefined, m.expectedValue ?? undefined)}
            />
          ))}
        </div>
      )}

      {/* 5. Análisis de córners */}
      <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
        5. Análisis de córners
      </div>
      {cornersMarkets.length === 0 ? (
        <div className="card" style={{ fontSize: 12, color: 'var(--slate)' }}>
          DATOS INSUFICIENTES para estimar líneas de córners (sin historial ni conteo en vivo).
        </div>
      ) : (
        <div className="cards-grid-2">
          {cornersMarkets.map((m) => (
            <CompactMarketCard
              key={`cor_${m.marketName}_${m.selection}`}
              market={m}
              onLog={() => onLogMarket(m, m.realDecimalOdds ?? undefined, m.expectedValue ?? undefined)}
            />
          ))}
        </div>
      )}

      {/* 6. Análisis de remates */}
      <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
        6. Análisis de remates
      </div>
      {shotsMarkets.length === 0 ? (
        <div className="card" style={{ fontSize: 12, color: 'var(--slate)' }}>
          DATOS INSUFICIENTES para estimar remates totales o al arco.
        </div>
      ) : (
        <div className="cards-grid-2">
          {shotsMarkets.map((m) => (
            <CompactMarketCard
              key={`shot_${m.marketName}_${m.selection}`}
              market={m}
              onLog={() => onLogMarket(m, m.realDecimalOdds ?? undefined, m.expectedValue ?? undefined)}
            />
          ))}
        </div>
      )}

      {/* 7. Análisis de tarjetas */}
      <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
        7. Análisis de tarjetas y disciplina
      </div>
      {(match.referee != null || totalFouls > 0 || totalYellows > 0) && (
        <div className="card" style={{ borderColor: 'rgba(255, 176, 32, 0.35)', fontSize: 12, color: 'var(--amber)' }}>
          Faltas acumuladas: {totalFouls} • Amarillas: {totalYellows}
          {match.referee ? ` • Árbitro: ${match.referee.name}` : ''}
          {match.referee?.avgCardsPerMatch != null ? ` (${match.referee.avgCardsPerMatch.toFixed(2)} tarj/p)` : ''}
        </div>
      )}
      {cardsMarkets.length === 0 ? (
        <div className="card" style={{ fontSize: 12, color: 'var(--slate)' }}>
          DATOS INSUFICIENTES para mercados de tarjetas (faltan datos arbitrales/disciplinarios).
        </div>
      ) : (
        <div className="cards-grid-2">
          {cardsMarkets.map((m) => (
            <CompactMarketCard
              key={`card_${m.marketName}_${m.selection}`}
              market={m}
              onLog={() => onLogMarket(m, m.realDecimalOdds ?? undefined, m.expectedValue ?? undefined)}
            />
          ))}
        </div>
      )}

      {/* 8. Oportunidades de valor */}
      <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>
        8. Oportunidades de valor
      </div>
      {match.odds == null ? (
        <EmptyDataNotice
          title="Sin cuotas reales disponibles"
          subtitle="No hay cuotas decimales de casas para comparar contra el modelo. No se fabrican cuotas."
        />
      ) : valueBets.length === 0 ? (
        <EmptyDataNotice
          title="NO SE DETECTARON PICKS CON VALOR"
          subtitle="Las cuotas reales disponibles no ofrecen ventaja matemática positiva verificada frente al modelo."
        />
      ) : (
        <div className="cards-grid-2">
          {valueBets.map((vb) => (
            <ValueBetCard
              key={`${vb.marketName}_${vb.selection}`}
              opportunity={vb}
              onLogValueBet={() => onLogValueBet(vb)}
            />
          ))}
        </div>
      )}

      {/* Cronología compacta */}
      {match.events.length > 0 && (
        <div className="card">
          <div className="display" style={{ fontSize: 14, fontWeight: 600, marginBottom: 8 }}>
            Cronología reciente ({match.events.length})
          </div>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            {match.events.slice(0, 10).map((ev, idx) => (
              <div
                key={`${ev.minute}_${ev.type}_${idx}`}
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  fontSize: 12,
                  padding: '6px 10px',
                  background: 'var(--pitch)',
                  borderRadius: 8
                }}
              >
                <span>
                  <strong className="mono" style={{ color: 'var(--neon-green)' }}>{ev.minute}&apos;</strong>{' '}
                  • {ev.type} {ev.playerName ? `— ${ev.playerName}` : ''}
                </span>
                <span className="mono" style={{ color: 'var(--slate)' }}>
                  {ev.side === 'HOME' ? match.homeShortName : ev.side === 'AWAY' ? match.awayShortName : ''}
                </span>
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
};
