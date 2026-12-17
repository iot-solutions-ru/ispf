import type { ImportColumnRule, ImportIssue, ParamSpec } from "./types";

export function formatNumber(value: number | null | undefined, digits = 0): string {
  if (value == null || !Number.isFinite(value)) return "—";
  return value.toLocaleString("en-US", {
    minimumFractionDigits: digits,
    maximumFractionDigits: digits,
  });
}

export function delta(value: number | null | undefined, base: number | null | undefined): number | null {
  if (value == null || base == null || !Number.isFinite(value) || !Number.isFinite(base)) return null;
  return value - base;
}

export function clampParam(spec: ParamSpec, value: number): number {
  let next = value;
  if (spec.min != null) next = Math.max(spec.min, next);
  if (spec.max != null) next = Math.min(spec.max, next);
  return next;
}

export function changedParams(specs: ParamSpec[], values: Record<string, number>, base: Record<string, number>): string[] {
  return specs
    .filter((spec) => {
      const value = values[spec.name];
      const origin = base[spec.name] ?? spec.default;
      return value != null && value !== origin;
    })
    .map((spec) => spec.name);
}

export function validateImportRows(
  rows: Record<string, string>[],
  rules: ImportColumnRule[],
): ImportIssue[] {
  const issues: ImportIssue[] = [];
  rows.forEach((row, index) => {
    for (const rule of rules) {
      const raw = row[rule.column];
      const missing = raw == null || String(raw).trim() === "";
      if (rule.required && missing) {
        issues.push({ row: index + 1, column: rule.column, message: "required" });
        continue;
      }
      if (missing || rule.type !== "number") continue;
      const value = Number(String(raw).replace(",", "."));
      if (!Number.isFinite(value)) {
        issues.push({ row: index + 1, column: rule.column, message: "not a number" });
        continue;
      }
      if (rule.min != null && value < rule.min) {
        issues.push({ row: index + 1, column: rule.column, message: "below min" });
      }
      if (rule.max != null && value > rule.max) {
        issues.push({ row: index + 1, column: rule.column, message: "above max" });
      }
    }
  });
  return issues;
}

/** Smallest trial that meets the target. Score is already in the caller's units. */
export function minimalSufficient<T extends { meetsTarget: boolean; score: number }>(trials: T[]): T | null {
  const ok = trials.filter((trial) => trial.meetsTarget);
  if (!ok.length) return null;
  return ok.reduce((best, trial) => (trial.score < best.score ? trial : best));
}
