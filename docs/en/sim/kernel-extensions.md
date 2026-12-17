# Sim kernel extensions (reusable)

These behaviours are generic. Industry models opt in through `sim-model-v1` data.

## Named units

`resources[].units[]` names the members of a pool: `id`, `model`, `type`, position (`x`, `y`, `node`), `shift`, `crew`, `attachmentCapacity`, `attachments`. The run activates the first `capacity` units (a parameter override included). Seize records `unitIds` and `crewIds` on the entity passport. `entityStats.resourceUnits` has utilisation and motor-hours per unit. A pool with no `units` array is unchanged.

A unit with a `shift` label is eligible only while the resource calendar's open window carries the same `shift`. An open window with no label does not admit a labeled unit. Unlabeled units stay eligible whenever the pool calendar is open.

`seizeUnits` is the count taken from every listed pool. `seizeUnitsParam` names a run parameter used instead. If that parameter is missing, the block uses `seizeUnits`. `seizeUnitsByResource` overrides one pool with a number or `param.<name>`. A missing `param.<name>` in that map also falls back to `seizeUnits`. A count of 0 skips that pool, so one block can take 3 cranes and 1 tractor. The passport keeps `name` and `factHours` when the entity has them. A pose recorded at seize includes `unitIds`, and animation frames copy that field.

## Event wakes

Hold/Gate on a closed calendar schedules one wake at `nextOpenTick` instead of a check every minute. Weather Hold/Gate waits on the zone chain and wakes when a weather step enters the required state. Store waiters wake when Retrieve frees tons. A MoveTo/Transporter that finds a segment full waits on that segment and is released in `leave`, not on a fixed poll. Custom blocks that return `false` still recheck on a one-minute timer because the condition is arbitrary CEL.

Weather itself is a `WEATHER_STEP` every 60 model minutes, including stretches with no other events.

## Partial batches

`batchTimeoutMinutes` on Transporter, Batch, Combine, or Assembler departs with whatever is queued when the timer fires, even if the entity that started the timer has already left. Transporter followers stay on their passport with disposition `transporter_batched`. Batch, Combine, and Assembler use `batched`. Omit the timeout to keep the previous “wait until full” behaviour.

`batchPerUnit: true` seizes one unit first and fills up to that unit's `attachmentCapacity` (capped by `trailerCapacity`).

## Weather zones

`weather.zones.{id}` is its own Markov chain (`states`, `transition`, `start`), stepped on stream `weather.<id>`. A model that only has top-level `states` still uses the single `weather` stream. A block sets `weather` (required state) and `weatherZone`.

## Calendars and rolling horizon

`repeat.count` / `repeat.length` build evenly spaced windows. `count` may be `param.<name>`. A window may use `startParam` / `endParam` (minutes) plus `startOffset` / `endOffset`.

Each rolling-horizon window starts at `startOffsetMinutes`, so shift windows do not restart at t = 0. Warmup is the first `warmup` minutes of that window, not model time from zero. Warm-start copies store levels, resource capacities, and `inProcess` entities (type, attributes, block, remaining delay/service/move). A carried service or move re-seizes its units and keeps the remaining time; a carried move also re-enters the segment it was on. A Seize that ended before a carried delay is not copied and is not taken again, so that pool looks free at the start of the next window. A service that was still waiting for a resource, once granted in the next window, uses the block's full delay. The list is capped at 5 000 entities. Ending a move releases only the units that move seized, and a later seize of the same pool stays held.

## Two-way route from a parameter

On a block with exactly two `next` candidates, `probabilityParam` names a run parameter. Values greater than 1 are treated as percents. The first candidate is taken with that probability.

## Arrival mean from a parameter

`Source.interarrival: "param.meanMin"` reads that run parameter as the exponential mean in minutes when no distribution is set.

## Tabular import

`com.ispf.plugin.sim.io.TabularSource` reads CSV and a simple XLSX (shared strings, inline strings, numbers, optional sheet name). The XLSX reader inflates only the workbook index, shared strings, and the requested sheet, and those parts share one 8 MB uncompressed budget. When `sheet` is omitted, the first sheet in `workbook.xml` is used. `TabularTable.rename` applies a caller-supplied header map. `POST /api/v1/sim/import/tabular` exposes the same parser. There is no built-in ERP driver.

## Run length

`POST /api/v1/sim/experiments` accepts `horizonMinutes` and `timeOriginMinutes`. They are stored on the `sim_run` job and passed to the replication.

## Utilisation at capacity 0

`ResourcePool.utilization` is `0` when capacity is `0` (not NaN). `resultsHash` already formats KPI numbers with `Locale.ROOT`.
