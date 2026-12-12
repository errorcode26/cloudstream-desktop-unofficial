#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_LINUX_DIR="$SCRIPT_DIR/../../../../appResources/linux"
BIN_DIR="$APP_LINUX_DIR/bin"
JNI_DIR="$APP_LINUX_DIR/jni"

mkdir -p "$BIN_DIR" "$JNI_DIR"

gcc -std=c11 -O2 -Wall -Wextra \
    -o "$BIN_DIR/cs3-sandbox-launcher" \
    "$SCRIPT_DIR/sandbox_launcher.c"
chmod +x "$BIN_DIR/cs3-sandbox-launcher"

gcc -std=c11 -shared -fPIC -O2 -Wall -Wextra \
    -I"$JAVA_HOME/include" \
    -I"$JAVA_HOME/include/linux" \
    -o "$JNI_DIR/libcs3_linux_sandbox.so" \
    "$SCRIPT_DIR/sandbox_preload.c" \
    -ldl -lpthread
