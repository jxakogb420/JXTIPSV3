import React from 'react';
import {
  Bookmark,
  CheckCircle2,
  Radar,
  RefreshCw,
  Speed,
  WarningAmber
} from './icons';
import {
  FeedDiagnostics,
  MarketAnalysis,
  MatchSnapshot,
  MomentumAlert,
  RadarPrediction,
  TeamHistoricalProfile,
  ValueBetOpportunity
} from '../types/radar';
import { eventTypeLabel } from '../engines/probabilitySurgeDetector';

export const ConnectionTelemetryBanner: React.FC<{
  diagnostics: FeedDiagnostics;
  isSyncing: boolean;
  onRefresh: () => void;
}> = ({ diagnostics, isSyncing, onRefresh }) => {
  const statusColor =
    diagnostics.connectionStatus === 'CONECTADO'
      ? 'var(--neon-green)'
      : diagnostics.connectionStatus === 'ACTUALIZANDO' || isSyncing
        ? 'var(--cyan)'
        : diagnostics.connectionStatus === 'SIN CONEXIÓN'
          ? 'var(--amber)'
          : 'var(--crimson)';

  const timeText =
    diagnostics.lastUpdatedMs > 0
      ? new Date(diagnostics.lastUpdatedMs).toLocaleTimeString([], {
          hour: '2-digit',
          minute: '2-digit',
          second: '2-digit'
        })
      : '--:--:--';

  return (
    <div
      className="card"
      style={{
        padding: '10px 14px',
        borderColor: 'rgba(56, 189, 248, 0.25)',
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
        gap: 12
      }}
    >
      <div style={{ display: 'flex', alignItems: 'center', gap: 10, minWidth: 0 }}>
        <span
          style={{
            width: 10,
            height: 10,
            borderRadius: 999,
            background: statusColor,
            flexShrink: 0
          }}
        />
        <div style={{ minWidth: 0 }}>
          <div className="mono" style={{ fontSize: 11, fontWeight: 600 }}>
            <span style={{ color: statusColor }}>
              {isSyncing ? 'ACTUALIZANDO' : diagnostics.connectionStatus}
            </span>{' '}
            • {diagnostics.primarySource}
          </div>
          <div
            style={{
              fontSize: 12,
              color: 'var(--slate)',
              whiteSpace: 'nowrap',
              overflow: 'hidden',
              textOverflow: 'ellipsis'
            }}
          >
            Última act: {timeText} • {diagnostics.oddsSource}
          </div>
        </div>
      </div>

      <button
        type="button"
        className="btn-icon"
        aria-label="Actualizar datos en tiempo real"
        onClick={onRefresh}
        title="Sincronizar ahora"
      >
        <RefreshCw size={17} color="var(--neon-green)" />
      </button>
    </div>
  );
};

