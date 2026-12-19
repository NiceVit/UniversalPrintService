#!/usr/bin/env bash
# Cross-compiles Gutenprint as a STATIC library for Android ABIs with the NDK toolchain and stages:
#   app/src/main/cpp/prebuilt/include/gutenprint/*.h
#   app/src/main/cpp/prebuilt/<abi>/lib/libgutenprint.a
#   app/src/main/assets/gutenprint-xml/**            (printer/paper/color data read at runtime)
#
# Env: GP_VERSION (5.3.5), ANDROID_API (24), ABIS ("arm64-v8a armeabi-v7a x86_64"),
#      ANDROID_NDK_HOME (or ANDROID_HOME + NDK_VERSION), GP_SHA256 (optional checksum).
set -euo pipefail

GP_VERSION="${GP_VERSION:-5.3.5}"
API="${ANDROID_API:-24}"
ABIS="${ABIS:-arm64-v8a armeabi-v7a x86_64}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="${WORK_DIR:-$ROOT/.gutenprint-build}"
PREBUILT="$ROOT/app/src/main/cpp/prebuilt"
ASSETS_XML="$ROOT/app/src/main/assets/gutenprint-xml"
TARBALL="$WORK/gutenprint-$GP_VERSION.tar.xz"

NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-${ANDROID_NDK:-}}}"
if [[ -z "$NDK" ]]; then
  SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
  if [[ -n "$SDK" && -n "${NDK_VERSION:-}" && -d "$SDK/ndk/$NDK_VERSION" ]]; then
    NDK="$SDK/ndk/$NDK_VERSION"
  elif [[ -n "$SDK" && -d "$SDK/ndk" ]]; then
    NDK="$(ls -d "$SDK"/ndk/* | sort -V | tail -1)"
  fi
fi
[[ -n "$NDK" && -d "$NDK" ]] || { echo "Android NDK not found. Set ANDROID_NDK_HOME." >&2; exit 1; }

case "$(uname -s)" in
  Linux)  HOST_TAG=linux-x86_64 ;;
  Darwin) HOST_TAG=darwin-x86_64 ;;
  *) echo "Unsupported build host" >&2; exit 1 ;;
esac
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/$HOST_TAG"
[[ -d "$TOOLCHAIN" ]] || { echo "NDK toolchain not found: $TOOLCHAIN" >&2; exit 1; }
NPROC="$( (nproc 2>/dev/null || sysctl -n hw.ncpu 2>/dev/null) || echo 2)"

fetch_tarball() {
  mkdir -p "$WORK"
  if [[ -s "$TARBALL" ]] && tar -tf "$TARBALL" >/dev/null 2>&1; then return 0; fi
  local url
  for url in \
    "https://downloads.sourceforge.net/project/gimp-print/gutenprint-5.3/$GP_VERSION/gutenprint-$GP_VERSION.tar.xz" \
    "https://prdownloads.sourceforge.net/sourceforge/gimp-print/gutenprint-$GP_VERSION.tar.xz" \
    "https://sourceforge.net/projects/gimp-print/files/gutenprint-5.3/$GP_VERSION/gutenprint-$GP_VERSION.tar.xz/download"; do
    echo "Downloading $url"
    rm -f "$TARBALL"
    if curl -fL --retry 5 --retry-delay 3 --connect-timeout 20 -o "$TARBALL" "$url" && tar -tf "$TARBALL" >/dev/null 2>&1; then
      return 0
    fi
  done
  echo "Could not download gutenprint-$GP_VERSION.tar.xz from SourceForge." >&2
  return 1
}

