#!/usr/bin/env python3
"""Generate SYNTHETIC NMTP INSTANCE twins (~300 units, 20+ models) + root population bindings.

Equipment and personnel are CUSTOM INSTANCE twins (NOT DEVICE). sim-model-v1 uses a root
`population` array (Object Query `from` + optional templateId). Resource `capacity` /
`param.*` remain the CI fallback when population is not resolved.

  python3 generate_population_fleet.py --write
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent
# App-scoped twin tree (matches population from examples in ADR-0083 guidance).
BASE = "root.apps.nmtp"
PARENT_SIM = "root.platform.sim-models"

EQUIPMENT_CLASSES: dict[str, dict] = {
    "crane": {
        "folder": "equipment.cranes",
        "blueprint": "nmtp-crane-v1",
        "resourceId": "cranes",
        "prefix": "crane",
        "count": 50,
        "models": [
            "Gottwald_GHMK6407",
            "Liebherr_LHM550",
            "Konecranes_STS_40t",
            "Fantuzzi_MHC200",
            "Demag_CC2800",
            "ZPMC_STS_65t",
        ],
        "ratedTons": 70.0,
        "pathPattern": f"{BASE}.equipment.cranes.*",
    },
    "tractor": {
        "folder": "equipment.tractors",
        "blueprint": "nmtp-tractor-v1",
        "resourceId": "tractors",
        "prefix": "tractor",
        "count": 55,
        "models": [
            "Terberg_YT223",
            "Kalmar_T2",
            "Capacity_TJ9000",
            "Sany_SM425",
            "MAFI_MT30",
        ],
        "ratedTons": 0.0,
        "pathPattern": f"{BASE}.equipment.tractors.*",
    },
    "loader": {
        "folder": "equipment.loaders",
        "blueprint": "nmtp-loader-v1",
        "resourceId": "loaders",
        "prefix": "loader",
        "count": 40,
        "models": [
            "Volvo_L220H",
            "Cat_988K",
            "Komatsu_WA480",
            "Liebherr_L586",
            "XCMG_LW900KN",
        ],
        "ratedTons": 40.0,
        "pathPattern": f"{BASE}.equipment.loaders.*",
    },
    "reachstacker": {
        "folder": "equipment.reachstackers",
        "blueprint": "nmtp-reachstacker-v1",
        "resourceId": "loaders",
        "prefix": "rs",
        "count": 10,
        "models": [
            "Kalmar_DRG450",
            "Konecranes_SMV4531",
            "Hyster_RS46",
        ],
        "ratedTons": 45.0,
        "pathPattern": f"{BASE}.equipment.reachstackers.*",
    },
    "forklift": {
        "folder": "equipment.forklifts",
        "blueprint": "nmtp-forklift-v1",
        "resourceId": "loaders",
        "prefix": "fl",
        "count": 20,
        "models": [
            "Hyster_H16XM",
            "Linde_H160",
            "Toyota_8FD160",
            "Kalmar_DCG160",
        ],
        "ratedTons": 16.0,
        "pathPattern": f"{BASE}.equipment.forklifts.*",
    },
    "berth": {
        "folder": "equipment.berths",
        "blueprint": "nmtp-berth-v1",
        "resourceId": "berths",
        "prefix": "berth",
        "count": 25,
        "models": [
            "Quay_West_A",
            "Quay_West_B",
            "Quay_East_C",
            "Quay_East_D",
            "RoRo_Ramp_1",
        ],
        "ratedTons": 0.0,
        "pathPattern": f"{BASE}.equipment.berths.*",
    },
}

PERSONNEL: dict[str, dict] = {
    "gruzchik": {
        "folder": "personnel.gruzchiki",
        "blueprint": "nmtp-personnel-gruzchik-v1",
        "displayRu": "грузчик",
        "prefix": "gruz",
        "count": 40,
        "resourceId": "crews",
        "pathPattern": f"{BASE}.personnel.gruzchiki.*",
    },
    "docker_mech": {
        "folder": "personnel.docker-mehanizatory",
        "blueprint": "nmtp-personnel-docker-meh-v1",
        "displayRu": "докер-механизатор",
        "prefix": "dock",
        "count": 30,
        "resourceId": "crews",
        "pathPattern": f"{BASE}.personnel.docker-mehanizatory.*",
    },
    "stevedore": {
        "folder": "personnel.stividory",
        "blueprint": "nmtp-personnel-stevedore-v1",
        "displayRu": "стивидор",
        "prefix": "stev",
        "count": 20,
        "resourceId": "crews",
        "pathPattern": f"{BASE}.personnel.stividory.*",
    },
    "talman": {
        "folder": "personnel.talmany",
        "blueprint": "nmtp-personnel-talman-v1",
        "displayRu": "тальман",
        "prefix": "tal",
        "count": 10,
        "resourceId": "crews",
        "pathPattern": f"{BASE}.personnel.talmany.*",
    },
}


def _string_var(name: str, description: str, default: str, group: str = "meta") -> dict:
    schema = {"name": "stringValue", "fields": [{"name": "value", "type": "STRING"}]}
    return {
        "name": name,
        "description": description,
        "group": group,
        "readable": True,
        "writable": True,
        "schema": schema,
        "defaultValue": {"schema": schema, "rows": [{"value": default}]},
    }


def _double_var(name: str, description: str, default: float, group: str = "meta") -> dict:
    schema = {"name": "doubleValue", "fields": [{"name": "value", "type": "DOUBLE"}]}
    return {
        "name": name,
        "description": description,
        "group": group,
        "readable": True,
        "writable": True,
        "schema": schema,
        "defaultValue": {"schema": schema, "rows": [{"value": default}]},
    }


def equipment_blueprint(class_key: str, cfg: dict) -> dict:
    return {
        "name": cfg["blueprint"],
        "description": (
            f"NMTP {class_key} digital twin (INSTANCE → CUSTOM). "
            "SYNTHETIC teaching twin — not a driver DEVICE."
        ),
        "type": "INSTANCE",
        "targetObjectType": "CUSTOM",
        "variables": [
            _string_var("source", "Provenance label", "SYNTHETIC"),
            _string_var(
                "sourceRationale",
                "Why this value exists",
                "Demo equipment twin; not customer fleet data",
            ),
            _string_var("equipmentClass", "Equipment class key", class_key),
            _string_var("model", "Manufacturer/model code (SYNTHETIC)", cfg["models"][0]),
            _string_var("resourcePool", "DES resource id this unit contributes to", cfg["resourceId"]),
            _double_var("ratedTons", "Rated capacity fiction (t)", float(cfg["ratedTons"])),
            _double_var("simUtil", "Last observed util (runtime)", 0.0, "runtime"),
            _double_var("forecastUtil", "Forecast util write-back target", 0.0, "runtime"),
        ],
    }


def personnel_blueprint(role_key: str, cfg: dict) -> dict:
    return {
        "name": cfg["blueprint"],
        "description": (
            f"NMTP personnel twin — {cfg['displayRu']} (INSTANCE → CUSTOM). "
            "Not DEVICE. SYNTHETIC staffing fiction."
        ),
        "type": "INSTANCE",
        "targetObjectType": "CUSTOM",
        "variables": [
            _string_var("source", "Provenance label", "SYNTHETIC"),
            _string_var(
                "sourceRationale",
                "Why this value exists",
                "Demo personnel twin; not a customer roster",
            ),
            _string_var("personnelRole", "Role key", role_key),
            _string_var("personnelRoleRu", "Role (RU)", cfg["displayRu"]),
            _string_var("resourcePool", "DES resource id", cfg["resourceId"]),
            _double_var("simUtil", "Last observed util (runtime)", 0.0, "runtime"),
            _double_var("forecastUtil", "Forecast util write-back target", 0.0, "runtime"),
        ],
    }


def population_entry(resource_id: str, path_pattern: str, template_id: str) -> dict:
    """Root population[] entry — Object Query from + templateId (ADR-0083)."""
    return {
        "resourceId": resource_id,
        "from": {
            "sourcePathPattern": path_pattern,
            "objectTypes": ["CUSTOM"],
            "templateId": template_id,
        },
        "attrsFromVariables": {"source": "source"},
        "capacityPerObject": 1,
    }


def build_population_section() -> list[dict]:
    """One population spec per INSTANCE blueprint that contributes to a DES resource."""
    entries: list[dict] = []
    for cfg in EQUIPMENT_CLASSES.values():
        entries.append(
            population_entry(cfg["resourceId"], cfg["pathPattern"], cfg["blueprint"])
        )
    for cfg in PERSONNEL.values():
        entries.append(
            population_entry(cfg["resourceId"], cfg["pathPattern"], cfg["blueprint"])
        )
    return entries


def pool_resources() -> list[dict]:
    """DES resources stay kind=pool; capacity param is CI fallback when population unresolved."""
    return [
        {
            "id": "cranes",
            "kind": "pool",
            "capacity": "param.craneCount",
            "source": "SYNTHETIC",
            "sourceRationale": "Fallback when root population is not resolved",
        },
        {
            "id": "tractors",
            "kind": "pool",
            "capacity": "param.tractorCount",
            "calendar": "shifts-2x12",
            "source": "SYNTHETIC",
            "sourceRationale": "Fallback tractor pool",
        },
        {
            "id": "loaders",
            "kind": "pool",
            "capacity": "param.loaderCount",
            "calendar": "shifts-2x12",
            "source": "SYNTHETIC",
            "sourceRationale": "Fallback; population adds loaders+RS+FL counts",
        },
        {
            "id": "crews",
            "kind": "pool",
            "capacity": "param.crewCount",
            "calendar": "shifts-2x12",
            "source": "SYNTHETIC",
            "sourceRationale": "Fallback; population binds all personnel templates",
        },
        {
            "id": "berths",
            "kind": "pool",
            "capacity": "param.berthCount",
            "source": "SYNTHETIC",
            "sourceRationale": "Fallback berth pool",
        },
    ]


def build_sim_model_doc() -> dict:
    return {
        "format": "sim-model-v1",
        "id": "nmtp-metals-export-population",
        "version": "1.0.0-population",
        "time": {
            "unit": "min",
            "start": "2026-03-01T08:00:00+03:00",
            "horizon": "2h",
            "warmup": "0",
            "tickResolutionMs": 60000,
        },
        "parameters": [
            {
                "name": "craneCount",
                "type": "int",
                "default": 4,
                "source": "SYNTHETIC",
                "sourceRationale": "CI fallback when population unresolved",
            },
            {
                "name": "tractorCount",
                "type": "int",
                "default": 6,
                "source": "SYNTHETIC",
                "sourceRationale": "CI fallback",
            },
            {
                "name": "loaderCount",
                "type": "int",
                "default": 4,
                "source": "SYNTHETIC",
                "sourceRationale": "CI fallback",
            },
            {
                "name": "crewCount",
                "type": "int",
                "default": 8,
                "source": "SYNTHETIC",
                "sourceRationale": "CI fallback",
            },
            {
                "name": "berthCount",
                "type": "int",
                "default": 2,
                "source": "SYNTHETIC",
                "sourceRationale": "CI fallback",
            },
            {
                "name": "arrivalMeanMin",
                "type": "double",
                "default": 45,
                "source": "SYNTHETIC",
                "sourceRationale": "Demo IA",
            },
        ],
        "distributions": {"svc": {"type": "constant", "value": 35}},
        "resources": pool_resources(),
        "population": build_population_section(),
        "calendars": {
            "shifts-2x12": {
                "periodMinutes": 1440,
                "windows": [
                    {"start": "0m", "end": "720m"},
                    {"start": "720m", "end": "1440m"},
                ],
            }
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
                "seize": ["cranes", "crews"],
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


def folder_objects() -> list[dict]:
    objs = [
        {
            "parentPath": "root.apps",
            "name": "nmtp",
            "type": "CUSTOM",
            "displayName": "NMTP fleet twins (SYNTHETIC)",
            "description": "Parent for ~300 SYNTHETIC equipment + personnel INSTANCE twins",
        },
        {
            "parentPath": BASE,
            "name": "equipment",
            "type": "CUSTOM",
            "displayName": "Equipment",
            "description": "SYNTHETIC equipment twins by class",
        },
        {
            "parentPath": BASE,
            "name": "personnel",
            "type": "CUSTOM",
            "displayName": "Personnel",
            "description": "SYNTHETIC personnel: грузчики, докеры-механизаторы, стивидоры, тальманы",
        },
    ]
    for cfg in list(EQUIPMENT_CLASSES.values()) + list(PERSONNEL.values()):
        parts = cfg["folder"].split(".")
        for i, part in enumerate(parts):
            path_parent = BASE if i == 0 else f"{BASE}.{'.'.join(parts[:i])}"
            if not any(o.get("name") == part and o.get("parentPath") == path_parent for o in objs):
                objs.append(
                    {
                        "parentPath": path_parent,
                        "name": part,
                        "type": "CUSTOM",
                        "displayName": part,
                        "description": f"SYNTHETIC folder {cfg['folder']}",
                    }
                )
    return objs


def build_units_and_objects() -> tuple[list[dict], list[dict], list[str]]:
    units: list[dict] = []
    objects = folder_objects()
    models_seen: list[str] = []

    for class_key, cfg in EQUIPMENT_CLASSES.items():
        parent = f"{BASE}.{cfg['folder']}"
        models = cfg["models"]
        for i in range(1, cfg["count"] + 1):
            model = models[(i - 1) % len(models)]
            if model not in models_seen:
                models_seen.append(model)
            name = f"{cfg['prefix']}-{i:03d}"
            path = f"{parent}.{name}"
            units.append(
                {
                    "objectPath": path,
                    "kind": "equipment",
                    "equipmentClass": class_key,
                    "model": model,
                    "resourcePool": cfg["resourceId"],
                    "objectType": "CUSTOM",
                    "templateId": cfg["blueprint"],
                    "source": "SYNTHETIC",
                    "sourceRationale": "Demo equipment twin; not customer data",
                    "ratedTons": cfg["ratedTons"],
                }
            )
            objects.append(
                {
                    "parentPath": parent,
                    "name": name,
                    "type": "CUSTOM",
                    "displayName": f"{name} ({model})",
                    "description": f"SYNTHETIC {class_key} twin — model {model}",
                    "templateId": cfg["blueprint"],
                    "parameters": {
                        "source": "SYNTHETIC",
                        "equipmentClass": class_key,
                        "model": model,
                        "resourcePool": cfg["resourceId"],
                    },
                }
            )

    for role_key, cfg in PERSONNEL.items():
        parent = f"{BASE}.{cfg['folder']}"
        for i in range(1, cfg["count"] + 1):
            name = f"{cfg['prefix']}-{i:03d}"
            path = f"{parent}.{name}"
            units.append(
                {
                    "objectPath": path,
                    "kind": "personnel",
                    "personnelRole": role_key,
                    "personnelRoleRu": cfg["displayRu"],
                    "resourcePool": cfg["resourceId"],
                    "objectType": "CUSTOM",
                    "templateId": cfg["blueprint"],
                    "source": "SYNTHETIC",
                    "sourceRationale": "Demo personnel twin; not a customer roster",
                }
            )
            objects.append(
                {
                    "parentPath": parent,
                    "name": name,
                    "type": "CUSTOM",
                    "displayName": f"{cfg['displayRu']} {i:03d}",
                    "description": f"SYNTHETIC {cfg['displayRu']}",
                    "templateId": cfg["blueprint"],
                    "parameters": {
                        "source": "SYNTHETIC",
                        "personnelRole": role_key,
                        "personnelRoleRu": cfg["displayRu"],
                        "resourcePool": cfg["resourceId"],
                    },
                }
            )

    return units, objects, models_seen


def expected_pool_counts() -> dict[str, int]:
    counts = {"cranes": 0, "tractors": 0, "loaders": 0, "crews": 0, "berths": 0}
    for cfg in EQUIPMENT_CLASSES.values():
        counts[cfg["resourceId"]] = counts.get(cfg["resourceId"], 0) + cfg["count"]
    for cfg in PERSONNEL.values():
        counts[cfg["resourceId"]] = counts.get(cfg["resourceId"], 0) + cfg["count"]
    return counts


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--write", action="store_true", help="Write artifacts under this directory")
    args = p.parse_args(argv)

    units, objects, models = build_units_and_objects()
    total = len(units)
    pools = expected_pool_counts()
    assert total == 300, f"expected 300 units, got {total}"
    assert sum(pools.values()) == 300, pools
    assert len(models) >= 20, f"need 20+ models, got {len(models)}: {models}"

    blueprints = [equipment_blueprint(k, c) for k, c in EQUIPMENT_CLASSES.items()]
    blueprints += [personnel_blueprint(k, c) for k, c in PERSONNEL.items()]
    blueprints.insert(
        0,
        {
            "name": "nmtp-fleet-hub-v1",
            "description": "NMTP fleet orchestration hub (SINGLETON → CUSTOM)",
            "type": "SINGLETON",
            "targetObjectType": "CUSTOM",
            "variables": [],
        },
    )

    doc = build_sim_model_doc()
    manifest = {
        "label": "SYNTHETIC",
        "note": (
            "Individual INSTANCE digital twins (CUSTOM) with provenance. "
            "Not customer data. DES binds via root population[] + Object Query from."
        ),
        "targetUnits": total,
        "parentPath": BASE,
        "modelCount": len(models),
        "models": models,
        "poolCounts": pools,
        "equipmentClasses": {
            k: {"count": v["count"], "models": v["models"], "blueprint": v["blueprint"]}
            for k, v in EQUIPMENT_CLASSES.items()
        },
        "personnelRoles": {
            k: {
                "count": v["count"],
                "displayRu": v["displayRu"],
                "blueprint": v["blueprint"],
            }
            for k, v in PERSONNEL.items()
        },
        "variables": ["source", "sourceRationale", "model", "ratedTons", "simUtil", "forecastUtil"],
        "units": units,
    }

    bundle = {
        "version": "1.0.0-population",
        "displayName": "NMTP population fleet twins (SYNTHETIC)",
        "tablePrefix": "",
        "schemaName": "app_nmtp_sim_fleet",
        "metadata": {
            "provenance": "SYNTHETIC",
            "unitCount": total,
            "modelCount": len(models),
            "binding": "root-population+object-query-from",
        },
        "migrations": [],
        "blueprints": blueprints,
        "objects": objects,
        "simModels": [
            {
                "name": "nmtp-metals-export-population",
                "displayName": "NMTP metals export (population-bound)",
                "parentPath": PARENT_SIM,
                "document": doc,
            }
        ],
    }

    if not args.write:
        print(json.dumps({"units": total, "models": len(models), "pools": pools}, indent=2))
        return 0

    (ROOT / "units-300.json").write_text(
        json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    (ROOT / "sim-model-population.json").write_text(
        json.dumps(doc, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    (ROOT / "bundle.json").write_text(
        json.dumps(bundle, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    print(
        f"wrote {total} units, {len(models)} models, {len(blueprints)} blueprints, "
        f"{len(doc['population'])} population specs → {ROOT}",
        flush=True,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
