import type { ReactNode } from "react";
import { afterEach, expect, test, vi } from "vitest";
import { cleanup, render, renderHook, screen, waitFor } from "@testing-library/react";
import { onlineManager, QueryClient, QueryClientProvider } from "@tanstack/react-query";
import OperatorOfflineBanner from "../components/operator/OperatorOfflineBanner";
import { fetchVariablesBatch, fetchVariables } from "../api";
import { cacheVariables } from "../utils/operator/operatorOfflineCache";
import { useVariablesBatchQuery, useVariablesQuery } from "./useVariablesQuery";

vi.mock("react-i18next", () => ({ useTranslation: () => ({
  t: (key: string, args?: Record<string, string>) => key + " " + (args?.total ?? args?.paths ?? ""),
}) }));
vi.mock("antd", () => ({ Alert: ({ title }: { title: string }) => <div role="status">{title}</div> }));
vi.mock("../api", () => ({ fetchVariablesBatch: vi.fn(), fetchVariables: vi.fn() }));
vi.mock("../utils/operator/isOperatorMode", () => ({ isOperatorMode: () => true }));
vi.mock("./useObjectWebSocket", () => ({
  isObjectWebSocketConnected: () => false, subscribeObjectWebSocketConnection: () => () => {},
  useObjectPathsSubscription: () => {}, useObjectVariableSubscriptions: () => {},
}));

const a = "root.devices.a";
const b = "root.devices.b";
function fixture() {
  const client = new QueryClient({ defaultOptions: { queries: { gcTime: 0 } } });
  return ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={client}>{children}</QueryClientProvider>
  );
}

afterEach(() => {
  cleanup();
  onlineManager.setOnline(true);
  localStorage.clear();
});

test("partial fallback preserves the HTTP error, missing paths and reading time", async () => {
  cacheVariables(a, []);
  vi.mocked(fetchVariablesBatch).mockRejectedValue(new Error("HTTP 503"));
  const { result } = renderHook(() => useVariablesBatchQuery([a, b], false), { wrapper: fixture() });
  await waitFor(() => expect(result.current.status).toBe("error"));
  expect(result.current.source).toBe("cache");
  expect(result.current.error?.message).toBe("HTTP 503");
  expect(result.current.missingPaths).toEqual([b]);
  expect(result.current.cachedAt).toBeTruthy();
  expect(result.current.data).toEqual({ [a]: [] });
  expect(fetchVariablesBatch).toHaveBeenCalledTimes(3);
  vi.mocked(fetchVariablesBatch).mockResolvedValueOnce({ [a]: [], [b]: [] });
  await result.current.refetch();
  await waitFor(() => expect(result.current.isSuccess).toBe(true));
  expect(result.current.missingPaths).toEqual([]);
});

test("incomplete HTTP success is explicitly partial, without stale values for missing paths", async () => {
  cacheVariables(b, []);
  vi.mocked(fetchVariablesBatch).mockResolvedValueOnce({ [a]: [] });
  const { result } = renderHook(() => useVariablesBatchQuery([a, b], false), { wrapper: fixture() });
  await waitFor(() => expect(result.current.isSuccess).toBe(true));
  expect(result.current.source).toBe("partial");
  expect(result.current.missingPaths).toEqual([b]);
  expect(result.current.data).toEqual({ [a]: [] });
});

test.each([401, 403])("never use a saved value for a %s", async status => {
  cacheVariables(a, []);
  vi.mocked(fetchVariables).mockRejectedValueOnce(Object.assign(new Error("Denied"), { status }));
  const { result } = renderHook(() => useVariablesQuery(a, false), { wrapper: fixture() });
  await waitFor(() => expect(result.current.isError).toBe(true));
  expect(result.current.data).toBeUndefined();
  expect(result.current.source).toBe("unavailable");
});

test("a decoding error is distinct from a failed fetch", async () => {
  cacheVariables(a, []);
  vi.mocked(fetchVariables).mockRejectedValueOnce(new TypeError("Invalid data"));
  const { result } = renderHook(() => useVariablesQuery(a, false), { wrapper: fixture() });
  await waitFor(() => expect(result.current.isError).toBe(true));
  expect(result.current.source).toBe("unavailable");
});

test("a single failed fetch can render a stored reading", async () => {
  cacheVariables(a, []);
  vi.mocked(fetchVariables).mockRejectedValue(Object.assign(new Error("Failed to fetch"), { status: 0 }));
  const { result } = renderHook(() => useVariablesQuery(a, false), { wrapper: fixture() });
  await waitFor(() => expect(result.current.isError).toBe(true));
  expect(result.current.source).toBe("cache");
  expect(result.current.data).toEqual([]);
});

test("a paused operator dashboard shows dated cached data and a bounded list of unavailable paths", async () => {
  onlineManager.setOnline(false);
  cacheVariables(a, []);
  const paths = [a, b, "root.c", "root.d", "root.e", "root.f", "root.g", "root.h"];
  function Dashboard() {
    const query = useVariablesBatchQuery(paths, false);
    return <>
      <span>{query.fetchStatus + "/" + query.source}</span>
      <OperatorOfflineBanner visible={false} />
    </>;
  }
  render(<Dashboard />, { wrapper: fixture() });
  await screen.findByText("paused/cache");
  const banner = await screen.findByRole("status");
  expect(banner).toHaveTextContent("offline.readings");
  expect(banner).toHaveTextContent(b);
  expect(banner).toHaveTextContent("offline.morePaths 2");
  expect(banner).not.toHaveTextContent("root.h");
});
