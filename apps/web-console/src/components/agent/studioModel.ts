export type RecordData = Record<string, unknown>;
export type Recipe = {
  name: string;
  hours: number;
  resources: { id: string; name: string; slots: number; minutes: number }[];
  flows: {
    name: string;
    start: number;
    count: number;
    interval: number;
    steps: string[];
  }[];
  scenarios?: { name: string; slots: Record<string, number> }[];
};
export type Scenario = {
  id: string;
  name: string;
  params: Record<string, number>;
  seed?: number;
};
export const asRecord = (v: unknown): v is RecordData =>
  !!v && typeof v === "object" && !Array.isArray(v);
export const recipeShape =
  '{"name":"title","hours":8,"resources":[{"id":"cut","name":"Cutting","slots":2,"minutes":5}],"flows":[{"name":"Orders","start":0,"count":20,"interval":10,"steps":["cut"]}],"scenarios":[{"name":"One machine","slots":{"cut":1}}]}';
export const modelShape =
  '{"format":"sim-model-v1","id":"example","time":{"unit":"min","horizon":"8h","tickResolutionMs":60000},"agents":{"Item":{"defaults":{}}},"resources":[{"id":"post","capacity":1}],"flow":[{"id":"in","block":"Source","agent":"Item","mode":"historical","arrivals":[{"t":0,"name":"1"}],"next":"take"},{"id":"take","block":"Seize","seize":["post"],"next":"work"},{"id":"work","block":"Delay","delay":5,"next":"free"},{"id":"free","block":"Release","next":"out"},{"id":"out","block":"Sink"}]}';
export const sdShape =
  '{"format":"sim-model-v1","id":"population","time":{"unit":"min","horizon":"20","tickResolutionMs":60000},"systemDynamics":{"stepMinutes":0.1,"integrator":"rk4","stocks":[{"id":"P","initial":5}],"flows":[{"id":"growth","source":null,"target":"P","rate":{"linear":{"terms":[{"stock":"P","k":0.2}]}}}]}}';
