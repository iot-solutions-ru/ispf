import { useCallback, useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { request } from "../../api/httpClient";

type DesignKind = "monte-carlo" | "sensitivity" | "crn-compare" | "optimizer";

type Props = {
  modelPath: string;
  /** Current editor document JSON — persisted before enqueue (same as Run / compare). */
  documentText: string;
  busy: boolean;
  setBusy: (v: boolean) => void;
  onStatus: (msg: string) => void;
};

const ACCENT = "#2563eb";
const TERMINAL = new Set(["COMPLETED", "FAILED", "CANCELLED", "TRUNCATED"]);

function coerceFiniteNumber(v: unknown, key: string): number {
  if (typeof v === "number" && Number.isFinite(v)) {
    return v;
  }
  if (typeof v === "string" && v.trim() !== "") {
    const n = Number(v);
    if (Number.isFinite(n)) {
      return n;
    }
  }
  throw new Error(`param "${key}" must be a finite number`);
}

function parseNumberMap(raw: string): Record<string, number> {
  const parsed = JSON.parse(raw || "{}") as unknown;
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("expected JSON object of number params");
  }
  const out: Record<string, number> = {};
  for (const [k, v] of Object.entries(parsed as Record<string, unknown>)) {
    if (v === null || v === undefined) {
      throw new Error(`param "${k}" must be a finite number (got null)`);
    }
    out[k] = coerceFiniteNumber(v, k);
  }
  return out;
}

function parseLevels(raw: string): number[] {
  return raw
    .split(/[,;\s]+/)
    .map((s) => s.trim())
    .filter(Boolean)
    .map(Number)
    .filter((n) => Number.isFinite(n));
}

/**
 * E3 experiment wizard: enqueue Monte Carlo / sensitivity / CRN / optimizer via SimController
 * and poll GET /api/v1/sim/experiments/{id}. Native controls match the SIM_MODEL editor (no antd).
 */
