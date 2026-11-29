import { useCallback, useEffect, useState } from "react";
import {
  DOC_VIEWER_OPEN_EVENT,
  readDocViewerPanelState,
  readDocViewerSlug,
  requestDocOpen,
  writeDocViewerPanelState,
  writeDocViewerSlug,
  type DocViewerPanelState,
} from "./docViewerStorage";

export function usePlatformDocViewer(enabled: boolean, storageUser?: string | null) {
  const [panel, setPanel] = useState<DocViewerPanelState>(() => readDocViewerPanelState());
  const [slug, setSlug] = useState<string | null>(() => readDocViewerSlug());

  useEffect(() => {
    setPanel(readDocViewerPanelState());
    setSlug(readDocViewerSlug());
  }, [storageUser]);

  useEffect(() => {
    const onOpen = (event: Event) => {
      const detail = (event as CustomEvent<{ slug?: string }>).detail;
      const nextSlug = detail?.slug?.trim() || readDocViewerSlug();
      if (nextSlug) {
        setSlug(nextSlug);
      }
      setPanel("expanded");
    };
    window.addEventListener(DOC_VIEWER_OPEN_EVENT, onOpen);
    return () => window.removeEventListener(DOC_VIEWER_OPEN_EVENT, onOpen);
  }, []);

  const setPanelState = useCallback((next: DocViewerPanelState) => {
    writeDocViewerPanelState(next);
    setPanel(next);
  }, []);

  const open = useCallback((nextSlug: string) => {
    requestDocOpen(nextSlug);
    setSlug(nextSlug.trim());
    setPanel("expanded");
  }, []);

  const expand = useCallback(() => {
    if (slug) {
      setPanelState("expanded");
    }
  }, [slug, setPanelState]);

  const minimize = useCallback(() => setPanelState("minimized"), [setPanelState]);

  const close = useCallback(() => {
    writeDocViewerSlug(null);
    setSlug(null);
    setPanelState("closed");
  }, [setPanelState]);

  return {
    active: enabled && Boolean(slug) && panel !== "closed",
    expanded: enabled && Boolean(slug) && panel === "expanded",
    slug,
    open,
    expand,
    minimize,
    close,
  };
}