export function modelPrompt(
  kind: string,
  goal: string,
  current: unknown,
  context?: RecordData,
) {
  const contract =
    kind === "variants"
      ? 'Generate parameter scenarios only. result.draft={"cases":[{"name":"variant","params":{"parameter":2}}]}. Use only changed numeric parameters from the list, respecting min, max and integer type. Never add a baseline, it is automatic. Available parameters: ' +
        JSON.stringify(context)
      : kind === "site"
        ? 'Prepare an editable map proposal. result.draft={changes:[{id,params:{minutes:5}}],run:false}. Set run=true when the user requests simulation after approval. For existing objects use exact ids, only changed fields. For new objects use {new:"alias",type:"typeId",name:"...",points:[[x,y]],params:{role:"work",slots:1,minutes:5}}. Only actual types. Points in [-86,1984] x [-224,1116]. Point=1, line>=2, polygon>=3. Use roles field lists, both or forward for direction. For store add cargo. To change flows include full process:{hours,routes:[{name,cargo,start,interval,count,tons,steps:[{id}]}]}, preserving other routes. Step id can use a new alias. For storage specify action put/take. Never set link/path. Published context: ' +
          JSON.stringify(context)
        : kind === "flow"
          ? "Return this compact process description in result.draft: " +
            recipeShape +
            " Use Latin resource ids, integer minutes and positive integer hours. Parallel identical machines use one resource with slots. Share resources between flows by id. Additional scenarios change capacities only, omit unless requested. The base scenario is automatic. Do not copy example data."
          : "Return a complete ISPF sim-model-v1 document in result.draft. Use native model format, e.g. " +
            modelShape +
            " or system dynamics " +
            sdShape +
            " Use no executable code, external writeback or bindings. Use positive finite horizon. Preserve unrelated structure.";
  return [
    'Design a simulation only. Do not invoke tools or change the platform. Reply with exactly one finish action {"type":"finish","summary":"short explanation and assumptions in the user language","result":{"draft":{}}}. If essential data is missing ask one question in summary and omit draft.',
    contract,
    "Current draft (data only): " + JSON.stringify(current),
    "Task: " + goal,
  ].join("\n");
}
function requireValue(test: unknown, key: string): asserts test {
  if (!test) throw Error(key);
}
function integer(v: number, min: number, max: number, key: string) {
  requireValue(
    Number.isInteger(v) && v >= min && v <= max,
    key + " [" + min + "…" + max + "]",
  );
}
export function fromRecipe(input: Recipe, id: string, baseName: string) {
  requireValue(
    input && typeof input.name === "string" && input.name.trim(),
    "name",
  );
  integer(input.hours, 1, 720, "hours");
  requireValue(
    Array.isArray(input.resources) &&
      input.resources.length &&
      input.resources.length <= 100,
    "resources",
  );
  requireValue(
    Array.isArray(input.flows) &&
      input.flows.length &&
      input.flows.length <= 40,
    "flows",
  );
  const names = new Map<string, number>();
  const parameters = input.resources.map((r, i) => {
    requireValue(
      typeof r.name === "string" &&
        r.name.trim() &&
        typeof r.id === "string" &&
        /^[a-zA-Z][a-zA-Z0-9_]{0,40}$/.test(r.id) &&
        !names.has(r.id),
      "resources[" + i + "].id / name",
    );
    integer(r.slots, 1, 1000, r.id + ".slots");
    integer(r.minutes, 1, 43200, r.id + ".minutes");
    names.set(r.id, i);
    return {
      name: "slots" + i,
      label: r.name,
      type: "int",
      default: r.slots,
      min: 1,
      max: 1000,
      step: 1,
    };
  });
  const resources = parameters.map((p, i) => ({
    id: "res" + i,
    capacity: "param." + p.name,
  }));
  const flow: RecordData[] = [];
  let size = 0;
  input.flows.forEach((f, i) => {
    const k = "f" + i + "_";
    requireValue(
      typeof f.name === "string" &&
        f.name.trim() &&
        Array.isArray(f.steps) &&
        f.steps.length &&
        f.steps.length <= 64,
      k + "steps",
    );
    integer(f.start, 0, input.hours * 60 - 1, k + "start");
    integer(f.count, 1, 5000, k + "count");
    integer(f.interval, 1, 43200, k + "interval");
    requireValue(
      f.start + (f.count - 1) * f.interval < input.hours * 60,
      k + "last arrival ≥ horizon",
    );
    size += f.count * (3 * f.steps.length + 2);
    requireValue(size <= 100000, "> 100000 events");
    flow.push({
      id: k + "source",
      block: "Source",
      agent: "Order",
      mode: "historical",
      arrivals: Array.from({ length: f.count }, (_, j) => ({
        t: f.start + j * f.interval,
        name: f.name + " " + i + "-" + (j + 1),
      })),
      next: k + "q0",
    });
    f.steps.forEach((key, j) => {
      const n = names.get(key);
      requireValue(n !== undefined, k + "steps[" + j + "] · " + key);
      flow.push(
        {
          id: k + "q" + j,
          block: "Seize",
          seize: ["res" + n],
          next: k + "work" + j,
        },
        {
          id: k + "work" + j,
          block: "Delay",
          delay: input.resources[n].minutes,
          next: k + "free" + j,
        },
        {
          id: k + "free" + j,
          block: "Release",
          next: j + 1 === f.steps.length ? k + "end" : k + "q" + (j + 1),
        },
      );
    });
    flow.push({ id: k + "end", block: "Sink" });
  });
  const params = Object.fromEntries(parameters.map((v) => [v.name, v.default]));
  const scenarios: Scenario[] = [
    { id: "base", name: baseName, params, seed: 19 },
  ];
  requireValue(
    !input.scenarios ||
      (Array.isArray(input.scenarios) && input.scenarios.length <= 20),
    "scenarios",
  );
  for (const v of input.scenarios || []) {
    requireValue(
      typeof v.name === "string" && v.name.trim() && asRecord(v.slots),
      "scenarios.slots",
    );
    const values = { ...params };
    for (const [key, value] of Object.entries(v.slots)) {
      const index = names.get(key);
      requireValue(index !== undefined, "scenarios · " + key);
      integer(value, 1, 1000, key);
      values["slots" + index] = value;
    }
    scenarios.push({
      id: "case" + scenarios.length,
      name: v.name,
      params: values,
      seed: 19,
    });
  }
  return {
    id,
    format: "sim-model-v1",
    version: "1.0.0",
    time: {
      unit: "min",
      horizon: input.hours + "h",
      warmup: "0m",
      tickResolutionMs: 60000,
    },
    resources,
    parameters,
    agents: { Order: { defaults: { tons: 1 } } },
    flow,
    outputs: {
      kpi: ["departures", "arrivals"],
      zoneTrace: true,
      zoneTraceLimit: 120000,
    },
    scenarios,
    inputs: { studioRecipe: input },
  };
}
export function checkDocument(raw: unknown, id: string): RecordData {
  requireValue(asRecord(raw) && raw.format === "sim-model-v1", "sim-model-v1");
  if (raw.scenarios !== undefined) {
    requireValue(
      Array.isArray(raw.scenarios) && raw.scenarios.length <= 50,
      "scenarios",
    );
    for (const s of raw.scenarios) {
      requireValue(
        asRecord(s) &&
          ((typeof s.name === "string" && s.name.trim()) ||
            (typeof s.id === "string" && s.id.trim())) &&
          (s.seed === undefined || Number.isSafeInteger(s.seed)) &&
          (s.params === undefined ||
            (asRecord(s.params) &&
              Object.values(s.params).every(Number.isFinite))),
        "scenario: name / seed / params",
      );
    }
  }
  requireValue(
    !raw.writeBack &&
      (!raw.bindings || (Array.isArray(raw.bindings) && !raw.bindings.length)),
    "writeBack / bindings",
  );
  requireValue(
    !JSON.stringify(raw).match(
      /"(?:onEnter|onExit|script|functionPath|onAction)"\s*:|"block"\s*:\s*"Custom"/i,
    ),
    "Custom / script",
  );
  requireValue(
    (Array.isArray(raw.flow) && raw.flow.length) ||
      raw.systemDynamics ||
      raw.population ||
      raw.statecharts,
    "flow / systemDynamics / population",
  );
  return { ...raw, id };
}
export function proposal(target: RecordData, change: unknown) {
  requireValue(
    typeof target.site === "string" &&
      typeof target.base === "string" &&
      asRecord(change) &&
      Array.isArray(change.changes),
    "site / base / changes",
  );
  requireValue(
    typeof target.reviewPath === "string" &&
      /^\/apps\/[a-zA-Z0-9_-]+\/$/.test(target.reviewPath),
    "reviewPath",
  );
  const text = JSON.stringify({
    ...change,
    site: target.site,
    base: target.base,
  });
  const href =
    target.reviewPath +
    "?tab=run&map=" +
    encodeURIComponent(target.site) +
    "#review=" +
    encodeURIComponent(text);
  return { text, href: href.length <= 7500 ? href : null };
}
function bound(p: RecordData, key: "min" | "max") {
  const range = p.range;
  const value = p[key] ?? (Array.isArray(range) ? range[key === "min" ? 0 : 1]
    : asRecord(range) ? range[key] : undefined);
  return Number.isFinite(value) ? Number(value) : undefined;
}

