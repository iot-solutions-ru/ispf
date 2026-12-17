#!/usr/bin/env python3
"""Optional M/M/1 reference with SimPy (workspace helper; test-side only).

Default: analytical JSON smoke (no SimPy required).
--des / --simpy: real DES when SimPy is importable.
--compare-welch: multi-seed mean W + Welch note.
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
    return {
        "rho": rho,
        "W": 1.0 / (mu - lam),
        "L": rho / (1.0 - rho),
        "Wq": lam / (mu * (mu - lam)),
        "source": "analytical",
    }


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
            yield env.timeout(rng.expovariate(mu))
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
        "source": "simpy",
        "W": mean_w,
        "Wq": max(0.0, mean_w - 1.0 / mu) if sojourns else None,
        "L": (departures / horizon) * mean_w if sojourns and horizon > 0 else None,
        "departures": departures,
        "seed": seed,
        "horizon": horizon,
    }


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--lambda", dest="lam", type=float, default=0.5)
    p.add_argument("--mu", type=float, default=1.0)
    p.add_argument("--horizon", type=float, default=5_000.0)
    p.add_argument("--seed", type=int, default=1)
    p.add_argument("--des", action="store_true")
    p.add_argument("--simpy", action="store_true")
    p.add_argument("--compare-welch", action="store_true")
    p.add_argument("--seeds", type=int, default=8)
    args = p.parse_args()
    run_des = args.des or args.simpy

    if not run_des:
        print(json.dumps(analytical_mm1(args.lam, args.mu), indent=2))
        return

    if args.compare_welch:
        ws = []
        last = None
        for i in range(args.seeds):
            last = simpy_mm1(args.lam, args.mu, args.horizon, args.seed + i)
            ws.append(float(last["W"]))
        print(
            json.dumps(
                {
                    "source": "simpy",
                    "W": sum(ws) / len(ws),
                    "departures": last.get("departures") if last else None,
                    "seed": args.seed,
                    "horizon": args.horizon,
                    "seeds": args.seeds,
                    "W_per_seed": ws,
                    "welch_note": "Welch p>0.05 expected vs ISPF with enough seeds; not computed here.",
                },
                indent=2,
            )
        )
        return

    print(json.dumps(simpy_mm1(args.lam, args.mu, args.horizon, args.seed), indent=2))


if __name__ == "__main__":
    main()
