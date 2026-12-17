#!/usr/bin/env python3
"""Smoke test for package_marketplace_bundle.py --check."""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def main() -> int:
    script = ROOT / "tools" / "sim-libraries" / "package_marketplace_bundle.py"
    proc = subprocess.run(
        [sys.executable, str(script), "--check"],
        cwd=ROOT,
        capture_output=True,
        text=True,
    )
    if proc.returncode != 0:
        sys.stderr.write(proc.stdout)
        sys.stderr.write(proc.stderr)
        return proc.returncode
    print(proc.stdout.strip() or "ok")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
