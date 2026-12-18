import { DecisionBuilder } from "./DecisionBuilder";
import { StudioScenarios } from "./StudioScenarios";
import { lazy, Suspense, useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import {
  createAgentSession,
  sendAgentMessage,
  isAgentAcceptedResponse,
  waitForAgentTurnCompletion,
} from "../../api/ai";
import { request } from "../../api/httpClient";
import {
  asRecord,
  checkDocument,
  currentRecipe,
  sameDocument,
  scenarioName,
  fromRecipe,
  modelPrompt,
  parameterSet,
  variants,
  proposal,
  type Recipe,
  type RecordData,
  type Scenario,
} from "./studioModel";
import "./studioModel.css";
const Editor = lazy(() =>
  import("../sim/SimModelEditorPanel").then((m) => ({
    default: m.SimModelEditorPanel,
  })),
);
type Item = { path: string; displayName?: string };
type Kind = "flow" | "native" | "site" | "variants";
type Saved = { document: RecordData; path: string; scenarios: Scenario[] };
const uid = () =>
  "studio-" + crypto.randomUUID().replaceAll("-", "").slice(0, 16);
const initial = new URLSearchParams(location.search).get("site") || "";
const initialSite = /^[a-f0-9-]{36}$/.test(initial)
  ? "root.platform.instances.site-" + initial.replaceAll("-", "")
  : "";
const json = (v: unknown) => JSON.stringify(v, null, 2);
const post = <T,>(url: string, doc: unknown) =>
  request<T>("/api/v1/sim/" + url, {
    method: "POST",
    body: JSON.stringify(doc),
  });
const objects = (parent: string) =>
  request<Item[]>("/api/v1/objects?parent=" + parent);
const label = (o: Item) => o.displayName || o.path.split(".").at(-1);
const detail = (path: string) =>
  request<{ value: { rows: { value: string }[] } }>(
    "/api/v1/objects/by-path/variables/detail?path=" +
      encodeURIComponent(path) +
      "&name=modelContext",
  ).then((v) => JSON.parse(v.value.rows[0].value) as RecordData);
const getModel = (path: string) =>
  request<{ document: RecordData }>(
    "/api/v1/sim/models/by-path?path=" + encodeURIComponent(path),
  ).then((r) => r.document);
export default function AiStudioModelsTab() {
  const { t, i18n } = useTranslation("ai");
  const l = (k: string) => t("models." + k);
  const [kind, choose] = useState<Kind>(initialSite ? "site" : "flow");
  const [sites, setSites] = useState<Item[]>([]),
    [models, setModels] = useState<Item[]>([]),
    [site, setSite] = useState(initialSite),
    [source, select] = useState("");
  const [goal, edit] = useState(""),
    [text, write] = useState(""),
    [id, identify] = useState(uid),
    [summary, explain] = useState("");
  const [busy, wait] = useState(""),
    [notice, say] = useState(""),
    [error, warn] = useState("");
  const [saved, save] = useState<Saved | null>(null),
    [showEditor, show] = useState(false),
    [link, review] = useState<{ text: string; href: string | null } | null>(
      null,
    );
  const [base, setBase] = useState(""),
    [runs, record] = useState<{ name: string; id: string; result: string }[]>(
      [],
    );
  const [original, remember] = useState<RecordData | null>(null);
  const mounted = useRef(false);
  const [watch, setWatch] = useState<AbortController | null>(null);
  useEffect(() => () => watch?.abort(), [watch]);
  useEffect(() => {
    mounted.current = true;
    let alive = true;
    Promise.all([
      objects("root.platform.instances"),
      objects("root.platform.sim-models"),
    ])
      .then(([a, b]) => {
        if (alive) {
          setSites(
            a.filter((x) => x.path.startsWith("root.platform.instances.site-")),
          );
          setModels(current => [...current, ...b.filter(item =>
            !current.some(saved => saved.path === item.path))]);
        }
      })
      .catch((e) => {
        if (alive) warn(String(e));
      });
    return () => {
      alive = false;
      mounted.current = false;
    };
  }, []);
  const [historyRows, setHistory] = useState<RecordData[]>([]);
  const [more, setMore] = useState(false);
  async function archive(path: string, offset = 0) {
    const rows = await request<RecordData[]>(
      "/api/v1/sim/runs?modelPath=" +
        encodeURIComponent(path) +
        "&offset=" +
        offset,
    );
    setHistory((a) => (offset ? [...a, ...rows] : rows));
    setMore(rows.length === 50);
    if (!offset && !rows.length) say(l("noHistory"));
  }
  function change(raw: string) {
    setHistory([]);
    setMore(false);
    write(raw);
    review(null);
    save(null);
    show(false);
    record([]);
    say("");
    warn("");
  }
  function reset() {
    remember(null);
    change("");
    explain("");
    identify(uid());
    setBase("");
    select("");
  }
  async function action(key: string, fn: () => Promise<void>) {
    wait(l(key));
    warn("");
    say("");
    try {
      await fn();
    } catch (e) {
      warn(e instanceof Error ? e.message : String(e));
    } finally {
      wait("");
    }
  }
  async function load(path: string, manage = false) {
    if (!path) {
      reset();
      return;
    }
    const doc = await getModel(path);
    const recipe = currentRecipe(doc);
    reset();
    select(path);
    if (
      manage ||
      kind === "variants" ||
      (json(doc).length > 26000 && !recipe)
    ) {
      choose("variants");
      parameterSet(doc);
      remember(doc);
      return;
    }
    choose(recipe ? "flow" : "native");
    change(json(recipe || doc));
  }
  async function generate() {
    review(null);
    const ctx = kind === "site" ? await detail(site) : undefined;
    if (ctx && (!ctx.reviewPath || !ctx.base || (base && ctx.base !== base)))
      throw Error(l("stale"));
    const current = text.trim() ? JSON.parse(text) : null;
    const prompt = modelPrompt(
      kind,
      goal,
      current,
      original ? { fields: parameterSet(original).fields } : ctx,
    );
    if (prompt.length > 30000) throw Error(l("tooLarge"));
    const rootPath = ctx ? site : "root.platform.sim-models";
    const session = await createAgentSession(rootPath, "ask");
    const reply = await sendAgentMessage(
      session.sessionId,
      prompt,
      rootPath,
      "ask",
      [],
      true,
      null,
      null,
      i18n.language,
    );
    const answer = isAgentAcceptedResponse(reply)
      ? await waitForAgentTurnCompletion(session.sessionId)
      : reply;
    explain(answer.summary);
    const draft = answer.result?.draft;
    if (!asRecord(draft)) throw Error(l("noDraft"));
    if (ctx) {
      const data = proposal(ctx, draft);
      change(data.text);
      setBase(String(ctx.base));
      review(data);
    } else {
      change(json(draft));
      identify(uid());
    }
    say(l("draft"));
  }
  async function check(create: boolean) {
    review(null);
    const raw = JSON.parse(text);
    if (kind === "variants") {
      if (
        !original ||
        !sameDocument(original, await getModel(source))
      )
        throw Error(l("reload"));
      const scenarios = variants(original, raw, l("base"));
      await post("models/compile", { path: source });
      save({ path: source, scenarios, document: original });
      say(l("valid"));
      return;
    }
    if (kind === "site") {
      const ctx = await detail(site);
      if (
        !base ||
        base !== ctx.base ||
        raw.base !== base ||
        raw.site !== ctx.site
      )
        throw Error(l("stale"));
      review(proposal(ctx, raw));
      return;
    }
    const doc: RecordData =
      kind === "flow" ? fromRecipe(raw, id, l("base")) : checkDocument(raw, id);
    const validation = await post<{ valid: boolean; errors: unknown[] }>(
      "models/validate",
      doc,
    );
    if (!validation.valid) throw Error(json(validation.errors));
    await post("models/compile", { document: doc });
    if (!create) {
      say(l("valid"));
      return;
    }
    const name = kind === "flow" ? String(raw.name) : String(raw.id || id);
    await post("models", {
      name: id,
      displayName: name.slice(0, 90) + " · " + id.slice(-6),
      document: doc,
    });
    const path = "root.platform.sim-models." + id;
    const stored = await getModel(path);
    if (stored.id !== id) throw Error(l("mismatch"));
    const storedScenarios =
      Array.isArray(stored.scenarios) && stored.scenarios.length
        ? stored.scenarios
        : [{ id: "base", name: l("base"), params: {}, seed: 1 }];
    save({ path, scenarios: storedScenarios, document: stored });
    setModels((a) => [
      ...a.filter(item => item.path !== path),
      { path, displayName: name + " · " + id.slice(-6) },
    ]);
    say(l("saved"));
  }
  async function persist(doc: RecordData, deleted = false) {
    let ok = false;
    await action("checking", async () => {
      const v = await post<{ valid: boolean; errors: unknown[] }>(
        "models/validate",
        doc,
      );
      if (!v.valid) throw Error(json(v.errors));
      await post("models/compile", { document: doc });
      if (!sameDocument(original, await getModel(source)))
        throw Error(l("reload"));
      await request(
        "/api/v1/sim/models/by-path?path=" + encodeURIComponent(source),
        { method: "PUT", body: JSON.stringify(doc) },
      );
      const current = await getModel(source);
      if (JSON.stringify(current.scenarios) !== JSON.stringify(doc.scenarios))
        throw Error(l("reload"));
      remember(current);
      save(null);
      record([]);
      say(l(deleted ? "deletedCase" : "caseSaved"));
      ok = true;
    });
    return ok;
  }
  async function run(s: Scenario, savedPath = saved?.path, force = false) {
    if (!savedPath) return;
    if (showEditor || !sameDocument(original ?? saved?.document, await getModel(savedPath)))
      throw Error(l("reload"));
    if (!force) {
      for (let offset = 0; ; offset += 50) {
        const match = await post<{ runId?: string; more?: boolean }>(
          "runs/lookup",
          {
            modelPath: savedPath,
            params: s.params || {},
            seed: s.seed ?? 1,
            offset,
          },
        );
        if (match.runId) return openRun(match.runId, scenarioName(s), true);
        if (!match.more) break;
      }
    }
    const result = await post<{ runId: string }>("experiments", {
      modelPath: savedPath,
      seed: s.seed ?? 1,
      params: s.params || {},
      async: true,
    });
    const runId = result.runId;
    if (!runId) throw Error(l("noRun"));
    setHistory([]);
    setMore(false);
    return openRun(runId, scenarioName(s), false);
  }
  function closeEditor() {
    if (!saved) return;
    void action("loading", async () => {
      const current = await getModel(saved.path);
      if (!sameDocument(current, saved.document)) await load(saved.path, true);
      show(false);
    });
  }
  async function openRun(runId: string, name: string, reused: boolean) {
    if (!mounted.current) return;
    const controller = new AbortController();
    setWatch(controller);
    try {
      await poll(controller.signal, runId, name, reused);
    } catch (e) {
      if (!controller.signal.aborted) throw e;
    } finally {
      setWatch(null);
    }
  }
  async function poll(signal: AbortSignal, runId: string, name: string, reused: boolean) {
    say(runId);
    for (let n = 0; !signal.aborted; n++) {
      const r = await request<RecordData>(
        "/api/v1/sim/runs/" + encodeURIComponent(runId), { signal },
      );
      if (r.status === "COMPLETED" || r.status === "SUCCEEDED") {
        const stats = JSON.parse(String(r.entity_stats_json || "{}"));
        const list = Array.isArray(stats.entities) ? stats.entities : [];
        const finished = list.filter(
          (x: RecordData) =>
            x.disposition === "sink" && typeof x.departTick === "number",
        );
        const timing =
          (kind === "flow" ||
            (asRecord(original?.inputs) && !!original.inputs.studioRecipe)) &&
          finished.length
            ? " · " +
              l("finished") +
              " " +
              Math.max(
                ...finished.map((x: RecordData) => Number(x.departTick)),
              ) +
              " " +
              l("min") +
              " · " +
              l("mean") +
              " " +
              (
                finished.reduce(
                  (a: number, x: RecordData) =>
                    a + Number(x.departTick) - Number(x.createdTick),
                  0,
                ) / finished.length
              ).toLocaleString(i18n.language, { maximumFractionDigits: 2 }) +
              " " +
              l("min")
            : "";
        const result = list.length
          ? l("arrivals") +
            " " +
            list.length +
            " · " +
            l("completed") +
            " " +
            list.filter((x: RecordData) => x.disposition === "sink").length +
            timing
          : String(r.kpi_json || r.status).slice(0, 300);
        record((a) => [
          { id: runId, name, result },
          ...a.filter((x) => x.id !== runId),
        ]);
        say(l(reused ? "reused" : "createdRun"));
        return;
      }
      if (!["QUEUED", "PENDING", "RUNNING"].includes(String(r.status)))
        throw Error(String(r.error_message || r.status));
      if (n === 149) say(l("pending") + " " + runId);
      await new Promise<void>((resolve) => {
        function done() {
          clearTimeout(timer);
          signal.removeEventListener("abort", done);
          resolve();
        }
        const timer = setTimeout(done, n < 149 ? 1000 : 5000);
        signal.addEventListener("abort", done, { once: true });
      });
    }
  }
  let recipe: Recipe | undefined;
  if (kind === "flow" && text) {
    try {
      const candidate = JSON.parse(text);
      fromRecipe(candidate, id, l("base"));
      recipe = candidate;
    } catch {
      /* The editable draft may be incomplete. */
    }
  }
  const selected = sites.find((x) => x.path === site);
  return (
    <div className="studioSim">
      {watch && <button onClick={() => watch.abort()}>{l("stopWatching")}</button>}
      <fieldset disabled={!!busy || showEditor}>
        <div className="ssGrid">
          <section>
            <h3>{l("task")}</h3>
            <label>
              {l("kind")}
              <select
                value={kind}
                onChange={(e) => {
                  reset();
                  choose(e.target.value as Kind);
                }}
              >
                {(["flow", "native", "variants", "site"] as const).map((x) => (
                  <option key={x} value={x}>
                    {l(x)}
                  </option>
                ))}
              </select>
            </label>
            {kind === "site" ? (
              <label>
                {l("map")}
                <select
                  value={site}
                  onChange={(e) => {
                    reset();
                    setSite(e.target.value);
                  }}
                >
                  <option value="">{l("choose")}</option>
                  {sites.map((o) => (
                    <option value={o.path} key={o.path}>
                      {label(o)}
                    </option>
                  ))}
                </select>
              </label>
            ) : (
              <label>
                {l("source")}
                <select
                  value={source}
                  onChange={(e) =>
                    void action("loading", () => load(e.target.value))
                  }
                >
                  <option value="">
                    {l(kind === "variants" ? "chooseModel" : "new")}
                  </option>
                  {models.map((o) => (
                    <option key={o.path} value={o.path}>
                      {label(o)}
                    </option>
                  ))}
                </select>
              </label>
            )}
            <label>
              {l("prompt")}
              <textarea
                rows={6}
                value={goal}
                placeholder={l(kind + "Example")}
                onChange={(e) => edit(e.target.value)}
              />
            </label>
            <div className="ssRow">
              <button onClick={() => edit(l(kind + "Example"))}>
                {l("example")}
              </button>
              <button
                className="primary"
                disabled={
                  !goal.trim() ||
                  (kind === "site" && !selected) ||
                  (kind === "variants" && !original)
                }
                onClick={() => void action("thinking", generate)}
              >
                {l(text ? "refine" : "generate")}
              </button>
            </div>
            <small>
              {l(
                kind === "site"
                  ? "siteHelp"
                  : kind === "variants"
                    ? "variantHelp"
                    : "help",
              )}
            </small>
            {original && (
              <details>
                <summary>{l("parameters")}</summary>
                {parameterSet(original).fields.map((f) => (
                  <p key={f.name}>
                    {String(f.label || f.name)} ({f.name}) · {String(f.value)}{" "}
                    {String(f.unit || "")} [{f.min}…{f.max}]
                  </p>
                ))}
              </details>
            )}
            {summary && <p>{summary}</p>}
          </section>
          <section>
            <h3>{l("project")}</h3>
            {source && !original && !saved && (
              <button
                onClick={() => void action("loading", () => load(source, true))}
              >
                {l("library")}
              </button>
            )}
            {busy && <p role="status">{busy}</p>}
            {notice && <p role="status">{notice}</p>}
            {error && <p role="alert">{error}</p>}
            {original && (
              <StudioScenarios
                key={source}
                doc={original}
                l={l}
                preview={saved?.scenarios}
                persist={persist}
                reload={() => void action("loading", () => load(source))}
                run={(s, force) =>
                  void action("running", () => run(s, source, force))
                }
              />
            )}
            {recipe && (
              <>
                <strong>
                  {recipe.name} · {recipe.hours} {l("hour")}
                </strong>
                {recipe.flows.map((f, i) => (
                  <div key={i} className="ssFlow">
                    {f.name} · {f.count} {l("every")} {f.interval} {l("min")} ·{" "}
                    {l("start")} {f.start} {l("min")}
                    <br />
                    {f.steps
                      .map(
                        (id) =>
                          recipe?.resources.find((o) => o.id === id)?.name,
                      )
                      .join(" → ")}
                  </div>
                ))}
                <table>
                  <thead>
                    <tr>
                      <th>{l("post")}</th>
                      <th>{l("slots")}</th>
                      <th>{l("cycle")}</th>
                    </tr>
                  </thead>
                  <tbody>
                    {recipe.resources.map((r, i) => (
                      <tr key={r.id}>
                        <td>{r.name}</td>
                        {(["slots", "minutes"] as const).map((k) => (
                          <td key={k}>
                            <input
                              aria-label={r.name + " " + l(k)}
                              type="number"
                              min={1}
                              value={r[k]}
                              onChange={(e) => {
                                const next = JSON.parse(text);
                                next.resources[i][k] = +e.target.value;
                                change(json(next));
                                if (saved) identify(uid());
                              }}
                            />
                          </td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
                {recipe.scenarios?.map((s, i) => (
                  <small key={i}>
                    {s.name} ·{" "}
                    {Object.entries(s.slots)
                      .map(
                        ([id, v]) =>
                          recipe?.resources.find((o) => o.id === id)?.name +
                          " × " +
                          v,
                      )
                      .join(", ")}
                  </small>
                ))}
              </>
            )}
            {!text && <p>{l("empty")}</p>}
            <details open={!!text && !recipe}>
              <summary>{l("json")}</summary>
              <textarea
                aria-label={l("json")}
                rows={11}
                value={text}
                spellCheck={false}
                onChange={(e) => {
                  if (saved) identify(uid());
                  change(e.target.value);
                }}
              />
            </details>
            {text && (
              <div className="ssRow">
                {!saved && (
                  <button
                    onClick={() => void action("checking", () => check(false))}
                  >
                    {l("check")}
                  </button>
                )}
                {kind !== "site" && kind !== "variants" && !saved && (
                  <button
                    className="primary"
                    onClick={() => void action("checking", () => check(true))}
                  >
                    {l("save")}
                  </button>
                )}
                {link &&
                  (link.href ? (
                    <a
                      href={link.href}
                      target="_blank"
                      rel="noopener noreferrer"
                    >
                      {l("review")}
                    </a>
                  ) : (
                    <button
                      onClick={() =>
                        void action("loading", async () => {
                          await navigator.clipboard.writeText(link.text);
                          say(l("copied"));
                        })
                      }
                    >
                      {l("copy")}
                    </button>
                  ))}
                <button
                  onClick={() => {
                    reset();
                    edit("");
                  }}
                >
                  {l("clear")}
                </button>
              </div>
            )}
            {saved && (
              <>
                <small>{saved.path}</small>
                <div className="ssRow">
                  {saved.scenarios.map((s, i) => (
                    <div key={i} className="ssRow">
                      <button
                        onClick={() => void action("running", () => run(s))}
                      >
                        {l("run")} · {scenarioName(s)}
                      </button>
                      <button
                        onClick={() =>
                          void action("running", () => run(s, saved.path, true))
                        }
                      >
                        {l("again")}
                      </button>
                    </div>
                  ))}
                  {!original && (
                    <button
                      onClick={() =>
                        void action("loading", () => load(saved.path, true))
                      }
                    >
                      {l("library")}
                    </button>
                  )}
                  {!original && (
                    <button onClick={() => show(true)}>
                      {l("editor")}
                    </button>
                  )}
                </div>
              </>
            )}
            {(original || saved) && (
              <div className="ssFlow">
                <button
                  onClick={() =>
                    void action("loading", () => archive(saved?.path || source))
                  }
                >
                  {l("archive")}
                </button>
                {historyRows.map((row) => (
                  <details key={String(row.run_id)}>
                    <summary>
                      {new Date(String(row.created_at)).toLocaleString(
                        i18n.language,
                      )}{" "}
                      · {String(row.run_id).slice(0, 8)} · Seed{" "}
                      {String(row.master_seed)}
                    </summary>
                    <small style={{ overflowWrap: "anywhere" }}>
                      {String(row.params_json)}
                    </small>
                    <button
                      onClick={() =>
                        void action("loading", () =>
                          openRun(
                            String(row.run_id),
                            new Date(String(row.created_at)).toLocaleString(
                              i18n.language,
                            ),
                            true,
                          ),
                        )
                      }
                    >
                      {l("openRun")}
                    </button>
                  </details>
                ))}
                {more && (
                  <button
                    onClick={() =>
                      void action("loading", () =>
                        archive(saved?.path || source, historyRows.length),
                      )
                    }
                  >
                    {l("moreRuns")}
                  </button>
                )}
              </div>
            )}
            {(original || saved) && (
              <DecisionBuilder
                key={saved?.path || source}
                model={saved?.path || source}
                openRun={(id) =>
                  void action("loading", () =>
                    openRun(id, id.slice(0, 8), true),
                  )
                }
              />
            )}
            {runs.map((r) => (
              <div key={r.id} className="ssFlow">
                <strong>{r.name}</strong> · {r.result}
                <br />
                <small>{r.id}</small>
              </div>
            ))}
          </section>
        </div>
      </fieldset>
      {showEditor && saved && (
        <Suspense fallback={l("loading")}>
          <Editor path={saved.path} onClose={closeEditor} />
        </Suspense>
      )}
    </div>
  );
}
