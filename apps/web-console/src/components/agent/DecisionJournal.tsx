import { useEffect, useState } from "react";
import "./decisionJournal.css";
type Goal = { key: string; direction: string; target: number };
type Data = Record<string, number>;
type Row = {
  option: { name: string; cost: number; extra: number };
  trials: { id: string; seed: number; values: Data }[];
  means: Data;
  hits: number;
  rate: number;
  lower95: number;
  upper95: number;
  feasible: boolean;
  gap: number;
};
type Change = {
  state: string;
  selected: number;
  reason: string;
  owner: string;
  due: string;
  actual: Data;
};
type Plan = {
  spec: {
    name: string;
    threshold: number;
    goals: Goal[];
    settings?: Record<string, unknown>;
  };
  rows: Row[];
  events: { user: string; at: string; change: Change }[];
};
type Item = {
  experiment_id: string;
  name: string;
  status: string;
  updated_at: string;
  created_by: string;
};
export type DecisionApi = <T>(path: string, body?: unknown) => Promise<T>;
type Props = {
  model: string;
  api: DecisionApi;
  ru: boolean;
  initial?: string;
  openRun: (id: string) => void;
  reuse?: (settings: Record<string, unknown>) => void;
};
export function DecisionJournal({
  model,
  api,
  ru,
  initial,
  openRun,
  reuse,
}: Props) {
  const t = (r: string, en: string) => (ru ? r : en);
  const names: Record<string, string> = {
    REVIEW: t("На рассмотрении", "In review"),
    ACCEPTED: t("Принято", "Accepted"),
    REJECTED: t("На доработку", "Returned"),
    VERIFIED: t("Факт внесён", "Actuals recorded"),
  };
  const labels: Record<string, string> = {
    "port.ships": t("Судозаходы, %", "Ship calls, %"),
    "port.plan": t("План, %", "Plan, %"),
    "port.tons": t("Догрузка, т", "Loaded, t"),
    "port.wagons": t("Вагоны", "Wagons"),
    "port.trucks": t("Автомобили", "Trucks"),
  };
  const fmt = (n: number) =>
    n.toLocaleString(ru ? "ru-RU" : "en-US", { maximumFractionDigits: 2 });
  const date = (v: string) =>
    new Date(v).toLocaleString(ru ? "ru-RU" : "en-US");
  const [items, setItems] = useState<Item[]>([]),
    [more, next] = useState(false),
    [selected, select] = useState(initial || ""),
    [plan, show] = useState<Plan | null>(null),
    [busy, wait] = useState(false),
    [error, fail] = useState(""),
    [index, pick] = useState(0),
    [owner, assign] = useState(""),
    [due, schedule] = useState(""),
    [reason, comment] = useState(""),
    [actual, measure] = useState<Record<string, string>>({}),
    [refresh, reload] = useState(0);
  const q = "?modelPath=" + encodeURIComponent(model);
  const path = "decisions/" + encodeURIComponent(selected);
  useEffect(() => {
    let alive = true;
    api<Item[]>("decisions" + q)
      .then((data) => {
        if (alive) {
          setItems(data);
          next(data.length === 30);
        }
      })
      .catch((e) => {
        if (alive) fail(String(e));
      });
    return () => {
      alive = false;
    };
  }, [model, api, q, refresh]);
  useEffect(() => {
    if (!selected) return;
    let alive = true;
    wait(true);
    show(null);
    fail("");
    comment("");
    assign("");
    schedule("");
    measure({});
    api<Plan>(path + q)
      .then((data) => {
        if (alive) {
          show(data);
          pick(Math.max(0, data.events.at(-1)?.change.selected ?? 0));
        }
      })
      .catch((e) => {
        if (alive) fail(String(e));
      })
      .finally(() => {
        if (alive) wait(false);
      });
    return () => {
      alive = false;
    };
  }, [api, path, q, selected, refresh]);
  const last = plan?.events.at(-1)?.change;
  const row = plan?.rows[index];
  const editing = last?.state === "REVIEW";
  const accepted = last?.state === "ACCEPTED";
  const measured = last?.state === "VERIFIED";
  async function submit(state: string) {
    if (!plan || !row || busy) return;
    const values = Object.fromEntries(
      plan.spec.goals.map((g) => [g.key, Number(actual[g.key])]),
    );
    if (
      !reason.trim() ||
      (state === "ACCEPTED" && (!owner.trim() || !due)) ||
      (state === "VERIFIED" &&
        plan.spec.goals.some(
          (g) => !actual[g.key] || !Number.isFinite(values[g.key]),
        ))
    ) {
      fail(
        t(
          "Заполните обязательные поля и обоснование.",
          "Complete the required fields and reason.",
        ),
      );
      return;
    }
    if (
      !window.confirm(
        t("Записать в журнал", "Record in journal") +
          " «" +
          names[state] +
          "»? " +
          plan.spec.name +
          " · " +
          row.option.name,
      )
    )
      return;
    wait(true);
    fail("");
    try {
      await api(path + "/events" + q, {
        state,
        selected: state === "REJECTED" ? -1 : index,
        reason: reason.trim(),
        owner: state === "ACCEPTED" ? owner.trim() : "",
        due: state === "ACCEPTED" ? due : "",
        actual: state === "VERIFIED" ? values : {},
      });
      reload((x) => x + 1);
    } catch (e) {
      fail(
        t(
          "Запись не выполнена. Проверьте поля и актуальность модели. Обновите журнал.",
          "Could not save. Review the fields and model state. Refresh the journal.",
        ) +
          " " +
          String(e),
      );
      wait(false);
    }
  }
  return (
    <div className="dj">
      <div className="djLine">
        <h3>{t("Журнал решений", "Decision journal")}</h3>
        <button
          disabled={busy}
          onClick={() => {
            fail("");
            reload((x) => x + 1);
          }}
        >
          {t("Обновить журнал", "Refresh journal")}
        </button>
      </div>
      <div className="djLine">
        <select
          aria-label={t("Решение", "Decision")}
          value={selected}
          disabled={busy}
          onChange={(e) => {
            select(e.target.value);
            show(null);
          }}
        >
          <option value="">
            {items.length
              ? t("Выберите решение", "Select decision")
              : t("Нет записей по этой модели", "No records for this model")}
          </option>
          {selected && !items.some((x) => x.experiment_id === selected) && (
            <option value={selected}>{plan?.spec.name || selected}</option>
          )}
          {items.map((item) => (
            <option key={item.experiment_id} value={item.experiment_id}>
              {names[item.status]} · {item.name} · {date(item.updated_at)}
            </option>
          ))}
        </select>
        {more && (
          <button
            disabled={busy}
            onClick={async () => {
              try {
                wait(true);
                const data = await api<Item[]>(
                  "decisions" + q + "&offset=" + items.length,
                );
                setItems([...items, ...data]);
                next(data.length === 30);
              } catch (e) {
                fail(String(e));
              } finally {
                wait(false);
              }
            }}
          >
            {t("Ещё", "More")}
          </button>
        )}
      </div>
      {busy && <p role="status">{t("Загрузка…", "Loading…")}</p>}
      {error && <p role="alert">{error}</p>}
      {plan && last && row && (
        <>
          <div className="djLine">
            <h3>{plan.spec.name}</h3>
            <b>{names[last.state]}</b>
          </div>
          <p>
            {t("Порог успешных запусков", "Required success rate")} ·{" "}
            {plan.spec.threshold}% · {t("вариантов", "options")}{" "}
            {plan.rows.length}
          </p>
          <div className="djRows">
            {plan.rows.map((r, i) => (
              <button
                key={i}
                aria-pressed={i === index}
                onClick={() => pick(i)}
              >
                <strong>
                  {i === 0
                    ? (r.feasible
                        ? t("Рекомендуется", "Recommended")
                        : t("Ближе к цели", "Closest")) + " · "
                    : ""}
                  {r.option.name}
                </strong>
                <span>
                  {r.hits}/{r.trials.length} · {fmt(r.rate)}% ·{" "}
                  {r.feasible
                    ? t("Порог выполнен", "Meets threshold")
                    : t("Ниже порога", "Below threshold")}
                </span>
                <span>
                  {plan.spec.settings?.goal != null
                    ? t("Доп. единиц", "Extra units") + " " + r.option.extra
                    : null}
                  {plan.spec.settings?.priced || r.option.cost
                    ? " · " + fmt(r.option.cost) + " ₽"
                    : ""}
                </span>
                {plan.events.some(
                  (e) =>
                    e.change.state === "ACCEPTED" && e.change.selected === i,
                ) && (
                  <strong>{t("Принятый вариант", "Accepted option")}</strong>
                )}
              </button>
            ))}
          </div>
          <div className="djScroll">
            <table>
              <thead>
                <tr>
                  {[
                    t("Показатель", "KPI"),
                    t("Цель", "Goal"),
                    t("Среднее", "Mean"),
                    t("Разброс", "Range"),
                    t("Не выполнено", "Misses"),
                    ...(measured && last.selected === index
                      ? [t("Факт", "Actual"), t("Факт − прогноз", "Deviation")]
                      : []),
                  ].map((h) => (
                    <th key={h}>{h}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {plan.spec.goals.map((g) => {
                  const values = row.trials.map((run) => run.values[g.key]);
                  const ok = (x: number) =>
                    g.direction === "MIN" ? x >= g.target : x <= g.target;
                  return (
                    <tr key={g.key}>
                      <td>{labels[g.key] || g.key}</td>
                      <td>
                        {g.direction === "MIN" ? "≥" : "≤"} {fmt(g.target)}
                      </td>
                      <td>{fmt(row.means[g.key])}</td>
                      <td>
                        {fmt(Math.min(...values))}–{fmt(Math.max(...values))}
                      </td>
                      <td>
                        {values.filter((v) => !ok(v)).length} / {values.length}
                      </td>
                      {measured && last.selected === index && (
                        <>
                          <td>
                            {fmt(last.actual[g.key])}{" "}
                            {ok(last.actual[g.key]) ? "✓" : "✗"}
                          </td>
                          <td>{fmt(last.actual[g.key] - row.means[g.key])}</td>
                        </>
                      )}
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          {row.trials.length > 1 ? (
            <p>
              {t(
                "Интервал Уилсона 95% для доли успехов при независимых повторах",
                "95% Wilson interval assuming independent trials",
              )}{" "}
              · {fmt(row.lower95)}–{fmt(row.upper95)}%.{" "}
              {row.lower95 < plan.spec.threshold
                ? t(
                    "Нижняя граница ниже порога. Надёжность не подтверждена.",
                    "Lower bound below target. Reliability unconfirmed.",
                  )
                : ""}
            </p>
          ) : (
            <p>
              {t(
                "Один запуск не оценивает надёжность.",
                "One run cannot establish reliability.",
              )}
            </p>
          )}
          <div className="djLine">
            {t("Архив · зерно", "Archive · seed")}
            {row.trials.map((r) => (
              <button key={r.id} title={r.id} onClick={() => openRun(r.id)}>
                {r.seed}
              </button>
            ))}
            {reuse && plan.spec.settings?.goal != null && (
              <button onClick={() => reuse(plan.spec.settings ?? {})}>
                {t("Повторить условия поиска", "Reuse search settings")}
              </button>
            )}
          </div>
          <details>
            <summary>
              {t("Условия и параметры", "Settings and parameters")}
            </summary>
            <pre>{JSON.stringify(plan.spec.settings, null, 2)}</pre>
          </details>
          <h4>{t("История", "History")}</h4>
          {plan.events.map((e, i) => (
            <div key={i} className="djEvent">
              <strong>{names[e.change.state]}</strong> · {e.user} · {date(e.at)}
              {e.change.selected >= 0 && (
                <div>{plan.rows[e.change.selected].option.name}</div>
              )}
              {e.change.owner && (
                <div>
                  {e.change.owner} · {e.change.due}
                </div>
              )}
              {e.change.reason && <div>{e.change.reason}</div>}
            </div>
          ))}
          {(editing || (accepted && index === last.selected)) && (
            <fieldset disabled={busy}>
              {editing && row.feasible && (
                <div className="djLine">
                  <label>
                    {t("Ответственный", "Owner")}
                    <input
                      value={owner}
                      maxLength={180}
                      onChange={(e) => assign(e.target.value)}
                    />
                  </label>
                  <label>
                    {t("Срок", "Due date")}
                    <input
                      type="date"
                      value={due}
                      onChange={(e) => schedule(e.target.value)}
                    />
                  </label>
                </div>
              )}
              {accepted && (
                <div className="djLine">
                  {plan.spec.goals.map((g) => (
                    <label key={g.key}>
                      {t("Факт", "Actual")} · {labels[g.key] || g.key}
                      <input
                        type="number"
                        step="any"
                        value={actual[g.key] ?? ""}
                        onChange={(e) =>
                          measure({ ...actual, [g.key]: e.target.value })
                        }
                      />
                    </label>
                  ))}
                </div>
              )}
              <label>
                {accepted
                  ? t(
                      "Источник факта и комментарий",
                      "Actuals source and comment",
                    )
                  : t("Обоснование решения", "Reason")}
                <textarea
                  value={reason}
                  maxLength={2000}
                  onChange={(e) => comment(e.target.value)}
                />
              </label>
              <p>
                {t(
                  "Запись в журнале не отправляет команд оборудованию.",
                  "Recording a decision does not control equipment.",
                )}
              </p>
              <div className="djLine">
                {editing ? (
                  <>
                    {row.feasible && (
                      <button
                        className="primary"
                        onClick={() => submit("ACCEPTED")}
                      >
                        {t("Принять вариант", "Accept option")}
                      </button>
                    )}
                    <button onClick={() => submit("REJECTED")}>
                      {t("Вернуть на доработку", "Return for revision")}
                    </button>
                  </>
                ) : (
                  <button
                    className="primary"
                    onClick={() => submit("VERIFIED")}
                  >
                    {t("Записать факт", "Record actuals")}
                  </button>
                )}
              </div>
            </fieldset>
          )}
        </>
      )}
    </div>
  );
}
