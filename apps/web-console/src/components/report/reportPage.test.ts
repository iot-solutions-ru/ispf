import { expect, it } from "vitest";
import { block, chartData, highlighted, kpiData, trendData, defaultPage, moveBlock, validPage } from "./reportPage";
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

it("charts only the selected groups, scales around zero and keeps escaped labels", async () => {
  const b = { ...block("chart", "<heading>"), limit: "5" as const };
  const page = [b, ...defaultPage()];
  expect(validPage(page)).toBe(true);
  expect(validPage([...page, b])).toBe(false);
  expect(validPage([{ ...b, limit: "8" }, ...defaultPage()])).toBe(false);
  expect(chartData(b)).toBeNull();
  const totals = { label: "Power", totalLabel: "Total", groupLabel: "Stations", total: "420", decimals: 0,
    rows: ["-10", "30", "—", "0", "0", "400"].map(value => ({ group: "<site>", value })) };
  const chart = chartData(b, totals)!;
  expect(chart.title).toBe("<heading> · 5/6");
  expect(chart.zero).toBeCloseTo(25);
  expect(chart.bars[0].left).toBe(0);
  expect(chart.bars[1].width).toBeCloseTo(75);
  expect(chart.bars[2].width).toBe(0);
  const html = await reportSnapshot({ page, totals, title: "Test", receivedAt: 12, summary: "", warning: "",
    fields: [], labels: {}, rows: [] }).blob.text();
  expect(html).toContain("&lt;heading&gt; · 5/6");
  expect(html).not.toContain("<site>");
  expect(html.match(/<svg/g)).toHaveLength(5);
});

it("plots elapsed time, keeps gaps and distinguishes threshold equality from an alert", async () => {
  const totals = { label: "MW", totalLabel: "Total", groupLabel: "Time", total: "5", decimals: 0,
    rows: [{ group: "2026-01-01 04:00", value: "7" }, { group: "2026-01-01T01:00Z", value: "—" },
      { group: "2026-01-01T00:00Z", value: "-2" }] };
  const b = block("trend", "<trend>");
  const plot = trendData(b, totals)!;
  expect(plot.points.map(p => p?.x)).toEqual([100, undefined, 600]);
  expect(plot.points[0]?.y).toBe(160);
  expect(trendData(b, { ...totals, rows: [{ group: "not time", value: "1" }] })).toBeNull();
  const card = { ...block("kpi"), metric: "max" as const, condition: "above" as const, threshold: "6" };
  expect(kpiData(card, 2, totals)?.value).toBe("7");
  expect(highlighted(card, 6)).toBe(false);
  expect(highlighted(card, "7")).toBe(true);
  const detail = { ...block("details"), field: "n", condition: "below" as const, threshold: "0" };
  expect(highlighted(detail, -1, "other")).toBe(false);
  expect(highlighted(detail, null, "n")).toBe(false);
  const page = [card, b, block("summary"), block("break"), detail];
  expect(validPage(page)).toBe(true);
  expect(validPage([...page, b])).toBe(false);
  expect(validPage([{ ...card, threshold: "NaN" }, ...defaultPage()])).toBe(false);
  const html = await reportSnapshot({ page, totals, title: "Test", receivedAt: 12, summary: "", warning: "",
    fields: ["n"], labels: {}, rows: [{ n: -2 }] }).blob.text();
  expect(html).toContain("&lt;trend&gt;");
  expect(html).toContain('class="rp-alert">-2');
  expect(html).toContain("break-after:page");
  expect(html).not.toContain('stroke-width="2"');
});

it("compares exact signed decimal indicators and thresholds beyond double precision", () => {
  const b = { ...block("kpi"), metric: "max" as const, condition: "above" as const, threshold: "9007199254740992" };
  const totals = { label: "MW", totalLabel: "Total", groupLabel: "Time", total: "0", decimals: 6,
    rows: ["9007199254740992", "9007199254740993", "-0.200000", "-0.200001"].map(value => ({ group: value, value })) };
  expect(kpiData(b, 4, totals)?.value).toBe("9007199254740993");
  expect(kpiData({ ...b, metric: "min" }, 4, totals)?.value).toBe("-0.200001");
  expect(highlighted(b, "9007199254740992.000001")).toBe(true);
  expect(highlighted(b, "9.007199254740992E15")).toBe(false);
  expect(highlighted({ ...b, threshold: "-0.20" }, "-0.199999999999999999")).toBe(true);
  expect(highlighted({ ...b, threshold: "-0.0" }, "0e-20")).toBe(false);
  expect(highlighted(b, "1e1000")).toBe(true);
});
