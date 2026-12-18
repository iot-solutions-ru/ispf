import {
  useCallback,
  useLayoutEffect,
  useRef,
  useState,
  type CSSProperties,
  type MouseEvent as ReactMouseEvent,
  type PointerEvent as ReactPointerEvent,
  type RefObject,
} from "react";

/** Shared with the hosted ui-pack script so one drag is remembered everywhere. */
export const FAB_POS_KEY = "ispf-operator-agent-pos";

/** Separate from the AI FAB so the first-run tutor can live on the other corner. */
export const FIRST_RUN_TUTOR_POS_KEY = "ispf.firstRun.pos.v1";

/** Floating platform docs reader — above the tutor chip by default. */
export const DOC_VIEWER_POS_KEY = "ispf.docViewer.pos.v1";

const SIZE = 52;
const MARGIN = 8;
const DEFAULT_MAX_DRAWER_WIDTH = 440;

export type UseDraggableFabOptions = {
  storageKey?: string;
  /** Default when nothing is stored (viewport → point). */
  defaultPos?: (viewport: Viewport) => FabPoint;
  /** Anchor box used for clamping and drawer placement; default 52. */
  size?: number;
  /** Cap for drawer placement math; CSS may still set width. Default 440. */
  maxDrawerWidth?: number;
};

export interface FabPoint {
  x: number;
  y: number;
}

export interface Viewport {
  width: number;
  height: number;
}

export function currentViewport(): Viewport {
  if (typeof window === "undefined") {
    return { width: 1280, height: 800 };
  }
  return { width: window.innerWidth, height: window.innerHeight };
}

export function clampFabPos(
  pos: FabPoint,
  viewport: Viewport = currentViewport(),
  size: number = SIZE,
): FabPoint {
  return {
    x: Math.min(Math.max(MARGIN, pos.x), Math.max(MARGIN, viewport.width - size - MARGIN)),
    y: Math.min(Math.max(MARGIN, pos.y), Math.max(MARGIN, viewport.height - size - MARGIN)),
  };
}

export function defaultFabPos(viewport: Viewport = currentViewport()): FabPoint {
  return clampFabPos({ x: viewport.width - 72, y: viewport.height - 72 }, viewport);
}

/** Bottom-left default — keeps the tutor away from the AI FAB. */
export function defaultFirstRunTutorPos(viewport: Viewport = currentViewport()): FabPoint {
  return clampFabPos({ x: 16, y: viewport.height - 72 }, viewport);
}

/** Above the tutor chip — docs and course can both stay open. */
export function defaultDocViewerPos(viewport: Viewport = currentViewport()): FabPoint {
  return clampFabPos({ x: 16, y: Math.max(MARGIN, viewport.height - 148) }, viewport);
}

export function readFabPos(
  viewport: Viewport = currentViewport(),
  storageKey: string = FAB_POS_KEY,
  fallback: (viewport: Viewport) => FabPoint = defaultFabPos,
  size: number = SIZE,
): FabPoint {
  try {
    const raw = localStorage.getItem(storageKey);
    if (raw) {
      const parsed = JSON.parse(raw) as Partial<FabPoint>;
      if (typeof parsed.x === "number" && typeof parsed.y === "number") {
        return clampFabPos({ x: parsed.x, y: parsed.y }, viewport, size);
      }
    }
  } catch {
    /* private mode or a blocked storage */
  }
  return fallback(viewport);
}

export function persistFabPos(
  pos: FabPoint,
  storageKey: string = FAB_POS_KEY,
  size: number = SIZE,
): void {
  try {
    localStorage.setItem(storageKey, JSON.stringify(clampFabPos(pos, currentViewport(), size)));
  } catch {
    /* ignore */
  }
}

export function drawerStyleFor(
  pos: FabPoint,
  drawerHeight: number,
  drawerWidth: number,
  viewport: Viewport = currentViewport(),
  size: number = SIZE,
  maxDrawerWidth: number = DEFAULT_MAX_DRAWER_WIDTH,
): CSSProperties {
  const preferred = drawerWidth > 0 ? drawerWidth : maxDrawerWidth;
  const panelWidth = Math.min(maxDrawerWidth, viewport.width - 16, preferred);
  let left = pos.x + size - panelWidth;
  if (left < 8) {
    left = 8;
  }
  if (left + panelWidth > viewport.width - 8) {
    left = Math.max(8, viewport.width - panelWidth - 8);
  }
  const height = drawerHeight > 0 ? drawerHeight : 360;
  let top = pos.y - height - 12;
  if (top < 8) {
    top = pos.y + size + 12;
  }
  if (top + height > viewport.height - 8) {
    top = Math.max(8, viewport.height - height - 8);
  }
  return {
    left,
    top,
    right: "auto",
    bottom: "auto",
    width: panelWidth,
  };
}

