#!/usr/bin/env python3
"""Test-side M/M/1 reference (not a runtime dependency).

Prefer SimPy when installed; otherwise print analytical M/M/1 KPIs so CI can
cross-check ISPF Sim without pulling SimPy into the product classpath.

Usage:
  python3 mm1_simpy_reference.py
  python3 mm1_simpy_reference.py --simpy   # requires: pip install simpy
"""

from __future__ import annotations

import argparse
import json
import math
import random


def analytical_mm1(lam: float, mu: float) -> dict[str, float]:
    rho = lam / mu
    if rho >= 1:
        raise SystemExit("unstable M/M/1")
    w = 1.0 / (mu - lam)
    l = rho / (1.0 - rho)
    wq = lam / (mu * (mu - lam))
    return {"rho": rho, "W": w, "L": l, "Wq": wq, "source": "analytical"}


def simpy_mm1(lam: float, mu: float, horizon: float, seed: int) -> dict[str, float]:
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
    return {
        "W": mean_w,
        "departures": float(departures),
        "source": "simpy",
        "seed": float(seed),
        "horizon": horizon,
    }


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--lambda", dest="lam", type=float, default=0.5)
    p.add_argument("--mu", type=float, default=1.0)
    p.add_argument("--horizon", type=float, default=20_000.0)
    p.add_argument("--seed", type=int, default=1000)
    p.add_argument("--simpy", action="store_true")
    args = p.parse_args()
    out = analytical_mm1(args.lam, args.mu)
    if args.simpy:
        out["simpy"] = simpy_mm1(args.lam, args.mu, args.horizon, args.seed)
    print(json.dumps(out, indent=2))


if __name__ == "__main__":
    main()
