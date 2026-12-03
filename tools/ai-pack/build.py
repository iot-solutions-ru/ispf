#!/usr/bin/env python3
"""Build ISPF ContextPack for AI Development Layer (FW-41, FW-45).

Derives scriptSteps, widgetTypes, bundleManifest/bundleSchema, and driverCatalog
directly from code registries rather than hand-maintained lists or doc scraping.
"""

from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import math
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

# Offline-stable embedding used when no /v1/embeddings endpoint is configured at pack build.
HASH_EMBEDDING_MODEL = "ispf-hash-v1"
HASH_EMBEDDING_DIMS = 384

ROOT = Path(__file__).resolve().parents[2]
DOCS = ROOT / "docs" / "en"
EXAMPLES = ROOT / "examples"
SKIP_EXAMPLE_DIRS = frozenset({"mes-printing-contour", "mes-print-line"})
OUT_DIR = ROOT / "ai" / "context" / "generated"
SERVER_RESOURCE = (
    ROOT
    / "packages"
    / "ispf-ai-agent"
    / "src"
    / "main"
    / "resources"
    / "ai"
    / "context-pack.json"
)
# Both committed copies are the same document. Pull requests do not update them;
# the Context pack workflow rewrites this pair on main.
COMMITTED_PACK_RELATIVE = (
    (OUT_DIR / "ispf-context-pack.json").relative_to(ROOT).as_posix(),
    SERVER_RESOURCE.relative_to(ROOT).as_posix(),
)
# Rebuilt on every run. Ignored when deciding whether the committed pair changed.
VOLATILE_PACK_KEYS = ("generatedAt", "contentSha256")

SCRIPT_VALIDATOR_JAVA = (
    ROOT / "packages/ispf-server/src/main/java/com/ispf/server/application/script/FunctionScriptValidator.java"
)
SCRIPT_ENGINE_JAVA = (
    ROOT / "packages/ispf-server/src/main/java/com/ispf/server/application/script/FunctionScriptEngine.java"
)
BUNDLE_VALIDATOR_JAVA = (
    ROOT / "packages/ispf-server/src/main/java/com/ispf/server/application/bundle/BundleManifestValidator.java"
)
BUNDLE_DEPLOY_JAVA = (
    ROOT / "packages/ispf-server/src/main/java/com/ispf/server/application/bundle/ApplicationBundleDeployService.java"
)
CONSOLE_DASHBOARD_TS = ROOT / "apps/web-console/src/types/dashboard.ts"
BUNDLE_SCHEMA_JSON = ROOT / "packages/ispf-server/src/main/resources/schema/bundle.schema.json"
DRIVER_PACKS_JSON = ROOT / "gradle/driver-packs.json"
DRIVER_EVIDENCE_JAVA = (
    ROOT / "packages/ispf-server-driver/src/main/java/com/ispf/server/driver/DriverEvidenceRegistry.java"
)
DRIVER_AUDIT_PY = ROOT / "tools/driver-readiness-audit.py"

CAPABILITY_TO_API = {
    "POLL": "read",
    "WRITE": "write",
    "SUBSCRIBE": "subscribe",
    "DISCOVERY": "discovery",
    "OBSERVED_AT": "observed_at",
    "QUALITY": "quality",
}

EXAMPLE_PURPOSES = {
    "demo-app": "Minimal bundle demo",
    "lab-training": "Virtual lab training PF-15, virtual driver profiles",
    "mes-reference": "MES dispatch orders, BFF mes_listOrders/startFilling/completeFilling",
    "simulator-profiles": "Virtual driver profile catalog (meter, weighbridge)",
    "warehouse-app": "Warehouse reference solution",
    "building-hvac-app": "Building HVAC zones reference (BL-99)",
    "licensed-driver-pack-pilot": "FW-50 licensed driver pack pilot",
}

