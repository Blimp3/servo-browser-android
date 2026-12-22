#!/usr/bin/env python3
"""Counts the unsafe code and the native boundary of the Rust engine crate."""
import json
import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
CRATE = REPO / "rust" / "servo-browser-engine" / "src"
PATCH = REPO / "patches" / "servo-v0.8.0-browser.patch"

COMMENT_OR_STRING = re.compile(
    r'//[^\n]*|/\*.*?\*/|r(#*)".*?"\1|"(?:\\.|[^"\\])*"', re.DOTALL
)
KINDS = {
    "unsafe_block": r"\bunsafe\s*\{",
    "unsafe_fn": r"\bunsafe\s+(?:extern\s+\"\"\s+)?fn\b",
    "unsafe_impl": r"\bunsafe\s+impl\b",
    "jni_export": r"#\[unsafe\(no_mangle\)\]\s*pub\s+extern\s+\"\"\s+fn\s+Java_",
    "other_export": r"#\[unsafe\(no_mangle\)\]\s*pub\s+extern\s+\"\"\s+fn\s+(?!Java_)",
}


def blank(match):
    """Keeps line numbers and the quotes, so that extern "C" still matches as extern ""."""
    text = match.group()
    if text.startswith("/"):
        return re.sub(r"[^\n]", " ", text)
    return '""' + "\n" * text.count("\n")


def count(source, name):
    code = COMMENT_OR_STRING.sub(blank, source)
    sites = []
    for kind, pattern in KINDS.items():
        for match in re.finditer(pattern, code):
            sites.append({"kind": kind, "file": name, "line": code.count("\n", 0, match.start()) + 1})
    for block in re.finditer(r"\bunsafe\s+extern\s+\"\"\s*\{(.*?)\n\}", code, re.DOTALL):
        for fn in re.finditer(r"\bfn\s+\w+", block.group(1)):
            line = code.count("\n", 0, block.start(1) + fn.start()) + 1
            sites.append({"kind": "imported_c_function", "file": name, "line": line})
    return sites


def documented(source, line):
    above = source.splitlines()[max(0, line - 4): line - 1]
    return any("SAFETY:" in text for text in above)


def main():
    sites, lines = [], 0
    for path in sorted(CRATE.rglob("*.rs")):
        source = path.read_text()
        lines += source.count("\n")
        found = count(source, str(path.relative_to(REPO)))
        for site in found:
            if site["kind"].startswith("unsafe_"):
                site["safety_comment"] = documented(source, site["line"])
        sites += found
    totals = {kind: sum(s["kind"] == kind for s in sites) for kind in [*KINDS, "imported_c_function"]}
    added = [l for l in PATCH.read_text().splitlines() if l.startswith("+") and re.search(r"\bunsafe\b", l)]
    json.dump(
        {
            "crate": str(CRATE.parent.relative_to(REPO)),
            "lines": lines,
            "totals": totals,
            "unsafe_sites": totals["unsafe_block"] + totals["unsafe_fn"] + totals["unsafe_impl"],
            "unsafe_sites_with_safety_comment": sum(s.get("safety_comment", False) for s in sites),
            "unsafe_lines_added_to_servo": len(added),
            "sites": sites,
        },
        sys.stdout, indent=1,
    )
    print()


if __name__ == "__main__":
    main()
