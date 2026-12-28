#!/usr/bin/env python3
"""Pack each plugin under plugins/ into an installable zip (manifest.json at the zip root; skills/scripts/docs carried over as they are)."""
import json
import os
import re
import sys
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
DIST = os.path.join(ROOT, "dist")

# Not part of the package: Python bytecode caches and records Finder leaves in directories.
SKIP_DIRS = ("__pycache__",)
SKIP_FILES = (".DS_Store",)


def entry_name(rel: str) -> str:
    """Turn a relative path into a zip entry name, always with `/`.

    On Windows os.path.relpath returns backslashes, and the app's installer treats entries containing backslashes (or colons) as
    unsafe paths and rejects the whole package (PluginInstaller.checkName), so replace them before writing the zip.
    """
    return rel.replace("\\", "/")


def plugin_entries(src: str):
    """Yield (zip entry name, disk path) one by one; __pycache__, .pyc and .DS_Store are excluded."""
    for dirpath, dirnames, filenames in os.walk(src):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for fn in sorted(filenames):
            if fn.endswith(".pyc") or fn in SKIP_FILES:
                continue
            full = os.path.join(dirpath, fn)
            yield entry_name(os.path.relpath(full, src)), full


# The two manifest fields that determine the artifact filename. Without them the package can't be built, so when missing, say which one is missing.
REQUIRED_KEYS = ("id", "version")

# These two fields are concatenated directly into the artifact filename, so their shape must also be validated before packaging: the App side's PluginManifest.ID
# comment states that id is "also used as the files/plugins/<id>/ directory name, and the regex ensures no path can be formed", while version must be
# SemVer. When a hand-written manifest uses "com.example/x" or "1.0", the App rejects it (invalid_id /
# invalid_version), whereas packaging previously used it to build paths — the result was either an unexpected stack trace or writing the
# artifact outside dist; both are harder to diagnose than a plain-language message. The regexes are copied from PluginManifest.ID and SemVer.RE.
ID_PATTERN = re.compile(r"^[a-z0-9]+(\.[a-z0-9_-]+)+$")
VERSION_PATTERN = re.compile(
    r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
    r"(?:-((?:0|[1-9]\d*|\d*[A-Za-z-][0-9A-Za-z-]*)(?:\.(?:0|[1-9]\d*|\d*[A-Za-z-][0-9A-Za-z-]*))*))?"
    r"(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$"
)


def read_manifest(p: str, src: str) -> dict:
    """Read the plugin manifest; if it can't be read, stop and state which plugin and why, without throwing a Python stack trace.

    manifest.json is hand-written JSON, so trailing commas, missing fields and an array where an object is expected are all expected inputs;
    the app's PluginManifest also rejects the same manifests (fail-closed). So report a plain-language message here instead of
    dumping a json.decoder / KeyError stack trace on the person packaging the plugin.
    """
    path = os.path.join(src, "manifest.json")
    try:
        with open(path, encoding="utf-8") as f:
            m = json.load(f)
    except (OSError, ValueError) as e:  # json.JSONDecodeError is a subclass of ValueError
        raise SystemExit(f"{p}: manifest.json cannot be read: {e}")
    if not isinstance(m, dict):
        raise SystemExit(f"{p}: manifest.json must be a JSON object, got {type(m).__name__}")
    missing = [k for k in REQUIRED_KEYS if not m.get(k)]
    if missing:
        raise SystemExit(f"{p}: manifest.json is missing {', '.join(missing)}")
    for key, pattern in (("id", ID_PATTERN), ("version", VERSION_PATTERN)):
        value = m[key]
        if not isinstance(value, str):
            raise SystemExit(
                f"{p}: manifest.json {key} must be a string, got {type(value).__name__}")
        if not pattern.match(value):
            raise SystemExit(f"{p}: manifest.json {key} {value!r} is not a valid {key}")
    return m


def build() -> int:
    os.makedirs(DIST, exist_ok=True)
    plugins = [d for d in os.listdir(ROOT)
               if os.path.isdir(os.path.join(ROOT, d)) and not d.startswith(".") and d not in ("dist", "examples")]
    # id is globally unique: the app installs each plugin into files/plugins/<id>/, and installing a second plugin with the same id overwrites
    # the first. So two directories declaring the same id is a manifest problem — and with different versions the artifact filenames differ,
    # so packaging used to quietly produce two packages and nobody could see the conflict. Catch it first and report it clearly.
    seen = {}
    for p in sorted(plugins):
        manifest_path = os.path.join(ROOT, p, "manifest.json")
        if not os.path.isfile(manifest_path):
            print(f"skip {p}: no manifest.json", file=sys.stderr)
            continue
        m = read_manifest(p, os.path.join(ROOT, p))
        if m["id"] in seen:
            raise SystemExit(
                f"{p}: manifest.json id {m['id']} is already used by {seen[m['id']]}; "
                f"one id installs over the other in the app, so the two plugins must not share it")
        seen[m["id"]] = p
        out = os.path.join(DIST, f"{m['id']}-{m['version']}.zip")
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
            for arcname, full in plugin_entries(os.path.join(ROOT, p)):
                zf.write(full, arcname)
        print(f"built {os.path.relpath(out, ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(build())
