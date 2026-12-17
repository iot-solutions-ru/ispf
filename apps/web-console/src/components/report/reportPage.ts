import type { ReportSummary } from "../../api/reports";

export const kinds = ["title", "note", "count", "line", "chart", "trend", "kpi", "break", "summary", "details"] as const;
export type Kind = typeof kinds[number];
export const tones = ["ink", "blue", "teal"] as const;
export const sizes = ["small", "normal", "large"] as const;
export const aligns = ["left", "center", "right"] as const;
export const blockLimit = 24;
export interface PageBlock {
  kind: Kind;
  axis?: "time" | "order";
  metric?: "total" | "rows" | "min" | "max";
  condition?: "above" | "below";
  threshold?: string;
  field?: string;
  limit?: "5" | "10" | "15";
  text: string;
  tone: typeof tones[number];
  size: typeof sizes[number];
  align: typeof aligns[number];
}

export function block(kind: Kind, text = ""): PageBlock {
  return { kind, text, ...(kind === "trend" ? { axis: "time" as const } : {}),
    ...(kind === "kpi" ? { metric: "total" as const } : {}), ...(kind === "chart" ? { limit: "10" as const } : {}), tone: "ink", size: "normal", align: "left" };
}

export function defaultPage() {
  return [block("title"), block("summary"), block("details")];
}

export function validPage(value: unknown, editing = false): value is PageBlock[] {
  return Array.isArray(value) && value.length <= blockLimit &&
    value.every(b => b && kinds.includes(b.kind) && typeof b.text === "string" && b.text.length <= 2000 &&
      (b.kind !== "chart" || ["5", "10", "15"].includes(b.limit)) &&
      (b.kind !== "trend" || ["time", "order"].includes(b.axis)) &&
      (b.kind !== "kpi" || ["total", "rows", "min", "max"].includes(b.metric)) &&
      (b.condition === undefined || (["kpi", "details"].includes(b.kind) &&
        ["above", "below"].includes(b.condition) && typeof b.threshold === "string" &&
        (editing || (b.threshold.length <= 40 && /^-?\d+(?:\.\d+)?$/.test(b.threshold))) &&
        (b.kind !== "details" || (typeof b.field === "string" && !!b.field.trim())))) &&
      tones.includes(b.tone) && sizes.includes(b.size) && aligns.includes(b.align)) &&
    value.filter(b => b.kind === "trend").length <= 1 &&
    value.filter(b => b.kind === "chart").length <= 1 &&
    value.filter(b => b.kind === "details").length === 1 && value.filter(b => b.kind === "summary").length === 1;
}

export function fixed(kind: Kind) {
  return kind === "summary" || kind === "details";
}

export function moveBlock(page: PageBlock[], from: number, to: number) {
  if (!page[from] || !page[to] || from === to) return page;
  const next = [...page];
  next.splice(from, 1);
  next.splice(to, 0, page[from]);
  return next;
}

export function pageClass(b: PageBlock) {
  return "rp-block rp-" + b.kind + " rp-" + b.tone + " rp-" + b.size + " rp-" + b.align;
}

export function chartData(block: PageBlock, summary?: ReportSummary) {
  if (!summary?.rows.length) return null;
  const rows = summary.rows.slice(0, Number(block.limit ?? 10));
  const values = rows.map(row => Number.isFinite(Number(row.value)) ? Number(row.value) : 0);
  const min = Math.min(0, ...values);
  const max = Math.max(0, ...values);
  const scale = Math.max(-min, max) || 1;
  const range = max / scale - min / scale || 1;
  const zero = -min / scale / range * 100;
  const suffix = rows.length < summary.rows.length ? " · " + rows.length + "/" + summary.rows.length : "";
  return {
    title: (block.text.trim() ? block.text : summary.label) + suffix, zero,
    bars: rows.map((row, i) => {
      const length = values[i] / scale / range * 100;
      return { ...row, left: zero + Math.min(0, length), width: Math.abs(length) };
    }),
  };
}