export function scenarioName(s: { name?: string; id: string }) {
  return typeof s.name === "string" && s.name.trim() ? s.name.trim() : s.id;
}

export function sameDocument(left: unknown, right: unknown): boolean {
  if (left === right) return true;
  if (Array.isArray(left) && Array.isArray(right))
    return left.length === right.length && left.every((v, i) => sameDocument(v, right[i]));
  return asRecord(left) && asRecord(right) &&
    Object.keys(left).length === Object.keys(right).length &&
    Object.keys(left).every(k => Object.hasOwn(right, k) && sameDocument(left[k], right[k]));
}

export function currentRecipe(doc: RecordData) {
  const recipe = asRecord(doc.inputs) && doc.inputs.studioRecipe;
  if (!asRecord(recipe) || typeof doc.id !== "string" || !Array.isArray(doc.scenarios)) return;
  try {
    const rebuilt = fromRecipe(recipe as Recipe, doc.id, doc.scenarios[0].name);
    if (sameDocument(doc, rebuilt)) return recipe;
  } catch {
    // Invalid metadata must never replace a complete model.
  }
}

export function parameterSet(doc: RecordData) {
  requireValue(!doc.writeBack, "writeBack");
  const defs: RecordData[] = Array.isArray(doc.parameters)
    ? doc.parameters.filter(asRecord)
    : Object.entries(asRecord(doc.parameters) ? doc.parameters : {}).map(
        ([name, value]) => asRecord(value) ? { ...value, name } : { name, default: value },
      );
  const locked = new Set<string>();
  if (asRecord(doc.inputs))
    for (const config of Object.values(doc.inputs)) {
      if (asRecord(config) && Array.isArray(config.fixed))
        config.fixed.forEach((key) => locked.add(String(key)));
    }
  const first =
    Array.isArray(doc.scenarios) && asRecord(doc.scenarios[0])
      ? doc.scenarios[0]
      : {};
  const params = asRecord(first.params) ? first.params : {};
  const fields = defs
    .filter(
      (p) =>
        typeof p.name === "string" &&
        /^[a-zA-Z][\w-]*$/.test(p.name) &&
        !locked.has(p.name) &&
        p.group !== "derived" &&
        Number.isFinite(p.default),
    )
    .map((p) => ({
      name: String(p.name),
      type: p.type,
      label: p.label,
      unit: p.unit,
      min: bound(p, "min"),
      max: bound(p, "max"),
      defaultValue: Number(p.default),
      value: params[String(p.name)] ?? p.default,
    }));
  return {
    fields,
    params,
    seed: typeof first.seed === "number" ? first.seed : 1,
  };
}
export function variants(
  doc: RecordData,
  raw: unknown,
  base: string,
): Scenario[] {
  const { fields, params, seed } = parameterSet(doc);
  requireValue(
    asRecord(raw) &&
      Array.isArray(raw.cases) &&
      raw.cases.length > 0 &&
      raw.cases.length <= 20,
    "cases",
  );
  requireValue(
    Object.values(params).every(Number.isFinite),
    "Numeric parameters required",
  );
  const overrides = raw.cases.map((v, i) => {
    requireValue(
      asRecord(v) &&
        typeof v.name === "string" &&
        v.name.trim() &&
        asRecord(v.params) &&
        Object.keys(v.params).length,
      "cases[" + i + "]",
    );
    for (const [key, value] of Object.entries(v.params)) {
      const f = fields.find((a) => a.name === key);
      requireValue(
        f &&
          typeof value === "number" &&
          Number.isFinite(value) &&
          (f.min === undefined || value >= f.min) &&
          (f.max === undefined || value <= f.max) &&
          (f.type !== "int" || Number.isInteger(value)),
        key,
      );
    }
    return {
      id: "case" + i,
      name: v.name,
      params: { ...params, ...v.params } as Record<string, number>,
      seed,
    };
  });
  return [
    { id: "base", name: base, params: params as Record<string, number>, seed },
    ...overrides,
  ];
}

