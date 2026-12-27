import React from 'react';
import { t } from '../i18n';

interface ErrorBoundaryState {
  hasError: boolean;
  message: string;
}

export class ErrorBoundary extends React.Component<
  { children: React.ReactNode },
  ErrorBoundaryState
> {
  state: ErrorBoundaryState = { hasError: false, message: '' };

  static getDerivedStateFromError(error: unknown): ErrorBoundaryState {
    return {
      hasError: true,
      message: error instanceof Error ? error.message : String(error),
    };
  }

  componentDidCatch(error: unknown): void {
    if (typeof console !== 'undefined' && console.error) {
      console.error('[MyTube ErrorBoundary]', error);
    }
  }

  render(): React.ReactNode {
    if (this.state.hasError) {
      return (
        <div
          style={{
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            justifyContent: 'center',
            height: '100vh',
            padding: 48,
            background: 'var(--bg, #0f0f0f)',
            color: 'var(--text-1, #f1f1f1)',
            textAlign: 'center',
            gap: 16,
          }}
        >
          <h1 className="stage-title">{t('Something went wrong')}</h1>
          <div className="stage-subtitle" style={{ maxWidth: 720, wordBreak: 'break-word' }}>
            {this.state.message}
          </div>
          <button
            type="button"
            className="pill-btn is-primary"
            onClick={() => {
              this.setState({ hasError: false, message: '' });
            }}
          >
            {t('Try again')}
          </button>
        </div>
      );
    }
    return this.props.children;
  }
}
