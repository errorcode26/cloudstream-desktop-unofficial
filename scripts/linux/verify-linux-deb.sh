#!/usr/bin/env bash

set -euo pipefail

usage() {
    echo "Usage: $0 <path-to-deb>" >&2
}

if [[ $# -ne 1 ]]; then
    usage
    exit 2
fi

if ! command -v dpkg-deb >/dev/null 2>&1; then
    echo "dpkg-deb is required to verify a Linux DEB." >&2
    exit 1
fi

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=linux-deb-dependencies.sh
source "$script_dir/linux-deb-dependencies.sh"

deb="$1"
if [[ ! -f "$deb" ]]; then
    echo "DEB not found: $deb" >&2
    exit 1
fi

expected_maintainer="CloudStream <cloudstream-desktop>"
maintainer="$(dpkg-deb -f "$deb" Maintainer)"
if [[ "$maintainer" != "$expected_maintainer" ]]; then
    echo "Unexpected Maintainer: '$maintainer'" >&2
    echo "Expected: '$expected_maintainer'" >&2
    exit 1
fi

depends="$(dpkg-deb -f "$deb" Depends)"
for dependency in "${CS3_LINUX_DEB_RUNTIME_DEPENDENCIES[@]}"; do
    if ! deb_relationship_has_package "$depends" "$dependency"; then
        echo "Missing runtime dependency: $dependency" >&2
        echo "Depends: $depends" >&2
        exit 1
    fi
done

contents_file="$(mktemp "${TMPDIR:-/tmp}/cs3-deb-contents.XXXXXX")"
cleanup() {
    rm -f "$contents_file"
}
trap cleanup EXIT

if ! dpkg-deb --contents "$deb" > "$contents_file"; then
    echo "Unable to read DEB data archive: $deb" >&2
    exit 1
fi

if ! awk '{print $6}' "$contents_file" | grep -Eq '^\./usr/share/applications/.+\.desktop$'; then
    echo "DEB does not install a desktop launcher under /usr/share/applications." >&2
    awk '{print $6}' "$contents_file" | grep -E '\.desktop$|^\./opt/' >&2 || true
    exit 1
fi

if [[ "$(grep -c 'mihon-worker-libs/' "$contents_file" || true)" -lt 1 ]]; then
    echo "DEB is missing mihon-worker-libs payload." >&2
    exit 1
fi

if [[ "$(grep -c 'lib/runtime/bin/java' "$contents_file" || true)" -lt 1 ]]; then
    echo "DEB is missing bundled runtime/bin/java binary." >&2
    exit 1
fi

non_root_entry=""
while read -r _mode owner_group _size _date _time path; do
    if [[ "$owner_group" != "root/root" && -z "$non_root_entry" ]]; then
        non_root_entry="$owner_group $path"
    fi
done < "$contents_file"
if [[ -n "$non_root_entry" ]]; then
    echo "Unexpected package ownership: $non_root_entry" >&2
    echo "All DEB entries must be owned by root/root." >&2
    exit 1
fi

dpkg-deb --info "$deb" >/dev/null

printf 'Verified Linux DEB metadata & payload: %s\n' "$deb"
