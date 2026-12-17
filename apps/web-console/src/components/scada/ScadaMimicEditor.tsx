import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Alert, Button, ConfigProvider, Input, Segmented, Select, Space, Tooltip } from "antd";
import { useTranslation } from "react-i18next";
import type { MimicConnection, MimicCustomSymbol, MimicElement, MimicLayer, ScadaMimicDocument } from "../../types/scadaMimic";
import { useMimicHistory } from "../../hooks/useMimicHistory";
import { DEFAULT_CUSTOM_SVG_INNER, isSvgUploadTooComplexError, parseSvgUpload, SVG_UPLOAD_MAX_CHARS, SVG_UPLOAD_MAX_ELEMENTS } from "../../scada/customSvg";
import {
  convertDocumentToLibrarySymbols,
  documentHasBuiltinSymbols,
} from "../../scada/convertBuiltinToLibrary";
import {
  createMimicId,
  DEFAULT_LAYER_ID,
  mimicDocumentToJson,
  parseMimicDocument,
  snapCanvasCoordinate,
} from "../../scada/document";
import { findNearestPort, findPortOnElement, getElementPortPosition, rerouteConnectionsForElement, routeOrthogonal } from "../../scada/connectionRouting";
import { snapElementPosition } from "../../scada/elementSnap";
import type { SnapGuide } from "../../scada/elementSnap";
import {
  alignElements,
  applyElementResize,
  boundsIntersect,
  distributeElements,
  flipElement,
  getElementBounds,
  getElementSize,
  rotateElement,
  setElementSize,
} from "../../scada/layoutOps";
import type { AlignMode, DistributeAxis, ResizeHandle } from "../../scada/layoutOps";
import { directionFromArrowKey, findElementInDirection } from "../../scada/mimicKeyboardNav";
import { collectBindingInterests, collectBindingPaths, groupBindingVariablesByPath, resolveDocumentBindings } from "../../scada/bindingResolver";
import { ensurePackLoaded, resolvePlacementSymbol } from "../../scada/symbols/registry";
import { useVariablesBatchQuery } from "../../hooks/useVariablesQuery";
import { useMimicHostSession } from "./useMimicHostSession";
import ScadaMimicCanvas from "./ScadaMimicCanvas";
import SymbolPalette from "./SymbolPalette";
import MimicPropertiesPanel from "./MimicPropertiesPanel";
import MimicLayerPanel from "./MimicLayerPanel";
import MimicElementsListPanel from "./MimicElementsListPanel";
import {
  IconAlignBottom,
  IconAlignCenterH,
  IconAlignLeft,
  IconAlignMiddleV,
  IconAlignRight,
  IconAlignTop,
  IconConnect,
  IconDistributeH,
  IconDistributeV,
  IconFlipH,
  IconFlipV,
  IconGrid,
  IconPlace,
  IconRedo,
  IconRotateCcw,
  IconRotateCw,
  IconSelect,
  IconSnapGrid,
  IconTrash,
  IconUndo,
} from "./ScadaEditorIcons";

export type ScadaEditorTool = "select" | "place" | "connect";

const CANVAS_MIN = 100;
const CANVAS_MAX = 10000;

function clampCanvasDimension(value: number, fallback: number): number {
  if (!Number.isFinite(value) || value <= 0) return fallback;
  return Math.max(CANVAS_MIN, Math.min(CANVAS_MAX, Math.round(value)));
}

// Overlay z-index 15000 sits above antd's body-level popups (~1050); mount popups inside it.
function getEditorPopupContainer(triggerNode?: HTMLElement): HTMLElement {
  return (
    triggerNode?.closest<HTMLElement>(".scada-mimic-editor-overlay") ??
    globalThis.document.querySelector<HTMLElement>(".scada-mimic-editor-overlay") ??
    globalThis.document.body
  );
}

interface ScadaMimicEditorProps {
  diagramJson: string;
  onSave: (diagramJson: string) => void;
  onClose: () => void;
  onOpenProperties?: () => void;
  saveError?: string | null;
}

