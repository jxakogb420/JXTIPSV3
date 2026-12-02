import React from 'react';
import { Gavel, Style, WarningAmber } from './icons';
import { NextCardForecast } from '../types/radar';

export const NextCardPredictionCard: React.FC<{
  forecast: NextCardForecast;
  onLogForecast: () => void;
  onOpenMatch?: () => void;
}> = ({ forecast, onLogForecast, onOpenMatch }) => {
  const accent = !forecast.hasSufficientData
    ? 'var(--amber)'
    : forecast.confidence === 'Alta'
      ? 'var(--neon-green)'
      : forecast.confidence === 'Media'
        ? 'var(--cyan)'
        : 'var(--amber)';

  const updated = new Date(forecast.lastUpdatedMs).toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit'
  });

  const riskLabel =
    forecast.highestRiskSide === 'HOME'
      ? 'Local'
      : forecast.highestRiskSide === 'AWAY'
        ? 'Visitante'
        : 'Equilibrado';

  return (
    <div
      className="card"
      style={{
        borderColor: forecast.hasSufficientData ? 'rgba(255, 176, 32, 0.45)' : 'rgba(255, 176, 32, 0.35)'
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 12 }}>
        <div style={{ flex: 1 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <Style size={16} color="var(--amber)" />
            <span className="mono" style={{ fontSize: 12, fontWeight: 700, color: 'var(--amber)' }}>
              PRÓXIMA TARJETA
            </span>
          </div>
          <div className="display" style={{ fontSize: 17, fontWeight: 700, marginTop: 4 }}>
            {forecast.matchTitle} • {forecast.minute}&apos;
          </div>
          <div className="mono" style={{ fontSize: 11, color: 'var(--muted)', marginTop: 2 }}>
            {forecast.competitionName} • {forecast.dataSource} • Act: {updated}
          </div>
        </div>

        {forecast.hasSufficientData && forecast.anyCardProbability != null ? (
          <div
            style={{
              padding: '8px 14px',
              borderRadius: 12,
              background: 'rgba(255,255,255,0.05)',
              border: `1px solid ${accent}`,
              textAlign: 'center'
            }}
          >
            <div className="display" style={{ fontSize: 22, fontWeight: 700, color: accent }}>
              {Math.round(forecast.anyCardProbability * 100)}%
            </div>
            <div className="mono" style={{ fontSize: 10, color: 'var(--slate)' }}>
              Probabilidad
            </div>
          </div>
        ) : (
          <span
            className="pill"
            style={{
              color: 'var(--amber)',
              background: 'var(--deep-amber)',
              border: '1px solid rgba(255,176,32,0.5)'
            }}
          >
            DATOS INSUFICIENTES
          </span>
        )}
      </div>

      {!forecast.hasSufficientData ? (
        <div
          style={{
            marginTop: 12,
            padding: 12,
            borderRadius: 10,
            background: 'rgba(49, 33, 7, 0.55)',
            border: '1px solid rgba(255, 176, 32, 0.45)',
            display: 'flex',
            gap: 10,
            alignItems: 'flex-start'
          }}
        >
          <WarningAmber size={18} color="var(--amber)" />
          <div>
            <div style={{ fontSize: 13, fontWeight: 700, color: 'var(--amber)' }}>
              DATOS INSUFICIENTES
            </div>
            <div style={{ fontSize: 12, color: 'var(--slate)', marginTop: 3 }}>
              {forecast.automaticExplanation}
            </div>
          </div>
        </div>
      ) : (
        <>
          <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6, marginTop: 12 }}>
            <span className="pill" style={{ color: 'var(--crisp-white)', background: 'var(--elevated)' }}>
              Mayor riesgo: {riskLabel}
            </span>
            <span className="pill" style={{ color: 'var(--cyan)', background: 'var(--deep-cyan)' }}>
              Ventana: próximos {forecast.window} min
            </span>
            <span className="pill" style={{ color: accent, background: 'rgba(255,255,255,0.06)' }}>
              Confianza: {forecast.confidence}
            </span>
          </div>

          {/* Desglose competing risks */}
          <div
            style={{
              display: 'grid',
              gridTemplateColumns: 'repeat(3, minmax(0, 1fr))',
              gap: 8,
              marginTop: 12
            }}
          >
            <div className="card-elevated" style={{ padding: 10 }}>
              <div className="mono" style={{ fontSize: 10, color: 'var(--slate)' }}>
                Tarjeta Local
              </div>
              <div className="mono" style={{ fontSize: 15, fontWeight: 700, color: 'var(--neon-green)' }}>
                {Math.round((forecast.homeCardProbability ?? 0) * 100)}%
              </div>
            </div>
            <div className="card-elevated" style={{ padding: 10 }}>
              <div className="mono" style={{ fontSize: 10, color: 'var(--slate)' }}>
                Tarjeta Visitante
              </div>
              <div className="mono" style={{ fontSize: 15, fontWeight: 700, color: 'var(--amber)' }}>
                {Math.round((forecast.awayCardProbability ?? 0) * 100)}%
              </div>
            </div>
            <div className="card-elevated" style={{ padding: 10 }}>
              <div className="mono" style={{ fontSize: 10, color: 'var(--slate)' }}>
                Sin tarjeta
              </div>
              <div className="mono" style={{ fontSize: 15, fontWeight: 700, color: 'var(--cyan)' }}>
                {Math.round((forecast.noCardProbability ?? 0) * 100)}%
              </div>
            </div>
          </div>

          {/* Ventanas 3/5/10/15 */}
          <div
            style={{
              display: 'grid',
              gridTemplateColumns: 'repeat(4, minmax(0, 1fr))',
              gap: 6,
              marginTop: 10
            }}
          >
            {forecast.windowBreakdown.map((w) => (
              <div
                key={w.window}
                style={{
                  padding: '6px 8px',
                  borderRadius: 8,
                  background: w.window === forecast.window ? 'var(--deep-emerald)' : 'var(--pitch)',
                  border: `1px solid ${w.window === forecast.window ? 'rgba(0,255,135,0.45)' : 'var(--border)'}`,
                  textAlign: 'center'
                }}
              >
                <div className="mono" style={{ fontSize: 10, color: 'var(--slate)' }}>
                  {w.window}m
                </div>
                <div className="mono" style={{ fontSize: 13, fontWeight: 700, color: 'var(--crisp-white)' }}>
                  {Math.round(w.anyCardProbability * 100)}%
                </div>
              </div>
            ))}
          </div>

          {/* 5 indicadores */}
          <div style={{ marginTop: 12, display: 'flex', flexDirection: 'column', gap: 6 }}>
            <div className="mono" style={{ fontSize: 11, color: 'var(--slate)' }}>
              INDICADORES EN VIVO
            </div>
            {forecast.indicators.map((ind) => (
              <div
                key={ind.label}
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  gap: 10,
                  fontSize: 12,
                  padding: '5px 8px',
                  borderRadius: 8,
                  background: 'var(--pitch)'
                }}
              >
                <span style={{ color: 'var(--slate)' }}>{ind.label}</span>
                <span
                  className="mono"
                  style={{
                    color: ind.isAvailable ? 'var(--crisp-white)' : 'var(--muted)',
                    textAlign: 'right'
                  }}
                >
                  {ind.value}
                </span>
              </div>
            ))}
          </div>

          {forecast.bookedPlayers.length > 0 && (
            <div style={{ marginTop: 10, display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center' }}>
              <Gavel size={14} color="var(--amber)" />
              <span style={{ fontSize: 11, color: 'var(--slate)' }}>Amonestados:</span>
              {forecast.bookedPlayers.slice(0, 6).map((p) => (
                <span
                  key={`${p.playerName}_${p.teamSide}`}
                  className="pill"
                  style={{ background: 'var(--deep-amber)', color: 'var(--amber)' }}
                >
                  {p.playerName} ({p.teamSide === 'HOME' ? 'L' : 'V'})
                </span>
              ))}
            </div>
          )}

          <p style={{ margin: '10px 0 0', fontSize: 12, color: 'var(--slate)', lineHeight: 1.45 }}>
            {forecast.automaticExplanation}
          </p>
        </>
      )}

      {forecast.missingTelemetryNotes.length > 0 && (
        <div style={{ marginTop: 8, fontSize: 11, color: 'var(--muted)' }}>
          Datos no provistos: {forecast.missingTelemetryNotes.join(' • ')}
        </div>
      )}

      <div
        style={{
          marginTop: 12,
          paddingTop: 10,
          borderTop: '1px solid var(--border)',
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          gap: 8,
          flexWrap: 'wrap'
        }}
      >
        <span className="mono" style={{ fontSize: 10, color: 'var(--muted)' }}>
          {forecast.methodology}
        </span>
        <div style={{ display: 'flex', gap: 8 }}>
          {onOpenMatch && (
            <button type="button" className="btn btn-ghost" onClick={onOpenMatch} style={{ color: 'var(--cyan)' }}>
              Ficha
            </button>
          )}
          {forecast.hasSufficientData && (
            <button
              type="button"
              className="btn"
              onClick={onLogForecast}
              style={{ borderColor: accent, color: accent }}
            >
              Registrar
            </button>
          )}
        </div>
      </div>
    </div>
  );
};
