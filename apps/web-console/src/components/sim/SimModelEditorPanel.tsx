import type { SimModelFlowSlice } from "@ispf/sim-viz";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { request, requestResponse } from "../../api/httpClient";
import { SimFlowEditor } from "./SimFlowEditor";

type Props = {
  path: string;
  title?: string;
  onClose?: () => void;
  onOpenProperties?: () => void;
};

type Scenario = { id: string; name: string; params: Record<string, number>; seed: number };

type EditorTab = "json" | "flow" | "run";

const FALLBACK_SCENARIOS: Scenario[] = [
  { id: "base", name: "base", params: {}, seed: 1 },
];

function documentHasCraneCount(parameters: unknown): boolean {
  if (Array.isArray(parameters)) {
    return parameters.some(
      (p) => p && typeof p === "object" && String((p as { name?: unknown }).name) === "craneCount",
    );
  }
  if (parameters && typeof parameters === "object") {
    // Compiler also accepts map form: { craneCount: 4 } or { craneCount: { default: 4 } }.
    return Object.prototype.hasOwnProperty.call(parameters, "craneCount");
  }
  return false;
}

function fallbackScenariosForDocument(raw: string): Scenario[] {
  try {
    const doc = JSON.parse(raw) as { parameters?: unknown };
    if (documentHasCraneCount(doc.parameters)) {
      return [
        { id: "base", name: "base", params: {}, seed: 1 },
        { id: "moreCranes", name: "moreCranes", params: { craneCount: 8 }, seed: 1 },
      ];
    }
  } catch {
    // ignore
  }
  return FALLBACK_SCENARIOS;
}

