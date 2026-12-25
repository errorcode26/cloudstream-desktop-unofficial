#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_LINUX_DIR="$SCRIPT_DIR/../../../../appResources/linux"
BIN_DIR="$APP_LINUX_DIR/bin"
JNI_DIR="$APP_LINUX_DIR/jni"

if [ -z "${JAVA_HOME:-}" ] || [ ! -f "$JAVA_HOME/include/jni.h" ]; then
    CANDIDATE_BIN=""
    if command -v javac >/dev/null 2>&1; then
        CANDIDATE_BIN="$(readlink -f "$(command -v javac)")"
    elif command -v java >/dev/null 2>&1; then
        CANDIDATE_BIN="$(readlink -f "$(command -v java)")"
    fi
    if [ -n "$CANDIDATE_BIN" ]; then
        RESOLVED_HOME="$(dirname "$(dirname "$CANDIDATE_BIN")")"
        if [ -f "$RESOLVED_HOME/include/jni.h" ]; then
            export JAVA_HOME="$RESOLVED_HOME"
        fi
    fi
fi

if [ -z "${JAVA_HOME:-}" ] || [ ! -f "$JAVA_HOME/include/jni.h" ]; then
    echo "ERROR: JAVA_HOME must point to a JDK installation containing include/jni.h."
    exit 1
fi

if ! command -v gcc >/dev/null 2>&1; then
    echo "ERROR: Missing C compiler 'gcc' required to build cs3-sandbox-launcher and libcs3_linux_sandbox.so."
    exit 1
fi

mkdir -p "$BIN_DIR" "$JNI_DIR"

gcc -std=c11 -O2 -Wall -Wextra -fstack-protector-strong -D_FORTIFY_SOURCE=2 -fPIE -pie -Wl,-z,relro,-z,now \
    -o "$BIN_DIR/cs3-sandbox-launcher" \
    "$SCRIPT_DIR/sandbox_launcher.c"
chmod +x "$BIN_DIR/cs3-sandbox-launcher"

gcc -std=c11 -shared -fPIC -O2 -Wall -Wextra -fstack-protector-strong -D_FORTIFY_SOURCE=2 -Wl,-z,relro,-z,now \
    -I"$JAVA_HOME/include" \
    -I"$JAVA_HOME/include/linux" \
    -o "$JNI_DIR/libcs3_linux_sandbox.so" \
    "$SCRIPT_DIR/sandbox_preload.c" \
    -ldl -lpthread