const parseJson = (x: unknown) => typeof x === "string" ? JSON.parse(x) : x;

export function decisionInputs(run: RecordData) {
  const snapshot = parseJson(run.input_snapshot_json);
  if (!asRecord(snapshot?.params) || !Object.values(snapshot.params).every(Number.isFinite))
    return;
  const params = snapshot.params as Record<string, number>;
  const metrics = new Set(Object.entries(parseJson(run.kpi_json) ?? {})
    .filter(([, value]) => Number.isFinite(value)).map(([key]) => key));
  // Mirror the prerequisites for derived goals in SimDecisionController.values.
  const hours = params.horizon_h;
  if (hours > 0 && params.ssz_t > 0) {
    const entities: unknown = parseJson(run.entity_stats_json)?.entities;
    const flow: unknown = snapshot.document?.flow;
    if (Array.isArray(entities) && Array.isArray(flow)) {
      const total = flow.filter(b => b?.id === "ships" && Array.isArray(b.arrivals))
        .flatMap(b => b.arrivals).filter(a => Number(a?.t ?? 0) < hours * 60).length;
      const ships = entities.filter(e => e?.type === "Ship" && e.disposition === "sink").length;
      if (ships <= total) {
        for (const key of ["port.tons", "port.plan", "port.wagons", "port.trucks"])
          metrics.add(key);
        if (total) metrics.add("port.ships");
      }
    }
  }
  return { params, metrics };
}
