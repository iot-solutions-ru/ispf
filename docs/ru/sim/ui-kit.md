# Набор компонентов ISPF Sim

Общие React-компоненты для любого имитационного приложения. Код: `@ispf/sim-viz/kit` (`packages/ispf-sim-viz/src/kit`). Оформление берёт переменные веб-консоли (`--bg`, `--text`, `--accent`, `--success`, `--warn`, `--danger`, `--border`, `--radius-md`). Светлая и тёмная темы — атрибут `data-theme` на документе. Строки — в `i18n.ts` (`en` и `ru`).

Галерея на условной линии (не отраслевая модель): `packages/ispf-sim-viz/gallery` (`npm install && npm run dev`, порт 5176). Это локальная демонстрация: CI её не собирает, Dependabot её не отслеживает.

## Компоненты

| Экспорт | Назначение |
|---------|------------|
| `ParameterEditor` | Числовые параметры по группам, единица, min/max, отметка отличия от базы |
| `RunControls` | Пуск, пауза/продолжить, скорость, зерно, горизонт (минуты), прогресс |
| `KpiCard`, `KpiGrid` | Значение, единица, дельта к базе (`lowerIsBetter` по желанию) |
| `TimeSeriesChart` | Ряды на SVG |
| `GanttChart` | Дорожки смен, техники, погоды (`kind`: `break` или `weather`) |
| `UnitTable`, `UnitPassport` | Именованные единицы: модель, экипаж, оснастка, использование, моточасы |
| `OccupancyView` | Уровень к вместимости |
| `CompareTable` | Сценарии рядом, необязательный интервал low/high |
| `OptimisationResults` | Пробы и наименьшая, достигшая цели |
| `ImportWizard` | Текст CSV, переименование колонки, правила `validateImportRows` |
| `ExportDialog` | Действия Excel / JSON задаёт приложение |
| `LayoutScene2D` | Зоны, узлы, связи, позы, легенда, метка времени |
| `Viewer3DFrame` | Обёртка `SimViewer3D` |
| `EmptyState`, `LoadingState`, `ErrorState` | Пусто, загрузка, ошибка |
| `SimUiShowcase` | Страница галереи |

Функции без React в `format.ts`: `formatNumber`, `delta`, `clampParam`, `changedParams`, `validateImportRows`, `minimalSufficient`.

## Подключение

```tsx
import { KpiGrid, RunControls } from "@ispf/sim-viz/kit";
import "@ispf/sim-viz/src/kit/kit.css";
```

Хост подключает токены консоли (или те же имена переменных). Набор сам ISPF не вызывает: `onRun` ведёт на `POST /api/v1/sim/experiments`, горизонт из `RunControls` — поле `horizonMinutes`. Файлы можно отправить на `POST /api/v1/sim/import/tabular`; мастер CSV разбирает текст в браузере.

Отраслевые экраны живут в ui-pack приложения, не в `apps/web-console`.