// Compare decimal text without rounding the coefficient or expanding powers of ten.
function decimal(value: unknown) {
  if (typeof value !== "string" && typeof value !== "number") return null;
  const match = /^([+-]?)(\d+)(?:\.(\d+))?(?:[Ee]([+-]?\d+))?$/.exec(String(value));
  if (!match) return null;
  const fraction = match[3] ?? "";
  const scale = fraction.length - Number(match[4] ?? 0);
  if (!Number.isInteger(scale) || scale < -2147483648 || scale > 2147483647) return null;
  const digits = (match[2] + fraction).replace(/^0+/, "");
  let end = digits.length;
  while (end && digits[end - 1] === "0") end--;
  return { sign: !end ? 0 : match[1] === "-" ? -1 : 1, power: digits.length - scale, digits: digits.slice(0, end) };
}

function compareDecimal(a: NonNullable<ReturnType<typeof decimal>>, b: NonNullable<ReturnType<typeof decimal>>) {
  if (a.sign !== b.sign) return a.sign - b.sign;
  const order = a.power - b.power || (a.digits === b.digits ? 0 : a.digits > b.digits ? 1 : -1);
  return order * a.sign;
}

export function highlighted(b: PageBlock | undefined, value: unknown, field?: string) {
  if (!b?.condition || (b.kind === "details" && field !== b.field)) return false;
  const number = decimal(value), threshold = decimal(b.threshold);
  if (!number || !threshold) return false;
  const order = compareDecimal(number, threshold);
  return b.condition === "above" ? order > 0 : order < 0;
}

export function kpiData(b: PageBlock, count: number, summary?: ReportSummary) {
  if (b.metric === "rows") return { label: b.text, value: String(count) };
  if (!summary) return null;
  let value = summary.total;
  if (b.metric !== "total") {
    value = "—";
    let best: ReturnType<typeof decimal> = null;
    for (const row of summary.rows) {
      const current = decimal(row.value);
      if (!current) continue;
      const order = best ? compareDecimal(current, best) : 0;
      if (!best || (b.metric === "max" ? order > 0 : order < 0)) {
        best = current;
        value = row.value;
      }
    }
  }
  return { label: b.text.trim() ? b.text : summary.label, value };
}

function timestamp(group: string) {
  if (/^-?\d{1,15}$/.test(group)) return Number(group);
  if (!/^\d{4}-\d\d-\d\d(?:[T ](?:[01]\d|2[0-3]):\d\d(?::\d\d(?:\.\d{1,9})?)?(?:Z|[+-]\d\d:\d\d)?)?$/.test(group)) return NaN;
  const iso = group.replace(" ", "T");
  const date = new Date(iso.slice(0, 10));
  if (!Number.isFinite(+date) || date.toISOString().slice(0, 10) !== iso.slice(0, 10)) return NaN;
  return Date.parse(iso.length === 10 || /(?:Z|[+-]\d\d:\d\d)$/.test(iso) ? iso : iso + "Z");
}

export function trendData(b: PageBlock, summary?: ReportSummary) {
  if (!summary?.rows.length) return null;
  const all = summary.rows.map((row, i) => ({ ...row, time: b.axis === "time" ? timestamp(row.group) : i }));
  if (all.some(p => !Number.isFinite(p.time))) return null;
  if (b.axis === "time") all.sort((a, z) => a.time - z.time);
  const rows = all.slice(-120);
  const values = rows.map(p => Number(p.value)).filter(Number.isFinite);
  if (!values.length) return null;
  const min = Math.min(...values), max = Math.max(...values);
  const scale = Math.max(Math.abs(min), Math.abs(max)) || 1;
  const first = rows[0], last = rows[rows.length - 1];
  const points = rows.map(p => {
    const n = Number(p.value);
    const x = first.time === last.time ? 350 : 100 + 500 * (p.time - first.time) / (last.time - first.time);
    const y = min === max ? 90 : 20 + 140 * (max / scale - n / scale) / (max / scale - min / scale);
    return Number.isFinite(n) ? { ...p, x, y } : null;
  });
  const title = (b.text.trim() ? b.text : summary.label) + (all.length > 120 ? " · 120/" + all.length : "");
  return { title, points, first: first.group, last: last.group, min, max };
}
