#!/usr/bin/env python3
"""Bulk-fetch CC-licensed models from a Sketchfab profile into content/imports/ for manual review,
and aggregate their per-model ATTRIBUTION.txt into one credits file.

`import`: Auth via SKETCHFAB_API_TOKEN env var or --token-file (Account Settings -> Password & API
on sketchfab.com). Comma-separate multiple tokens, in either form, to roll over to the
next one on a 429 (Sketchfab's rate limit is account-scoped, not IP-scoped, so a second
account's token isn't blocked by the first's limit).
Only models whose license field matches --allow-license are downloaded; everything
else is logged to manifest.jsonl as skipped, never fetched.

`credits`: walks the given folders for ATTRIBUTION.txt (as written by `import`) and
writes one deduplicated, sorted credits file, keyed by source URL.
"""
import argparse
import json
import os
import re
import sys
import time
import zipfile
from pathlib import Path

import requests

API = "https://api.sketchfab.com/v3"
DEFAULT_ALLOWED_LICENSE = "CC Attribution"

ROOT = Path(__file__).resolve().parents[1]
IMPORTS = ROOT.parent / "skech-models"


def auth_headers(token):
    return {"Authorization": f"Token {token}"} if token else {}


class TokenPool:
    def __init__(self, tokens):
        self.tokens = tokens
        self.i = 0

    def current(self):
        return self.tokens[self.i]

    def rotate(self):
        self.i = (self.i + 1) % len(self.tokens)
        return self.tokens[self.i]


MAX_429_RETRIES = 8


def _get(url, pool, **kw):
    consecutive_429 = 0
    for attempt in range(1, MAX_429_RETRIES + 1):
        token = pool.current()
        resp = requests.get(url, timeout=30, headers=auth_headers(token), **kw)
        if resp.status_code == 429:
            consecutive_429 += 1
            if consecutive_429 < len(pool.tokens):
                print(f"RATE-LIMITED key ...{token[-4:]} ({attempt}/{MAX_429_RETRIES}) {url} -> rotating to next key",
                      file=sys.stderr)
                pool.rotate()
                continue
            wait = int(resp.headers.get("Retry-After", 5))
            print(f"RATE-LIMITED all {len(pool.tokens)} key(s) ({attempt}/{MAX_429_RETRIES}) {url} -> waiting {wait}s",
                  file=sys.stderr)
            time.sleep(wait)
            consecutive_429 = 0
            continue
        resp.raise_for_status()
        return resp
    sys.exit(f"giving up after {MAX_429_RETRIES} rate-limit retries on {url}")


def list_models(username, pool):
    url = f"{API}/models"
    params = {"user": username, "downloadable": "true"}
    while url:
        resp = _get(url, pool, params=params)
        data = resp.json()
        yield from data.get("results", [])
        url, params = data.get("next"), None  # next already carries the query


def get_download_urls(uid, pool):
    return _get(f"{API}/models/{uid}/download", pool).json()


def slugify(name):
    s = "".join(c if c.isalnum() else "-" for c in name.lower())
    while "--" in s:
        s = s.replace("--", "-")
    return s.strip("-")[:60] or "model"


def download_file(url, dest):
    with requests.get(url, stream=True, timeout=120) as r:
        r.raise_for_status()
        with open(dest, "wb") as f:
            for chunk in r.iter_content(1 << 16):
                f.write(chunk)


def extract_zip(zip_path, dest_dir):
    with zipfile.ZipFile(zip_path) as zf:
        zf.extractall(dest_dir)
    zip_path.unlink()


def already_done_uids(manifest_path):
    """uids with a prior terminal entry (downloaded or skipped); re-run only picks up new/failed ones."""
    done = set()
    if not manifest_path.exists():
        return done
    with open(manifest_path) as f:
        for line in f:
            try:
                entry = json.loads(line)
            except json.JSONDecodeError:
                continue
            if entry.get("status") in ("downloaded", "skipped-license"):
                done.add(entry["uid"])
    return done


