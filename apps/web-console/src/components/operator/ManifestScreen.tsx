import { useCallback, useMemo, useState } from "react";
import { useTranslation } from "react-i18next";
import { useMutation, useQuery } from "@tanstack/react-query";
import { assertBffOk, bffInvoke, toBffInput } from "../../api/bff";
import { downloadReportExport, runReport } from "../../api/reports";
import type { ReportExportFormat } from "../../api/reports";
import ReportExportControls from "../report/ReportExportControls";
import { invokeInputFromAction, validateActionInput } from "../../api/manifestInput";
import { isActionVisible } from "../../api/manifestVisibility";
import { resolveManifestScreenKind, selectionKeyForTable } from "../../types/operatorManifest";
import type { OperatorManifestScreen } from "../../types/operatorManifest";
import BffDataTable from "./BffDataTable";
import ManifestActionForm from "./ManifestActionForm";
import ManifestChartPanel from "./ManifestChartPanel";
import ManifestEmbeddedDashboard from "./ManifestEmbeddedDashboard";
import ManifestMapPanel from "./ManifestMapPanel";
import {
  cacheManifestScreenSnapshot,
  readCachedManifestScreenSnapshot,
  screenSupportsOfflineCache,
} from "../../utils/operator/operatorOfflineCache";
import { ScreenTransportError } from "../../api/screenTransport";
import { useOperatorConnectivity } from "../../hooks/useOperatorConnectivity";
import { formatUserDateTime } from "../../utils/ui/formatDateTime";
import { required } from "../../utils/required";

interface ManifestScreenProps {
  screen: OperatorManifestScreen;
  wireProfile: string;
  appId: string;
  onStatus: (message: string | null) => void;
}

export default function ManifestScreen(props: ManifestScreenProps) {
  const { appId, wireProfile, screen } = props;
  // Reset the form and any pending selection synchronously, including matching row IDs in another app.
  const identity = JSON.stringify([appId, wireProfile, screen.id, screen.table]);
  return <ScreenContent key={identity} {...props} />;
}