FEATURE_INDEX = [
    {
        "id": "application-principles",
        "title": "Application creation principles",
        "description": "Canonical P1-P10; P7 creation stack AUTHOR/SHAPE/SHIP/PROMOTE",
        "keywords": "application principles north star tree-first bundle declarative AUTHOR SHAPE SHIP PROMOTE P7",
        "docRef": "APPLICATION_PRINCIPLES.md",
    },
    {
        "id": "poka-yoke",
        "title": "Poka-yoke constraints over guards",
        "description": "ADR-0051: prevention schemas before heuristic guards; demount inventory",
        "keywords": "poka-yoke constraints guards schemas prevention ADR-0051 tool inputSchema",
        "docRef": "decisions/0051-poka-yoke-constraints-over-guards.md",
    },
    {
        "id": "agent-knowledge",
        "title": "Agent knowledge index",
        "description": "AUTHOR/SHIP variants A-I under application-principles P7; full doc map for internal agent",
        "keywords": "agent knowledge application create bundle tree-first operator AUTHOR SHIP ui-pack cursor",
        "docRef": "AGENT_KNOWLEDGE.md",
    },
    {
        "id": "platform-logic",
        "title": "Platform rules",
        "description": "BindingRule + dashboard context + onContextChange",
        "keywords": "platform rule context dashboard cel",
        "docRef": "PLATFORM_LOGIC.md",
    },
    {
        "id": "bindings",
        "title": "CEL bindings",
        "description": "Variable bindings, platform functions, binding rules",
        "keywords": "binding cel scale counterRate PlatformRef read call fire",
        "docRef": "BINDINGS.md",
    },
    {
        "id": "solution-guide",
        "title": "Solution developer guide",
        "description": "Lifecycle: register, migrate, functions, bundle, operator UI",
        "keywords": "solution developer lifecycle terminal ui-pack hosted SPA",
        "docRef": "SOLUTION_DEVELOPER_GUIDE.md",
    },
    {
        "id": "external-ide",
        "title": "External AI IDE and hosted application UI",
        "description": "Cursor/VS Code: MCP, BFF invoke, Vite base /apps/<appId>/, ui-pack zip; no industry React in web-console",
        "keywords": "cursor vscode mcp ui-pack hosted spa bff external ide vite",
        "docRef": "external-ide.md",
    },
    {
        "id": "bff",
        "title": "BFF invoke",
        "description": "POST /api/v1/bff/invoke for application script functions",
        "keywords": "bff invoke function script",
        "docRef": "APPLICATIONS.md",
    },
    {
        "id": "workflows",
        "title": "BPMN workflows",
        "description": "workflows[] in bundle, publish_nats, fire_event tasks",
        "keywords": "workflow bpmn automation",
        "docRef": "WORKFLOWS.md",
    },
    {
        "id": "correlators",
        "title": "Correlators and alerts",
        "description": "alertRules + correlators react to variable thresholds",
        "keywords": "correlator alert rule threshold",
        "docRef": "AUTOMATION.md",
    },
    {
        "id": "federation",
        "title": "Federation bind",
        "description": "Overlay remote peer object on local path",
        "keywords": "federation peer bind proxy",
        "docRef": "FEDERATION.md",
    },
    {
        "id": "dashboards",
        "title": "Dashboards",
        "description": "DASHBOARD layout.widgets[], selectionKey, widget types",
        "keywords": "dashboard widget layout chart",
        "docRef": "DASHBOARDS.md",
    },
    {
        "id": "drivers",
        "title": "Device drivers",
        "description": "Full catalog via list_drivers / driverCatalog; registry maturity PRODUCTION|BETA|STUB, evidence-based assurance PRODUCTION|LAB-TESTED|BETA|STUB (quote assurance in tenders) and readiness READY_LAB|PARTIAL|SHELL_BETA|STUB_LAB",
        "keywords": "driver protocol catalog list_drivers maturity assurance lab-tested production beta stub readiness",
        "docRef": "DRIVERS.md",
    },
    {
        "id": "historian",
        "title": "Variable history",
        "description": "historyEnabled, windowBucket, rollupBuckets; JDBC/ClickHouse historian",
        "keywords": "historian historyEnabled windowBucket rollupBuckets variable history trend",
        "docRef": "variable-history.md",
    },
    {
        "id": "marketplace",
        "title": "Solution marketplace",
        "description": "Catalog install on System → Solutions; admin/developer can install; operator 403",
        "keywords": "marketplace catalog install solutions listing admin operator",
        "docRef": "marketplace.md",
    },
    {
        "id": "anti-patterns",
        "title": "Common design mistakes",
        "description": "Logic≠DEVICE, binding owner/limits, MQTT journal defaults, heavy widget expressions",
        "keywords": "anti-patterns LOGIC_HOST_DEVICE MAX_PASSES bindings eventJournalEnabled",
        "docRef": "anti-patterns.md",
    },
    {
        "id": "events",
        "title": "Event catalog",
        "description": "events[] in bundle, WS subscribe_events",
        "keywords": "event catalog subscribe websocket",
        "docRef": "MESSAGING.md",
    },
    {
        "id": "observability",
        "title": "Observability and diagnostics",
        "description": "Prometheus, load diagnostics UI, metrics probe, cluster diagnostics fan-out",
        "keywords": "observability prometheus diagnostics metrics probe cluster cpu",
        "docRef": "OBSERVABILITY.md",
    },
    {
        "id": "cluster",
        "title": "Cluster multi-replica",
        "description": "Stable cluster: hot standby 1+1 and multi-replica active-active, lab artifacts in cluster.md; driver ownership, live sync ADR-0029, replica profiles",
        "keywords": "cluster replica nats live sync driver lock",
        "docRef": "CLUSTER.md",
    },
]


def _extract_java_set_of(path: Path, const_name: str) -> list[str]:
    text = path.read_text(encoding="utf-8")
    match = re.search(rf"\b{re.escape(const_name)}\s*=\s*Set\.of\((.*?)\);", text, re.S)
    if not match:
        raise RuntimeError(f"Could not find {const_name} = Set.of(...) in {path}")
    values = re.findall(r'"([^"]+)"', match.group(1))
    if not values:
        raise RuntimeError(f"Empty {const_name} in {path}")
    if len(values) != len(set(values)):
        raise RuntimeError(f"Duplicate entry in {const_name} in {path}")
    return values