build_abi() {
  local abi="$1" triple clang_triple
  case "$abi" in
    arm64-v8a)   triple=aarch64-linux-android; clang_triple=aarch64-linux-android ;;
    armeabi-v7a) triple=arm-linux-androideabi; clang_triple=armv7a-linux-androideabi ;;
    x86_64)      triple=x86_64-linux-android;  clang_triple=x86_64-linux-android ;;
    x86)         triple=i686-linux-android;    clang_triple=i686-linux-android ;;
    *) echo "Unsupported ABI: $abi" >&2; exit 1 ;;
  esac
  local src="$WORK/src-$abi" stage="$WORK/stage-$abi"
  rm -rf "$src" "$stage"
  mkdir -p "$src" "$stage"
  tar -xf "$TARBALL" -C "$src" --strip-components=1

  # Newer config.sub/config.guess know about *-linux-android*.
  for f in config.sub config.guess; do
    if [[ -f "/usr/share/misc/$f" ]]; then
      find "$src" -name "$f" -exec cp "/usr/share/misc/$f" {} \;
    fi
  done

  cd "$src"
  local guess build
  guess="$(find . -maxdepth 2 -name config.guess | head -1)"
  build="$(sh "$guess")"

  export CC="$TOOLCHAIN/bin/${clang_triple}${API}-clang"
  export CXX="$TOOLCHAIN/bin/${clang_triple}${API}-clang++"
  export AR="$TOOLCHAIN/bin/llvm-ar"
  export RANLIB="$TOOLCHAIN/bin/llvm-ranlib"
  export NM="$TOOLCHAIN/bin/llvm-nm"
  export STRIP="$TOOLCHAIN/bin/llvm-strip"
  export CC_FOR_BUILD="${CC_FOR_BUILD:-gcc}"
  # Gutenprint is old C: keep modern clang from turning legacy constructs into hard errors.
  export CFLAGS="-O2 -fPIC -DANDROID -Wno-error -Wno-implicit-function-declaration -Wno-int-conversion -Wno-incompatible-function-pointer-types -Wno-incompatible-pointer-types"
  export CPPFLAGS="-DANDROID"
  # Answers for configure tests that cannot run when cross-compiling.
  export ac_cv_c_bigendian=no ac_cv_func_malloc_0_nonnull=yes ac_cv_func_realloc_0_nonnull=yes

  ./configure \
    --host="$triple" --build="$build" --prefix=/usr \
    --disable-shared --enable-static --with-pic \
    --disable-nls --disable-libgutenprintui2 --disable-testpattern \
    --without-gimp2 --without-gimp2-as-gutenprint --without-cups --without-readline \
    --without-doc --disable-cups-ppds --disable-samples --disable-user-install \
    > "$WORK/configure-$abi.log" 2>&1 || { tail -n 80 config.log >&2; echo "configure failed for $abi" >&2; exit 1; }

  # Only the pieces we need (headers, libgutenprint, XML data) — no CUPS filters or tools.
  make -j"$NPROC" -C include
  make -j"$NPROC" -C src/main
  make -C include install DESTDIR="$stage"
  sed -i 's/\.\/check_duplicate_printers\.test/true/g' src/xml/printers/Makefile
  sed -i 's/\.\/extract-strings/true/g' src/xml/Makefile
  make -C src/main install DESTDIR="$stage"
  make -C src/xml install DESTDIR="$stage"

  local lib inc xml
  lib="$(find "$stage" -name 'libgutenprint.a' | head -1)"
  [[ -n "$lib" ]] || { echo "libgutenprint.a was not produced for $abi" >&2; exit 1; }
  mkdir -p "$PREBUILT/$abi/lib"
  cp "$lib" "$PREBUILT/$abi/lib/libgutenprint.a"
  "$STRIP" --strip-debug "$PREBUILT/$abi/lib/libgutenprint.a" || true

  if [[ ! -f "$PREBUILT/include/gutenprint/gutenprint.h" ]]; then
    inc="$(find "$stage" -type d -name gutenprint -path '*include*' | head -1)"
    [[ -n "$inc" ]] || { echo "Gutenprint headers not found" >&2; exit 1; }
    mkdir -p "$PREBUILT/include"
    rm -rf "$PREBUILT/include/gutenprint"
    cp -r "$inc" "$PREBUILT/include/gutenprint"
  fi

  if [[ ! -d "$ASSETS_XML" || -z "$(ls -A "$ASSETS_XML" 2>/dev/null)" ]]; then
    xml="$(find "$stage" -type d -path '*share/gutenprint/*/xml' | head -1)"
    if [[ -z "$xml" ]]; then
      echo "XML data not installed; copying *.xml from the source tree" >&2
      mkdir -p "$ASSETS_XML"
      (cd src/xml && find . -name '*.xml' -print0 | xargs -0 cp --parents -t "$ASSETS_XML")
    else
      mkdir -p "$ASSETS_XML"
      cp -r "$xml"/. "$ASSETS_XML"/
    fi
  fi
  echo "OK: $abi"
}

if [[ "${1:-}" == "__build" ]]; then
  build_abi "$2"
  exit 0
fi

fetch_tarball
if [[ -n "${GP_SHA256:-}" ]]; then
  echo "$GP_SHA256  $TARBALL" | sha256sum -c -
fi
for abi in $ABIS; do
  echo "=== Gutenprint $GP_VERSION for $abi ==="
  # A separate process keeps `set -e` effective inside the build.
  bash "${BASH_SOURCE[0]}" __build "$abi"
done
echo "Gutenprint staged in $PREBUILT and $ASSETS_XML"
