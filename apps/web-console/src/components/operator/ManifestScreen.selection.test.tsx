import { afterEach, expect, test, vi } from "vitest";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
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

const invoke = vi.mocked(bffInvoke);
const ok = (id: string, version = 1) => ({
  error_code: "OK", error_message: "", result: [{ order_id: id, version }],
});

function fixture() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } });
  return (id: string, appId = "demo") => (
    <QueryClientProvider client={client}>
      <ManifestScreen
        appId={appId}
        onStatus={vi.fn()}
        wireProfile="ispf-operator-v1"
        screen={{
          id, title: id,
          table: { selectable: true, objectPath: "root.test", functionName: "list_" + id },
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
});

test.each([["B", "demo"], ["A", "other"]])("switch to %s in %s requires a new selection", async (id, appId) => {
  invoke.mockResolvedValueOnce(ok("row-1")).mockResolvedValue(ok("row-1", 2));
  const show = fixture();
  const { rerender } = render(show("A"));
  fireEvent.click(await screen.findByText("row-1"));
  expect(screen.getByRole("button", { name: "Select" })).toBeEnabled();
  rerender(show(id, appId));
  await screen.findByText("2");
  expect(screen.getByRole("button", { name: "Select" })).toBeDisabled();
  fireEvent.click(screen.getByText("row-1"));
  fireEvent.click(screen.getByRole("button", { name: "Select" }));
  await waitFor(() => expect(invoke).toHaveBeenCalledWith(expect.objectContaining({
    functionName: "pick_" + id, input: expect.objectContaining({ rows: [{ id: "row-1" }] }),
  })));
});

test.each(["row-1", "row-2"])("refresh with changed or removed row invalidates selection (%s)", async next => {
  invoke.mockResolvedValueOnce(ok("row-1")).mockResolvedValue(ok(next, 2));
  render(fixture()("A"));
  fireEvent.click(await screen.findByText("row-1"));
  fireEvent.click(screen.getByText("manifest.refresh"));
  await screen.findByText("2");
  expect(screen.getByRole("status")).toHaveTextContent("manifest.rowChanged");
  expect(screen.getByRole("button", { name: "Select" })).toBeDisabled();
});
