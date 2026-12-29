#!/usr/bin/env python3
"""Generate CI observability dashboard (S20-06)."""

from __future__ import annotations

import json
import os
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT_MD = ROOT / "docs" / "en" / "ci-dashboard.md"
OUT_MD_RU = ROOT / "docs" / "ru" / "ci-dashboard.md"
OUT_JSON = Path(__file__).resolve().parent / "ci-dashboard.json"

WORKFLOWS = [
    ("ci.yml", "PR pr-fast"),
    ("nightly.yml", "Nightly full"),
    ("load-test.yml", "Load gate"),
    ("cluster-load-test.yml", "Cluster gate"),
    ("e2e-live.yml", "E2E live"),
    ("driver-interop.yml", "Driver interop"),
]


# Apply event filters before the GitHub limit. Push acknowledgements never
# constitute a full scheduled suite, even when they finished successfully.
EVENTS = {"ci.yml": "pull_request", "driver-interop.yml": "pull_request"}


def gh_json(*args: str):
    proc = subprocess.run(
        ["gh", *args], cwd=ROOT, capture_output=True, text=True, encoding="utf-8",
        timeout=60, check=True,
    )
    return json.loads(proc.stdout)


def gh_runs(workflow: str, limit: int = 20) -> list[dict]:
    event = EVENTS.get(workflow, "schedule")
    runs = gh_json(
        "run", "list", "--workflow", workflow, "--event", event, "--status", "completed",
        "--limit", str(limit), "--json",
        "databaseId,headSha,conclusion,createdAt,updatedAt,displayTitle,event,status",
    )
    if not isinstance(runs, list):
        raise ValueError(f"Invalid run history for {workflow}")
    return [run for run in runs if run["event"] == event and run.get("conclusion")]


def summarize_workflow(name: str, label: str) -> dict:
    runs = gh_runs(name)
    completed = []
    for run in runs:
        conclusion = run["conclusion"]
        if name == "e2e-live.yml":
            # The preflight may pass even when no live endpoint is configured.
            jobs = gh_json("run", "view", str(run["databaseId"]), "--json", "jobs")["jobs"]
            smoke = next((j for j in jobs if j["name"] == "live-smoke"), None)
            if not smoke or not smoke.get("conclusion"):
                raise ValueError(f"Missing live-smoke result for run {run['databaseId']}")
            if smoke["conclusion"] in ("skipped", "neutral"):
                continue
            conclusion = smoke["conclusion"]
        if conclusion not in ("skipped", "neutral"):
            completed.append({**run, "conclusion": conclusion})
    successes = [r for r in completed if r.get("conclusion") == "success"]
    durations: list[float] = []
    for run in completed:
        try:
            start = datetime.fromisoformat(run["createdAt"].replace("Z", "+00:00"))
            end = datetime.fromisoformat(run["updatedAt"].replace("Z", "+00:00"))
            durations.append((end - start).total_seconds() / 60.0)
        except (KeyError, ValueError):
            continue
    return {
        "workflow": name,
        "label": label,
        "event": EVENTS.get(name, "schedule"),
        "excluded": len(runs) - len(completed),
        "last_sha": completed[0]["headSha"] if completed else None,
        "sample_size": len(completed),
        "success_rate_pct": round(len(successes) / len(completed) * 100, 1) if completed else None,
        "avg_wall_min": round(sum(durations) / len(durations), 1) if durations else None,
        "last_conclusion": completed[0].get("conclusion") if completed else None,
        "last_title": (completed[0].get("displayTitle") or "")[:80] if completed else None,
    }


