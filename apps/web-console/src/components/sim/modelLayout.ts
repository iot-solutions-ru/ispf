// Match SimModelValidator. Keep model content opaque during layout operations.
export const BLOCK_PALETTE = [
  "Source", "Sink", "Enter", "Exit", "Queue", "Delay", "Hold", "Gate", "Wait", "Signal",
  "Seize", "Release", "Service", "ResourcePool", "ResourceTask", "Calendar", "Shift",
  "SelectOutput", "Split", "Combine", "Match", "Batch", "Unbatch", "Assembler",
  "Store", "Retrieve", "Inventory", "Event", "Timeout", "Schedule",
  "TimeMeasureStart", "TimeMeasureEnd", "Statistics", "Custom",
  "MoveTo", "Transporter"
];

type Point = { x: number; y: number };
type Block = Record<string, unknown> & { id: string; block: string };
export type SimModelFlowSlice = {
  flow: Block[];
  diagramJson?: Record<string, unknown> & { nodes?: Record<string, Point> };
  [key: string]: unknown;
};

export function nextBlockId(kind: string, ids: string[]) {
  const taken = new Set(ids);
  let number = 1;
  while (taken.has(kind + number)) number++;
  return kind + number;
}

export function fromSimModel(model: SimModelFlowSlice) {
  const nodes = model.flow.map((raw, i) => {
    const saved = model.diagramJson?.nodes?.[raw.id];
    return {
      raw: raw as Record<string, unknown>, id: raw.id, blockType: raw.block,
      x: saved && Number.isFinite(saved.x) ? saved.x : 70 + 150 * (i % 4),
      y: saved && Number.isFinite(saved.y) ? saved.y : 50 + 95 * Math.floor(i / 4),
    };
  });
  const ids = new Set(nodes.map(n => n.id));
  const edges: Array<{ source: string; target: string; id: string }> = [];
  let serial = 0;
  for (const block of model.flow) {
    const pending = [block.next];
    while (pending.length) {
      const item = pending.pop();
      if (typeof item === "string" && ids.has(item)) {
        let id: string;
        do { id = "route-" + serial++; } while (ids.has(id));
        edges.push({ source: block.id, target: item, id });
      } else if (item && typeof item === "object") {
        for (const value of Object.values(item)) pending.push(value);
      }
    }
  }
  return { nodes, edges };
}

export function toSimModel(layout: ReturnType<typeof fromSimModel>, original: SimModelFlowSlice): SimModelFlowSlice {
  const previous = original.diagramJson?.nodes;
  const positions = Object.fromEntries(layout.nodes.map(({ id, x, y }) => [id, { ...previous?.[id], x, y }]));
  return {
    ...original,
    flow: layout.nodes.map(({ raw, id, blockType }) => ({ ...raw, id, block: blockType })),
    diagramJson: { ...original.diagramJson, nodes: { ...previous, ...positions } },
  };
}
