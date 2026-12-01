"""Check that relative links in tracked Markdown files point to files that exist.

External URLs are not fetched, so the check runs offline and gives the same result every time. Anchors are not
checked because GitHub derives them from headings, many of which are Japanese.
"""

import re
import subprocess
import sys
from pathlib import Path
from urllib.parse import unquote

ROOT = Path(__file__).resolve().parent.parent
MARKDOWN_LINK = re.compile(r"!?\[[^\]]*\]\(\s*<?([^)\s>]+)>?(?:\s+\"[^\"]*\")?\s*\)")
HTML_LINK = re.compile(r"(?:src|srcset|href)=\"([^\"]+)\"")
CODE_FENCE = re.compile(r"^\s*(```|~~~)")
SKIP = ("http://", "https://", "mailto:", "#", "data:")


def tracked_markdown():
    out = subprocess.check_output(["git", "ls-files", "-z", "*.md"], cwd=ROOT)
    return [ROOT / p for p in out.decode("utf-8").split("\0") if p]


def links(text):
    in_code = False
    for number, line in enumerate(text.splitlines(), start=1):
        if CODE_FENCE.match(line):
            in_code = not in_code
            continue
        if in_code:
            continue
        line = re.sub(r"`[^`]*`", "", line)
        for match in MARKDOWN_LINK.finditer(line):
            yield number, match.group(1)
        for match in HTML_LINK.finditer(line):
            yield number, match.group(1)


def main():
    problems = []
    files = tracked_markdown()
    for path in files:
        for number, target in links(path.read_text(encoding="utf-8")):
            if target.startswith(SKIP) or target.startswith("<"):
                continue
            relative = unquote(target.split("#", 1)[0].split("?", 1)[0])
            if not relative:
                continue
            base = ROOT if relative.startswith("/") else path.parent
            resolved = (base / relative.lstrip("/")).resolve()
            if not resolved.exists():
                problems.append(f"{path.relative_to(ROOT).as_posix()}:{number}: {target}")
    print(f"Checked relative links in {len(files)} Markdown files.")
    for problem in problems:
        print(problem, file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
