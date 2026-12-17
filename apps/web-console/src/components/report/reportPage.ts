export const kinds = ["title", "note", "count", "line", "summary", "details"] as const;
export type Kind = typeof kinds[number];
export const tones = ["ink", "blue", "teal"] as const;
export const sizes = ["small", "normal", "large"] as const;
export const aligns = ["left", "center", "right"] as const;
export const blockLimit = 24;
export interface PageBlock {
  kind: Kind;
  text: string;
  tone: typeof tones[number];
  size: typeof sizes[number];
  align: typeof aligns[number];
}

export function block(kind: Kind, text = ""): PageBlock {
  return { kind, text, tone: "ink", size: "normal", align: "left" };
}

export function defaultPage() {
  return [block("title"), block("summary"), block("details")];
}

export function validPage(value: unknown): value is PageBlock[] {
  return Array.isArray(value) && value.length <= blockLimit &&
    value.every(b => b && kinds.includes(b.kind) && typeof b.text === "string" && b.text.length <= 2000 &&
      tones.includes(b.tone) && sizes.includes(b.size) && aligns.includes(b.align)) &&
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
