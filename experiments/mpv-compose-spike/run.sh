#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_GRADLEW="${DIR}/../../gradlew"

bash "${DIR}/native/build.sh"

ARG_STR=""
if [[ $# -gt 0 ]]; then
    ARG_STR="$1"
fi

if [[ -n "${ARG_STR}" ]]; then
    exec bash "${ROOT_GRADLEW}" -p "${DIR}" run --args="${ARG_STR}"
else
    exec bash "${ROOT_GRADLEW}" -p "${DIR}" run
fi
