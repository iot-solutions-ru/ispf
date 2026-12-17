export type ParamSpec = {
  name: string;
  group: string;
  label: string;
  unit?: string;
  min?: number;
  max?: number;
  step?: number;
  default: number;
};

export type KpiSpec = {
  id: string;
  label: string;
  unit?: string;
  value: number | null;
  base?: number | null;
  digits?: number;
  /** When true, a lower value is the better direction for the delta colour. */
  lowerIsBetter?: boolean;
};

export type SeriesPoint = { t: number; y: number };
export type NamedSeries = { id: string; label: string; points: SeriesPoint[]; color?: string };

export type GanttBar = { lane: string; label: string; start: number; end: number; kind?: string };
export type GanttLane = { id: string; label: string };

export type UnitRow = {
  id: string;
  pool: string;
  model?: string;
  type?: string;
  shift?: string;
  crew?: string;
  attachments?: string[];
  attachmentCapacity?: number;
  utilisation?: number;
  motorHours?: number;
  busy?: boolean;
  x?: number;
  y?: number;
};

export type OccupancyRow = { id: string; label: string; level: number; capacity: number; unit?: string };

export type CompareRow = {
  metric: string;
  unit?: string;
  values: { scenarioId: string; value: number | null; low?: number | null; high?: number | null }[];
  lowerIsBetter?: boolean;
};

export type OptimisationTrial = {
  id: string;
  label: string;
  params: Record<string, number>;
  score: number;
  target: number;
  meetsTarget: boolean;
};

export type ImportColumnRule = {
  column: string;
  type?: "string" | "number";
  required?: boolean;
  min?: number;
  max?: number;
};

export type ImportIssue = { row: number; column: string; message: string };

export type SceneNode = {
  id: string;
  label: string;
  x: number;
  y: number;
  kind?: string;
  status?: "ok" | "warn" | "alarm" | "idle";
};
export type SceneLink = { from: string; to: string; label?: string };
export type SceneZone = { id: string; label: string; x: number; y: number; w: number; h: number };

export type Pose = { id: string | number; x: number; y: number; z?: number; kind?: string };
