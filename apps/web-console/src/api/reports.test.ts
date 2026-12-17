import { describe, expect, it, vi } from "vitest";
import { downloadReportExportByPath, reportPathFromId, type ReportExportFormat } from "../api/reports";

vi.mock("../auth/session", () => ({ getAuthHeaders: () => ({}) }));

describe("reports api", () => {
  it("does not announce a table fallback if reading the export fails", async () => {
    const warn = vi.fn();
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue({
      ok: true, headers: new Headers({ "X-ISPF-Template-Fallback": "true" }),
      blob: async () => { throw new Error("Body interrupted"); },
    }));
    try {
      await expect(downloadReportExportByPath("root.report", "xlsx", {}, warn)).rejects.toThrow("Body interrupted");
      expect(warn).not.toHaveBeenCalled();
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it("builds platform report path from reportId", () => {
    expect(reportPathFromId("ready-items")).toBe("root.platform.reports.ready-items");
  });

  it("supports html export format type", () => {
    const format: ReportExportFormat = "html";
    expect(format).toBe("html");
  });
});
