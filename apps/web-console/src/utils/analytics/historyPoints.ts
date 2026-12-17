import type { VariableHistorySample } from "../../api/objectsCore";
import type { TrendPoint } from "../../hooks/useTrendSeries";
import { isPlottableTelemetryQuality } from "./telemetryQuality";

export function historyPoints(samples: VariableHistorySample[], format: (ts: string) => string): TrendPoint[] {
  return samples.flatMap(({ ts, value, quality }) => {
    const t = Date.parse(ts);
    if (!Number.isFinite(t)) return [];
    const valid = isPlottableTelemetryQuality(quality);
    if (valid && (value == null || !Number.isFinite(value))) return [];
    return [{ t, time: format(ts), value: valid ? value : null, quality: quality ?? undefined }];
  });
}
