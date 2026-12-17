import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { DASHBOARD_GRID_MARGIN, mergeWidgetLayout } from "../../types/dashboard";
import type { DashboardLayout, DashboardWidget } from "../../types/dashboard";
import renderDashboardWidget from "./renderDashboardWidget";
import { useDashboardEditor } from "./useDashboardEditor";
import { parseSlotRefKey, slotRefKey } from "./widgetLayoutTree";
import type { WidgetSlotRef } from "./widgetLayoutTree";
import {
  isWidgetVisible,
  resolveWidgetZIndex,
  sortWidgetsForRender,
} from "./widgetLayerUtils";
import { isWidgetVisibleAtRuntime } from "./widgetRuntimeVisibility";
import type { ContextWidgets } from "./widgetRuntimeVisibility";

const SELECTED_Z_BOOST = 10_000;

const GRID_MARGIN = DASHBOARD_GRID_MARGIN;

/** Interactive controls that must not start a grid drag. */
const INTERACTIVE_DRAG_CANCEL_SELECTOR =
  "button, input, select, textarea, a, .dash-chart-body, .dash-sparkline-body, .dashboard-grid-resize-handle, .dash-object-table, .dash-event-feed-list, .dash-work-queue-list, .function-form-fields, .dashboard-link-btn, .dash-object-card, .dash-pie-chart-body, .dash-variable-editor-list, .dash-svg-widget-btn";

/** Container chrome on the root grid — not nested widget bodies. */
const ROOT_CONTAINER_CHROME_SELECTOR = ".dash-tab-bar, .dash-carousel-nav, .dash-steps-bar";

function shouldCancelItemDrag(target: HTMLElement, nested: boolean): boolean {
  if (target.closest(INTERACTIVE_DRAG_CANCEL_SELECTOR)) return true;
  if (nested) return false;
  if (target.closest(".dashboard-grid-host--nested")) return true;
  if (target.closest(ROOT_CONTAINER_CHROME_SELECTOR)) return true;
  return false;
}

interface DashboardGridProps {
  layout: DashboardLayout;
  refreshIntervalMs: number;
  editable?: boolean;
  showGrid?: boolean;
  onClearSelection?: () => void;
  previewWidth?: number;
  nested?: boolean;
  slotRef?: WidgetSlotRef;
  embeddedModal?: boolean;
  selectedWidgetId?: string | null;
  onSelectWidget?: (id: string) => void;
  onLayoutChange?: (widgets: DashboardWidget[], recordHistory?: boolean) => void;
  subDashboardDepth?: number;
  contextWidgets?: ContextWidgets;
}

interface GridMetrics {
  colWidth: number;
  rowHeight: number;
  marginX: number;
  marginY: number;
}

function computeMetrics(containerWidth: number, columns: number, rowHeight: number): GridMetrics {
  const [defaultMarginX, marginY] = GRID_MARGIN;
  // Leave room for individual cells even on narrow, high-column canvases.
  const marginX = Math.min(defaultMarginX, Math.max(0, (containerWidth - columns) / (columns + 1)));
  const colWidth = (containerWidth - marginX * (columns + 1)) / columns;
  return { colWidth, rowHeight, marginX, marginY };
}

function itemRect(
  widget: Pick<DashboardWidget, "x" | "y" | "w" | "h">,
  metrics: GridMetrics
) {
  const { colWidth, rowHeight, marginX, marginY } = metrics;
  return {
    left: widget.x * colWidth + marginX * (widget.x + 1),
    top: widget.y * rowHeight + marginY * (widget.y + 1),
    width: widget.w * colWidth + marginX * (widget.w - 1),
    height: widget.h * rowHeight + marginY * (widget.h - 1),
  };
}

function canvasHeight(widgets: DashboardWidget[], metrics: GridMetrics): number {
  if (widgets.length === 0) return 320;
  let maxBottom = 0;
  for (const widget of widgets) {
    const rect = itemRect(widget, metrics);
    maxBottom = Math.max(maxBottom, rect.top + rect.height);
  }
  return maxBottom + metrics.marginY;
}

function useContainerWidth(initialWidth = 1280) {
  const containerRef = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(initialWidth);

  useEffect(() => {
    const node = containerRef.current;
    if (!node) return;

    const measure = () => {
      const next = node.offsetWidth;
      if (next > 0) setWidth(next);
    };

    measure();
    const observer = new ResizeObserver(() => measure());
    observer.observe(node);
    return () => observer.disconnect();
  }, []);

  return { containerRef, width };
}

