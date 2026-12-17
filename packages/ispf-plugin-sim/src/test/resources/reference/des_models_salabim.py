#!/usr/bin/env python3
"""Salabim DES references for all five §5 models (test-only).

Requires: pip install salabim greenlet
JaamSim is separate — see reference/README.md and JaamSimHeadlessProbeTest.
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
    return _out("mm1", sojourns, seed)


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
    return _out("bank", sojourns, seed)


def jobshop(sim, horizon: float, seed: int) -> dict:
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = sim.Environment(trace=False, random_seed=seed)

    class M1(sim.Resource):
        pass

    class M2(sim.Resource):
        pass

    m1 = M1(name="m1", capacity=1)
    m2 = M2(name="m2", capacity=1)

    class Job(sim.Component):
        def process(self):
            a = env.now()
            self.request(m1)
            self.hold(rng.expovariate(1.0))
            self.release(m1)
            self.request(m2)
            self.hold(rng.expovariate(1.2))
            self.release(m2)
            sojourns.append(env.now() - a)

    class Generator(sim.Component):
        def process(self):
            while True:
                self.hold(rng.expovariate(0.4))
                Job()

    Generator()
    env.run(till=horizon)
    return _out("jobshop", sojourns, seed)


def berth(sim, horizon: float, seed: int) -> dict:
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = sim.Environment(trace=False, random_seed=seed)

    class Berths(sim.Resource):
        pass

    class Cranes(sim.Resource):
        pass

    berths = Berths(name="berths", capacity=2)
    cranes = Cranes(name="cranes", capacity=3)

    class Ship(sim.Component):
        def process(self):
            a = env.now()
            self.request(berths)
            self.request(cranes)
            self.hold(rng.expovariate(0.2))
            self.release(cranes)
            self.release(berths)
            sojourns.append(env.now() - a)

    class Generator(sim.Component):
        def process(self):
            while True:
                self.hold(rng.expovariate(0.15))
                Ship()

    Generator()
    env.run(till=horizon)
    return _out("berth", sojourns, seed)


def conveyor(sim, horizon: float, seed: int) -> dict:
    """Periodic downtime: open 95 of every 100 minutes (matches SimPy twin)."""
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = sim.Environment(trace=False, random_seed=seed)

    class Line(sim.Resource):
        pass

    line = Line(name="line", capacity=1)

    def line_up(t: float) -> bool:
        return (t % 100.0) < 95.0

    class Unit(sim.Component):
        def process(self):
            a = env.now()
            while not line_up(env.now()):
                self.hold(0.25)
            self.request(line)
            while not line_up(env.now()):
                self.hold(0.25)
            self.hold(rng.expovariate(1.0))
            self.release(line)
            sojourns.append(env.now() - a)

    class Generator(sim.Component):
        def process(self):
            while True:
                self.hold(rng.expovariate(0.5))
                Unit()

    Generator()
    env.run(till=horizon)
    return _out("conveyor", sojourns, seed)


def assembly(sim, horizon: float, seed: int) -> dict:
    """Two part streams into Match of size 2 (any two parts) — mirrors ISPF Match."""
    rng = random.Random(seed)
    sojourns: list[float] = []
    env = sim.Environment(trace=False, random_seed=seed)
    store: list[float] = []

    class Part(sim.Component):
        def process(self):
            store.append(env.now())
            if len(store) >= 2:
                t0 = store.pop(0)
                store.pop(0)
                sojourns.append(env.now() - t0)

    class Stream(sim.Component):
        def process(self):
            while True:
                self.hold(rng.expovariate(0.5))
                Part()

    Stream()
    Stream()
    env.run(till=horizon)
    return _out("assembly", sojourns, seed)


def _out(model: str, sojourns: list[float], seed: int) -> dict:
    w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    # Cap samples for JSON size; enough for two-sample KS vs ISPF passports.
    sample = sojourns[:5000]
    return {
        "source": "salabim",
        "model": model,
        "W": w,
        "departures": len(sojourns),
        "seed": seed,
        "sojourns": sample,
    }


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument(
        "--model",
        required=True,
        choices=["mm1", "bank", "jobshop", "berth", "conveyor", "assembly"],
    )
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
    elif args.model == "bank":
        out = bank(sim, args.lam, args.mu, args.servers, args.horizon, args.seed)
    elif args.model == "jobshop":
        out = jobshop(sim, args.horizon, args.seed)
    elif args.model == "berth":
        out = berth(sim, args.horizon, args.seed)
    elif args.model == "conveyor":
        out = conveyor(sim, args.horizon, args.seed)
    else:
        out = assembly(sim, args.horizon, args.seed)
    print(json.dumps(out))


if __name__ == "__main__":
    main()