export function SimExperimentWizard({ modelPath, documentText, busy, setBusy, onStatus }: Props) {
  const { t } = useTranslation("common");
  const [kind, setKind] = useState<DesignKind>("monte-carlo");
  const [step, setStep] = useState(0);
  const [baseSeed, setBaseSeed] = useState(42);
  const [primaryKpi, setPrimaryKpi] = useState("sojourn.mean");
  const [maxReplications, setMaxReplications] = useState(20);
  const [minReplications, setMinReplications] = useState(5);
  const [ciHalfWidth, setCiHalfWidth] = useState(0.5);
  const [stopRule, setStopRule] = useState<"FIXED" | "CI_HALFWIDTH">("FIXED");
  const [seedPolicy, setSeedPolicy] = useState<"INDEPENDENT" | "CRN">("INDEPENDENT");
  const [useParallel, setUseParallel] = useState(false);
  const [baseParamsJson, setBaseParamsJson] = useState("{}");
  const [paramsAJson, setParamsAJson] = useState("{}");
  const [paramsBJson, setParamsBJson] = useState('{"craneCount":8}');
  const [factorName, setFactorName] = useState("craneCount");
  const [factorLevels, setFactorLevels] = useState("2,4,8");
  const [repsPerLevel, setRepsPerLevel] = useState(5);
  const [optMethod, setOptMethod] = useState<"GRID" | "GA" | "CMA_ES">("GRID");
  const [optSense, setOptSense] = useState<"MINIMIZE" | "MAXIMIZE">("MINIMIZE");
  const [experimentId, setExperimentId] = useState("");
  const [jobId, setJobId] = useState("");
  const [resultText, setResultText] = useState("");
  const pollAbort = useRef<AbortController | null>(null);
  /** Bumped on unmount / new enqueue so a stale poll cannot clear busy or overwrite results. */
  const pollGeneration = useRef(0);

  useEffect(() => {
    return () => {
      pollGeneration.current += 1;
      pollAbort.current?.abort();
      pollAbort.current = null;
      setBusy(false);
    };
  }, [setBusy]);

  const steps =
    kind === "monte-carlo"
      ? [t("sim.editor.expStepDesign"), t("sim.editor.expStepMc"), t("sim.editor.expStepRun")]
      : kind === "sensitivity"
        ? [t("sim.editor.expStepDesign"), t("sim.editor.expStepSensitivity"), t("sim.editor.expStepRun")]
        : kind === "crn-compare"
          ? [t("sim.editor.expStepDesign"), t("sim.editor.expStepCrn"), t("sim.editor.expStepRun")]
          : [t("sim.editor.expStepDesign"), t("sim.editor.expStepOpt"), t("sim.editor.expStepRun")];

  const pollExperiment = useCallback(
    async (id: string): Promise<Record<string, unknown>> => {
      pollAbort.current?.abort();
      const controller = new AbortController();
      pollAbort.current = controller;
      for (let i = 0; i < 1800; i++) {
        if (controller.signal.aborted) {
          throw new Error("poll aborted");
        }
        await new Promise((r) => setTimeout(r, 1000));
        if (controller.signal.aborted) {
          throw new Error("poll aborted");
        }
        const row = await request<Record<string, unknown>>(`/api/v1/sim/experiments/${id}`);
        if (controller.signal.aborted) {
          throw new Error("poll aborted");
        }
        const status = String(row.status ?? "");
        onStatus(t("sim.editor.expQueued", { status, experimentId: id }));
        if (TERMINAL.has(status)) {
          return row;
        }
      }
      throw new Error("experiment poll timeout");
    },
    [onStatus, t],
  );

  async function enqueue() {
    const gen = ++pollGeneration.current;
    setBusy(true);
    setResultText("");
    setExperimentId("");
    setJobId("");
    try {
      const document = JSON.parse(documentText) as Record<string, unknown>;
      await request(`/api/v1/sim/models/by-path?path=${encodeURIComponent(modelPath)}`, {
        method: "PUT",
        body: JSON.stringify(document),
      });
      if (gen !== pollGeneration.current) {
        return;
      }
      const baseParams = parseNumberMap(baseParamsJson);
      let body: Record<string, unknown>;
      let path: string;
      if (kind === "monte-carlo") {
        path = "/api/v1/sim/experiments/monte-carlo";
        body = {
          modelPath,
          baseParams,
          baseSeed,
          seedPolicy,
          stopRule,
          primaryKpi,
          ciHalfWidthTarget: ciHalfWidth,
          minReplications,
          maxReplications,
          useParallel,
        };
      } else if (kind === "sensitivity") {
        path = "/api/v1/sim/experiments/sensitivity";
        const levels = parseLevels(factorLevels);
        if (!factorName.trim() || levels.length === 0) {
          throw new Error("factor name and levels required");
        }
        body = {
          modelPath,
          baseParams,
          baseSeed,
          seedPolicy,
          replicationsPerLevel: repsPerLevel,
          factors: [{ parameterName: factorName.trim(), levels }],
          useParallel,
        };
      } else if (kind === "crn-compare") {
        path = "/api/v1/sim/experiments/crn-compare";
        body = {
          modelPath,
          baseParams,
          paramsA: parseNumberMap(paramsAJson),
          paramsB: parseNumberMap(paramsBJson),
          baseSeed,
          primaryKpi,
          replications: maxReplications,
          useParallel,
        };
      } else {
        path = "/api/v1/sim/experiments/optimizer/plan";
        const levels = parseLevels(factorLevels);
        body = {
          modelPath,
          method: optMethod,
          sense: optSense,
          primaryKpi,
          baseSeed,
          replicationsPerCandidate: repsPerLevel,
          useParallel,
          factors:
            optMethod === "GRID"
              ? [{ parameterName: factorName.trim() || "craneCount", levels }]
              : undefined,
          continuousBounds:
            optMethod !== "GRID"
              ? [
                  {
                    parameterName: factorName.trim() || "craneCount",
                    min: levels[0] ?? 1,
                    max: levels[levels.length - 1] ?? 10,
                  },
                ]
              : undefined,
        };
      }
      const res = await request<Record<string, unknown>>(path, {
        method: "POST",
        body: JSON.stringify(body),
      });
      const expId = String(res.experimentId ?? "");
      const jid = String(res.jobId ?? "");
      setExperimentId(expId);
      setJobId(jid);
      setStep(2);
      onStatus(t("sim.editor.expQueued", { status: String(res.status ?? "QUEUED"), experimentId: expId }));
      if (expId) {
        const finalRow = await pollExperiment(expId);
        if (gen !== pollGeneration.current) {
          return;
        }
        setResultText(JSON.stringify(finalRow, null, 2));
      } else if (gen === pollGeneration.current) {
        setResultText(JSON.stringify(res, null, 2));
      }
    } catch (e) {
      if (gen !== pollGeneration.current || (e instanceof Error && e.message === "poll aborted")) {
        return;
      }
      onStatus(e instanceof Error ? e.message : String(e));
    } finally {
      if (gen === pollGeneration.current) {
        setBusy(false);
      }
    }
  }

  return (
    <div style={{ flex: 1, border: "1px solid #ddd", padding: 12, fontSize: 13, overflow: "auto" }}>
      <p style={{ color: "#666", marginTop: 0 }}>{t("sim.editor.expHint")}</p>
      <div style={{ display: "flex", gap: 6, flexWrap: "wrap", marginBottom: 12 }}>
        {steps.map((label, i) => (
          <button
            key={label}
            type="button"
            onClick={() => setStep(i)}
            style={{
              fontWeight: step === i ? 600 : 400,
              borderBottom: step === i ? `2px solid ${ACCENT}` : "2px solid transparent",
              background: "transparent",
              borderTop: "none",
              borderLeft: "none",
              borderRight: "none",
              padding: "4px 8px",
              cursor: "pointer",
            }}
          >
            {i + 1}. {label}
          </button>
        ))}
      </div>

      {step === 0 ? (
        <div style={{ display: "flex", flexDirection: "column", gap: 10, maxWidth: 520 }}>
          <label>
            {t("sim.editor.expKind")}{" "}
            <select
              value={kind}
              onChange={(e) => {
                setKind(e.target.value as DesignKind);
                setStep(0);
              }}
            >
              <option value="monte-carlo">{t("sim.editor.expMonteCarlo")}</option>
              <option value="sensitivity">{t("sim.editor.expSensitivity")}</option>
              <option value="crn-compare">{t("sim.editor.expCrn")}</option>
              <option value="optimizer">{t("sim.editor.expOptimizer")}</option>
            </select>
          </label>
          <label>
            {t("sim.editor.expBaseSeed")}{" "}
            <input
              type="number"
              value={baseSeed}
              onChange={(e) => setBaseSeed(Number(e.target.value) || 1)}
              style={{ width: 96 }}
            />
          </label>
          <label>
            {t("sim.editor.expPrimaryKpi")}{" "}
            <input value={primaryKpi} onChange={(e) => setPrimaryKpi(e.target.value)} style={{ width: 180 }} />
          </label>
          <label>
            <input
              type="checkbox"
              checked={useParallel}
              onChange={(e) => setUseParallel(e.target.checked)}
            />{" "}
            {t("sim.editor.expUseParallel")}
          </label>
          <label>
            {t("sim.editor.expBaseParams")}
            <textarea
              value={baseParamsJson}
              onChange={(e) => setBaseParamsJson(e.target.value)}
              rows={3}
              spellCheck={false}
              style={{ display: "block", width: "100%", fontFamily: "ui-monospace, Menlo, monospace", fontSize: 11 }}
            />
          </label>
          <button type="button" onClick={() => setStep(1)} style={{ alignSelf: "flex-start" }}>
            {t("sim.editor.expNext")}
          </button>
        </div>
      ) : null}

      {step === 1 && kind === "monte-carlo" ? (
        <div style={{ display: "flex", flexDirection: "column", gap: 10, maxWidth: 520 }}>
          <label>
            {t("sim.editor.expStopRule")}{" "}
            <select value={stopRule} onChange={(e) => setStopRule(e.target.value as "FIXED" | "CI_HALFWIDTH")}>
              <option value="FIXED">FIXED</option>
              <option value="CI_HALFWIDTH">CI_HALFWIDTH</option>
            </select>
          </label>
          <label>
            {t("sim.editor.expSeedPolicy")}{" "}
            <select value={seedPolicy} onChange={(e) => setSeedPolicy(e.target.value as "INDEPENDENT" | "CRN")}>
              <option value="INDEPENDENT">INDEPENDENT</option>
              <option value="CRN">CRN</option>
            </select>
          </label>
          <label>
            {t("sim.editor.expMinReps")}{" "}
            <input
              type="number"
              min={1}
              value={minReplications}
              onChange={(e) => setMinReplications(Number(e.target.value) || 1)}
              style={{ width: 80 }}
            />
          </label>
          <label>
            {t("sim.editor.expMaxReps")}{" "}
            <input
              type="number"
              min={1}
              value={maxReplications}
              onChange={(e) => setMaxReplications(Number(e.target.value) || 1)}
              style={{ width: 80 }}
            />
          </label>
          <label>
            {t("sim.editor.expCiHalf")}{" "}
            <input
              type="number"
              step={0.01}
              value={ciHalfWidth}
              onChange={(e) => setCiHalfWidth(Number(e.target.value) || 0)}
              style={{ width: 80 }}
            />
          </label>
          <div style={{ display: "flex", gap: 8 }}>
            <button type="button" onClick={() => setStep(0)}>
              {t("sim.editor.expBack")}
            </button>
            <button type="button" disabled={busy} onClick={() => void enqueue()}>
              {t("sim.editor.expEnqueue")}
            </button>
          </div>
        </div>
      ) : null}

      {step === 1 && kind === "sensitivity" ? (
        <div style={{ display: "flex", flexDirection: "column", gap: 10, maxWidth: 520 }}>
          <label>
            {t("sim.editor.expFactorName")}{" "}
            <input value={factorName} onChange={(e) => setFactorName(e.target.value)} style={{ width: 160 }} />
          </label>
          <label>
            {t("sim.editor.expFactorLevels")}{" "}
            <input value={factorLevels} onChange={(e) => setFactorLevels(e.target.value)} style={{ width: 200 }} />
          </label>
          <label>
            {t("sim.editor.expRepsPerLevel")}{" "}
            <input
              type="number"
              min={1}
              value={repsPerLevel}
              onChange={(e) => setRepsPerLevel(Number(e.target.value) || 1)}
              style={{ width: 80 }}
            />
          </label>
          <label>
            {t("sim.editor.expSeedPolicy")}{" "}
            <select value={seedPolicy} onChange={(e) => setSeedPolicy(e.target.value as "INDEPENDENT" | "CRN")}>
              <option value="INDEPENDENT">INDEPENDENT</option>
              <option value="CRN">CRN</option>
            </select>
          </label>
          <div style={{ display: "flex", gap: 8 }}>
            <button type="button" onClick={() => setStep(0)}>
              {t("sim.editor.expBack")}
            </button>
            <button type="button" disabled={busy} onClick={() => void enqueue()}>
              {t("sim.editor.expEnqueue")}
            </button>
          </div>
        </div>
      ) : null}

      {step === 1 && kind === "crn-compare" ? (
        <div style={{ display: "flex", flexDirection: "column", gap: 10, maxWidth: 520 }}>
          <label>
            {t("sim.editor.expParamsA")}
            <textarea
              value={paramsAJson}
              onChange={(e) => setParamsAJson(e.target.value)}
              rows={3}
              spellCheck={false}
              style={{ display: "block", width: "100%", fontFamily: "ui-monospace, Menlo, monospace", fontSize: 11 }}
            />
          </label>
          <label>
            {t("sim.editor.expParamsB")}
            <textarea
              value={paramsBJson}
              onChange={(e) => setParamsBJson(e.target.value)}
              rows={3}
              spellCheck={false}
              style={{ display: "block", width: "100%", fontFamily: "ui-monospace, Menlo, monospace", fontSize: 11 }}
            />
          </label>
          <label>
            {t("sim.editor.expMaxReps")}{" "}
            <input
              type="number"
              min={1}
              value={maxReplications}
              onChange={(e) => setMaxReplications(Number(e.target.value) || 1)}
              style={{ width: 80 }}
            />
          </label>
          <div style={{ display: "flex", gap: 8 }}>
            <button type="button" onClick={() => setStep(0)}>
              {t("sim.editor.expBack")}
            </button>
            <button type="button" disabled={busy} onClick={() => void enqueue()}>
              {t("sim.editor.expEnqueue")}
            </button>
          </div>
        </div>
      ) : null}

      {step === 1 && kind === "optimizer" ? (
        <div style={{ display: "flex", flexDirection: "column", gap: 10, maxWidth: 520 }}>
          <label>
            {t("sim.editor.expOptMethod")}{" "}
            <select value={optMethod} onChange={(e) => setOptMethod(e.target.value as "GRID" | "GA" | "CMA_ES")}>
              <option value="GRID">GRID</option>
              <option value="GA">GA</option>
              <option value="CMA_ES">CMA_ES (lab)</option>
            </select>
          </label>
          <label>
            {t("sim.editor.expOptSense")}{" "}
            <select value={optSense} onChange={(e) => setOptSense(e.target.value as "MINIMIZE" | "MAXIMIZE")}>
              <option value="MINIMIZE">MINIMIZE</option>
              <option value="MAXIMIZE">MAXIMIZE</option>
            </select>
          </label>
          <label>
            {t("sim.editor.expFactorName")}{" "}
            <input value={factorName} onChange={(e) => setFactorName(e.target.value)} style={{ width: 160 }} />
          </label>
          <label>
            {t("sim.editor.expFactorLevels")}{" "}
            <input value={factorLevels} onChange={(e) => setFactorLevels(e.target.value)} style={{ width: 200 }} />
          </label>
          <label>
            {t("sim.editor.expRepsPerLevel")}{" "}
            <input
              type="number"
              min={1}
              value={repsPerLevel}
              onChange={(e) => setRepsPerLevel(Number(e.target.value) || 1)}
              style={{ width: 80 }}
            />
          </label>
          <div style={{ display: "flex", gap: 8 }}>
            <button type="button" onClick={() => setStep(0)}>
              {t("sim.editor.expBack")}
            </button>
            <button type="button" disabled={busy} onClick={() => void enqueue()}>
              {t("sim.editor.expEnqueue")}
            </button>
          </div>
        </div>
      ) : null}

      {step === 2 ? (
        <div>
          <div style={{ color: "#444", marginBottom: 8 }}>
            experimentId={experimentId || "—"} · jobId={jobId || "—"}
          </div>
          <p style={{ color: "#666" }}>{t("sim.editor.expPollHint")}</p>
          {resultText ? (
            <pre style={{ background: "#f6f6f6", padding: 8, maxHeight: 320, overflow: "auto", fontSize: 12 }}>
              {resultText}
            </pre>
          ) : (
            <div style={{ color: "#666" }}>{busy ? t("action.running") : t("sim.editor.expWaiting")}</div>
          )}
          <button type="button" style={{ marginTop: 8 }} onClick={() => setStep(0)} disabled={busy}>
            {t("sim.editor.expBack")}
          </button>
        </div>
      ) : null}
    </div>
  );
}
