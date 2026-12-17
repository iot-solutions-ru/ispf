import { expect, it } from "vitest";
import { block, defaultPage, moveBlock, validPage } from "./reportPage";
import { reportSnapshot } from "./reportSnapshot";

it("keeps a single detail table and summary slot and limits arbitrary blocks", () => {
  const page = defaultPage();
  expect(validPage(page)).toBe(true);
  expect(validPage(page.slice(0, 2))).toBe(false);
  expect(validPage([...page, block("summary")])).toBe(false);
  expect(validPage([...page, block("note", "a".repeat(2001))])).toBe(false);
  expect(validPage([...page, ...Array(22).fill(block("line"))])).toBe(false);
  expect(validPage([...page, { ...block("count"), align: "custom" }])).toBe(false);
  expect(moveBlock(page, 0, 2).map(b => b.kind)).toEqual(["summary", "details", "title"]);
  expect(moveBlock(page, 0, -1)).toBe(page);
});

it("prints blocks in the configured order with escaped content and the filtered count", async () => {
  const page = [...defaultPage(), block("note", "<img>"), block("count", "Rows")];
  const html = await reportSnapshot({ page, title: "Test", receivedAt: 12, summary: "1 of 3", warning: "",
    fields: ["code"], labels: {}, rows: [{ code: "A" }] }).blob.text();
  expect(html).toContain("&lt;img&gt;");
  expect(html).not.toContain("<img>");
  expect(html.indexOf("<td>A</td>")).toBeLessThan(html.indexOf("&lt;img&gt;"));
  expect(html).toContain("Rows 1");
  expect(html.match(/<h1>/g)).toHaveLength(1);
});
