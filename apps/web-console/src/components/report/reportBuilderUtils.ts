import type { ReportColumn } from "../../api/reports";

export type ReportKind = "sql" | "tree-variables";

export function isTreeVariablesReport(reportType?: string): boolean {
  return reportType?.trim() === "tree-variables";
}

export function parseParametersText(text: string): string[] {
  return text
    .split(/[\n,]/)
    .map((item) => item.trim())
    .filter(Boolean);
}

export function parseColumnsJson(text: string): ReportColumn[] {
  const parsed = JSON.parse(text) as ReportColumn[];
  if (!Array.isArray(parsed)) {
    throw new Error("columns must be a JSON array");
  }
  return parsed.map(normalizeColumn);
}

export function normalizeColumn(col: ReportColumn): ReportColumn {
  return {
    field: String(col.field ?? "").trim(),
    label: String(col.label ?? "").trim(),
  };
}

export function validateParameters(names: string[]): string | null {
  const seen = new Set<string>();
  for (const name of names) {
    if (!name) {
      return "error.paramEmpty";
    }
    if (!/^[a-zA-Z_][a-zA-Z0-9_]*$/.test(name)) {
      return `error.paramInvalid:${name}`;
    }
    if (seen.has(name)) {
      return `error.paramDuplicate:${name}`;
    }
    seen.add(name);
  }
  return null;
}

export function validateColumns(columns: ReportColumn[]): string | null {
  if (columns.length === 0) {
    return "error.columnsEmpty";
  }
  const seen = new Set<string>();
  for (const col of columns) {
    if (!col.field) {
      return "error.columnFieldRequired";
    }
    if (!col.label) {
      return `error.columnLabelRequired:${col.field}`;
    }
    if (seen.has(col.field)) {
      return `error.columnFieldDuplicate:${col.field}`;
    }
    seen.add(col.field);
  }
  return null;
}

export function buildDefaultParameters(
  parameters: string[],
  values: Record<string, string>,
  previous?: Record<string, unknown>
): Record<string, unknown> {
  const result: Record<string, unknown> = {};
  for (const name of parameters) {
    const raw = values[name];
    if (previous?.[name] != null && String(previous[name]) === raw) {
      result[name] = previous[name];
      continue;
    }
    if (raw == null || !String(raw).trim()) {
      continue;
    }
    const trimmed = String(raw).trim();
    if (/^-?\d+(\.\d+)?$/.test(trimmed) && String(Number(trimmed)) === trimmed &&
        Math.abs(Number(trimmed)) <= Number.MAX_SAFE_INTEGER) {
      result[name] = Number(trimmed);
    } else if (trimmed === "true" || trimmed === "false") {
      result[name] = trimmed === "true";
    } else {
      result[name] = trimmed;
    }
  }
  return result;
}

export function defaultParameterValues(
  parameters: string[],
  defaults: Record<string, unknown> | undefined
): Record<string, string> {
  const result: Record<string, string> = {};
  for (const name of parameters) {
    const value = defaults?.[name];
    result[name] = value != null ? String(value) : "";
  }
  return result;
}

export function paramValuesFromRun(
  parameters: string[],
  defaults: Record<string, unknown> | undefined
): Record<string, string> {
  return defaultParameterValues(parameters, defaults);
}

export function inferTemplateFormat(filename: string, fallback = "xls"): string {
  const dot = filename.lastIndexOf(".");
  if (dot < 0) {
    return fallback;
  }
  switch (filename.slice(dot + 1).toLowerCase()) {
    case "xlsx":
      return "xlsx";
    case "xls":
      return "xls";
    default:
      return fallback;
  }
}

export function reconcileParameters(
  values: Record<string, string>, defaults: Record<string, string>
): Record<string, string> {
  return Object.fromEntries(Object.entries(defaults).map(([name, value]) =>
    [name, Object.hasOwn(values, name) ? values[name] : value]));
}
