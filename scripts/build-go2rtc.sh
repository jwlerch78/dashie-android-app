#!/bin/bash
# Build Dashie's go2rtc fork as a c-shared JNI library for both ABIs, into app/src/go2rtcEngine/jniLibs/ (gitignored,
# like the STT engine: ~13.7 MB per ABI, stored UNCOMPRESSED in the APK because extractNativeLibs=false).
# HC 2026-10-15, decision 5 (O, on authority John delegated): our trimmed fork, loaded by Go2rtcService in its own
# process. Structure + reasons: dashieapp_staging .reference/threads/HC-STRUCTURE-20261015_CAMERA_REMOTE_RELAY.md §4.
#
# Everything that decides the bytes is PINNED and CHECKED, and the script refuses rather than builds on a mismatch:
#   - upstream go2rtc tag + full commit sha
#   - the Go toolchain version. 🔴 The build needs -checklinkname=0: wlynxg/anet@v0.0.5 interface_android.go:164
#     go:linkname's net.zoneCache, a Go INTERNAL. A new Go can break the link, or worse change the layout under a build
#     that still links. A Go bump is a relay change and needs its own device leg; never just raise GO_VERSION.
#   - the NDK version
# Overlay: go2rtc/dashie/ (entry point + JNI symbol) and go2rtc/patches/*.patch (drops api/exit + api/restart).
# Without this script's output the app still builds: Go2rtcService finds no lib and the relay answers `no_media`.
#
# Output: app/src/go2rtcEngine/jniLibs/{arm64-v8a,armeabi-v7a}/libgo2rtc.so + app/src/go2rtcEngine/BUILD-MANIFEST.txt
set -euo pipefail

GO2RTC_TAG="v1.9.14"
GO2RTC_COMMIT="b5948cfb25404cc5cb37b166ecaa2dca20b11d4b"
GO_VERSION="go1.27.2"
NDK_VERSION="27.0.12077973"
API_LEVEL=23

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$REPO_ROOT/app/src/go2rtcEngine"
WORK="${DASHIE_GO2RTC_WORK:-$HOME/.cache/dashie-go2rtc}/$GO2RTC_TAG"
NDK="${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/$NDK_VERSION}"

die() { echo "build-go2rtc: $*" >&2; exit 1; }

have_go="$(go version 2>/dev/null | awk '{print $3}')" || true
[ "$have_go" = "$GO_VERSION" ] || die "Go is '${have_go:-absent}', pinned $GO_VERSION (a Go bump needs its own device leg; see header)"
[ -f "$NDK/source.properties" ] || die "NDK $NDK_VERSION not found at $NDK"
grep -q "Pkg.Revision = $NDK_VERSION" "$NDK/source.properties" || die "NDK at $NDK is not $NDK_VERSION"
host="$(ls "$NDK/toolchains/llvm/prebuilt/" | head -1)"
TC="$NDK/toolchains/llvm/prebuilt/$host/bin"

# Fresh tree at the pinned commit every time: an old overlay or patch must never survive into a new build.
rm -rf "$WORK/src"
mkdir -p "$WORK"
git clone -q --depth 1 --branch "$GO2RTC_TAG" https://github.com/AlexxIT/go2rtc.git "$WORK/src"
got="$(git -C "$WORK/src" rev-parse HEAD)"
[ "$got" = "$GO2RTC_COMMIT" ] || die "tag $GO2RTC_TAG is $got, pinned $GO2RTC_COMMIT (the tag moved upstream)"
for p in "$REPO_ROOT"/go2rtc/patches/*.patch; do git -C "$WORK/src" apply --check "$p" && git -C "$WORK/src" apply "$p"; done
cp -R "$REPO_ROOT/go2rtc/dashie" "$WORK/src/dashie"
# Positive check that the patch landed: the removed routes must be gone.
if grep -q 'HandleFunc("api/exit"' "$WORK/src/internal/api/api.go"; then die "api/exit still registered after patching"; fi

build() { # $1 GOARCH  $2 ABI dir  $3 clang
    mkdir -p "$DEST/jniLibs/$2"
    (cd "$WORK/src" && CGO_ENABLED=1 GOOS=android GOARCH="$1" GOARM=7 CC="$TC/$3" \
        go build -buildmode=c-shared -trimpath -ldflags "-s -w -checklinkname=0 -extldflags=-Wl,-z,max-page-size=16384" \
        -o "$DEST/jniLibs/$2/libgo2rtc.so" ./dashie)
    rm -f "$DEST/jniLibs/$2/libgo2rtc.h"
    # Strip as AGP's stripDebugSymbols would, so the bytes recorded below are the bytes IN the APK (measured 10-15:
    # without this AGP took 8 bytes off the armv7 lib, and the manifest shas no longer described what ships).
    "$TC/llvm-strip" --strip-unneeded "$DEST/jniLibs/$2/libgo2rtc.so"
}
build arm64 arm64-v8a "aarch64-linux-android${API_LEVEL}-clang"
build arm armeabi-v7a "armv7a-linux-androideabi${API_LEVEL}-clang"

# 16 KB pages (KS 12-02, O ruled fix A): every LOAD segment must be aligned >= 0x4000, or Android 15+ 16 KB-page devices
# cannot load the lib and Play blocks updates (hard block 2027-02-01). Measured before this flag: 0x1000 on vc523 Play AAB,
# Amazon + sideload APK, and the vc527/528 Kids pair - the ONLY sub-16 KB lib of the 10. A passing read proves ALIGNMENT,
# not that the relay works: a functional relay check is owed before any FAMILY release ships a relinked lib.
for abi in arm64-v8a armeabi-v7a; do
    aligns="$("$TC/llvm-readelf" -lW "$DEST/jniLibs/$abi/libgo2rtc.so" | awk '$1=="LOAD"{print $NF}' | sort -u | tr '\n' ' ')"
    [ -n "$aligns" ] || die "$abi: no LOAD segments read - the alignment check is blind"
    for a in $aligns; do [ $((a)) -ge 16384 ] || die "$abi: LOAD alignment $a < 0x4000 (16 KB) - Play will refuse it"; done
    echo "16 KB check $abi: LOAD align $aligns"
done

# The JNI symbol is what Go2rtcNative.kt calls; a build without it would load and then fail on the first call.
for abi in arm64-v8a armeabi-v7a; do
    "$TC/llvm-nm" -D --defined-only "$DEST/jniLibs/$abi/libgo2rtc.so" \
        | grep -q 'Java_com_dashieapp_Dashie_halite_smarthome_relay_Go2rtcNative_start' || die "$abi: JNI symbol missing"
done

{
    echo "go2rtc $GO2RTC_TAG $GO2RTC_COMMIT + go2rtc/dashie + $(ls "$REPO_ROOT"/go2rtc/patches | tr '\n' ' ')"
    echo "$GO_VERSION, NDK $NDK_VERSION ($host), API $API_LEVEL, built $(date -u +%FT%TZ)"
    (cd "$DEST/jniLibs" && for f in */libgo2rtc.so; do echo "$(wc -c < "$f" | tr -d ' ') $(shasum -a 256 "$f")"; done)
} > "$DEST/BUILD-MANIFEST.txt"
cat "$DEST/BUILD-MANIFEST.txt"