function ScreenContent({ screen, wireProfile, appId, onStatus }: ManifestScreenProps) {
  const { t } = useTranslation(["operator", "common"]);
  const selectionKey = selectionKeyForTable(screen.table);
  const [selection, setSelection] = useState<Record<string, unknown> | null>(null);

  const { offline } = useOperatorConnectivity();
  const signature = JSON.stringify([
    wireProfile, screen.table?.objectPath, screen.table?.functionName, screen.table?.input,
    screen.report?.reportId, screen.report?.parameters,
  ]);
  const offlineCacheEnabled = screenSupportsOfflineCache(screen);

  const tableQuery = useQuery({
    queryKey: ["bff-table", appId, wireProfile, screen.id, screen.table?.objectPath, screen.table?.functionName, screen.table?.input],
    enabled: Boolean(screen.table),
    refetchInterval: screen.table?.refreshIntervalMs,
    retry: false,
    staleTime: 0,
    queryFn: async () => {
      const table = required(screen.table, "screen.table");
      const wire = await bffInvoke<Array<Record<string, unknown>> | Record<string, unknown>>({
        objectPath: table.objectPath,
        functionName: table.functionName,
        input: toBffInput(table.input),
        wireProfile,
      });
      const result = assertBffOk(wire);
      const payload = Array.isArray(result)
        ? { rows: result, labels: wire.result_field_labels }
        : { rows: [result as Record<string, unknown>], labels: wire.result_field_labels };
      if (offlineCacheEnabled) {
        cacheManifestScreenSnapshot(appId, screen.id, {
          signature,
          kind: "table",
          rows: payload.rows,
          labels: payload.labels,
        });
      }
      return payload;
    },
  });

  const reportQuery = useQuery({
    queryKey: ["app-report", appId, screen.report?.reportId, screen.report?.parameters],
    enabled: Boolean(screen.report),
    refetchInterval: screen.report?.refreshIntervalMs,
    retry: false,
    staleTime: 0,
    queryFn: async () => {
      const report = required(screen.report, "screen.report");
      const result = await runReport(appId, report.reportId, report.parameters);
      const labels = Object.fromEntries(result.columns.map((col) => [col.field, col.label]));
      const payload = { rows: result.rows, labels, truncated: result.truncated };
      if (offlineCacheEnabled) {
        cacheManifestScreenSnapshot(appId, screen.id, {
          signature,
          kind: "report",
          rows: payload.rows,
          labels: payload.labels,
          truncated: payload.truncated,
        });
      }
      return payload;
    },
  });

  // React Query preserves equal rows by reference. A removed or modified row, even
  // one with the same ID, must be chosen again before its fields can be submitted.
  const selectedRow = selection && tableQuery.data?.rows.includes(selection) ? selection : null;
  const selectedKey = selectedRow ? String(selectedRow[selectionKey] ?? "") : null;

  const [exportBusy, setExportBusy] = useState(false);
  const source = screen.table ? tableQuery : reportQuery;
  const unavailable = offline || source.isPaused || source.isError;
  const readOnly = offline || (Boolean(screen.table || screen.report)
    && (unavailable || !source.isSuccess));
  // Never substitute a saved success for a business, permission or parsing error.
  const canUseSnapshot = offlineCacheEnabled && unavailable
    && (!source.error || source.error instanceof ScreenTransportError);
  const saved = useMemo(() => {
    const snapshot = canUseSnapshot ? readCachedManifestScreenSnapshot(appId, screen.id) : null;
    return snapshot?.payload?.signature === signature ? snapshot : null;
  }, [canUseSnapshot, appId, screen.id, signature]);
  const table = unavailable ? (saved?.payload.kind === "table" ? saved.payload : null) : tableQuery.data;
  const report = unavailable ? (saved?.payload.kind === "report" ? saved.payload : null) : reportQuery.data;

  const exportReport = useCallback(
    async (format: ReportExportFormat) => {
      if (!screen.report) {
        return;
      }
      setExportBusy(true);
      try {
        const params = Object.fromEntries(
          Object.entries(screen.report.parameters ?? {}).map(([key, value]) => [key, String(value)])
        );
        await downloadReportExport(appId, screen.report.reportId, format, params);
        onStatus(t("manifest.exported", { format: format.toUpperCase() }));
      } catch (error) {
        onStatus(String(error));
      } finally {
        setExportBusy(false);
      }
    },
    [appId, onStatus, screen.report, t]
  );

  const actionMutation = useMutation({
    networkMode: "always",
    mutationFn: async ({ actionId, formValues }: { actionId: string; formValues: Record<string, unknown> }) => {
      if (readOnly || !navigator.onLine) {
        throw new Error(t("offline.readOnly"));
      }
      const action = screen.actions?.find((item) => item.id === actionId);
      if (!action) {
        throw new Error(`Unknown action: ${actionId}`);
      }
      const validationError = validateActionInput(action, formValues, selectedRow);
      if (validationError) {
        throw new Error(validationError);
      }
      const wire = await bffInvoke({
        objectPath: action.objectPath,
        functionName: action.functionName,
        input: invokeInputFromAction(action, formValues, selectedRow),
        wireProfile,
      });
      return { action, result: assertBffOk(wire) };
    },
    onSuccess: ({ action }) => {
      onStatus(action.successMessage ?? t("manifest.actionDone", { label: action.label }));
      if (!screen.table) return;
      tableQuery.refetch();
      setSelection(null);
    },
    onError: (error) => onStatus(String(error)),
  });

  const runSimpleAction = useCallback(
    (actionId: string) => {
      const action = screen.actions?.find((item) => item.id === actionId);
      if (!action) {
        return;
      }
      const validationError = validateActionInput(action, {}, selectedRow);
      if (validationError) {
        onStatus(validationError);
        return;
      }
      actionMutation.mutate({ actionId, formValues: {} });
    },
    [actionMutation, onStatus, screen.actions, selectedRow]
  );

  const simpleActions = useMemo(
    () => screen.actions?.filter((action) => !action.fields || action.fields.length === 0) ?? [],
    [screen.actions]
  );

  const formActions = useMemo(
    () => screen.actions?.filter((action) => action.fields && action.fields.length > 0) ?? [],
    [screen.actions]
  );

  const selectable = Boolean(screen.table?.selectable);
  const screenKind = resolveManifestScreenKind(screen);

  return (
    <section className="op-panel">
      <h2 className="op-panel-title">{screen.title}</h2>
      {screen.description && <p className="op-muted">{screen.description}</p>}

      {(simpleActions.length > 0 || screenKind === "table" || screenKind === "report") && (
        <div className="op-toolbar">
          {simpleActions.map((action) => {
            const disabled =
              readOnly || actionMutation.isPending ||
              (action.requiresSelection && !selectedRow) ||
              !isActionVisible(action, selectedRow);
            return (
              <button
                key={action.id}
                type="button"
                className="btn primary"
                disabled={Boolean(disabled)}
                onClick={() => runSimpleAction(action.id)}
              >
                {action.label}
              </button>
            );
          })}
          {screenKind === "table" && screen.table && (
            <button type="button" className="btn" onClick={() => tableQuery.refetch()}>
              {t("manifest.refresh")}
            </button>
          )}
          {screenKind === "report" && screen.report && (
            <>
              <button type="button" className="btn" onClick={() => reportQuery.refetch()}>
                {t("manifest.refresh")}
              </button>
              <ReportExportControls busy={exportBusy || readOnly} onExport={exportReport} />
            </>
          )}
        </div>
      )}

      {formActions.map((action) => (
        <ManifestActionForm
          key={action.id}
          action={action}
          wireProfile={wireProfile}
          selectedRow={selectedRow}
          disabled={readOnly || actionMutation.isPending}
          onSubmit={(actionId, formValues) => actionMutation.mutate({ actionId, formValues })}
        />
      ))}

      {selectable && (
        <p className="op-muted">
          {selectedRow
            ? t("manifest.rowSelected", {
                value: String(selectedRow.order_number ?? selectedRow[selectionKey] ?? t("common:empty.dash")),
              })
            : selection && tableQuery.isSuccess
              ? <span role="status">{t("manifest.rowChanged")}</span>
              : t("manifest.selectRow")}
        </p>
      )}

      {unavailable && (screen.table || screen.report) && (offline || saved || !source.error) && (
        <div role="status" className="op-alert op-alert-info"
          data-testid={offline ? "operator-offline-banner" : undefined}>
          {offline && <strong>{t("offline.badge")} </strong>}
          {saved
            ? t("offline.screenSnapshot", { time: formatUserDateTime(saved.cachedAt) })
            : t("offline.readOnly")}
        </div>
      )}
      {tableQuery.error && screenKind === "table" && (
        <div className="op-alert op-alert-error">{String(tableQuery.error)}</div>
      )}
      {reportQuery.error && screenKind === "report" && (
        <div className="op-alert op-alert-error">{String(reportQuery.error)}</div>
      )}
      {screenKind === "report" && report?.truncated && (
        <div className="op-alert op-alert-info">{t("manifest.reportTruncated")}</div>
      )}
      {screenKind === "table" && table && (
        <BffDataTable
          rows={table.rows}
          labels={table.labels}
          emptyMessage={screen.table?.emptyMessage}
          selectable={selectable && !readOnly}
          selectionKey={selectionKey}
          selectedKey={selectedKey}
          onSelect={setSelection}
        />
      )}

      {screenKind === "report" && report && (
        <BffDataTable
          rows={report.rows}
          labels={report.labels}
          emptyMessage={screen.report?.emptyMessage}
        />
      )}

      {screenKind === "dashboard" && screen.dashboard && (
        <ManifestEmbeddedDashboard config={screen.dashboard} />
      )}

      {screenKind === "chart" && screen.chart && (
        <ManifestChartPanel
          screen={screen}
          chart={screen.chart}
          refreshIntervalMs={screen.chart.refreshIntervalMs}
        />
      )}

      {screenKind === "map" && screen.map && (
        <ManifestMapPanel
          screen={screen}
          map={screen.map}
          refreshIntervalMs={screen.map.refreshIntervalMs}
        />
      )}

      {screenKind === "empty" && (
        <div className="op-alert op-alert-info">{t("manifest.emptyScreen")}</div>
      )}
    </section>
  );
}
