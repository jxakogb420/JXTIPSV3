import React, { useState } from 'react';
import {
  BellRing,
  Bolt,
  Close,
  Flag,
  SportsSoccer,
  Style,
  TrendingUp,
  WarningAmber
} from './icons';
import { AlertSeverity, ProbabilitySurgeEvent, RadarEventType } from '../types/radar';
import { eventTypeLabel } from '../engines/probabilitySurgeDetector';

function severityColors(severity: AlertSeverity) {
  if (severity === 'HIGH') {
    return {
      accent: 'var(--crimson)',
      bg: 'linear-gradient(100deg, rgba(51, 15, 23, 0.92), rgba(18, 27, 37, 0.96))',
      border: 'rgba(255, 77, 106, 0.65)',
      label: 'PRIORIDAD ALTA'
    };
  }
  if (severity === 'MODERATE') {
    return {
      accent: 'var(--amber)',
      bg: 'linear-gradient(100deg, rgba(49, 33, 7, 0.92), rgba(18, 27, 37, 0.96))',
      border: 'rgba(255, 176, 32, 0.65)',
      label: 'SUBIDA ACTIVA'
    };
  }
  return {
    accent: 'var(--cyan)',
    bg: 'linear-gradient(100deg, rgba(11, 37, 54, 0.92), rgba(18, 27, 37, 0.96))',
    border: 'rgba(56, 189, 248, 0.55)',
    label: 'SEÑAL EN VIVO'
  };
}

function EventIcon({ type, color }: { type: RadarEventType; color: string }) {
  if (type === 'NEXT_CARD' || type === 'NEXT_FOUL') return <Style size={14} color={color} />;
  if (type === 'NEXT_CORNER') return <Flag size={14} color={color} />;
  if (type === 'DANGEROUS_ATTACK') return <Bolt size={14} color={color} />;
  if (type === 'NO_RELEVANT_EVENT') return <WarningAmber size={14} color={color} />;
  return <SportsSoccer size={14} color={color} />;
}

export const PriorityAlertBannerDeck: React.FC<{
  alerts: ProbabilitySurgeEvent[];
  onOpenMatch: (matchId: string) => void;
  onDismissAlert: (alertId: string) => void;
}> = ({ alerts, onOpenMatch, onDismissAlert }) => {
  const [showAll, setShowAll] = useState(false);

  if (alerts.length === 0) return null;

  const hasHigh = alerts.some((a) => a.severity === 'HIGH');
  const headerAccent = hasHigh ? 'var(--crimson)' : 'var(--amber)';
  const visible = showAll ? alerts : alerts.slice(0, 2);

  return (
    <section
      data-testid="priority-alert-deck"
      className="animate-in"
      style={{ display: 'flex', flexDirection: 'column', gap: 10 }}
    >
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          gap: 10
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
          <span
            className={hasHigh ? 'pulse-dot' : ''}
            style={{
              width: 10,
              height: 10,
              borderRadius: 999,
              background: headerAccent,
              display: 'inline-block'
            }}
          />
          <BellRing size={17} color={headerAccent} />
          <span className="display" style={{ fontSize: 15, fontWeight: 700 }}>
            Alertas de Probabilidad
          </span>
          <span
            className="pill"
            style={{
              color: headerAccent,
              background: 'rgba(255, 77, 106, 0.14)',
              border: `1px solid ${headerAccent}`
            }}
          >
            {alerts.length}
          </span>
        </div>

        {alerts.length > 2 && (
          <button
            type="button"
            className="btn btn-ghost"
            onClick={() => setShowAll((s) => !s)}
            style={{ color: headerAccent }}
          >
            {showAll ? 'Ocultar' : `Ver todas (${alerts.length})`}
          </button>
        )}
      </div>

      {visible.map((alert) => (
        <ProbabilityPriorityBanner
          key={alert.id}
          alert={alert}
          onOpenMatch={() => onOpenMatch(alert.matchId)}
          onDismiss={() => onDismissAlert(alert.id)}
        />
      ))}
    </section>
  );
};

