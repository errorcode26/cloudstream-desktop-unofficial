#!/usr/bin/env bash
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

INTERACTIVE=0

print_distro_deps() {
    cat <<'EOF'
Linux Build & Runtime Requirements:

  Ubuntu / Debian (24.04+):
    sudo apt-get update && sudo apt-get install -y --no-install-recommends \
      xvfb libmpv2 libmpv-dev libgtk-3-dev libwebkit2gtk-4.1-dev \
      libx11-6 libx11-dev libxext6 libxext-dev libxcomposite1 libxcomposite-dev \
      libxrender1 libxtst6 libxi6 libxkbcommon0 libfreetype6 libfontconfig1 libgl1 \
      pkg-config gcc g++ dpkg-dev fakeroot binutils

  Fedora / RHEL:
    sudo dnf install --allowerasing java-25-openjdk-devel gcc gcc-c++ pkgconf-pkg-config \
      mpv-libs mpv-devel openh264 gtk3-devel webkit2gtk4.1-devel \
      libX11-devel libXext-devel libXcomposite-devel xorg-x11-server-Xvfb \
      rpm-build binutils fakeroot

  Arch Linux:
    sudo pacman -S jdk21-openjdk base-devel pkgconf mpv gtk3 webkit2gtk-4.1 \
      libx11 libxext libxcomposite xorg-server-xvfb fakeroot

  Optional runtime sandbox wrappers (graceful fallback if absent):
    bubblewrap (bwrap), passt (pasta), systemd user session (systemd-run)
EOF
}

resolve_java_home() {
    if [ -n "${JAVA_HOME:-}" ] && [ -f "$JAVA_HOME/include/jni.h" ]; then
        return 0
    fi
    local candidate_bin=""
    if command -v javac >/dev/null 2>&1; then
        candidate_bin="$(readlink -f "$(command -v javac)")"
    elif command -v java >/dev/null 2>&1; then
        candidate_bin="$(readlink -f "$(command -v java)")"
    fi
    if [ -n "$candidate_bin" ]; then
        local resolved_home
        resolved_home="$(dirname "$(dirname "$candidate_bin")")"
        if [ -f "$resolved_home/include/jni.h" ]; then
            export JAVA_HOME="$resolved_home"
            return 0
        fi
    fi
    return 1
}

check_java() {
    if ! command -v java >/dev/null 2>&1; then
        echo "[ERROR] Java not found in PATH. Install JDK 21+ (with development headers)." >&2
        return 1
    fi
    local ver_line major
    ver_line="$(java -version 2>&1 | head -n 1)"
    major="$(printf '%s' "$ver_line" | sed -n 's/.*"\([0-9][0-9]*\).*/\1/p')"
    if [ -z "$major" ] || [ "$major" -lt 21 ]; then
        echo "[ERROR] JDK 21+ required (detected: $ver_line)." >&2
        return 1
    fi
    if ! resolve_java_home; then
        echo "[ERROR] JDK development headers (jni.h) not found. Set JAVA_HOME to a full JDK 21+ installation." >&2
        return 1
    fi
    return 0
}

check_submodules() {
    if [ -f "android-reference/settings.gradle.kts" ]; then
        return 0
    fi
    echo "[INFO] android-reference submodule missing; running git submodule update --init --recursive..."
    if git submodule update --init --recursive && [ -f "android-reference/settings.gradle.kts" ]; then
        return 0
    fi
    echo "[ERROR] android-reference submodule is missing. Run: git submodule update --init --recursive" >&2
    return 1
}

has_libmpv_runtime() {
    if command -v pkg-config >/dev/null 2>&1 && pkg-config --exists mpv 2>/dev/null; then
        return 0
    fi
    if command -v ldconfig >/dev/null 2>&1 && ldconfig -p 2>/dev/null | grep -Eq 'libmpv\.so(\.[0-9]+)?'; then
        return 0
    fi
    local p
    for p in /usr/lib/libmpv.so* /usr/lib64/libmpv.so* /usr/lib/x86_64-linux-gnu/libmpv.so* /usr/lib/aarch64-linux-gnu/libmpv.so* /usr/local/lib/libmpv.so*; do
        if [ -e "$p" ]; then
            return 0
        fi
    done
    return 1
}

ensure_executable_scripts() {
    chmod +x gradlew \
        desktop-app/src/main/cpp/build_jni.sh \
        desktop-app/src/main/cpp/linux/build_sandbox.sh 2>/dev/null || true
}