function parseScenariosFromDocument(raw: string): Scenario[] {
  const fallback = fallbackScenariosForDocument(raw);
  try {
    const doc = JSON.parse(raw) as { scenarios?: unknown };
    if (!Array.isArray(doc.scenarios) || doc.scenarios.length === 0) {
      return fallback;
    }
    const parsed: Scenario[] = [];
    for (const item of doc.scenarios) {
      if (!item || typeof item !== "object") continue;
      const row = item as Record<string, unknown>;
      const id = String(row.id ?? row.name ?? "");
      const name = String(row.name ?? row.id ?? "");
      if (!id && !name) continue;
      const params: Record<string, number> = {};
      if (row.params && typeof row.params === "object") {
        for (const [k, v] of Object.entries(row.params as Record<string, unknown>)) {
          if (typeof v === "number") params[k] = v;
        }
      }
      const seed = typeof row.seed === "number" ? row.seed : 1;
      parsed.push({ id: id || name, name: name || id, params, seed });
    }
    return parsed.length > 0 ? parsed : fallback;
  } catch {
    return fallback;
  }
}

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
  const [scenarios, setScenarios] = useState<Scenario[]>(FALLBACK_SCENARIOS);
  const [scenariosJson, setScenariosJson] = useState(() => JSON.stringify(FALLBACK_SCENARIOS, null, 2));
  const [compareText, setCompareText] = useState("");
  const [activeTab, setActiveTab] = useState<EditorTab>("json");
  const [runPaused, setRunPaused] = useState(false);
  const [runSpeed, setRunSpeed] = useState(1);
  const [inspectEntityId, setInspectEntityId] = useState("");
  const pollAbort = useRef<AbortController | null>(null);

  const applyScenariosFromText = useCallback((documentText: string) => {
    const next = parseScenariosFromDocument(documentText);
    setScenarios(next);
    setScenariosJson(JSON.stringify(next, null, 2));
  }, []);

  const parsedDoc = useMemo((): SimModelFlowSlice | null => {
    try {
      const doc = JSON.parse(text) as SimModelFlowSlice;
      if (!Array.isArray(doc.flow)) return null;
      return doc;
    } catch {
      return null;
    }
  }, [text]);

  const applyDocumentObject = useCallback(
    (doc: SimModelFlowSlice) => {
      const nextText = JSON.stringify(doc, null, 2);
      setText(nextText);
      applyScenariosFromText(nextText);
    },
    [applyScenariosFromText],
  );

  const load = useCallback(async () => {
    setBusy(true);
    try {
      const res = await request<{ document: unknown }>(
        `/api/v1/sim/models/by-path?path=${encodeURIComponent(path)}`,
      );
      const nextText = JSON.stringify(res.document ?? {}, null, 2);
      setText(nextText);
      applyScenariosFromText(nextText);
      setStatus(t("sim.editor.loaded"));
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }, [path, t, applyScenariosFromText]);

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
      <div style={{ display: "flex", gap: 6 }}>
        {(["json", "flow", "run"] as const).map((tab) => (
          <button
            key={tab}
            type="button"
            disabled={tab !== "json" && !parsedDoc}
            onClick={() => setActiveTab(tab)}
            style={{
              fontWeight: activeTab === tab ? 600 : 400,
              borderBottom: activeTab === tab ? "2px solid #4f46e5" : "2px solid transparent",
            }}
          >
            {tab === "json" ? t("sim.editor.tabJson") : tab === "flow" ? t("sim.editor.tabFlow") : t("sim.editor.tabRun")}
          </button>
        ))}
      </div>
      {activeTab === "json" ? (
        <textarea
          value={text}
          onChange={(e) => {
            const v = e.target.value;
            setText(v);
            applyScenariosFromText(v);
          }}
          spellCheck={false}
          style={{ flex: 1, fontFamily: "ui-monospace, SFMono-Regular, Menlo, monospace", fontSize: 12 }}
        />
      ) : null}
      {activeTab === "flow" && parsedDoc ? (
        <div style={{ flex: 1, display: "flex", flexDirection: "column", minHeight: 0 }}>
          <SimFlowEditor document={parsedDoc} onDocumentChange={applyDocumentObject} />
        </div>
      ) : null}
      {activeTab === "run" ? (
        <div style={{ flex: 1, border: "1px solid #ddd", padding: 12, fontSize: 13 }}>
          <div style={{ display: "flex", gap: 12, flexWrap: "wrap", alignItems: "center" }}>
            <button type="button" onClick={() => setRunPaused((p) => !p)}>
              {runPaused ? t("sim.editor.runPlaying") : t("sim.editor.runPaused")}
            </button>
            <label>
              {t("sim.editor.runSpeed")}{" "}
              <input
                type="number"
                min={0.1}
                max={8}
                step={0.1}
                value={runSpeed}
                onChange={(e) => setRunSpeed(Number(e.target.value) || 1)}
                style={{ width: 64 }}
              />
            </label>
            <label>
              {t("sim.editor.inspectEntity")}{" "}
              <input
                value={inspectEntityId}
                onChange={(e) => setInspectEntityId(e.target.value)}
                placeholder="entity-1"
                style={{ width: 120 }}
              />
            </label>
          </div>
          <p style={{ color: "#666", marginTop: 12 }}>{t("sim.editor.runStubHint")}</p>
          <pre style={{ background: "#f6f6f6", padding: 8, marginTop: 8 }}>
            {JSON.stringify({ paused: runPaused, speed: runSpeed, inspectEntityId: inspectEntityId || null }, null, 2)}
          </pre>
        </div>
      ) : null}
      {activeTab === "json" ? (
      <div style={{ border: "1px solid #ddd", padding: 8, fontSize: 12 }}>
        <div style={{ marginBottom: 4 }}>
          <strong>{t("sim.editor.scenarios")}</strong>
          <span style={{ marginLeft: 8, color: "#666" }}>{t("sim.editor.scenariosHint")}</span>
        </div>
        <div style={{ marginBottom: 6, color: "#444" }}>
          {scenarios.map((s) => s.name).join(" · ") || "—"}
        </div>
        <textarea
          value={scenariosJson}
          onChange={(e) => {
            const v = e.target.value;
            setScenariosJson(v);
            try {
              const parsed = JSON.parse(v) as unknown;
              if (Array.isArray(parsed)) {
                // Keep full model context (parameters) so empty/unnamed edits still fall back
                // to moreCranes when craneCount exists — never synthesize from scenarios alone.
                let next: Scenario[];
                try {
                  const doc = JSON.parse(text) as Record<string, unknown>;
                  next = parseScenariosFromDocument(JSON.stringify({ ...doc, scenarios: parsed }));
                  doc.scenarios = next;
                  setText(JSON.stringify(doc, null, 2));
                } catch {
                  next = parseScenariosFromDocument(JSON.stringify({ scenarios: parsed }));
                }
                setScenarios(next);
              }
            } catch {
              // allow invalid JSON while typing
            }
          }}
          spellCheck={false}
          rows={5}
          style={{ width: "100%", fontFamily: "ui-monospace, SFMono-Regular, Menlo, monospace", fontSize: 11 }}
        />
      </div>
      ) : null}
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
    </div>
  );
}