export default function ScadaMimicEditor({
  diagramJson,
  onSave,
  onClose,
  onOpenProperties,
  saveError,
}: ScadaMimicEditorProps) {
  const { t } = useTranslation(["scada", "common"]);
  /** Binding host session — not DashboardContext (editor boundary). */
  const session = useMimicHostSession();
  const {
    present: document,
    setPresent: setDocumentState,
    reset: resetDocumentHistory,
    undo: undoHistory,
    redo: redoHistory,
    canUndo,
    canRedo,
  } = useMimicHistory<ScadaMimicDocument>(parseMimicDocument(diagramJson));
  const [tool, setTool] = useState<ScadaEditorTool>("select");
  const [placeSymbolId, setPlaceSymbolId] = useState<string | null>("pack.ispf-pid.vertical-tank");
  const [selectedIds, setSelectedIds] = useState<Set<string>>(new Set());
  const [selectedConnectionId, setSelectedConnectionId] = useState<string | null>(null);
  const [connectFrom, setConnectFrom] = useState<{ elementId: string; port: string } | null>(null);
  const [importText, setImportText] = useState("");
  const [svgUploadError, setSvgUploadError] = useState<string | null>(null);
  const [snapGuides, setSnapGuides] = useState<SnapGuide[]>([]);
  const [activeLayerId, setActiveLayerId] = useState(DEFAULT_LAYER_ID);
  const documentRef = useRef(document);
  const editorRef = useRef<HTMLDivElement>(null);
  const gestureRecorded = useRef(false);
  const dragOriginsRef = useRef<Map<string, { x: number; y: number }>>(new Map());
  const resizeOriginRef = useRef<MimicElement | null>(null);
  documentRef.current = document;
  // Do not move the history cursor while pointer moves still update a single entry.
  const undo = useCallback(() => {
    if (!dragOriginsRef.current.size && !resizeOriginRef.current) undoHistory();
  }, [undoHistory]);
  const redo = useCallback(() => {
    if (!dragOriginsRef.current.size && !resizeOriginRef.current) redoHistory();
  }, [redoHistory]);

  useEffect(() => {
    void ensurePackLoaded();
  }, []);

  useEffect(() => {
    if (tool !== "connect") {
      setConnectFrom(null);
    }
  }, [tool]);

  const updateDocument = useCallback(
    (updater: (doc: ScadaMimicDocument) => ScadaMimicDocument, recordHistory = true) => {
      setDocumentState(updater(documentRef.current), recordHistory);
    },
    [setDocumentState]
  );

  // Record the pre-gesture document once. Later pointer moves replace the current frame.
  const updateGesture = useCallback((updater: (doc: ScadaMimicDocument) => ScadaMimicDocument) => {
    updateDocument(updater, !gestureRecorded.current);
    gestureRecorded.current = true;
  }, [updateDocument]);

  const selectedElement = useMemo(
    () => document.elements.find((el) => selectedIds.has(el.id)) ?? null,
    [document.elements, selectedIds]
  );
  const selectedConnection = useMemo(
    () => document.connections.find((c) => c.id === selectedConnectionId) ?? null,
    [document.connections, selectedConnectionId]
  );
  const customSymbolNames = useMemo(
    () => new Map((document.customSymbols ?? []).map((sym) => [sym.id, sym.name])),
    [document.customSymbols]
  );

  const bindingPaths = useMemo(
    () => collectBindingPaths(document.elements, document.connections, session),
    [document, session]
  );
  const bindingVariablesByPath = useMemo(
    () =>
      groupBindingVariablesByPath(
        collectBindingInterests(document.elements, document.connections, session)
      ),
    [document, session]
  );
  const variablesBatch = useVariablesBatchQuery(
    bindingPaths,
    3000,
    bindingPaths.length > 0,
    bindingVariablesByPath
  );
  const resolvedBindings = useMemo(
    () => resolveDocumentBindings(document.elements, document.connections, session, variablesBatch.data ?? {}),
    [document, session, variablesBatch.data]
  );

  useEffect(() => {
    resetDocumentHistory(parseMimicDocument(diagramJson));
    setSelectedIds(new Set());
    setSelectedConnectionId(null);
    setConnectFrom(null);
  }, [diagramJson, resetDocumentHistory]);

  const applyConnectHit = useCallback(
    (hit: { element: MimicElement; port: { id: string }; x: number; y: number } | null) => {
      if (!hit) {
        setConnectFrom(null);
        return;
      }
      if (!connectFrom) {
        setConnectFrom({ elementId: hit.element.id, port: hit.port.id });
        return;
      }
      if (connectFrom.elementId === hit.element.id) {
        setConnectFrom(null);
        return;
      }
      const fromEl = documentRef.current.elements.find((e) => e.id === connectFrom.elementId);
      if (!fromEl) return;
      const fromPos = getElementPortPosition(fromEl, connectFrom.port, documentRef.current.customSymbols);
      if (!fromPos) return;
      const points = routeOrthogonal(fromPos.x, fromPos.y, hit.x, hit.y);
      const conn: MimicConnection = {
        id: createMimicId("conn"),
        layerId: activeLayerId,
        from: connectFrom,
        to: { elementId: hit.element.id, port: hit.port.id },
        points,
      };
      updateDocument((doc) => ({ ...doc, connections: [...doc.connections, conn] }));
      setConnectFrom(null);
      setSelectedConnectionId(conn.id);
      setSelectedIds(new Set());
    },
    [connectFrom, updateDocument, activeLayerId]
  );

  const handleConnectAtPoint = useCallback(
    (x: number, y: number) => {
      const sx = snapCanvasCoordinate(x, documentRef.current.grid);
      const sy = snapCanvasCoordinate(y, documentRef.current.grid);
      applyConnectHit(findNearestPort(documentRef.current.elements, sx, sy, undefined, 24, documentRef.current.customSymbols));
    },
    [applyConnectHit]
  );

  const handleElementConnectClick = useCallback(
    (element: MimicElement, x: number, y: number) => {
      const sx = snapCanvasCoordinate(x, documentRef.current.grid);
      const sy = snapCanvasCoordinate(y, documentRef.current.grid);
      const portHit = findPortOnElement(element, sx, sy, documentRef.current.customSymbols);
      if (!portHit) {
        setConnectFrom(null);
        return;
      }
      applyConnectHit({ element, port: portHit.port, x: portHit.x, y: portHit.y });
    },
    [applyConnectHit]
  );

  const handleElementDragEnd = useCallback(() => {
    dragOriginsRef.current = new Map();
    setSnapGuides([]);
    gestureRecorded.current = false;
  }, []);

  const rerouteElements = useCallback(
    (connections: MimicConnection[], elements: MimicElement[], ids: Iterable<string>, customSymbols?: MimicCustomSymbol[]) => {
      let next = connections;
      for (const id of ids) {
        next = rerouteConnectionsForElement(id, next, elements, customSymbols);
      }
      return next;
    },
    []
  );

  const handleNavigateSelection = useCallback(
    (direction: ReturnType<typeof directionFromArrowKey>) => {
      if (!direction || tool !== "select") return;
      const anchorId = selectedIds.size > 0 ? [...selectedIds][0] : null;
      const next = findElementInDirection(
        documentRef.current.elements,
        anchorId,
        direction,
        documentRef.current.customSymbols
      );
      if (!next) return;
      setSelectedConnectionId(null);
      setSelectedIds(new Set([next.id]));
    },
    [selectedIds, tool]
  );

  const handleNudgeSelected = useCallback(
    (dx: number, dy: number) => {
      if (selectedIds.size === 0 || tool !== "select") return;
      updateDocument((doc) => {
        const elements = doc.elements.map((el) =>
          selectedIds.has(el.id) ? { ...el, x: el.x + dx, y: el.y + dy } : el
        );
        return {
          ...doc,
          elements,
          connections: rerouteElements(doc.connections, elements, selectedIds, doc.customSymbols),
        };
      });
    },
    [rerouteElements, selectedIds, tool, updateDocument]
  );

  const handleAlign = useCallback(
    (mode: AlignMode) => {
      if (selectedIds.size < 2 || tool === "connect") return;
      updateDocument((doc) => {
        const elements = alignElements(doc.elements, selectedIds, mode, doc.customSymbols);
        return {
          ...doc,
          elements,
          connections: rerouteElements(doc.connections, elements, selectedIds, doc.customSymbols),
        };
      });
    },
    [rerouteElements, selectedIds, tool, updateDocument]
  );

  const handleDistribute = useCallback(
    (axis: DistributeAxis) => {
      if (selectedIds.size < 3 || tool === "connect") return;
      updateDocument((doc) => {
        const elements = distributeElements(doc.elements, selectedIds, axis, doc.customSymbols);
        return {
          ...doc,
          elements,
          connections: rerouteElements(doc.connections, elements, selectedIds, doc.customSymbols),
        };
      });
    },
    [rerouteElements, selectedIds, tool, updateDocument]
  );

  const handleFlip = useCallback(
    (axis: "h" | "v") => {
      if (selectedIds.size === 0 || tool === "connect") return;
      updateDocument((doc) => {
        const elements = doc.elements.map((el) =>
          selectedIds.has(el.id) ? flipElement(el, axis) : el
        );
        return {
          ...doc,
          elements,
          connections: rerouteElements(doc.connections, elements, selectedIds, doc.customSymbols),
        };
      });
    },
    [rerouteElements, selectedIds, tool, updateDocument]
  );

  const handleRotate = useCallback(
    (delta: 90 | -90) => {
      if (selectedIds.size === 0 || tool === "connect") return;
      updateDocument((doc) => {
        const elements = doc.elements.map((el) =>
          selectedIds.has(el.id) ? rotateElement(el, delta) : el
        );
        return {
          ...doc,
          elements,
          connections: rerouteElements(doc.connections, elements, selectedIds, doc.customSymbols),
        };
      });
    },
    [rerouteElements, selectedIds, tool, updateDocument]
  );

  const toggleGridVisible = useCallback(() => {
    updateDocument((doc) => ({
      ...doc,
      grid: {
        size: doc.grid?.size && doc.grid.size > 1 ? doc.grid.size : 10,
        snap: doc.grid?.snap ?? false,
        visible: !(doc.grid?.visible === true),
      },
    }));
  }, [updateDocument]);

  const toggleGridSnap = useCallback(() => {
    updateDocument((doc) => {
      const snap = !(doc.grid?.snap === true);
      return {
        ...doc,
        grid: {
          size: doc.grid?.size && doc.grid.size > 1 ? doc.grid.size : 10,
          snap,
          visible: doc.grid?.visible ?? false,
        },
      };
    });
  }, [updateDocument]);

  const handleAddCustomSymbol = useCallback(
    (def: MimicCustomSymbol) => {
      updateDocument((doc) => ({
        ...doc,
        customSymbols: [...(doc.customSymbols ?? []), def],
      }));
    },
    [updateDocument]
  );

  const handleUpdateCustomSymbol = useCallback(
    (id: string, patch: Partial<MimicCustomSymbol>) => {
      updateDocument((doc) => ({
        ...doc,
        customSymbols: (doc.customSymbols ?? []).map((sym) =>
          sym.id === id ? { ...sym, ...patch } : sym
        ),
      }));
    },
    [updateDocument]
  );

  const handleUpdateCustomSymbols = useCallback(
    (symbols: MimicCustomSymbol[]) => {
      updateDocument((doc) => ({ ...doc, customSymbols: symbols }));
    },
    [updateDocument]
  );

  const handleConvertDocumentToLibrary = useCallback(() => {
    updateDocument((doc) => convertDocumentToLibrarySymbols(doc));
  }, [updateDocument]);

  const hasBuiltinSymbols = useMemo(() => documentHasBuiltinSymbols(document), [document]);

  const handleUploadCustomSymbol = useCallback(
    (file: File) => {
      const reader = new FileReader();
      reader.onload = () => {
        try {
          const parsed = parseSvgUpload(String(reader.result ?? ""));
          setSvgUploadError(null);
          const id = createMimicId("csym");
          const def: MimicCustomSymbol = {
            id,
            name: file.name.replace(/\.svg$/i, "") || t("props.customSvgDefaultName"),
            svg: parsed.svg,
            width: parsed.width,
            height: parsed.height,
            viewBox: parsed.viewBox,
            ports: parsed.ports,
            inUserLibrary: true,
          };
          updateDocument((doc) => ({
            ...doc,
            customSymbols: [...(doc.customSymbols ?? []), def],
          }));
          setPlaceSymbolId(`custom:${id}`);
          setTool("place");
        } catch (err) {
          if (isSvgUploadTooComplexError(err)) {
            setSvgUploadError(
              t("props.customSvgTooComplex", {
                maxKb: Math.round(SVG_UPLOAD_MAX_CHARS / 1024),
                maxElements: SVG_UPLOAD_MAX_ELEMENTS,
              })
            );
            return;
          }
          throw err;
        }
      };
      reader.readAsText(file);
    },
    [t, updateDocument]
  );

  const handleUpdateLayers = useCallback(
    (layers: MimicLayer[]) => {
      updateDocument((doc) => {
        const nextIds = new Set(layers.map((l) => l.id));
        const removed = doc.layers.filter((l) => !nextIds.has(l.id)).map((l) => l.id);
        let elements = doc.elements;
        let connections = doc.connections;
        for (const layerId of removed) {
          elements = elements.map((el) =>
            el.layerId === layerId ? { ...el, layerId: DEFAULT_LAYER_ID } : el
          );
          connections = connections.map((c) =>
            c.layerId === layerId ? { ...c, layerId: DEFAULT_LAYER_ID } : c
          );
        }
        return { ...doc, layers, elements, connections };
      });
    },
    [updateDocument]
  );

  const handleMarqueeSelect = useCallback(
    (rect: { x1: number; y1: number; x2: number; y2: number }, additive: boolean) => {
      if (tool !== "select") return;
      const selection = {
        left: Math.min(rect.x1, rect.x2),
        top: Math.min(rect.y1, rect.y2),
        right: Math.max(rect.x1, rect.x2),
        bottom: Math.max(rect.y1, rect.y2),
      };
      const hitIds = document.elements
        .filter((el) => boundsIntersect(selection, getElementBounds(el, document.customSymbols)))
        .map((el) => el.id);
      setSelectedConnectionId(null);
      setSelectedIds((prev) => {
        if (additive) {
          const next = new Set(prev);
          for (const id of hitIds) next.add(id);
          return next;
        }
        return new Set(hitIds);
      });
    },
    [document.customSymbols, document.elements, tool]
  );

  const handleCanvasClick = (x: number, y: number) => {
    const sx = snapCanvasCoordinate(x, document.grid);
    const sy = snapCanvasCoordinate(y, document.grid);

    if (tool === "place" && placeSymbolId) {
      const symbol = resolvePlacementSymbol(placeSymbolId, document.customSymbols);
      if (!symbol) return;

      let props: Record<string, unknown> = {};
      if (placeSymbolId === "custom.svg") {
        props = {
          svg: DEFAULT_CUSTOM_SVG_INNER,
          viewBox: "0 0 64 64",
          width: symbol.defaultWidth,
          height: symbol.defaultHeight,
        };
      } else if (placeSymbolId.startsWith("custom:")) {
        const def = document.customSymbols?.find((s) => s.id === placeSymbolId.slice("custom:".length));
        if (def) {
          props = {
            width: def.width,
            height: def.height,
          };
        }
      }

      const el: MimicElement = {
        id: createMimicId("el"),
        symbolId: placeSymbolId,
        layerId: activeLayerId,
        x: sx,
        y: sy,
        bindings: {},
        props,
      };
      updateDocument((doc) => ({
        ...doc,
        elements: [...doc.elements, el],
      }));
      setSelectedIds(new Set([el.id]));
      setSelectedConnectionId(null);
      return;
    }

    if (tool === "connect") {
      handleConnectAtPoint(x, y);
      return;
    }

    setSelectedIds(new Set());
    setSelectedConnectionId(null);
  };

  const handleElementDragStart = useCallback((id: string, origins: Map<string, { x: number; y: number }>) => {
    gestureRecorded.current = false;
    dragOriginsRef.current = origins;
    if (!origins.has(id)) {
      const el = documentRef.current.elements.find((e) => e.id === id);
      if (el) dragOriginsRef.current.set(id, { x: el.x, y: el.y });
    }
  }, []);

  const handleElementDrag = useCallback((id: string, x: number, y: number) => {
    const origins = dragOriginsRef.current;
    const leaderOrig = origins.get(id);
    if (!leaderOrig) return;
    const leader = documentRef.current.elements.find((e) => e.id === id);
    if (!leader) return;

    const excludeIds = new Set(origins.keys());
    const snapped = snapElementPosition(
      leader,
      leaderOrig.x,
      leaderOrig.y,
      x,
      y,
      documentRef.current.elements,
      excludeIds,
      documentRef.current.grid,
      documentRef.current.customSymbols
    );
    setSnapGuides(snapped.guides);
    const dx = snapped.x - leaderOrig.x;
    const dy = snapped.y - leaderOrig.y;
    if (!gestureRecorded.current && dx === 0 && dy === 0) return;

    updateGesture((doc) => {
      const elements = doc.elements.map((el) => {
        const orig = origins.get(el.id);
        if (!orig) return el;
        return {
          ...el,
          x: orig.x + dx,
          y: orig.y + dy,
        };
      });
      const connections = rerouteElements(doc.connections, elements, origins.keys(), doc.customSymbols);
      return { ...doc, elements, connections };
    });
  }, [rerouteElements, updateGesture]);

  const handleElementResizeStart = useCallback((id: string) => {
    const el = documentRef.current.elements.find((e) => e.id === id);
    gestureRecorded.current = false;
    resizeOriginRef.current = el ? { ...el, props: el.props ? { ...el.props } : {} } : null;
  }, []);

  const handleElementResize = useCallback(
    (id: string, handle: ResizeHandle, dx: number, dy: number, aspectLock: boolean) => {
      const base = resizeOriginRef.current;
      if (!base || base.id !== id) return;
      const size = applyElementResize(base, handle, dx, dy, documentRef.current.customSymbols, {
        aspectLock,
        grid: documentRef.current.grid?.snap ? documentRef.current.grid : undefined,
      });
      // Only skip a no-op before the first move. A later return to the origin
      // must still replace any intermediate resize queued in the same frame.
      if (!gestureRecorded.current) {
        const dimensions = getElementSize(base, documentRef.current.customSymbols);
        if (base.x === size.x && base.y === size.y
            && dimensions.width === size.width && dimensions.height === size.height) return;
      }
      updateGesture((doc) => {
        if (!doc.elements.some(el => el.id === id)) return doc;
        const updated = setElementSize({ ...base, x: size.x, y: size.y }, size.width, size.height, doc.customSymbols);
        const elements = doc.elements.map((el) => (el.id === id ? updated : el));
        const connections = rerouteConnectionsForElement(id, doc.connections, elements, doc.customSymbols);
        return { ...doc, elements, connections };
      });
    },
    [updateGesture]
  );

  const handleElementResizeEnd = useCallback(() => {
    resizeOriginRef.current = null;
    gestureRecorded.current = false;
  }, []);

  const handleDeleteSelected = useCallback(() => {
    if (selectedConnectionId) {
      updateDocument((doc) => ({
        ...doc,
        connections: doc.connections.filter((c) => c.id !== selectedConnectionId),
      }));
      setSelectedConnectionId(null);
      return;
    }
    if (selectedIds.size === 0) return;
    updateDocument((doc) => ({
      ...doc,
      elements: doc.elements.filter((el) => !selectedIds.has(el.id)),
      connections: doc.connections.filter(
        (c) => !selectedIds.has(c.from.elementId) && !selectedIds.has(c.to.elementId)
      ),
    }));
    setSelectedIds(new Set());
  }, [selectedConnectionId, selectedIds, updateDocument]);

  useEffect(() => {
    globalThis.document.body.classList.add("scada-mimic-editor-open");
    editorRef.current?.focus();
    return () => {
      globalThis.document.body.classList.remove("scada-mimic-editor-open");
    };
  }, []);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.defaultPrevented || e.isComposing || e.altKey) return;
      const tag = (e.target as HTMLElement | null)?.tagName;
      if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return;
      if ((e.target as HTMLElement | null)?.isContentEditable) return;

      if (e.key === "Escape") {
        e.preventDefault();
        if (tool !== "select") setTool("select");
        else if (selectedIds.size || selectedConnectionId) {
          setSelectedIds(new Set());
          setSelectedConnectionId(null);
        } else onClose();
        return;
      }
      if (e.key === "Delete" || e.key === "Backspace") {
        e.preventDefault();
        handleDeleteSelected();
        return;
      }
      if ((e.ctrlKey || e.metaKey) && !(e.shiftKey && directionFromArrowKey(e.key))) {
        const key = e.key.toLowerCase();
        if (key === "z" && !e.shiftKey) {
          e.preventDefault();
          undo();
        } else if (key === "y" || (key === "z" && e.shiftKey)) {
          e.preventDefault();
          redo();
        } else if (key === "s") {
          e.preventDefault();
          onSave(mimicDocumentToJson(document));
        }
        return;
      }
      const navDirection = directionFromArrowKey(e.key);
      if (navDirection) {
        if (tool !== "select") return;
        e.preventDefault();
        if (e.shiftKey) {
          if (selectedIds.size === 0) return;
          const base = document.grid?.snap ? (document.grid?.size ?? 1) : 1;
          const step = e.ctrlKey || e.metaKey ? base * 10 : base;
          const dx = navDirection === "left" ? -step : navDirection === "right" ? step : 0;
          const dy = navDirection === "up" ? -step : navDirection === "down" ? step : 0;
          handleNudgeSelected(dx, dy);
        } else {
          handleNavigateSelection(navDirection);
        }
        return;
      }
      if (e.key === "v" || e.key === "V") setTool("select");
      if (e.key === "p" || e.key === "P") setTool("place");
      if (e.key === "c" || e.key === "C") setTool("connect");
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [
    document,
    handleDeleteSelected,
    handleNavigateSelection,
    handleNudgeSelected,
    canRedo,
    canUndo,
    onClose,
    onSave,
    redo,
    selectedIds.size,
    selectedConnectionId,
    tool,
    undo,
  ]);

  const layoutDisabled = tool === "connect" || selectedIds.size === 0;
  const alignDisabled = layoutDisabled || selectedIds.size < 2;
  const distributeDisabled = layoutDisabled || selectedIds.size < 3;

  const toolLabel = t(`tools.${tool === "select" ? "select" : tool === "place" ? "place" : "connect"}`);

  const overlay = (
    <div className="scada-mimic-editor-overlay">
      <div
        ref={editorRef}
        className="scada-mimic-editor"
        role="dialog"
        aria-modal="true"
        aria-label={t("editor.title")}
        tabIndex={-1}
        data-testid="scada-mimic-editor"
        data-selected-count={selectedIds.size}
      >
        <header className="scada-mimic-editor-toolbar">
          <div className="scada-toolbar-brand">
            <span className="scada-toolbar-logo" aria-hidden />
            <div className="scada-toolbar-brand-text">
              <strong>{t("editor.title")}</strong>
              <span className="scada-toolbar-subtitle">
                {t("editor.meta", { width: document.width, height: document.height, count: document.elements.length })}
              </span>
            </div>
          </div>

          <Segmented<ScadaEditorTool>
            className="scada-toolbar-tools"
            size="small"
            aria-label={t("editor.tools")}
            value={tool}
            onChange={(value) => setTool(value)}
            options={[
              {
                value: "select",
                icon: <IconSelect className="scada-tool-icon" />,
                label: t("tools.select"),
              },
              {
                value: "place",
                icon: <IconPlace className="scada-tool-icon" />,
                label: t("tools.place"),
              },
              {
                value: "connect",
                icon: <IconConnect className="scada-tool-icon" />,
                label: t("tools.connect"),
              },
            ]}
          />

          <span className="scada-toolbar-divider" aria-hidden />

          <Space className="scada-toolbar-segment scada-toolbar-group" size={2} role="toolbar" aria-label={t("tools.transform")}>
            <Tooltip title={t("tools.flipH")}>
              <Button type="text" className="scada-icon-btn" disabled={layoutDisabled} onClick={() => handleFlip("h")} aria-label={t("tools.flipH")} icon={<IconFlipH className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={t("tools.flipV")}>
              <Button type="text" className="scada-icon-btn" disabled={layoutDisabled} onClick={() => handleFlip("v")} aria-label={t("tools.flipV")} icon={<IconFlipV className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={t("tools.rotateCw")}>
              <Button type="text" className="scada-icon-btn" disabled={layoutDisabled} onClick={() => handleRotate(90)} aria-label={t("tools.rotateCw")} icon={<IconRotateCw className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={t("tools.rotateCcw")}>
              <Button type="text" className="scada-icon-btn" disabled={layoutDisabled} onClick={() => handleRotate(-90)} aria-label={t("tools.rotateCcw")} icon={<IconRotateCcw className="scada-tool-icon" />} />
            </Tooltip>
          </Space>

          <span className="scada-toolbar-divider" aria-hidden />

          <Space className="scada-toolbar-segment scada-toolbar-group" size={2} role="toolbar" aria-label={t("tools.align")}>
            <Tooltip title={t("tools.alignLeft")}>
              <Button type="text" className="scada-icon-btn" disabled={alignDisabled} onClick={() => handleAlign("left")} aria-label={t("tools.alignLeft")} icon={<IconAlignLeft className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={t("tools.alignCenterH")}>
              <Button type="text" className="scada-icon-btn" disabled={alignDisabled} onClick={() => handleAlign("centerX")} aria-label={t("tools.alignCenterH")} icon={<IconAlignCenterH className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={t("tools.alignRight")}>
              <Button type="text" className="scada-icon-btn" disabled={alignDisabled} onClick={() => handleAlign("right")} aria-label={t("tools.alignRight")} icon={<IconAlignRight className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={t("tools.alignTop")}>
              <Button type="text" className="scada-icon-btn" disabled={alignDisabled} onClick={() => handleAlign("top")} aria-label={t("tools.alignTop")} icon={<IconAlignTop className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={t("tools.alignMiddleV")}>
              <Button type="text" className="scada-icon-btn" disabled={alignDisabled} onClick={() => handleAlign("centerY")} aria-label={t("tools.alignMiddleV")} icon={<IconAlignMiddleV className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={t("tools.alignBottom")}>
              <Button type="text" className="scada-icon-btn" disabled={alignDisabled} onClick={() => handleAlign("bottom")} aria-label={t("tools.alignBottom")} icon={<IconAlignBottom className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={t("tools.distributeH")}>
              <Button type="text" className="scada-icon-btn" disabled={distributeDisabled} onClick={() => handleDistribute("horizontal")} aria-label={t("tools.distributeH")} icon={<IconDistributeH className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={t("tools.distributeV")}>
              <Button type="text" className="scada-icon-btn" disabled={distributeDisabled} onClick={() => handleDistribute("vertical")} aria-label={t("tools.distributeV")} icon={<IconDistributeV className="scada-tool-icon" />} />
            </Tooltip>
          </Space>

          <span className="scada-toolbar-divider" aria-hidden />

          <Space className="scada-toolbar-segment scada-toolbar-group" size={2} role="toolbar" aria-label={t("tools.grid")}>
            <Select
              size="small"
              aria-label={t("tools.gridStep")}
              title={t("tools.gridStep")}
              value={document.grid?.size ?? 10}
              options={Array.from(new Set([document.grid?.size ?? 10, 5, 10, 20, 25, 50])).sort((a, b) => a - b).map(value => ({ value, disabled: value <= 1, label: value + " px" }))}
              onChange={size => updateDocument(doc => ({
                ...doc, grid: { size, snap: doc.grid?.snap ?? false, visible: true },
              }))}
            />
            <Tooltip title={t("tools.gridVisible")}>
              <Button
                type={document.grid?.visible ? "primary" : "text"}
                className={`scada-icon-btn${document.grid?.visible ? " active" : ""}`}
                onClick={toggleGridVisible}
                aria-label={t("tools.gridVisible")}
                aria-pressed={document.grid?.visible === true}
                icon={<IconGrid className="scada-tool-icon" />}
              />
            </Tooltip>
            <Tooltip title={t("tools.gridSnap")}>
              <Button
                type={document.grid?.snap ? "primary" : "text"}
                className={`scada-icon-btn${document.grid?.snap ? " active" : ""}`}
                onClick={toggleGridSnap}
                aria-label={t("tools.gridSnap")}
                aria-pressed={document.grid?.snap === true}
                icon={<IconSnapGrid className="scada-tool-icon" />}
              />
            </Tooltip>
          </Space>

          <Space className="scada-toolbar-actions" size={2}>
            <Tooltip title={`${t("tools.undo")} (Ctrl+Z)`}>
              <Button type="text" className="scada-icon-btn" onClick={undo} disabled={!canUndo} aria-label={t("tools.undo")} icon={<IconUndo className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={`${t("tools.redo")} (Ctrl+Y)`}>
              <Button type="text" className="scada-icon-btn" onClick={redo} disabled={!canRedo} aria-label={t("tools.redo")} icon={<IconRedo className="scada-tool-icon" />} />
            </Tooltip>
            <Tooltip title={`${t("tools.delete")} (Del)`}>
              <Button type="text" danger className="scada-icon-btn scada-icon-btn-danger" disabled={!selectedIds.size && !selectedConnectionId} onClick={handleDeleteSelected} aria-label={t("tools.delete")} icon={<IconTrash className="scada-tool-icon" />} />
            </Tooltip>
          </Space>

          <div className="scada-toolbar-spacer" />

          <span className="scada-toolbar-tool-hint">{toolLabel}</span>

          <Space className="scada-toolbar-primary-actions" size="small">
            {onOpenProperties ? (
              <Button className="scada-btn-ghost" onClick={onOpenProperties}>
                {t("common:action.properties")}
              </Button>
            ) : null}
            <Button className="scada-btn-ghost" onClick={onClose}>{t("tools.close")}</Button>
            <Button type="primary" className="scada-btn-primary" onClick={() => onSave(mimicDocumentToJson(document))}>
              {t("tools.save")}
            </Button>
          </Space>
        </header>
        {saveError ? (
          <Alert type="error" showIcon title={saveError} />
        ) : null}
        {svgUploadError ? (
          <p className="scada-props-hint scada-props-hint-compact" role="alert">
            {svgUploadError}
          </p>
        ) : null}
        <div className="scada-mimic-editor-body">
          <aside className="scada-mimic-editor-sidebar scada-editor-panel">
            <SymbolPalette
              selectedSymbolId={placeSymbolId}
              customSymbols={document.customSymbols}
              onUploadCustomSymbol={handleUploadCustomSymbol}
              onSelectSymbol={(id) => {
                setPlaceSymbolId(id);
                setTool("place");
              }}
            />
            <MimicLayerPanel
              layers={document.layers}
              activeLayerId={activeLayerId}
              onActiveLayerChange={setActiveLayerId}
              onUpdateLayers={handleUpdateLayers}
            />
            <MimicElementsListPanel
              elements={document.elements}
              layers={document.layers}
              customSymbolNames={customSymbolNames}
              selectedIds={selectedIds}
              onSelectElement={(id, additive) => {
                if (tool === "connect") return;
                setSelectedConnectionId(null);
                setSelectedIds((prev) => {
                  if (additive) {
                    const next = new Set(prev);
                    if (next.has(id)) next.delete(id);
                    else next.add(id);
                    return next;
                  }
                  return new Set([id]);
                });
              }}
            />
          </aside>
          <main className="scada-mimic-editor-canvas-wrap">
            <div className="scada-canvas-stage">
              <div className="scada-canvas-stage-header">
                <span>{t("editor.canvas")}</span>
                {selectedIds.size > 0 && <output>{t("editor.selectionCount", { count: selectedIds.size })}</output>}
                <span className="scada-canvas-stage-meta">{document.width} × {document.height}</span>
              </div>
              <div className="scada-canvas-viewport">
                <ScadaMimicCanvas
                  document={document}
                  valuesByElementId={resolvedBindings.byElementId}
                  valuesByConnectionId={resolvedBindings.byConnectionId}
                  editMode
                  connectMode={tool === "connect"}
                  connectFrom={connectFrom}
                  selectedIds={selectedIds}
                  selectedConnectionId={selectedConnectionId}
                  snapGuides={snapGuides}
                  showResizeHandles={tool === "select"}
                  onSelectElement={(id, additive) => {
                    if (tool === "connect") return;
                    setSelectedConnectionId(null);
                    setSelectedIds((prev) => {
                      if (additive) {
                        const next = new Set(prev);
                        if (next.has(id)) next.delete(id);
                        else next.add(id);
                        return next;
                      }
                      return new Set([id]);
                    });
                  }}
                  onSelectConnection={setSelectedConnectionId}
                  onCanvasClick={handleCanvasClick}
                  onMarqueeSelect={tool === "select" ? handleMarqueeSelect : undefined}
                  onConnectAtPoint={handleConnectAtPoint}
                  onElementConnectClick={handleElementConnectClick}
                  onElementDragStart={handleElementDragStart}
                  onElementDrag={handleElementDrag}
                  onElementDragEnd={handleElementDragEnd}
                  onElementResizeStart={handleElementResizeStart}
                  onElementResize={handleElementResize}
                  onElementResizeEnd={handleElementResizeEnd}
                  customSymbols={document.customSymbols}
                />
              </div>
            </div>
          </main>
          <aside className="scada-mimic-editor-props scada-editor-panel">
            <MimicPropertiesPanel
              document={document}
              groupSelected={selectedIds.size > 1}
              selectedElement={selectedIds.size === 1 ? selectedElement : null}
              selectedConnection={selectedConnection}
              onUpdateElement={(el) =>
                updateDocument((doc) => {
                  const elements = doc.elements.map((item) => (item.id === el.id ? el : item));
                  const connections = rerouteConnectionsForElement(
                    el.id,
                    doc.connections,
                    elements,
                    doc.customSymbols,
                  );
                  return { ...doc, elements, connections };
                })
              }
              onUpdateConnection={(conn) =>
                updateDocument((doc) => ({
                  ...doc,
                  connections: doc.connections.map((item) => (item.id === conn.id ? conn : item)),
                }))
              }
              onDeleteSelected={handleDeleteSelected}
              onAddCustomSymbol={handleAddCustomSymbol}
              onUpdateCustomSymbol={handleUpdateCustomSymbol}
              onUpdateCustomSymbols={handleUpdateCustomSymbols}
              onUpdateCanvasSize={(width, height) =>
                updateDocument((doc) => ({
                  ...doc,
                  width: clampCanvasDimension(width, doc.width),
                  height: clampCanvasDimension(height, doc.height),
                }))
              }
            />
            <details className="scada-import-export">
              <summary>{t("importExport.title")}</summary>
              {hasBuiltinSymbols && (
                <Button
                  type="text"
                  block
                  className="scada-btn-ghost scada-btn-block scada-import-export-convert"
                  onClick={handleConvertDocumentToLibrary}
                >
                  {t("importExport.convertToLibrary")}
                </Button>
              )}
              <Input.TextArea rows={6} value={importText} onChange={(e) => setImportText(e.target.value)} placeholder={t("importExport.placeholder")} />
              <Space className="scada-import-export-actions" size="small">
                <Button onClick={() => setImportText(mimicDocumentToJson(document))}>{t("importExport.export")}</Button>
                <Button
                  onClick={() => {
                    const imported = parseMimicDocument(importText);
                    resetDocumentHistory(imported);
                  }}
                >
                  {t("importExport.import")}
                </Button>
              </Space>
            </details>
          </aside>
        </div>
      </div>
    </div>
  );

  return createPortal(
    <ConfigProvider getPopupContainer={getEditorPopupContainer}>{overlay}</ConfigProvider>,
    globalThis.document.body
  );
}