check_native_build_deps() {
    local missing=()
    local cmd
    for cmd in gcc g++ pkg-config; do
        if ! command -v "$cmd" >/dev/null 2>&1; then
            missing+=("$cmd")
        fi
    done
    if command -v pkg-config >/dev/null 2>&1; then
        local pkg
        for pkg in gtk+-3.0 webkit2gtk-4.1 x11 xcomposite xext; do
            if ! pkg-config --exists "$pkg" 2>/dev/null; then
                missing+=("pkg:$pkg")
            fi
        done
    fi
    if ! has_libmpv_runtime; then
        missing+=("libmpv.so.2 (libmpv2 / libmpv-dev)")
    fi
    if [ "${#missing[@]}" -gt 0 ]; then
        echo "[ERROR] Missing Linux native build/runtime dependencies:" >&2
        printf '  - %s\n' "${missing[@]}" >&2
        echo "" >&2
        print_distro_deps >&2
        return 1
    fi
    return 0
}

check_packaging_deps() {
    local missing=()
    local cmd
    for cmd in dpkg-deb fakeroot strip; do
        if ! command -v "$cmd" >/dev/null 2>&1; then
            missing+=("$cmd")
        fi
    done
    if [ "${#missing[@]}" -gt 0 ]; then
        echo "[ERROR] Missing Linux packaging tools (${missing[*]})." >&2
        echo "Install Debian/Ubuntu tools: sudo apt-get install -y dpkg-dev fakeroot binutils" >&2
        return 1
    fi
    return 0
}

check_prerequisites() {
    local os_name arch_name
    os_name="$(uname -s)"
    arch_name="$(uname -m)"
    if [ "$os_name" != "Linux" ]; then
        echo "[ERROR] launch.sh targets Linux hosts (detected: $os_name). On Windows use launch.bat." >&2
        return 1
    fi
    if [ "$arch_name" != "x86_64" ]; then
        echo "[WARN] Primary Linux support targets x86_64 (detected: $arch_name)."
    fi
    ensure_executable_scripts
    check_java || return 1
    check_submodules || return 1
    check_native_build_deps || return 1
    return 0
}

run_deps_report() {
    echo "==================================================="
    echo "  CloudStream Desktop - Linux Environment Check"
    echo "==================================================="
    ensure_executable_scripts
    echo "OS / Arch : $(uname -s) / $(uname -m)"
    if check_java 2>/dev/null; then
        echo "JDK       : OK ($(java -version 2>&1 | head -n 1), JAVA_HOME=$JAVA_HOME)"
    else
        echo "JDK       : MISSING or < 21 / missing jni.h"
    fi
    if [ -f "android-reference/settings.gradle.kts" ]; then
        echo "Submodule : OK (android-reference present)"
    else
        echo "Submodule : MISSING (run git submodule update --init --recursive)"
    fi
    local cmd
    for cmd in gcc g++ pkg-config xvfb-run dpkg-deb fakeroot strip; do
        if command -v "$cmd" >/dev/null 2>&1; then
            echo "Tool      : OK ($cmd)"
        else
            echo "Tool      : MISSING ($cmd)"
        fi
    done
    if command -v pkg-config >/dev/null 2>&1; then
        local pkg
        for pkg in gtk+-3.0 webkit2gtk-4.1 x11 xcomposite xext mpv; do
            if pkg-config --exists "$pkg" 2>/dev/null; then
                echo "PkgConfig : OK ($pkg)"
            else
                echo "PkgConfig : MISSING ($pkg)"
            fi
        done
    fi
    if has_libmpv_runtime; then
        echo "libmpv    : OK"
    else
        echo "libmpv    : MISSING (libmpv.so.2 runtime not found)"
    fi
    echo "Landlock  : $([ -f /usr/include/linux/landlock.h ] && echo OK || echo header-absent)"
    echo "Wrappers  : bwrap=$(command -v bwrap >/dev/null 2>&1 && echo yes || echo no) pasta=$(command -v pasta >/dev/null 2>&1 && echo yes || echo no) systemd-run=$(command -v systemd-run >/dev/null 2>&1 && echo yes || echo no)"
    echo ""
    print_distro_deps
}

run_gradle() {
    ./gradlew "$@"
}

pause_if_interactive() {
    if [ "$INTERACTIVE" -eq 1 ] && [ -t 0 ]; then
        echo ""
        if ! read -r -p "Press Enter to continue..." _; then
            echo ""
            exit 0
        fi
    fi
}

