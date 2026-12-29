import { screenResponse } from "./screenTransport";
import { getAuthHeaders } from "../auth/session";

export interface ReportColumn {
  field: string;
  label: string;
}

export interface ReportDefinition {
  path: string;
  title: string;
  dataSourcePath: string;
  legacyAppId?: string;
  query: string;
  reportType?: string;
  devicePathPattern?: string;
  variableName?: string;
  parameters: string[];
  columns: ReportColumn[];
  defaultParameters: Record<string, unknown>;
  maxRows: number;
  refreshIntervalMs: number;
  layout?: string;
  templateFormat: string;
  hasTemplate: boolean;
  strictTemplate?: boolean;
}

export interface ReportSummary {
  groupLabel: string;
  label: string;
  rows: { group: string; value: string }[];
  totalLabel: string;
  total: string;
  decimals: number;
}

export interface ReportRunResult {
  scheduled?: { format: string; ready: boolean; canNotify: boolean };
  page?: import("../components/report/reportPage").PageBlock[];
  summary?: ReportSummary;
  path?: string;
  reportId: string;
  title: string;
  columns: ReportColumn[];
  rows: Array<Record<string, unknown>>;
  rowCount: number;
  truncated: boolean;
}

export interface PlatformJobView {
  jobId: string;
  jobType?: string;
  status: string;
  result?: ReportRunResult;
  errorMessage?: string;
  createdAt?: string;
  startedAt?: string;
  completedAt?: string;
}

export interface SaveReportDefinitionPayload {
  title?: string;
  dataSourcePath?: string;
  /** @deprecated use dataSourcePath */
  appId?: string;
  query: string;
  parameters?: string[];
  columns?: ReportColumn[];
  defaultParameters?: Record<string, unknown>;
  maxRows?: number;
  refreshIntervalMs?: number;
  layout?: string;
}

export interface SaveTreeVariablesReportPayload {
  title?: string;
  devicePathPattern: string;
  variableName: string;
  columns?: ReportColumn[];
  maxRows?: number;
  refreshIntervalMs?: number;
  layout?: string;
}

export interface ObjectWriteOptions {
  revision?: number;
  force?: boolean;
}

async function parseError(response: Response, fallback: string): Promise<string> {
  const text = await response.text();
  return text || fallback;
}

export function fetchReport(path: string): Promise<ReportDefinition> {
  const params = new URLSearchParams({ path });
  return fetch(`/api/v1/reports/by-path?${params}`, {
    headers: getAuthHeaders(),
  }).then(async (response) => {
    if (!response.ok) {
      throw new Error(await parseError(response, `Failed to load report: ${response.status}`));
    }
    return response.json();
  });
}

export function saveTreeVariablesReportDefinition(
  path: string,
  payload: SaveTreeVariablesReportPayload
): Promise<ReportDefinition> {
  const params = new URLSearchParams({ path });
  return fetch(`/api/v1/reports/by-path/tree-variables-definition?${params}`, {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      ...getAuthHeaders(),
    },
    body: JSON.stringify(payload),
  }).then(async (response) => {
    if (!response.ok) {
      throw new Error(await parseError(response, `Failed to save tree-variables report: ${response.status}`));
    }
    return response.json();
  });
}

export function saveReportDefinition(
  path: string,
  payload: SaveReportDefinitionPayload
): Promise<ReportDefinition> {
  const params = new URLSearchParams({ path });
  return fetch(`/api/v1/reports/by-path/definition?${params}`, {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      ...getAuthHeaders(),
    },
    body: JSON.stringify(payload),
  }).then(async (response) => {
    if (!response.ok) {
      throw new Error(await parseError(response, `Failed to save report: ${response.status}`));
    }
    return response.json();
  });
}

export type ReportDraft = { sql: SaveReportDefinitionPayload } | { tree: SaveTreeVariablesReportPayload };

