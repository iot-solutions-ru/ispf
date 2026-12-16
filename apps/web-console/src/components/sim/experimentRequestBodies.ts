export type DesignKind = "monte-carlo" | "sensitivity" | "crn-compare" | "optimizer";

export type ExperimentEnqueueInput = {
  kind: DesignKind;
  modelPath: string;
  baseParams: Record<string, number>;
  baseSeed: number;
  primaryKpi: string;
  seedPolicy: "INDEPENDENT" | "CRN";
  stopRule: "FIXED" | "CI_HALFWIDTH";
  ciHalfWidth: number;
  minReplications: number;
  maxReplications: number;
  useParallel: boolean;
  factorName: string;
  factorLevels: number[];
  repsPerLevel: number;
  paramsA: Record<string, number>;
  paramsB: Record<string, number>;
  optMethod: "GRID" | "GA" | "CMA_ES";
  optSense: "MINIMIZE" | "MAXIMIZE";
};

export type ExperimentEnqueuePlan = {
  path: string;
  body: Record<string, unknown>;
};

export function coerceFiniteNumber(v: unknown, key: string): number {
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

export function parseNumberMap(raw: string): Record<string, number> {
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

export function parseLevels(raw: string): number[] {
  return raw
    .split(/[,;\s]+/)
    .map((s) => s.trim())
    .filter(Boolean)
    .map(Number)
    .filter((n) => Number.isFinite(n));
}

/** Sorted min/max for continuous optimizer bounds (input order must not matter). */
export function continuousBoundFromLevels(
  parameterName: string,
  levels: number[],
): { parameterName: string; min: number; max: number } {
  if (levels.length === 0) {
    throw new Error("factor levels required");
  }
  const sorted = [...levels].sort((a, b) => a - b);
  return { parameterName, min: sorted[0], max: sorted[sorted.length - 1] };
}

/** Build REST path + body for the four E3 design endpoints (pure; unit-tested). */
export function buildExperimentEnqueue(input: ExperimentEnqueueInput): ExperimentEnqueuePlan {
  const {
    kind,
    modelPath,
    baseParams,
    baseSeed,
    primaryKpi,
    seedPolicy,
    stopRule,
    ciHalfWidth,
    minReplications,
    maxReplications,
    useParallel,
    factorName,
    factorLevels,
    repsPerLevel,
    paramsA,
    paramsB,
    optMethod,
    optSense,
  } = input;

  if (kind === "monte-carlo") {
    return {
      path: "/api/v1/sim/experiments/monte-carlo",
      body: {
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
      },
    };
  }

  if (kind === "sensitivity") {
    if (!factorName.trim() || factorLevels.length === 0) {
      throw new Error("factor name and levels required");
    }
    return {
      path: "/api/v1/sim/experiments/sensitivity",
      body: {
        modelPath,
        baseParams,
        baseSeed,
        seedPolicy,
        replicationsPerLevel: repsPerLevel,
        factors: [{ parameterName: factorName.trim(), levels: factorLevels }],
        useParallel,
      },
    };
  }

  if (kind === "crn-compare") {
    return {
      path: "/api/v1/sim/experiments/crn-compare",
      body: {
        modelPath,
        baseParams,
        paramsA,
        paramsB,
        baseSeed,
        primaryKpi,
        replications: maxReplications,
        useParallel,
      },
    };
  }

  const name = factorName.trim();
  if (!name) {
    throw new Error("factor name required");
  }
  if (optMethod === "GRID") {
    if (factorLevels.length === 0) {
      throw new Error("factor levels required");
    }
    return {
      path: "/api/v1/sim/experiments/optimizer/plan",
      body: {
        modelPath,
        method: optMethod,
        sense: optSense,
        primaryKpi,
        baseSeed,
        replicationsPerCandidate: repsPerLevel,
        useParallel,
        factors: [{ parameterName: name, levels: factorLevels }],
      },
    };
  }

  return {
    path: "/api/v1/sim/experiments/optimizer/plan",
    body: {
      modelPath,
      method: optMethod,
      sense: optSense,
      primaryKpi,
      baseSeed,
      replicationsPerCandidate: repsPerLevel,
      useParallel,
      continuousBounds: [continuousBoundFromLevels(name, factorLevels)],
    },
  };
}
