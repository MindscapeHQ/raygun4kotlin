#!/usr/bin/env python3
"""Inspect only the generated Maven repository, using the Python standard library."""

import hashlib
import json
from pathlib import Path
import struct
import sys
import xml.etree.ElementTree as ET
from zipfile import ZipFile


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def main():
    group, artifact, version = "local.raygun.qualification", "raygun-kotlin-jvm", "0.0.0-local"
    directory = Path(sys.argv[1]) / group.replace(".", "/") / artifact / version
    base = directory / f"{artifact}-{version}"
    pom = ET.parse(str(base) + ".pom").getroot()
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    for key, expected in (("groupId", group), ("artifactId", artifact), ("version", version)):
        require(pom.findtext(f"m:{key}", namespaces=ns) == expected, f"Wrong POM {key}")
    dependencies = {
        (dep.findtext("m:groupId", namespaces=ns), dep.findtext("m:artifactId", namespaces=ns)):
        (dep.findtext("m:version", namespaces=ns), dep.findtext("m:scope", namespaces=ns))
        for dep in pom.findall("m:dependencies/m:dependency", ns)
    }
    require(dependencies.get(("com.google.code.gson", "gson")) == ("2.14.0", "runtime"),
            "POM must expose Gson 2.14.0 at runtime only")
    require(dependencies.get(("org.jetbrains.kotlin", "kotlin-stdlib"), (None,))[0] == "2.4.21",
            "POM must declare Kotlin stdlib 2.4.21")
    require(len(dependencies) == 2, f"Unexpected POM dependencies: {dependencies}")

    module = json.loads(Path(str(base) + ".module").read_text())
    for key, expected in (("group", group), ("module", artifact), ("version", version)):
        require(module["component"].get(key) == expected, f"Wrong module {key}")
    variants = {variant["name"]: variant for variant in module["variants"]}
    for name in ("apiElements", "runtimeElements"):
        require(variants[name]["attributes"].get("org.gradle.jvm.version") == 17,
                f"{name} must advertise JVM 17")
    runtime_dependencies = {(d["group"], d["module"]): d["version"]["requires"]
                            for d in variants["runtimeElements"].get("dependencies", [])}
    require(runtime_dependencies == {("com.google.code.gson", "gson"): "2.14.0",
                                     ("org.jetbrains.kotlin", "kotlin-stdlib"): "2.4.21"},
            f"Unexpected module runtime dependencies: {runtime_dependencies}")
    require(not any(d["group"] == "com.google.code.gson"
                    for d in variants["apiElements"].get("dependencies", [])),
            "Gson must not leak into the module API variant")
    require(variants["sourcesElements"]["attributes"].get("org.gradle.docstype") == "sources",
            "Missing published sources variant")
    for variant in variants.values():
        for entry in variant.get("files", []):
            data = (directory / entry["url"]).read_bytes()
            require(len(data) == entry["size"], f"Wrong size: {entry['url']}")
            for algorithm in ("sha512", "sha256", "sha1", "md5"):
                if algorithm in entry:
                    require(hashlib.new(algorithm, data).hexdigest() == entry[algorithm],
                            f"Wrong {algorithm}: {entry['url']}")

    with ZipFile(str(base) + ".jar") as jar:
        classes = [name for name in jar.namelist() if name.endswith(".class")]
        require(bool(classes), "Published JAR contains no classes")
        require("com/raygun/kotlin/RaygunClient.class" in classes, "Missing client class")
        require(any(name.endswith(".kotlin_module") for name in jar.namelist()), "Missing Kotlin metadata")
        require(not any(name.startswith("com/google/gson/") for name in classes), "Gson must not be shaded")
        for name in classes:
            magic, minor, major = struct.unpack(">IHH", jar.read(name)[:8])
            require(magic == 0xCAFEBABE and major == 61, f"{name} is not JVM 17 bytecode: {major}")
    with ZipFile(str(base) + "-sources.jar") as jar:
        for name in ("RaygunClient.kt", "Configuration.kt", "Payload.kt", "Spool.kt"):
            require(f"com/raygun/kotlin/{name}" in jar.namelist(), f"Missing published source: {name}")
    print(f"PASS: POM/module dependencies, JVM 17 variants/bytecode, hashes, Kotlin metadata and sources: {directory}")


if __name__ == "__main__":
    main()