ATTRIBUTION_RE = re.compile(
    r"\A(?P<name>.+)\nby (?P<author>.+) \((?P<author_url>.+)\)\nLicense: (?P<license>.+)\nSource: (?P<source>.+)\n?\Z"
)


def parse_attribution(text):
    m = ATTRIBUTION_RE.match(text)
    return m.groupdict() if m else None


def build_credits(folders, out_path):
    by_source = {}
    for folder in folders:
        for attr_path in sorted(folder.rglob("ATTRIBUTION.txt")):
            parsed = parse_attribution(attr_path.read_text())
            if not parsed:
                print(f"SKIP unparsable {attr_path}", file=sys.stderr)
                continue
            by_source[parsed["source"]] = parsed

    entries = sorted(by_source.values(), key=lambda e: e["name"].lower())
    lines = ["# Credit required", "", "Explicit credit required wherever these assets ship.", ""]
    for e in entries:
        lines.append(f"- {e['name']} — {e['author']} ({e['author_url']}) — {e['license']} — {e['source']}")
    out_path.write_text("\n".join(lines) + "\n")
    return len(entries)


def run_import(args):
    allowed = args.allow_license or [DEFAULT_ALLOWED_LICENSE]

    tokens_raw = args.token_file.read_text() if args.token_file else os.environ.get("SKETCHFAB_API_TOKEN")
    if not tokens_raw:
        sys.exit("no tokens: pass --token-file or set SKETCHFAB_API_TOKEN")
    pool = TokenPool([t.strip() for t in tokens_raw.split(",") if t.strip()])

    out_dir = args.out or (IMPORTS / f"sketchfab_{args.username.lower()}")
    out_dir.mkdir(parents=True, exist_ok=True)
    wanted_formats = [f.strip() for f in args.formats.split(",") if f.strip()]
    manifest_path = out_dir / "manifest.jsonl"
    done = already_done_uids(manifest_path)

    count = 0
    already_present = 0
    with open(manifest_path, "a") as manifest:
        for model in list_models(args.username, pool):
            if args.limit and count >= args.limit:
                break
            uid, name = model["uid"], model["name"]
            if uid in done:
                already_present += 1
                continue
            license_label = (model.get("license") or {}).get("label", "")
            entry = {
                "uid": uid,
                "name": name,
                "license": license_label,
                "viewerUrl": model.get("viewerUrl"),
                "author": model.get("user", {}).get("username"),
                "authorProfileUrl": model.get("user", {}).get("profileUrl"),
            }

            if license_label not in allowed:
                entry["status"] = "skipped-license"
                manifest.write(json.dumps(entry) + "\n")
                print(f"SKIP  {name} [{license_label}]")
                continue

            count += 1
            model_dir = out_dir / f"{slugify(name)}-{uid[:8]}"
            if args.dry_run:
                entry["status"] = "dry-run"
                manifest.write(json.dumps(entry) + "\n")
                print(f"WOULD-DOWNLOAD {name}")
                continue

            model_dir.mkdir(parents=True, exist_ok=True)
            urls = get_download_urls(uid, pool)
            fetched = []
            for fmt in wanted_formats:
                info = urls.get(fmt)
                if not info:
                    continue
                fmt_dir = model_dir / fmt
                fmt_dir.mkdir(exist_ok=True)
                zip_path = model_dir / f"{fmt}.zip"
                download_file(info["url"], zip_path)
                extract_zip(zip_path, fmt_dir)
                fetched.append({
                    "format": fmt,
                    "files": sorted(p.name for p in fmt_dir.rglob("*") if p.is_file()),
                })

            (model_dir / "ATTRIBUTION.txt").write_text(
                f"{name}\n"
                f"by {entry['author']} ({entry['authorProfileUrl']})\n"
                f"License: {license_label}\n"
                f"Source: {entry['viewerUrl']}\n"
            )

            entry["status"] = "downloaded"
            entry["formats"] = fetched
            manifest.write(json.dumps(entry) + "\n")
            print(f"OK    {name} -> {model_dir}")
            time.sleep(args.delay)

    if already_present:
        print(f"skipped {already_present} already in manifest.jsonl")


