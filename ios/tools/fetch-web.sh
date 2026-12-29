#!/usr/bin/env bash
# Puts the web interface and the licence texts of the released Android app into ios/build/bundle:
# both apps show the very same build of web/overlay on the pinned Stremio Web and core.
# Usage: tools/fetch-web.sh [APK]   (default: the released one, from the `downloads` branch)
set -euo pipefail
cd "$(dirname "$0")/.."
version=0.5.1
sha=65e9f662e34dba31a460085be606b6db4055f5dbfede325a6b6774c61169b7a2
mkdir -p build
apk=${1:-build/Stremapk-$version.apk}
[[ -f $apk ]] || curl -fsSL --retry 3 -o "$apk" "https://raw.githubusercontent.com/VeigaPunk/stremapk/downloads/Stremapk-$version.apk"
[[ $(shasum -a 256 "$apk" | cut -d' ' -f1) == "$sha" ]] || { echo "error: $apk is not the released $version" >&2; exit 1; }
rm -rf build/bundle build/apk && mkdir -p build/bundle build/apk
unzip -q "$apk" 'assets/web/*' 'assets/licenses/*' -d build/apk
mv build/apk/assets/web build/apk/assets/licenses build/bundle/
rm -r build/apk
cp ../android/app/src/main/res/font/jetbrains_mono_nl_regular.ttf build/bundle/web/fonts/JetBrainsMonoNLNerdFontMono-Regular.ttf
cp ../android/app/src/main/res/font/jetbrains_mono_nl_bold.ttf build/bundle/web/fonts/JetBrainsMonoNLNerdFontMono-Bold.ttf
cp Licenses/* build/bundle/licenses/
python3 - <<'P'
import json, pathlib, sys
bundle = pathlib.Path("build/bundle")
changed = 0
for path in [bundle / "web/manifest.json", *bundle.glob("web/*/scripts/main.js")]:
    text = path.read_text("utf-8")
    new = text.replace("nofficial Android port of Stremio Web", "nofficial iPhone port of Stremio Web")
    changed += new != text
    path.write_text(new, "utf-8")
if changed != 2:
    sys.exit("error: the interface no longer says what this script changes")
licenses = bundle / "licenses"
index = json.loads((licenses / "index.json").read_text("utf-8"))
gone = {"gradle-inventory.txt", "libtorrent4j-MIT.txt"}
for name in gone:
    (licenses / name).unlink()
index = [entry for entry in index if entry["file"] not in gone]
for entry in index:
    if entry["file"] == "Apache-2.0.txt":
        entry["component"] = "Parts of the web interface and the core"
index[1:1] = [
    {"file": "iPhone-NOTICE.txt", "title": "What the iPhone app is made of", "component": "libVLC, libtorrent and Boost, with their sources"},
    {"file": "VLC-LGPL-2.1.txt", "title": "GNU Lesser General Public License 2.1", "component": "MobileVLCKit and libVLC, the video player"},
    {"file": "Boost-1.0.txt", "title": "Boost Software License 1.0", "component": "Boost, used by libtorrent"},
]
(licenses / "index.json").write_text(json.dumps(index, ensure_ascii=False, indent=1), "utf-8")
P
echo "bundle: $(du -sh build/bundle | cut -f1)"