def render_markdown(report: dict) -> str:
    lines = [
        "# CI dashboard",
        "",
        f"Generated: `{report['generated_at']}` · [Acceleration program](acceleration-program.md)",
        "",
        "> Auto-updated by `python tools/acceleration/ci-dashboard.py` (S20-06).",
        "",
        "## Workflow health (last 20 runs)",
        "",
        "Only the event shown in each row is sampled. Manual runs are excluded.",
        "",
        "| Workflow | Role | Success | Avg wall | Last |",
        "| -------- | ---- | ------- | -------- | ---- |",
    ]
    for row in report["workflows"]:
        success = f"{row['success_rate_pct']}%" if row["success_rate_pct"] is not None else "—"
        avg = f"{row['avg_wall_min']} min" if row["avg_wall_min"] is not None else "—"
        last = row["last_conclusion"] or "N/A"
        if row["last_sha"]:
            last += " · " + row["last_sha"][:10]
        if row["excluded"]:
            last += f" · skipped={row['excluded']}"
        lines.append(
            f"| `{row['workflow']}` | {row['label']} (`{row['event']}`) | {success} ({row['sample_size']}) | {avg} | {last} |"
        )
    lines.extend(
        [
            "",
            "## Targets (acceleration)",
            "",
            "| KPI | Target |",
            "| --- | ------ |",
            "| PR pr-fast wall | ≤25 min |",
            "| CI success rate (14d) | ≥95% |",
            "| Nightly full | green 7/7 days |",
            "",
            "## Commands",
            "",
            "```bash",
            "python tools/acceleration/ci-dashboard.py",
            "python tools/acceleration/collect-baseline.py",
            "gh run list --workflow=ci.yml --limit 10",
            "```",
            "",
        ]
    )
    return "\n".join(lines)


def render_markdown_ru(report: dict) -> str:
    lines = [
        "> **Язык:** русская версия (вычитка). Канонический английский: [en/ci-dashboard.md](../en/ci-dashboard.md).",
        "",
        "# Панель управления CI",
        "",
        f"Дата отчёта `{report['generated_at']}` · [Acceleration program](acceleration-program.md)",
        "",
        "> Обновляется командой `python tools/acceleration/ci-dashboard.py` (S20-06).",
        "",
        "## Состояние рабочего процесса (последние 20 запусков)",
        "",
        "Учитываются только события, указанные в таблице. Ручные запуски исключены.",
        "",
        "| Рабочий процесс | Роль | Успех | Среднее время | Последний |",
        "| -------- | ---- | ------- | -------- | ---- |",
    ]
    for row in report["workflows"]:
        success = f"{row['success_rate_pct']}%" if row["success_rate_pct"] is not None else "—"
        avg = f"{row['avg_wall_min']} мин" if row["avg_wall_min"] is not None else "—"
        last = row["last_conclusion"] or "н/д"
        if row["last_sha"]:
            last += " · " + row["last_sha"][:10]
        if row["excluded"]:
            last += f" · пропущено={row['excluded']}"
        lines.append(
            f"| `{row['workflow']}` | {row['label']} (`{row['event']}`) | {success} ({row['sample_size']}) | {avg} | {last} |"
        )
    lines.extend(
        [
            "",
            "## Цели (ускорение)",
            "",
            "| KPI | Target |",
            "| --- | ------ |",
            "| PR pr-fast wall | ≤25 min |",
            "| CI success rate (14d) | ≥95% |",
            "| Nightly full | green 7/7 days |",
            "",
            "## Commands",
            "",
            "```bash",
            "python tools/acceleration/ci-dashboard.py",
            "python tools/acceleration/collect-baseline.py",
            "gh run list --workflow=ci.yml --limit 10",
            "```",
            "",
        ]
    )
    return "\n".join(lines)


def main() -> int:
    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    try:
        workflows = [summarize_workflow(name, label) for name, label in WORKFLOWS]
        if not any(row["sample_size"] for row in workflows):
            raise ValueError("No completed CI history returned for any workflow")
    except (OSError, subprocess.SubprocessError, KeyError, ValueError, TypeError) as exc:
        print(f"Cannot generate CI dashboard: {exc}", file=sys.stderr)
        return 1
    report = {"generated_at": now, "workflows": workflows}
    OUT_JSON.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    OUT_MD.write_text(render_markdown(report), encoding="utf-8")
    OUT_MD_RU.write_text(render_markdown_ru(report), encoding="utf-8")
    print(f"Wrote {OUT_MD}")
    print(f"Wrote {OUT_MD_RU}")
    print(f"Wrote {OUT_JSON}")

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        path = Path(summary_path)
        if path.parent.exists():
            path.write_text(render_markdown(report), encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
