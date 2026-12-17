import { ReportKpi, ReportTrend } from "./ReportWidgets";
import { highlighted } from "./reportPage";
import ReportChart from "./ReportChart";
import { useRef, useState } from "react";
import type { DragEvent } from "react";
import { Button, Modal, Space } from "antd";
import {
  AlignCenterOutlined, AlignLeftOutlined, AlignRightOutlined, ArrowDownOutlined, ArrowUpOutlined,
  DeleteOutlined, DragOutlined, FileTextOutlined, FontSizeOutlined, LayoutOutlined, LineOutlined,
  LineChartOutlined, CreditCardOutlined, ScissorOutlined, BarChartOutlined, NumberOutlined, RedoOutlined, TableOutlined, UndoOutlined,
} from "@ant-design/icons";
import { useTranslation } from "react-i18next";
import type { ReportColumn, ReportRunResult } from "../../api/reports";
import { readLayout } from "./reportLayout";
import { aligns, block, blockLimit, defaultPage, fixed, kinds, moveBlock, pageClass, sizes, tones, validPage } from "./reportPage";
import type { Kind, PageBlock } from "./reportPage";

interface Props {
  title: string;
  layout: string;
  columns: ReportColumn[];
  preview?: ReportRunResult;
  disabled: boolean;
  onApply: (value: string) => void;
}

const icons = { title: FontSizeOutlined, note: FileTextOutlined, count: NumberOutlined,
  trend: LineChartOutlined, kpi: CreditCardOutlined, break: ScissorOutlined, chart: BarChartOutlined, line: LineOutlined, summary: LayoutOutlined, details: TableOutlined };
const alignment = { left: AlignLeftOutlined, center: AlignCenterOutlined, right: AlignRightOutlined };
type Frame = { page: PageBlock[]; index: number };

export default function ReportDesigner(props: Props) {
  const { t } = useTranslation("report");
  const [open, setOpen] = useState(false);
  const parsed = readLayout(props.layout);
  const initial = parsed?.base.ispfPageV1 === undefined ? defaultPage() : parsed.base.ispfPageV1;
  const usable = !!parsed && validPage(initial);
  return <>
    <Button icon={<LayoutOutlined />} disabled={props.disabled || !usable}
      title={!usable ? t("design.legacy") : undefined} onClick={() => setOpen(true)}>{t("page.open")}</Button>
    {open && usable && <DesignerDialog {...props} initial={initial} close={() => setOpen(false)} />}
  </>;
}

