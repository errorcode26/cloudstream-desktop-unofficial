# Compiles player_bridge.dll (mpv_core + Win32 surface + WebView2) for Windows x64.
# Requirements: MinGW-w64 (g++) in PATH and JDK 21+ (JAVA_HOME or javac in PATH).

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$DllDir = [System.IO.Path]::GetFullPath((Join-Path $ScriptDir "..\..\..\appResources\windows\jni"))
if (-not (Test-Path $DllDir)) {
    New-Item -ItemType Directory -Force -Path $DllDir | Out-Null
}
$DllOutput = Join-Path $DllDir "player_bridge.dll"

if (-not (Get-Command g++ -ErrorAction SilentlyContinue)) {
    Write-Error "MinGW-w64 g++ was not found in PATH. Install MinGW-w64 and ensure g++ is on PATH."
    exit 1
}

if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "include\jni.h"))) {
    $javaTool = Get-Command javac -ErrorAction SilentlyContinue
    if (-not $javaTool) { $javaTool = Get-Command java -ErrorAction SilentlyContinue }
    if ($javaTool) {
        $candidate = Split-Path -Parent (Split-Path -Parent $javaTool.Source)
        if (Test-Path (Join-Path $candidate "include\jni.h")) {
            $env:JAVA_HOME = $candidate
        }
    }
}

if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "include\jni.h"))) {
    Write-Error "JAVA_HOME is not set to a JDK containing include\jni.h."
    exit 1
}

$CommonInclude = Join-Path $ScriptDir "include"
$JavaInclude = Join-Path $env:JAVA_HOME "include"
$JavaIncludeWin32 = Join-Path $JavaInclude "win32"
$WebviewInclude = Join-Path $ScriptDir "webview2\build\native\include"

if (-not (Test-Path (Join-Path $WebviewInclude "WebView2.h"))) {
    Write-Error "WebView2 headers not found at $WebviewInclude"
    exit 1
}

$Sources = @(
    (Join-Path $ScriptDir "common\mpv_core.cpp"),
    (Join-Path $ScriptDir "windows\surface_win32.cpp"),
    (Join-Path $ScriptDir "windows\webview_win32.cpp")
)

Write-Host "Compiling player_bridge.dll..."

# -static links MinGW C++/winpthread runtimes so packaged builds do not require extra runtime DLLs.
& g++ -shared -static -std=c++17 -O2 -Wall -Wextra -Wno-unused-parameter `
    -o "$DllOutput" `
    @Sources `
    -I"$CommonInclude" `
    -I"$JavaInclude" `
    -I"$JavaIncludeWin32" `
    -I"$WebviewInclude" `
    -lole32 -luser32 -ldwmapi -ladvapi32 -lgdi32 -luuid

if ($LASTEXITCODE -eq 0) {
    Write-Host "Compilation successful! DLL output to: $DllOutput" -ForegroundColor Green
    exit 0
} else {
    Write-Error "Compilation failed with exit code $LASTEXITCODE."
    exit $LASTEXITCODE
}
