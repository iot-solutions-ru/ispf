import type { FlowStructuralBlock } from "./types";

export type StructuralDiff = {
  missingInB: FlowStructuralBlock[];
  missingInA: FlowStructuralBlock[];
  changed: { id: string; a: FlowStructuralBlock; b: FlowStructuralBlock }[];
};

export function flowStructuralDiff(a: FlowStructuralBlock[], b: FlowStructuralBlock[]): StructuralDiff {
  const byIdA = new Map(a.map((x) => [x.id, x]));
  const byIdB = new Map(b.map((x) => [x.id, x]));
  const missingInB: FlowStructuralBlock[] = [];
  const missingInA: FlowStructuralBlock[] = [];
  const changed: StructuralDiff["changed"] = [];

  for (const row of a) {
    const other = byIdB.get(row.id);
    if (!other) {
      missingInB.push(row);
      continue;
    }
    if (row.block !== other.block || normNext(row.next) !== normNext(other.next)) {
      changed.push({ id: row.id, a: row, b: other });
    }
  }
  for (const row of b) {
    if (!byIdA.has(row.id)) {
      missingInA.push(row);
    }
  }
  return { missingInB, missingInA, changed };
}

function normNext(next: unknown): string | undefined {
  if (next == null || next === "") {
    return undefined;
  }
  if (typeof next === "string") {
    return next;
  }
  return JSON.stringify(next);
}

export function isEmptyStructuralDiff(d: StructuralDiff): boolean {
  return d.missingInA.length === 0 && d.missingInB.length === 0 && d.changed.length === 0;
}
