import type { VariableDto } from "../../types";
import { readVariableSnapshot } from "./operatorOfflineCache";

type Batch = Record<string, VariableDto[]>;

export class PartialVariablesError extends Error {
  constructor(readonly data: Batch, readonly missingPaths: string[]) {
    super("Incomplete variable response: " + missingPaths.join(", "));
  }
}

/** A failed request stays failed in the query cache, even if some readings are available. */
export function variableFallback(paths: string[], error: Error | null) {
  if (error instanceof PartialVariablesError) {
    return { source: "partial", data: error.data, missingPaths: error.missingPaths, cachedAt: null };
  }
  const status = error && "status" in error ? Number(error.status) : undefined;
  const canRead = !error || error instanceof TypeError
    || (status !== undefined ? status >= 500 : /^HTTP 5\d\d\b/.test(error.message));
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
