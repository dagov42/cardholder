#!/usr/bin/env python3
"""Checks a CardHolder GitHub release carries every checksum the in-app updater requires.

Usage:
    python3 scripts/release_assets_check.py v1.0.0            # published release
    GH_TOKEN=... python3 scripts/release_assets_check.py v1.0.0 --draft   # draft release

Fails (exit 1) when:
  - the release has no cardholder.apk;
  - SHA256SUMS (without extension, like openGym) is missing or has no valid line for the APK;
  - <apk>.sha256 is missing, malformed ("<64 hex>  <apk>") or disagrees with SHA256SUMS;
  - GitHub's asset digest disagrees with the published checksum files;
  - SHA256SUMS.asc (GPG detached signature of SHA256SUMS) is missing;
  - an asset present in the previous release (with version swapped) is missing here.
"""
import json
import os
import re
import sys
import urllib.request

OWNER = "dagov42"
REPO = "cardholder"
HEX_RE = re.compile(r"^[0-9a-fA-F]{64}$")
LINE_RE = re.compile(r"^([0-9a-fA-F]{64})\s+\*?(\S.*?)\s*$")
UA = "CardHolder-release-assets-check"


def api_get(path_or_url, accept="application/vnd.github+json", binary=False):
    url = path_or_url if path_or_url.startswith("http") else f"https://api.github.com/repos/{OWNER}/{REPO}{path_or_url}"
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    headers = {"Accept": accept, "User-Agent": UA}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        data = resp.read()
    return data if binary else json.loads(data.decode("utf-8"))


def problems(release, texts, previous=None):
    out = []
    tag = release.get("tag_name", "")
    version = re.sub(r"^(?:fork-)?v", "", tag)
    assets = release.get("assets") or []
    names = [a.get("name", "") for a in assets]
    apks = [a for a in assets if a.get("name", "").lower().endswith(".apk")]
    if not apks:
        return ["release has no APK asset at all"]

    sums_map = {}
    if "SHA256SUMS" not in names:
        out.append("SHA256SUMS is missing (expected exact asset name SHA256SUMS, not SHA256SUMS.txt)")
    else:
        for line in str(texts.get("SHA256SUMS", "")).splitlines():
            m = LINE_RE.match(line.strip())
            if m:
                sums_map[m.group(2)] = m.group(1).lower()

    if "SHA256SUMS.asc" not in names:
        out.append("SHA256SUMS.asc (GPG signature of SHA256SUMS) is missing")

    for apk in apks:
        name = apk.get("name", "")
        hash_name = f"{name}.sha256"
        if hash_name not in names:
            out.append(f"{hash_name} is missing: updater expects per-APK checksum file next to APK")
        else:
            raw = str(texts.get(hash_name, "")).strip()
            parts = raw.split()
            hex_val = (parts[0] if parts else "").lower()
            if not HEX_RE.match(hex_val):
                out.append(f"{hash_name} does not start with a 64-hex SHA-256")
            else:
                if len(parts) > 1 and parts[1].lstrip("*") != name:
                    out.append(f"{hash_name} names file {parts[1]}, not {name}")
                if name not in sums_map:
                    out.append(f"SHA256SUMS has no line for {name}")
                elif sums_map[name] != hex_val:
                    out.append(f"SHA256SUMS and {hash_name} disagree for {name}")

        digest_m = re.match(r"^sha256:([0-9a-f]{64})$", str(apk.get("digest") or ""), re.I)
        if digest_m and name in sums_map and digest_m.group(1).lower() != sums_map[name]:
            out.append(f"GitHub asset digest for {name} disagrees with SHA256SUMS")
        if not (apk.get("size") or 0) > 0:
            out.append(f"{name} has zero size")
        if apk.get("state") and apk.get("state") != "uploaded":
            out.append(f"{name} is not fully uploaded ({apk.get('state')})")

    if previous:
        prev_tag = previous.get("tag_name", "")
        prev_version = re.sub(r"^(?:fork-)?v", "", prev_tag)
        for a in previous.get("assets") or []:
            old_name = a.get("name", "")
            expected_name = old_name.replace(prev_version, version) if prev_version else old_name
            if expected_name not in names and prev_version:
                out.append(f"{expected_name} is missing ({prev_tag} had {old_name})")

    return out


def main():
    if len(sys.argv) < 2:
        print("usage: release_assets_check.py <tag> [--draft]", file=sys.stderr)
        sys.exit(2)
    tag = sys.argv[1]
    allow_draft = "--draft" in sys.argv[2:]
    releases = api_get("/releases?per_page=30")
    release = next((r for r in releases if r.get("tag_name") == tag and (allow_draft or not r.get("draft"))), None)
    if not release:
        print(f"no matching release for {tag}", file=sys.stderr)
        sys.exit(1)

    previous = None
    pub_time = release.get("published_at")
    if pub_time and not release.get("draft"):
        earlier = [r for r in releases if not r.get("draft") and not r.get("prerelease")
                   and r.get("tag_name") != tag and (r.get("published_at") or "") < pub_time]
        earlier.sort(key=lambda r: r.get("published_at") or "", reverse=True)
        previous = earlier[0] if earlier else None

    texts = {}
    for a in release.get("assets") or []:
        name = a.get("name", "")
        if name == "SHA256SUMS" or name.endswith(".sha256"):
            texts[name] = api_get(a["url"], accept="application/octet-stream", binary=True).decode("utf-8", "replace")

    found = problems(release, texts, previous)
    print(f"{tag}: {len(release.get('assets') or [])} assets checked")
    if found:
        for p in found:
            print(f"::error::{p}")
            print(f"ERROR: {p}", file=sys.stderr)
        sys.exit(1)
    print("OK: SHA256SUMS, per-APK .sha256, SHA256SUMS.asc and GitHub digest are consistent")
    sys.exit(0)


if __name__ == "__main__":
    main()
