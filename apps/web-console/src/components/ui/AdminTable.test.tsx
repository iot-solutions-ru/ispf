import { afterEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import AdminTable from "./AdminTable";

vi.mock("react-i18next", () => ({
  useTranslation: () => ({ i18n: { language: "en" }, t: (key: string) => key }),
}));

const storageKey = "ispf.table.hidden.test";
const view = (
  <AdminTable
    label="Tasks"
    preferenceKey="test"
    rowKey="id"
    rows={[{ id: "Alpha", value: 10 }, { id: "Beta", value: 2 }]}
    columns={[
      { title: "ID", key: "id", dataIndex: "id" },
      { title: "Number", key: "value", dataIndex: "value", sorter: (a, b) => a.value - b.value },
      { title: "", key: "actions", render: () => <button>Edit</button> },
    ]}
    searchText={item => item.id}
    empty="Empty"
  />
);

afterEach(() => {
  cleanup();
  localStorage.removeItem(storageKey);
});

describe("AdminTable", () => {
  it("sorts numbers and keeps a way back from an empty search", () => {
    render(view);
    fireEvent.click(screen.getByText("Number"));
    expect(screen.getAllByRole("row")[1].textContent).toContain("Beta");
    const search = screen.getByRole("textbox");
    fireEvent.change(search, { target: { value: "  BEta " } });
    expect(screen.queryByText("Alpha")).toBeNull();
    expect(screen.getByText("Beta")).toBeTruthy();
    fireEvent.change(search, { target: { value: "missing" } });
    fireEvent.click(screen.getByText("table.clear"));
    expect(screen.getByText("Alpha")).toBeTruthy();
  });

  it("restores column choices without hiding identifiers or actions", async () => {
    localStorage.setItem(storageKey, '["id","actions","value"]');
    render(view);
    expect(screen.queryByText("Number")).toBeNull();
    expect(screen.getByText("ID")).toBeTruthy();
    expect(screen.getAllByText("Edit")).toHaveLength(2);
    fireEvent.click(screen.getByText("table.columns"));
    fireEvent.click(await screen.findByText("table.reset"));
    expect(localStorage.getItem(storageKey)).toBe("[]");
    expect(screen.getByText("10")).toBeTruthy();
  });
});
