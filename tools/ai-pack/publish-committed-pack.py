#!/usr/bin/env python3
"""Rewrite the two committed context-pack copies when their payload changes.

``generatedAt`` and ``contentSha256`` move on every build. They are ignored, so a
rebuild that only moves the timestamp does not churn ``main``. When the payload
does change, both committed paths are written from the same bytes.

Prints ``updated=true`` or ``updated=false`` on stdout (one line) for the workflow.
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build as pack_build  # noqa: E402


def copies_need_write(root: Path, pack: dict) -> bool:
    fresh = pack_build.canonical_pack_payload(pack)
    raws: list[bytes] = []
    for rel in pack_build.COMMITTED_PACK_RELATIVE:
        path = root / rel
        if not path.is_file():
            return True
        raw = path.read_bytes()
        raws.append(raw)
        existing = json.loads(raw.decode("utf-8"))
        if pack_build.canonical_pack_payload(existing) != fresh:
            return True
    return raws[0] != raws[1]


def publish(root: Path, pack: dict) -> bool:
    """Write both committed copies when needed. Returns True if files changed."""
    if not copies_need_write(root, pack):
        return False
    text = pack_build.serialize_pack(pack)
    pack_build.assert_pack_honest(text)
    for rel in pack_build.COMMITTED_PACK_RELATIVE:
        path = root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
    return True


def main(argv: list[str] | None = None) -> int:
    del argv
    pack = pack_build.build_pack(no_embed=False)
    updated = publish(pack_build.ROOT, pack)
    state = "updated" if updated else "unchanged"
    print(
        f"context pack {state} "
        f"version={pack.get('contextPackVersion')} "
        f"drivers={len(pack.get('driverCatalog') or [])}",
        file=sys.stderr,
    )
    print(f"updated={'true' if updated else 'false'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
