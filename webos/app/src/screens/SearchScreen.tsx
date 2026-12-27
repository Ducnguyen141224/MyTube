import React, { useEffect, useRef, useState } from 'react';
import type { SearchFilters, SearchResponse, VideoItem } from '../types';
import { ChannelAvatar } from '../components/ChannelAvatar';
import { Focusable } from '../components/Focusable';
import { VirtualizedGrid, VirtualizedShelf } from '../components/VirtualizedShelf';
import { myTubeClient } from '../luna';
import { RequestGuard } from '../lib/requestGuard';
import { IconBackspace, IconLibrary, IconSearch } from '../lib/icons';
import { focusManager } from '../lib/spatialNav';
import { t } from '../i18n';

interface SearchScreenProps {
  onOpenWatch: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
  onOpenChannel: (id: string) => void;
  onOpenPlaylist: (id: string) => void;
}

const KEYS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789'.split('');
const SORTS = [
  ['relevance', 'Relevance'],
  ['date', 'Upload date'],
  ['views', 'View count'],
] as const;

function appendNewItems<T extends { id: string }>(current: T[], next: T[]): T[] {
  const seen = new Set(current.map((item) => item.id));
  return [...current, ...next.filter((item) => {
    if (seen.has(item.id)) return false;
    seen.add(item.id);
    return true;
  })];
}