def extract_script_steps() -> list[str]:
    """Derive script steps from FunctionScriptValidator and cross-check FunctionScriptEngine."""
    steps = _extract_java_set_of(SCRIPT_VALIDATOR_JAVA, "KNOWN_STEPS")
    engine_text = SCRIPT_ENGINE_JAVA.read_text(encoding="utf-8")
    switch_match = re.search(r"return switch \(type\)\s*\{(.*?)\n\s*default\s*->", engine_text, re.S)
    if not switch_match:
        raise RuntimeError(f"Could not find switch(type) in {SCRIPT_ENGINE_JAVA}")
    engine_steps: list[str] = []
    for case_expr in re.findall(r"\bcase\s+([^-\n]+)->", switch_match.group(1)):
        engine_steps.extend(re.findall(r'"([^"]+)"', case_expr))
    if set(steps) != set(engine_steps):
        raise RuntimeError(
            f"Script step drift between validator and engine: "
            f"validatorOnly={sorted(set(steps) - set(engine_steps))}, "
            f"engineOnly={sorted(set(engine_steps) - set(steps))}"
        )
    return steps


def extract_widget_types() -> list[str]:
    """Derive widget types from BundleManifestValidator and cross-check web-console TypeScript."""
    validator_widgets = _extract_java_set_of(BUNDLE_VALIDATOR_JAVA, "KNOWN_WIDGET_TYPES")
    ts_text = CONSOLE_DASHBOARD_TS.read_text(encoding="utf-8")

    union_match = re.search(r"export type WidgetType\s*=(.*?);", ts_text, re.S)
    if not union_match:
        raise RuntimeError(f"Could not find WidgetType union in {CONSOLE_DASHBOARD_TS}")
    ts_union = re.findall(r'"([^"]+)"', union_match.group(1))

    arr_match = re.search(r"export const WIDGET_TYPES[^=]*=\s*\(\s*\[(.*?)\]", ts_text, re.S)
    if not arr_match:
        raise RuntimeError(f"Could not find WIDGET_TYPES array in {CONSOLE_DASHBOARD_TS}")
    ts_array = re.findall(r'"([^"]+)"', arr_match.group(1))

    if set(validator_widgets) != set(ts_union) or set(validator_widgets) != set(ts_array):
        raise RuntimeError(
            "Widget type drift across BundleManifestValidator and web-console dashboard.ts: "
            f"validatorOnly={sorted(set(validator_widgets) - set(ts_union))}, "
            f"tsUnionOnly={sorted(set(ts_union) - set(validator_widgets))}, "
            f"tsArrayOnly={sorted(set(ts_array) - set(validator_widgets))}"
        )
    return validator_widgets


def load_bundle_schema() -> dict:
    if not BUNDLE_SCHEMA_JSON.exists():
        raise RuntimeError(f"Missing bundle schema: {BUNDLE_SCHEMA_JSON}")
    return json.loads(BUNDLE_SCHEMA_JSON.read_text(encoding="utf-8"))


def extract_bundle_manifest_contract() -> tuple[list[str], list[str], dict]:
    """Derive bundle manifest fields from bundle.schema.json and cross-check Java BundleManifest."""
    schema = load_bundle_schema()
    props = schema.get("properties")
    if not isinstance(props, dict) or not props:
        raise RuntimeError(f"Missing properties in {BUNDLE_SCHEMA_JSON}")
    schema_fields = list(props.keys())
    required_fields = list(schema.get("required") or [])

    deploy_text = BUNDLE_DEPLOY_JAVA.read_text(encoding="utf-8")
    rec_match = re.search(r"public record BundleManifest\((.*?)\)\s*\{", deploy_text, re.S)
    if not rec_match:
        raise RuntimeError(f"Could not find record BundleManifest in {BUNDLE_DEPLOY_JAVA}")
    rec_body = re.sub(r"/\*.*?\*/", "", rec_match.group(1), flags=re.S)
    rec_body = re.sub(r"//.*", "", rec_body)
    record_fields = [
        re.findall(r"(\w+)\s*$", part.strip())[0]
        for part in re.split(r",(?![^<]*>)", rec_body)
        if part.strip()
    ]
    if set(schema_fields) != set(record_fields):
        raise RuntimeError(
            "Bundle manifest field drift between bundle.schema.json and BundleManifest record: "
            f"schemaOnly={sorted(set(schema_fields) - set(record_fields))}, "
            f"recordOnly={sorted(set(record_fields) - set(schema_fields))}"
        )
    return schema_fields, required_fields, schema


def _load_readiness_audit():
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("driver_readiness_audit", DRIVER_AUDIT_PY)
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def _parse_java_driver_metadata(path: Path) -> tuple[str, str]:
    """Extract (name, description) from Java `new DriverMetadata(...)` with balanced parens."""
    if not path.is_file():
        return ("", "")
    text = path.read_text(encoding="utf-8", errors="ignore")
    match = re.search(r"new\s+DriverMetadata\s*\(", text)
    if not match:
        return ("", "")
    i = match.end()
    depth, in_str, esc = 1, False, False
    args: list[str] = []
    cur: list[str] = []
    while i < len(text) and depth > 0:
        ch = text[i]
        if esc:
            cur.append(ch)
            esc = False
        elif ch == "\\" and in_str:
            cur.append(ch)
            esc = True
        elif ch == '"':
            in_str = not in_str
            cur.append(ch)
        elif not in_str:
            if ch == "(":
                depth += 1
                cur.append(ch)
            elif ch == ")":
                depth -= 1
                if depth > 0:
                    cur.append(ch)
            elif ch == "," and depth == 1:
                args.append("".join(cur))
                cur = []
            else:
                cur.append(ch)
        else:
            cur.append(ch)
        i += 1
    if cur:
        args.append("".join(cur))
    vals: list[str] = []
    for arg in args[:4]:
        parts = re.findall(r'"((?:[^"\\]|\\.)*)"', arg)
        vals.append("".join(parts).strip() if parts else "")
    while len(vals) < 4:
        vals.append("")
    return (vals[1], vals[3])


