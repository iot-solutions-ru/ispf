import { afterEach, expect, test, vi } from "vitest";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { ScreenTransportError, screenResponse } from "../../api/screenTransport";
import { runReport } from "../../api/reports";
import { bffInvoke } from "../../api/bff";
import ManifestScreen from "./ManifestScreen";

vi.mock("../../api/bff", async importOriginal => ({
  ...await importOriginal<typeof import("../../api/bff")>(),
  bffInvoke: vi.fn(),
}));
vi.mock("./ManifestEmbeddedDashboard", () => ({ default: () => null }));
vi.mock("./ManifestChartPanel", () => ({ default: () => null }));
vi.mock("./ManifestMapPanel", () => ({ default: () => null }));
vi.mock("react-i18next", () => ({ useTranslation: () => ({ t: (s: string) => s }) }));

vi.mock("../../api/reports", () => ({ runReport: vi.fn() }));
const invoke = vi.mocked(bffInvoke);
const ok = (id: string, version = 1) => ({
  error_code: "OK", error_message: "", result: [{ order_id: id, version }],
});

function fixture() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } });
  return (id: string, filter = "A") => (
    <QueryClientProvider client={client}>
      <ManifestScreen
        appId="demo"
        onStatus={vi.fn()}
        wireProfile="ispf-operator-v1"
        screen={{
          id, title: id,
          ...(id === "report"
            ? { report: { reportId: "prices", parameters: { filter } } }
            : { table: { selectable: true, objectPath: "root.test", functionName: "list", input: { filter } } }),
          actions: [{
            id: "pick", label: "Select", objectPath: "root.test", functionName: "pick_" + id,
            requiresSelection: true,
            fields: [{ name: "id", type: "STRING", hidden: true, bindFromSelection: "order_id" }],
          }],
        }}
      />
    </QueryClientProvider>
  );
}

afterEach(() => {
  cleanup();
  localStorage.clear();
  invoke.mockReset();
  vi.mocked(runReport).mockReset();
});

test("a BFF error stays visible and disables submission after a successful read", async () => {
  invoke.mockResolvedValueOnce(ok("saved")).mockResolvedValue({
    error_code: "INVALID", error_message: "business failure", result: [],
  });
  render(fixture()("table"));
  fireEvent.click(await screen.findByText("saved"));
  fireEvent.click(screen.getByText("manifest.refresh"));
  await screen.findByText(/business failure/);
  expect(screen.queryByText("saved")).toBeNull();
  expect(screen.getByRole("button", { name: "Select" })).toBeDisabled();
});

test("network failure shows a dated snapshot for the same inputs only", async () => {
  invoke.mockResolvedValueOnce(ok("saved")).mockRejectedValue(new ScreenTransportError("Failed to fetch"));
  const view = render(fixture()("table"));
  await screen.findByText("saved");
  view.unmount();
  const cached = render(fixture()("table"));
  await screen.findByText(/Failed to fetch/);
  expect(screen.getByRole("status")).toHaveTextContent("offline.screenSnapshot");
  expect(screen.getByText("saved")).toBeVisible();
  cached.unmount();
  render(fixture()("table", "B"));
  await screen.findByText(/Failed to fetch/);
  expect(screen.queryByText("saved")).toBeNull();
});

test("a report permission failure cannot reuse the previous report", async () => {
  vi.mocked(runReport).mockResolvedValueOnce({
    reportId: "prices", title: "Prices", columns: [], rows: [{ item: "saved" }], rowCount: 1, truncated: false,
  }).mockRejectedValue(new Error("Forbidden"));
  render(fixture()("report"));
  await screen.findByText("saved");
  fireEvent.click(screen.getByText("manifest.refresh"));
  await screen.findByText(/Forbidden/);
  await waitFor(() => expect(screen.queryByText("saved")).toBeNull());
});

test("a background refresh keeps actions available", async () => {
  invoke.mockResolvedValueOnce(ok("saved")).mockImplementation(() => new Promise(() => {}));
  render(fixture()("table"));
  fireEvent.click(await screen.findByText("saved"));
  fireEvent.click(screen.getByText("manifest.refresh"));
  await waitFor(() => expect(invoke).toHaveBeenCalledTimes(2));
  expect(screen.getByRole("button", { name: "Select" })).toBeEnabled();
});

test("an unavailable report gateway can use a saved report, malformed data cannot", async () => {
  vi.mocked(runReport).mockResolvedValueOnce({
    reportId: "prices", title: "Prices", columns: [], rows: [{ item: "saved" }], rowCount: 1, truncated: false,
  }).mockRejectedValueOnce(new ScreenTransportError("HTTP 503"))
    .mockRejectedValue(new TypeError("Invalid columns"));
  render(fixture()("report"));
  await screen.findByText("saved");
  fireEvent.click(screen.getByText("manifest.refresh"));
  await screen.findByText(/HTTP 503/);
  expect(screen.getByText("saved")).toBeVisible();
  fireEvent.click(screen.getByText("manifest.refresh"));
  await screen.findByText(/Invalid columns/);
  expect(screen.queryByText("saved")).toBeNull();
});

test("legacy snapshots with no request identity are ignored", async () => {
  localStorage.setItem("ispf:op-offline:screen:demo:table", JSON.stringify({
    cachedAt: new Date().toISOString(), payload: { kind: "table", rows: [{ order_id: "old" }] },
  }));
  invoke.mockRejectedValue(new ScreenTransportError("offline now"));
  render(fixture()("table"));
  await screen.findByText(/offline now/);
  expect(screen.queryByText("old")).toBeNull();
});

test("only network failures and gateway outages are classified at the transport boundary", async () => {
  for (const status of [502, 503, 504]) {
    await expect(screenResponse(Promise.resolve(new Response(null, { status }))))
      .rejects.toBeInstanceOf(ScreenTransportError);
  }
  await expect(screenResponse(Promise.reject(new TypeError("network"))))
    .rejects.toBeInstanceOf(ScreenTransportError);
  const denied = new Response(null, { status: 403 });
  await expect(screenResponse(Promise.resolve(denied))).resolves.toBe(denied);
});

test("an offline transition still shows a banner without a usable snapshot", async () => {
  invoke.mockRejectedValue(new Error("Denied"));
  render(fixture()("table"));
  await screen.findByText(/Denied/);
  fireEvent(window, new Event("offline"));
  expect(screen.getByTestId("operator-offline-banner")).toHaveTextContent("offline.readOnly");
  fireEvent(window, new Event("online"));
  expect(screen.queryByTestId("operator-offline-banner")).toBeNull();
});
