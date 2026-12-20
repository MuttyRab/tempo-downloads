#!/usr/bin/env python3
"""Restore the pinned local Android build tools from official, checksum-verified archives.

Requires Python 3 and Java 21 (including compiler modules). The SDK/JDK stay next
to this project. Standard Android Studio SDKs and system Gradle also work.
"""
import hashlib
import json
import os
from pathlib import Path
import shutil
import stat
import urllib.request
import zipfile

project = Path(__file__).resolve().parents[1]
toolchain = project.parent / "toolchain"
downloads = toolchain / "downloads"
downloads.mkdir(parents=True, exist_ok=True)

for item in json.loads((project / "scripts/toolchain-manifest.json").read_text()):
    if (toolchain / item["installed"]).exists():
        continue
    archive = downloads / item["name"]
    if not archive.exists():
        urllib.request.urlretrieve(item["url"], archive)
    digest = hashlib.sha256()
    with archive.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    if digest.hexdigest() != item["sha256"]:
        raise RuntimeError("Archive checksum mismatch: " + item["name"])
    destination = toolchain / item["destination"]
    destination.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(archive) as source:
        for entry in source.infolist():
            path = destination / entry.filename
            if not path.resolve().is_relative_to(destination.resolve()):
                raise RuntimeError("Invalid archive entry")
            mode = entry.external_attr >> 16
            if stat.S_ISLNK(mode):
                path.parent.mkdir(parents=True, exist_ok=True)
                path.symlink_to(source.read(entry).decode())
            else:
                source.extract(entry, destination)
                if mode and path.exists():
                    path.chmod(mode & 0o777)
    unpacked = toolchain / "android-sdk/build-tools/android-15"
    if unpacked.exists():
        unpacked.rename(toolchain / "android-sdk/build-tools/35.0.0")

jdk = toolchain / "jdk"
if not (jdk / "bin/java").exists():
    java = shutil.which("java")
    if not java:
        raise RuntimeError("Install Java 21 before restoring the build tools")
    shutil.copytree(Path(java).resolve().parents[1], jdk, dirs_exist_ok=True, symlinks=False)
launchers = {
    "javac": ("jdk.compiler", "com.sun.tools.javac.Main"),
    "jar": ("jdk.jartool", "sun.tools.jar.Main"),
    "javadoc": ("jdk.javadoc", "jdk.javadoc.internal.tool.Main"),
    "javap": ("jdk.jdeps", "com.sun.tools.javap.Main"),
    "jlink": ("jdk.jlink", "jdk.tools.jlink.internal.Main"),
    "jmod": ("jdk.jlink", "jdk.tools.jmod.Main"),
}
for name, (module, entry) in launchers.items():
    path = jdk / "bin" / name
    if not path.exists():
        path.write_text('#!/bin/sh\nexec "$(dirname "$0")/java" -m ' + module + '/' + entry + ' "$@"\n')
        path.chmod(0o755)

sdk = toolchain / "android-sdk"
licenses = sdk / "licenses"
licenses.mkdir(exist_ok=True)
license_path = licenses / "android-sdk-license"
if not license_path.exists():
    license_path.write_text("8933bad161af4178b1185d1a37fbf41ea5269c55\nd56f5187479451eabf01fb78af6dfcb131a6481e\n24333f8a63b6825ea9c5514f83c2829b004d1fee\n")
(project / "local.properties").write_text("sdk.dir=" + str(sdk) + "\n")
(toolchain / "gradle-8.14.3/bin/gradle").chmod(0o755)
print("Pinned Gradle 8.14.3 and Android SDK/build tools 35 are ready.")
