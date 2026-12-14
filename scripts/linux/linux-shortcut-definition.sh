#!/usr/bin/env bash

readonly CS3_LINUX_SHORTCUT_RELATIVE_PATH="usr/share/applications/cloudstream-desktop.desktop"
readonly CS3_LINUX_SHORTCUT_NAME="CloudStream Desktop"
readonly CS3_LINUX_SHORTCUT_COMMENT="CloudStream Desktop Client"
readonly CS3_LINUX_SHORTCUT_CATEGORIES="AudioVideo;Video;"
readonly CS3_LINUX_SHORTCUT_STARTUP_NOTIFY="true"
readonly CS3_LINUX_SHORTCUT_STARTUP_WM_CLASS="com-lagradost-cloudstream3-desktop-MainKt"

cs3_linux_desktop_entry_exists() {
    if [[ $# -ne 1 ]]; then
        return 2
    fi

    local root_dir="$1"
    find "$root_dir" -type f -path "*/${CS3_LINUX_SHORTCUT_RELATIVE_PATH}" | grep -q .
}

cs3_linux_ensure_startup_wm_class() {
    if [[ $# -ne 1 ]]; then
        return 2
    fi

    local desktop_file="$1/$CS3_LINUX_SHORTCUT_RELATIVE_PATH"
    [[ -f "$desktop_file" ]] || return 1

    if grep -q '^StartupWMClass=' "$desktop_file"; then
        sed -i "s|^StartupWMClass=.*$|StartupWMClass=${CS3_LINUX_SHORTCUT_STARTUP_WM_CLASS}|" "$desktop_file"
    else
        printf 'StartupWMClass=%s\n' "$CS3_LINUX_SHORTCUT_STARTUP_WM_CLASS" >> "$desktop_file"
    fi
}

cs3_linux_write_desktop_entry() {
    if [[ $# -ne 1 ]]; then
        return 2
    fi

    local root_dir="$1"
    local desktop_file="$root_dir/$CS3_LINUX_SHORTCUT_RELATIVE_PATH"
    local exec_path="/opt/cloudstream-desktop/bin/CloudStream-Desktop"
    local icon_path="/opt/cloudstream-desktop/lib/CloudStream-Desktop.png"

    local detected_bin
    detected_bin="$(find "$root_dir" -type f -path '*/bin/CloudStream-Desktop' | head -n 1 || true)"
    if [[ -n "$detected_bin" ]]; then
        exec_path="/${detected_bin#"$root_dir/"}"
    fi
    local detected_icon
    detected_icon="$(find "$root_dir" -type f -name '*.png' | head -n 1 || true)"
    if [[ -n "$detected_icon" ]]; then
        icon_path="/${detected_icon#"$root_dir/"}"
    fi

    mkdir -p "$(dirname "$desktop_file")"
    cs3_linux_write_desktop_entry_file "$desktop_file" "${exec_path} %u" "$icon_path"
}

cs3_linux_strip_generated_desktop_integration() {
    if [[ $# -ne 1 ]]; then
        return 2
    fi

    local root_dir="$1"
    local shortcut_path="/${CS3_LINUX_SHORTCUT_RELATIVE_PATH}"
    local script script_path entry

    # Remove jpackage's duplicate maintainer-script xdg-desktop-menu registration.
    for script in preinst postinst prerm postrm; do
        script_path="$root_dir/DEBIAN/$script"
        [[ -f "$script_path" ]] || continue

        while IFS= read -r entry; do
            [[ -z "$entry" || "$entry" == "$shortcut_path" ]] && continue
            rm -f "$root_dir$entry"
        done < <(sed -nE 's/^[[:space:]]*xdg-desktop-menu[[:space:]]+(install|uninstall)[[:space:]]+([^[:space:]]+).*/\2/p' "$script_path")

        sed -i -E '/^[[:space:]]*xdg-desktop-menu[[:space:]]+(install|uninstall)[[:space:]]/d' "$script_path"
    done
}

cs3_linux_write_desktop_entry_file() {
    if [[ $# -ne 3 ]]; then
        return 2
    fi

    local desktop_file="$1"
    local exec_path="$2"
    local icon_path="$3"

    cat > "$desktop_file" <<'EOF'
[Desktop Entry]
Type=Application
Name=__CS3_NAME__
Comment=__CS3_COMMENT__
Exec=__CS3_EXEC__
Icon=__CS3_ICON__
Terminal=false
Categories=__CS3_CATEGORIES__
StartupNotify=__CS3_STARTUP_NOTIFY__
StartupWMClass=__CS3_STARTUP_WM_CLASS__
EOF

    sed -i \
        -e "s|__CS3_NAME__|${CS3_LINUX_SHORTCUT_NAME}|g" \
        -e "s|__CS3_COMMENT__|${CS3_LINUX_SHORTCUT_COMMENT}|g" \
        -e "s|__CS3_EXEC__|${exec_path}|g" \
        -e "s|__CS3_ICON__|${icon_path}|g" \
        -e "s|__CS3_CATEGORIES__|${CS3_LINUX_SHORTCUT_CATEGORIES}|g" \
        -e "s|__CS3_STARTUP_NOTIFY__|${CS3_LINUX_SHORTCUT_STARTUP_NOTIFY}|g" \
        -e "s|__CS3_STARTUP_WM_CLASS__|${CS3_LINUX_SHORTCUT_STARTUP_WM_CLASS}|g" \
        "$desktop_file"
}