export const MatchSummaryCard: React.FC<{
  match: MatchSnapshot;
  isPinned: boolean;
  onTogglePin: () => void;
  onOpen: () => void;
  homeHistory?: TeamHistoricalProfile | null;
  awayHistory?: TeamHistoricalProfile | null;
}> = ({ match, isPinned, onTogglePin, onOpen, homeHistory, awayHistory }) => {
  const isLive = match.status === 'LIVE' || match.status === 'HALFTIME';
  const badgeColor =
    match.status === 'LIVE'
      ? 'var(--neon-green)'
      : match.status === 'HALFTIME'
        ? 'var(--cyan)'
        : match.status === 'POSTPONED'
          ? 'var(--amber)'
          : 'var(--slate)';

  const hasStats =
    match.statsHome.shotsTotal != null ||
    match.statsHome.cornersTotal != null ||
    match.statsHome.possessionPct != null;

  const kickoffLabel =
    match.startTimeEpochMs > 0
      ? new Date(match.startTimeEpochMs).toLocaleString('es-ES', {
          day: '2-digit',
          month: '2-digit',
          hour: '2-digit',
          minute: '2-digit'
        })
      : match.clockDisplay;

  const homeHistTag = homeHistory
    ? `Hist ${homeHistory.sampleSize}P: ${(homeHistory.last5AvgGoalsFor ?? homeHistory.avgGoalsFor).toFixed(1)} GF`
    : match.homeFormSummary
      ? `Récord ${match.homeFormSummary}`
      : null;

  const awayHistTag = awayHistory
    ? `Hist ${awayHistory.sampleSize}P: ${(awayHistory.last5AvgGoalsFor ?? awayHistory.avgGoalsFor).toFixed(1)} GF`
    : match.awayFormSummary
      ? `Récord ${match.awayFormSummary}`
      : null;

  return (
    <div
      className="card"
      onClick={onOpen}
      style={{
        cursor: 'pointer',
        borderColor: isLive ? 'rgba(0, 255, 135, 0.42)' : 'var(--border)'
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
        <div style={{ display: 'flex', gap: 6, alignItems: 'center', flexWrap: 'wrap' }}>
          <span className="pill" style={{ background: 'var(--elevated)', color: 'var(--cyan)' }}>
            {match.competition.country.toUpperCase()} • {match.competition.shortName}
          </span>
          {match.isKnockout && (
            <span className="pill" style={{ background: 'var(--deep-amber)', color: 'var(--amber)' }}>
              KO
            </span>
          )}
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
          <span
            className="pill"
            style={{ background: 'rgba(255,255,255,0.06)', color: badgeColor }}
          >
            {match.status} {match.clockDisplay}
          </span>
          <button
            type="button"
            className="btn-icon"
            aria-label="Fijar partido"
            onClick={(e) => {
              e.stopPropagation();
              onTogglePin();
            }}
            style={{ width: 32, height: 32, minWidth: 32, minHeight: 32 }}
          >
            <Bookmark size={15} color={isPinned ? 'var(--neon-green)' : 'var(--slate)'} />
          </button>
        </div>
      </div>

      <div
        style={{
          display: 'grid',
          gridTemplateColumns: '1fr auto 1fr',
          alignItems: 'center',
          gap: 10,
          marginTop: 12
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, minWidth: 0 }}>
          {match.homeLogoUrl && (
            <img
              src={match.homeLogoUrl}
              alt={match.homeTeamName}
              style={{ width: 26, height: 26, borderRadius: 999, objectFit: 'contain' }}
            />
          )}
          <span style={{ fontSize: 14, fontWeight: 600 }}>{match.homeTeamName}</span>
        </div>

        <div style={{ textAlign: 'center', padding: '0 8px' }}>
          <div className="display" style={{ fontSize: 20, fontWeight: 700 }}>
            {match.homeScore != null && match.awayScore != null
              ? `${match.homeScore} : ${match.awayScore}`
              : 'vs'}
          </div>
          <div style={{ fontSize: 11, color: 'var(--muted)' }}>{match.roundOrMatchday}</div>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'flex-end', gap: 8, minWidth: 0 }}>
          <span style={{ fontSize: 14, fontWeight: 600, textAlign: 'right' }}>
            {match.awayTeamName}
          </span>
          {match.awayLogoUrl && (
            <img
              src={match.awayLogoUrl}
              alt={match.awayTeamName}
              style={{ width: 26, height: 26, borderRadius: 999, objectFit: 'contain' }}
            />
          )}
        </div>
      </div>

      {hasStats ? (
        <div
          style={{
            marginTop: 12,
            paddingTop: 10,
            borderTop: '1px solid var(--border)',
            display: 'flex',
            justifyContent: 'space-between',
            fontSize: 11
          }}
          className="mono"
        >
          <span>POS {match.statsHome.possessionPct ?? '-'}%-{match.statsAway.possessionPct ?? '-'}%</span>
          <span>REM {match.statsHome.shotsTotal ?? '-'}-{match.statsAway.shotsTotal ?? '-'}</span>
          <span>A PTA {match.statsHome.shotsOnTarget ?? '-'}-{match.statsAway.shotsOnTarget ?? '-'}</span>
          <span>COR {match.statsHome.cornersTotal ?? '-'}-{match.statsAway.cornersTotal ?? '-'}</span>
          <span>TAR {match.statsHome.yellowCards ?? 0}-{match.statsAway.yellowCards ?? 0}</span>
        </div>
      ) : (
        <div
          style={{
            marginTop: 10,
            paddingTop: 8,
            borderTop: '1px solid var(--border)',
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            gap: 8,
            flexWrap: 'wrap',
            fontSize: 11,
            color: 'var(--slate)'
          }}
          className="mono"
        >
          <span style={{ color: 'var(--cyan)' }}>{kickoffLabel}</span>
          {(homeHistTag || awayHistTag) ? (
            <span>
              {match.homeShortName} {homeHistTag ?? 'N/D'} • {match.awayShortName} {awayHistTag ?? 'N/D'}
            </span>
          ) : (
            <span>Análisis por historial al abrir ficha</span>
          )}
        </div>
      )}

      <div
        className="mono"
        style={{
          marginTop: 8,
          display: 'flex',
          justifyContent: 'space-between',
          fontSize: 10,
          color: 'var(--muted)'
        }}
      >
        <span>Fuente: {match.dataSource}</span>
        <span style={{ color: match.missingMetrics.length ? 'var(--amber)' : 'var(--emerald)' }}>
          {match.missingMetrics.length ? `${match.missingMetrics.length} métricas N/D` : 'Datos completos'}
        </span>
      </div>
    </div>
  );
};