launch_isolated_dev() {
    check_prerequisites || return 1
    run_gradle :desktop-app:stageDevRuntime || return 1

    local repo_dir stage_dir snapshots_root snapshot_dir
    repo_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
    stage_dir="$repo_dir/desktop-app/build/dev-runtime"
    snapshots_root="$repo_dir/desktop-app/build/run-snapshots"
    mkdir -p "$snapshots_root"

    local stale_dir stale_pid
    for stale_dir in "$snapshots_root"/*; do
        [ -d "$stale_dir" ] || continue
        stale_pid="$(basename "$stale_dir")"
        if [ -f "$stale_dir/.pid" ]; then
            stale_pid="$(cat "$stale_dir/.pid" 2>/dev/null || true)"
        fi
        if [[ "$stale_pid" =~ ^[0-9]+$ ]] && ! kill -0 "$stale_pid" 2>/dev/null; then
            rm -rf "$stale_dir"
        fi
    done

    snapshot_dir="$snapshots_root/$$"
    rm -rf "$snapshot_dir"
    mkdir -p "$snapshot_dir"
    cp -a "$stage_dir/workspace-cp" "$snapshot_dir/workspace-cp"
    cp -a "$stage_dir/resources" "$snapshot_dir/resources"
    printf '%s\n' "$$" > "$snapshot_dir/.pid"

    local JAVA_EXE="" MAIN_CLASS=""
    while IFS='=' read -r k v; do
        case "$k" in
            JAVA_EXE) JAVA_EXE="$v" ;;
            MAIN_CLASS) MAIN_CLASS="$v" ;;
        esac
    done < "$stage_dir/metadata.env"

    if [ -z "$JAVA_EXE" ] || [ ! -x "$JAVA_EXE" ] || [ -z "$MAIN_CLASS" ]; then
        echo "[ERROR] Staged runtime metadata is invalid at $stage_dir"
        rm -rf "$snapshot_dir"
        return 1
    fi

    local -a cp_entries=() jvm_args=()
    local line
    while IFS= read -r line; do
        [ -n "$line" ] || continue
        while [[ "$line" == *"@SNAPSHOT_DIR@"* ]]; do
            line="${line%%@SNAPSHOT_DIR@*}${snapshot_dir}${line#*@SNAPSHOT_DIR@}"
        done
        cp_entries+=("$line")
    done < "$stage_dir/classpath.lines"

    while IFS= read -r line; do
        [ -n "$line" ] || continue
        while [[ "$line" == *"@SNAPSHOT_DIR@"* ]]; do
            line="${line%%@SNAPSHOT_DIR@*}${snapshot_dir}${line#*@SNAPSHOT_DIR@}"
        done
        jvm_args+=("$line")
    done < "$stage_dir/jvm-args.lines"

    local old_ifs="$IFS"
    local cp_str
    IFS=':'
    cp_str="${cp_entries[*]}"
    IFS="$old_ifs"

    cleanup_snapshot() {
        rm -rf "$snapshot_dir"
    }
    trap cleanup_snapshot EXIT INT TERM

    "$JAVA_EXE" "${jvm_args[@]}" -cp "$cp_str" "$MAIN_CLASS" "$@"
    local exit_code=$?
    trap - EXIT INT TERM
    cleanup_snapshot
    return "$exit_code"
}

cmd_start() {
    check_prerequisites || return 1
    echo "[INFO] Starting CloudStream Desktop Client..."
    launch_isolated_dev "$@"
}

cmd_dev() {
    check_prerequisites || return 1
    echo "[INFO] Starting CloudStream Desktop with Dev Studio..."
    launch_isolated_dev --dev "$@"
}

cmd_build() {
    check_prerequisites || return 1
    echo "[INFO] Compiling Linux native bridges and standalone distributable..."
    run_gradle clean :desktop-app:createDistributable
    echo "[SUCCESS] Distributable output at desktop-app/build/compose/binaries/main/app/CloudStream-Desktop/"
}

cmd_release() {
    check_prerequisites || return 1
    local bin_path="desktop-app/build/compose/binaries/main/app/CloudStream-Desktop/bin/CloudStream-Desktop"
    if [ ! -x "$bin_path" ]; then
        echo "[WARN] Compiled binary not found at $bin_path."
        if [ "$INTERACTIVE" -eq 1 ] && [ -t 0 ]; then
            read -r -p "Compile distributable now? (y/N): " build_now
            if [[ "$build_now" =~ ^[Yy]$ ]]; then
                cmd_build || return 1
            else
                return 1
            fi
        else
            cmd_build || return 1
        fi
    fi
    echo "[INFO] Launching $bin_path..."
    "$bin_path"
}

cmd_package() {
    check_prerequisites || return 1
    check_packaging_deps || return 1
    echo "[INFO] Packaging Linux .deb and Portable .tar.gz distributions..."
    run_gradle :desktop-app:packageDeb :desktop-app:packagePortableTarGz --no-daemon
}

cmd_test() {
    check_prerequisites || return 1
    echo "[INFO] Running module tests and tracked asset/privacy verification..."
    run_gradle :common:test :plugin-runtime:test :player-abstraction:test \
        :mihon-ipc:test :mihon-compat:test :mihon-runtime:test :mihon-worker:test \
        :desktop-app:test :desktop-app:verifyTrackedAssetsAndPrivacy --no-daemon
}

cmd_smoke() {
    check_prerequisites || return 1
    if [ -n "${DISPLAY:-}" ]; then
        echo "[INFO] Running Linux smoke test on DISPLAY=$DISPLAY..."
        run_gradle :desktop-app:run --args="--smoke-test --require-mpv" --no-daemon
    elif command -v xvfb-run >/dev/null 2>&1; then
        echo "[INFO] Running Linux smoke test headless under xvfb-run..."
        xvfb-run -a -s "-screen 0 1280x800x24" ./gradlew :desktop-app:run --args="--smoke-test --require-mpv" --no-daemon
    else
        echo "[ERROR] DISPLAY is unset and xvfb-run is missing. Install xvfb or run inside an X11 session." >&2
        return 1
    fi
}

cmd_setup() {
    local os_name auto_yes=0
    if [ "${1:-}" = "-y" ] || [ "${1:-}" = "--yes" ]; then
        auto_yes=1
    fi
    os_name="$(uname -s)"
    if [ "$os_name" != "Linux" ]; then
        echo "[ERROR] launch.sh targets Linux hosts (detected: $os_name). On Windows use launch.bat setup." >&2
        return 1
    fi
    ensure_executable_scripts

    local need_jdk=0
    check_java >/dev/null 2>&1 || need_jdk=1

    local elev=()
    if [ "$(id -u)" -ne 0 ]; then
        if command -v sudo >/dev/null 2>&1; then
            elev=(sudo)
        else
            echo "[ERROR] Run as root or install sudo to install OS build dependencies." >&2
            return 1
        fi
    fi

    if command -v apt-get >/dev/null 2>&1; then
        local pkgs=(
            xvfb libmpv2 libmpv-dev libgtk-3-dev libwebkit2gtk-4.1-dev
            libx11-6 libx11-dev libxext6 libxext-dev libxcomposite1 libxcomposite-dev
            libxrender1 libxtst6 libxi6 libxkbcommon0 libfreetype6 libfontconfig1 libgl1
            pkg-config gcc g++ dpkg-dev fakeroot binutils
        )
        [ "$need_jdk" -eq 1 ] && pkgs+=(openjdk-21-jdk)
        echo "[INFO] Detected apt-get. Packages: ${pkgs[*]}"
        if [ "$auto_yes" -eq 0 ] && [ -t 0 ]; then
            read -r -p "Install Linux build/runtime dependencies via apt-get? [Y/n]: " ans
            if [[ "${ans:-Y}" =~ ^[Nn]$ ]]; then return 1; fi
        fi
        "${elev[@]}" apt-get update && "${elev[@]}" apt-get install -y --no-install-recommends "${pkgs[@]}" || return 1
    elif command -v dnf >/dev/null 2>&1; then
        local mpv_dev_pkg="mpv-devel"
        if ! dnf list --available mpv-devel >/dev/null 2>&1 && dnf list --available mpv-libs-devel >/dev/null 2>&1; then
            mpv_dev_pkg="mpv-libs-devel"
        fi
        local pkgs=(
            gcc gcc-c++ pkgconf-pkg-config mpv-libs "$mpv_dev_pkg"
            gtk3-devel webkit2gtk4.1-devel libX11-devel libXext-devel libXcomposite-devel
            xorg-x11-server-Xvfb rpm-build binutils fakeroot
        )
        if dnf list --available openh264 >/dev/null 2>&1; then
            pkgs+=(openh264)
        fi
        if [ "$need_jdk" -eq 1 ]; then
            if dnf list --available java-21-openjdk-devel >/dev/null 2>&1; then
                pkgs+=(java-21-openjdk-devel)
            elif dnf list --available java-25-openjdk-devel >/dev/null 2>&1; then
                pkgs+=(java-25-openjdk-devel)
            else
                pkgs+=(java-latest-openjdk-devel)
            fi
        fi
        echo "[INFO] Detected dnf. Packages: ${pkgs[*]}"
        if [ "$auto_yes" -eq 0 ] && [ -t 0 ]; then
            read -r -p "Install Linux build/runtime dependencies via dnf? [Y/n]: " ans
            if [[ "${ans:-Y}" =~ ^[Nn]$ ]]; then return 1; fi
        fi
        "${elev[@]}" dnf install -y --allowerasing "${pkgs[@]}" || return 1
    elif command -v pacman >/dev/null 2>&1; then
        local pkgs=(
            base-devel pkgconf mpv gtk3 webkit2gtk-4.1
            libx11 libxext libxcomposite xorg-server-xvfb fakeroot
        )
        [ "$need_jdk" -eq 1 ] && pkgs+=(jdk21-openjdk)
        echo "[INFO] Detected pacman. Packages: ${pkgs[*]}"
        if [ "$auto_yes" -eq 0 ] && [ -t 0 ]; then
            read -r -p "Install Linux build/runtime dependencies via pacman? [Y/n]: " ans
            if [[ "${ans:-Y}" =~ ^[Nn]$ ]]; then return 1; fi
        fi
        "${elev[@]}" pacman -S --needed --noconfirm "${pkgs[@]}" || return 1
    else
        echo "[WARN] Unsupported package manager; install dependencies manually:"
        print_distro_deps
        return 1
    fi

    check_submodules || return 1
    check_prerequisites || return 1
    echo "[SUCCESS] Linux setup complete! Run ./launch.sh dev or ./launch.sh build."
}

cmd_natives() {
    check_prerequisites || return 1
    echo "[INFO] Rebuilding Linux sandbox and player JNI binaries..."
    run_gradle :desktop-app:buildLinuxSandboxNatives :desktop-app:buildLinuxPlayerBridge --rerun-tasks --no-daemon
}

cmd_safemode() {
    check_prerequisites || return 1
    echo "[INFO] Starting CloudStream Desktop in Safe Mode (plugins bypassed)..."
    launch_isolated_dev --safe-mode "$@"
}

show_menu() {
    if [ ! -t 0 ]; then
        echo "[ERROR] Interactive menu requires a TTY. Pass an explicit command: $0 [start|dev|build|test|smoke|deps]" >&2
        exit 1
    fi
    INTERACTIVE=1
    while [ -t 0 ]; do
        echo "==================================================="
        echo "       CloudStream Desktop Linux Launcher"
        echo "==================================================="
        echo ""
        echo "  [1] Start CloudStream"
        echo "  [2] Start with Dev Studio (--dev)"
        echo "  [3] Launch Compiled Distributable Binary"
        echo "  [4] Build Linux Native Bridges & Distributable"
        echo "  [5] Package Linux .deb & Portable .tar.gz"
        echo "  [6] Run Unit Tests & Privacy Audit"
        echo "  [7] Run X11 / Xvfb Smoke Test (--smoke-test --require-mpv)"
        echo "  [8] Rebuild C/C++ Native Binaries Only"
        echo "  [9] Start in Safe Mode (--safe-mode)"
        echo "  [10] Check Linux Dependencies & Print Install Guide"
        echo "  [0] First-Time Setup (Install OS Packages & Init Submodules)"
        echo ""
        echo "  [Q] Exit"
        echo "==================================================="
        if ! read -r -p "Select option [0-10] (Default is 1): " choice; then
            echo ""
            exit 0
        fi
        case "${choice:-1}" in
            0) cmd_setup; pause_if_interactive ;;
            1) cmd_start; pause_if_interactive ;;
            2) cmd_dev; pause_if_interactive ;;
            3) cmd_release; pause_if_interactive ;;
            4) cmd_build; pause_if_interactive ;;
            5) cmd_package; pause_if_interactive ;;
            6) cmd_test; pause_if_interactive ;;
            7) cmd_smoke; pause_if_interactive ;;
            8) cmd_natives; pause_if_interactive ;;
            9) cmd_safemode; pause_if_interactive ;;
            10) run_deps_report; pause_if_interactive ;;
            q|Q) exit 0 ;;
            *) echo "Invalid selection." ;;
        esac
    done
}

case "${1:-}" in
    "") show_menu ;;
    setup|install) shift; cmd_setup "${1:-}" ;;
    start) cmd_start ;;
    dev) cmd_dev ;;
    release) cmd_release ;;
    build|compile) cmd_build ;;
    package|pkg) cmd_package ;;
    test) cmd_test ;;
    smoke) cmd_smoke ;;
    natives|build-natives) cmd_natives ;;
    safemode|safe) cmd_safemode ;;
    deps|check) run_deps_report ;;
    *)
        echo "Usage: $0 [setup [-y]|start|dev|release|build|package|test|smoke|natives|safemode|deps]" >&2
        exit 2
        ;;
esac
