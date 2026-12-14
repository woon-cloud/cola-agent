#!/usr/bin/env bash
# libcola_sd.so 빌드: stable-diffusion.cpp(MIT) 정적 라이브러리 + JNI 래퍼. CPU 전용.
# v0.10.10 Vulkan 빌드 뒤 앱이 안 열리는 보고가 있어 Vulkan은 빼고 CPU로 되돌렸다.
# 전제: ~/workspace/native/sd.cpp 소스와 build-arm64(CPU) 정적 빌드가 있어야 한다.
set -euo pipefail
NDK="${NDK:-$HOME/workspace/tools/android-ndk-r28c}"
SD_SRC="${SD_SRC:-$HOME/workspace/native/sd.cpp}"
SD_BUILD="${SD_BUILD:-$HOME/workspace/native/build-arm64}"
OUT_DIR="$(cd "$(dirname "$0")/.." && pwd)/jniLibs/arm64-v8a"
CXX="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang++"
mkdir -p "$OUT_DIR"
"$CXX" -Os -fPIC -shared -std=c++17 -static-libstdc++ \
  -I"$SD_SRC/include" \
  "$(dirname "$0")/cola_sd_jni.cpp" \
  "$SD_BUILD/libstable-diffusion.a" \
  "$SD_BUILD/ggml/src/libggml.a" \
  "$SD_BUILD/ggml/src/libggml-cpu.a" \
  "$SD_BUILD/ggml/src/libggml-base.a" \
  -llog -landroid -lm -ldl \
  -Wl,--gc-sections -s \
  -o "$OUT_DIR/libcola_sd.so"
ls -lh "$OUT_DIR/libcola_sd.so"
