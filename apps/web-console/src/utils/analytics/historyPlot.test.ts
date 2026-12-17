import { expect, it } from "vitest";
import { historyPlot, historyPoints } from "./historyPlot";
import { historyWindow } from "../../hooks/useVariableHistory";

it("orders samples, preserves zero and uncertain values, and leaves bad readings empty", () => {
  const points = historyPoints([
    { ts: "2026-03-01T04:00Z", value: 42, quality: " bad ", text: null },
    { ts: "2026-03-01T01:00Z", value: 0, quality: "uncertain", text: null },
    { ts: "invalid", value: 2, text: null },
    { ts: "2026-03-01T02:00Z", value: null, text: null },
  ]);
  expect(points.map(p => p.value)).toEqual([0, null, null]);
  expect(points[0].quality).toBe("UNCERTAIN");
  expect(historyPlot(points, [], null)).toEqual(points);
});

it("aligns averages by timestamp and breaks both lines across missing buckets", () => {
  const point = (minutes: number) => ({ t: minutes * 60000, time: "", value: minutes });
  const result = historyPlot([point(0), point(20)], [point(5), point(20)], "5m");
  expect(result.map(p => [p.value, p.comparison])).toEqual([
    [0, null], [null, 5], [null, null], [20, 20],
  ]);
});

it("preserves calendar semantics and uses exact sliding durations", () => {
  expect(historyWindow("today", "Europe/Berlin")).toEqual({ calendarRange: "today", timeZone: "Europe/Berlin" });
  expect(historyWindow("yesterday")).toEqual({ calendarRange: "yesterday", timeZone: "UTC" });
  expect(historyWindow("all")).toEqual({});
  const { from, to } = historyWindow("24h");
  expect(Date.parse(to ?? "") - Date.parse(from ?? "")).toBe(86400000);
});
