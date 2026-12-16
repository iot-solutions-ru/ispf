#!/usr/bin/env python3
"""Test-side M/M/1 reference twin for Salabim (not a runtime dependency).

Default: print analytical M/M/1 KPIs (CI smoke — no Salabim required).
--des / --salabim: run a real Salabim DES when the package is importable.
--compare-welch: multi-seed DES means + note for Welch t-test vs ISPF.

Usage:
  python3 mm1_salabim_reference.py
  python3 mm1_salabim_reference.py --des
  python3 mm1_salabim_reference.py --des --compare-welch --seeds 8
"""

from __future__ import annotations

import argparse
import json
import random


def analytical_mm1(lam: float, mu: float) -> dict:
    rho = lam / mu
    if rho >= 1:
        raise SystemExit("unstable M/M/1")
    w = 1.0 / (mu - lam)
    l = rho / (1.0 - rho)
    wq = lam / (mu * (mu - lam))
    return {"rho": rho, "W": w, "L": l, "Wq": wq, "source": "analytical"}


def salabim_mm1(lam: float, mu: float, horizon: float, seed: int) -> dict:
    try:
        import salabim as sim  # type: ignore
    except ImportError as ex:
        raise SystemExit(f"Salabim not installed: {ex}") from ex

    rng = random.Random(seed)
    sojourns: list[float] = []
    departures = 0

    env = sim.Environment(trace=False, random_seed=seed)

    class Server(sim.Resource):
        pass

    server = Server(name="server", capacity=1)

    class Customer(sim.Component):
        def process(self):
            nonlocal departures
            arrival = env.now()
            self.request(server)
            self.hold(rng.expovariate(mu))
            sojourns.append(env.now() - arrival)
            departures += 1

    class Arrivals(sim.Component):
        def process(self):
            while True:
                self.hold(rng.expovariate(lam))
                Customer()

    Arrivals()
    env.run(till=horizon)
    mean_w = sum(sojourns) / len(sojourns) if sojourns else float("nan")
    mean_wq = max(0.0, mean_w - 1.0 / mu) if sojourns else None
    return {
        "source": "salabim",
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
    p.add_argument("--des", action="store_true", help="run Salabim DES (alias of --salabim)")
    p.add_argument("--salabim", action="store_true", help="run Salabim DES")
    p.add_argument(
        "--compare-welch",
        action="store_true",
        help="with --des: run multiple seeds and print mean W + Welch note",
    )
    p.add_argument("--seeds", type=int, default=8, help="seed count for --compare-welch")
    args = p.parse_args()
    run_des = args.des or args.salabim

    if not run_des:
        print(json.dumps(analytical_mm1(args.lam, args.mu), indent=2))
        return

    if args.compare_welch:
        ws: list[float] = []
        last: dict | None = None
        for i in range(args.seeds):
            seed = args.seed + i
            last = salabim_mm1(args.lam, args.mu, args.horizon, seed)
            ws.append(float(last["W"]))
        mean_w = sum(ws) / len(ws)
        out = {
            "source": "salabim",
            "W": mean_w,
            "Wq": last.get("Wq") if last else None,
            "L": last.get("L") if last else None,
            "departures": last.get("departures") if last else None,
            "seed": args.seed,
            "horizon": args.horizon,
            "seeds": args.seeds,
            "W_per_seed": ws,
            "welch_note": (
                "Compare ISPF vs Salabim seed-wise W with Welch two-sample t-test; "
                "with ≥8 seeds expect p>0.05 when engines match. Not computed here."
            ),
        }
        print(json.dumps(out, indent=2))
        return

    print(json.dumps(salabim_mm1(args.lam, args.mu, args.horizon, args.seed), indent=2))


if __name__ == "__main__":
    main()
