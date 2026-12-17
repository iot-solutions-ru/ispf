import { useEffect, useState } from "react";
import "./kit.css";
import type { SimLang } from "./i18n";
import { translate } from "./i18n";
import {
  CompareTable,
  EmptyState,
  ErrorState,
  ExportDialog,
  GanttChart,
  ImportWizard,
  KpiGrid,
  KitFrame,
  LayoutScene2D,
  LoadingState,
  OccupancyView,
  OptimisationResults,
  ParameterEditor,
  RunControls,
  TimeSeriesChart,
  UnitPassport,
  UnitTable,
  Viewer3DFrame,
} from "./widgets";

const specs = [
  { name: "servers", group: "Line", label: "Servers", unit: "pcs", min: 0, max: 8, default: 2 },
  { name: "batch", group: "Line", label: "Batch size", unit: "pcs", min: 1, max: 6, default: 3 },
  { name: "horizon", group: "Run", label: "Horizon", unit: "min", min: 30, max: 1440, default: 480 },
];

const units = [
  { id: "srv-01", pool: "servers", model: "S-200", type: "server", crew: "crew-a", shift: "A", attachments: ["tool-1"], attachmentCapacity: 1, utilisation: 0.62, motorHours: 14.2, busy: true, x: 12, y: 20 },
  { id: "srv-02", pool: "servers", model: "S-200", type: "server", crew: "crew-b", shift: "B", attachments: [], attachmentCapacity: 1, utilisation: 0.18, motorHours: 4.1, busy: false, x: 28, y: 20 },
];

