#!/usr/bin/env python3
"""Require /apps/ and /ispf-embed/ on nginx templates that SPA-fallback to the console.

A template that proxies /api/ and also has `try_files … /index.html` will serve the
admin console for /apps/<appId>/ and /ispf-embed/ unless those prefixes are proxied
with `location ^~`. nginx-edge.conf is the exception: the edge image does not host
ui-packs or the operator-assistant script.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
NGINX_DIR = ROOT / "deploy"

# File name -> why it may proxy /api/ and fall back to index.html without the prefixes.
EXCEPTIONS = {
    "nginx-edge.conf": (
        "edge image proxies /api/ and the console only; ui-packs and /ispf-embed/ "
        "are hosted on the platform nginx, not on the edge"
    ),
}

API_LOCATION = re.compile(r"location\s+/api/\s*\{")
SPA_FALLBACK = re.compile(r"try_files\s+[^;]*/index\.html")
APPS_LOCATION = re.compile(r"location\s+\^~\s+/apps/\s*\{")
EMBED_LOCATION = re.compile(r"location\s+\^~\s+/ispf-embed/\s*\{")


def needs_ui_pack_proxy(text: str) -> bool:
    return API_LOCATION.search(text) is not None and SPA_FALLBACK.search(text) is not None


def missing_locations(text: str) -> list[str]:
    missing = []
    if APPS_LOCATION.search(text) is None:
        missing.append("location ^~ /apps/")
    if EMBED_LOCATION.search(text) is None:
        missing.append("location ^~ /ispf-embed/")
    return missing


def check_tree(nginx_dir: Path = NGINX_DIR) -> list[str]:
    errors: list[str] = []
    templates = sorted(nginx_dir.glob("nginx-*.conf"))
    if not templates:
        errors.append(f"no nginx-*.conf under {nginx_dir}")
        return errors
    for path in templates:
        text = path.read_text(encoding="utf-8")
        if not needs_ui_pack_proxy(text):
            continue
        missing = missing_locations(text)
        if not missing:
            continue
        reason = EXCEPTIONS.get(path.name)
        if reason:
            continue
        errors.append(f"{path.relative_to(nginx_dir.parent)}: missing {', '.join(missing)}")
    return errors


def main() -> int:
    errors = check_tree()
    if errors:
        print("nginx template check failed:", file=sys.stderr)
        for error in errors:
            print(f"  {error}", file=sys.stderr)
        return 1
    print(f"nginx templates OK ({len(list(NGINX_DIR.glob('nginx-*.conf')))} files)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
