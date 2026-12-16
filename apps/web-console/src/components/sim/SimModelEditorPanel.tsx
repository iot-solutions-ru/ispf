import {
  SimCanvas2D,
  SimViewer3D,
  framesFromEntityStats,
  scaleEntitiesToCanvas,
  stylePoseEntities,
  type SimModelFlowSlice,
} from "@ispf/sim-viz";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { request, requestResponse } from "../../api/httpClient";
import { SimExperimentWizard } from "./SimExperimentWizard";
import { SimFlowEditor } from "./SimFlowEditor";
import {
  SimTwinBindingsEditor,
  type SimBindingRow,
  type SimPopulationRow,
} from "./SimTwinBindingsEditor";
import { EMPTY_POSE, appendPoseFrame, type PosePlayback } from "./posePlayback";

const TAB_ACCENT = "#2563eb";

type Props = {
  path: string;
  title?: string;
  onClose?: () => void;
  onOpenProperties?: () => void;
};

type Scenario = { id: string; name: string; params: Record<string, number>; seed: number };

type EditorTab = "json" | "flow" | "twin" | "run" | "experiments";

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
  const [activeRunId, setActiveRunId] = useState<string>("");
  const [controlStatus, setControlStatus] = useState<Record<string, unknown> | null>(null);
  const [posePlayback, setPosePlayback] = useState<PosePlayback>(EMPTY_POSE);
  const [wagonsOnly, setWagonsOnly] = useState(false);
  const pollAbort = useRef<AbortController | null>(null);
  const poseFrames = posePlayback.frames;
  const poseFrameIndex = posePlayback.index;
  const canvas2dRef = useRef<HTMLCanvasElement | null>(null);
  const viewer3dRef = useRef<HTMLDivElement | null>(null);
  const simCanvasRef = useRef<SimCanvas2D | null>(null);
  const simViewer3dRef = useRef<SimViewer3D | null>(null);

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

  const parsedJson = useMemo((): Record<string, unknown> | null => {
    try {
      const doc = JSON.parse(text) as unknown;
      if (!doc || typeof doc !== "object" || Array.isArray(doc)) return null;
      return doc as Record<string, unknown>;
    } catch {
      return null;
    }
  }, [text]);

  const twinBindings = useMemo((): SimBindingRow[] => {
    const raw = parsedJson?.bindings;
    return Array.isArray(raw) ? (raw as SimBindingRow[]) : [];
  }, [parsedJson]);

  const twinPopulation = useMemo((): SimPopulationRow[] => {
    const raw = parsedJson?.population;
    if (Array.isArray(raw)) return raw as SimPopulationRow[];
    if (raw && typeof raw === "object") return [raw as SimPopulationRow];
    return [];
  }, [parsedJson]);

  const applyDocumentObject = useCallback(
    (doc: SimModelFlowSlice | Record<string, unknown>) => {
      const nextText = JSON.stringify(doc, null, 2);
      setText(nextText);
      applyScenariosFromText(nextText);
    },
    [applyScenariosFromText],
  );

  const patchTwinDocument = useCallback(
    (patch: { bindings?: SimBindingRow[]; population?: SimPopulationRow[] }) => {
      const base = parsedJson ? { ...parsedJson } : {};
      if (patch.bindings !== undefined) {
        if (patch.bindings.length === 0) {
          delete base.bindings;
        } else {
          base.bindings = patch.bindings;
        }
      }
      if (patch.population !== undefined) {
        if (patch.population.length === 0) {
          delete base.population;
        } else {
          // Parent schema: root population is an array of {resourceId, from:{sourcePathPattern,...}}.
          base.population = patch.population;
        }
      }
      applyDocumentObject(base);
    },
    [parsedJson, applyDocumentObject],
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

  function parseEntityStats(finalRow: Record<string, unknown>): Record<string, unknown> | null {
    const raw = finalRow.entity_stats_json ?? finalRow.entityStats ?? finalRow.entity_stats;
    if (typeof raw === "string") {
      try {
        return JSON.parse(raw) as Record<string, unknown>;
      } catch {
        return null;
      }
    }
    if (raw && typeof raw === "object") {
      return raw as Record<string, unknown>;
    }
    return null;
  }

  function extractZoneTrace(finalRow: Record<string, unknown>): Array<Record<string, unknown>> {
    const stats = parseEntityStats(finalRow);
    const zt = stats?.zoneTrace;
    if (!Array.isArray(zt)) {
      return [];
    }
    return zt.filter((r): r is Record<string, unknown> => !!r && typeof r === "object");
  }

  async function pushRunControl(
    runId: string,
    action: "pause" | "resume" | "speed" | "inspect",
    body?: Record<string, unknown>,
  ) {
    if (!runId) {
      setStatus(t("sim.editor.needRun"));
      return;
    }
    try {
      let res: Record<string, unknown>;
      if (action === "pause" || action === "resume") {
        res = await request(`/api/v1/sim/runs/${runId}/${action}`, { method: "POST" });
      } else if (action === "speed") {
        res = await request(`/api/v1/sim/runs/${runId}/speed`, {
          method: "PUT",
          body: JSON.stringify(body ?? { speed: runSpeed }),
        });
      } else {
        const entityId = inspectEntityId.trim() ? Number(inspectEntityId) : null;
        res = await request(`/api/v1/sim/runs/${runId}/inspect`, {
          method: "PUT",
          body: JSON.stringify({ entityId: Number.isFinite(entityId as number) ? entityId : null }),
        });
      }
      setControlStatus(res);
      if (typeof res.paused === "boolean") {
        setRunPaused(res.paused);
      }
      if (typeof res.speed === "number") {
        setRunSpeed(res.speed);
      }
      setStatus(t("sim.editor.controlUpdated", { active: String(res.active ?? false) }));
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    }
  }

  useEffect(() => {
    if (!activeRunId || activeTab !== "run") {
      return;
    }
    let cancelled = false;
    const tick = async () => {
      try {
        const res = await request<Record<string, unknown>>(`/api/v1/sim/runs/${activeRunId}/control`);
        if (cancelled) return;
        setControlStatus(res);
        if (typeof res.paused === "boolean") {
          setRunPaused(res.paused);
        }
        const poses = res.poses;
        if (poses && typeof poses === "object") {
          const entities = (poses as { entities?: unknown }).entities;
          if (Array.isArray(entities) && entities.length > 0) {
            const frame = {
              t: Number((poses as { t?: unknown }).t ?? 0),
              entities: entities.filter(
                (e): e is { id: number | string; x: number; y: number; type?: string } =>
                  !!e &&
                  typeof e === "object" &&
                  typeof (e as { x?: unknown }).x === "number" &&
                  typeof (e as { y?: unknown }).y === "number",
              ),
            };
            if (frame.entities.length > 0) {
              setPosePlayback((prev) => appendPoseFrame(prev, frame));
            }
          }
        }
        if (res.active === false) {
          return;
        }
      } catch {
        // ignore transient poll errors while job finishes
      }
    };
    void tick();
    const id = window.setInterval(() => void tick(), 750);
    return () => {
      cancelled = true;
      window.clearInterval(id);
    };
  }, [activeRunId, activeTab]);

  // Leaving the Run tab unmounts canvas/3D hosts — dispose so a later re-enter rebinds cleanly.
  useEffect(() => {
    if (activeTab === "run") {
      return;
    }
    simViewer3dRef.current?.dispose();
    simViewer3dRef.current = null;
    simCanvasRef.current = null;
  }, [activeTab]);

  useEffect(() => {
    if (activeTab !== "run") return;
    const canvas = canvas2dRef.current;
    if (!canvas) return;
    if (!simCanvasRef.current) {
      try {
        simCanvasRef.current = new SimCanvas2D(canvas);
      } catch {
        return;
      }
    }
    const frame = poseFrames[Math.min(poseFrameIndex, Math.max(0, poseFrames.length - 1))];
    if (!frame) {
      simCanvasRef.current.setEntities([]);
      return;
    }
    const styled = stylePoseEntities(frame.entities, { wagonsOnly });
    const scaled = scaleEntitiesToCanvas(styled, canvas.width, canvas.height);
    simCanvasRef.current.setEntities(scaled);
  }, [activeTab, poseFrames, poseFrameIndex, wagonsOnly]);

  useEffect(() => {
    if (activeTab !== "run") return;
    const host = viewer3dRef.current;
    if (!host) return;
    if (!simViewer3dRef.current) {
      const viewer = new SimViewer3D();
      viewer.create(host);
      simViewer3dRef.current = viewer;
    }
    const frame = poseFrames[Math.min(poseFrameIndex, Math.max(0, poseFrames.length - 1))];
    const styled = stylePoseEntities(frame?.entities ?? [], { wagonsOnly });
    simViewer3dRef.current.setEntities(styled.map((e) => ({ id: e.id, x: e.x, y: e.y, z: 0 })));
  }, [activeTab, poseFrames, poseFrameIndex, wagonsOnly]);

  useEffect(() => {
    return () => {
      simViewer3dRef.current?.dispose();
      simViewer3dRef.current = null;
      simCanvasRef.current = null;
    };
  }, []);

  async function runQueued() {
    setBusy(true);
    setZonePreview("");
    setZoneRows([]);
    setZoneIndex(0);
    setPosePlayback(EMPTY_POSE);
    setControlStatus(null);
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
      setActiveRunId(runId);
      setActiveTab("run");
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
        const frames = framesFromEntityStats(parseEntityStats(finalRow));
        setPosePlayback({ frames, index: 0 });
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
      <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
        {(["json", "flow", "twin", "run", "experiments"] as const).map((tab) => (
          <button
            key={tab}
            type="button"
            disabled={
              tab === "json" || tab === "experiments" || tab === "twin"
                ? false
                : !parsedDoc
            }
            onClick={() => setActiveTab(tab)}
            style={{
              fontWeight: activeTab === tab ? 600 : 400,
              borderBottom: activeTab === tab ? `2px solid ${TAB_ACCENT}` : "2px solid transparent",
            }}
          >
            {tab === "json"
              ? t("sim.editor.tabJson")
              : tab === "flow"
                ? t("sim.editor.tabFlow")
                : tab === "twin"
                  ? t("sim.editor.tabTwin")
                  : tab === "run"
                    ? t("sim.editor.tabRun")
                    : t("sim.editor.tabExperiments")}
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
      {activeTab === "twin" ? (
        <div style={{ flex: 1, minHeight: 0, overflow: "auto", border: "1px solid #ddd", padding: 12 }}>
          {parsedJson ? (
            <SimTwinBindingsEditor
              bindings={twinBindings}
              population={twinPopulation}
              onBindingsChange={(bindings) => patchTwinDocument({ bindings })}
              onPopulationChange={(population) => patchTwinDocument({ population })}
            />
          ) : (
            <div style={{ color: "#888", fontSize: 13 }}>{t("sim.editor.twinNeedJson")}</div>
          )}
        </div>
      ) : null}
      {activeTab === "flow" && parsedDoc ? (
        <div style={{ flex: 1, display: "flex", flexDirection: "column", minHeight: 0 }}>
          <SimFlowEditor document={parsedDoc} onDocumentChange={applyDocumentObject} />
        </div>
      ) : null}
      {activeTab === "run" ? (
        <div style={{ flex: 1, border: "1px solid #ddd", padding: 12, fontSize: 13, overflow: "auto" }}>
          <div style={{ display: "flex", gap: 12, flexWrap: "wrap", alignItems: "center" }}>
            <button
              type="button"
              disabled={!activeRunId}
              onClick={() => void pushRunControl(activeRunId, runPaused ? "resume" : "pause")}
            >
              {runPaused ? t("sim.editor.runResume") : t("sim.editor.runPause")}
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
            <button
              type="button"
              disabled={!activeRunId}
              onClick={() => void pushRunControl(activeRunId, "speed", { speed: runSpeed })}
            >
              {t("sim.editor.applySpeed")}
            </button>
            <label>
              {t("sim.editor.inspectEntity")}{" "}
              <input
                value={inspectEntityId}
                onChange={(e) => setInspectEntityId(e.target.value)}
                placeholder="1"
                style={{ width: 80 }}
              />
            </label>
            <button
              type="button"
              disabled={!activeRunId}
              onClick={() => void pushRunControl(activeRunId, "inspect")}
            >
              {t("sim.editor.applyInspect")}
            </button>
            <span style={{ color: "#666" }}>
              runId={activeRunId || "—"} · frames={poseFrames.length}
            </span>
          </div>
          <p style={{ color: "#666", marginTop: 12 }}>{t("sim.editor.runControlHint")}</p>
          <p style={{ color: "#666", marginTop: 4 }}>{t("sim.editor.wagonPoseHint")}</p>
          <div style={{ display: "flex", gap: 12, flexWrap: "wrap", marginTop: 8, alignItems: "center" }}>
            <label style={{ fontSize: 12, color: "#444" }}>
              <input
                type="checkbox"
                checked={wagonsOnly}
                onChange={(e) => setWagonsOnly(e.target.checked)}
              />{" "}
              {t("sim.editor.wagonsOnly")}
            </label>
          </div>
          <div style={{ display: "flex", gap: 12, flexWrap: "wrap", marginTop: 8 }}>
            <canvas ref={canvas2dRef} width={420} height={240} style={{ border: "1px solid #ccc", background: "#1a1a2e" }} />
            <div
              ref={viewer3dRef}
              style={{ width: 320, height: 240, border: "1px solid #ccc", background: "#0f172a" }}
              title={t("sim.editor.viewer3dBeta")}
            />
          </div>
          {poseFrames.length > 0 ? (
            <div style={{ display: "flex", gap: 8, alignItems: "center", marginTop: 8 }}>
              <strong>{t("sim.editor.posePlayback")}</strong>
              <button
                type="button"
                disabled={poseFrameIndex <= 0}
                onClick={() =>
                  setPosePlayback((p) => ({ ...p, index: Math.max(0, p.index - 1) }))
                }
              >
                {t("sim.editor.zonePrev")}
              </button>
              <button
                type="button"
                disabled={poseFrameIndex >= poseFrames.length - 1}
                onClick={() =>
                  setPosePlayback((p) => ({
                    ...p,
                    index: Math.min(p.frames.length - 1, p.index + 1),
                  }))
                }
              >
                {t("sim.editor.zoneNext")}
              </button>
              <span>
                {Math.min(poseFrameIndex + 1, poseFrames.length)}/{poseFrames.length}
              </span>
            </div>
          ) : null}
          <pre style={{ background: "#f6f6f6", padding: 8, marginTop: 8, maxHeight: 140, overflow: "auto" }}>
            {JSON.stringify(
              controlStatus ?? {
                paused: runPaused,
                speed: runSpeed,
                inspectEntityId: inspectEntityId || null,
                activeRunId: activeRunId || null,
              },
              null,
              2,
            )}
          </pre>
        </div>
      ) : null}
      {activeTab === "experiments" ? (
        <SimExperimentWizard
          modelPath={path}
          documentText={text}
          busy={busy}
          setBusy={setBusy}
          onStatus={setStatus}
        />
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