export const ProbabilityPriorityBanner: React.FC<{
  alert: ProbabilitySurgeEvent;
  onOpenMatch: () => void;
  onDismiss: () => void;
}> = ({ alert, onOpenMatch, onDismiss }) => {
  const palette = severityColors(alert.severity);
  const currPct = Math.round(alert.currentProbability * 100);
  const prevPct = alert.previousProbability != null ? Math.round(alert.previousProbability * 100) : null;
  const deltaPct = alert.deltaProbability != null ? Math.round(alert.deltaProbability * 100) : null;

  return (
    <div
      data-testid={`priority-alert-banner-${alert.id}`}
      style={{
        background: palette.bg,
        border: `1.5px solid ${palette.border}`,
        borderLeft: `5px solid ${palette.accent}`,
        borderRadius: 14,
        padding: 14,
        display: 'flex',
        flexDirection: 'column',
        gap: 10
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
          <span
            className="pill"
            style={{
              color: palette.accent,
              background: 'rgba(255,255,255,0.06)',
              border: `1px solid ${palette.border}`
            }}
          >
            <EventIcon type={alert.eventType} color={palette.accent} />
            {palette.label}
          </span>
          <span className="mono" style={{ fontSize: 12, fontWeight: 600 }}>
            {alert.matchTitle} • {alert.minute}&apos;
          </span>
        </div>

        <button
          type="button"
          className="btn-icon"
          aria-label="Descartar alerta"
          onClick={onDismiss}
          style={{ width: 34, height: 34, minWidth: 34, minHeight: 34 }}
        >
          <Close size={16} color="var(--slate)" />
        </button>
      </div>

      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 12 }}>
        <div style={{ flex: 1, minWidth: 0 }}>
          <div className="display" style={{ fontSize: 15, fontWeight: 700, color: 'var(--crisp-white)' }}>
            {alert.title}
          </div>
          <div style={{ fontSize: 12, color: 'var(--slate)', marginTop: 2 }}>
            {alert.competitionName} • Próximos {alert.window} min
          </div>
        </div>

        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            gap: 8,
            padding: '6px 11px',
            borderRadius: 10,
            background: 'rgba(255,255,255,0.06)',
            border: `1px solid ${palette.border}`
          }}
        >
          <TrendingUp size={17} color={palette.accent} />
          <div style={{ textAlign: 'right' }}>
            <div className="mono" style={{ fontSize: 16, fontWeight: 700, color: palette.accent }}>
              {deltaPct != null && deltaPct > 0 ? `+${deltaPct}%` : `${currPct}%`}
            </div>
            <div className="mono" style={{ fontSize: 10, color: 'var(--crisp-white)' }}>
              {prevPct != null ? `${prevPct}% → ${currPct}%` : 'Prob. actual'}
            </div>
          </div>
        </div>
      </div>

      {/* Comparative probability bar */}
      <div
        style={{
          position: 'relative',
          height: 7,
          borderRadius: 999,
          background: 'var(--elevated)',
          overflow: 'hidden'
        }}
      >
        <div
          style={{
            position: 'absolute',
            left: 0,
            top: 0,
            bottom: 0,
            width: `${Math.min(100, Math.max(3, currPct))}%`,
            background: palette.accent,
            borderRadius: 999,
            transition: 'width 0.3s ease'
          }}
        />
        {prevPct != null && prevPct < currPct && (
          <div
            style={{
              position: 'absolute',
              left: 0,
              top: 0,
              bottom: 0,
              width: `${Math.min(100, Math.max(0, prevPct))}%`,
              background: 'rgba(148, 163, 184, 0.72)',
              borderRadius: 999
            }}
          />
        )}
      </div>

      <p style={{ margin: 0, fontSize: 13, color: 'rgba(244, 247, 251, 0.92)', lineHeight: 1.4 }}>
        {alert.reason}
      </p>

      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
          {alert.favoredSide !== 'NEUTRAL' && (
            <span
              className="pill"
              style={{
                color: palette.accent,
                background: 'rgba(255,255,255,0.06)'
              }}
            >
              Riesgo: {alert.favoredSide === 'HOME' ? 'Local' : 'Visitante'}
            </span>
          )}
          <span
            className="pill"
            style={{
              color: 'var(--cyan)',
              background: 'rgba(56, 189, 248, 0.14)'
            }}
          >
            {eventTypeLabel(alert.eventType)}
          </span>
        </div>

        <button
          type="button"
          className="btn"
          onClick={onOpenMatch}
          style={{ borderColor: palette.border, color: palette.accent }}
        >
          Ver partido
        </button>
      </div>
    </div>
  );
};

