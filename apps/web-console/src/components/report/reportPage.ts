import type { ReportSummary } from "../../api/reports";

export const kinds = ["title", "note", "count", "line", "chart", "summary", "details"] as const;
export type Kind = typeof kinds[number];
export const tones = ["ink", "blue", "teal"] as const;
export const sizes = ["small", "normal", "large"] as const;
export const aligns = ["left", "center", "right"] as const;
export const blockLimit = 24;
export interface PageBlock {
  kind: Kind;
  limit?: "5" | "10" | "15";
  text: string;
  tone: typeof tones[number];
  size: typeof sizes[number];
  align: typeof aligns[number];
}

export function block(kind: Kind, text = ""): PageBlock {
  return { kind, text, ...(kind === "chart" ? { limit: "10" as const } : {}), tone: "ink", size: "normal", align: "left" };
}

export function defaultPage() {
  return [block("title"), block("summary"), block("details")];
}

export function validPage(value: unknown): value is PageBlock[] {
  return Array.isArray(value) && value.length <= blockLimit &&
    value.every(b => b && kinds.includes(b.kind) && typeof b.text === "string" && b.text.length <= 2000 &&
      (b.kind !== "chart" || ["5", "10", "15"].includes(b.limit)) &&
      tones.includes(b.tone) && sizes.includes(b.size) && aligns.includes(b.align)) &&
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
