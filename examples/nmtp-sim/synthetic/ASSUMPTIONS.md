# Synthetic NMTP historical reference period (Э1)

**Label: SYNTHETIC — not customer data.** Platform base has no customer
arrival logs; this period exists so historical-mode acceptance can run in CI.
A later check on customer reference periods is still required outside this repo.

Full parameter catalogue (all SYNTHETIC): [`PARAMETER-PROVENANCE.md`](PARAMETER-PROVENANCE.md).  
~300 fleet scale (pool-slot overlay **and** named INSTANCE population twins): [`EQUIPMENT-SCALE-300.md`](EQUIPMENT-SCALE-300.md), [`../object-tree-fleet/`](../object-tree-fleet/).

## DES model under test

The acceptance run uses the **real** NMTP historical document
`examples/nmtp-sim/sim-model-historical.json` (id `nmtp-metals-export-historical`).
Only the Source arrival tables / horizon are replaced with the synthetic 7-day
period. The flow keeps shunt / laycan / crewShift / dual unload / stack /
berth / megaHaul / weather / calendars / shared crane·crew pools — **not** a
three-block twin.

## Period

| Field | Value |
|-------|-------|
| Horizon | 7 days (10 080 minutes) |
| Time origin | t=0 at period start |
| Tick (DES) | as in `sim-model-historical.json` |
| Aggregate step | 1 minute (reconstructed baseline) |

## Arrival streams (fixed tables)

| Stream | Pattern | Count (7d) | Tons / unit |
|--------|---------|------------|-------------|
| Wagon | every 60 min from t=30 | 168 | 65 + (i % 5) |
| Truck | every 45 min from t=15 | 224 | 25 |
| Ship | every 720 min from t=120 | 14 | demand 2 000 (attr `cargoTons`) |

Wagon `kind` alternates gondola / hopper. Tables from `NmtpSyntheticPeriod`
(deterministic; seed-independent).

## Aggregate baseline (reconstructed NMTP process)

`nm_simulate` (customer PL/pgSQL) is **not** in this repository.
`NmtpAggregateBaseline` is a reconstructed 1-minute-step **aggregate of the
NMTP process**, not a clone of a toy DES:

- NMTP calendars (shunt / laycan windows);
- shared crane (4) and crew (8) pools for unload vs berth;
- CrewShift crew drain;
- same weather Markov matrix as the historical model (60-minute steps, RNG
  stream `weather`);
- constant mean service times aligned to NMTP block means (wagon unload ≈37 min,
  truck ≈20 min, ship alongside service ≈15 min crane-cycle mean — not the old
  120 min berth-hold toy).

### Still missing vs full DES (honest gaps)

- Transporter `trailerCapacity` / PTO mega-haul fleet
- MoveTo travel times
- SelectOutput dual unload queue asymmetry beyond gondola/hopper kind
- Stochastic service draws (DES uses triangular/dist; aggregate uses means)
- **CrewShift timing:** the aggregate retries the crew drain every minute until two
  crews are free, which can shift later shifts; DES `crewShiftSrc` follows its own
  arrival schedule. Unlikely to move KPIs past the 10% guide on this synthetic period.

Do **not** force equality by sharing a simplified three-block structure.
If these gaps dominate, report measured |rel| and keep the ≤10% guide.

## KPIs and gate

- **Daily loading** = inbound tons credited to stack / 7 (t/day)
- **Ship dwell** = mean sojourn of ships that completed the berth cycle
- Acceptance: |DES − aggregate| / aggregate ≤ 10% on both KPIs, and DES no
  worse (DES daily loading ≥ 90% of aggregate; DES ship dwell ≤ 110% of
  aggregate). Threshold is **not** loosened if NMTP DES misses.
