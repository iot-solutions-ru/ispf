import { useCallback, useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { request, requestResponse } from "../../api/httpClient";

type Props = {
  path: string;
  title?: string;
  onClose?: () => void;
  onOpenProperties?: () => void;
};

type Scenario = { id: string; name: string; params: Record<string, number>; seed: number };

/**
 * E1 MVP editor: JSON document + validate/compile/run with job polling,
 * scenario compare, Excel download, and zoneTrace preview.
 */
export function SimModelEditorPanel({ path, title, onClose, onOpenProperties }: Props) {
  const { t } = useTranslation("common");
  const [text, setText] = useState("{}");
  const [status, setStatus] = useState("");
  const [runResult, setRunResult] = useState<string>("");
  const [zonePreview, setZonePreview] = useState<string>("");
  const [zoneRows, setZoneRows] = useState<Array<Record<string, unknown>>>([]);
  const [zoneIndex, setZoneIndex] = useState(0);
  const [busy, setBusy] = useState(false);
  const [scenarios] = useState<Scenario[]>([
    { id: "base", name: "base", params: {}, seed: 1 },
    { id: "moreCranes", name: "moreCranes", params: { craneCount: 8 }, seed: 1 },
  ]);
  const [compareText, setCompareText] = useState("");
  const pollAbort = useRef<AbortController | null>(null);

  const load = useCallback(async () => {
    setBusy(true);
    try {
      const res = await request<{ document: unknown }>(
        `/api/v1/sim/models/by-path?path=${encodeURIComponent(path)}`,
      );
      setText(JSON.stringify(res.document ?? {}, null, 2));
      setStatus(t("sim.editor.loaded"));
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }, [path, t]);

  useEffect(() => {
    void load();
    return () => pollAbort.current?.abort();
  }, [load]);

  async function save() {
    setBusy(true);
    try {
      const document = JSON.parse(text) as Record<string, unknown>;
      await request(`/api/v1/sim/models/by-path?path=${encodeURIComponent(path)}`, {
        method: "PUT",
        body: JSON.stringify(document),
      });
      setStatus(t("action.saved"));
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function validate() {
    setBusy(true);
    try {
      const document = JSON.parse(text) as Record<string, unknown>;
      const res = await request<{ valid: boolean; errors: unknown[] }>("/api/v1/sim/models/validate", {
        method: "POST",
        body: JSON.stringify(document),
      });
      setStatus(res.valid ? t("sim.editor.valid") : t("sim.editor.invalid", { detail: JSON.stringify(res.errors) }));
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function pollRun(runId: string): Promise<Record<string, unknown>> {
    pollAbort.current?.abort();
    pollAbort.current = new AbortController();
    // NMTP 15-day runs and busy CI workers can exceed two minutes; poll up to 30 minutes.
    for (let i = 0; i < 1800; i++) {
      if (pollAbort.current.signal.aborted) {
        throw new Error("poll aborted");
      }
      await new Promise((r) => setTimeout(r, 1000));
      const row = await request<Record<string, unknown>>(`/api/v1/sim/runs/${runId}`);
      const status = String(row.status ?? "");
      setStatus(t("sim.editor.queued", { status, runId }));
      if (status === "COMPLETED" || status === "FAILED" || status === "CANCELLED") {
        return row;
      }
    }
    throw new Error("run poll timeout");
  }

  function extractZoneTrace(finalRow: Record<string, unknown>): Array<Record<string, unknown>> {
    const raw = finalRow.entity_stats_json ?? finalRow.entityStats ?? finalRow.entity_stats;
    let stats: Record<string, unknown> | null = null;
    if (typeof raw === "string") {
      try {
        stats = JSON.parse(raw) as Record<string, unknown>;
      } catch {
        stats = null;
      }
    } else if (raw && typeof raw === "object") {
      stats = raw as Record<string, unknown>;
    }
    const zt = stats?.zoneTrace;
    if (!Array.isArray(zt)) {
      return [];
    }
    return zt.filter((r): r is Record<string, unknown> => !!r && typeof r === "object");
  }

  async function runQueued() {
    setBusy(true);
    setZonePreview("");
    setZoneRows([]);
    setZoneIndex(0);
    try {
      const document = JSON.parse(text) as Record<string, unknown>;
      await request(`/api/v1/sim/models/by-path?path=${encodeURIComponent(path)}`, {
        method: "PUT",
        body: JSON.stringify(document),
      });
      const res = await request<Record<string, unknown>>("/api/v1/sim/experiments", {
        method: "POST",
        body: JSON.stringify({
          modelPath: path,
          async: true,
          seed: 1,
          params: {},
        }),
      });
      const runId = String(res.runId ?? "");
      setRunResult(JSON.stringify(res, null, 2));
      setStatus(t("sim.editor.queued", { status: String(res.status ?? ""), runId }));
      if (runId) {
        const finalRow = await pollRun(runId);
        setRunResult(JSON.stringify(finalRow, null, 2));
        const kpi = finalRow.kpi_json ?? finalRow.kpi;
        setZonePreview(typeof kpi === "string" ? kpi : JSON.stringify(kpi ?? {}, null, 2));
        const rows = extractZoneTrace(finalRow);
        setZoneRows(rows);
        setZoneIndex(0);
      }
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function compareScenarios() {
    setBusy(true);
    setCompareText("");
    try {
      const document = JSON.parse(text) as Record<string, unknown>;
      await request(`/api/v1/sim/models/by-path?path=${encodeURIComponent(path)}`, {
        method: "PUT",
        body: JSON.stringify(document),
      });
      const rows: Array<Record<string, unknown>> = [];
      for (const sc of scenarios) {
        const res = await request<Record<string, unknown>>("/api/v1/sim/experiments", {
          method: "POST",
          body: JSON.stringify({
            modelPath: path,
            async: true,
            seed: sc.seed,
            params: sc.params,
          }),
        });
        const runId = String(res.runId ?? "");
        const finalRow = runId ? await pollRun(runId) : res;
        rows.push({ scenario: sc.name, ...finalRow });
      }
      setCompareText(JSON.stringify(rows, null, 2));
      setStatus(t("sim.editor.compareDone", { count: rows.length }));
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function downloadExcel() {
    const parsed = runResult ? (JSON.parse(runResult) as Record<string, unknown>) : null;
    const runId = parsed?.run_id ?? parsed?.runId;
    if (!runId) {
      setStatus(t("sim.editor.needRun"));
      return;
    }
    setBusy(true);
    try {
      const response = await requestResponse(`/api/v1/sim/runs/${String(runId)}/export.xlsx`);
      const blob = await response.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `sim-run-${String(runId)}.xlsx`;
      a.click();
      // Defer revoke so Firefox/Safari finish the download navigation.
      window.setTimeout(() => URL.revokeObjectURL(url), 1_000);
      setStatus(t("sim.editor.excelReady"));
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%", gap: 8, padding: 12 }}>
      <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
        <strong>{title || path}</strong>
        <button type="button" disabled={busy} onClick={() => void load()}>
          {t("action.reload")}
        </button>
        <button type="button" disabled={busy} onClick={() => void save()}>
          {t("action.save")}
        </button>
        <button type="button" disabled={busy} onClick={() => void validate()}>
          {t("action.validate")}
        </button>
        <button type="button" disabled={busy} onClick={() => void runQueued()}>
          {t("action.runJob")}
        </button>
        <button type="button" disabled={busy} onClick={() => void compareScenarios()}>
          {t("action.compareScenarios")}
        </button>
        <button type="button" disabled={busy} onClick={() => void downloadExcel()}>
          {t("action.excel")}
        </button>
        {onOpenProperties ? (
          <button type="button" onClick={onOpenProperties}>
            {t("action.properties")}
          </button>
        ) : null}
        {onClose ? (
          <button type="button" onClick={onClose}>
            {t("action.close")}
          </button>
        ) : null}
      </div>
      <div style={{ color: "#666", fontSize: 13 }}>{status}</div>
      <textarea
        value={text}
        onChange={(e) => setText(e.target.value)}
        spellCheck={false}
        style={{ flex: 1, fontFamily: "ui-monospace, SFMono-Regular, Menlo, monospace", fontSize: 12 }}
      />
      {runResult ? (
        <pre style={{ maxHeight: 160, overflow: "auto", background: "#f6f6f6", padding: 8, fontSize: 12 }}>
          {runResult}
        </pre>
      ) : null}
      {zonePreview ? (
        <pre style={{ maxHeight: 120, overflow: "auto", background: "#f0f4ff", padding: 8, fontSize: 12 }}>
          {zonePreview}
        </pre>
      ) : null}
      {zoneRows.length > 0 ? (
        <div style={{ border: "1px solid #ddd", padding: 8, fontSize: 12 }}>
          <div style={{ display: "flex", gap: 8, alignItems: "center", marginBottom: 6 }}>
            <strong>{t("sim.editor.zonePlayback")}</strong>
            <button
              type="button"
              disabled={zoneIndex <= 0}
              onClick={() => setZoneIndex((i) => Math.max(0, i - 1))}
            >
              {t("sim.editor.zonePrev")}
            </button>
            <button
              type="button"
              disabled={zoneIndex >= zoneRows.length - 1}
              onClick={() => setZoneIndex((i) => Math.min(zoneRows.length - 1, i + 1))}
            >
              {t("sim.editor.zoneNext")}
            </button>
            <span>
              {zoneIndex + 1}/{zoneRows.length}
            </span>
          </div>
          <pre style={{ margin: 0, maxHeight: 100, overflow: "auto" }}>
            {JSON.stringify(zoneRows[zoneIndex] ?? {}, null, 2)}
          </pre>
        </div>
      ) : null}
      {compareText ? (
        <pre style={{ maxHeight: 160, overflow: "auto", background: "#f6fff0", padding: 8, fontSize: 12 }}>
          {compareText}
        </pre>
      ) : null}
      <div style={{ fontSize: 12, color: "#666" }}>{t("sim.editor.zonePlaybackHint")}</div>
      <div style={{ fontSize: 11, color: "#888" }}>
        {scenarios.map((s) => s.name).join(" vs ")}
      </div>
    </div>
  );
}
