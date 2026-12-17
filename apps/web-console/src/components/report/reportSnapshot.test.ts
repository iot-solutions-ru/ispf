import { describe, expect, it } from "vitest";
import { reportSnapshot } from "./reportSnapshot";

describe("report snapshot", () => {
  const input = {
    title: "Sales <May>", receivedAt: 123, summary: "2 of 5", warning: "Limited",
    fields: ["value", "code"], labels: { code: "A & B" },
    rows: [{ value: 0, code: "<img src=x>", hidden: "secret" }, { value: false, code: null }],
  };

  it("shows a single heading with or without a custom title block", async () => {
    const style = { tone: "ink", size: "normal", align: "left", text: "" } as const;
    const page = [{ ...style, kind: "summary" }, { ...style, kind: "details" }] as const;
    const fallback = await reportSnapshot({ ...input, page: [...page] }).blob.text();
    expect(fallback).toContain("<h1>Sales &lt;May&gt;</h1>");
    const custom = await reportSnapshot({ ...input, page: [{ ...style, kind: "title", text: "Custom" }, ...page] }).blob.text();
    expect(custom.match(/<h1>.*?<\/h1>/g)).toEqual(["<h1>Custom</h1>"]);
  });

  it("uses only displayed columns and treats all values as text", async () => {
    const { blob, filename } = reportSnapshot(input);
    expect(filename).toBe("report-1970-01-01T00-00-00.123Z.html");
    const html = await blob.text();
    expect(html).toContain("Sales &lt;May&gt;");
    expect(html).toContain("A &amp; B");
    expect(html).toContain("2 of 5");
    expect(html).toContain("<strong>Limited</strong>");
    expect(html).toContain("<td>0</td><td>&lt;img src=x&gt;</td>");
    expect(html).toContain("<td>false</td><td>—</td>");
    expect(html).not.toContain("secret");
  });

  it("includes the last page and handles empty results", async () => {
    const rows = Array.from({ length: 101 }, (_, value) => ({ value }));
    expect(await reportSnapshot({ ...input, rows }).blob.text()).toContain("<td>100</td>");
    expect(await reportSnapshot({ ...input, rows: [] }).blob.text()).toContain("<tbody></tbody>");
  });
});
