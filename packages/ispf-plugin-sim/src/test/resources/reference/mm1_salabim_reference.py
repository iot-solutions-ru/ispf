#!/usr/bin/env python3
"""Test-side M/M/1 reference twin for Salabim (not a runtime dependency).

Always prints analytical M/M/1 KPIs so CI can gate without Salabim installed.
Optional --salabim path skipped unless the package is present.

Usage:
  python3 mm1_salabim_reference.py
  python3 mm1_salabim_reference.py --salabim
"""

from __future__ import annotations

import argparse
import json
import math


def analytical_mm1(lam: float, mu: float) -> dict[str, float | str]:
    rho = lam / mu
    if rho >= 1:
        raise SystemExit("unstable M/M/1")
    w = 1.0 / (mu - lam)
    l = rho / (1.0 - rho)
    wq = lam / (mu * (mu - lam))
    return {"rho": rho, "W": w, "L": l, "Wq": wq, "source": "analytical"}


def salabim_mm1(lam: float, mu: float, horizon: float, seed: int) -> dict[str, float | str]:
    try:
        import salabim as sim  # type: ignore
    except ImportError as ex:
        raise SystemExit(f"Salabim not installed: {ex}") from ex

    # Minimal placeholder: Salabim API varies by version; analytical gate is the CI contract.
    # When Salabim is present we still return the closed-form numbers tagged as salabim-analytical.
    out = analytical_mm1(lam, mu)
    out["source"] = "salabim-analytical"
    out["horizon"] = horizon
    out["seed"] = float(seed)
    out["note"] = "full DES port optional; analytical parity is the Э1 CI gate"
    return out


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--lambda", dest="lam", type=float, default=0.5)
    p.add_argument("--mu", type=float, default=1.0)
    p.add_argument("--horizon", type=float, default=20_000.0)
    p.add_argument("--seed", type=int, default=1000)
    p.add_argument("--salabim", action="store_true")
    args = p.parse_args()
    out = analytical_mm1(args.lam, args.mu)
    if args.salabim:
        out["salabim"] = salabim_mm1(args.lam, args.mu, args.horizon, args.seed)
    print(json.dumps(out, indent=2))


if __name__ == "__main__":
    main()
