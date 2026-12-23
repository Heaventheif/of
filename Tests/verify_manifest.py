#!/usr/bin/env python3
"""Refuses to run this test package against a non-matching source tree."""
import hashlib
import json
import os
import sys

pkg = os.path.dirname(os.path.abspath(__file__))
src = os.path.abspath(sys.argv[1]) if len(sys.argv) > 1 else None
if not src or not os.path.isdir(src):
    print("usage: verify_manifest.py <source-dir>", file=sys.stderr)
    sys.exit(2)

with open(os.path.join(pkg, "manifest.json"), encoding="utf-8") as f:
    manifest = json.load(f)

problems = []
for rel, want in manifest["sourceBuildFiles"].items():
    path = os.path.join(src, rel)
    if not os.path.isfile(path):
        problems.append(f"missing build file: {rel}")
        continue
    with open(path, "rb") as f:
        got = hashlib.sha256(f.read()).hexdigest()
    if got != want:
        problems.append(f"changed build file: {rel} ({got[:12]} != {want[:12]})")

if problems:
    print(
        f"source tree does not match {manifest['project']} {manifest['version']} "
        f"tests (the test package is version-bound):",
        file=sys.stderr,
    )
    for p in problems:
        print("  " + p, file=sys.stderr)
    sys.exit(3)

print(f"source tree matches {manifest['project']} {manifest['version']}")
