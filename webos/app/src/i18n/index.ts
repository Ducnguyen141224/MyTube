import enDict from './generated/en.json';
import viDict from './generated/vi.json';

export type Locale = 'vi' | 'en';

export type TranslationMap = Record<string, string>;

const dictionaries: Record<Locale, TranslationMap> = {
  en: enDict as TranslationMap,
  vi: viDict as TranslationMap,
};

let currentLocale: Locale = 'vi';

export function setLocale(locale: Locale): void {
  currentLocale = locale === 'en' ? 'en' : 'vi';
  if (typeof document !== 'undefined') {
    document.documentElement.lang = currentLocale;
  }
}

export function getLocale(): Locale {
  return currentLocale;
}

export function hasKey(key: string, locale: Locale = currentLocale): boolean {
  const val = dictionaries[locale][key];
  return typeof val === 'string' && val.length > 0;
}

export function getAllKeys(locale: Locale): string[] {
  return Object.keys(dictionaries[locale]);
}

export function translate(
  key: string,
  locale: Locale,
  params?: readonly (string | number)[]
): string {
  const primary = dictionaries[locale]?.[key];
  const fallback = dictionaries.en?.[key];
  let template =
    typeof primary === 'string' && primary.length > 0
      ? primary
      : typeof fallback === 'string' && fallback.length > 0
        ? fallback
        : key;

  if (params && params.length > 0) {
    template = template.replace(/\{(\d+)\}/g, (_m, idxStr: string) => {
      const idx = Number(idxStr);
      return idx < params.length ? String(params[idx]) : `{${idxStr}}`;
    });
  }
  return template;
}

export function t(key: string, ...params: (string | number)[]): string {
  return translate(key, currentLocale, params);
}

export function lookupRaw(key: string, locale: Locale = currentLocale): string | undefined {
  return dictionaries[locale]?.[key];
}
