#!/usr/bin/env bash
# Compile against an actual earlier JAR; run unchanged consumers with the local replacement.
set -euo pipefail
if [[ $# -ne 1 ]]; then
    echo "Usage: $0 <earlier-sdk.jar> (publish the replacement locally first)" >&2
    exit 2
fi
root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
repo="$root/build/qualification-repository"
replacement="$repo/local/raygun/qualification/raygun-kotlin-jvm/0.0.0-local/raygun-kotlin-jvm-0.0.0-local.jar"
[[ -f "$1" && -f "$replacement" ]] || { echo "Baseline and locally published replacement JARs are required." >&2; exit 2; }
work="$root/build/binary-upgrade-qualification"
mkdir -p "$root/build"
lock="$root/build/binary-upgrade-qualification.lock"
mkdir "$lock" || { echo "Binary upgrade qualification is already running." >&2; exit 1; }
trap 'rmdir "$lock"' EXIT
mkdir -p "$work"
# Snapshot the supplied baseline without modifying it or a packaged application.
cp "$1" "$work/baseline.jar"
python3 - "$work/baseline.jar" "$replacement" "$work/artifacts.json" <<'PY'
import hashlib, json, pathlib, sys
files = [pathlib.Path(p) for p in sys.argv[1:3]]
digests = [hashlib.sha256(p.read_bytes()).hexdigest() for p in files]
assert digests[0] != digests[1], 'Baseline and replacement must be different artifacts'
pathlib.Path(sys.argv[3]).write_text(json.dumps(dict(zip(('baseline', 'replacement'),
    ({'path': str(p), 'sha256': digest} for p, digest in zip(files, digests)))), indent=2) + '\n')
PY
flags=(--no-daemon --no-parallel --max-workers=1 --no-build-cache --console=plain
    -Pkotlin.compiler.execution.strategy=in-process
    -PqualificationRepository="$repo" -PmetadataMode=module -PbaselineSdkJar="$work/baseline.jar")
"$root/gradlew" -p "$root/qualification/consumer" "${flags[@]}" clean classes > "$work/compile.log" 2>&1
python3 - "$root/qualification/consumer/build/classes" "$work/consumer-hashes.json" <<'PY'
import hashlib, json, pathlib, sys
root = pathlib.Path(sys.argv[1])
hashes = {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
          for p in sorted(root.rglob('*.class'))}
assert 'java/main/qualification/JavaCaller.class' in hashes
assert 'kotlin/main/qualification/ConsumerKt.class' in hashes
pathlib.Path(sys.argv[2]).write_text(json.dumps(hashes, indent=2) + '\n')
PY
for runtime in 17 21 25; do
    "$root/gradlew" -p "$root/qualification/consumer" "${flags[@]}" -PrunJava="$runtime" \
        run -x compileKotlin -x compileJava > "$work/runtime-$runtime.log" 2>&1
    python3 - "$root/qualification/consumer/build/classes" "$work/consumer-hashes.json" \
        "$runtime" "$work/runtime-$runtime.log" "$replacement" <<'PY'
import hashlib, json, pathlib, re, sys, urllib.parse
root = pathlib.Path(sys.argv[1])
actual = {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
          for p in sorted(root.rglob('*.class'))}
assert actual == json.loads(pathlib.Path(sys.argv[2]).read_text()), 'Consumer bytecode changed'
log = pathlib.Path(sys.argv[4]).read_text()
match = re.search(r'^Consumer runtime: (\d+)[^;]*; SDK origin: (.+)$', log, re.MULTILINE)
assert match and match[1] == sys.argv[3], 'Wrong consumer runtime'
origin = pathlib.Path(urllib.parse.unquote(urllib.parse.urlparse(match[2]).path)).resolve()
assert origin == pathlib.Path(sys.argv[5]).resolve(), 'Wrong loaded SDK artifact'
PY
    echo "PASS: unchanged baseline-compiled Kotlin/Java consumers on replacement SDK, JDK $runtime"
done
echo "Evidence: $work (one local snapshot upgrade, not a general ABI guarantee)"
