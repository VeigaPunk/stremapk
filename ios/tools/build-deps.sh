#!/usr/bin/env bash
# Fetches MobileVLCKit and builds libtorrent for iPhones and the simulator into ios/build/deps. Needs a Mac with
# Xcode, cmake and ninja. Does nothing when build/deps is already there (CI keeps it between runs).
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build && cd build
[[ -f deps/done ]] && exit 0
rm -rf deps deps-src && mkdir -p deps deps-src && cd deps-src
get() { # URL SHA256 FILE
  curl -fsSL --retry 3 -o "$3" "$1"
  echo "$2  $3" | shasum -a 256 -c - > /dev/null || { echo "error: $1 changed" >&2; exit 1; }
}
get https://download.videolan.org/pub/cocoapods/prod/MobileVLCKit-3.7.5-a213fd11-6de05adc.tar.xz a76f7a6cfcde4209b56f943e6e18400659d8a7a93ff482f8b1d059468d11e6be vlc.tar.xz & vlc=$!
get https://github.com/arvidn/libtorrent/releases/download/v2.0.11/libtorrent-rasterbar-2.0.11.tar.gz f0db58580f4f29ade6cc40fa4ba80e2c9a70c90265cd77332d3cdec37ecf1e6d lt.tar.gz & lt=$!
get https://github.com/boostorg/boost/releases/download/boost-1.88.0/boost-1.88.0-cmake.tar.xz f48b48390380cfb94a629872346e3a81370dc498896f16019ade727ab72eb1ec boost.tar.xz & boost=$!
wait $vlc; wait $lt; wait $boost
tar xJf vlc.tar.xz && mv MobileVLCKit-binary/MobileVLCKit.xcframework ../deps/
tar xzf lt.tar.gz && tar xJf boost.tar.xz
mkdir -p ../deps/include
for headers in boost-1.88.0/libs/*/include boost-1.88.0/libs/numeric/*/include; do cp -R "$headers/." ../deps/include/; done
cp -R libtorrent-rasterbar-2.0.11/include/libtorrent ../deps/include/
for sdk in iphoneos iphonesimulator; do
  # No OpenSSL: hashes come from CommonCrypto. HTTPS trackers are the one thing this leaves out.
  cmake -G Ninja -S libtorrent-rasterbar-2.0.11 -B "$sdk" -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT="$sdk" -DCMAKE_OSX_ARCHITECTURES=arm64 \
    -DCMAKE_OSX_DEPLOYMENT_TARGET=16.0 -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_STANDARD=17 -DBUILD_SHARED_LIBS=OFF \
    -DCMAKE_DISABLE_FIND_PACKAGE_OpenSSL=ON -DCMAKE_DISABLE_FIND_PACKAGE_GnuTLS=ON -DCMAKE_DISABLE_FIND_PACKAGE_LibGcrypt=ON \
    -DBoost_INCLUDE_DIR="$PWD/../deps/include" -DBOOST_ROOT="$PWD/../deps/include" -DCMAKE_POLICY_DEFAULT_CMP0167=OLD > "$sdk.log" 2>&1 || { tail -40 "$sdk.log"; exit 1; }
  ninja -C "$sdk" > "$sdk.log" 2>&1 || { grep -E "error" "$sdk.log" | head -40; tail -20 "$sdk.log"; exit 1; }
  mkdir -p "../deps/$sdk"
  find "$sdk" -name '*.a' -exec cp {} "../deps/$sdk/" \;
done
cd .. && rm -rf deps-src && touch deps/done
du -sh deps
