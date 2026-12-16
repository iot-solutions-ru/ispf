#!/usr/bin/env python3
"""Salabim DES references for §5 (mm1 + bank). Complex models stay SimPy-only.

JaamSim is not wired: no headless Maven/PyPI artifact suitable for pr-fast
(desktop Java app, multi-hundred-MB download, GUI-centric workflow).
Requires: pip install salabim greenlet
"""

from __future__ import annotations

import argparse
import json
import random


def require_salabim():
    try:
        import salabim as sim  # type: ignore
        return sim
    except ImportError as ex:
        raise SystemExit(f"Salabim not installed: {ex}") from ex


def mm1(sim, lam: float, mu: float, horizon: float, seed: int) -> dict:
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = sim.Environment(trace=False, random_seed=seed)

    class Server(sim.Resource):
        pass

    server = Server(name="server", capacity=1)

    class Customer(sim.Component):
        def process(self):
            a = env.now()
            self.request(server)
            self.hold(rng.expovariate(mu))
            sojourns.append(env.now() - a)

    class Generator(sim.Component):
        def process(self):
            while True:
                self.hold(rng.expovariate(lam))
                Customer()

    Generator()
    env.run(till=horizon)
    w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    return {"source": "salabim", "model": "mm1", "W": w, "departures": len(sojourns), "seed": seed}


def bank(sim, lam: float, mu: float, c: int, horizon: float, seed: int) -> dict:
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = sim.Environment(trace=False, random_seed=seed)

    class Teller(sim.Resource):
        pass

    tellers = Teller(name="tellers", capacity=c)

    class Customer(sim.Component):
        def process(self):
            a = env.now()
            self.request(tellers)
            self.hold(rng.expovariate(mu))
            sojourns.append(env.now() - a)

    class Generator(sim.Component):
        def process(self):
            while True:
                self.hold(rng.expovariate(lam))
                Customer()

    Generator()
    env.run(till=horizon)
    w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    return {"source": "salabim", "model": "bank", "W": w, "departures": len(sojourns), "seed": seed}


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--model", required=True, choices=["mm1", "bank"])
    p.add_argument("--des", action="store_true", required=True)
    p.add_argument("--lambda", dest="lam", type=float, default=0.5)
    p.add_argument("--mu", type=float, default=1.0)
    p.add_argument("--servers", type=int, default=3)
    p.add_argument("--horizon", type=float, default=8_000.0)
    p.add_argument("--seed", type=int, default=1000)
    args = p.parse_args()
    sim = require_salabim()
    if args.model == "mm1":
        out = mm1(sim, args.lam, args.mu, args.horizon, args.seed)
    else:
        out = bank(sim, args.lam, args.mu, args.servers, args.horizon, args.seed)
    print(json.dumps(out))


if __name__ == "__main__":
    main()