export default function DashboardGrid({
  layout,
  refreshIntervalMs,
  editable = false,
  showGrid = false,
  onClearSelection,
  previewWidth,
  nested = false,
  slotRef,
  embeddedModal = false,
  selectedWidgetId,
  onSelectWidget,
  onLayoutChange,
  subDashboardDepth = 0,
  contextWidgets,
}: DashboardGridProps) {
  const { t } = useTranslation("dashboard");
  const editor = useDashboardEditor();
  const { containerRef, width } = useContainerWidth();
  const canvasRef = useRef<HTMLDivElement>(null);
  const dragRef = useRef<{
    widgetId: string;
    mode: "move" | "resize";
    recorded?: boolean;
    startClientX: number;
    startClientY: number;
    originX: number;
    originY: number;
    originW: number;
    originH: number;
  } | null>(null);

  const metrics = useMemo(
    () => computeMetrics(width, layout.columns, layout.rowHeight),
    [width, layout.columns, layout.rowHeight]
  );

  const applyLayout = useCallback(
    (nextWidgets: DashboardWidget[]) => {
      const drag = dragRef.current;
      onLayoutChange?.(nextWidgets, !drag?.recorded);
      if (drag) drag.recorded = true;
    },
    [onLayoutChange]
  );

  const updateWidget = useCallback(
    (widgetId: string, patch: Partial<Pick<DashboardWidget, "x" | "y" | "w" | "h">>) => {
      if (!onLayoutChange) return;
      const current = layout.widgets.find(widget => widget.id === widgetId);
      if (!current) return;
      // After the first movement a pending layout may be newer than the rendered one.
      if (!dragRef.current?.recorded && Object.entries(patch).every(([key, value]) =>
        current[key as keyof typeof patch] === value)) return;
      const positions = layout.widgets.map((w) =>
        w.id === widgetId ? { id: w.id, x: w.x, y: w.y, w: w.w, h: w.h, ...patch } : {
          id: w.id,
          x: w.x,
          y: w.y,
          w: w.w,
          h: w.h,
        }
      );
      applyLayout(mergeWidgetLayout(layout.widgets, positions));
    },
    [applyLayout, layout.widgets, onLayoutChange]
  );

  const layoutRef = useRef(layout);
  layoutRef.current = layout;
  const editorRef = useRef(editor);
  editorRef.current = editor;
  const slotRefRef = useRef(slotRef);
  slotRefRef.current = slotRef;
  const updateWidgetRef = useRef(updateWidget);
  updateWidgetRef.current = updateWidget;

  const endDrag = useCallback((event?: MouseEvent) => {
    const drag = dragRef.current;
    const editorNow = editorRef.current;
    if (drag && editorNow?.enabled && event) {
      const target = document.elementFromPoint(event.clientX, event.clientY);
      const zone = target?.closest("[data-slot-key]") as HTMLElement | null;
      const slotKey = zone?.dataset.slotKey;
      const slot = slotKey ? parseSlotRefKey(slotKey) : null;
      const currentSlotKey =
        nested && slotRefRef.current ? slotRefKey(slotRefRef.current) : "root";
      if (slot && slotKey && slotKey !== currentSlotKey) {
        editorNow.reparentToSlot(drag.widgetId, slot, !drag.recorded);
      }
    }
    dragRef.current = null;
    editorRef.current?.setDraggingWidgetId(null);
    editorRef.current?.setDropTargetSlotKey(null);
  }, [nested]);

  useEffect(() => {
    if (!editable) return;

    const onMove = (event: MouseEvent) => {
      const drag = dragRef.current;
      const canvas = canvasRef.current;
      if (!drag || !canvas) return;

      const layoutNow = layoutRef.current;
      const metricsNow = computeMetrics(
        canvas.clientWidth,
        layoutNow.columns,
        layoutNow.rowHeight
      );

      if (drag.mode === "move") {
        const deltaX = event.clientX - drag.startClientX;
        const deltaY = event.clientY - drag.startClientY;
        const deltaCols = Math.round(deltaX / (metricsNow.colWidth + metricsNow.marginX));
        const deltaRows = Math.round(deltaY / (metricsNow.rowHeight + metricsNow.marginY));
        const maxX = Math.max(0, layoutNow.columns - drag.originW);
        updateWidgetRef.current(drag.widgetId, {
          x: Math.min(maxX, Math.max(0, drag.originX + deltaCols)),
          y: Math.max(0, drag.originY + deltaRows),
        });
        return;
      }

      const deltaX = event.clientX - drag.startClientX;
      const deltaY = event.clientY - drag.startClientY;
      const deltaCols = Math.round(deltaX / (metricsNow.colWidth + metricsNow.marginX));
      const deltaRows = Math.round(deltaY / (metricsNow.rowHeight + metricsNow.marginY));
      const nextW = Math.max(
        1,
        Math.min(layoutNow.columns - drag.originX, drag.originW + deltaCols)
      );
      const nextH = Math.max(1, drag.originH + deltaRows);
      updateWidgetRef.current(drag.widgetId, { w: nextW, h: nextH });
    };

    const onUp = (event: MouseEvent) => {
      endDrag(event);
    };
    const onBlur = () => {
      endDrag();
    };

    document.addEventListener("mousemove", onMove);
    document.addEventListener("mouseup", onUp, true);
    window.addEventListener("blur", onBlur);
    return () => {
      document.removeEventListener("mousemove", onMove);
      document.removeEventListener("mouseup", onUp, true);
      window.removeEventListener("blur", onBlur);
      endDrag();
    };
  }, [editable, endDrag]);

  const startDrag = (event: React.MouseEvent, widget: DashboardWidget, mode: "move" | "resize") => {
    if (!editable || event.button !== 0) return;
    event.preventDefault();
    event.stopPropagation();

    dragRef.current = {
      widgetId: widget.id,
      mode,
      startClientX: event.clientX,
      startClientY: event.clientY,
      originX: widget.x,
      originY: widget.y,
      originW: widget.w,
      originH: widget.h,
    };
    editor?.setDraggingWidgetId(widget.id);
    onSelectWidget?.(widget.id);
  };

  const height = canvasHeight(layout.widgets, metrics);

  const renderWidgets = useMemo(() => {
    const sorted = sortWidgetsForRender(layout.widgets);
    if (editable) {
      return sorted;
    }
    return sorted.filter((widget) => isWidgetVisibleAtRuntime(widget, contextWidgets));
  }, [contextWidgets, editable, layout.widgets]);

  return (
    <div
      ref={containerRef}
      style={previewWidth ? { width: previewWidth, marginInline: "auto" } : undefined}
      className={`dashboard-grid-host${layout.theme ? ` dashboard-theme-${layout.theme}` : ""}${editable ? " editable" : ""}${nested ? " dashboard-grid-host--nested" : ""}${embeddedModal ? " dashboard-grid-host--modal" : ""}${editor?.draggingWidgetId ? " dashboard-grid-dragging" : ""}`}
      {...(!nested ? { "data-slot-key": "root" } : {})}
    >
      <div
        ref={canvasRef}
        className="dashboard-grid-canvas"
        onPointerDown={event => {
          if (editable && event.button === 0 && event.target === event.currentTarget) onClearSelection?.();
        }}
        style={{
          height,
          ...(editable && showGrid && {
            backgroundImage: "radial-gradient(circle at 1px 1px, var(--dashboard-grid-dot) 1px, transparent 1.2px)",
            backgroundSize: `${metrics.colWidth + metrics.marginX}px ${metrics.rowHeight + metrics.marginY}px`,
            backgroundPosition: `${metrics.marginX - 1}px ${metrics.marginY - 1}px`,
          }),
        }}
      >
        {renderWidgets.map((widget) => {
          const widgetIndex = layout.widgets.findIndex((item) => item.id === widget.id);
          const rect = itemRect(widget, metrics);
          const baseZ = resolveWidgetZIndex(widget, widgetIndex >= 0 ? widgetIndex : 0);
          const isSelected = selectedWidgetId === widget.id;
          const hiddenInEditor = editable && !isWidgetVisible(widget);
          return (
            <div
              key={widget.id}
              className={`dashboard-grid-item${isSelected ? " selected" : ""}${hiddenInEditor ? " dashboard-grid-item--hidden" : ""}`}
              style={{
                left: rect.left,
                top: rect.top,
                width: rect.width,
                height: rect.height,
                zIndex: baseZ + (editable && isSelected ? SELECTED_Z_BOOST : 0),
              }}
              onMouseDown={(event) => {
                if (!editable) return;
                if (shouldCancelItemDrag(event.target as HTMLElement, nested)) return;
                startDrag(event, widget, "move");
              }}
              onClick={(event) => {
                if (!onSelectWidget || !editable) return;
                if (shouldCancelItemDrag(event.target as HTMLElement, nested)) return;
                onSelectWidget(widget.id);
              }}
            >
              {renderDashboardWidget({
                widget,
                refreshIntervalMs,
                editable,
                depth: subDashboardDepth,
              })}
              {editable && (
                <div
                  className="dashboard-grid-resize-handle"
                  title={t("grid.resize")}
                  onMouseDown={(event) => startDrag(event, widget, "resize")}
                />
              )}
            </div>
          );
        })}
      </div>
    </div>
  );
}
