#!/usr/bin/env bash
# Build and execute an unsigned local macOS image; native-window checks are opt-in.
set -euo pipefail

if [[ $# -gt 1 ]] || [[ $# -eq 1 && "$1" != --native-window ]]; then
    echo "Usage: $0 [--native-window]" >&2
    exit 2
fi
native_window="${1:-}"
if [[ -n "$native_window" && -n "${RAYGUN_API_KEY+x}" ]]; then
    echo "Unset RAYGUN_API_KEY before native-window qualification." >&2
    exit 2
fi
[[ "$(uname -s)" == Darwin ]] || { echo "This qualification targets macOS only." >&2; exit 1; }
root="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
jdk="${JDK17_HOME:-$(/usr/libexec/java_home -v 17)}"
work="$root/build/desktop-image-qualification"
install="$root/samples/desktop/build/install/desktop"
mkdir -p "$root/build"
lock="$root/build/desktop-image-qualification.lock"
mkdir "$lock" || { echo "Desktop image qualification is already running: $lock" >&2; exit 1; }
trap 'rmdir "$lock"' EXIT
command -v python3 >/dev/null
"$jdk/bin/java" -version

"$root/gradlew" -p "$root" --no-daemon --no-parallel --max-workers=1 --console=plain \
    -Pkotlin.compiler.execution.strategy=in-process :samples:desktop:installDist :testClasses

# Replace only this runner's generated output. No system installation, signing or publishing.
rm -rf -- "$work"
mkdir -p "$work"
modules="$("$jdk/bin/jdeps" --multi-release 17 --ignore-missing-deps --print-module-deps \
    --class-path "$install/lib/*" "$install/lib/desktop.jar")"
# EC is a TLS security provider discovered by services, not ordinary bytecode references.
modules="$modules,jdk.crypto.ec"
printf '%s\n' "$modules" > "$work/requested-modules.txt"
"$jdk/bin/jlink" --add-modules "$modules" --strip-debug --no-header-files --no-man-pages \
    --output "$work/runtime"
"$jdk/bin/jpackage" --type app-image --name RaygunKotlinSample --app-version 1.0.0 \
    --vendor Raygun --input "$install/lib" --main-jar desktop.jar \
    --main-class com.raygun.samples.desktop.MainKt --runtime-image "$work/runtime" \
    --mac-package-identifier com.raygun.kotlin.sample --dest "$work/image"
app="$work/image/RaygunKotlinSample.app"
"$app/Contents/runtime/Contents/Home/bin/java" --list-modules > "$work/bundled-modules.txt"
python3 - "$app/Contents/MacOS/RaygunKotlinSample" "$work" "$native_window" <<'PY'
import pathlib
import subprocess
import sys

launcher, output = sys.argv[1], pathlib.Path(sys.argv[2])
modules = {line.split('@')[0] for line in (output / 'bundled-modules.txt').read_text().splitlines()}
required = {'java.desktop', 'java.net.http', 'jdk.httpserver', 'jdk.crypto.ec'}
assert required <= modules, f'Missing bundled modules: {required - modules}'
result = subprocess.run([launcher, '--verify', str(output / 'screenshots')],
                        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=30)
(output / 'launcher-verification.log').write_text(result.stdout)
print(result.stdout, end='')
assert result.returncode == 0, f'Packaged launcher exited {result.returncode}'
assert 'Offscreen actions verified: handled admission ACCEPTED; two local requests; four PNG states.' in result.stdout
assert 'Flush completed=true; local ingestion requests=2 (dummy acceptance only).' in result.stdout
for state in ('ready', 'handled', 'background', 'flushed'):
    assert (output / 'screenshots' / f'desktop-{state}.png').is_file(), state
print('PASS: bundled macOS launcher, required modules, two local reports and offscreen Swing actions')
if sys.argv[3] == '--native-window':
    native = subprocess.run([launcher, '--verify-window-child', str(output / 'native-window')],
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=30)
    (output / 'native-window-verification.log').write_text(native.stdout)
    print(native.stdout, end='')
    assert native.returncode == 0 and 'NATIVE_WINDOW_VERIFIED' in native.stdout, native.returncode
    for state in ('ready', 'actions', 'closing'):
        assert (output / 'native-window' / f'desktop-window-{state}.png').is_file(), state
    print('PASS: actual packaged native launcher, shown window lifecycle and natural process exit')
PY
"$jdk/bin/java" -cp "$root/build/classes/kotlin/test:$app/Contents/app/*" \
    com.raygun.kotlin.TlsProcessFixture --verify-runtime \
    "$app/Contents/runtime/Contents/Home/bin/java" "$work/tls" | tee "$work/tls-verification.log"

# Negative control: an SDK cannot report its own missing HTTP module at class linkage.
without_http="$(printf '%s' "$modules" | sed 's/,java.net.http//;s/java.net.http,//')"
"$jdk/bin/jlink" --add-modules "$without_http" --strip-debug --no-header-files --no-man-pages \
    --output "$work/missing-http-runtime"
python3 - "$work/missing-http-runtime/bin/java" "$root/build/classes/kotlin/test:$app/Contents/app/*" "$work" <<'PY'
import pathlib
import subprocess
import sys

java, classpath, output = sys.argv[1], sys.argv[2], pathlib.Path(sys.argv[3])
result = subprocess.run([java, '-cp', classpath, 'com.raygun.kotlin.TlsProcessFixture',
                         'https://127.0.0.1:1/entries', 'false'],
                        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=15)
(output / 'missing-http-negative-control.log').write_text(result.stdout)
assert result.returncode != 0 and 'NoClassDefFoundError: java/net/http/' in result.stdout, result.stdout
print('PASS: missing java.net.http fails at linkage instead of falsely claiming capture support')
PY
rm -rf -- "$work/runtime"
rm -rf -- "$work/missing-http-runtime"
echo "Unsigned local application image: $app"
echo "Evidence: $work"
