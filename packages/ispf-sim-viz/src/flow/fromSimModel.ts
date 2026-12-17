import type { FlowDiagram, FlowDiagramEdge, FlowDiagramNode, SimModelFlowSlice } from "./types";

const GRID_X = 140;
const GRID_Y = 90;

/** Collect string edge targets from a block `next` without coercing arrays/objects. */
export function nextTargets(next: unknown): string[] {
  if (typeof next === "string" && next) {
    return [next];
  }
  if (Array.isArray(next)) {
    return next.filter((x): x is string => typeof x === "string" && x.length > 0);
  }
  return [];
}

export function fromSimModel(doc: SimModelFlowSlice): FlowDiagram {
  const flow = doc.flow ?? [];
  const layout = doc.diagramJson?.nodes ?? {};
  const nodes: FlowDiagramNode[] = flow.map((b, i) => {
    const pos = layout[b.id];
    const col = i % 4;
    const row = Math.floor(i / 4);
    return {
      id: b.id,
      blockType: String(b.block),
      x: pos?.x ?? 40 + col * GRID_X,
      y: pos?.y ?? 40 + row * GRID_Y,
      raw: { ...b },
    };
  });
  const nodeIds = new Set(nodes.map((n) => n.id));
  const edges: FlowDiagramEdge[] = [];
  const seenEdgeIds = new Set<string>();
  for (const b of flow) {
    for (const next of nextTargets(b.next)) {
      if (!nodeIds.has(next)) {
        continue; // dangling next — skip so cytoscape cy.add cannot throw
      }
      const id = `${b.id}->${next}`;
      if (seenEdgeIds.has(id)) {
        continue; // duplicate next targets share one edge id
      }
      seenEdgeIds.add(id);
      edges.push({ id, source: b.id, target: next });
    }
  }
  return { nodes, edges, viewport: doc.diagramJson?.viewport };
}
