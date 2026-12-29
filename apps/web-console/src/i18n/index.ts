import i18n from "i18next";
import { initReactI18next } from "react-i18next";
import {
  detectInitialLocale,
  LOCALE_NAMESPACES,
  LOCALE_STORAGE_KEY,
  normalizeLocale,
  type AppLocale,
  type LocaleNamespace,
} from "./locales";

declare const __ISPF_LOCALES__: Record<AppLocale, string>;

const localeModules = import.meta.env.PROD ? {} : import.meta.glob<{ default: Record<string, string> }>(
  "../locales/*/*.json",
);

type LocaleLoader = () => Promise<{ default: Record<string, string> }>;

/** Pre-indexed by validated AppLocale — never invoke glob loaders via a user-built path key. */
const loadersByLocale: Record<AppLocale, Partial<Record<LocaleNamespace, LocaleLoader>>> = {
  en: {},
  ru: {},
  de: {},
  zh: {},
};

for (const [path, loader] of Object.entries(localeModules)) {
  const match = /^\.\.\/locales\/(en|ru|de|zh)\/([a-zA-Z0-9]+)\.json$/.exec(path);
  if (!match) {
    continue;
  }
  const locale = match[1] as AppLocale;
  const namespace = match[2] as LocaleNamespace;
  loadersByLocale[locale][namespace] = loader as LocaleLoader;
}

function loadersFor(locale: AppLocale): Partial<Record<LocaleNamespace, LocaleLoader>> {
  switch (locale) {
    case "ru":
      return loadersByLocale.ru;
    case "de":
      return loadersByLocale.de;
    case "zh":
      return loadersByLocale.zh;
    case "en":
    default:
      return loadersByLocale.en;
  }
}

const loadedLocales = new Set<AppLocale>();

async function fetchLocaleBundles(
  locale: AppLocale,
): Promise<Record<string, Record<string, string>>> {
  if (import.meta.env.PROD) {
    const response = await fetch(import.meta.env.BASE_URL + __ISPF_LOCALES__[locale]);
    if (!response.ok) throw new Error("Could not load language " + locale);
    return response.json();
  }
  const bundles: Record<string, Record<string, string>> = {};
  const loaders = loadersFor(locale);
  for (const namespace of LOCALE_NAMESPACES) {
    const loader = loaders[namespace];
    if (!loader) {
      continue;
    }
    const module = await loader();
    bundles[namespace] = module.default;
  }
  return bundles;
}

async function withDomainScada(
  _locale: AppLocale,
  bundles: Record<string, Record<string, string>>,
): Promise<Record<string, Record<string, string>>> {
  return bundles;
}

export async function loadLocale(locale: AppLocale): Promise<void> {
  if (loadedLocales.has(locale)) {
    return;
  }
  const bundles = await withDomainScada(locale, await fetchLocaleBundles(locale));
  for (const [namespace, strings] of Object.entries(bundles)) {
    i18n.addResourceBundle(locale, namespace, strings, true, true);
  }
  loadedLocales.add(locale);
}

export function persistLocale(locale: AppLocale): void {
  try {
    localStorage.setItem(LOCALE_STORAGE_KEY, locale);
  } catch {
    // ignore
  }
  document.documentElement.lang = locale;
  const url = new URL(window.location.href);
  url.searchParams.set("lang", locale);
  window.history.replaceState({}, "", url.toString());
}

async function initI18n(): Promise<void> {
  const initialLocale = detectInitialLocale();

  const resources: Record<string, Record<string, Record<string, string>>> = {};

  const load = async (locale: AppLocale) => withDomainScada(locale, await fetchLocaleBundles(locale));
  const [english, selected] = await Promise.all([
    load("en"),
    initialLocale === "en" ? null : load(initialLocale).catch((error: unknown) => {
      console.warn("Failed to load locale %s, falling back to en", initialLocale, error);
      return null;
    }),
  ]);
  resources.en = english;
  loadedLocales.add("en");

  const activeLocale = selected ? initialLocale : "en";
  if (selected) {
    resources[initialLocale] = selected;
    loadedLocales.add(initialLocale);
  }

  await i18n.use(initReactI18next).init({
    lng: activeLocale,
    fallbackLng: "en",
    defaultNS: "common",
    ns: [...LOCALE_NAMESPACES],
    resources,
    interpolation: { escapeValue: false },
    returnEmptyString: false,
  });

  if (typeof document !== "undefined") {
    document.documentElement.lang = i18n.language;
  }
  if (typeof window !== "undefined") {
    persistLocale(normalizeLocale(i18n.language) ?? "en");
    i18n.on("languageChanged", (lng) => {
      const locale = normalizeLocale(lng) ?? "en";
      persistLocale(locale);
    });
  }
}

export const i18nReady = initI18n();

export default i18n;
