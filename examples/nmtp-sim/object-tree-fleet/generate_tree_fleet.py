#!/usr/bin/env python3
"""Regenerate SYNTHETIC ~300 object-tree equipment twins + tree-bound NMTP model."""

from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent
MIX = {"cranes": 50, "tractors": 75, "loaders": 50, "crews": 100, "berths": 25}
BASE = "root.platform.nmtp-fleet"
NAME_PREFIX = {
    "cranes": "crane",
    "tractors": "tractor",
    "loaders": "loader",
    "crews": "crew",
    "berths": "berth",
}


def main() -> None:
    assert sum(MIX.values()) == 300
    folders = [
        {
            "parentPath": "root.platform",
            "name": "nmtp-fleet",
            "type": "CUSTOM",
            "displayName": "NMTP equipment twins (SYNTHETIC)",
            "description": "Parent folder for ~300 SYNTHETIC equipment digital twins",
        }
    ]
    for pool in MIX:
        folders.append(
            {
                "parentPath": BASE,
                "name": pool,
                "type": "CUSTOM",
                "displayName": f"NMTP {pool}",
                "description": f"SYNTHETIC {pool} units — not a customer fleet register",
            }
        )

    units: list[dict] = []
    objects = list(folders)
    for pool, count in MIX.items():
        parent = f"{BASE}.{pool}"
        prefix = NAME_PREFIX[pool]
        for i in range(1, count + 1):
            name = f"{prefix}-{i:03d}"
            path = f"{parent}.{name}"
            units.append(
                {
                    "objectPath": path,
                    "pool": pool,
                    "objectType": "CUSTOM",
                    "source": "SYNTHETIC",
                    "sourceRationale": "Demo equipment twin; not customer data",
                    "ratedTons": 70.0 if pool in ("cranes", "loaders") else 0.0,
                    "simUtil": 0.0,
                    "forecastUtil": 0.0,
                }
            )
            objects.append(
                {
                    "parentPath": parent,
                    "name": name,
                    "type": "CUSTOM",
                    "displayName": name,
                    "description": f"SYNTHETIC {pool} unit twin",
                    "parameters": {"source": "SYNTHETIC", "pool": pool},
                }
            )

    objects.append(
        {
            "parentPath": BASE,
            "name": "results",
            "type": "CUSTOM",
            "displayName": "NMTP sim results",
            "description": "Opt-in aggregate KPI write-back target (SYNTHETIC)",
        }
    )

    doc = {
        "format": "sim-model-v1",
        "id": "nmtp-metals-export-tree",
        "version": "1.0.0-e5-tree",
        "time": {
            "unit": "min",
            "start": "2026-03-01T08:00:00+03:00",
            "horizon": "2h",
            "warmup": "0",
            "tickResolutionMs": 60000,
        },
        "parameters": [
            {
                "name": "arrivalMeanMin",
                "type": "double",
                "default": 45,
                "source": "SYNTHETIC",
                "sourceRationale": "Demo IA",
            }
        ],
        "distributions": {"svc": {"type": "constant", "value": 35}},
        "resources": [{"id": pool, "kind": "pool", "capacity": 0} for pool in MIX],
        "treeBindings": {
            "resources": [
                {
                    "resourceId": pool,
                    "mode": "unitsFromTree",
                    "selector": {
                        "parentPath": f"{BASE}.{pool}",
                        "objectType": "CUSTOM",
                        "includeDescendants": True,
                    },
                    "unitIdFrom": "objectPath",
                    "capacityPerObject": 1,
                    "variableNames": ["source", "ratedTons", "simUtil", "forecastUtil"],
                }
                for pool in MIX
            ],
            "writeBack": {
                "enabled": False,
                "variables": [
                    {
                        "kpi": "util.cranes",
                        "objectPath": f"{BASE}.results",
                        "variableName": "forecastUtilCranes",
                    }
                ],
                "perUnit": [
                    {
                        "resourceId": "cranes",
                        "variableName": "forecastUtil",
                        "kpiPrefix": "util.",
                    }
                ],
            },
        },
        "flow": [
            {
                "id": "src",
                "block": "Source",
                "interarrival": 45,
                "entity": "wagon",
                "next": "svc",
            },
            {
                "id": "svc",
                "block": "Service",
                "seize": "cranes",
                "delay": "dist.svc",
                "next": "sink",
            },
            {"id": "sink", "block": "Sink"},
        ],
        "outputs": {
            "kpi": [
                "departures",
                "util.cranes",
                "util.tractors",
                "util.loaders",
                "util.crews",
                "util.berths",
            ]
        },
    }

    (ROOT / "units-300.json").write_text(
        json.dumps(
            {
                "label": "SYNTHETIC",
                "note": "Individual equipment digital twins in the object tree. Not customer data.",
                "targetUnits": 300,
                "parentPath": BASE,
                "mix": MIX,
                "variables": ["source", "ratedTons", "simUtil", "forecastUtil"],
                "units": units,
            },
            indent=2,
        )
        + "\n",
        encoding="utf-8",
    )
    (ROOT / "sim-model-tree-bound.json").write_text(
        json.dumps(doc, indent=2) + "\n", encoding="utf-8"
    )
    bundle = {
        "version": "1.0.0-e5-tree",
        "displayName": "NMTP object-tree equipment twins (SYNTHETIC)",
        "tablePrefix": "",
        "schemaName": None,
        "metadata": {"provenance": "SYNTHETIC", "unitCount": 300, "adr": "0084"},
        "migrations": [],
        "blueprints": [],
        "objects": objects,
        "simModels": [
            {
                "name": "nmtp-metals-export-tree",
                "displayName": "NMTP metals export (tree-bound)",
                "parentPath": "root.platform.sim-models",
                "document": doc,
            }
        ],
    }
    (ROOT / "bundle.json").write_text(json.dumps(bundle, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {len(units)} units, {len(objects)} objects → {ROOT}")


if __name__ == "__main__":
    main()