def _extract_field_verified_ids() -> set[str]:
    if not DRIVER_EVIDENCE_JAVA.is_file():
        return set()
    text = DRIVER_EVIDENCE_JAVA.read_text(encoding="utf-8")
    match = re.search(r"FIELD_VERIFIED\s*=\s*Set\.of\((.*?)\);", text, re.S)
    if not match:
        return set()
    return set(re.findall(r'"([^"]+)"', match.group(1)))


def build_driver_catalog() -> tuple[list[dict], dict]:
    """Derive driverCatalog and readiness summary directly from code registries and driver packs."""
    audit_mod = _load_readiness_audit()
    rows, summary = audit_mod.audit()
    if summary.get("failCount", 0) > 0:
        raise RuntimeError(f"Driver readiness audit failed with failCount={summary['failCount']}")
    packs = json.loads(DRIVER_PACKS_JSON.read_text(encoding="utf-8"))
    field_verified = _extract_field_verified_ids()

    catalog: list[dict] = []
    for row in rows:
        pack_meta = packs[row.pack_id]
        src_path = ROOT / row.source_path
        java_name, java_desc = _parse_java_driver_metadata(src_path)
        description = java_desc or f"{row.driver_id} device driver"
        name = java_name or row.driver_id
        api_caps = [CAPABILITY_TO_API.get(cap, cap.lower()) for cap in row.capabilities]
        if not api_caps:
            api_caps = ["read"]
        evidence = "FIELD" if row.driver_id in field_verified else "LOOPBACK_VERIFIED"
        license_name = pack_meta.get("licenseType", "Apache-2.0")
        catalog.append(
            {
                "driverId": row.driver_id,
                "name": name,
                "module": row.pack_id,
                "description": description,
                "keywords": f"{row.driver_id} {name} {description} {row.maturity} {row.assurance} {row.readiness} {' '.join(api_caps)}",
                "maturity": row.maturity,
                "readiness": row.readiness,
                "assurance": row.assurance,
                "evidence": evidence,
                "capabilities": api_caps,
                "readOnly": "write" not in api_caps,
                "license": license_name,
                "top10": row.top10,
                "top20": row.top20,
            }
        )
    readiness_summary = {
        "catalogSize": summary["catalogSize"],
        "byMaturity": summary["byMaturity"],
        "byReadiness": summary["byReadiness"],
        "byAssurance": summary["byAssurance"],
        "bySource": summary["bySource"],
        "top10": summary["top10"],
        "top20": summary["top20"],
        "honesty": summary["honesty"],
    }
    return catalog, readiness_summary


def read_text(path: Path, max_chars: int = 12000) -> str:
    if not path.exists():
        return ""
    text = path.read_text(encoding="utf-8")
    return text[:max_chars]


