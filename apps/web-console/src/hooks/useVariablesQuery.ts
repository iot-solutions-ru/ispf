import { useSyncExternalStore } from "react";
import { useQuery } from "@tanstack/react-query";
import { fetchVariables, fetchVariablesBatch } from "../api";
import {
  isObjectWebSocketConnected,
  subscribeObjectWebSocketConnection,
  useObjectPathsSubscription,
  useObjectVariableSubscriptions,
  type ObjectVariableInterest,
} from "./useObjectWebSocket";
import { variablesRefetchIntervalMs } from "./variablesQueryPolicy";
import { isOperatorMode } from "../utils/operator/isOperatorMode";
import { isVariableOutage, variableFallback } from "../utils/operator/variableFallback";
import { cacheVariables } from "../utils/operator/operatorOfflineCache";

async function loadVariablesWithOfflineCache(objectPath: string) {
  const data = await fetchVariables(objectPath);
  if (isOperatorMode()) cacheVariables(objectPath, data);
  return data;
}

async function loadVariablesBatchWithOfflineCache(objectPaths: string[]) {
  const data = await fetchVariablesBatch(objectPaths);
  if (isOperatorMode()) {
    for (const path of objectPaths) {
      if (Array.isArray(data[path])) cacheVariables(path, data[path]);
    }
  }
  return data;
}

export function useVariablesQuery(
  objectPath: string,
  refreshIntervalMs: number | false = 5000,
  enabled = true,
  /** When set, WS interest is limited to these variables; otherwise path-wide. */
  subscribeVariables?: string[] | null,
) {
  const wsConnected = useSyncExternalStore(
    subscribeObjectWebSocketConnection,
    isObjectWebSocketConnected,
    () => false,
  );

  const interestEnabled = enabled && Boolean(objectPath);
  const narrowed = Boolean(subscribeVariables && subscribeVariables.length > 0);
  useObjectVariableSubscriptions(
    interestEnabled && narrowed
      ? [{ path: objectPath, variables: subscribeVariables }]
      : [],
  );
  useObjectPathsSubscription(interestEnabled && !narrowed && objectPath ? [objectPath] : []);

  const operator = isOperatorMode();
  const query = useQuery({
    queryKey: ["variables", objectPath],
    queryFn: () => loadVariablesWithOfflineCache(objectPath),
    enabled: enabled && Boolean(objectPath),
    refetchInterval: variablesRefetchIntervalMs(refreshIntervalMs, wsConnected),
    retry: operator ? (count, error) => count < 2 && isVariableOutage(error) : 2,
    retryDelay: operator ? 200 : undefined,
  });
  if (operator && interestEnabled && (query.isError || query.isPaused)) {
    const fallback = variableFallback([objectPath], query.error);
    return { ...query, ...fallback, data: fallback.data[objectPath] };
  }
  return { ...query, source: "query", cachedAt: null, missingPaths: [] as string[] };
}

export function useVariablesBatchQuery(
  objectPaths: string[],
  refreshIntervalMs: number | false = 5000,
  enabled = true,
  /** Optional per-path variable lists. Missing path = path-wide interest. */
  variablesByPath?: Record<string, string[] | undefined> | null,
) {
  const wsConnected = useSyncExternalStore(
    subscribeObjectWebSocketConnection,
    isObjectWebSocketConnected,
    () => false,
  );
  const uniquePaths = [...new Set(objectPaths.filter(Boolean))];

  const interestEnabled = enabled && uniquePaths.length > 0;
  const interests: ObjectVariableInterest[] = interestEnabled
    ? uniquePaths.map((path) => {
        const variables = variablesByPath?.[path];
        if (variables && variables.length > 0) {
          return { path, variables };
        }
        return { path };
      })
    : [];
  useObjectVariableSubscriptions(interests);

  // A poll-less consumer (live WebSocket) must not reuse the 30s global cache:
  // unsubscribed gaps and remounts would otherwise stay frozen until the next frame.
  const alwaysFresh = refreshIntervalMs === false || isOperatorMode();
  const operator = isOperatorMode();
  const query = useQuery({
    queryKey: ["variables-batch", uniquePaths],
    queryFn: () => loadVariablesBatchWithOfflineCache(uniquePaths),
    enabled: interestEnabled,
    staleTime: alwaysFresh ? 0 : undefined,
    refetchOnMount: alwaysFresh ? "always" : true,
    refetchInterval: variablesRefetchIntervalMs(refreshIntervalMs, wsConnected),
    retry: operator ? (count, error) => count < 2 && isVariableOutage(error) : 2,
    retryDelay: operator ? 200 : undefined,
  });
  if (operator && interestEnabled && (query.isError || query.isPaused)) {
    const fallback = variableFallback(uniquePaths, query.error);
    return { ...query, ...fallback, data: fallback.source === "unavailable" ? undefined : fallback.data };
  }
  // A successful batch intentionally omits deleted and inaccessible paths.
  // Do not mix their older cached readings into a fresh, permission-filtered response.
  const missingPaths = operator && query.data
    ? uniquePaths.filter(path => !Array.isArray(query.data[path]))
    : [];
  return { ...query, source: missingPaths.length ? "partial" : "query", cachedAt: null, missingPaths };
}
