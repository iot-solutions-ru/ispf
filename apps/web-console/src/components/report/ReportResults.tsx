import { ReportKpi, ReportTrend } from "./ReportWidgets";
import { highlighted } from "./reportPage";
import ReportChart from "./ReportChart";
import { pageClass, validPage } from "./reportPage";
import "./reportPage.css";
import { useMemo, useState } from "react";
import { reportSnapshot } from "./reportSnapshot";
import { triggerBlobDownload } from "../../api/reports";
import { Button, Input, Pagination } from "antd";
import { useTranslation } from "react-i18next";
import type { ReportRunResult } from "../../api/reports";
import BffDataTable from "../operator/BffDataTable";

function resultKey(row: Record<string, unknown>, field: string) {
  return Object.hasOwn(row, field) ? field : field.toLowerCase();
}

export default function ReportResults({ result, draft = false, receivedAt, archived }: { archived?: boolean; result: ReportRunResult; draft?: boolean; receivedAt?: number }) {
  const { t } = useTranslation("report");
  const [failed, setFailed] = useState(false);
  const [search, setSearch] = useState("");
  const [current, setCurrent] = useState(1);
  const [size, setSize] = useState(50);
  const columns = result.columns ?? [];
  const labels = Object.fromEntries(columns.map(col => [col.field, col.label || col.field]));
  const fields = columns.length ? columns.map(col => col.field) : Object.keys(result.rows[0] ?? {});
  const missing = useMemo(() => {
    const keys = result.columns?.length ? result.columns.map(col => col.field) : Object.keys(result.rows[0] ?? {});
    return keys.filter(field => result.rows.some(row => !Object.hasOwn(row, resultKey(row, field))));
  }, [result]);
  const needle = search.trim().toLowerCase();
  const rows = useMemo(() => {
    const data = result.columns?.length
      ? result.rows.map(row => Object.fromEntries(result.columns.map(col => [col.field, row[resultKey(row, col.field)]])))
      : result.rows;
    return needle ? data.filter(row => Object.values(row).some(value =>
      String(value ?? "").toLowerCase().includes(needle))) : data;
  }, [needle, result]);
  const page = Math.min(current, Math.max(1, Math.ceil(rows.length / size)));
  const summary = t("ui.count", { shown: rows.length, total: result.rows.length });
  const pageBlocks = validPage(result.page) ? result.page : undefined;
  function saveSnapshot() {
    if (!receivedAt) return;
    setFailed(false);
    try {
      const file = reportSnapshot({
        title: result.title, receivedAt, summary, fields, labels, rows, page: pageBlocks, totals: needle ? undefined : result.summary,
        warning: result.truncated ? t("truncatedRows", { count: result.rowCount }) : "",
      });
      triggerBlobDownload(file.blob, file.filename);
    } catch {
      setFailed(true);
    }
  }
  const totals = result.summary && (needle ? <p className="hint">{t("design.filtered")}</p> :
        <section className="report-summary" aria-label={t("design.summary")}>
          <div className="report-summary-total">
            <span>{result.summary.totalLabel} · {result.summary.label}</span>
            <strong>{result.summary.total}</strong>
          </div>
          {result.summary.rows.length > 0 && <div className="op-table-wrap">
            <table>
              <thead><tr><th>{result.summary.groupLabel}</th><th>{result.summary.label}</th></tr></thead>
              <tbody>{result.summary.rows.map((row, i) =>
                <tr key={i}><td>{row.group}</td><td>{row.value}</td></tr>)}</tbody>
            </table>
          </div>}
        </section>);
  const detailBlock = pageBlocks?.find(b => b.kind === "details");
  const details = <>
      <BffDataTable rows={rows.slice((page - 1) * size, page * size)} labels={labels}
        cellClassName={(field, value) => highlighted(detailBlock, value, field) ? "rp-alert" : undefined}
        columnOrder={fields} emptyMessage={t("emptyRows")} />
      {rows.length > 25 && <Pagination size="small" current={page} total={rows.length}
        pageSize={size} showSizeChanger pageSizeOptions={[25, 50, 100]}
        onChange={(next, limit) => { setCurrent(next); setSize(limit); }} />}
  </>;
  return (
    <section className="report-results-block">
      <div className="report-results-heading">
        {(draft || !pageBlocks?.some(b => b.kind === "title")) && <strong>{draft ? t("ui.preview") : result.title}</strong>}
        <span role="status">{summary}</span>
        <Input allowClear value={search} placeholder={t("ui.search")} aria-label={t("ui.search")}
          onChange={event => { setSearch(event.target.value); setCurrent(1); }} />
        {!draft && !!receivedAt && <Button onClick={saveSnapshot} title={t("ui.snapshotHint")}>
          {t("ui.snapshot")}
        </Button>}
      </div>
      {failed && <div role="alert" className="banner error">{t("ui.snapshotError")}</div>}
      {needle && !draft && !archived && <p className="hint">{t("ui.local")}</p>}
      {missing.length > 0 && <div className="banner warning" role="alert">{t("ui.missing", { fields: missing.join(", ") })}</div>}
      {result.truncated && <div className="banner warning">{t("truncatedRows", { count: result.rowCount })}</div>}
      {pageBlocks ? pageBlocks.map((b, i) => {
        if (b.kind === "trend" && (needle || !result.summary?.rows.length)) return null;
        if (b.kind === "kpi" && b.metric !== "rows" && (needle || !result.summary)) return null;
        if (b.kind === "chart" && (needle || !result.summary?.rows.length)) return null;
        if (b.kind === "summary" && !result.summary) return null;
        return <div key={i} className={pageClass(b)}>
          {b.kind === "title" && <h2>{b.text.trim() ? b.text : result.title}</h2>}
          {b.kind === "note" && <p>{b.text}</p>}
          {b.kind === "line" && <hr />}
          {b.kind === "count" && <strong>{b.text} {rows.length}</strong>}
          {b.kind === "break" && <span>{t("page.break")}</span>}
          {b.kind === "trend" && <ReportTrend block={b} summary={result.summary} hint={t("page.trendHint")} />}
          {b.kind === "kpi" && <ReportKpi block={b} count={rows.length} summary={result.summary} />}
          {b.kind === "chart" && <ReportChart block={b} summary={result.summary} />}
          {b.kind === "summary" && totals}
          {b.kind === "details" && details}
        </div>;
      }) : <>{totals}{details}</>}
    </section>
  );
}
