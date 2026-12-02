import React from 'react';
import { CalibrationBucket, MatchTimePoint } from '../types/radar';

export const PressureTimelineChart: React.FC<{
  points: MatchTimePoint[];
  homeLabel: string;
  awayLabel: string;
}> = ({ points, homeLabel, awayLabel }) => {
  return (
    <div className="card">
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 }}>
        <span className="display" style={{ fontSize: 15, fontWeight: 600 }}>
          Presión Territorial en Vivo
        </span>
        <div className="mono" style={{ display: 'flex', gap: 10, fontSize: 11 }}>
          <span style={{ color: 'var(--neon-green)' }}>● {homeLabel}</span>
          <span style={{ color: 'var(--cyan)' }}>● {awayLabel}</span>
        </div>
      </div>
      {points.length < 2 ? (
        <p style={{ margin: 0, fontSize: 12, color: 'var(--slate)' }}>
          Recopilando puntos minuto a minuto reales. Se requieren al menos 2 actualizaciones en vivo para trazar la curva.
        </p>
      ) : (
        <svg viewBox="0 0 600 150" style={{ width: '100%', height: 150, display: 'block' }}>
          <line x1="0" y1="75" x2="600" y2="75" stroke="#243244" strokeWidth="1.5" strokeDasharray="4 4" />
          <PolylinePath
            points={points}
            getY={(p) => 150 - (Math.max(0, Math.min(100, p.homePressureIndex)) / 100) * 140 - 5}
            color="#00FF87"
          />
          <PolylinePath
            points={points}
            getY={(p) => 150 - (Math.max(0, Math.min(100, p.awayPressureIndex)) / 100) * 140 - 5}
            color="#38BDF8"
          />
        </svg>
      )}
    </div>
  );
};

export const CumulativeEvolutionChart: React.FC<{
  title: string;
  points: MatchTimePoint[];
  homeSelector: (p: MatchTimePoint) => number;
  awaySelector: (p: MatchTimePoint) => number;
  homeLabel: string;
  awayLabel: string;
}> = ({ title, points, homeSelector, awaySelector, homeLabel, awayLabel }) => {
  const maxVal = Math.max(
    1,
    ...points.map((p) => Math.max(homeSelector(p), awaySelector(p)))
  );

  return (
    <div className="card">
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 }}>
        <span className="display" style={{ fontSize: 15, fontWeight: 600 }}>
          {title}
        </span>
        <div className="mono" style={{ display: 'flex', gap: 10, fontSize: 11 }}>
          <span style={{ color: 'var(--neon-green)' }}>● {homeLabel}</span>
          <span style={{ color: 'var(--amber)' }}>● {awayLabel}</span>
        </div>
      </div>
      {points.length < 2 ? (
        <p style={{ margin: 0, fontSize: 12, color: 'var(--slate)' }}>
          Evolución temporal disponible tras al menos 2 capturas reales en vivo.
        </p>
      ) : (
        <svg viewBox="0 0 600 130" style={{ width: '100%', height: 130, display: 'block' }}>
          <PolylinePath
            points={points}
            getY={(p) => 122 - (homeSelector(p) / maxVal) * 110}
            color="#00FF87"
          />
          <PolylinePath
            points={points}
            getY={(p) => 122 - (awaySelector(p) / maxVal) * 110}
            color="#FFB020"
          />
        </svg>
      )}
    </div>
  );
};

const PolylinePath: React.FC<{
  points: MatchTimePoint[];
  getY: (p: MatchTimePoint) => number;
  color: string;
}> = ({ points, getY, color }) => {
  const minMin = points[0].minute;
  const maxMin = Math.max(minMin + 1, points[points.length - 1].minute);
  const coords = points
    .map((pt) => {
      const x = ((pt.minute - minMin) / (maxMin - minMin)) * 590 + 5;
      const y = getY(pt);
      return `${x.toFixed(1)},${y.toFixed(1)}`;
    })
    .join(' ');
  return <polyline fill="none" stroke={color} strokeWidth="3" strokeLinecap="round" points={coords} />;
};

export const CalibrationCurveChart: React.FC<{ buckets: CalibrationBucket[] }> = ({ buckets }) => {
  const valid = buckets.filter((b) => b.sampleCount > 0);
  const pad = 20;
  const w = 600;
  const h = 170;
  const plotW = w - pad * 2;
  const plotH = h - pad * 2;
  const poly = valid
    .map((b) => {
      const x = pad + b.midpointProb * plotW;
      const y = h - pad - b.actualHitRate * plotH;
      return `${x.toFixed(1)},${y.toFixed(1)}`;
    })
    .join(' ');

  return (
    <div className="card">
      <div className="display" style={{ fontSize: 15, fontWeight: 600 }}>
        Curva de Calibración (Modelo vs Real)
      </div>
      <div style={{ fontSize: 12, color: 'var(--slate)', marginTop: 3 }}>
        Diagonal punteada = calibración perfecta • Puntos verdes = tasa real observada
      </div>
      <svg viewBox={`0 0 ${w} ${h}`} style={{ width: '100%', height: 170, display: 'block', marginTop: 10 }}>
        <line x1={pad} y1={h - pad} x2={w - pad} y2={h - pad} stroke="#243244" strokeWidth="2" />
        <line x1={pad} y1={pad} x2={pad} y2={h - pad} stroke="#243244" strokeWidth="2" />
        <line
          x1={pad}
          y1={h - pad}
          x2={w - pad}
          y2={pad}
          stroke="#64748B"
          strokeWidth="1.8"
          strokeDasharray="5 5"
        />
        {valid.length > 1 && <polyline fill="none" stroke="#00FF87" strokeWidth="3" points={poly} />}
        {valid.map((b) => {
          const cx = pad + b.midpointProb * plotW;
          const cy = h - pad - b.actualHitRate * plotH;
          return <circle key={b.label} cx={cx} cy={cy} r="5.5" fill="#00FF87" />;
        })}
      </svg>
      <div style={{ display: 'flex', justifyContent: 'space-between', marginTop: 6, gap: 6 }}>
        {buckets.map((b) => (
          <div key={b.label} className="mono" style={{ textAlign: 'center', fontSize: 10 }}>
            <div style={{ color: 'var(--slate)' }}>{b.label}</div>
            <div style={{ color: b.sampleCount > 0 ? 'var(--neon-green)' : 'var(--muted)' }}>
              {b.sampleCount > 0 ? `${Math.round(b.actualHitRate * 100)}% (n=${b.sampleCount})` : 'n=0'}
            </div>
          </div>
        ))}
      </div>
    </div>
  );
};
