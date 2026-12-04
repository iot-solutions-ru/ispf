#!/usr/bin/env python3
"""The nginx template check fails on a SPA config without /apps/ and /ispf-embed/."""

from __future__ import annotations

import importlib.util
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


def _load_check():
    path = Path(__file__).resolve().parent / "check-nginx-templates.py"
    spec = importlib.util.spec_from_file_location("check_nginx_templates", path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"cannot load {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


check = _load_check()


OLD_CLUSTER = """
server {
    location /api/ {
        proxy_pass http://ispf_cluster_api;
    }
    location / {
        try_files $uri $uri/ /index.html;
    }
}
"""

FIXED_CLUSTER = """
server {
    location /api/ {
        proxy_pass http://ispf_cluster_api;
    }
    location ^~ /ispf-embed/ {
        proxy_pass http://ispf_cluster_api;
    }
    location ^~ /apps/ {
        proxy_pass http://ispf_cluster_api;
    }
    location / {
        try_files $uri $uri/ /index.html;
    }
}
"""

EDGE = """
# exception: edge does not host ui-packs
server {
    location /api/ { proxy_pass http://ispf-server:8080; }
    location / { try_files $uri $uri/ /index.html; }
}
"""


class CheckNginxTemplatesTest(unittest.TestCase):
    def test_old_cluster_snippet_is_missing_both_locations(self) -> None:
        self.assertTrue(check.needs_ui_pack_proxy(OLD_CLUSTER))
        self.assertEqual(
            check.missing_locations(OLD_CLUSTER),
            ["location ^~ /apps/", "location ^~ /ispf-embed/"],
        )

    def test_fixed_cluster_snippet_passes(self) -> None:
        self.assertEqual(check.missing_locations(FIXED_CLUSTER), [])

    def test_tree_fails_on_old_cluster_and_passes_when_fixed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "nginx-cluster.conf").write_text(OLD_CLUSTER, encoding="utf-8")
            errors = check.check_tree(root)
            self.assertTrue(any("nginx-cluster.conf" in error for error in errors))
            (root / "nginx-cluster.conf").write_text(FIXED_CLUSTER, encoding="utf-8")
            self.assertEqual(check.check_tree(root), [])

    def test_edge_exception_is_silent(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "nginx-edge.conf").write_text(EDGE, encoding="utf-8")
            self.assertEqual(check.check_tree(root), [])

    def test_repo_templates_pass(self) -> None:
        self.assertEqual(check.check_tree(), [])


class CheckNginxTemplatesCliTest(unittest.TestCase):
    def test_cli_exits_zero_on_repo(self) -> None:
        script = Path(__file__).resolve().parent / "check-nginx-templates.py"
        completed = subprocess.run([sys.executable, str(script)], check=False, capture_output=True, text=True)
        self.assertEqual(completed.returncode, 0, completed.stderr)


if __name__ == "__main__":
    unittest.main()