export const RadarPredictionCard: React.FC<{
  prediction: RadarPrediction;
  onLogPrediction: () => void;
}> = ({ prediction, onLogPrediction }) => {
  const pct = Math.round(prediction.probability * 100);
  const accent =
    pct >= 75
      ? 'var(--neon-green)'
      : pct > 65
        ? 'var(--cyan)'
        : 'var(--amber)';

  return (
    <div className="card" style={{ borderColor: 'rgba(56, 189, 248, 0.25)' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10 }}>
        <div>
          <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
            {prediction.matchTitle} • {prediction.minute}&apos;
          </div>
          <div className="display" style={{ fontSize: 17, fontWeight: 700, marginTop: 2 }}>
            {eventTypeLabel(prediction.eventType).toUpperCase()}
          </div>
        </div>

        <div
          style={{
            padding: '6px 12px',
            borderRadius: 10,
            background: 'rgba(255,255,255,0.06)',
            border: `1px solid ${accent}`
          }}
        >
          <span className="display" style={{ fontSize: 20, fontWeight: 700, color: accent }}>
            {pct}%
          </span>
        </div>
      </div>

      <div
        style={{
          height: 6,
          borderRadius: 999,
          background: 'var(--elevated)',
          marginTop: 10,
          overflow: 'hidden'
        }}
      >
        <div style={{ width: `${pct}%`, height: '100%', background: accent }} />
      </div>

      <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginTop: 10 }}>
        <span className="pill" style={{ background: 'var(--elevated)', color: 'var(--crisp-white)' }}>
          Equipo: {prediction.favoredSide === 'HOME' ? 'Local' : prediction.favoredSide === 'AWAY' ? 'Visitante' : 'Equilibrado'}
        </span>
        <span className="pill" style={{ background: 'var(--deep-cyan)', color: 'var(--cyan)' }}>
          Próximos {prediction.window} min
        </span>
        <span className="pill" style={{ background: 'rgba(255,255,255,0.06)', color: accent }}>
          {pct}% Acierto est.
        </span>
      </div>

      <div style={{ marginTop: 10, fontSize: 13, fontWeight: 600 }}>
        Tendencia: {prediction.recentTrend}
      </div>
      <ul style={{ margin: '6px 0 0', paddingLeft: 18, fontSize: 12, color: 'var(--slate)' }}>
        {prediction.justifications.map((j, i) => (
          <li key={i}>{j}</li>
        ))}
      </ul>

      <div
        style={{
          marginTop: 10,
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          gap: 10
        }}
      >
        <span className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>
          {prediction.methodology}
        </span>
        <button
          type="button"
          className="btn"
          onClick={onLogPrediction}
          style={{ borderColor: accent, color: accent }}
        >
          Registrar
        </button>
      </div>
    </div>
  );
};

