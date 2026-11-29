export const DOC_VIEWER_PANEL_KEY = "ispf.docViewer.panel.v1";
export const DOC_VIEWER_SLUG_KEY = "ispf.docViewer.slug.v1";
export const DOC_VIEWER_OPEN_EVENT = "ispf-doc-viewer-open";

export type DocViewerPanelState = "expanded" | "minimized" | "closed";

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

export function readDocViewerPanelState(): DocViewerPanelState {
  const raw = readRaw(DOC_VIEWER_PANEL_KEY);
  if (raw === "expanded" || raw === "minimized" || raw === "closed") {
    return raw;
  }
  return "closed";
}

export function writeDocViewerPanelState(state: DocViewerPanelState): void {
  writeRaw(DOC_VIEWER_PANEL_KEY, state);
}

export function readDocViewerSlug(): string | null {
  const raw = readRaw(DOC_VIEWER_SLUG_KEY);
  return raw && raw.trim() ? raw.trim() : null;
}

export function writeDocViewerSlug(slug: string | null): void {
  if (!slug) {
    try {
      window.localStorage.removeItem(DOC_VIEWER_SLUG_KEY);
    } catch {
      // ignore
    }
    return;
  }
  writeRaw(DOC_VIEWER_SLUG_KEY, slug);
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
