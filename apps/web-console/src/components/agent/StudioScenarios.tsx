import { useRef, useState } from "react";
import { scenarioName, parameterSet, type RecordData, type Scenario } from "./studioModel";

type Props = {
  doc: RecordData;
  l: (key: string) => string;
  preview?: Scenario[];
  persist: (next: RecordData, deleted?: boolean) => Promise<boolean>;
  run: (s: Scenario, force?: boolean) => void;
  reload: () => void;
};
export function StudioScenarios({
  doc,
  l,
  preview,
  persist,
  run,
  reload,
}: Props) {
  const list: Scenario[] = Array.isArray(doc.scenarios) ? doc.scenarios : [];
  const { fields, params, seed } = parameterSet(doc);
  const [draft, set] = useState<Scenario | null>(null);
  const confirmRef = useRef<HTMLDialogElement>(null);
  const [target, remove] = useState<number | null>(null);
  function confirmDelete() {
    confirmRef.current?.close();
    if (target === null || target <= 0 || !list[target]) return;
    const scenarios = list.filter((_, i) => i !== target);
    void persist({ ...doc, scenarios }, true);
  }
  const [index, pick] = useState(-1);
  function start(i: number, s?: Scenario) {
    pick(i);
    set({
      ...s,
      id: i < 0 ? "user-" + crypto.randomUUID() : list[i].id,
      name: s ? scenarioName(s) : "",
      params: { ...(s ? s.params : (params as Record<string, number>)) },
      seed: s ? s.seed : seed,
    });
  }
  const duplicate =
    draft &&
    list.some(
      (s, i) =>
        i !== index &&
        scenarioName(s).toLowerCase() === draft.name.trim().toLowerCase(),
    );
  async function submit() {
    if (!draft || duplicate || !draft.name.trim()) return;
    const item = { ...draft, name: draft.name.trim() };
    const scenarios = list.slice();
    if (index < 0) scenarios.push(item);
    else scenarios[index] = item;
    if (await persist({ ...doc, scenarios })) set(null);
  }
  return (
    <div className="ssFlow">
      <h4>
        {l("library")} · {list.length}
      </h4>
      {draft ? (
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void submit();
          }}
        >
          <label>
            {l("caseName")}
            <input
              required
              maxLength={120}
              value={draft.name}
              onChange={(e) => set({ ...draft, name: e.target.value })}
            />
          </label>
          {duplicate && <p role="alert">{l("duplicate")}</p>}
          <div className="ssFields">
            {fields.map((f) => (
              <label key={f.name}>
                {String(f.label || f.name)} {String(f.unit || "")}
                <input
                  type="number"
                  required
                  min={f.min}
                  max={f.max}
                  step={f.type === "int" ? 1 : "any"}
                  defaultValue={draft.params[f.name] ?? f.defaultValue}
                  onChange={(e) => {
                    const v = e.currentTarget.valueAsNumber;
                    set({
                      ...draft,
                      params: { ...draft.params, [f.name]: v },
                      seed: f.name === "seed" ? v : draft.seed,
                    });
                  }}
                />
              </label>
            ))}
            {!fields.some((f) => f.name === "seed") &&
              !Object.hasOwn(draft.params, "seed") && (
                <label>
                  Seed
                  <input
                    required
                    type="number"
                    step={1}
                    defaultValue={draft.seed ?? 1}
                    onChange={(e) =>
                      set({ ...draft, seed: e.currentTarget.valueAsNumber })
                    }
                  />
                </label>
              )}
          </div>
          <div className="ssRow">
            <button
              className="primary"
              disabled={!!duplicate || !draft.name.trim()}
            >
              {l("storeCase")}
            </button>
            <button type="button" onClick={() => set(null)}>
              {l("discardCase")}
            </button>
          </div>
        </form>
      ) : (
        <>
          <dialog
            className="ssConfirm"
            ref={confirmRef}
            aria-labelledby="deleteCaseTitle"
            onClose={() => remove(null)}
          >
            <h3 id="deleteCaseTitle">{l("confirmDelete")}</h3>
            <p>
              <strong>{target !== null && list[target] ? scenarioName(list[target]) : ""}</strong>
            </p>
            <p>{l("keptRuns")}</p>
            <div className="ssRow">
              <button onClick={() => confirmRef.current?.close()}>
                {l("discardCase")}
              </button>
              <button className="ssDelete" onClick={confirmDelete}>
                {l("deleteCase")}
              </button>
            </div>
          </dialog>
          {list.map((s, i) => (
            <div className="ssRow" key={i}>
              <strong>{scenarioName(s)}</strong>
              <button onClick={() => start(i, s)}>{l("editCase")}</button>
              <button onClick={() => run(s)}>{l("run")}</button>
              <button onClick={() => run(s, true)}>{l("again")}</button>
              <button
                disabled={i === 0}
                className="ssDelete"
                onClick={() => {
                  remove(i);
                  confirmRef.current?.showModal();
                }}
              >
                {l("deleteCase")}
              </button>
            </div>
          ))}
          <div className="ssRow">
            <button className="primary" onClick={() => start(-1)}>
              {l("addCase")}
            </button>
            <button onClick={reload}>{l("refreshCase")}</button>
          </div>
          {preview?.slice(1).map((s, i) => (
            <button key={i} onClick={() => start(-1, s)}>
              {l("storeCase")} · {scenarioName(s)}
            </button>
          ))}
        </>
      )}
    </div>
  );
}
