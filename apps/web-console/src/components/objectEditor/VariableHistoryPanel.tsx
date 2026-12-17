import { historyPlot } from "../../utils/analytics/historyPlot";
import { useOptionalUserTimeZone } from "../../context/useUserTimeZone";
import { useEffect, useMemo, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { Alert, Button, Segmented, Select, Space, Typography } from "antd";
import {
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import { downloadVariableHistoryExport, fetchPlatformInfo } from "../../api";
import { parquetExportOffered } from "./parquetExportOffered";
import { CHART_GRID_STROKE, CHART_TOOLTIP_STYLE } from "../../utils/analytics/chartTheme";
import {
  type HistoryRange,
  historyWindow,
  useVariableHistory,
} from "../../hooks/useVariableHistory";

interface VariableHistoryPanelProps {
  objectPath: string;
  variableName: string;
  /** Numeric schema fields available for history (from variable definition). */
  fields?: string[];
  signals?: { variable: string; field: string }[];
  refreshIntervalMs?: number;
}

export default function VariableHistoryPanel({
  objectPath,
  variableName,
  fields = ["value"],
  signals = [],
  refreshIntervalMs = 15_000,
}: VariableHistoryPanelProps) {
  const { t } = useTranslation("inspector");
  const rangeOptions: { id: HistoryRange; labelKey: string }[] = [
    { id: "1h", labelKey: "variables.historyPanel.range1h" },
    { id: "6h", labelKey: "variables.historyPanel.range6h" },
    { id: "24h", labelKey: "variables.historyPanel.range24h" },
    { id: "today", labelKey: "variables.historyPanel.rangeToday" },
    { id: "yesterday", labelKey: "variables.historyPanel.rangeYesterday" },
    { id: "7d", labelKey: "variables.historyPanel.range7d" },
    { id: "all", labelKey: "variables.historyPanel.rangeAll" },
  ];
  const [range, setRange] = useState<HistoryRange>("24h");
  const [field, setField] = useState(fields[0] ?? "value");
  const tz = useOptionalUserTimeZone();
  const [raw, setRaw] = useState(false);
  const [selection, setSelection] = useState<string>();
  const alternatives = signals.filter(signal => signal.variable !== variableName || signal.field !== field);
  const [exportError, setExportError] = useState<string | null>(null);
  const [exporting, setExporting] = useState<"csv" | "json" | "parquet" | null>(null);
  const platformInfo = useQuery({ queryKey: ["info"], queryFn: fetchPlatformInfo });
  const offerParquet = parquetExportOffered(platformInfo.data);

  useEffect(() => {
    if (!fields.includes(field)) {
      setField(fields[0] ?? "value");
    }
  }, [fields, field]);

  const { points, textSamples, stats, isLoading, isError, error, aggregated, bucket, isRecordSnapshot, refetch, isFetching } =
    useVariableHistory(
    objectPath,
    variableName,
    {
      field,
      bucket: raw ? null : undefined,
      range,
      limit: 1000,
      refreshIntervalMs,
    }
  );

  const signalKey = (signal: { variable: string; field: string }) => JSON.stringify([signal.variable, signal.field]);
  const comparison = aggregated ? alternatives.find(item => signalKey(item) === selection) : undefined;
  const second = useVariableHistory(objectPath, comparison?.variable ?? "", {
    field: comparison?.field, range, limit: 1000, refreshIntervalMs, enabled: Boolean(comparison),
  });
  useEffect(() => {
    if (!comparison && selection) setSelection(undefined);
  }, [comparison, selection]);
  const limited = points.length >= 1000 || Boolean(comparison && second.points.length >= 1000);
  const overlay = Boolean(comparison && !limited && !second.isError);
  const primary = useMemo(() => historyPlot(points, [], bucket), [points, bucket]);
  const plot = useMemo(() => overlay ? historyPlot(points, second.points, bucket) : primary,
    [points, second.points, bucket, primary, overlay]);
  const dots = (field: "value" | "comparison") => {
    const isolated = plot.some((row, i) =>
      row[field] != null && plot[i - 1]?.[field] == null && plot[i + 1]?.[field] == null);
    return plot.length < 80 || isolated ? { r: 2 } : false;
  };
  const ticks = useMemo(() => {
    const stride = Math.max(1, Math.ceil(plot.length / 10));
    return [...new Set(plot.filter((_, i) => i % stride === 0 || i === plot.length - 1).map(point => point.t))];
  }, [plot]);
  const gaps = primary.filter((point, index) => point.value === null && primary[index - 1]?.value !== null).length;
  const bad = points.filter(point => point.quality === "BAD").length;
  const uncertain = points.filter(point => point.quality === "UNCERTAIN" || point.quality === "UNCERT").length;
  const missingQuality = points.filter(point => !point.quality).length;
  const formatTime = (time: number) => tz?.formatDate(new Date(time).toISOString()) ?? new Date(time).toLocaleString();

  const exportHistory = async (format: "csv" | "json" | "parquet") => {
    setExportError(null);
    setExporting(format);
    try {
      await downloadVariableHistoryExport(objectPath, variableName, {
        format,
        field,
        ...historyWindow(range, tz?.timeZone),
        limit: 10_000,
      });
    } catch (err) {
      setExportError(String(err));
    } finally {
      setExporting(null);
    }
  };

  return (
    <div className="variable-history-panel">
      <div className="variable-history-toolbar">
        <div className="variable-history-stats">
          {isRecordSnapshot ? (
            textSamples.length > 0 ? (
              <span className="variable-history-range">
                {textSamples.length} {t("variables.historyPanel.snapshots")}
              </span>
            ) : (
              <Typography.Text type="secondary">{t("variables.historyPanel.noData")}</Typography.Text>
            )
          ) : stats.min != null ? (
            <>
              <span className="variable-history-latest">{stats.latest?.toFixed(2) ?? "—"}</span>
              {stats.min != null && stats.max != null && (
                <span className="variable-history-range">
                  min {stats.min.toFixed(2)} · max {stats.max.toFixed(2)}
                  {aggregated && bucket && (
                    <span className="variable-history-aggregate-hint"> · {t("trend.average")} / {bucket}</span>
                  )}
                </span>
              )}
            </>
          ) : (
            <Typography.Text type="secondary">{t("variables.historyPanel.noData")}</Typography.Text>
          )}
        </div>
        <div className="variable-history-controls">
          {fields.length > 1 && (
            <label className="variable-history-field-select">
              <span className="sr-only">{t("variables.historyPanel.field")}</span>
              <Select
                size="small"
                aria-label={t("variables.historyPanel.field")}
                value={field}
                onChange={setField}
                options={fields.map((item) => ({ label: item, value: item }))}
              />
            </label>
          )}
          <Segmented
            size="small"
            value={range}
            onChange={(value) => setRange(value as HistoryRange)}
            options={rangeOptions.map((option) => ({ label: t(option.labelKey), value: option.id }))}
          />
          <Space.Compact className="variable-history-export">
            <Button
              size="small"
              disabled={exporting != null}
              loading={exporting === "csv"}
              onClick={() => exportHistory("csv")}
            >
              CSV
            </Button>
            <Button
              size="small"
              disabled={exporting != null}
              loading={exporting === "json"}
              onClick={() => exportHistory("json")}
            >
              JSON
            </Button>
            {offerParquet && (
              <Button
                size="small"
                disabled={exporting != null}
                loading={exporting === "parquet"}
                onClick={() => exportHistory("parquet")}
              >
                Parquet
              </Button>
            )}
          </Space.Compact>
        </div>
      </div>

      <div className="history-tools">
        {!isRecordSnapshot && (
          <Segmented
            value={raw ? "raw" : "avg"}
            onChange={value => setRaw(value === "raw")}
            options={[
              { value: "avg", label: t("trend.average") },
              { value: "raw", label: t("trend.raw") },
            ]}
          />
        )}
        {aggregated && alternatives.length > 0 && (
          <Select
            allowClear
            showSearch={{ optionFilterProp: "label" }}
            className="history-compare"
            aria-label={t("trend.compare")}
            placeholder={t("trend.compare")}
            value={comparison ? signalKey(comparison) : null}
            onChange={value => setSelection(value ?? undefined)}
            options={alternatives.map(item => ({
              value: signalKey(item), label: `${item.variable} · ${item.field}`,
            }))}
          />
        )}
        <Button loading={isFetching || Boolean(comparison && second.isFetching)} onClick={() => {
          void refetch();
          if (comparison) void second.refetch();
        }}>{t("common:action.refresh")}</Button>
      </div>
      {!isRecordSnapshot && !isLoading && !isError && (
        <div className="history-quality" role="status">
          <span>{t("trend.count", { count: points.length })}</span>
          {gaps > 0 && <span>{t("trend.gaps", { count: gaps })}</span>}
          {!aggregated && bad > 0 && <span>{t("trend.bad", { count: bad })}</span>}
          {!aggregated && uncertain > 0 && <span>{t("trend.uncertain", { count: uncertain })}</span>}
          {!aggregated && missingQuality > 0 && <span>{t("trend.unknown", { count: missingQuality })}</span>}
          {limited && <span>{t("trend.limited")}</span>}
          {overlay && <span>{t("trend.exportSingle", { name: variableName, field })}</span>}
        </div>
      )}
      {comparison && limited && <Alert type="warning" showIcon title={t("trend.compareLimited")} />}
      {comparison && (second.isError || (!second.isLoading && !second.points.some(point => point.value != null))) && (
        <Alert type="warning" showIcon title={second.isError ? t("trend.compareError") : t("trend.compareEmpty")} />
      )}
      {exportError && <Alert type="error" title={exportError} showIcon className="variable-history-export-error" />}

      <div className={isRecordSnapshot ? "variable-history-snapshots" : "variable-history-chart"}>
        {isRecordSnapshot ? (
          isLoading && textSamples.length === 0 ? (
            <p className="hint">{t("variables.historyPanel.loading")}</p>
          ) : isError ? (
            <p className="hint error">{(error as Error).message}</p>
          ) : textSamples.length === 0 ? (
            <p className="hint">{t("variables.historyPanel.noData")}</p>
          ) : (
            <ul className="variable-history-snapshot-list">
              {textSamples.map((sample) => {
                let display = sample.text;
                try {
                  display = JSON.stringify(JSON.parse(sample.text), null, 2);
                } catch {
                  // keep raw text
                }
                return (
                  <li key={sample.ts} className="variable-history-snapshot-item">
                    <time className="variable-history-snapshot-time">{sample.time}</time>
                    <pre className="variable-history-snapshot-json">{display}</pre>
                  </li>
                );
              })}
            </ul>
          )
        ) : isLoading && points.length === 0 ? (
          <p className="hint">{t("variables.historyPanel.loading")}</p>
        ) : isError ? (
          <p className="hint error">{(error as Error).message}</p>
        ) : !plot.some(point => point.value != null || point.comparison != null) ? (
          <p className="hint">{t("variables.historyPanel.noData")}</p>
        ) : (
          <ResponsiveContainer width="100%" height="100%">
            <LineChart data={plot}>
              <CartesianGrid strokeDasharray="3 3" stroke={CHART_GRID_STROKE} />
              <XAxis
                dataKey="t"
                type="number"
                domain={["dataMin", "dataMax"]}
                ticks={ticks}
                tickFormatter={formatTime}
                tick={{ fontSize: 10 }}
                minTickGap={24}
                interval="preserveStartEnd"
              />
              <YAxis tick={{ fontSize: 10 }} width={48} domain={["auto", "auto"]} />
              <Tooltip labelFormatter={value => formatTime(Number(value))} contentStyle={{ ...CHART_TOOLTIP_STYLE, fontSize: "0.8rem" }} />
              <Line
                name={`${variableName} · ${field}`}
                type="linear"
                connectNulls={false}
                dataKey="value"
                stroke="var(--accent)"
                strokeWidth={2}
                dot={dots("value")}
                isAnimationActive={false}
              />
              {overlay && <Legend />}
              {overlay && comparison && (
                <Line type="linear" dataKey="comparison" name={`${comparison.variable} · ${comparison.field}`}
                  stroke="var(--warn)" strokeDasharray="6 3" strokeWidth={2}
                  dot={dots("comparison")} connectNulls={false} isAnimationActive={false} />
              )}
            </LineChart>
          </ResponsiveContainer>
        )}
      </div>
    </div>
  );
}
