import { afterEach, expect, test, vi } from "vitest";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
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
  invoke.mockResolvedValueOnce(ok("saved")).mockRejectedValue(new TypeError("Failed to fetch"));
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
