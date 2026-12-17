import { expect, it } from "vitest";
import { coalesceTrendPoints, appendCoalescedTrendPoint } from "./chartSampling";
import { historyPoints } from "./historyPoints";

it("keeps the BAD gap and excludes its reading from numeric statistics after reload", () => {
  const rows = ["GOOD", "BAD", "GOOD"].map((quality, i) => ({
    quality, ts: new Date(i * 1000).toISOString(), value: [10, 999, 12][i], text: null,
  }));
  const points = historyPoints(rows, (ts) => ts);
  expect(points.map((point) => point.value)).toEqual([10, null, 12]);
  expect(coalesceTrendPoints(points, 5000)).toEqual(points);
  expect(points.reduce<typeof points>((acc, p) => appendCoalescedTrendPoint(acc, p, 5000, 10), [])).toEqual(points);
  expect(points[1]).toMatchObject({ t: 1000, quality: "BAD" });
  expect(historyPoints([{ ...rows[1], value: null }], String)[0].value).toBeNull();
});