export const ValueBetCard: React.FC<{
  opportunity: ValueBetOpportunity;
  onLogValueBet: () => void;
}> = ({ opportunity, onLogValueBet }) => {
  const hitPct = Math.round(opportunity.modelProbability * 100);
  const isTopTier = hitPct >= 75;
  const accent = isTopTier ? 'var(--neon-green)' : 'var(--cyan)';
  const hitLabel = `${hitPct}% ACIERTO`;

  return (
    <div
      className="card"
      style={{
        borderLeft: `5px solid ${accent}`,
        borderColor: opportunity.isConfirmedValueBet ? accent : 'var(--border)'
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', gap: 10, alignItems: 'flex-start' }}>
        <div>
          <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
            {opportunity.matchTitle} • {opportunity.competitionName}
          </div>
          <div className="display" style={{ fontSize: 16, fontWeight: 700, marginTop: 2 }}>
            {opportunity.marketName}: {opportunity.selection}
          </div>
        </div>

        <span
          className="pill"
          style={{
            color: opportunity.isConfirmedValueBet ? accent : 'var(--slate)',
            background: opportunity.isConfirmedValueBet ? 'rgba(255,255,255,0.06)' : 'var(--elevated)'
          }}
        >
          {opportunity.statusLabel}
        </span>
      </div>

      <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginTop: 10 }}>
        <span className="pill" style={{ color: accent, background: 'rgba(255,255,255,0.06)', border: `1px solid ${accent}` }}>
          {isTopTier ? <CheckCircle2 size={13} color={accent} /> : <Speed size={13} color={accent} />}
          {hitLabel}
        </span>
        <span className="pill" style={{ color: 'var(--neon-green)', background: 'var(--deep-emerald)' }}>
          Cuota ≥ 1.50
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
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>Cuota Real</div>
          <div className="display" style={{ fontSize: 16, fontWeight: 700 }}>{opportunity.realDecimalOdds.toFixed(2)}</div>
        </div>
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>Prob. Implícita</div>
          <div className="display" style={{ fontSize: 16, fontWeight: 700, color: 'var(--slate)' }}>
            {Math.round(opportunity.impliedProbability * 100)}%
          </div>
        </div>
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>Prob. IA</div>
          <div className="display" style={{ fontSize: 16, fontWeight: 700, color: 'var(--cyan)' }}>
            {Math.round(opportunity.modelProbability * 100)}%
          </div>
        </div>
        <div>
          <div className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>EV</div>
          <div
            className="display"
            style={{
              fontSize: 16,
              fontWeight: 700,
              color: opportunity.expectedValue > 0 ? 'var(--neon-green)' : 'var(--crimson)'
            }}
          >
            {opportunity.expectedValue >= 0 ? '+' : ''}
            {(opportunity.expectedValue * 100).toFixed(1)}%
          </div>
        </div>
      </div>

      <div
        style={{
          marginTop: 12,
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          gap: 8
        }}
      >
        <div style={{ fontSize: 11, color: 'var(--slate)' }}>
          Casa: {opportunity.bookmaker} • Dif: {(opportunity.probabilityDifference * 100 >= 0 ? '+' : '')}
          {(opportunity.probabilityDifference * 100).toFixed(1)} pp • Confianza {opportunity.confidence}
        </div>
        {opportunity.isConfirmedValueBet && (
          <button
            type="button"
            className="btn"
            onClick={onLogValueBet}
            style={{ background: accent, color: 'var(--obsidian)', borderColor: accent }}
          >
            Auditar EV
          </button>
        )}
      </div>
      {opportunity.supportingStats && opportunity.supportingStats.length > 0 && (
        <ul style={{ margin: '8px 0 0', paddingLeft: 18, fontSize: 11, color: 'var(--slate)' }}>
          {opportunity.supportingStats.slice(0, 2).map((s, idx) => (
            <li key={idx}>{s}</li>
          ))}
        </ul>
      )}
      {opportunity.mainRisks && opportunity.mainRisks.length > 0 && (
        <div style={{ marginTop: 6, fontSize: 11, color: 'var(--amber)' }}>
          Riesgo principal: {opportunity.mainRisks[0]}
        </div>
      )}
    </div>
  );
};

