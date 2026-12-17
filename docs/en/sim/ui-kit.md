# ISPF Sim UI kit

Shared React components for any simulation application. They live in `@ispf/sim-viz/kit` (`packages/ispf-sim-viz/src/kit`) and use the web console CSS variables (`--bg`, `--text`, `--accent`, `--success`, `--warn`, `--danger`, `--border`, `--radius-md`). Light and dark follow `data-theme` on the document element. Strings are in `i18n.ts` (`en` and `ru`).

A gallery with sample packing-line data (not an industry model) is `packages/ispf-sim-viz/gallery` (`npm install && npm run dev`, port 5176). That folder is a local demonstration: CI does not build it, and Dependabot does not track it.

## Components

| Export | Role |
|--------|------|
| `ParameterEditor` | Grouped numeric parameters with unit, min/max, and a mark when the value differs from base |
| `RunControls` | Run, pause/resume, speed, seed, horizon (minutes), progress |
| `KpiCard`, `KpiGrid` | Value, unit, delta versus a base (optional `lowerIsBetter`) |
| `TimeSeriesChart` | SVG series |
| `GanttChart` | Lanes for shifts, equipment, weather (`kind`: `break` or `weather`) |
| `UnitTable`, `UnitPassport` | Named units: model, crew, attachments, utilisation, motor-hours |
| `OccupancyView` | Level versus capacity |
| `CompareTable` | Scenarios side by side, optional low/high interval |
| `OptimisationResults` | Trials and the smallest one that meets the target |
| `ImportWizard` | CSV text, optional column rename, `validateImportRows` rules |
| `ExportDialog` | Excel / JSON actions supplied by the host |
| `LayoutScene2D` | Zones, nodes, links, poses, legend, time label |
| `Viewer3DFrame` | Wraps `SimViewer3D` |
| `EmptyState`, `LoadingState`, `ErrorState` | Empty, loading, and error |
| `SimUiShowcase` | Gallery page |

Helpers in `format.ts` (no React): `formatNumber`, `delta`, `clampParam`, `changedParams`, `validateImportRows`, `minimalSufficient`.

## Usage

```tsx
import { KpiGrid, RunControls } from "@ispf/sim-viz/kit";
import "@ispf/sim-viz/src/kit/kit.css";
```

The host must load console tokens (or the same variable names). The kit does not call ISPF itself: wire `onRun` to `POST /api/v1/sim/experiments` and pass `horizonMinutes` from `RunControls`. Tabular files can be posted to `POST /api/v1/sim/import/tabular` or parsed in the wizard for CSV.

Industry screens belong in an application ui-pack, not in `apps/web-console`.
