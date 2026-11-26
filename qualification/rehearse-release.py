#!/usr/bin/env python3
"""Run serialized, credential-free local qualification and retain revisioned evidence."""

import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
from urllib.parse import unquote, urlsplit
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
FLAGS = ["--no-daemon", "--no-parallel", "--max-workers=1", "--no-build-cache", "--console=plain",
         "-Pkotlin.compiler.execution.strategy=in-process"]
RUNTIMES = (17, 21, 25)


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT).decode().strip()


def hashes(directory, pattern):
    return {str(path.relative_to(directory)): hashlib.sha256(path.read_bytes()).hexdigest()
            for path in sorted(directory.glob(pattern)) if path.is_file()}


def worktree():
    diff = subprocess.check_output(["git", "diff", "HEAD", "--binary"], cwd=ROOT)
    untracked = subprocess.check_output(["git", "ls-files", "--others", "--exclude-standard", "-z"], cwd=ROOT)
    return {
        "revision": git("rev-parse", "HEAD"), "status": git("status", "--porcelain=v1"),
        "diffSha256": hashlib.sha256(diff).hexdigest(),
        "untrackedSha256": {name: hashlib.sha256((ROOT / name).read_bytes()).hexdigest()
                            for name in untracked.decode().split("\0") if name},
    }


