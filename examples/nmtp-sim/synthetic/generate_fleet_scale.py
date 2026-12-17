#!/usr/bin/env python3
"""Generate a SYNTHETIC NMTP fleet-scale param overlay (pool slots, not named units).

Example:
  python3 generate_fleet_scale.py --target-slots 300 --write
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

DEFAULT_MIX = (4, 6, 4, 8, 2)  # crane : tractor : loader : crew : berth (demo)
PARAM_NAMES = (
    "craneCount",
    "tractorCount",
    "loaderCount",
    "crewCount",
    "berthCount",
)


def allocate(target: int, mix: tuple[int, ...]) -> dict[str, int]:
    if target < 1:
        raise SystemExit("--target-slots must be >= 1")
    if len(mix) != 5 or any(w < 1 for w in mix):
        raise SystemExit("--mix needs five positive integers")
    weight = sum(mix)
    raw = [target * w / weight for w in mix]
    counts = [int(x) for x in raw]
    # Largest-remainder so sum == target
    remainders = sorted(
        range(5), key=lambda i: (raw[i] - counts[i], -i), reverse=True
    )
    missing = target - sum(counts)
    for i in range(missing):
        counts[remainders[i % 5]] += 1
    # Ensure every pool keeps at least 1 slot when target >= 5
    if target >= 5:
        for i in range(5):
            if counts[i] < 1:
                donor = max(range(5), key=lambda j: counts[j])
                if counts[donor] > 1:
                    counts[donor] -= 1
                    counts[i] += 1
    return dict(zip(PARAM_NAMES, counts))


def build_overlay(target: int, mix: tuple[int, ...], seed: int) -> dict:
    params = allocate(target, mix)
    assert sum(params.values()) == target, params
    scenario_id = f"fleetScale{target}"
    return {
        "label": "SYNTHETIC",
        "note": (
            "Pool-slot budget only — not individual equipment units. "
            "Not customer data. See EQUIPMENT-SCALE-300.md."
        ),
        "targetSlots": target,
        "mixWeights": {
            "crane": mix[0],
            "tractor": mix[1],
            "loader": mix[2],
            "crew": mix[3],
            "berth": mix[4],
        },
        "params": params,
        "modelPatches": {
            "resources.berths.capacity": "param.berthCount",
            "parameters.addIfMissing": {
                "name": "berthCount",
                "type": "int",
                "default": 2,
            },
        },
        "scenario": {
            "id": scenario_id,
            "name": scenario_id,
            "params": params,
            "seed": seed,
        },
    }


def main(argv: list[str] | None = None) -> int:
    here = Path(__file__).resolve().parent
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--target-slots", type=int, default=300)
    p.add_argument(
        "--mix",
        default="4:6:4:8:2",
        help="crane:tractor:loader:crew:berth weights (default demo ratio)",
    )
    p.add_argument("--seed", type=int, default=1)
    p.add_argument(
        "--write",
        action="store_true",
        help="Write synthetic/fleet-scale-<N>.overlay.json",
    )
    p.add_argument(
        "--out",
        type=Path,
        default=None,
        help="Output path (default: fleet-scale-<N>.overlay.json beside this script)",
    )
    args = p.parse_args(argv)
    mix = tuple(int(x) for x in args.mix.split(":"))
    overlay = build_overlay(args.target_slots, mix, args.seed)
    text = json.dumps(overlay, indent=2) + "\n"
    out = args.out or (here / f"fleet-scale-{args.target_slots}.overlay.json")
    if args.write:
        out.write_text(text, encoding="utf-8")
        print(f"wrote {out}", file=sys.stderr)
    else:
        sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
