#!/usr/bin/env python3
"""Check maintained Markdown links and compile exact guide excerpts against local artifacts."""

from collections import Counter
from pathlib import Path
import re
import shutil
import subprocess
from urllib.parse import unquote, urlsplit


ROOT = Path(__file__).resolve().parents[1]
FENCE = re.compile(r"^```([^\n]*)\n(.*?)^```[ \t]*$", re.MULTILINE | re.DOTALL)


def anchors(path):
    counts = Counter()
    result = set()
    text = FENCE.sub("", path.read_text())
    for heading in re.findall(r"^#{1,6} (.+)$", text, re.MULTILINE):
        heading = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", heading)
        slug = re.sub(r"[^\w\- ]", "", heading.lower()).replace(" ", "-")
        result.add(f"{slug}-{counts[slug]}" if counts[slug] else slug)
        counts[slug] += 1
    return result


def check_links():
    pages = [ROOT / name for name in (
        "README.md", "CHANGELOG.md", "samples/README.md", "docs/README.md", "docs/release-candidate.md", "docs/releasing.md",
        "docs/dependencies.md", "qualification/backend/README.md",
    )] + sorted((ROOT / "docs/guides").glob("*.md"))
    count = 0
    for page in pages:
        for target in re.findall(r"!?\[[^\]]*\]\(([^)\n]+)\)", FENCE.sub("", page.read_text())):
            url = urlsplit(target)
            if url.scheme or url.netloc:
                continue
            destination = (page.parent / unquote(url.path)).resolve() if url.path else page
            if not destination.exists():
                raise SystemExit(f"Broken link in {page.relative_to(ROOT)}: {target}")
            if url.fragment and destination.suffix == ".md" and unquote(url.fragment) not in anchors(destination):
                raise SystemExit(f"Broken heading in {page.relative_to(ROOT)}: {target}")
            count += 1
    print(f"PASS: {count} local links/heading targets in {len(pages)} maintained pages", flush=True)


def compile_guides(work):
    counts = Counter()
    for page in sorted((ROOT / "docs/guides").glob("*.md")):
        for index, match in enumerate(FENCE.finditer(page.read_text()), 1):
            language, body = match[1].strip(), match[2]
            if language not in ("kotlin", "java"):
                continue
            label = f"{page.relative_to(ROOT)} block {index}"
            # Signature listings and the installation build fragment are references, not
            # complete application sources. Reject other incomplete examples for review.
            if language == "kotlin" and body.startswith(("fun RaygunClient(", "fun capture(", "repositories {")):
                print(f"REFERENCE ONLY: {label}", flush=True)
                continue
            if not body.startswith("import "):
                raise SystemExit(f"Unclassified code example needs explicit review: {label}")
            consumer = "ktor" if page.stem == "ktor" else "core"
            package = f"qualification.guides.{page.stem}.example{index}"
            extension = "kt" if language == "kotlin" else "java"
            name = f"Example{index}.{extension}" if language == "kotlin" else "LocalReporting.java"
            directory = work / consumer / language / package.replace(".", "/")
            directory.mkdir(parents=True, exist_ok=True)
            separator = ";" if language == "java" else ""
            (directory / name).write_text(f"package {package}{separator}\n\n{body}")
            counts[consumer] += 1
            print(f"COMPILE: {label} (package declaration added only)", flush=True)
    if not counts["core"] or not counts["ktor"]:
        raise SystemExit("Expected complete core and Ktor guide examples")
    for consumer, project in (("core", "consumer"), ("ktor", "ktor-consumer")):
        subprocess.run([
            str(ROOT / "gradlew"), "-p", str(ROOT / "qualification" / project),
            "--no-daemon", "--no-parallel", "--max-workers=1", "--console=plain",
            "-Pkotlin.compiler.execution.strategy=in-process",
            f"-PqualificationRepository={ROOT / 'build/qualification-repository'}",
            "-PmetadataMode=module", f"-PguideSources={work / consumer}",
            "clean", "classes", "verifyPublishedResolution",
        ], cwd=ROOT, check=True)
    print(f"PASS: compiled {sum(counts.values())} exact Kotlin/Java guide examples; no example functions executed", flush=True)


def main():
    check_links()
    work = ROOT / "build/documentation-qualification"
    work.parent.mkdir(exist_ok=True)
    lock = work.with_suffix(".lock")
    try:
        lock.mkdir()
    except FileExistsError:
        raise SystemExit(f"Documentation qualification is already running (or stale lock exists): {lock}")
    try:
        if work.exists():
            shutil.rmtree(work)
        compile_guides(work)
    finally:
        lock.rmdir()


if __name__ == "__main__":
    main()
