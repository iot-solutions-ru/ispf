#!/usr/bin/env python3
"""Test-side M/M/1 reference (not a runtime dependency).

Default: print analytical M/M/1 KPIs (CI smoke — no SimPy required).
--des / --simpy: run a real SimPy DES when the package is importable.
--compare-welch: multi-seed DES means + note for Welch t-test vs ISPF.

Usage:
  python3 mm1_simpy_reference.py
  python3 mm1_simpy_reference.py --des
  python3 mm1_simpy_reference.py --des --compare-welch --seeds 8
"""

from __future__ import annotations

import argparse
import json
import random
import sys


def analytical_mm1(lam: float, mu: float) -> dict:
    rho = lam / mu
    if rho >= 1:
        raise SystemExit("unstable M/M/1")
    w = 1.0 / (mu - lam)
    l = rho / (1.0 - rho)
    wq = lam / (mu * (mu - lam))
    return {"rho": rho, "W": w, "L": l, "Wq": wq, "source": "analytical"}


def simpy_mm1(lam: float, mu: float, horizon: float, seed: int) -> dict:
    try:
        import simpy  # type: ignore
    except ImportError as ex:
        raise SystemExit(f"SimPy not installed: {ex}") from ex

    rng = random.Random(seed)
    sojourns: list[float] = []
    departures = 0

    env = simpy.Environment()
    server = simpy.Resource(env, capacity=1)

    def customer(env, server):
        nonlocal departures
        arrival = env.now
        with server.request() as req:
            yield req
            service = rng.expovariate(mu)
            yield env.timeout(service)
            sojourns.append(env.now - arrival)
            departures += 1

    def arrivals(env):
        while True:
            yield env.timeout(rng.expovariate(lam))
            env.process(customer(env, server))

    env.process(arrivals(env))
    env.run(until=horizon)
    mean_w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    mean_wq = None
    # Queue wait ≈ sojourn − mean service; report Wq only when enough samples.
    if sojourns:
        mean_wq = max(0.0, mean_w - 1.0 / mu)
    return {
        "source": "simpy",
        "W": mean_w,
        "Wq": mean_wq,
        "L": (departures / horizon) * mean_w if sojourns and horizon > 0 else None,
        "departures": departures,
        "seed": seed,
        "horizon": horizon,
    }


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--lambda", dest="lam", type=float, default=0.5)
    p.add_argument("--mu", type=float, default=1.0)
    p.add_argument("--horizon", type=float, default=20_000.0)
    p.add_argument("--seed", type=int, default=1000)
    p.add_argument("--des", action="store_true", help="run SimPy DES (alias of --simpy)")
    p.add_argument("--simpy", action="store_true", help="run SimPy DES")
    p.add_argument(
        "--compare-welch",
        action="store_true",
        help="with --des: run multiple seeds and print mean W + Welch note",
    )
    p.add_argument("--seeds", type=int, default=8, help="seed count for --compare-welch")
    args = p.parse_args()
    run_des = args.des or args.simpy

    if not run_des:
        print(json.dumps(analytical_mm1(args.lam, args.mu), indent=2))
        return

    if args.compare_welch:
        ws: list[float] = []
        last: dict | None = None
        for i in range(args.seeds):
            seed = args.seed + i
            last = simpy_mm1(args.lam, args.mu, args.horizon, seed)
            ws.append(float(last["W"]))
        mean_w = sum(ws) / len(ws)
        out = {
            "source": "simpy",
            "W": mean_w,
            "Wq": last.get("Wq") if last else None,
            "L": last.get("L") if last else None,
            "departures": last.get("departures") if last else None,
            "seed": args.seed,
            "horizon": args.horizon,
            "seeds": args.seeds,
            "W_per_seed": ws,
            "welch_note": (
                "Compare ISPF vs SimPy seed-wise W with Welch two-sample t-test; "
                "with ≥8 seeds expect p>0.05 when engines match. Not computed here."
            ),
        }
        print(json.dumps(out, indent=2))
        return

    print(json.dumps(simpy_mm1(args.lam, args.mu, args.horizon, args.seed), indent=2))


if __name__ == "__main__":
    main()
