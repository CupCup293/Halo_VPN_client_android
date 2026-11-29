#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
ndk="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the installed NDK}"
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
out="$PWD/../app/src/main/jniLibs"

build() {
  local abi=$1 arch=$2 compiler=$3
  mkdir -p "$out/$abi"
  GOOS=android GOARCH="$arch" GOARM=7 CGO_ENABLED=1 CC="$bin/$compiler" \
    go build -mod=mod -buildmode=c-shared -tags with_gvisor,cmfa -trimpath \
      -ldflags '-s -w -checklinkname=0 -extldflags=-Wl,-z,max-page-size=16384' \
      -o "$out/$abi/libhalo.so" .
  rm -f "$out/$abi/libhalo.h"
}

build armeabi-v7a arm armv7a-linux-androideabi29-clang
build arm64-v8a arm64 aarch64-linux-android29-clang
build x86_64 amd64 x86_64-linux-android29-clang
