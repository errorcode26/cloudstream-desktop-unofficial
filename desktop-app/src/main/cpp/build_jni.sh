#!/usr/bin/env bash
# Compiles libplayer_bridge.so (X11 + GTK3 + WebKitGTK 4.1 + XComposite + mpv bridge) for Linux.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

SO_DIR="../../../appResources/linux/jni"
mkdir -p "$SO_DIR"
SO_OUTPUT="$SO_DIR/libplayer_bridge.so"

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

for tool in g++ pkg-config; do
    if ! command -v "$tool" >/dev/null 2>&1; then
        echo "ERROR: Missing build tool '$tool'. Install g++ and pkg-config."
        exit 1
    fi
done

for pkg in gtk+-3.0 webkit2gtk-4.1 x11 xcomposite xext gl; do
    if ! pkg-config --exists "$pkg"; then
        echo "ERROR: Missing pkg-config package '$pkg'. Install libgtk-3-dev libwebkit2gtk-4.1-dev libx11-dev libxcomposite-dev libxext-dev libgl-dev."
        exit 1
    fi
done

if ! pkg-config --exists mpv 2>/dev/null && ! (command -v ldconfig >/dev/null 2>&1 && ldconfig -p 2>/dev/null | grep -Eq 'libmpv\.so(\.[0-9]+)?'); then
    echo "WARN: libmpv shared library was not detected via pkg-config or ldconfig; install libmpv2/libmpv-dev before running playback."
fi

JAVA_INCLUDE="$JAVA_HOME/include"
JAVA_INCLUDE_LINUX="$JAVA_HOME/include/linux"
COMMON_INCLUDE="include"

PKG_CFLAGS="$(pkg-config --cflags gtk+-3.0 webkit2gtk-4.1 x11 xcomposite xext gl)"
PKG_LIBS="$(pkg-config --libs gtk+-3.0 webkit2gtk-4.1 x11 xcomposite xext gl)"

echo "Compiling libplayer_bridge.so for Linux..."

g++ -shared -fPIC -Wl,-z,defs -std=c++17 -O2 -Wall -Wextra -Wno-unused-parameter \
    -o "$SO_OUTPUT" \
    common/mpv_core.cpp \
    linux/surface_linux.cpp \
    linux/mpv_gl_render.cpp \
    -I"$COMMON_INCLUDE" \
    -I"$JAVA_INCLUDE" \
    -I"$JAVA_INCLUDE_LINUX" \
    $PKG_CFLAGS \
    $PKG_LIBS \
    -lpthread -ldl

echo "Compilation successful! SO output to: $SO_OUTPUT"