function DesignerDialog({ title, columns, layout, preview, initial, close, onApply }: Props & {
  initial: PageBlock[]; close: () => void;
}) {
  const { t } = useTranslation("report");
  const [frame, setFrame] = useState<Frame>({ page: initial, index: 0 });
  const [past, setPast] = useState<Frame[]>([]);
  const [future, setFuture] = useState<Frame[]>([]);
  const [target, setTarget] = useState<number>();
  const drag = useRef<Kind | number | null>(null);
  const stage = useRef<HTMLDivElement>(null);
  const { page, index } = frame;
  const selected = page[index];
  const parsed = readLayout(layout);
  const badField = page.some(b => b.kind === "details" && b.condition && !columns.some(col => col.field.trim() === b.field));
  const complete = validPage(page) && !badField;
  const changed = JSON.stringify(page) !== JSON.stringify(initial);

  function select(next: number) {
    setFrame({ page, index: next });
    requestAnimationFrame(() => stage.current?.children[next]?.scrollIntoView({ block: "nearest" }));
  }

  function commit(next: PageBlock[], i: number) {
    if (next === page || !validPage(next, true)) return;
    setPast([...past.slice(-49), frame]);
    setFuture([]);
    setFrame({ page: next, index: i });
  }

  function update(patch: Partial<PageBlock>) {
    commit(page.map((b, i) => i === index ? { ...b, ...patch } : b), index);
  }

  function insert(kind: Kind, at: number) {
    if (fixed(kind) || page.length >= blockLimit) return;
    const next = [...page];
    next.splice(at, 0, block(kind, kind === "count" ? t("page.count") : kind === "note" ? t("page.note") : ""));
    commit(next, at);
    requestAnimationFrame(() => stage.current?.children[at]?.scrollIntoView({ block: "nearest" }));
  }

  function start(event: DragEvent, source: Kind | number) {
    drag.current = source;
    event.dataTransfer.effectAllowed = typeof source === "number" ? "move" : "copy";
    event.dataTransfer.setData("text/plain", String(source));
  }

  function clearDrag() {
    drag.current = null;
    setTarget(undefined);
  }

  function paperIndex(event: DragEvent) {
    const next = Array.from(event.currentTarget.children)
      .findIndex(tile => tile.getBoundingClientRect().top > event.clientY);
    return next < 0 ? page.length : next;
  }

  function drop(event: DragEvent, at: number) {
    event.preventDefault();
    event.stopPropagation();
    const source = drag.current;
    clearDrag();
    if (typeof source === "number") {
      const to = source < at ? at - 1 : at;
      commit(moveBlock(page, source, to), to);
    } else if (source !== null) insert(source, at);
  }

  function sample(b: PageBlock) {
    switch (b.kind) {
      case "title": return <h2>{b.text.trim() ? b.text : title}</h2>;
      case "note": return <p>{b.text || "—"}</p>;
      case "line": return <hr />;
      case "count": return <strong>{b.text} {preview?.rowCount ?? "—"}</strong>;
      case "break": return <span>{t("page.break")}</span>;
      case "trend": return <ReportTrend block={b} summary={parsed?.rule?.group ? preview?.summary : undefined} hint={t("page.trendHint")} />;
      case "kpi": return preview && (b.metric === "rows" || preview.summary)
        ? <ReportKpi block={b} count={preview.rowCount} summary={preview.summary} />
        : <span className="hint">{t("page.kpiHint")}</span>;
      case "chart": return parsed?.rule?.group && preview?.summary?.rows.length
        ? <ReportChart block={b} summary={preview.summary} />
        : <span className="hint">{t("page.chartHint")}</span>;
      case "summary": return parsed?.rule
        ? <strong>{parsed.rule.totalLabel} · {parsed.rule.label} {preview?.summary?.total ?? "—"}</strong>
        : <span className="hint">{t("page.summaryHint")}</span>;
      case "details": return <div className="rp-sample"><table><thead><tr>
        {columns.map((col, i) => <th key={i}>{col.label || col.field || "—"}</th>)}
      </tr></thead><tbody>
        {(preview?.rows.slice(0, 3) ?? [{}, {}]).map((row: Record<string, unknown>, i) =>
          <tr key={i}>{columns.map((col, j) => {
            const field = col.field.trim();
            const value = row[Object.hasOwn(row, field) ? field : field.toLowerCase()];
            return <td key={j} className={highlighted(b, value, field) ? "rp-alert" : undefined}>{preview ? String(value ?? "—") : <i />}</td>;
          })}</tr>)}
      </tbody></table></div>;
    }
  }

  const cancel = () => { if (!changed || window.confirm(t("page.discard"))) close(); };
  return <Modal open width="min(1240px, 96vw)" centered title={t("page.open")} onCancel={cancel}
    className="rp-modal" mask={{ closable: false }} footer={<div className="rp-footer">
      <span className="hint" role={complete ? undefined : "alert"}>{t(badField ? "page.badField" : complete ? "page.scope" : "page.badThreshold")}</span>
      <Space>
        <Button onClick={cancel}>{t("common:action.cancel")}</Button>
        <Button type="primary" disabled={!complete || !parsed || (!changed && parsed.base.ispfPageV1 !== undefined)} onClick={() => {
          if (!parsed || !complete) return;
          onApply(JSON.stringify({ ...parsed.base, ispfPageV1: page }));
          close();
        }}>{t("page.apply")}</Button>
      </Space>
    </div>}>
    <div className="rp-designer">
      <aside className="rp-palette">
        <h3>{t("page.components")}</h3>
        {kinds.map(kind => {
          const Icon = icons[kind];
          const locked = fixed(kind);
          const disabled = (!locked && page.length >= blockLimit) || (["chart", "trend"].includes(kind) && page.some(b => b.kind === kind));
          return <button key={kind} type="button" disabled={disabled}
            draggable={!locked && !disabled} onDragStart={event => start(event, kind)} onDragEnd={clearDrag}
            onClick={() => locked ? select(page.findIndex(b => b.kind === kind)) : insert(kind, index + 1)}>
            <Icon />{t("page." + kind)}<span aria-hidden>{locked ? "↗" : "+"}</span>
          </button>;
        })}
        <p className="hint">{t("page.drag")}</p>
      </aside>
      <main className="rp-stage">
        <div className="rp-tools">
          <span>{t("page.canvas")} · {page.length}/{blockLimit}</span>
          <Space size={4}>
            <Button icon={<UndoOutlined />} aria-label={t("page.undo")} disabled={!past.length}
              onClick={() => { setFuture([...future, frame]); setFrame(past[past.length - 1]); setPast(past.slice(0, -1)); }} />
            <Button icon={<RedoOutlined />} aria-label={t("page.redo")} disabled={!future.length}
              onClick={() => { setPast([...past, frame]); setFrame(future[future.length - 1]); setFuture(future.slice(0, -1)); }} />
          </Space>
        </div>
        <div className="rp-scroll">
          <div className="rp-paper" ref={stage} onDragOver={event => {
            if (drag.current === null || event.target !== event.currentTarget) return;
            event.preventDefault();
            setTarget(paperIndex(event));
          }} onDrop={event => drop(event, paperIndex(event))}>
            {page.map((b, i) => <div key={i} className={"rp-tile " + pageClass(b)}
              data-drop={target === i ? "before" : target === page.length && i === page.length - 1 ? "after" : undefined}
              data-kind={b.kind} role="button" tabIndex={0} aria-pressed={i === index}
              aria-label={t("page." + b.kind) + " " + (i + 1)}
              onClick={() => select(i)} onKeyDown={e => {
                if (e.key === "Enter" || e.key === " ") { e.preventDefault(); select(i); }
              }}
              draggable onDragStart={event => start(event, i)} onDragEnd={clearDrag}
              onDragOver={event => {
                if (drag.current === null) return;
                event.preventDefault();
                const bounds = event.currentTarget.getBoundingClientRect();
                setTarget(event.clientY < bounds.top + bounds.height / 2 ? i : i + 1);
              }}
              onDrop={event => {
                const bounds = event.currentTarget.getBoundingClientRect();
                drop(event, event.clientY < bounds.top + bounds.height / 2 ? i : i + 1);
              }}>
              <DragOutlined className="rp-handle" />
              {sample(b)}
            </div>)}
          </div>
          <p className="hint">{preview ? t("page.sample") : t("page.placeholder")}</p>
        </div>
      </main>
      <aside className="rp-inspector">
        <h3>{t("page.properties")}</h3>
        <b>{t("page." + selected.kind)}</b>
        {["title", "note", "count", "chart", "trend", "kpi"].includes(selected.kind) && <label>{t("page.text")}
          <textarea maxLength={2000} rows={3} value={selected.text} placeholder={selected.kind === "title" ? title : ""}
            onChange={event => update({ text: event.target.value })} />
        </label>}
        {selected.kind === "chart" && <label>{t("page.chartLimit")}
          <select value={selected.limit} onChange={event => update({ limit: event.target.value as PageBlock["limit"] })}>
            {["5", "10", "15"].map(n => <option key={n}>{n}</option>)}
          </select>
        </label>}
        {selected.kind === "trend" && <label>{t("page.axis")}
          <select value={selected.axis} onChange={e => update({ axis: e.target.value as PageBlock["axis"] })}>
            {["time", "order"].map(k => <option key={k} value={k}>{t("page." + k)}</option>)}
          </select>
        </label>}
        {selected.kind === "kpi" && <label>{t("page.metric")}
          <select value={selected.metric} onChange={e => {
            const metric = e.target.value as PageBlock["metric"];
            update({ metric, text: !selected.text || ["rows", "min", "max", "total"].some(k => t("page." + k) === selected.text)
              ? t("page." + metric) : selected.text });
          }}>
            {["total", "rows", "min", "max"].map(k => <option key={k} value={k}>{t("page." + k)}</option>)}
          </select>
        </label>}
        {(selected.kind === "kpi" || selected.kind === "details") && <>
          <label>{t("page.condition")}
            <select disabled={selected.kind === "details" && !selected.condition && !columns.some(col => col.field.trim())}
              value={selected.condition ?? ""} onChange={e => update(e.target.value ? {
              condition: e.target.value as PageBlock["condition"], threshold: selected.threshold ?? "0",
              field: selected.kind === "details" ? selected.field ?? columns.find(col => col.field.trim())?.field.trim() : undefined,
            } : { condition: undefined, field: undefined, threshold: undefined })}>
              <option value="">{t("page.off")}</option>
              {["above", "below"].map(k => <option key={k} value={k}>{t("page." + k)}</option>)}
            </select>
          </label>
          {selected.condition && <>
            {selected.kind === "details" && <label>{t("page.field")}
              <select value={badField ? "" : selected.field} onChange={e => update({ field: e.target.value })}>
                {badField && <option disabled value="">{t("page.badField")}</option>}
                {columns.filter(col => col.field.trim()).map(col => <option key={col.field} value={col.field.trim()}>{col.label || col.field}</option>)}
              </select>
            </label>}
            <label>{t("page.threshold")}<input type="number" step="any" required
              value={selected.threshold ?? ""} onChange={e => update({ threshold: e.target.value })} /></label>
          </>}
        </>}
        {selected.kind !== "break" && selected.kind !== "line" && <>
          <label>{t("page.size")}<select value={selected.size}
            onChange={e => update({ size: e.target.value as PageBlock["size"] })}>
            {sizes.map(size => <option key={size} value={size}>{t("page." + size)}</option>)}
          </select></label>
          <div><span>{t("page.align")}</span>
            <div className="rp-options">{aligns.map(align => {
              const Icon = alignment[align];
              return <Button key={align} aria-label={t("page." + align)} icon={<Icon />}
                aria-pressed={selected.align === align} onClick={() => update({ align })} />;
            })}</div>
          </div>
        </>}
        <div hidden={selected.kind === "break"}><span>{t("page.tone")}</span>
          <div className="rp-options">{tones.map(tone => <Button key={tone}
            aria-label={t("page." + tone)} title={t("page." + tone)} aria-pressed={selected.tone === tone}
            onClick={() => update({ tone })}><i className={"rp-dot rp-" + tone} /></Button>)}</div>
        </div>
        <Space size={4}>
          <Button aria-label={t("design.up")} icon={<ArrowUpOutlined />} disabled={!index}
            onClick={() => commit(moveBlock(page, index, index - 1), index - 1)} />
          <Button aria-label={t("design.down")} icon={<ArrowDownOutlined />} disabled={index === page.length - 1}
            onClick={() => commit(moveBlock(page, index, index + 1), index + 1)} />
          {!fixed(selected.kind) && <Button danger aria-label={t("common:action.delete")} icon={<DeleteOutlined />}
            onClick={() => commit(page.filter((_, i) => i !== index), Math.max(0, index - 1))} />}
        </Space>
      </aside>
    </div>
  </Modal>;
}
