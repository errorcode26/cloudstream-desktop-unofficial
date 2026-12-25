#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAVA_HOME_DIR="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(which javac)")")")}"

echo "[build] JAVA_HOME=${JAVA_HOME_DIR}"
gcc -shared -fPIC -O2 -Wall -Wextra \
    -I"${JAVA_HOME_DIR}/include" \
    -I"${JAVA_HOME_DIR}/include/linux" \
    "${DIR}/mpv_gl_spike.c" \
    -o "${DIR}/libmpv_gl_spike.so" \
    -lmpv -lGL -lX11 -ldl -pthread

echo "[build] Built ${DIR}/libmpv_gl_spike.so"