export interface ToastNotificationItem {
  id: string;
  surge?: ProbabilitySurgeEvent;
  message?: string;
}

export const ProbabilitySurgeSnackbarStack: React.FC<{
  items: ToastNotificationItem[];
  onOpenMatch: (matchId: string) => void;
  onDismiss: (id: string) => void;
}> = ({ items, onOpenMatch, onDismiss }) => {
  if (items.length === 0) return null;

  return (
    <div className="snackbar-stack" aria-live="polite">
      {items.map((item) => {
        if (!item.surge) {
          return (
            <div
              key={item.id}
              className="snackbar-item"
              style={{ border: '1px solid rgba(0, 255, 135, 0.4)' }}
            >
              <div style={{ flex: 1, fontSize: 13 }}>{item.message}</div>
              <button
                type="button"
                className="btn-icon"
                aria-label="Cerrar"
                onClick={() => onDismiss(item.id)}
                style={{ width: 32, height: 32, minWidth: 32, minHeight: 32 }}
              >
                <Close size={15} color="var(--slate)" />
              </button>
            </div>
          );
        }

        const s = item.surge;
        const palette = severityColors(s.severity);
        const currPct = Math.round(s.currentProbability * 100);
        const prevPct = s.previousProbability != null ? Math.round(s.previousProbability * 100) : null;
        const deltaPct = s.deltaProbability != null ? Math.round(s.deltaProbability * 100) : null;

        return (
          <div
            key={item.id}
            className="snackbar-item"
            data-testid={`probability-surge-snackbar-${s.matchId}`}
            style={{
              background: palette.bg,
              border: `1.4px solid ${palette.border}`
            }}
          >
            <div
              style={{
                width: 38,
                height: 38,
                borderRadius: 10,
                background: 'rgba(255,255,255,0.06)',
                border: `1px solid ${palette.border}`,
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                flexShrink: 0
              }}
            >
              <TrendingUp size={18} color={palette.accent} />
            </div>

            <div style={{ flex: 1, minWidth: 0 }}>
              <div className="mono" style={{ fontSize: 11, fontWeight: 700, color: palette.accent }}>
                {deltaPct != null && deltaPct > 0
                  ? `+${deltaPct}% (${prevPct}%→${currPct}%)`
                  : `${currPct}% AHORA`}{' '}
                <span style={{ color: 'var(--slate)', fontWeight: 500 }}>• {s.minute}&apos;</span>
              </div>
              <div
                style={{
                  fontSize: 13,
                  fontWeight: 600,
                  whiteSpace: 'nowrap',
                  overflow: 'hidden',
                  textOverflow: 'ellipsis'
                }}
              >
                {s.matchTitle} • {eventTypeLabel(s.eventType)}
              </div>
              <div
                style={{
                  fontSize: 11,
                  color: 'var(--slate)',
                  whiteSpace: 'nowrap',
                  overflow: 'hidden',
                  textOverflow: 'ellipsis'
                }}
              >
                {s.reason}
              </div>
            </div>

            <button
              type="button"
              className="btn"
              onClick={() => {
                onDismiss(item.id);
                onOpenMatch(s.matchId);
              }}
              style={{ color: palette.accent, borderColor: palette.border, padding: '6px 10px' }}
            >
              Ver
            </button>
            <button
              type="button"
              className="btn-icon"
              aria-label="Cerrar notificación"
              onClick={() => onDismiss(item.id)}
              style={{ width: 32, height: 32, minWidth: 32, minHeight: 32 }}
            >
              <Close size={15} color="var(--slate)" />
            </button>
          </div>
        );
      })}
    </div>
  );
};
