#!/usr/bin/env bash
# Run only after coordinating exclusive Gradle access with other work in this checkout.
set -euo pipefail

root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
repo="$root/build/qualification-repository"
mkdir -p "$root/build"
lock="$root/build/local-artifact-qualification.lock"
if ! mkdir "$lock" 2>/dev/null; then
    echo "Qualification is already running (or a stale lock exists): $lock" >&2
    exit 1
fi
trap 'rmdir "$lock"' EXIT

command -v python3 >/dev/null
flags=(--no-daemon --no-parallel --max-workers=1 --no-build-cache --console=plain
    -Pkotlin.compiler.execution.strategy=in-process)

# Only this dedicated, generated Maven repository is replaced. Never touch ~/.m2.
rm -rf -- "$repo"
"$root/gradlew" -p "$root" "${flags[@]}" --rerun-tasks \
    :publishLocalQualificationPublicationToLocalQualificationRepository \
    :integrations:ktor:publishLocalQualificationPublicationToLocalQualificationRepository
python3 "$root/qualification/verify-publication.py" "$repo"

# Standalone settings: no includeBuild, project dependency, SDK source set, or mavenLocal.
# Clean each pass so both metadata modes really compile and execute both callers.
for consumer in consumer ktor-consumer; do
    for mode in module pom; do
        echo "=== Isolated $consumer: $mode metadata ==="
        "$root/gradlew" -p "$root/qualification/$consumer" "${flags[@]}" \
            --project-cache-dir "$root/build/qualification-$consumer-cache/$mode" \
            --refresh-dependencies -PqualificationRepository="$repo" -PmetadataMode="$mode" \
            clean run
    done
done
echo "PASS: core/adapter local publication and four isolated artifact-consumption passes"
