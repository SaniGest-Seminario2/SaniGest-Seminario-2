#!/usr/bin/env python3
"""Summarizes JUnit XML reports (Surefire, pytest, Vitest): colored table in the log, table in the Summary and
annotations.

    python3 test_report.py "Title" "path/**/TEST-*.xml" [more patterns]

It only reports: the job's result is decided by the step that runs the tests, so it always exits with code 0.
"""

import glob
import os
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

MAX_ANNOTATIONS = 10  # GitHub does not show more per step
RESET, BOLD, DIM = "\033[0m", "\033[1m", "\033[90m"
RED, GREEN, YELLOW, CYAN = "\033[31m", "\033[32m", "\033[33m", "\033[36m"


def group_name(path: str) -> str:
    """Maven module (folder that contains target/) or, if there is none, the report's name."""
    parts = Path(path).parts
    return parts[parts.index("target") - 1] if "target" in parts[1:] else Path(path).stem


def escape(text: str, prop: bool = False) -> str:
    text = text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    return text.replace(":", "%3A").replace(",", "%2C") if prop else text


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")
    title, patterns = sys.argv[1], sys.argv[2:]
    files = sorted({f for p in patterns for f in glob.glob(p, recursive=True)})
    if not files:
        print(f"{YELLOW}⚠  {title}: no hay reportes de pruebas{RESET}")
        return

    groups: dict[str, dict[str, float]] = defaultdict(lambda: {"ok": 0, "failed": 0, "skipped": 0, "time": 0.0})
    failures: list[tuple[str, str]] = []
    for file in files:
        try:
            root = ET.parse(file).getroot()
        except ET.ParseError:
            print(f"{YELLOW}⚠  Reporte ilegible: {file}{RESET}")
            continue
        group = groups[group_name(file)]
        for case in root.iter("testcase"):
            group["time"] += float((case.get("time") or "0").replace(",", ""))
            problem = case.find("failure")
            if problem is None:
                problem = case.find("error")
            if problem is not None:
                group["failed"] += 1
                name = f"{(case.get('classname') or '').split('.')[-1]} › {case.get('name')}"
                message = (problem.get("message") or problem.text or "sin mensaje").strip()
                failures.append((name, message.splitlines()[0][:300] if message else "sin mensaje"))
            elif case.find("skipped") is not None:
                group["skipped"] += 1
            else:
                group["ok"] += 1

    total = {k: sum(g[k] for g in groups.values()) for k in ("ok", "failed", "skipped", "time")}
    width = max(len(n) for n in [*groups, "Total"])

    def row(name: str, g: dict[str, float]) -> str:
        icon, color = ("✖", RED) if g["failed"] else ("✔", GREEN)
        failed = f"{RED if g['failed'] else DIM}{g['failed']:>4} fallan{RESET}"
        skipped = f"{YELLOW if g['skipped'] else DIM}{g['skipped']:>4} omitidas{RESET}"
        return (f"{color}{icon} {name:<{width}}{RESET}  {GREEN}{g['ok']:>5} pasan{RESET}  {failed}  {skipped}"
                f"  {DIM}{g['time']:>7.1f} s{RESET}")

    print(f"\n{BOLD}{CYAN}━━ {title} ━━{RESET}")
    for name, group in sorted(groups.items()):
        print(row(name, group))
    if len(groups) > 1:
        print(f"{BOLD}{row('Total', total)}")
    for name, message in failures:
        print(f"\n{RED}{BOLD}✖ {name}{RESET}\n  {message}")
    for name, message in failures[:MAX_ANNOTATIONS]:
        print(f"::error title={escape(name, prop=True)}::{escape(message)}")

    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        lines = [f"### {'❌' if total['failed'] else '✅'} {title}", "",
                 "| | Pasan | Fallan | Omitidas | Tiempo |", "|---|--:|--:|--:|--:|"]
        rows = sorted(groups.items()) + ([("**Total**", total)] if len(groups) > 1 else [])
        lines += [f"| {'❌' if g['failed'] else '✅'} {n} | {g['ok']} | {g['failed']} | {g['skipped']} "
                  f"| {g['time']:.1f} s |" for n, g in rows]
        if failures:
            lines += ["", "<details open><summary>Pruebas que fallan</summary>", ""]
            lines += [f"- `{n.replace('`', '')}`: {m.replace('<', '&lt;')}" for n, m in failures[:50]]
            lines += ["", "</details>"]
        with open(summary, "a", encoding="utf-8") as out:
            out.write("\n".join(lines) + "\n\n")


if __name__ == "__main__":
    main()
