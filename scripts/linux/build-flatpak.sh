#!/usr/bin/env bash

set -euo pipefail

usage() {
    echo "Usage: $0 <app-root-dir> <output-flatpak-path> [app-version]" >&2
}

if [[ $# -lt 2 || $# -gt 3 ]]; then
    usage
    exit 2
fi

for tool in flatpak flatpak-builder desktop-file-validate; do
    if ! command -v "$tool" >/dev/null 2>&1; then
        echo "Missing required tool: $tool" >&2
        exit 1
    fi
done

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd -- "$script_dir/../.." && pwd)"

app_root="$(cd -- "$1" && pwd)"
output_flatpak="$2"
app_version="${3:-0.0.0}"

if [[ ! -d "$app_root" ]] || [[ ! -x "$app_root/bin/CloudStream-Desktop" ]]; then
    echo "Expected distributable app root with bin/CloudStream-Desktop at: $app_root" >&2
    exit 1
fi

case "$output_flatpak" in
    /*) ;;
    *) output_flatpak="$(pwd)/$output_flatpak" ;;
esac
mkdir -p "$(dirname "$output_flatpak")"

work_dir="$(mktemp -d "${TMPDIR:-/tmp}/cs3-flatpak.XXXXXX")"
cleanup() {
    rm -rf "$work_dir"
}
trap cleanup EXIT

stage_dir="$work_dir/stage"
mkdir -p "$stage_dir"

cp "$script_dir/flatpak/cloudstream-desktop-flatpak.sh" "$stage_dir/cloudstream-desktop-flatpak.sh"
cp "$script_dir/linux-shortcut-definition.sh" "$stage_dir/linux-shortcut-definition.sh"
cp "$script_dir/flatpak/io.github.errorcode26.CloudStreamDesktop.metainfo.xml" "$stage_dir/io.github.errorcode26.CloudStreamDesktop.metainfo.xml"
cp "$repo_root/desktop-app/src/main/resources/app_icon.png" "$stage_dir/app_icon.png"
cp "$script_dir/flatpak/io.github.errorcode26.CloudStreamDesktop.yml" "$stage_dir/io.github.errorcode26.CloudStreamDesktop.yml"

chmod +x "$stage_dir/cloudstream-desktop-flatpak.sh"

release_date="$(date -u +%F)"
sed -i \
    -e "s|version=\"0.0.0\"|version=\"${app_version}\"|" \
    -e "s|date=\"1970-01-01\"|date=\"${release_date}\"|" \
    "$stage_dir/io.github.errorcode26.CloudStreamDesktop.metainfo.xml"

sed -i "s|\${app_root}|${app_root}|g" "$stage_dir/io.github.errorcode26.CloudStreamDesktop.yml"

flatpak_builder_args=(
    "--repo=$work_dir/repo"
    "--state-dir=$work_dir/state"
    "--force-clean"
)
if [[ ! -e /dev/fuse ]]; then
    flatpak_builder_args+=("--disable-rofiles-fuse")
fi

flatpak-builder \
    "${flatpak_builder_args[@]}" \
    "$work_dir/build" \
    "$stage_dir/io.github.errorcode26.CloudStreamDesktop.yml"

flatpak build-bundle \
    "$work_dir/repo" \
    "$output_flatpak" \
    io.github.errorcode26.CloudStreamDesktop

if [[ ! -s "$output_flatpak" ]]; then
    echo "Flatpak bundle output missing or empty: $output_flatpak" >&2
    exit 1
fi

printf 'Built verified Flatpak bundle: %s\n' "$output_flatpak"
