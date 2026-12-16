#!/usr/bin/env python3
"""Optional M/M/1 reference with SimPy (test-side only)."""
from __future__ import annotations

import sys

try:
    import simpy  # type: ignore
    import random
except ImportError:
    print("SKIP: simpy not installed")
    sys.exit(0)


def run(seed: int = 1, horizon: float = 5000.0, lam: float = 0.5, mu: float = 1.0) -> float:
    rng = random.Random(seed)
    env = simpy.Environment()
    server = simpy.Resource(env, capacity=1)
    sojourns: list[float] = []

    def job():
        arrival = env.now
        with server.request() as req:
            yield req
            yield env.timeout(rng.expovariate(mu))
            sojourns.append(env.now - arrival)

    def arrivals():
        while True:
            yield env.timeout(rng.expovariate(lam))
            env.process(job())

    env.process(arrivals())
    env.run(until=horizon)
    mean_w = sum(sojourns) / max(1, len(sojourns))
    print(f"simpy M/M/1 mean sojourn={mean_w:.3f} (analytic=2.0) n={len(sojourns)}")
    return mean_w


if __name__ == "__main__":
    run()