def run_download_one(args):
    tokens_raw = args.token_file.read_text() if args.token_file else os.environ.get("SKETCHFAB_API_TOKEN")
    if not tokens_raw:
        sys.exit("no tokens: pass --token-file or set SKETCHFAB_API_TOKEN")
    pool = TokenPool([t.strip() for t in tokens_raw.split(",") if t.strip()])

    model = _get(f"{API}/models/{args.uid}", pool).json()
    name, license_label = model["name"], (model.get("license") or {}).get("label", "")
    allowed = args.allow_license or [DEFAULT_ALLOWED_LICENSE]
    if license_label not in allowed:
        sys.exit(f"license [{license_label}] not in allowed {allowed}")

    out_dir = args.out or (IMPORTS / f"sketchfab_{model['user']['username'].lower()}" / f"{slugify(name)}-{args.uid[:8]}")
    out_dir.mkdir(parents=True, exist_ok=True)
    urls = get_download_urls(args.uid, pool)
    for fmt in [f.strip() for f in args.formats.split(",") if f.strip()]:
        info = urls.get(fmt)
        if not info:
            print(f"SKIP format {fmt}: not offered", file=sys.stderr)
            continue
        fmt_dir = out_dir / fmt
        fmt_dir.mkdir(exist_ok=True)
        zip_path = out_dir / f"{fmt}.zip"
        download_file(info["url"], zip_path)
        extract_zip(zip_path, fmt_dir)
        print(f"OK    {fmt} -> {fmt_dir}")

    (out_dir / "ATTRIBUTION.txt").write_text(
        f"{name}\n"
        f"by {model['user']['username']} ({model['user'].get('profileUrl')})\n"
        f"License: {license_label}\n"
        f"Source: {model.get('viewerUrl')}\n"
    )
    print(f"ATTRIBUTION.txt -> {out_dir}")


def run_credits(args):
    count = build_credits(args.folders, args.out)
    print(f"wrote {count} credit(s) -> {args.out}")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="command", required=True)

    imp = sub.add_parser("import", help="bulk-fetch models from a Sketchfab profile")
    imp.add_argument("username", help="Sketchfab username, e.g. DU1701")
    imp.add_argument("--formats", default="gltf,source", help="comma list: gltf,source")
    imp.add_argument("--out", type=Path, default=None)
    imp.add_argument("--limit", type=int, default=None)
    imp.add_argument("--dry-run", action="store_true")
    imp.add_argument("--allow-license", action="append", default=None,
                      help="license string to permit (repeatable); default: CC Attribution")
    imp.add_argument("--delay", type=float, default=1.0, help="seconds between downloads (default: 1.0)")
    imp.add_argument("--token-file", type=Path, default=None,
                      help="file of comma-separated API tokens (overrides SKETCHFAB_API_TOKEN)")
    imp.set_defaults(func=run_import)

    one = sub.add_parser("download-one", help="fetch a single model by uid (ad-hoc candidate, not a whole profile)")
    one.add_argument("uid", help="Sketchfab model uid")
    one.add_argument("--formats", default="gltf,source", help="comma list: gltf,source")
    one.add_argument("--out", type=Path, default=None)
    one.add_argument("--allow-license", action="append", default=None,
                      help="license string to permit (repeatable); default: CC Attribution")
    one.add_argument("--token-file", type=Path, default=None,
                      help="file of comma-separated API tokens (overrides SKETCHFAB_API_TOKEN)")
    one.set_defaults(func=run_download_one)

    cred = sub.add_parser("credits", help="aggregate ATTRIBUTION.txt under folders into one credits file")
    cred.add_argument("folders", nargs="+", type=Path, help="folders to search, recursively, for ATTRIBUTION.txt")
    cred.add_argument("--out", type=Path, default=Path("credits.txt"))
    cred.set_defaults(func=run_credits)

    args = ap.parse_args()
    args.func(args)


if __name__ == "__main__":
    main()
