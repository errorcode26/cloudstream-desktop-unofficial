#!/usr/bin/env bash
# Compiles libplayer_bridge.so (X11 + GTK3 + WebKitGTK 4.1 + XComposite + mpv bridge) for Linux.
set -euo pipefail

SO_DIR="../../../appResources/linux/jni"
mkdir -p "$SO_DIR"
SO_OUTPUT="$SO_DIR/libplayer_bridge.so"

if [ -z "${JAVA_HOME:-}" ]; then
    echo "ERROR: JAVA_HOME environment variable is not set."
    exit 1
fi

for pkg in gtk+-3.0 webkit2gtk-4.1 x11 xcomposite xext; do
    if ! pkg-config --exists "$pkg"; then
        echo "ERROR: Missing pkg-config package '$pkg'. Install libgtk-3-dev libwebkit2gtk-4.1-dev libx11-dev libxcomposite-dev libxext-dev."
        exit 1
    fi
done

JAVA_INCLUDE="$JAVA_HOME/include"
JAVA_INCLUDE_LINUX="$JAVA_HOME/include/linux"
COMMON_INCLUDE="include"

PKG_CFLAGS="$(pkg-config --cflags gtk+-3.0 webkit2gtk-4.1 x11 xcomposite xext)"
PKG_LIBS="$(pkg-config --libs gtk+-3.0 webkit2gtk-4.1 x11 xcomposite xext)"

echo "Compiling libplayer_bridge.so for Linux..."

g++ -shared -fPIC -Wl,-z,defs -std=c++17 -O2 -Wall -Wextra -Wno-unused-parameter \
    -o "$SO_OUTPUT" \
    common/mpv_core.cpp \
    linux/surface_linux.cpp \
    -I"$COMMON_INCLUDE" \
    -I"$JAVA_INCLUDE" \
    -I"$JAVA_INCLUDE_LINUX" \
    $PKG_CFLAGS \
    $PKG_LIBS \
    -lpthread -ldl

echo "Compilation successful! SO output to: $SO_OUTPUT"