export const SearchScreen: React.FC<SearchScreenProps> = ({
  onOpenWatch,
  onOpenChannel,
  onOpenPlaylist,
}) => {
  const [query, setQuery] = useState('');
  const [submitted, setSubmitted] = useState('');
  const [suggestions, setSuggestions] = useState<string[]>([]);
  const [results, setResults] = useState<SearchResponse | null>(null);
  const [pending, setPending] = useState<'search' | 'page' | null>(null);
  const [error, setError] = useState<'search' | 'page' | null>(null);
  const [filters, setFilters] = useState<SearchFilters>({
    sort: 'relevance',
    uploadDate: 'any',
    duration: 'any',
    type: 'all',
  });
  const [resultSet, setResultSet] = useState(0);
  const searchGuard = useRef(new RequestGuard());
  const inputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const guard = searchGuard.current;
    return () => guard.invalidate();
  }, []);

  useEffect(() => {
    if (focusManager.getActiveScope() === 'main' && !focusManager.getFocusedId()?.startsWith('rail:')) {
      focusManager.focus('kb:A', { scroll: false });
    }
  }, []);

  useEffect(() => {
    const term = query.trim();
    if (term.length < 2 || term === submitted) return;
    let active = true;
    const timer = window.setTimeout(() => {
      myTubeClient.suggestions(term)
        .then((list) => {
          if (active) setSuggestions([...new Set(list)].slice(0, 5));
        })
        .catch(() => {});
    }, 280);
    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [query, submitted]);

  const editQuery = (value: string) => {
    setQuery(value);
    setSuggestions([]);
    if (value.trim() === submitted) return;
    searchGuard.current.invalidate();
    setSubmitted('');
    setResults(null);
    setPending(null);
    setError(null);
  };

  const runSearch = async (text: string, appliedFilters = filters, continuation?: string) => {
    const term = text.trim();
    if (!term) return;
    if (!continuation && pending === 'search' && term === submitted && appliedFilters === filters) return;
    const phase = continuation ? 'page' : 'search';
    const request = searchGuard.current.next();
    setPending(phase);
    setError(null);
    if (!continuation) {
      setSubmitted(term);
      setResults(null);
      setSuggestions([]);
      setResultSet((current) => current + 1);
    }
    try {
      const page = await myTubeClient.search(term, appliedFilters, continuation);
      if (!searchGuard.current.isLatest(request)) return;
      setResults((previous) => ({
        items: appendNewItems(continuation && previous ? previous.items : [], page.items),
        channels: appendNewItems(continuation && previous ? previous.channels : [], page.channels),
        playlists: appendNewItems(continuation && previous ? previous.playlists : [], page.playlists),
        continuation: page.continuation === continuation ? undefined : page.continuation,
      }));
    } catch {
      if (searchGuard.current.isLatest(request)) setError(phase);
    } finally {
      if (searchGuard.current.isLatest(request)) setPending(null);
    }
  };

  const hasResults = results && (results.items.length || results.channels.length || results.playlists.length);
  const videos = results?.items.filter((video) => !video.isShort) ?? [];
  const shorts = results?.items.filter((video) => video.isShort) ?? [];

  const submitInput = () => {
    if (!query.trim()) return;
    inputRef.current?.blur();
    focusManager.focus('kb:submit');
    void runSearch(query);
  };

  return (
    <div className="search-view">
      <div className="stage-header">
        <h1 className="stage-title">{t('Search')}</h1>
      </div>

      <div className="search-layout">
        <div className="search-console">
          <form onSubmit={(event) => {
            event.preventDefault();
            submitInput();
          }}>
            <div className="search-input-box">
              <IconSearch size={22} />
              <input
                ref={inputRef}
                type="search"
                value={query}
                onChange={(event) => editQuery(event.target.value)}
                onKeyDown={(event) => {
                  if (event.key !== 'Enter' || event.nativeEvent.isComposing || event.keyCode === 229) return;
                  event.preventDefault();
                  event.stopPropagation();
                  if (!event.repeat) submitInput();
                }}
                placeholder={t('Search YouTube…')}
                aria-label={t('Search YouTube…')}
              />
            </div>
          </form>

          <div className="tv-keyboard">
            {KEYS.map((key) => (
              <Focusable
                key={key}
                focusId={`kb:${key}`}
                className="kb-key"
                onClick={() => editQuery(query + key.toLowerCase())}
              >
                {key}
              </Focusable>
            ))}
            <Focusable focusId="kb:space" className="kb-key is-wide" onClick={() => editQuery(query + ' ')}>
              {t('Space')}
            </Focusable>
            <Focusable
              focusId="kb:back"
              className="kb-key is-wide"
              aria-label={t('Backspace')}
              onClick={() => editQuery(Array.from(query).slice(0, -1).join(''))}
            >
              <IconBackspace size={20} />
            </Focusable>
            <Focusable focusId="kb:clear" className="kb-key is-wide" onClick={() => editQuery('')}>
              {t('Clear')}
            </Focusable>
          </div>

          <Focusable
            focusId="kb:submit"
            className="pill-btn search-submit"
            disabled={!query.trim()}
            onClick={() => void runSearch(query)}
          >
            <IconSearch size={20} /> {t('Search')}
          </Focusable>

          {suggestions.length > 0 && (
            <div className="search-suggestions">
              <h2>{t('Suggestions')}</h2>
              {suggestions.map((suggestion, index) => (
                <Focusable
                  key={suggestion}
                  focusId={`search:sug:${index}`}
                  className="suggestion-pill"
                  onClick={() => {
                    editQuery(suggestion);
                    focusManager.focus('kb:submit');
                    void runSearch(suggestion);
                  }}
                >
                  {suggestion}
                </Focusable>
              ))}
            </div>
          )}
        </div>

        <div className="search-results" aria-busy={pending !== null}>
          {submitted && (
            <div className="search-results-header">
              <h2 title={submitted}>{submitted}</h2>
              <div className="search-sort" aria-label={t('Filters')}>
                {SORTS.map(([sort, label]) => (
                  <Focusable
                    key={sort}
                    focusId={`search:sort:${sort}`}
                    className={`tv-chip ${filters.sort === sort ? 'is-active' : ''}`}
                    aria-pressed={filters.sort === sort}
                    onClick={() => {
                      if (sort === filters.sort) return;
                      const next = { ...filters, sort };
                      setFilters(next);
                      void runSearch(submitted, next);
                    }}
                  >
                    {t(label)}
                  </Focusable>
                ))}
              </div>
            </div>
          )}

          {!submitted ? (
            <div className="search-message"><IconSearch size={40} />{t('Type to search videos, channels, or playlists')}</div>
          ) : pending === 'search' ? (
            <div className="search-message" role="status">{t('Loading…')}</div>
          ) : error === 'search' ? (
            <div className="search-message" role="status">
              {t('Failed to load search results')}
              <Focusable focusId="search:retry" className="pill-btn" onClick={() => {
                focusManager.focus('kb:submit');
                void runSearch(submitted);
              }}>
                {t('Try again')}
              </Focusable>
            </div>
          ) : results && (
            <>
              {!hasResults && <div className="search-message" role="status">{t('No results found')}</div>}
              {videos.length > 0 && (
                <VirtualizedGrid key={resultSet} prefix="search" items={videos} onOpen={onOpenWatch} />
              )}
              {shorts.length > 0 && (
                <VirtualizedShelf key={`shorts:${resultSet}`} id="search-shorts" title="Shorts"
                  variant="short" items={shorts} onOpen={onOpenWatch} />
              )}
              {results.channels.length > 0 && (
                <section className="search-group">
                  <h2>{t('Channels')}</h2>
                  <div className="search-entities">
                    {results.channels.map((channel) => (
                      <Focusable
                        key={channel.id}
                        focusId={`search:channel:${channel.id}`}
                        className="search-entity"
                        onClick={() => onOpenChannel(channel.id)}
                      >
                        <ChannelAvatar src={channel.avatar} name={channel.name} id={channel.id} size={46} />
                        <span><strong>{channel.name}</strong><small>{channel.subscriberText || channel.handle}</small></span>
                      </Focusable>
                    ))}
                  </div>
                </section>
              )}
              {results.playlists.length > 0 && (
                <section className="search-group">
                  <h2>{t('Playlists')}</h2>
                  <div className="search-entities">
                    {results.playlists.map((playlist) => (
                      <Focusable
                        key={playlist.id}
                        focusId={`search:playlist:${playlist.id}`}
                        className="search-entity"
                        onClick={() => onOpenPlaylist(playlist.id)}
                      >
                        {playlist.thumbnail ? <img src={playlist.thumbnail} alt="" loading="lazy" /> : <IconLibrary size={26} />}
                        <span><strong>{playlist.title}</strong><small>{playlist.author}</small></span>
                      </Focusable>
                    ))}
                  </div>
                </section>
              )}
              {results.continuation && (
                <Focusable
                  focusId="search:more"
                  className="pill-btn search-more"
                  aria-disabled={pending === 'page'}
                  onClick={() => {
                    if (pending !== 'page') void runSearch(submitted, filters, results.continuation);
                  }}
                >
                  {t(pending === 'page' ? 'Loading…' : error === 'page' ? 'Try again' : 'Load more')}
                </Focusable>
              )}
            </>
          )}
        </div>
      </div>
    </div>
  );
};
