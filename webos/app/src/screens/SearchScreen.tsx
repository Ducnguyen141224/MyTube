import React, { useEffect, useRef, useState } from 'react';
import type { SearchFilters, SearchResponse, VideoItem } from '../types';
import { Focusable } from '../components/Focusable';
import { VirtualizedGrid } from '../components/VirtualizedShelf';
import { myTubeClient } from '../luna';
import { RequestGuard } from '../lib/requestGuard';
import { IconBackspace, IconSearch } from '../lib/icons';
import { t } from '../i18n';

interface SearchScreenProps {
  onOpenWatch: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
}

const KEYS = [
  'A', 'B', 'C', 'D', 'E', 'F',
  'G', 'H', 'I', 'J', 'K', 'L',
  'M', 'N', 'O', 'P', 'Q', 'R',
  'S', 'T', 'U', 'V', 'W', 'X',
  'Y', 'Z', '0', '1', '2', '3',
  '4', '5', '6', '7', '8', '9',
];

const DEBOUNCE_MS = 280;

export const SearchScreen: React.FC<SearchScreenProps> = ({ onOpenWatch }) => {
  const [query, setQuery] = useState('');
  const [suggestions, setSuggestions] = useState<string[]>([]);
  const [results, setResults] = useState<SearchResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [filters, setFilters] = useState<SearchFilters>({
    sort: 'relevance',
    uploadDate: 'any',
    duration: 'any',
    type: 'all',
  });
  const searchGuardRef = useRef(new RequestGuard());
  const suggestGuardRef = useRef(new RequestGuard());

  // Debounced suggestions w/ stale cancellation (W17)
  useEffect(() => {
    const reqId = suggestGuardRef.current.next();
    const timer = window.setTimeout(() => {
      myTubeClient
        .suggestions(query)
        .then((list) => {
          if (suggestGuardRef.current.isLatest(reqId)) {
            setSuggestions(list.slice(0, 5));
          }
        })
        .catch(() => {});
    }, DEBOUNCE_MS);
    return () => {
      window.clearTimeout(timer);
    };
  }, [query]);

  // Debounced search w/ stale cancellation & loading state (W17)
  useEffect(() => {
    const reqId = searchGuardRef.current.next();
    setLoading(true);
    setError('');
    const timer = window.setTimeout(() => {
      myTubeClient
        .search(query, filters)
        .then((res) => {
          if (!searchGuardRef.current.isLatest(reqId)) return;
          setResults(res);
          setLoading(false);
        })
        .catch((err) => {
          if (!searchGuardRef.current.isLatest(reqId)) return;
          setLoading(false);
          setError(err instanceof Error ? err.message : t('Failed to load search results'));
        });
    }, DEBOUNCE_MS);
    return () => {
      window.clearTimeout(timer);
    };
  }, [query, filters]);

  const append = (ch: string) => setQuery((q) => q + ch.toLowerCase());

  return (
    <div>
      <div className="stage-header">
        <h1 className="stage-title">{t('Search')}</h1>
        <div style={{ display: 'flex', gap: 10 }}>
          {(['relevance', 'date', 'views'] as const).map((sort) => (
            <Focusable
              key={sort}
              focusId={`search:sort:${sort}`}
              className={`tv-chip ${filters.sort === sort ? 'is-active' : ''}`}
              onClick={() => setFilters((f) => ({ ...f, sort }))}
            >
              {sort === 'relevance'
                ? t('Relevance')
                : sort === 'date'
                  ? t('Upload date')
                  : t('View count')}
            </Focusable>
          ))}
        </div>
      </div>

      <div className="search-layout">
        <div>
          {/* Native input for hardware keyboard / TV IME + Vietnamese diacritics (W17) */}
          <div className="search-input-box">
            <IconSearch size={22} />
            <input
              type="text"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={t('Search YouTube…')}
              aria-label={t('Search YouTube…')}
              style={{
                flex: 1,
                background: 'transparent',
                border: 'none',
                outline: 'none',
                color: 'var(--text-1)',
                fontSize: 20,
              }}
            />
          </div>

          <div className="tv-keyboard">
            {KEYS.map((k) => (
              <Focusable
                key={k}
                focusId={`kb:${k}`}
                className="kb-key"
                aria-label={k}
                onClick={() => append(k)}
              >
                {k}
              </Focusable>
            ))}
            <Focusable
              focusId="kb:space"
              className="kb-key is-wide"
              aria-label={t('Space')}
              onClick={() => setQuery((q) => `${q} `)}
            >
              {t('Space')}
            </Focusable>
            <Focusable
              focusId="kb:back"
              className="kb-key is-wide"
              aria-label={t('Backspace')}
              onClick={() => setQuery((q) => q.slice(0, -1))}
            >
              <IconBackspace size={20} />
            </Focusable>
            <Focusable
              focusId="kb:clear"
              className="kb-key is-wide"
              aria-label={t('Clear search')}
              onClick={() => {
                searchGuardRef.current.invalidate();
                setQuery('');
              }}
            >
              {t('Clear')}
            </Focusable>
          </div>

          <div style={{ marginTop: 18 }}>
            <div className="stage-subtitle" style={{ marginBottom: 8 }}>
              {t('Suggestions')}
            </div>
            {suggestions.map((s, idx) => (
              <Focusable
                key={`${s}-${idx}`}
                focusId={`search:sug:${idx}`}
                className="suggestion-pill"
                onClick={() => setQuery(s)}
              >
                {s}
              </Focusable>
            ))}
          </div>
        </div>

        <div>
          {loading ? (
            <div className="stage-subtitle">{t('Loading…')}</div>
          ) : error ? (
            <div className="stage-subtitle">{error}</div>
          ) : results && results.items.length > 0 ? (
            <VirtualizedGrid
              prefix="search"
              items={results.items}
              onOpen={(v, q, i) => onOpenWatch(v, q, i)}
            />
          ) : (
            <div className="stage-subtitle">{t('No results found')}</div>
          )}
        </div>
      </div>
    </div>
  );
};
