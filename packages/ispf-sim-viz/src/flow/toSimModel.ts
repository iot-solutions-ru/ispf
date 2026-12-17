import type { FlowDiagram, FlowStructuralBlock, SimFlowBlock, SimModelFlowSlice } from "./types";

/**
 * Rebuild sim-model flow + diagramJson from a diagram.
 *
 * Layout drag only updates coordinates in `diagramJson`. Block fields such as
 * `next` (including arrays / branching objects) are taken from each node's
 * `raw` snapshot — never rewritten from the first outgoing edge.
 */
export function toSimModel(
  diagram: FlowDiagram,
  base: SimModelFlowSlice = { flow: [] },
): SimModelFlowSlice {
  const flow: SimFlowBlock[] = diagram.nodes.map((n) => {
    const raw = { ...n.raw };
    raw.id = n.id;
    raw.block = n.blockType;
    // Preserve raw.next (string, array, or other branching). Edges are a view only.
    if ("next" in n.raw) {
      raw.next = n.raw.next;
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
    next: b.next,
  }));
}
