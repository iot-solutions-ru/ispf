/** sim-model-v1 flow block (subset used by diagram round-trip). */
export type SimFlowBlock = {
  id: string;
  block: string;
  /** May be a string id, string[], or a branching object — never coerce on drag. */
  next?: unknown;
  [key: string]: unknown;
};

export type SimModelFlowSlice = {
  format?: string;
  id?: string;
  flow: SimFlowBlock[];
  diagramJson?: DiagramJson;
};

export type DiagramNodeLayout = { x: number; y: number };

export type DiagramJson = {
  nodes?: Record<string, DiagramNodeLayout>;
  viewport?: { zoom?: number; panX?: number; panY?: number };
};

export type FlowDiagramNode = {
  id: string;
  blockType: string;
  x: number;
  y: number;
  raw: Record<string, unknown>;
};

export type FlowDiagramEdge = {
  id: string;
  source: string;
  target: string;
};

export type FlowDiagram = {
  nodes: FlowDiagramNode[];
  edges: FlowDiagramEdge[];
  viewport?: DiagramJson["viewport"];
};

export type FlowStructuralBlock = {
  id: string;
  block: string;
  next?: unknown;
};
