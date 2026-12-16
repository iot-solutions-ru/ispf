import type { FlowDiagram, FlowStructuralBlock, SimFlowBlock, SimModelFlowSlice } from "./types.ts";

export function toSimModel(
  diagram: FlowDiagram,
  base: SimModelFlowSlice = { flow: [] },
): SimModelFlowSlice {
  const flow: SimFlowBlock[] = diagram.nodes.map((n) => {
    const raw = { ...n.raw };
    raw.id = n.id;
    raw.block = n.blockType;
    const edge = diagram.edges.find((e) => e.source === n.id);
    if (edge) {
      raw.next = edge.target;
    } else {
      delete raw.next;
    }
    return raw as SimFlowBlock;
  });
  const nodes: Record<string, { x: number; y: number }> = {};
  for (const n of diagram.nodes) {
    nodes[n.id] = { x: n.x, y: n.y };
  }
  return {
    ...base,
    flow,
    diagramJson: {
      ...(base.diagramJson ?? {}),
      nodes,
      viewport: diagram.viewport ?? base.diagramJson?.viewport,
    },
  };
}

export function extractFlowStructure(doc: SimModelFlowSlice): FlowStructuralBlock[] {
  return (doc.flow ?? []).map((b) => ({
    id: String(b.id),
    block: String(b.block),
    next: b.next != null ? String(b.next) : undefined,
  }));
}