export async function previewReport(path: string, draft: ReportDraft, parameters: Record<string, unknown>): Promise<ReportRunResult> {
  const response = await fetch(`/api/v1/reports/by-path/preview?${new URLSearchParams({ path })}`, {
    method: "POST",
    headers: { "Content-Type": "application/json", ...getAuthHeaders() },
    body: JSON.stringify({ ...draft, parameters }),
  });
  if (!response.ok) throw new Error(await parseError(response, `Preview failed: ${response.status}`));
  return response.json();
}

export function runReportByPath(
  path: string,
  parameters?: Record<string, unknown>
): Promise<ReportRunResult> {
  return runReportByPathResolved(path, parameters);
}

let cachedJobConsumerActive: boolean | undefined;

async function isJobConsumerActive(): Promise<boolean> {
  if (cachedJobConsumerActive !== undefined) {
    return cachedJobConsumerActive;
  }
  try {
    const response = await fetch("/api/v1/info", { headers: getAuthHeaders() });
    if (!response.ok) {
      cachedJobConsumerActive = true;
      return true;
    }
    const info = (await response.json()) as { jobConsumerActive?: boolean };
    cachedJobConsumerActive = info.jobConsumerActive !== false;
  } catch {
    cachedJobConsumerActive = true;
  }
  return cachedJobConsumerActive;
}

async function runReportByPathResolved(
  path: string,
  parameters?: Record<string, unknown>
): Promise<ReportRunResult> {
  if (await isJobConsumerActive()) {
    return runReportByPathAsync(path, parameters);
  }
  return runReportByPathSync(path, parameters);
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

export function fetchPlatformJob(jobId: string): Promise<PlatformJobView> {
  return fetch(`/api/v1/platform/jobs/${encodeURIComponent(jobId)}`, {
    headers: getAuthHeaders(),
  }).then(async (response) => {
    if (!response.ok) {
      throw new Error(await parseError(response, `Failed to load job: ${response.status}`));
    }
    return response.json();
  });
}

export async function runReportByPathAsync(
  path: string,
  parameters?: Record<string, unknown>,
  options?: { maxAttempts?: number; intervalMs?: number }
): Promise<ReportRunResult> {
  const params = new URLSearchParams({ path });
  const submit = await fetch(`/api/v1/reports/by-path/run-async?${params}`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      ...getAuthHeaders(),
    },
    body: JSON.stringify({ parameters: parameters ?? {} }),
  });
  if (!submit.ok) {
    throw new Error(await parseError(submit, `Report run failed: ${submit.status}`));
  }
  const payload = (await submit.json()) as { jobId: string };
  return pollReportJob(payload.jobId, options);
}

async function pollReportJob(
  jobId: string,
  options?: { maxAttempts?: number; intervalMs?: number }
): Promise<ReportRunResult> {
  const maxAttempts = options?.maxAttempts ?? 120;
  const intervalMs = options?.intervalMs ?? 500;
  for (let attempt = 0; attempt < maxAttempts; attempt++) {
    const job = await fetchPlatformJob(jobId);
    if (job.status === "COMPLETED") {
      if (!job.result) {
        throw new Error("Report job completed without result");
      }
      return job.result;
    }
    if (job.status === "CANCELLED") {
      throw new Error(job.errorMessage || "Report job cancelled");
    }
    if (job.status === "FAILED") {
      throw new Error(job.errorMessage || "Report job failed");
    }
    await sleep(intervalMs);
  }
  throw new Error("Report job timed out");
}

/** Synchronous run — tests and legacy callers. */
export function runReportByPathSync(
  path: string,
  parameters?: Record<string, unknown>
): Promise<ReportRunResult> {
  const params = new URLSearchParams({ path });
  return fetch(`/api/v1/reports/by-path/run?${params}`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      ...getAuthHeaders(),
    },
    body: JSON.stringify({ parameters: parameters ?? {} }),
  }).then(async (response) => {
    if (!response.ok) {
      throw new Error(await parseError(response, `Report run failed: ${response.status}`));
    }
    return response.json();
  });
}