export function SimUiShowcase() {
  const [lang, setLang] = useState<SimLang>("en");
  const [theme, setTheme] = useState<"light" | "dark">("light");
  const [values, setValues] = useState({ servers: 3, batch: 3, horizon: 480 });
  const [seed, setSeed] = useState(1);
  const [speed, setSpeed] = useState(2);
  const [paused, setPaused] = useState(false);
  const [exportOpen, setExportOpen] = useState(false);
  const [selected, setSelected] = useState("srv-01");
  const t = (key: string) => translate(lang, key);
  useEffect(() => {
    document.documentElement.dataset.theme = theme;
  }, [theme]);
  return (
    <div style={{ background: "var(--bg)", minHeight: "100vh", padding: 16 }}>
      <KitFrame>
        <div className="sim-row" style={{ marginBottom: 12 }}>
          <strong>ISPF Sim UI kit</strong>
          <button type="button" onClick={() => setLang(lang === "en" ? "ru" : "en")}>{lang === "en" ? t("lang.ru") : t("lang.en")}</button>
          <button type="button" onClick={() => setTheme(theme === "light" ? "dark" : "light")}>{theme === "light" ? t("theme.dark") : t("theme.light")}</button>
          <button type="button" onClick={() => setExportOpen(true)}>{t("export.title")}</button>
        </div>
        <KpiGrid lang={lang} items={[
          { id: "thru", label: lang === "ru" ? "Выпуск" : "Throughput", unit: "pcs", value: 1280, base: 1100, digits: 0 },
          { id: "wait", label: lang === "ru" ? "Ожидание" : "Wait", unit: "min", value: 6.4, base: 8.1, digits: 1, lowerIsBetter: true },
          { id: "util", label: lang === "ru" ? "Загрузка" : "Utilisation", unit: "%", value: 71, base: 64, digits: 0 },
        ]} />
        <div style={{ height: 10 }} />
        <RunControls lang={lang} seed={seed} horizon={values.horizon} speed={speed} progress={0.42} paused={paused}
          onSeed={setSeed} onHorizon={(horizon) => setValues({ ...values, horizon })} onSpeed={setSpeed}
          onRun={() => setPaused(false)} onTogglePause={() => setPaused((v) => !v)} />
        <div style={{ height: 10 }} />
        <div className="sim-split">
          <ParameterEditor lang={lang} specs={specs} values={values} base={{ servers: 2, batch: 3, horizon: 480 }}
            onChange={(name, value) => setValues({ ...values, [name]: value })} />
          <div className="sim-grid">
            <TimeSeriesChart lang={lang} series={[
              { id: "a", label: "A", points: [{ t: 0, y: 0 }, { t: 60, y: 20 }, { t: 120, y: 48 }, { t: 180, y: 70 }] },
              { id: "b", label: "B", points: [{ t: 0, y: 0 }, { t: 60, y: 12 }, { t: 120, y: 30 }, { t: 180, y: 55 }] },
            ]} />
            <GanttChart lang={lang} bars={[
              { lane: "Shift A", label: "work", start: 0, end: 240 },
              { lane: "Shift A", label: "break", start: 240, end: 270, kind: "break" },
              { lane: "Server 1", label: "job", start: 20, end: 80 },
              { lane: "Gate", label: "wind", start: 100, end: 140, kind: "weather" },
            ]} />
          </div>
        </div>
        <div className="sim-split" style={{ marginTop: 10 }}>
          <UnitTable lang={lang} rows={units} selectedId={selected} onSelect={setSelected} />
          <UnitPassport lang={lang} unit={units.find((unit) => unit.id === selected) ?? null} />
        </div>
        <div className="sim-grid" style={{ marginTop: 10, gridTemplateColumns: "1fr 1fr" }}>
          <OccupancyView lang={lang} rows={[
            { id: "bin", label: lang === "ru" ? "Буфер" : "Buffer", level: 80, capacity: 100, unit: "pcs" },
            { id: "q", label: lang === "ru" ? "Очередь" : "Queue", level: 4, capacity: 12, unit: "pcs" },
          ]} />
          <OptimisationResults lang={lang} trials={[
            { id: "1", label: "1 server", params: { servers: 1 }, score: 40, target: 70, meetsTarget: false },
            { id: "2", label: "2 servers", params: { servers: 2 }, score: 74, target: 70, meetsTarget: true },
            { id: "3", label: "3 servers", params: { servers: 3 }, score: 91, target: 70, meetsTarget: true },
          ]} />
        </div>
        <div style={{ marginTop: 10 }}>
          <CompareTable lang={lang} scenarios={[{ id: "base", label: "Base" }, { id: "alt", label: "Alt" }]} rows={[
            { metric: lang === "ru" ? "Выпуск" : "Throughput", unit: "pcs", values: [
              { scenarioId: "base", value: 1100, low: 1040, high: 1160 },
              { scenarioId: "alt", value: 1280, low: 1210, high: 1340 },
            ] },
          ]} />
        </div>
        <div className="sim-grid" style={{ marginTop: 10, gridTemplateColumns: "1fr 1fr" }}>
          <LayoutScene2D lang={lang}
            zones={[{ id: "in", label: lang === "ru" ? "Вход" : "Inbound", x: 2, y: 4, w: 30, h: 28 }, { id: "out", label: lang === "ru" ? "Выход" : "Outbound", x: 68, y: 4, w: 28, h: 28 }]}
            nodes={[
              { id: "q", label: "Q", x: 16, y: 18, status: "warn" },
              { id: "s", label: "S", x: 50, y: 18, status: "ok" },
              { id: "e", label: "E", x: 80, y: 18, status: "idle" },
            ]}
            links={[{ from: "q", to: "s" }, { from: "s", to: "e" }]}
            poses={[{ id: 1, x: 30, y: 18 }, { id: 2, x: 62, y: 18 }]}
            timeLabel="00:42"
            legend={[{ kind: "job", label: lang === "ru" ? "Заявка" : "Job", color: "var(--accent)" }]}
          />
          <Viewer3DFrame lang={lang} poses={[{ id: 1, x: 0, y: 0, z: 0 }, { id: 2, x: 20, y: 6, z: 4 }]} />
        </div>
        <div className="sim-grid" style={{ marginTop: 10, gridTemplateColumns: "1fr 1fr 1fr" }}>
          <ImportWizard lang={lang} rules={[{ column: "qty", type: "number", required: true, min: 0 }]} />
          <LoadingState title={t("state.loading")} />
          <div>
            <EmptyState title={t("state.empty")} />
            <ErrorState title={t("state.error")} detail="timeout" retryLabel={t("state.retry")} onRetry={() => undefined} />
          </div>
        </div>
        <ExportDialog lang={lang} open={exportOpen} onClose={() => setExportOpen(false)} onExcel={() => setExportOpen(false)} onJson={() => setExportOpen(false)} />
      </KitFrame>
    </div>
  );
}
