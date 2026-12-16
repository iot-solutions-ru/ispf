#!/usr/bin/env python3
"""SimPy DES references for §5 cross-check models (test-only).

Models: bank (M/M/c), jobshop, berth (berth+crane), conveyor (failures),
assembly (Match of two part streams).

Usage:
  python3 des_models_simpy.py --model bank --des --seed 1000
"""

from __future__ import annotations

import argparse
import json
import random
import sys


def require_simpy():
    try:
        import simpy  # type: ignore
        return simpy
    except ImportError as ex:
        raise SystemExit(f"SimPy not installed: {ex}") from ex


def bank(simpy, lam: float, mu: float, c: int, horizon: float, seed: int) -> dict:
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = simpy.Environment()
    servers = simpy.Resource(env, capacity=c)

    def customer(env):
        a = env.now
        with servers.request() as req:
            yield req
            yield env.timeout(rng.expovariate(mu))
            sojourns.append(env.now - a)

    def arrivals(env):
        while True:
            yield env.timeout(rng.expovariate(lam))
            env.process(customer(env))

    env.process(arrivals(env))
    env.run(until=horizon)
    w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    return {"source": "simpy", "model": "bank", "W": w, "departures": len(sojourns), "seed": seed}


def jobshop(simpy, horizon: float, seed: int) -> dict:
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = simpy.Environment()
    m1 = simpy.Resource(env, capacity=1)
    m2 = simpy.Resource(env, capacity=1)

    def job(env):
        a = env.now
        with m1.request() as r1:
            yield r1
            yield env.timeout(rng.expovariate(1.0))
        with m2.request() as r2:
            yield r2
            yield env.timeout(rng.expovariate(1.2))
        sojourns.append(env.now - a)

    def arrivals(env):
        while True:
            yield env.timeout(rng.expovariate(0.4))
            env.process(job(env))

    env.process(arrivals(env))
    env.run(until=horizon)
    w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    return {"source": "simpy", "model": "jobshop", "W": w, "departures": len(sojourns), "seed": seed}


def berth(simpy, horizon: float, seed: int) -> dict:
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = simpy.Environment()
    berths = simpy.Resource(env, capacity=2)
    cranes = simpy.Resource(env, capacity=3)

    def ship(env):
        a = env.now
        with berths.request() as b:
            yield b
            with cranes.request() as c:
                yield c
                yield env.timeout(rng.expovariate(0.2))
        sojourns.append(env.now - a)

    def arrivals(env):
        while True:
            yield env.timeout(rng.expovariate(0.15))
            env.process(ship(env))

    env.process(arrivals(env))
    env.run(until=horizon)
    w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    return {"source": "simpy", "model": "berth", "W": w, "departures": len(sojourns), "seed": seed}


def conveyor(simpy, horizon: float, seed: int) -> dict:
    """Single server with periodic downtime: open 95 of every 100 minutes."""
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = simpy.Environment()
    line = simpy.Resource(env, capacity=1)

    def line_up(t: float) -> bool:
        return (t % 100.0) < 95.0

    def unit(env):
        a = env.now
        while not line_up(env.now):
            yield env.timeout(0.25)
        with line.request() as req:
            yield req
            while not line_up(env.now):
                yield env.timeout(0.25)
            yield env.timeout(rng.expovariate(1.0))
        sojourns.append(env.now - a)

    def arrivals(env):
        while True:
            yield env.timeout(rng.expovariate(0.5))
            env.process(unit(env))

    env.process(arrivals(env))
    env.run(until=horizon)
    w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    return {"source": "simpy", "model": "conveyor", "W": w, "departures": len(sojourns), "seed": seed}


def assembly(simpy, horizon: float, seed: int) -> dict:
    """Two identical part streams into Match/Combine of size 2 (any two parts).

    Mirrors ISPF Match which batches by count, not by typed A+B pairing.
    Sojourn of an assembly = now − arrival of the earlier (lead) part.
    """
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = simpy.Environment()
    store: list[float] = []

    def try_match():
        if len(store) >= 2:
            t0 = store.pop(0)
            store.pop(0)
            sojourns.append(env.now - t0)

    def part_stream(env):
        while True:
            yield env.timeout(rng.expovariate(0.5))
            store.append(env.now)
            try_match()

    env.process(part_stream(env))
    env.process(part_stream(env))
    env.run(until=horizon)
    w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    return {"source": "simpy", "model": "assembly", "W": w, "departures": len(sojourns), "seed": seed}


def mm1(simpy, lam: float, mu: float, horizon: float, seed: int) -> dict:
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = simpy.Environment()
    server = simpy.Resource(env, capacity=1)

    def customer(env):
        a = env.now
        with server.request() as req:
            yield req
            yield env.timeout(rng.expovariate(mu))
            sojourns.append(env.now - a)

    def arrivals(env):
        while True:
            yield env.timeout(rng.expovariate(lam))
            env.process(customer(env))

    env.process(arrivals(env))
    env.run(until=horizon)
    w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    return {"source": "simpy", "model": "mm1", "W": w, "departures": len(sojourns), "seed": seed}


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--model", required=True, choices=["mm1", "bank", "jobshop", "berth", "conveyor", "assembly"])
    p.add_argument("--des", action="store_true", required=True)
    p.add_argument("--lambda", dest="lam", type=float, default=0.5)
    p.add_argument("--mu", type=float, default=1.0)
    p.add_argument("--servers", type=int, default=3)
    p.add_argument("--horizon", type=float, default=8_000.0)
    p.add_argument("--seed", type=int, default=1000)
    args = p.parse_args()
    simpy = require_simpy()
    if args.model == "mm1":
        out = mm1(simpy, args.lam, args.mu, args.horizon, args.seed)
    elif args.model == "bank":
        out = bank(simpy, args.lam, args.mu, args.servers, args.horizon, args.seed)
    elif args.model == "jobshop":
        out = jobshop(simpy, args.horizon, args.seed)
    elif args.model == "berth":
        out = berth(simpy, args.horizon, args.seed)
    elif args.model == "conveyor":
        out = conveyor(simpy, args.horizon, args.seed)
    else:
        out = assembly(simpy, args.horizon, args.seed)
    print(json.dumps(out))


if __name__ == "__main__":
    main()