def platform_version() -> str:
    """Prefer gradle.properties over git tags (tags often lag the platform version)."""
    env = os.environ.get("ISPF_VERSION", "").strip()
    if env:
        return env
    props = ROOT / "gradle.properties"
    if props.exists():
        match = re.search(r"^version=(.+)$", props.read_text(encoding="utf-8"), re.M)
        if match:
            return match.group(1).strip()
    try:
        result = subprocess.run(
            ["git", "describe", "--tags", "--abbrev=0"],
            cwd=ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        if result.returncode == 0 and result.stdout.strip():
            return result.stdout.strip().lstrip("v")
    except OSError:
        pass
    return "0.7.8"


def sanitize_outbox_honesty(value):
    """Rewrite dishonest live outbox ``sent`` markers to stub ``simulated`` in packed manifests.

    Context-pack CI fails on the literal ``SET status = 'sent'`` (see check-outbox-honesty.sh).
    Source examples should prefer ``simulated``; this keeps regenerated packs honest even if a
    bundle still uses ``sent`` for stub WMS/ERP delivery.
    """
    if isinstance(value, dict):
        return {k: sanitize_outbox_honesty(v) for k, v in value.items()}
    if isinstance(value, list):
        return [sanitize_outbox_honesty(v) for v in value]
    if isinstance(value, str) and "SET status = 'sent'" in value:
        return value.replace("SET status = 'sent'", "SET status = 'simulated'").replace(
            '"status": "sent"', '"status": "simulated"'
        )
    return value


def load_examples() -> list[dict]:
    items: list[dict] = []
    if not EXAMPLES.exists():
        return items
    for bundle_path in sorted(EXAMPLES.glob("*/bundle.json")):
        folder = bundle_path.parent.name
        if folder in SKIP_EXAMPLE_DIRS:
            continue
        try:
            manifest = json.loads(bundle_path.read_text(encoding="utf-8"))
        except json.JSONDecodeError:
            continue
        manifest = sanitize_outbox_honesty(manifest)
        sections = sorted(k for k, v in manifest.items() if v)
        items.append(
            {
                "appId": folder,
                "packageId": manifest.get("schemaName", folder).replace("app_", ""),
                "path": str(bundle_path.relative_to(ROOT)).replace("\\", "/"),
                "version": manifest.get("version"),
                "sections": sections,
                "manifest": manifest,
            }
        )
    return items


def build_example_summaries(examples: list[dict]) -> list[dict]:
    summaries: list[dict] = []
    for example in examples:
        app_id = str(example.get("appId", ""))
        sections = example.get("sections", [])
        key_sections = [s for s in sections if s in {
            "functions", "objects", "dashboards", "workflows", "migrations", "blueprints", "events"
        }]
        summaries.append(
            {
                "appId": app_id,
                "purpose": EXAMPLE_PURPOSES.get(app_id, example.get("packageId", app_id)),
                "keySections": ", ".join(key_sections),
                "version": example.get("version"),
                "path": example.get("path"),
                "keywords": f"{app_id} {' '.join(key_sections)}",
            }
        )
    return summaries


def parse_competitive_scorecard(path: Path) -> list[dict]:
    """Parse COMPETITIVE_SCORECARD.md into readiness gap index (BL-182).

    Uses the highest **Post wave N** column when present; falls back to baseline.
    """
    if not path.exists():
        return []
    gaps: list[dict] = []
    in_matrix = False
    current_column = -1
    target_column = -1
    for line in path.read_text(encoding="utf-8").splitlines():
        stripped = line.strip()
        if stripped.startswith("| # | Dimension"):
            in_matrix = True
            header_parts = [p.strip().lower() for p in stripped.strip("|").split("|")]
            wave_columns: list[tuple[int, int]] = []
            for idx, label in enumerate(header_parts):
                wave_match = re.search(r"post wave (\d+)", label)
                if wave_match:
                    wave_columns.append((int(wave_match.group(1)), idx))
                elif label == "target":
                    target_column = idx
            if wave_columns:
                current_column = max(wave_columns, key=lambda item: item[0])[1]
            continue
        if not in_matrix:
            continue
        if not stripped.startswith("|") or re.match(r"^\|\s*-+\s*\|", stripped):
            continue
        parts = [p.strip() for p in stripped.strip("|").split("|")]
        if len(parts) < 4 or not parts[0].isdigit():
            if gaps:
                break
            continue
        try:
            baseline = float(parts[2].replace("*", "").strip())
            if current_column >= 0 and len(parts) > current_column:
                current = float(parts[current_column].replace("*", "").strip())
            elif len(parts) > 4 and re.search(r"\d", parts[3]):
                current = float(parts[3].replace("*", "").strip())
            else:
                current = baseline
            if target_column >= 0 and len(parts) > target_column:
                target = float(parts[target_column].replace("*", "").strip())
            else:
                target = float(parts[-2].replace("*", "").strip())
        except ValueError:
            continue
        phase_idx = target_column + 1 if target_column >= 0 and len(parts) > target_column + 1 else len(parts) - 1
        gaps.append(
            {
                "rank": int(parts[0]),
                "dimension": parts[1],
                "baseline": baseline,
                "current": current,
                "target": target,
                "gap": round(target - current, 1),
                "phaseRef": parts[phase_idx] if phase_idx < len(parts) else "",
                "keywords": f"{parts[1]} competitive gap scorecard",
            }
        )
    return gaps


def tokenize_for_embed(text: str) -> list[str]:
    return [t for t in re.findall(r"[a-z0-9_]+", (text or "").lower()) if len(t) >= 2]


def hash_embed(text: str, dims: int = HASH_EMBEDDING_DIMS) -> list[float]:
    """Feature-hash embedding — identical algorithm to ContextPackHashEmbedder (Java)."""
    vec = [0.0] * dims
    for token in tokenize_for_embed(text):
        digest = hashlib.sha256(token.encode("utf-8")).digest()
        idx = int.from_bytes(digest[0:4], "big") % dims
        sign = 1.0 if digest[4] % 2 == 0 else -1.0
        vec[idx] += sign
    norm = math.sqrt(sum(v * v for v in vec))
    if norm <= 0:
        return vec
    return [round(v / norm, 6) for v in vec]


def openai_embed_texts(texts: list[str], base_url: str, api_key: str, model: str) -> list[list[float]]:
    """OpenAI-compatible POST /v1/embeddings (batch)."""
    url = base_url.rstrip("/") + "/embeddings"
    body = json.dumps({"model": model, "input": texts}).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=body,
        headers={
            "Content-Type": "application/json",
            "Accept": "application/json",
            **({"Authorization": f"Bearer {api_key}"} if api_key else {}),
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=120) as resp:
        payload = json.loads(resp.read().decode("utf-8"))
    data = payload.get("data") or []
    data_sorted = sorted(data, key=lambda row: int(row.get("index", 0)))
    return [list(row.get("embedding") or []) for row in data_sorted]


def resolve_embedding_backend() -> tuple[str, int, str | None, str | None]:
    """
    Returns (model, dims, base_url_or_none, api_key_or_none).
    Env:
      ISPF_CONTEXT_PACK_EMBED_URL — OpenAI-compatible base (…/v1)
      ISPF_CONTEXT_PACK_EMBED_MODEL — model id (default text-embedding-3-small)
      ISPF_CONTEXT_PACK_EMBED_API_KEY / OPENAI_API_KEY
      ISPF_CONTEXT_PACK_EMBED=hash|off — force hash or skip embeddings
    """
    mode = (os.environ.get("ISPF_CONTEXT_PACK_EMBED") or "auto").strip().lower()
    if mode in {"off", "false", "0", "none"}:
        return ("", 0, None, None)
    if mode in {"hash", "ispf-hash", "ispf-hash-v1"}:
        return (HASH_EMBEDDING_MODEL, HASH_EMBEDDING_DIMS, None, None)
    base = (os.environ.get("ISPF_CONTEXT_PACK_EMBED_URL") or os.environ.get("ISPF_AI_BASE_URL") or "").strip()
    if base and mode in {"auto", "openai", "api", "remote"}:
        model = (os.environ.get("ISPF_CONTEXT_PACK_EMBED_MODEL") or "text-embedding-3-small").strip()
        key = (
            os.environ.get("ISPF_CONTEXT_PACK_EMBED_API_KEY")
            or os.environ.get("ISPF_AI_API_KEY")
            or os.environ.get("OPENAI_API_KEY")
            or ""
        ).strip()
        return (model, 0, base, key or None)
    # Default: offline hash so air-gap / CI always get hybrid-capable packs.
    return (HASH_EMBEDDING_MODEL, HASH_EMBEDDING_DIMS, None, None)


def attach_chunk_embeddings(chunks: list[dict], no_embed: bool = False) -> dict:
    """Mutates chunks with embedding[]; returns embedding metadata for the pack root."""
    if no_embed:
        return {"embeddingModel": "", "embeddingDims": 0, "embeddingCoverage": 0}
    model, dims, base_url, api_key = resolve_embedding_backend()
    if not model:
        return {"embeddingModel": "", "embeddingDims": 0, "embeddingCoverage": 0}
    texts = [f"{c.get('title', '')}\n{c.get('keywords', '')}\n{c.get('text', '')}" for c in chunks]
    vectors: list[list[float]] = []
    if base_url:
        try:
            # Batch in small groups to avoid provider limits.
            batch_size = 16
            for i in range(0, len(texts), batch_size):
                vectors.extend(openai_embed_texts(texts[i : i + batch_size], base_url, api_key or "", model))
            if vectors and vectors[0]:
                dims = len(vectors[0])
        except (urllib.error.URLError, urllib.error.HTTPError, TimeoutError, json.JSONDecodeError, ValueError) as ex:
            print(f"WARN: remote embeddings failed ({ex}); falling back to {HASH_EMBEDDING_MODEL}")
            model = HASH_EMBEDDING_MODEL
            dims = HASH_EMBEDDING_DIMS
            base_url = None
            vectors = []
    if not vectors:
        vectors = [hash_embed(t, dims or HASH_EMBEDDING_DIMS) for t in texts]
        dims = dims or HASH_EMBEDDING_DIMS
    covered = 0
    for chunk, vec in zip(chunks, vectors):
        if vec:
            chunk["embedding"] = vec
            covered += 1
    return {
        "embeddingModel": model,
        "embeddingDims": dims,
        "embeddingCoverage": covered,
    }


def build_doc_chunks() -> list[dict]:
    slices = [
        ("application-principles", "Application creation principles P1-P10 including P7 creation stack", "application-principles", DOCS / "application-principles.md", 12000),
        ("poka-yoke", "Poka-yoke ADR-0051 constraints over guards", "poka-yoke", DOCS / "decisions" / "0051-poka-yoke-constraints-over-guards.md", 14000),
        ("agent-knowledge", "Agent application approaches", "agent-knowledge", DOCS / "agent-knowledge.md", 16000),
        ("agent-recipes", "Agent recipe catalog index", "agent-recipes", DOCS / "agent-recipes.md", 24000),
        ("solution-developer", "Solution developer lifecycle", "solution", DOCS / "solution-developer-guide.md", 9000),
        ("public-api", "Public API", "all", DOCS / "solution-developer-public-api.md", 6000),
        ("applications", "Applications deploy", "applications", DOCS / "applications.md", 9000),
        ("platform-logic", "Platform rules dashboard context", "platform-logic", DOCS / "platform-logic.md", 7000),
        ("bindings", "CEL bindings", "bindings", DOCS / "bindings.md", 6000),
        ("object-functions", "Object tree functions", "functions", DOCS / "object-functions.md", 7000),
        ("blueprints", "Object blueprints", "blueprints", DOCS / "blueprints.md", 6000),
        ("drivers", "Device drivers", "drivers", DOCS / "drivers.md", 10000),
        ("workflows", "Workflows BPMN", "workflows", DOCS / "workflows.md", 6000),
        ("automation", "Automation correlators", "automation", DOCS / "automation.md", 5000),
        ("dashboards", "Dashboards widgets", "dashboards", DOCS / "dashboards.md", 8000),
        ("scada", "SCADA mimic diagrams", "scada", DOCS / "scada.md", 10000),
        ("scada-mimic", "SCADA diagramJson API", "scada", DOCS / "scada-mimic.md", 8000),
        ("widgets", "Widget catalog", "widgets", DOCS / "widgets.md", 12000),
        ("spreadsheet-widget", "Spreadsheet widget", "widgets", DOCS / "spreadsheet-widget.md", 6000),
        ("operator-guide", "Operator HMI guide", "operator", DOCS / "operator-guide.md", 6000),
        ("federation", "Federation peers binds", "federation", DOCS / "federation.md", 6000),
        ("timezones", "Time and timezones ADR-0020", "timezones", DOCS / "decisions" / "0020-time-and-timezones.md", 6000),
        ("collaboration", "Collaboration revision", "collaboration", DOCS / "collaboration.md", 5000),
        ("semantic-export", "Haystack Brick export", "semantic", DOCS / "platform-logic.md", 4000),
        ("messaging", "Messaging events NATS", "features", DOCS / "messaging.md", 5000),
        ("object-model", "Object tree model", "object-model", DOCS / "object-model.md", 6000),
        ("ai-development", "AI agent ContextPack", "ai", DOCS / "ai-development.md", 7000),
        ("architecture", "Architecture principles", "architecture", DOCS / "architecture.md", 5000),
        ("web-console", "Web Console admin", "web-console", DOCS / "web-console.md", 5000),
        ("reports", "SQL reports", "reports", DOCS / "reports.md", 5000),
        ("lab-training", "Lab training exercises", "lab", DOCS / "lab-training.md", 5000),
        ("mes-walkthrough", "MES reference walkthrough", "mes", DOCS / "reference-mes-walkthrough.md", 5000),
        ("observability", "Observability diagnostics probe", "observability", DOCS / "observability.md", 9000),
        ("cluster", "Cluster multi-replica live sync", "cluster", DOCS / "cluster.md", 12000),
        ("load-testing", "Load testing baselines", "loadtest", DOCS / "load-testing.md", 8000),
        ("analytics-tags", "Analytics tag catalog lineage", "analytics", DOCS / "analytics-tag-catalog.md", 6000),
        ("analytics-gaps", "AF-capable gaps vs PI-class", "analytics", DOCS / "analytics-platform-gaps.md", 4000),
        ("anti-patterns", "Common design mistakes and validators", "anti-patterns", DOCS / "anti-patterns.md", 8000),
        ("marketplace", "Solution marketplace catalog install", "marketplace", DOCS / "marketplace.md", 7000),
        ("variable-history", "Variable history historian windowBucket", "historian", DOCS / "variable-history.md", 9000),
        ("historian-cookbook", "Historian calculation cookbook windowBucket rollupBuckets", "historian", DOCS / "analytics-historian-cookbook.md", 10000),
    ]
    chunks: list[dict] = []
    for chunk_id, title, topic, path, max_chars in slices:
        text = read_text(path, max_chars)
        if not text:
            continue
        keywords = f"{chunk_id} {title} {topic}"
        chunks.append(
            {
                "id": chunk_id,
                "title": title,
                "topic": topic,
                "keywords": keywords,
                "text": text,
            }
        )
    return chunks


def build_doc_catalog() -> list[dict]:
    """Index of all docs/*.md for agent routing (titles from first # heading)."""
    catalog: list[dict] = []
    for path in sorted(DOCS.glob("*.md")):
        text = read_text(path, 400)
        title = path.stem.replace("_", " ")
        for line in text.splitlines():
            if line.startswith("# "):
                title = line[2:].strip()
                break
        catalog.append(
            {
                "id": path.stem.lower(),
                "path": f"docs/en/{path.name}",
                "title": title,
                "keywords": f"{path.stem} {title}",
            }
        )
    for path in sorted((DOCS / "decisions").glob("*.md")):
        if path.name.lower() == "readme.md":
            continue
        text = read_text(path, 300)
        title = path.stem
        for line in text.splitlines():
            if line.startswith("# "):
                title = line[2:].strip()
                break
        catalog.append(
            {
                "id": f"adr-{path.stem}",
                "path": f"docs/en/decisions/{path.name}",
                "title": title,
                "keywords": f"adr decision {path.stem} {title}",
            }
        )
    return catalog


def build_pack(*, no_embed: bool = False) -> dict:
    version = platform_version()
    examples = load_examples()
    script_steps = extract_script_steps()
    widget_types = extract_widget_types()
    manifest_fields, manifest_required, bundle_schema = extract_bundle_manifest_contract()
    driver_catalog, driver_readiness_summary = build_driver_catalog()

    drivers_path = DOCS / "drivers.md"
    drivers_doc_full = drivers_path.read_text(encoding="utf-8") if drivers_path.exists() else ""
    drivers_doc = drivers_doc_full[:12000]
    pack = {
        "contextPackVersion": f"ispf-{version}",
        "generatedAt": datetime.now(timezone.utc).isoformat(),
        "platformVersion": version,
        "bundleManifest": {
            "fields": manifest_fields,
            "required": manifest_required,
            "rules": [
                "Output declarative bundle JSON only; no Java or React in platform main.",
                "Use operatorUi and dashboards[] for new operator screens.",
                "App SQL via migrations[]; never platform Flyway.",
                "Optional metadata may include generatedBy, promptId, contextPackVersion.",
                "Logic hosts must be SINGLETON or INSTANCE (ADR-0060); never DEVICE.",
            ],
        },
        "bundleSchema": bundle_schema,
        "scriptSteps": script_steps,
        "widgetTypes": widget_types,
        "featureIndex": FEATURE_INDEX,
        "competitiveGapIndex": parse_competitive_scorecard(DOCS / "competitive-scorecard.md"),
        "driverCatalog": driver_catalog,
        "driverReadinessSummary": driver_readiness_summary,
        "exampleSummaries": build_example_summaries(examples),
        "docChunks": build_doc_chunks(),
        "docCatalog": build_doc_catalog(),
        "apiSlice": {
            "applicationPrinciplesDoc": read_text(DOCS / "application-principles.md", 12000),
            "agentKnowledgeDoc": read_text(DOCS / "agent-knowledge.md", 12000),
            "solutionDeveloperDoc": read_text(DOCS / "solution-developer-guide.md", 8000),
            "platformLogicDoc": read_text(DOCS / "platform-logic.md", 6000),
            "bindingsDoc": read_text(DOCS / "bindings.md", 5000),
            "publicApiDoc": read_text(DOCS / "solution-developer-public-api.md", 8000),
            "applicationsDoc": read_text(DOCS / "applications.md", 8000),
            "messagingDoc": read_text(DOCS / "messaging.md", 6000),
            "dashboardsDoc": read_text(DOCS / "dashboards.md", 6000),
            "driversDoc": drivers_doc[:8000],
            "workflowsDoc": read_text(DOCS / "workflows.md", 6000),
            "automationDoc": read_text(DOCS / "automation.md", 5000),
            "objectModelDoc": read_text(DOCS / "object-model.md", 5000),
            "observabilityDoc": read_text(DOCS / "observability.md", 6000),
            "clusterDoc": read_text(DOCS / "cluster.md", 8000),
        },
        "examples": examples,
        "generationPolicy": {
            "allowedArtifacts": [
                "bundle",
                "migrations",
                "functions",
                "dashboards",
                "operatorUi",
                "events",
                "reports",
                "blueprints",
                "workflows",
                "tests",
            ],
            "forbidden": [
                "java in ispf-server",
                "react in platform main",
                "platform flyway migrations for app tables",
                "custom bff routes",
            ],
        },
    }
    embed_meta = attach_chunk_embeddings(pack["docChunks"], no_embed=no_embed)
    pack.update(embed_meta)
    digest = hashlib.sha256(
        json.dumps(pack, sort_keys=True, ensure_ascii=False).encode("utf-8")
    ).hexdigest()
    pack["contentSha256"] = digest
    return pack


def serialize_pack(pack: dict) -> str:
    return json.dumps(pack, indent=2, ensure_ascii=False) + "\n"


def pack_payload(pack: dict) -> dict:
    return {key: value for key, value in pack.items() if key not in VOLATILE_PACK_KEYS}


def canonical_pack_payload(pack: dict) -> str:
    """Stable text of the pack without the timestamp and content hash.

    Round-trips through JSON so in-memory floats match values loaded from disk.
    """
    payload = json.loads(json.dumps(pack_payload(pack), ensure_ascii=False))
    return json.dumps(payload, sort_keys=True, ensure_ascii=False, separators=(",", ":"))


def assert_pack_honest(serialized: str) -> None:
    if "SET status = 'sent'" in serialized:
        raise RuntimeError("Generated context pack contains forbidden SET status = 'sent' marker")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--output",
        type=Path,
        help="Write generated context pack JSON only to this path (skips default repo locations).",
    )
    parser.add_argument(
        "--no-embed",
        action="store_true",
        help="Skip computing chunk embeddings (faster contract-only builds).",
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="Generate in memory and verify code-registry parity without writing any files.",
    )
    args = parser.parse_args(argv)

    pack = build_pack(no_embed=args.no_embed or args.check)
    serialized = serialize_pack(pack)
    assert_pack_honest(serialized)

    if args.check:
        print(
            f"context-pack parity OK: version={pack['contextPackVersion']} "
            f"steps={len(pack['scriptSteps'])} widgets={len(pack['widgetTypes'])} "
            f"manifestFields={len(pack['bundleManifest']['fields'])} "
            f"drivers={len(pack['driverCatalog'])} maturity={pack['driverReadinessSummary']['byMaturity']}"
        )
        return 0

    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(serialized, encoding="utf-8")
        print(f"Wrote {args.output}")
    else:
        OUT_DIR.mkdir(parents=True, exist_ok=True)
        out_path = OUT_DIR / "ispf-context-pack.json"
        out_path.write_text(serialized, encoding="utf-8")
        SERVER_RESOURCE.parent.mkdir(parents=True, exist_ok=True)
        SERVER_RESOURCE.write_text(serialized, encoding="utf-8")
        print(f"Wrote {out_path}")
        print(f"Wrote {SERVER_RESOURCE}")

    print(
        f"contextPackVersion={pack['contextPackVersion']} steps={len(pack['scriptSteps'])} "
        f"widgets={len(pack['widgetTypes'])} manifestFields={len(pack['bundleManifest']['fields'])} "
        f"drivers={len(pack['driverCatalog'])} gaps={len(pack.get('competitiveGapIndex', []))} "
        f"embeddingModel={pack.get('embeddingModel') or 'none'} "
        f"embeddingCoverage={pack.get('embeddingCoverage', 0)}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
