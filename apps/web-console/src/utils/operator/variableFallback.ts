import type { VariableDto } from "../../types";
import { readVariableSnapshot } from "./operatorOfflineCache";

type Batch = Record<string, VariableDto[]>;

export function isVariableOutage(error: Error) {
  if ("status" in error) return error.status === 0 || Number(error.status) >= 500;
  return /^HTTP 5\d\d\b/.test(error.message);
}

/** A failed request stays failed in the query cache, even if some readings are available. */
export function variableFallback(paths: string[], error: Error | null) {
  const canRead = !error || isVariableOutage(error);
  const data: Batch = {};
  const missingPaths: string[] = [];
  let cachedAt: string | null = null;
  for (const path of paths) {
    const snapshot = canRead ? readVariableSnapshot(path) : null;
    if (!snapshot || !Array.isArray(snapshot.payload)) {
      missingPaths.push(path);
      continue;
    }
    data[path] = snapshot.payload;
    if (!cachedAt || snapshot.cachedAt < cachedAt) cachedAt = snapshot.cachedAt;
  }
  return { source: cachedAt ? "cache" : "unavailable", data, missingPaths, cachedAt };
}
