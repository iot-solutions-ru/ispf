import { historyPoints } from "../utils/analytics/historyPlot";
import { useMemo } from "react";
import { useQuery } from "@tanstack/react-query";
import { fetchVariableHistory, fetchVariableHistoryAggregate } from "../api";
import type { VariableHistoryAggregateResponse, VariableHistoryResponse } from "../api";
import type { TrendPoint } from "./useTrendSeries";
import { useOptionalUserTimeZone } from "../context/useUserTimeZone";
import { RECORD_SNAPSHOT_FIELD } from "../utils/object/variableHistoryFields";

export { RECORD_SNAPSHOT_FIELD };

export type HistoryRange = "1h" | "6h" | "24h" | "7d" | "today" | "yesterday" | "all";

export type CalendarHistoryRange = "today" | "yesterday";

type VariableHistoryQueryData = VariableHistoryResponse | VariableHistoryAggregateResponse;

function isAggregateResponse(
  data: VariableHistoryQueryData
): data is VariableHistoryAggregateResponse {
  return "buckets" in data;
}

export function isCalendarHistoryRange(range: HistoryRange): range is CalendarHistoryRange {
  return range === "today" || range === "yesterday";
}

const RANGE_MS: Record<Exclude<HistoryRange, "all" | CalendarHistoryRange>, number> = {
  "1h": 60 * 60 * 1000,
  "6h": 6 * 60 * 60 * 1000,
  "24h": 24 * 60 * 60 * 1000,
  "7d": 7 * 24 * 60 * 60 * 1000,
};

export function historyRangeFrom(range: HistoryRange): string | undefined {
  if (range === "all" || isCalendarHistoryRange(range)) {
    return undefined;
  }
  return new Date(Date.now() - RANGE_MS[range]).toISOString();
}

/** Server-side bucket aligned with default historian rollup granules (5m, 1h, 8h). */
export function historyBucketForRange(range: HistoryRange): string {
  return historyBucketForRangeChart(range);
}

/** Bucket sizes for chart min/max band (always uses aggregate API). */
export function historyBucketForRangeChart(range: HistoryRange): string {
  switch (range) {
    case "1h":
    case "6h":
    case "today":
      return "5m";
    case "24h":
    case "yesterday":
    case "7d":
      return "1h";
    case "all":
      return "8h";
  }
}

export function historyWindow(range: HistoryRange, timeZone?: string) {
  if (isCalendarHistoryRange(range)) return { calendarRange: range, timeZone: timeZone ?? "UTC" };
  if (range === "all") return {};
  const now = Date.now();
  return { from: new Date(now - RANGE_MS[range]).toISOString(), to: new Date(now).toISOString() };
}

export function useVariableHistory(
  objectPath: string,
  variableName: string,
  options?: {
    field?: string;
    range?: HistoryRange;
    limit?: number;
    enabled?: boolean;
    refreshIntervalMs?: number;
    /** Override auto bucket; `null` forces raw samples. */
    bucket?: string | null;
  }
) {
  const field = options?.field ?? "value";
  const range = options?.range ?? "24h";
  const limit = options?.limit ?? 500;
  const enabled = options?.enabled !== false && Boolean(objectPath && variableName);
  const tz = useOptionalUserTimeZone();
  const formatDate = tz?.formatDate;
  const isRecordSnapshot = field === RECORD_SNAPSHOT_FIELD;
  const bucket =
    isRecordSnapshot
      ? null
      : options?.bucket !== undefined
        ? options.bucket
        : historyBucketForRange(range);
  const aggregated = bucket != null;

  const query = useQuery<VariableHistoryQueryData>({
    queryKey: [
      "variable-history",
      objectPath,
      variableName,
      field,
      range,
      limit,
      bucket,
      tz?.timeZone,
    ],
    queryFn: (): Promise<VariableHistoryQueryData> => {
      // Compute window inside queryFn so refetchInterval advances the sliding range.
      const windowOptions = historyWindow(range, tz?.timeZone);
      if (aggregated && bucket) {
        return fetchVariableHistoryAggregate(objectPath, variableName, {
          field,
          bucket,
          limit,
          ...windowOptions,
        });
      }
      return fetchVariableHistory(objectPath, variableName, {
        field,
        limit,
        ...windowOptions,
      });
    },
    enabled,
    staleTime: options?.refreshIntervalMs ?? 30_000,
    refetchInterval: options?.refreshIntervalMs,
  });

  const points = useMemo(() => {
    if (!query.data) {
      return [] as TrendPoint[];
    }
    return historyPoints(isAggregateResponse(query.data)
      ? query.data.buckets.map(item => ({ ts: item.ts, value: item.count > 0 ? item.avg : null, text: null }))
      : query.data.samples, formatDate);
  }, [query.data, formatDate]);

  const textSamples = useMemo(() => {
    if (!query.data || isAggregateResponse(query.data) || isRecordSnapshot === false) {
      return [] as { ts: string; text: string; time: string }[];
    }
    return query.data.samples
      .filter((sample) => sample.text != null && sample.text.length > 0 && Number.isFinite(Date.parse(sample.ts)))
      .map((sample) => {
        const t = Date.parse(sample.ts);
        const date = new Date(t);
        return {
          ts: sample.ts,
          text: sample.text as string,
          time: formatDate ? formatDate(sample.ts) : date.toLocaleString(),
        };
      });
  }, [query.data, formatDate, isRecordSnapshot]);

  const stats = useMemo(() => {
    if (!query.data) {
      return { min: null, max: null, latest: null };
    }
    if (isAggregateResponse(query.data) && query.data.buckets.length > 0) {
      const buckets = query.data.buckets.filter(item => item.count > 0 && Number.isFinite(Date.parse(item.ts)));
      const mins = buckets
        .map((item) => item.min)
        .filter((value): value is number => value != null && Number.isFinite(value));
      const maxs = buckets
        .map((item) => item.max)
        .filter((value): value is number => value != null && Number.isFinite(value));
      const avgs = buckets
        .map((item) => item.avg)
        .filter((value): value is number => value != null && Number.isFinite(value));
      if (avgs.length === 0) {
        return { min: null, max: null, latest: null };
      }
      return {
        min: mins.length ? Math.min(...mins) : null,
        max: maxs.length ? Math.max(...maxs) : null,
        latest: points.at(-1)?.value ?? null,
      };
    }
    if (points.length === 0) {
      return { min: null, max: null, latest: null };
    }
    const values = points
      .map((point) => point.value)
      .filter((value): value is number => value != null && Number.isFinite(value));
    if (values.length === 0) {
      return { min: null, max: null, latest: null };
    }
    return {
      min: Math.min(...values),
      max: Math.max(...values),
      latest: points.at(-1)?.value ?? null,
    };
  }, [points, query.data]);

  return {
    ...query,
    points,
    textSamples,
    stats,
    field,
    range,
    aggregated,
    bucket,
    isRecordSnapshot,
  };
}