export type ReportExportFormat = "csv" | "pdf" | "xlsx" | "html";

export function triggerBlobDownload(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement("a");
  anchor.href = url;
  anchor.download = filename;
  anchor.style.display = "none";
  try {
    document.body.appendChild(anchor);
    anchor.click();
  } finally {
    anchor.remove();
    URL.revokeObjectURL(url);
  }
}

export interface ArchiveEntry {
  id: string;
  createdAt: number;
  expiresAt: number;
  rowCount: number;
  truncated: boolean;
}

export class ArchiveRequestError extends Error {
  readonly status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

const archiveUrl = "/api/v1/reports/by-path/archive";

async function archiveRequest<T>(path: string, suffix = "", parameters?: Record<string, unknown>): Promise<T> {
  const response = await fetch(archiveUrl + suffix + "?" + new URLSearchParams({ path }), {
    method: parameters ? "POST" : "GET",
    headers: { ...getAuthHeaders(), ...(parameters && { "Content-Type": "application/json" }) },
    body: parameters ? JSON.stringify({ parameters }) : undefined,
    cache: "no-store",
  });
  if (!response.ok) throw new ArchiveRequestError(response.status, await parseError(response, "Report archive: " + response.status));
  return response.json();
}

export const listArchivedReports = (path: string) => archiveRequest<ArchiveEntry[]>(path);
export const archiveReport = (path: string, parameters: Record<string, unknown>) =>
  archiveRequest<ArchiveEntry>(path, "", parameters);
export const retryArchivedExport = (path: string, id: string) =>
  archiveRequest<{ ready: boolean }>(path, "/" + encodeURIComponent(id) + "/render", {});
export const notifyArchivedReport = (path: string, id: string) =>
  archiveRequest<{ notified: boolean }>(path, "/" + encodeURIComponent(id) + "/notify", {});
export const readArchivedReport = (path: string, id: string) =>
  archiveRequest<ReportRunResult>(path, "/" + encodeURIComponent(id));

export function downloadArchivedReport(path: string, id: string, format: ReportExportFormat, fallback: () => void) {
  const params = new URLSearchParams({ path, format });
  return downloadExport(archiveUrl + "/" + encodeURIComponent(id) + "/export?" + params, path, format, fallback);
}

export function downloadReportExportByPath(
  path: string,
  format: ReportExportFormat,
  parameters?: Record<string, string>,
  onTemplateFallback?: () => void
): Promise<void> {
  const params = new URLSearchParams(parameters ?? {});
  params.set("path", path);
  params.set("format", format);
  return downloadExport("/api/v1/reports/by-path/export?" + params, path, format, onTemplateFallback);
}

function downloadExport(url: string, path: string, format: ReportExportFormat, onTemplateFallback?: () => void) {
  return fetch(url, {
    headers: getAuthHeaders(),
  }).then(async (response) => {
    if (!response.ok) {
      const message = await parseError(response, `Report export failed: ${response.status}`);
      if (url.startsWith(archiveUrl)) throw new ArchiveRequestError(response.status, message);
      throw new Error(message);
    }
    const blob = await response.blob();
    triggerBlobDownload(
      blob,
      `${path.split(".").pop() ?? "report"}.${format === "pdf" ? "pdf" : format}`
    );
    if (response.headers.get("X-ISPF-Template-Fallback") === "true") onTemplateFallback?.();
  });
}

export function uploadReportTemplate(path: string, format: string, file: File, strict?: boolean): Promise<ReportDefinition> {
  const params = new URLSearchParams({ path, format });
  if (strict !== undefined) params.set("strict", String(strict));
  const body = new FormData();
  body.append("file", file);
  return fetch(`/api/v1/reports/by-path/template?${params}`, {
    method: "POST",
    headers: getAuthHeaders(),
    body,
  }).then(async (response) => {
    if (!response.ok) {
      throw new Error(await parseError(response, `Failed to upload template: ${response.status}`));
    }
    return response.json();
  });
}

export function downloadReportTemplate(path: string): Promise<void> {
  const params = new URLSearchParams({ path });
  return fetch(`/api/v1/reports/by-path/template?${params}`, {
    headers: getAuthHeaders(),
  }).then(async (response) => {
    if (!response.ok) {
      throw new Error(await parseError(response, `Failed to download template: ${response.status}`));
    }
    const blob = await response.blob();
    triggerBlobDownload(blob, `${path.split(".").pop() ?? "report"}-template`);
  });
}

export function deleteReportTemplate(path: string): Promise<ReportDefinition> {
  const params = new URLSearchParams({ path });
  return fetch(`/api/v1/reports/by-path/template?${params}`, {
    method: "DELETE",
    headers: getAuthHeaders(),
  }).then(async (response) => {
    if (!response.ok) {
      throw new Error(await parseError(response, `Failed to delete template: ${response.status}`));
    }
    return response.json();
  });
}

export function downloadReportCsvByPath(
  path: string,
  parameters?: Record<string, string>
): Promise<void> {
  const params = new URLSearchParams(parameters ?? {});
  params.set("path", path);
  params.set("format", "csv");
  return fetch(`/api/v1/reports/by-path/export?${params.toString()}`, {
    headers: getAuthHeaders(),
  }).then(async (response) => {
    if (!response.ok) {
      throw new Error(await parseError(response, `Report export failed: ${response.status}`));
    }
    const blob = await response.blob();
    triggerBlobDownload(blob, `${path.split(".").pop() ?? "report"}.csv`);
  });
}

/** Legacy app-scoped API (bundle / operator manifest). */
export async function runReport(
  appId: string,
  reportId: string,
  parameters?: Record<string, unknown>
): Promise<ReportRunResult> {
  const path = `root.platform.reports.${reportId}`;
  try {
    return await runReportByPath(path, parameters);
  } catch {
    const response = await screenResponse(fetch(`/api/v1/applications/${appId}/reports/${reportId}/run`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        ...getAuthHeaders(),
      },
      body: JSON.stringify({ parameters: parameters ?? {} }),
    }));
    if (!response.ok) {
      const text = await response.text();
      throw new Error(text || `Report run failed: ${response.status}`);
    }
    return response.json();
  }
}