def verify_runtime(log, runtime):
    match = re.search(r"^Consumer runtime: (\d+)[^;]*; SDK origin: (.+)$", log, re.MULTILINE)
    if not match or int(match[1]) != runtime:
        raise RuntimeError(f"Consumer did not execute on JDK {runtime}")
    artifact = Path(unquote(urlsplit(match[2]).path)).resolve()
    expected = ROOT / "build/qualification-repository/local/raygun/qualification/raygun-kotlin-jvm/0.0.0-local/raygun-kotlin-jvm-0.0.0-local.jar"
    if artifact != expected:
        raise RuntimeError(f"Consumer loaded the wrong SDK artifact: {artifact}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify-wrapper-only", action="store_true", help="Verify the pinned bootstrap JAR without executing Gradle")
    parser.add_argument("--allow-dirty", action="store_true", help="Development only; result is explicitly LOCAL_PASS_DIRTY")
    parser.add_argument("--baseline-sdk-jar", type=Path, help="Earlier core JAR for unchanged-bytecode upgrade verification")
    args = parser.parse_args()
    # Check before the first wrapper execution, including CI's initial-baseline build.
    # https://services.gradle.org/distributions/gradle-9.9.2-wrapper.jar.sha256
    wrapper_sha256 = hashlib.sha256((ROOT / "gradle/wrapper/gradle-wrapper.jar").read_bytes()).hexdigest()
    if wrapper_sha256 != "621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8":
        parser.error("Wrapper JAR does not match the pinned official checksum; do not execute it")
    print(f"PASS wrapper JAR: {wrapper_sha256}", flush=True)
    if args.verify_wrapper_only:
        return
    before = worktree()
    if before["status"] and not args.allow_dirty:
        parser.error("Commit the candidate first, or explicitly use --allow-dirty for development qualification")
    baseline = args.baseline_sdk_jar.resolve() if args.baseline_sdk_jar else None
    if baseline is not None and not baseline.is_file():
        parser.error("--baseline-sdk-jar must name an existing earlier SDK JAR")

    started = datetime.now(timezone.utc)
    parent = ROOT / "build/release-rehearsal"
    parent.mkdir(parents=True, exist_ok=True)
    lock = parent.with_suffix(".lock")
    try:
        lock.mkdir()
    except FileExistsError:
        parser.error(f"Another rehearsal is running (or stale lock exists): {lock}")
    output = parent / f"{started.strftime('%Y%m%dT%H%M%S%fZ')}-{before['revision'][:12]}"
    output.mkdir()
    manifest = {
        "result": "INCOMPLETE", "startedAt": started.isoformat(), "candidate": before,
        "platform": platform.platform(), "python": sys.version, "steps": [], "tests": {},
        "wrapperJarSha256": wrapper_sha256,
        "binaryUpgrade": "NOT_RUN: supply --baseline-sdk-jar",
        "externalGates": ["Raygun acceptance/routing/grouping NOT_RUN", "License/ownership/coordinates require owner decisions",
                          "No push, tag, signing, external publication, or release performed"],
    }

    def execute(name, command):
        log = output / f"{len(manifest['steps']) + 1:02d}-{name}.log"
        step = {"name": name, "command": [str(part) for part in command], "log": log.name,
                "startedAt": datetime.now(timezone.utc).isoformat(), "exitCode": None}
        manifest["steps"].append(step)
        print(f"RUN {name}: {' '.join(step['command'])}", flush=True)
        with log.open("w") as stream:
            result = subprocess.run(step["command"], cwd=ROOT, stdout=stream, stderr=subprocess.STDOUT, timeout=900)
        step["exitCode"] = result.returncode
        step["finishedAt"] = datetime.now(timezone.utc).isoformat()
        text = log.read_text()
        if result.returncode:
            print("\n".join(text.splitlines()[-60:]), flush=True)
            raise RuntimeError(f"{name} failed with exit {result.returncode}; see {log}")
        print(f"PASS {name}", flush=True)
        return text

    def gradle(project, *arguments):
        return [ROOT / "gradlew", "-p", ROOT / project, *FLAGS, *arguments]

    try:
        execute("toolchain", [ROOT / "gradlew", "--version"])
        test_projects = {
            "core": ("", ":test", 53), "ktor": ("integrations/ktor", ":integrations:ktor:test", 5),
            "ktor-sample": ("samples/ktor-server", ":samples:ktor-server:test", 2),
            "jdk-server-sample": ("samples/server", ":samples:server:test", 2),
        }
        for runtime in RUNTIMES:
            log = execute(f"tests-jdk{runtime}", gradle(".", f"-PtestJava={runtime}",
                *[entry[1] for entry in test_projects.values()], "--rerun-tasks"))
            manifest["tests"][str(runtime)] = {}
            for name, (project, task, minimum) in test_projects.items():
                if f"Test runtime for {task}: {runtime}." not in log:
                    raise RuntimeError(f"Missing actual JDK {runtime} test provenance for {task}")
                source = ROOT / project / "build/test-results/test"
                files = sorted(source.glob("TEST-*.xml"))
                totals = {key: sum(int(ET.parse(path).getroot().get(key, 0)) for path in files)
                          for key in ("tests", "failures", "errors", "skipped")}
                if totals["tests"] < minimum or any(totals[key] for key in ("failures", "errors", "skipped")):
                    raise RuntimeError(f"Incomplete or failing {name}/JDK {runtime} tests: {totals}")
                manifest["tests"][str(runtime)][name] = totals
                destination = output / f"tests-jdk{runtime}" / name
                destination.mkdir(parents=True)
                for path in files:
                    shutil.copy2(path, destination)

        execute("artifacts", [ROOT / "qualification/qualify-local-artifact.sh"])
        repository = ROOT / "build/qualification-repository"
        manifest["artifactSha256"] = hashes(repository, "**/*")

        execute("runtime-dependencies", gradle(".", ":runtimeDependencyInventory",
                ":integrations:ktor:runtimeDependencyInventory"))
        inventories = output / "runtime-inventories"
        inventories.mkdir()
        for name, project in (("core", ""), ("ktor", "integrations/ktor")):
            source = ROOT / project / "build/reports/dependencies/runtime-inventory.json"
            shutil.copy2(source, inventories / f"{name}.json")
        manifest["runtimeInventorySha256"] = hashes(inventories, "*.json")

        for compiler in ("2.4.21", "2.3.21"):
            for project in ("consumer", "ktor-consumer"):
                for mode in ("module", "pom"):
                    label = f"{project}-kotlin{compiler}-{mode}"
                    arguments = [f"-PqualificationRepository={repository}", f"-PmetadataMode={mode}",
                                 f"-PconsumerKotlin={compiler}"]
                    log = execute(f"{label}-jdk17", gradle(f"qualification/{project}", *arguments,
                                  "-PrunJava=17", "clean", "run"))
                    verify_runtime(log, 17)
                    classes = ROOT / "qualification" / project / "build/classes"
                    compiled = hashes(classes, "**/*.class")
                    if not compiled:
                        raise RuntimeError(f"No consumer bytecode for {label}")
                    for runtime in RUNTIMES[1:]:
                        log = execute(f"{label}-jdk{runtime}", gradle(f"qualification/{project}", *arguments,
                                      f"-PrunJava={runtime}", "run", "-x", "compileKotlin", "-x", "compileJava"))
                        verify_runtime(log, runtime)
                        if hashes(classes, "**/*.class") != compiled:
                            raise RuntimeError(f"Consumer bytecode changed during runtime-only switch: {label}/JDK {runtime}")
                    (output / f"{label}-class-hashes.json").write_text(json.dumps(compiled, indent=2) + "\n")

        execute("documentation", [sys.executable, ROOT / "qualification/check-documentation.py"])
        for runtime in RUNTIMES:
            log = execute(f"wire-fixtures-jdk{runtime}", gradle("qualification/backend", f"-PrunJava={runtime}",
                          "clean", "run", "--args=--include-default-handler"))
            verify_runtime(log, runtime)
            results = ROOT / "qualification/backend/build/backend-results"
            observed = json.loads((results / "manifest.json").read_text())
            if observed["localResult"] != "PASS" or len(observed["fixtures"]) != 13:
                raise RuntimeError("Independent loopback fixtures did not complete")
            if any(row["backendAcceptance"] != "NOT_RUN" or row["backendGroup"] != "UNKNOWN"
                   for row in observed["fixtures"]):
                raise RuntimeError("Local qualification must not claim real backend evidence")
            shutil.copytree(results, output / f"wire-fixtures-jdk{runtime}")

        for mode in ("", "--uncaught", "--replay-demo"):
            arguments = [f"--args={mode}"] if mode else []
            execute(f"cli-{mode.lstrip('-') or 'manual'}", gradle(".", ":samples:cli:run", *arguments))
        execute("desktop-headless", gradle(".", ":samples:desktop:run", f"--args=--verify {output / 'desktop-renders'}"))
        if baseline:
            execute("binary-upgrade", [ROOT / "qualification/qualify-binary-upgrade.sh", baseline])
            shutil.copytree(ROOT / "build/binary-upgrade-qualification", output / "binary-upgrade")
            manifest["binaryUpgrade"] = "PASS: one supplied snapshot transition, not a general ABI guarantee"

        if hashes(repository, "**/*") != manifest["artifactSha256"]:
            raise RuntimeError("Published local artifacts changed during qualification")
        if worktree() != before:
            raise RuntimeError("Candidate source/revision changed during qualification; rerun the new candidate")
        manifest["result"] = "LOCAL_PASS_DIRTY" if before["status"] else "LOCAL_PASS"
    except BaseException as failure:
        manifest["result"] = "FAIL"
        manifest["failure"] = f"{type(failure).__name__}: {failure}"
        raise
    finally:
        manifest["finishedAt"] = datetime.now(timezone.utc).isoformat()
        (output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
        lock.rmdir()
        print(f"{manifest['result']}: {output / 'manifest.json'}", flush=True)
    print("Local rehearsal only. Real Raygun, legal/support decisions and publication remain separate gates.")


if __name__ == "__main__":
    main()
