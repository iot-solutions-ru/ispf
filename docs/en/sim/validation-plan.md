# ISPF Sim validation plan (Э0/Э1)

## Scope

Verify the custom DES kernel (`ispf-plugin-sim`) before trusting NMTP results.

## Levels

| Level | Method | Criterion |
|-------|--------|-----------|
| RNG / distributions | Sample moments / smoke | No NaN; means within loose tolerance |
| Analytical queues (§5) | See below | Suite gate in CI |
| Cross-check | Optional Python SimPy/Salabim scripts (test-side only) | Overlapping CI / Welch p>0.05 when scripts present |
| Reproducibility | Golden passport | Same seed + model → identical `resultsHash` |
| Performance | Events/s on host | Report honestly with CPU model; aspirational ≥ 1e6 events/s |

## §5 Analytical queueing suite

Implemented by `AnalyticalQueueingSuiteTest` (plus smoke in `MmQueueTest` / `GoldenPassportTest`).

**Models** (fine ticks: `tickResolutionMs=1000` ⇒ `ticksPerMinute=60`):

| Model | Parameters | Analytical targets |
|-------|------------|-------------------|
| M/M/1 | λ=0.5/min, μ=1 | ρ=0.5, W=2, Wq=1, L=1, Lq=0.5 |
| M/M/c | c=3, λ=2, μ=1 | Erlang-C Wq/Lq/ρ |
| M/M/1/K | K=5, λ=2, μ=1 | Loss system via Source `systemCapacity` |
| M/D/1 | λ=0.5, constant service | Pollaczek–Khinchine / M/D/1 |
| M/G/1 | λ=0.5, uniform service | PK formula |
| Jackson (2-node) | open network + SelectOutput | traffic-equation utilizations |

**Series definition:** 100 independent seeds; each series = one long replication (horizon 40 000 min = 20×2 000 batch windows) plus 20 independent batch replications for CI.

**KPIs (measured, not tautological):**

- `L` = time-weighted `inSystem.avg` (updated on create/dispose)
- `W` = `sojourn.mean`
- `Wq` = `queueWait.mean` (entity wait from enqueue to seize; 0 if immediate)
- `Lq` = time-weighted `queue.<poolId>.avg` (or `queueLen.avg`)
- `ρ` = `util.<poolId>`
- `λ̂` = departures / horizon minutes

**Pass criteria (honest):**

1. **Little’s law:** for ≥93/100 series, `|L̂ − λ̂Ŵ| / max(L̂, λ̂Ŵ) < 1%` using measured L and W from one long replication (never set L≔λW).
2. **Analytical coverage:** for ≥93/100 series, a 95% t-CI from **20 independent batch replications** (batch means of Wq, Lq, ρ) covers the analytical values. Entity-level IID CIs are avoided because DES output is autocorrelated and would under-cover. Jackson checks node utilizations the same way (+ Little on the long run).

## Non-goals

External engines are **not** runtime dependencies. CI may skip Python cross-checks if interpreters/packages are absent.
