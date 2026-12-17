import type { ReportExportFormat } from "../../api/reports";

export interface ReportExportOption {
  value: ReportExportFormat;
  label: string;
  title?: string;
}

export const REPORT_EXPORT_OPTIONS: ReportExportOption[] = [
  {
    value: "xlsx",
    label: "XLSX",
  },
  {
    value: "csv",
    label: "CSV",
  },
  {
    value: "html",
    label: "HTML",
  },
  {
    value: "pdf",
    label: "PDF",
  },
];

export function filterReportExportOptions(
  enabled: (format: ReportExportFormat) => boolean
): ReportExportOption[] {
  return REPORT_EXPORT_OPTIONS.filter((option) => enabled(option.value));
}
