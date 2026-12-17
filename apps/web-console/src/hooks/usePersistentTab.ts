import { useCallback, useEffect, useState } from "react";

const STORAGE_PREFIX = "ispf:ui:active-tab:";

/** Fired when another surface wants a mounted tab host to switch (e.g. course → Solutions). */
export const PERSISTENT_TAB_EVENT = "ispf-persistent-tab";

function readTab<T extends string>(
  storageKey: string,
  fallback: T,
  allowedValues: readonly T[],
  queryParameter?: string
): T {
  if (typeof window === "undefined") return fallback;
  try {
    if (queryParameter) {
      const section = new URLSearchParams(window.location.search).get(queryParameter);
      if (section && allowedValues.includes(section as T)) return section as T;
    }
    const stored = window.sessionStorage.getItem(`${STORAGE_PREFIX}${storageKey}`);
    return stored && allowedValues.includes(stored as T) ? (stored as T) : fallback;
  } catch {
    return fallback;
  }
}

/** Persist and notify a live tab host (SystemView, etc.). */
export function requestPersistentTab(storageKey: string, tab: string): void {
  try {
    window.sessionStorage.setItem(`${STORAGE_PREFIX}${storageKey}`, tab);
  } catch {
    // ignore
  }
  if (typeof window !== "undefined") {
    window.dispatchEvent(
      new CustomEvent(PERSISTENT_TAB_EVENT, { detail: { key: storageKey, tab } }),
    );
  }
}

export function usePersistentTab<T extends string>(
  storageKey: string,
  fallback: T,
  allowedValues: readonly T[],
  queryParameter?: string
): [T, (next: T) => void] {
  const allowedSignature = allowedValues.join("\u0000");
  const [tab, setTabState] = useState<T>(() => readTab(storageKey, fallback, allowedValues, queryParameter));

  useEffect(() => {
    setTabState(readTab(storageKey, fallback, allowedValues, queryParameter));
    // The signature tracks value changes without requiring callers to memoize the array.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [storageKey, fallback, allowedSignature, queryParameter]);

  useEffect(() => {
    const onExternal = (event: Event) => {
      const detail = (event as CustomEvent<{ key?: string; tab?: string }>).detail;
      if (detail?.key !== storageKey || !detail.tab) {
        return;
      }
      if (!allowedValues.includes(detail.tab as T)) {
        return;
      }
      setTabState(detail.tab as T);
    };
    window.addEventListener(PERSISTENT_TAB_EVENT, onExternal);
    return () => window.removeEventListener(PERSISTENT_TAB_EVENT, onExternal);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [storageKey, allowedSignature]);

  const setTab = useCallback(
    (next: T) => {
      if (!allowedValues.includes(next)) return;
      setTabState(next);
      try {
        window.sessionStorage.setItem(`${STORAGE_PREFIX}${storageKey}`, next);
      } catch {
        // Storage can be unavailable in private or embedded contexts; local state still works.
      }
    },
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [storageKey, allowedSignature]
  );

  return [tab, setTab];
}
