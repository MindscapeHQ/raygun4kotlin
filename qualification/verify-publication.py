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


def verify(artifact, pom_dependencies, api_dependencies, runtime_dependencies, source_names, required_class):
    group, version = "local.raygun.qualification", "0.0.0-local"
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
    require(dependencies == pom_dependencies, f"Unexpected {artifact} POM dependencies: {dependencies}")

    module = json.loads(Path(str(base) + ".module").read_text())
    for key, expected in (("group", group), ("module", artifact), ("version", version)):
        require(module["component"].get(key) == expected, f"Wrong module {key}")
    variants = {variant["name"]: variant for variant in module["variants"]}
    for name in ("apiElements", "runtimeElements"):
        require(variants[name]["attributes"].get("org.gradle.jvm.version") == 17,
                f"{name} must advertise JVM 17")
    for name, expected in (("apiElements", api_dependencies), ("runtimeElements", runtime_dependencies)):
        actual = {(d["group"], d["module"]): d["version"]["requires"]
                  for d in variants[name].get("dependencies", [])}
        require(actual == expected, f"Unexpected {artifact} {name} dependencies: {actual}")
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
        manifest = jar.read("META-INF/MANIFEST.MF").decode("utf-8")
        require("Implementation-Version: 0.1.0-prototype\r\n" in manifest,
                f"Missing candidate SDK version in {artifact} manifest")
        classes = [name for name in jar.namelist() if name.endswith(".class")]
        require(bool(classes), "Published JAR contains no classes")
        require(required_class in classes, f"Missing class: {required_class}")
        require(any(name.endswith(".kotlin_module") for name in jar.namelist()), "Missing Kotlin metadata")
        require(not any(name.startswith("com/google/gson/") for name in classes), "Gson must not be shaded")
        for name in classes:
            magic, minor, major = struct.unpack(">IHH", jar.read(name)[:8])
            require(magic == 0xCAFEBABE and major == 61, f"{name} is not JVM 17 bytecode: {major}")
    with ZipFile(str(base) + "-sources.jar") as jar:
        for name in source_names:
            require(name in jar.namelist(), f"Missing published source: {name}")
    print(f"PASS: POM/module dependencies, JVM 17 variants/bytecode, hashes, Kotlin metadata and sources: {directory}")


def main():
    stdlib = ("org.jetbrains.kotlin", "kotlin-stdlib")
    gson = ("com.google.code.gson", "gson")
    core = ("local.raygun.qualification", "raygun-kotlin-jvm")
    ktor = ("io.ktor", "ktor-server-core")
    coroutines = ("org.jetbrains.kotlinx", "kotlinx-coroutines-core")
    verify("raygun-kotlin-jvm",
           {stdlib: ("2.4.21", "compile"), gson: ("2.14.0", "runtime")},
           {stdlib: "2.4.21"}, {stdlib: "2.4.21", gson: "2.14.0"},
           [f"com/raygun/kotlin/{name}.kt" for name in
            ("RaygunClient", "Configuration", "Payload", "Spool", "ManualEvent", "Environment", "SdkIdentity")],
           "com/raygun/kotlin/RaygunClient.class")
    adapter_api = {core: "0.0.0-local", ktor: "3.6.2", stdlib: "2.4.21"}
    verify("raygun-kotlin-ktor",
           {core: ("0.0.0-local", "compile"), ("io.ktor", "ktor-server-core-jvm"): ("3.6.2", "compile"),
            stdlib: ("2.4.21", "compile"),
            ("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm"): ("1.11.0", "runtime")},
           adapter_api, {**adapter_api, coroutines: "1.11.0"},
           ["com/raygun/kotlin/ktor/RaygunKtorReporter.kt"],
           "com/raygun/kotlin/ktor/RaygunKtorReporter.class")


if __name__ == "__main__":
    main()
