"""Check the Git index and local object store without printing matched values."""

import re
import subprocess
import sys
from collections import Counter
from pathlib import Path, PurePosixPath

BLOCKED_DIRS = {"private", "runs", "captures", "logs", "third_party", "band-protocol"}
BLOCKED_FILES = {
    "target.txt", "authkey.txt", "keys.json", "link_keys.json", "frames.json",
    "mic.json", "teeth.json",
}
TEXT_EXTENSIONS = {
    ".c", ".h", ".java", ".md", ".py", ".html", ".js", ".yml", ".yaml", ".txt", ".toml",
    ".kt", ".kts", ".xml", ".json", ".pro", ".api", ".properties", ".bat", ".sh", ".svg", ".css",
}
TEXT_FILES = {
    ".gitattributes", ".gitignore", "LICENSE", "platformio.ini",
    "sdkconfig.defaults", "dependencies.lock", "Kconfig.projbuild", "Makefile", "gradlew",
    # Historical Git tree entries contain basenames. Keep this list specific to reviewed file names.
    "AndroidManifest.xml", "phase4-phone-runs.json", "plc-eval-synthetic.json",
    "sim-matrix-10ms.json", "sim-matrix-20ms.json", "sim-playout-1h.json",
}
PATTERNS = {
    "device address": r"(?i)(?<![0-9a-f])(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}(?![0-9a-f])",
    "compact Bluetooth address": (
        r"(?i)\b(?:bd_addr|bdaddr|bluetooth_address|mac_address)\s*[:=]\s*['\x22]?"
        r"(?:0x)?[0-9a-f]{12}\b"
    ),
    "device serial": (
        r"(?i)\b(?:serial_number|device_serial|serialno)\s*[:=]\s*"
        r"['\x22][a-z0-9-]{5,}['\x22]"
    ),
    "key or credential assignment": (
        r"(?i)\b(?:auth_?key|pairing_key|link_key|secret_key|api_?key|"
        r"access_token|client_secret|password|passwd)\s*['\x22]?\s*[:=]\s*"
        r"(?:['\x22][^\s'\x22]{8,}['\x22]|(?:0x)?[0-9a-f]{16,}\b)"
    ),
    "private key": r"-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----",
    "access token": r"\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|"
    r"(?:AKIA|ASIA)[0-9A-Z]{16}|xox[baprs]-[0-9A-Za-z-]{12,}|"
    r"sk-(?:proj-)?[A-Za-z0-9_-]{20,}|AIza[A-Za-z0-9_-]{35})\b",
    "URL credentials": r"(?i)\b[a-z][a-z0-9+.-]*://[^/\s:@]+:[^/\s@]+@",
    "local profile path": r"(?i)(?:\b[a-z]:[\\/]|/)(?:users|home)[\\/][^\s/\\]+",
    "raw log marker": r"(?m)^(?:EIR type 0x[0-9A-Fa-f]{2}: [0-9A-Fa-f]+|"
    r'\s*\{\s*"t":\s*\d[^}]*"phase":)',
}
MATCHERS = {name: re.compile(pattern) for name, pattern in PATTERNS.items()}
# Kotlin qualified this/return (this@Outer.x) is code, not an address.
KOTLIN_LABEL = re.compile(r"(?:this|super|return|break|continue)@")
EMAIL = re.compile(r"[\w.+%-]+@[\w.-]+\.[A-Za-z]{2,}")
PUBLIC_EMAIL = re.compile(r"(?i)(?:noreply@github\.com|noreply@anthropic\.com|[^@]+@users\.noreply\.github\.com|[^@]+@[^@]+\.invalid)")


# Binary files that were reviewed one by one (licence, origin, no personal data): "<blob id> <path>" per line.
# A changed file gets a new blob id, so it has to be reviewed and listed again.
REVIEWED = Path(__file__).with_name("reviewed_binaries.txt")
REVIEWED_BLOBS = {
    line.split()[0] for line in (REVIEWED.read_text(encoding="utf-8").splitlines() if REVIEWED.exists() else [])
    if line.strip() and not line.startswith("#")
}


def git(*args):
    return subprocess.check_output(["git", *args])


def scan_text(data, location, issues):
    if b"\0" in data:
        issues.append((location, "binary content"))
        return
    try:
        decoded = data.decode("utf-8")
    except UnicodeDecodeError:
        issues.append((location, "non-UTF-8 content"))
        return

    for number, line in enumerate(decoded.splitlines(), start=1):
        for name, matcher in MATCHERS.items():
            if matcher.search(line):
                issues.append((f"{location}:{number}", name))
        if any(not PUBLIC_EMAIL.fullmatch(match) and not KOTLIN_LABEL.match(match) for match in EMAIL.findall(line)):
            issues.append((f"{location}:{number}", "email address requiring review"))


def scan_entry(mode, raw_path, location, issues, oid=None):
    scan_text(raw_path, location, issues)
    path = PurePosixPath(raw_path.decode("utf-8", errors="replace").lower())
    if BLOCKED_DIRS.intersection(path.parts) or path.name in BLOCKED_FILES:
        issues.append((location, "private or excluded path"))
    if mode not in {b"040000", b"100644", b"100755"}:
        issues.append((location, "symlink, submodule, or unsupported file mode"))
    if oid in REVIEWED_BLOBS:
        return
    if mode != b"040000" and (
        path.suffix not in TEXT_EXTENSIONS
        and path.name not in {p.lower() for p in TEXT_FILES}
    ):
        issues.append((location, "file type requiring review"))


def main():
    issues = []
    index_objects = set()
    for entry in git("ls-files", "--stage", "-z").split(b"\0"):
        if not entry:
            continue
        metadata, path = entry.split(b"\t", 1)
        mode, oid, stage = metadata.split()
        object_id = oid.decode("ascii")
        scan_entry(mode, path, f"index {object_id}", issues, object_id)
        index_objects.add(object_id)
        if stage != b"0":
            issues.append((f"index {object_id}", "index contains a merge conflict"))

    counts = Counter()
    objects = set()
    for entry in git("cat-file", "--batch-all-objects", "--batch-check").splitlines():
        raw_oid, raw_kind, _ = entry.split()
        oid, kind = raw_oid.decode("ascii"), raw_kind.decode("ascii")
        counts[kind] += 1
        objects.add(oid)
        if kind == "tree":
            for record in git("ls-tree", "-z", oid).split(b"\0"):
                if record:
                    metadata, path = record.split(b"\t", 1)
                    fields = metadata.split()
                    scan_entry(fields[0], path, f"tree {oid}", issues, fields[2].decode("ascii"))
        elif oid not in REVIEWED_BLOBS:
            scan_text(git("cat-file", kind, oid), f"{kind} {oid}", issues)

    refs = git("for-each-ref", "--format=%(refname)").splitlines()
    for number, ref in enumerate(refs, start=1):
        scan_text(ref, f"ref {number}", issues)
    for oid in sorted(index_objects - objects):
        issues.append((f"index {oid}", "object missing from local store"))

    summary = ", ".join(f"{kind}={count}" for kind, count in sorted(counts.items()))
    print(f"Scanned {len(index_objects)} unique index objects, {len(refs)} refs, and local objects ({summary}).")
    for location, description in sorted(set(issues)):
        print(f"{location}: {description}", file=sys.stderr)
    return bool(issues)


if __name__ == "__main__":
    sys.exit(main())