interface DragState {
  id: number;
  sx: number;
  sy: number;
  ox: number;
  oy: number;
  moved: boolean;
}

export function useDraggableFab(
  open: boolean,
  options: UseDraggableFabOptions = {},
): {
  buttonStyle: CSSProperties;
  drawerStyle: CSSProperties | undefined;
  drawerRef: RefObject<HTMLDivElement | null>;
  dragging: boolean;
  onPointerDown: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  onPointerMove: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  onPointerUp: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  onPointerCancel: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  consumeClick: (event: ReactMouseEvent) => boolean;
} {
  const storageKey = options.storageKey ?? FAB_POS_KEY;
  const size = options.size ?? SIZE;
  const maxDrawerWidth = options.maxDrawerWidth ?? DEFAULT_MAX_DRAWER_WIDTH;
  const fallback = options.defaultPos ?? defaultFabPos;

  const [pos, setPos] = useState<FabPoint>(() => readFabPos(currentViewport(), storageKey, fallback, size));
  const [dragging, setDragging] = useState(false);
  const [drawerStyle, setDrawerStyle] = useState<CSSProperties | undefined>();
  const drawerRef = useRef<HTMLDivElement>(null);
  const dragRef = useRef<DragState | null>(null);
  const skipClick = useRef(false);
  const posRef = useRef(pos);
  posRef.current = pos;

  const placeDrawer = useCallback((next: FabPoint) => {
    const el = drawerRef.current;
    if (!el) {
      return;
    }
    setDrawerStyle(
      drawerStyleFor(next, el.offsetHeight, el.offsetWidth, currentViewport(), size, maxDrawerWidth),
    );
  }, [size, maxDrawerWidth]);

  useLayoutEffect(() => {
    if (!open) {
      return;
    }
    placeDrawer(pos);
    const el = drawerRef.current;
    if (!el || typeof ResizeObserver === "undefined") {
      return;
    }
    const observer = new ResizeObserver(() => placeDrawer(posRef.current));
    observer.observe(el);
    return () => observer.disconnect();
  }, [open, pos, placeDrawer]);

  useLayoutEffect(() => {
    // Keep an untouched launcher anchored to its default corner when the viewport grows.
    // User-positioned buttons still use their stored coordinates.
    const onResize = () => {
      if (!dragRef.current) setPos(readFabPos(currentViewport(), storageKey, fallback, size));
    };
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, [size, storageKey, fallback]);

  const endDrag = (event: ReactPointerEvent<HTMLButtonElement>) => {
    const drag = dragRef.current;
    if (!drag || drag.id !== event.pointerId) {
      return;
    }
    const moved = drag.moved;
    dragRef.current = null;
    setDragging(false);
    if (!moved) {
      return;
    }
    skipClick.current = true;
    const next = clampFabPos(
      {
        x: drag.ox + (event.clientX - drag.sx),
        y: drag.oy + (event.clientY - drag.sy),
      },
      currentViewport(),
      size,
    );
    setPos(next);
    persistFabPos(next, storageKey, size);
  };

  return {
    buttonStyle: {
      left: pos.x,
      top: pos.y,
      right: "auto",
      bottom: "auto",
    },
    drawerStyle,
    drawerRef,
    dragging,
    onPointerDown: (event) => {
      if (event.button != null && event.button !== 0) {
        return;
      }
      const origin = posRef.current;
      dragRef.current = {
        id: event.pointerId,
        sx: event.clientX,
        sy: event.clientY,
        ox: origin.x,
        oy: origin.y,
        moved: false,
      };
      try {
        event.currentTarget.setPointerCapture(event.pointerId);
      } catch {
        /* jsdom has no pointer capture */
      }
    },
    onPointerMove: (event) => {
      const drag = dragRef.current;
      if (!drag || drag.id !== event.pointerId) {
        return;
      }
      const dx = event.clientX - drag.sx;
      const dy = event.clientY - drag.sy;
      if (!drag.moved && Math.abs(dx) + Math.abs(dy) < 6) {
        return;
      }
      drag.moved = true;
      setDragging(true);
      setPos(clampFabPos({ x: drag.ox + dx, y: drag.oy + dy }, currentViewport(), size));
    },
    onPointerUp: endDrag,
    onPointerCancel: endDrag,
    consumeClick: (event) => {
      if (!skipClick.current) {
        return false;
      }
      skipClick.current = false;
      event.preventDefault();
      event.stopPropagation();
      return true;
    },
  };
}