export async function downloadReportExport(
  appId: string,
  reportId: string,
  format: ReportExportFormat,
  parameters?: Record<string, string>
): Promise<void> {
  const path = reportPathFromId(reportId);
  try {
    await downloadReportExportByPath(path, format, parameters);
  } catch {
    const params = new URLSearchParams(parameters ?? {});
    params.set("format", format);
    const response = await fetch(
      `/api/v1/applications/${appId}/reports/${reportId}/export?${params.toString()}`,
      { headers: getAuthHeaders() }
    );
    if (!response.ok) {
      const text = await response.text();
      throw new Error(text || `Report export failed: ${response.status}`);
    }
    const blob = await response.blob();
    triggerBlobDownload(blob, `${reportId}.${format === "pdf" ? "pdf" : format}`);
  }
}

export async function downloadReportCsv(
  appId: string,
  reportId: string,
  parameters?: Record<string, string>
): Promise<void> {
  const path = `root.platform.reports.${reportId}`;
  try {
    await downloadReportCsvByPath(path, parameters);
  } catch {
    const params = new URLSearchParams(parameters ?? {});
    const response = await fetch(
      `/api/v1/applications/${appId}/reports/${reportId}/export?${params.toString()}`,
      { headers: getAuthHeaders() }
    );
    if (!response.ok) {
      const text = await response.text();
      throw new Error(text || `Report export failed: ${response.status}`);
    }
    const blob = await response.blob();
    triggerBlobDownload(blob, `${reportId}.csv`);
  }
}

export function reportPathFromId(reportId: string): string {
  return `root.platform.reports.${reportId}`;
}
