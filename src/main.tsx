import React, { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import App from './App';
import './index.css';

interface ErrorBoundaryState {
  hasError: boolean;
  message: string;
}

class AppErrorBoundary extends React.Component<
  { children: React.ReactNode },
  ErrorBoundaryState
> {
  state: ErrorBoundaryState = { hasError: false, message: '' };

  static getDerivedStateFromError(error: unknown): ErrorBoundaryState {
    return {
      hasError: true,
      message: error instanceof Error ? error.message : 'Error inesperado al renderizar'
    };
  }

  componentDidCatch(error: unknown) {
    console.error('[Football Radar AI] Runtime boundary caught:', error);
  }

  handleRecover = () => {
    this.setState({ hasError: false, message: '' });
  };

  handleResetAndReload = () => {
    try {
      localStorage.removeItem('football_radar_ai_matches_cache_v1');
      localStorage.removeItem('football_radar_ai_timelines_v1');
    } catch {
      // ignore
    }
    this.setState({ hasError: false, message: '' });
    window.location.reload();
  };

  render() {
    if (this.state.hasError) {
      return (
        <div
          style={{
            minHeight: '100vh',
            background: '#06090D',
            color: '#F4F7FB',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            padding: 20,
            fontFamily: 'Plus Jakarta Sans, system-ui, sans-serif'
          }}
        >
          <div
            style={{
              maxWidth: 420,
              width: '100%',
              background: '#121B25',
              border: '1px solid #233242',
              borderRadius: 16,
              padding: 20,
              textAlign: 'center'
            }}
          >
            <div style={{ fontSize: 18, fontWeight: 700, marginBottom: 8 }}>
              FOOTBALL RADAR AI
            </div>
            <div style={{ fontSize: 13, color: '#94A3B8', marginBottom: 16 }}>
              Se produjo una interrupción temporal al procesar los datos del partido.
            </div>
            <div style={{ display: 'flex', gap: 10, justifyContent: 'center', flexWrap: 'wrap' }}>
              <button
                type="button"
                onClick={this.handleRecover}
                style={{
                  padding: '10px 16px',
                  borderRadius: 10,
                  border: 'none',
                  background: '#00FF87',
                  color: '#06090D',
                  fontWeight: 700,
                  cursor: 'pointer'
                }}
              >
                Reintentar
              </button>
              <button
                type="button"
                onClick={this.handleResetAndReload}
                style={{
                  padding: '10px 16px',
                  borderRadius: 10,
                  border: '1px solid #233242',
                  background: '#0B1117',
                  color: '#F4F7FB',
                  fontWeight: 600,
                  cursor: 'pointer'
                }}
              >
                Limpiar caché y recargar
              </button>
            </div>
          </div>
        </div>
      );
    }

    return this.props.children;
  }
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <AppErrorBoundary>
      <App />
    </AppErrorBoundary>
  </StrictMode>
);
