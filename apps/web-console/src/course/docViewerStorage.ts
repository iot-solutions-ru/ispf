import { getStoredSession } from "../auth/session";

export const DOC_VIEWER_PANEL_KEY = "ispf.docViewer.panel.v1";
export const DOC_VIEWER_SLUG_KEY = "ispf.docViewer.slug.v1";
export const DOC_VIEWER_OPEN_EVENT = "ispf-doc-viewer-open";

export type DocViewerPanelState = "expanded" | "minimized" | "closed";

function scopeSuffix(): string {
  const username = getStoredSession()?.username?.trim();
  return username && username.length > 0 ? username : "anon";
}

function scopedKey(base: string): string {
  return `${base}.${scopeSuffix()}`;
}

function readRaw(key: string): string | null {
  if (typeof window === "undefined") {
    return null;
  }
  try {
    return window.localStorage.getItem(key);
  } catch {
    return null;
  }
}

function writeRaw(key: string, value: string): void {
  if (typeof window === "undefined") {
    return;
  }
  try {
    window.localStorage.setItem(key, value);
  } catch {
    // ignore
  }
}

function removeRaw(key: string): void {
  if (typeof window === "undefined") {
    return;
  }
  try {
    window.localStorage.removeItem(key);
  } catch {
    // ignore
  }
}

export function readDocViewerPanelState(): DocViewerPanelState {
  const raw = readRaw(scopedKey(DOC_VIEWER_PANEL_KEY)) ?? readRaw(DOC_VIEWER_PANEL_KEY);
  if (raw === "expanded" || raw === "minimized" || raw === "closed") {
    return raw;
  }
  return "closed";
}

export function writeDocViewerPanelState(state: DocViewerPanelState): void {
  writeRaw(scopedKey(DOC_VIEWER_PANEL_KEY), state);
}

export function readDocViewerSlug(): string | null {
  const raw = readRaw(scopedKey(DOC_VIEWER_SLUG_KEY)) ?? readRaw(DOC_VIEWER_SLUG_KEY);
  return raw && raw.trim() ? raw.trim() : null;
}

export function writeDocViewerSlug(slug: string | null): void {
  const key = scopedKey(DOC_VIEWER_SLUG_KEY);
  if (!slug) {
    removeRaw(key);
    removeRaw(DOC_VIEWER_SLUG_KEY);
    return;
  }
  writeRaw(key, slug);
}

export function clearDocViewerLocalState(): void {
  removeRaw(scopedKey(DOC_VIEWER_PANEL_KEY));
  removeRaw(scopedKey(DOC_VIEWER_SLUG_KEY));
  removeRaw(DOC_VIEWER_PANEL_KEY);
  removeRaw(DOC_VIEWER_SLUG_KEY);
}

export type DocViewerOpenDetail = {
  slug: string;
  /** When true, focus the curated library index in the reader. */
  library?: boolean;
  /** Optional library section to expand (overview, model, …). */
  sectionId?: string;
};

/** Open (or switch) an allowlisted doc in the floating reader. */
export function requestDocOpen(slug: string, options?: { library?: boolean; sectionId?: string }): void {
  const clean = slug.trim();
  if (!clean) {
    return;
  }
  writeDocViewerSlug(clean);
  writeDocViewerPanelState("expanded");
  if (typeof window !== "undefined") {
    const detail: DocViewerOpenDetail = {
      slug: clean,
      library: options?.library,
      sectionId: options?.sectionId,
    };
    window.dispatchEvent(new CustomEvent(DOC_VIEWER_OPEN_EVENT, { detail }));
  }
}

/** Open the curated platform docs index (sections for the whole product). */
export function requestDocLibrary(sectionId?: string): void {
  requestDocOpen("learn", { library: true, sectionId });
}