export const MarketAnalysisCard: React.FC<{
  market: MarketAnalysis;
  onLogMarket: () => void;
  onOpenMatch: () => void;
}> = ({ market, onLogMarket, onOpenMatch }) => {
  const hitPct = Math.round(market.modelProbability * 100);
  const accent =
    hitPct >= 75
      ? 'var(--neon-green)'
      : hitPct > 65
        ? 'var(--cyan)'
        : 'var(--amber)';

  return (
    <div className="card">
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10 }}>
        <div>
          <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
            {market.matchTitle} • {market.competitionName}
          </div>
          <div className="display" style={{ fontSize: 16, fontWeight: 700, marginTop: 2 }}>
            {market.marketName} — {market.selection}
          </div>
        </div>

        <span className="pill" style={{ fontSize: 15, color: accent, background: 'rgba(255,255,255,0.06)', border: `1px solid ${accent}` }}>
          {hitPct}% Est.
        </span>
      </div>

      <div style={{ display: 'flex', gap: 8, marginTop: 8, flexWrap: 'wrap' }}>
        <span className="pill" style={{ color: accent, background: 'rgba(255,255,255,0.06)' }}>
          Confianza: {market.confidence}
        </span>
        <span className="pill" style={{ color: 'var(--cyan)', background: 'var(--deep-cyan)' }}>
          Cuota justa: {market.fairOdds.toFixed(2)}
        </span>
        {market.realDecimalOdds != null && (
          <span className="pill" style={{ color: 'var(--neon-green)', background: 'var(--deep-emerald)' }}>
            Cuota real: {market.realDecimalOdds.toFixed(2)}
          </span>
        )}
        {market.impliedProbability != null && (
          <span className="pill" style={{ color: 'var(--slate)', background: 'var(--elevated)' }}>
            Implícita: {Math.round(market.impliedProbability * 100)}%
          </span>
        )}
        {market.edgePointsPct != null && (
          <span
            className="pill"
            style={{
              color: market.edgePointsPct >= 0 ? 'var(--neon-green)' : 'var(--amber)',
              background: 'var(--elevated)'
            }}
          >
            Dif: {market.edgePointsPct >= 0 ? '+' : ''}{market.edgePointsPct.toFixed(1)} pp
          </span>
        )}
        {market.expectedValue != null && (
          <span
            className="pill"
            style={{
              color: market.expectedValue > 0 ? 'var(--neon-green)' : 'var(--crimson)',
              background: 'var(--elevated)'
            }}
          >
            EV: {market.expectedValue >= 0 ? '+' : ''}{(market.expectedValue * 100).toFixed(1)}%
          </span>
        )}
      </div>

      <ul style={{ margin: '8px 0 0', paddingLeft: 18, fontSize: 12, color: 'var(--slate)' }}>
        {market.statisticalDrivers.map((d, i) => (
          <li key={i}>{d}</li>
        ))}
      </ul>

      {market.mainRisks && market.mainRisks.length > 0 && (
        <div style={{ marginTop: 6, fontSize: 11, color: 'var(--amber)' }}>
          Riesgos: {market.mainRisks.join(' • ')}
        </div>
      )}

      {market.dataSufficiencyNote && (
        <div style={{ marginTop: 6, fontSize: 11, color: 'var(--amber)' }}>
          Nota de datos: {market.dataSufficiencyNote}
        </div>
      )}

      <div
        style={{
          marginTop: 10,
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          gap: 8
        }}
      >
        <span className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>
          {market.methodology}
        </span>
        <div style={{ display: 'flex', gap: 6 }}>
          <button type="button" className="btn btn-ghost" onClick={onOpenMatch} style={{ color: 'var(--cyan)' }}>
            Ficha
          </button>
          <button type="button" className="btn" onClick={onLogMarket} style={{ color: accent, borderColor: accent }}>
            Registrar
          </button>
        </div>
      </div>
    </div>
  );
};

export const MomentumAlertCard: React.FC<{
  alert: MomentumAlert;
  onClick: () => void;
}> = ({ alert, onClick }) => {
  const accent =
    alert.severity === 'HIGH'
      ? 'var(--crimson)'
      : alert.severity === 'MODERATE'
        ? 'var(--amber)'
        : 'var(--cyan)';
  return (
    <div
      className="card"
      onClick={onClick}
      style={{
        cursor: 'pointer',
        background: 'rgba(49, 33, 7, 0.45)',
        borderColor: accent
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
          <WarningAmber size={16} color={accent} />
          <span className="mono" style={{ fontSize: 11, fontWeight: 700, color: accent }}>
            {alert.title}
          </span>
        </div>
        <span className="mono" style={{ fontSize: 11 }}>
          {alert.windowMinutes} min
        </span>
      </div>
      <div style={{ fontSize: 14, fontWeight: 600, marginTop: 6 }}>
        {alert.matchTitle} ({alert.competitionName})
      </div>
      <div style={{ fontSize: 12, color: 'var(--slate)', marginTop: 4 }}>{alert.description}</div>
      <ul style={{ margin: '6px 0 0', paddingLeft: 18, fontSize: 11, color: 'var(--crisp-white)' }}>
        {alert.statisticalBasis.map((b, i) => (
          <li key={i}>{b}</li>
        ))}
      </ul>
    </div>
  );
};

export const EmptyDataNotice: React.FC<{
  title: string;
  subtitle: string;
}> = ({ title, subtitle }) => (
  <div className="card" style={{ textAlign: 'center', padding: 28 }}>
    <div style={{ display: 'inline-flex', marginBottom: 8 }}>
      <Radar size={32} color="var(--neon-green)" />
    </div>
    <div className="display" style={{ fontSize: 16, fontWeight: 600 }}>
      {title}
    </div>
    <p style={{ margin: '6px auto 0', maxWidth: 520, fontSize: 13, color: 'var(--slate)' }}>
      {subtitle}
    </p>
  </div>
);
