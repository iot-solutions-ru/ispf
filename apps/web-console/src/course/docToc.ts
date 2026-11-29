export type DocTocItem = {
  id: string;
  level: 1 | 2 | 3;
  text: string;
};

/** Stable id from heading text for in-page anchors. */
export function headingId(text: string, used: Set<string>): string {
  const base = text
    .toLowerCase()
    .replace(/[^\p{L}\p{N}]+/gu, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 64) || "section";
  let id = base;
  let n = 2;
  while (used.has(id)) {
    id = `${base}-${n}`;
    n += 1;
  }
  used.add(id);
  return id;
}

export function extractDocToc(markdown: string): DocTocItem[] {
  const items: DocTocItem[] = [];
  const used = new Set<string>();
  let inFence = false;
  for (const line of markdown.replace(/\r\n/g, "\n").split("\n")) {
    const trimmed = line.trim();
    if (trimmed.startsWith("```")) {
      inFence = !inFence;
      continue;
    }
    if (inFence) {
      continue;
    }
    const match = /^(#{1,3})\s+(.+)$/.exec(trimmed);
    if (!match) {
      continue;
    }
    const text = match[2].trim();
    items.push({
      id: headingId(text, used),
      level: Math.min(3, match[1].length) as 1 | 2 | 3,
      text,
    });
  }
  return items;
}
