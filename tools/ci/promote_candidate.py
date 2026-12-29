"""Promote an immutable candidate, preserving the signed digest."""

import os
import re
import subprocess


def inspect(ref):
    result = subprocess.run(["docker", "buildx", "imagetools", "inspect", ref],
                            capture_output=True, text=True, timeout=90)
    if result.returncode:
        if re.search(r"manifest unknown|no such manifest|: not found", result.stderr, re.I):
            return None
        raise RuntimeError(f"Cannot inspect {ref}: {result.stderr}")
    digest = re.search(r"^Digest:\s+(sha256:[0-9a-f]{64})$", result.stdout, re.MULTILINE)
    if not digest:
        raise RuntimeError(f"Could not identify manifest digest for {ref}")
    return digest.group(1)


def promote(image, version, digest):
    if not re.fullmatch(r"sha256:[0-9a-f]{64}", digest):
        raise ValueError("Invalid candidate digest")
    existing = inspect(f"{image}:{version}")
    if existing and existing != digest:
        raise ValueError("Refusing to replace an existing version with another digest")
    for tag in (version, "latest"):
        if tag == version and existing == digest:
            continue
        target = f"{image}:{tag}"
        subprocess.run(["docker", "buildx", "imagetools", "create", "--prefer-index=false",
                        "--tag", target, f"{image}@{digest}"], check=True, timeout=120)
        if inspect(target) != digest:
            raise RuntimeError(f"Unexpected digest for {target}")


if __name__ == "__main__":
    promote(os.environ["IMAGE"], os.environ["VERSION"], os.environ["DIGEST"])
