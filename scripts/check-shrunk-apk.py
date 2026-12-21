#!/usr/bin/env python3
"""Checks that R8 left everything a release APK reaches by name.

The debug build and the unit tests do not run R8, so a lost keep rule shows up only as a
crash or a missing feature on a phone. This reads the APK's dex, manifest, layouts and
native libraries and fails when something looked up by name at run time is gone:

  - classes named in the manifest and in layout files, with the constructor Android calls
  - window.StremioNative: the bridge methods and their @JavascriptInterface annotation
  - JNI: a symbol for every native method, and the methods libraries register or call back
  - libtorrent4j enums, which are read with Class.getEnumConstants()
  - Media3's HLS and DASH source factories, and the player's ViewModel constructor

Usage: scripts/check-shrunk-apk.py [APK]
Needs ANDROID_HOME with Build Tools 36.0.0, and readelf.
"""
import os
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TOOLS = Path(os.environ.get("ANDROID_HOME", Path.home() / "Android/Sdk")) / "build-tools/36.0.0"
APP = "dev/veigapunk/stremapk/"
SWIG = "org/libtorrent4j/swig/"

BRIDGE = {"isNative()Z", "version()Ljava/lang/String;", "play(Ljava/lang/String;)V",
          "closePlayer()V", "openExternal(Ljava/lang/String;)V"}
# Class -> members that native code or reflection looks up, by name and signature.
MEMBERS = {
    APP + "player/PlayerViewModel": {"<init>(Landroid/app/Application;Landroidx/lifecycle/SavedStateHandle;)V"},
    "androidx/media3/exoplayer/hls/HlsMediaSource$Factory": {"<init>(Landroidx/media3/datasource/DataSource$Factory;)V"},
    "androidx/media3/exoplayer/dash/DashMediaSource$Factory": {"<init>(Landroidx/media3/datasource/DataSource$Factory;)V"},
    SWIG + "libtorrent_jni": {
        f"SwigDirector_alert_notify_callback_on_alert(L{SWIG}alert_notify_callback;)V",
        f"SwigDirector_list_files_listener_pred(L{SWIG}list_files_listener;Ljava/lang/String;)Z",
        f"SwigDirector_set_piece_hashes_listener_progress(L{SWIG}set_piece_hashes_listener;I)V",
    },
    SWIG + "alert_notify_callback": {"on_alert()V"},
    SWIG + "list_files_listener": {"pred(Ljava/lang/String;)Z"},
    SWIG + "set_piece_hashes_listener": {"progress(I)V"},
    "org/libtorrent4j/Priority": {"values()[Lorg/libtorrent4j/Priority;"},
    "org/libtorrent4j/alerts/AlertType": {"values()[Lorg/libtorrent4j/alerts/AlertType;"},
    # libandroidx.graphics.path registers all of these at once; one missing name fails the load.
    "androidx/graphics/path/ConicConverter": {"internalConicToQuadratics([FI[FFF)I"},
    "androidx/graphics/path/PathIteratorPreApi34Impl": {
        "createInternalPathIterator(Landroid/graphics/Path;IF)J", "destroyInternalPathIterator(J)V",
        "internalPathIteratorHasNext(J)Z", "internalPathIteratorNext(J[FI)I", "internalPathIteratorPeek(J)I",
        "internalPathIteratorRawSize(J)I", "internalPathIteratorSize(J)I"},
}


def run(*command):
    return subprocess.run([str(part) for part in command], check=True, capture_output=True,
                          text=True, errors="replace").stdout


def read_dex(path, methods, natives, annotated):
    """Adds the dex's methods, its native methods, and the bridge methods JavaScript may call."""
    owner = member = signature = noted = None
    for line in run(TOOLS / "dexdump", "-a", path).splitlines():
        if match := re.match(r"  Class descriptor  : 'L(.*);'", line):
            owner = match[1]
            methods.setdefault(owner, set())
        elif match := re.match(r"      name          : '(.*)'", line):
            member = match[1]
        elif match := re.match(r"      type          : '(\(.*)'", line):
            signature = member + match[1]
            methods[owner].add(signature)
        elif re.match(r"      access        : .*\bNATIVE\b", line):
            natives.setdefault(owner, set()).add(member)
        elif match := re.match(r"Annotations on method #\d+ '(.*)'", line):
            noted = match[1]
        elif "VISIBILITY_RUNTIME Landroid/webkit/JavascriptInterface;" in line:
            annotated.add(noted)


