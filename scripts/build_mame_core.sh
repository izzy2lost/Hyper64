#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-only
# Builds a single-driver (Hyper Neo Geo 64 only) MAME libretro core for arm64-v8a from
# third_party/mame and writes it, stripped, to the path given as $1 (default:
# app/build/mame/jniLibs/arm64-v8a/libmame.so).
#
# Env: ANDROID_NDK_HOME (default: $ANDROID_HOME/ndk/30.0.16248370), JOBS (default: nproc),
# HYPER64_PROFILE_DIR (build an instrumented core that writes its profile to this folder on the
# phone; see scripts/profile/README.md).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
MAME=$ROOT/third_party/mame
OUT=${1:-$ROOT/app/build/mame/jniLibs/arm64-v8a/libmame.so}
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
export ANDROID_NDK_HOME=${ANDROID_NDK_HOME:-$SDK/ndk/30.0.16248370}
JOBS=${JOBS:-$(nproc)}

if [[ ! -f "$MAME/Makefile.libretro" ]]; then
  echo "third_party/mame is missing. Run: git submodule update --init" >&2
  exit 1
fi
if [[ ! -x "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" ]]; then
  echo "NDK not found at $ANDROID_NDK_HOME (set ANDROID_NDK_HOME)" >&2
  exit 1
fi

cd "$MAME"

# Patches from patches/mame, applied to the submodule's working tree. APPLIED keeps a copy of
# each one, so that a patch that has changed since can be taken back out first.
APPLIED=build/hyper64-patches
for old in "$APPLIED"/*.patch; do
  [[ -e "$old" ]] || continue
  if ! cmp -s "$old" "$ROOT/patches/mame/$(basename "$old")"; then
    if git apply --reverse --check "$old" 2>/dev/null; then
      echo "Removing the previous $(basename "$old")"
      git apply --reverse "$old"
    fi
    rm "$old"
  fi
done
mkdir -p "$APPLIED"
for patch in "$ROOT"/patches/mame/*.patch; do
  [[ -e "$patch" ]] || continue
  if ! git apply --reverse --check "$patch" 2>/dev/null; then
    echo "Applying $(basename "$patch")"
    if ! git apply "$patch"; then
      echo "third_party/mame has other changes in the same files. To discard them:" >&2
      echo "  git -C third_party/mame checkout -- ." >&2
      exit 1
    fi
  fi
  cp "$patch" "$APPLIED/"
done

# Optimise with ThinLTO and a profile recorded from the games.
PROFILE=$ROOT/scripts/profile/hng64.profdata
if [[ -n "${HYPER64_PROFILE_DIR:-}" ]]; then
  OPT="-fprofile-generate=$HYPER64_PROFILE_DIR -mllvm -vp-counters-per-site=4"
else
  OPT="-fprofile-use=$PROFILE -flto=thin -Wl,--thinlto-jobs=all"
  OPT+=" -Wno-profile-instr-out-of-date -Wno-profile-instr-unprofiled -Wno-backend-plugin"
  OPT+=" -Wno-unused-command-line-argument"
fi

# NOASM=0 builds MAME's native ARM64 recompiler (drcbe_arm64) for the Hyper NG64's MIPS CPU.
# The stock libretro Android build forces NOASM=1, which falls back to the slower C backend.
MAKE_ARGS=(
  platform=android-arm64
  SUBTARGET=hng64
  SOURCES=src/mame/snk/hng64.cpp
  NOASM=0
  NOWERROR=1
  VERBOSE=0
  ARCHOPTS="$OPT"
)

# MAME's makefiles do not track compiler defines, so start clean whenever the settings change,
# including patches to the build system. Patches to source files are picked up by make itself.
STAMP=build/hyper64-build.stamp
BUILD_PATCHES=$(grep -lE '^\+\+\+ b/(makefile|Makefile|scripts/)' "$ROOT"/patches/mame/*.patch 2>/dev/null || true)
CONFIG="${MAKE_ARGS[*]} ndk=$(basename "$ANDROID_NDK_HOME") $(cat "$PROFILE" $BUILD_PATCHES | sha256sum | cut -c1-16)"
if [[ ! -f "$STAMP" || "$(cat "$STAMP")" != "$CONFIG" ]]; then
  echo "MAME build settings changed; removing old objects"
  rm -rf build/libretro build/projects build/android hng64_libretro_android*.so
fi

make -f Makefile.libretro -j"$JOBS" "${MAKE_ARGS[@]}"
mkdir -p build
echo "$CONFIG" > "$STAMP"

CORE=$(ls -t "$MAME"/hng64_libretro_android*.so 2>/dev/null | head -1 || true)
if [[ -z "$CORE" ]]; then
  echo "Build finished but no hng64_libretro_android*.so was produced" >&2
  exit 1
fi
mkdir -p "$(dirname "$OUT")"
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded -o "$OUT" "$CORE"
ls -lh "$OUT"
