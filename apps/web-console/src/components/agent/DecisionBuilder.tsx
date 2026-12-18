import { useState } from "react";
import { DecisionJournal, type DecisionApi } from "./DecisionJournal";
import { request } from "../../api/httpClient";
import type { RecordData } from "./studioModel";
const api: DecisionApi = <T,>(path: string, body?: unknown) =>
  request<T>(
    "/api/v1/sim/" + path,
    body ? { method: "POST", body: JSON.stringify(body) } : undefined,
  );
type Run = {
  id: string;
  seed: number;
  params: Record<string, number>;
  metrics: Record<string, number>;
};
const parse = (x: unknown) => (typeof x === "string" ? JSON.parse(x) : x);
export function DecisionBuilder({
  model,
  ru,
  openRun,
}: {
  model: string;
  ru: boolean;
  openRun: (id: string) => void;
}) {
  const t = (r: string, en: string) => (ru ? r : en);
  const [rows, list] = useState<RecordData[]>([]),
    [more, next] = useState(false),
    [selected, select] = useState<Run[]>([]),
    [error, fail] = useState(""),
    [busy, wait] = useState(false),
    [name, title] = useState(""),
    [goals, set] = useState([{ key: "", direction: "MIN", target: "" }]),
    [rate, threshold] = useState("100"),
    [saved, save] = useState("");
  async function action(work: () => Promise<void>) {
    wait(true);
    fail("");
    try {
      await work();
    } catch (e) {
      fail(String(e));
    } finally {
      wait(false);
    }
  }
  function load(offset: number) {
    void action(async () => {
      const items = await api<RecordData[]>(
        "runs?modelPath=" + encodeURIComponent(model) + "&offset=" + offset,
      );
      list([...(offset ? rows : []), ...items]);
      next(items.length === 50);
      if (!items.length && !offset)
        fail(t("Сначала выполните расчёт.", "Run the model first."));
    });
  }
  function toggle(id: string) {
    if (selected.some((x) => x.id === id)) {
      select(selected.filter((x) => x.id !== id));
      return;
    }
    void action(async () => {
      const r = await api<RecordData>("runs/" + id);
      select([
        ...selected,
        {
          id,
          seed: Number(r.master_seed),
          params: parse(r.params_json),
          metrics: parse(r.kpi_json) || {},
        },
      ]);
    });
  }
  const keys = Object.keys(selected[0]?.metrics || {})
    .filter((k) => selected.every((r) => Number.isFinite(r.metrics[k])))
    .sort();
  function create() {
    void action(async () => {
      const options = new Map<
        string,
        { name: string; extra: number; cost: number; runs: string[] }
      >();
      for (const r of selected) {
        const values = Object.entries(r.params)
          .filter(([k]) => k !== "seed")
          .sort(([a], [b]) => a.localeCompare(b));
        const k = JSON.stringify(values);
        if (!options.has(k))
          options.set(k, {
            name:
              t("Вариант ", "Option ") +
              (options.size + 1) +
              " · " +
              (values
                .filter(([key, v]) => selected.some((o) => o.params[key] !== v))
                .map(([key, v]) => key + "=" + v)
                .join(", ")
                .slice(0, 320) || r.id.slice(0, 8)),
            extra: 0,
            cost: 0,
            runs: [],
          });
        options.get(k)?.runs.push(r.id);
      }
      const result = await api<{ id: string }>("decisions", {
        modelPath: model,
        name: name.trim(),
        options: [...options.values()],
        threshold: Number(rate),
        goals: goals.map((g) => ({ ...g, target: Number(g.target) })),
        settings: {
          parameters: selected.map((r) => ({
            id: r.id,
            seed: r.seed,
            params: r.params,
          })),
        },
      });
      save(result.id);
      select([]);
      title("");
    });
  }
  return (
    <div className="dj ssFlow">
      <details>
        <summary>
          {t("Сравнить по целям KPI", "Compare against KPI targets")}
        </summary>
        <fieldset disabled={busy}>
          <p>
            {t(
              "Выберите запуски с одинаковым набором зёрен для каждого варианта. Показатели доступны из результатов модели. Приоритет — доля выполненных целей, затем первый показатель.",
              "Select matching seeds per alternative. Metrics come from model runs. Joint success rate takes priority, followed by the first KPI.",
            )}
          </p>
          <button onClick={() => load(0)}>
            {t("Выбрать расчёты", "Choose runs")}
          </button>
          <div style={{ maxHeight: 210, overflow: "auto" }}>
            {rows.map((r) => (
              <label
                key={String(r.run_id)}
                className="djRun"
                title={String(r.params_json)}
              >
                <input
                  type="checkbox"
                  checked={selected.some((x) => x.id === r.run_id)}
                  onChange={() => toggle(String(r.run_id))}
                />
                {String(r.run_id).slice(0, 8)} · Seed {String(r.master_seed)} ·{" "}
                {new Date(String(r.created_at)).toLocaleString()}
              </label>
            ))}
          </div>
          {more && (
            <button onClick={() => load(rows.length)}>
              {t("Показать ещё", "More")}
            </button>
          )}
          {selected.length > 0 && (
            <>
              <label>
                {t("Название решения", "Decision name")}
                <input
                  value={name}
                  onChange={(e) => title(e.target.value)}
                  maxLength={200}
                />
              </label>
              {!keys.length && (
                <p>{t("Нет общих числовых KPI.", "No shared numeric KPIs.")}</p>
              )}
              {goals.map((g, i) => (
                <div className="djLine" key={i}>
                  <select
                    aria-label="KPI"
                    value={g.key}
                    onChange={(e) =>
                      set(
                        goals.map((v, j) =>
                          j === i ? { ...v, key: e.target.value } : v,
                        ),
                      )
                    }
                  >
                    <option value="">KPI</option>
                    {keys.map((k) => (
                      <option
                        key={k}
                        value={k}
                        disabled={goals.some((v, j) => j !== i && v.key === k)}
                      >
                        {k}
                      </option>
                    ))}
                  </select>
                  <label>
                    {t("Условие", "Direction")}
                    <select
                      value={g.direction}
                      onChange={(e) =>
                        set(
                          goals.map((v, j) =>
                            j === i ? { ...v, direction: e.target.value } : v,
                          ),
                        )
                      }
                    >
                      <option value="MIN">≥</option>
                      <option value="MAX">≤</option>
                    </select>
                  </label>
                  <label>
                    {t("Порог", "Target")}
                    <input
                      type="number"
                      step="any"
                      value={g.target}
                      onChange={(e) =>
                        set(
                          goals.map((v, j) =>
                            j === i ? { ...v, target: e.target.value } : v,
                          ),
                        )
                      }
                    />
                  </label>
                  {goals.length > 1 && (
                    <button
                      onClick={() => set(goals.filter((_, j) => j !== i))}
                    >
                      ×
                    </button>
                  )}
                </div>
              ))}
              <button
                disabled={goals.length >= Math.min(16, keys.length)}
                onClick={() =>
                  set([...goals, { key: "", direction: "MIN", target: "" }])
                }
              >
                {t("Добавить цель", "Add target")}
              </button>
              <label>
                {t("Требуемая доля успехов, %", "Required success rate, %")}
                <input
                  type="number"
                  min={0}
                  max={100}
                  value={rate}
                  onChange={(e) => threshold(e.target.value)}
                />
              </label>
              <button
                className="primary"
                disabled={
                  !name.trim() ||
                  goals.some((g) => !keys.includes(g.key) || !g.target) ||
                  !(Number(rate) > 0 && Number(rate) <= 100)
                }
                onClick={create}
              >
                {t("Сравнить и записать", "Compare and record")}
              </button>
            </>
          )}
          {error && <p role="alert">{error}</p>}
        </fieldset>
      </details>
      <DecisionJournal
        key={saved}
        initial={saved}
        model={model}
        api={api}
        openRun={openRun}
        ru={ru}
      />
    </div>
  );
}
