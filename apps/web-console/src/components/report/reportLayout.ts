import type { ReportColumn } from "../../api/reports";

export const operations = ["count", "sum", "avg", "min", "max"] as const;
export type Operation = typeof operations[number];
export interface Rule {
  group: string;
  field: string;
  operation: Operation;
  decimals: number;
  label: string;
  totalLabel: string;
}

export function readLayout(text: string): { base: Record<string, unknown>; rule?: Rule } | null {
  try {
    const base = text.trim() ? JSON.parse(text) : {};
    if (!base || typeof base !== "object" || Array.isArray(base)) return null;
    const rule = base.ispfSummaryV1;
    if (rule !== undefined && (!rule || !operations.includes(rule.operation) ||
        !Number.isInteger(rule.decimals) || rule.decimals < 0 || rule.decimals > 6 ||
        ![rule.group, rule.field, rule.label, rule.totalLabel].every(value => typeof value === "string"))) return null;
    return { base, rule };
  } catch {
    return null;
  }
}

export function changeSummary(base: Record<string, unknown>, rule?: Rule) {
  return JSON.stringify({ ...base, ispfSummaryV1: rule });
}

export function validRule(rule: Rule, columns: ReportColumn[]) {
  const has = (field: string) => !!field && columns.some(column => column.field.trim() === field);
  return !!rule.label.trim() && !!rule.totalLabel.trim() && (!rule.group || has(rule.group)) &&
    (rule.operation === "count" || has(rule.field));
}