def jni_name(text):
    return "".join({"_": "_1", "/": "_"}.get(char, char) for char in text)


def main():
    default = ROOT / "android/app/build/outputs/apk/release"
    apk = Path(sys.argv[1]) if len(sys.argv) > 1 else next(iter(sorted(default.glob("*.apk"))), None)
    if apk is None or not apk.is_file():
        sys.exit("No release APK; build one or pass its path")
    methods, natives, annotated, problems = {}, {}, set(), []

    def need(owner, member, why):
        if owner not in methods:
            problems.append(f"{why}: class {owner} is gone")
        elif member not in methods[owner]:
            problems.append(f"{why}: {owner}.{member} is gone")

    with zipfile.ZipFile(apk) as archive, tempfile.TemporaryDirectory() as temp:
        names = archive.namelist()
        for name in names:
            if re.fullmatch(r"classes\d*\.dex", name):
                read_dex(archive.extract(name, temp), methods, natives, annotated)

        def tree(name):
            return run(TOOLS / "aapt2", "dump", "xmltree", "--file", name, apk)

        elements = re.split(r"\n\s*E: ", tree("AndroidManifest.xml"))
        # App Startup's initializers are metadata whose value is "androidx.startup".
        classes = [part for part in elements if re.match(r"(application|activity|service|receiver|provider) ", part)
                   or (part.startswith("meta-data ") and '"androidx.startup"' in part)]
        manifest = {found for part in classes for found in re.findall(
            r':(?:name|appComponentFactory)\(0x\w+\)="([\w.$]+)"', part)}
        for name in sorted(manifest):
            need(name.replace(".", "/"), "<init>()V", "manifest")
        layouts = {view for name in names if name.startswith("res/") and name.endswith(".xml")
                   for view in re.findall(r"E: ((?:\w+\.)+\w+)", tree(name))}
        for view in sorted(layouts):
            need(view.replace(".", "/"), "<init>(Landroid/content/Context;Landroid/util/AttributeSet;)V", "layout")

        for member in sorted(BRIDGE):
            need(APP + "bridge/NativeBridge", member, "JavaScript bridge")
            if member.split("(")[0] not in annotated:
                problems.append(f"JavaScript bridge: {member} lost @JavascriptInterface")
        for owner, wanted in MEMBERS.items():
            for member in sorted(wanted):
                need(owner, member, "looked up by name")

        libraries = [name for name in names if name.endswith("/libtorrent4j.so")]
        for name in libraries:
            symbols = set(re.findall(r"\bJava_\w+", run("readelf", "-W", "--dyn-syms", archive.extract(name, temp))))
            for owner, members in natives.items():
                if owner.startswith("org/libtorrent4j/"):
                    problems += [f"{name}: no symbol for {owner}.{member}" for member in sorted(members)
                                 if f"Java_{jni_name(owner)}_{jni_name(member)}" not in symbols]
    if len(manifest) < 5 or not layouts or len(libraries) != 3 or not natives:
        problems.append(f"Nothing to check: {len(manifest)} components, {len(layouts)} layout classes, "
                        f"{len(libraries)} libraries, {len(natives)} classes with native methods")
    if problems:
        sys.exit("\n".join(problems))
    print(f"{apk.name}: {len(methods)} classes; {len(manifest)} components, {len(layouts)} layout classes, "
          f"{len(BRIDGE)} bridge methods, {sum(map(len, natives.values()))} native methods and "
          f"{sum(map(len, MEMBERS.values()))} by-name members present")


if __name__ == "__main__":
    main()
