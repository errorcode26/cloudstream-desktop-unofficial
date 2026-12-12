@echo off
setlocal enabledelayedexpansion
cd /d "%~dp0"

:: ── CLI Argument Dispatch ───────────────────────────────────────
if /i "%~1"=="setup" (set "CLI_MODE=1" & goto :run_setup)
if /i "%~1"=="install" (set "CLI_MODE=1" & goto :run_setup)
if /i "%~1"=="dev" (set "CLI_MODE=1" & goto :run_dev)
if /i "%~1"=="release" (set "CLI_MODE=1" & goto :run_release)
if /i "%~1"=="build" (set "CLI_MODE=1" & goto :run_build)
if /i "%~1"=="compile" (set "CLI_MODE=1" & goto :run_build)
if /i "%~1"=="package" (set "CLI_MODE=1" & goto :run_package)
if /i "%~1"=="pkg" (set "CLI_MODE=1" & goto :run_package)
if /i "%~1"=="test" (set "CLI_MODE=1" & goto :run_test)
if /i "%~1"=="smoke" (set "CLI_MODE=1" & goto :run_smoke)
if /i "%~1"=="natives" (set "CLI_MODE=1" & goto :run_natives)
if /i "%~1"=="safemode" (set "CLI_MODE=1" & goto :run_safemode)
if /i "%~1"=="safe" (set "CLI_MODE=1" & goto :run_safemode)
if /i "%~1"=="check" (set "CLI_MODE=1" & goto :run_check)
if /i "%~1"=="deps" (set "CLI_MODE=1" & goto :run_check)
if /i "%~1"=="start" (set "CLI_MODE=1" & goto :run_normal)
set "CLI_MODE=0"

:menu
cls
echo ===================================================
echo           CloudStream Desktop Launcher
echo ===================================================
echo.
echo   [1] Start CloudStream (Default Dev Mode)
echo   [2] Start with Dev Studio ^& Live LogCat (--dev)
echo   [3] Launch Packaged Release EXE
echo   [4] Build / Compile Standalone EXE
echo   [5] Package MSI Installer ^& Portable ZIP
echo   [6] Run All Tests ^& Privacy Verification
echo   [7] Run Boot Smoke Test (--smoke-test --require-mpv)
echo   [8] Rebuild Windows JNI Bridge (player_bridge.dll)
echo   [9] Start in Safe Mode (--safe-mode)
echo   [10] Check Windows Build Requirements
echo   [0] First-Time Setup (Submodules + Fetch libmpv-2.dll)
echo.
echo   [Q] Exit
echo.
echo ===================================================
set /p "CHOICE=Select option [0-10] (Default is 1): "

if "%CHOICE%"=="" goto :run_normal
if "%CHOICE%"=="0" goto :run_setup
if /i "%CHOICE%"=="1" goto :run_normal
if /i "%CHOICE%"=="2" goto :run_dev
if /i "%CHOICE%"=="3" goto :run_release
if /i "%CHOICE%"=="4" goto :run_build
if /i "%CHOICE%"=="5" goto :run_package
if /i "%CHOICE%"=="6" goto :run_test
if /i "%CHOICE%"=="7" goto :run_smoke
if /i "%CHOICE%"=="8" goto :run_natives
if /i "%CHOICE%"=="9" goto :run_safemode
if /i "%CHOICE%"=="10" goto :run_check
if /i "%CHOICE%"=="q" exit /b 0

echo Invalid selection. Please try again.
timeout /t 2 >nul
goto :menu

:: ── Shared Pre-Flight Verification ─────────────────────────────
:check_prerequisites
call :check_java
if %errorlevel% neq 0 exit /b %errorlevel%
call :check_submodules
if %errorlevel% neq 0 exit /b %errorlevel%
call :check_native_binaries
if %errorlevel% neq 0 exit /b %errorlevel%
exit /b 0

:: ── Java Environment Verification ──────────────────────────────
:check_java
where java >nul 2>&1
if %errorlevel% neq 0 (
    if "%JAVA_HOME%"=="" (
        echo.
        echo ===================================================
        echo   [FATAL ERROR] Java is not installed or not in PATH
        echo ===================================================
        echo   CloudStream Desktop requires JDK 21 or higher.
        echo   Please install Eclipse Adoptium Temurin 21:
        echo     https://adoptium.net/temurin/releases/?version=21
        echo   and ensure 'java' is in your PATH or JAVA_HOME is set.
        echo ===================================================
        echo.
        if "%CLI_MODE%"=="0" pause
        exit /b 1
    )
)
set "JAVA_CMD=java"
where java >nul 2>&1 || set "JAVA_CMD=%JAVA_HOME%\bin\java.exe"
set "JAVA_MAJOR="
for /f tokens^=2-5^ delims^=.-_^" %%j in ('"%JAVA_CMD%" -fullversion 2^>^&1') do (
    if not defined JAVA_MAJOR set "JAVA_MAJOR=%%j"
)
if defined JAVA_MAJOR if %JAVA_MAJOR% lss 21 (
    echo.
    echo [FATAL ERROR] JDK 21 or higher is required ^(detected major version: %JAVA_MAJOR%^).
    echo.
    if "%CLI_MODE%"=="0" pause
    exit /b 1
)
if "%JAVA_HOME%"=="" (
    for /f "delims=" %%i in ('where java 2^>nul') do (
        if exist "%%~dpi..\include\jni.h" set "JAVA_HOME=%%~dpi.."
    )
)
exit /b 0

:: ── Shared Submodule Verification ─────────────────────────────
:check_submodules
if not exist "android-reference\settings.gradle.kts" (
    echo [INFO] android-reference submodule is empty. Attempting to fetch automatically...
    git submodule update --init --recursive
    if not exist "android-reference\settings.gradle.kts" (
        echo.
        echo ===================================================
        echo   [FATAL ERROR] The android-reference folder is empty!
        echo ===================================================
        echo   This usually happens if the repository was downloaded
        echo   as a ZIP file instead of cloned with git.
        echo.
        echo   Please run this command in your terminal:
        echo     git clone --recursive https://github.com/errorcode26/cloudstream-desktop-unofficial.git
        echo ===================================================
        echo.
        if "%CLI_MODE%"=="0" pause
        exit /b 1
    )
)
exit /b 0

:: ── Shared Native Binaries Verification ───────────────────────
:check_native_binaries
set "MPV_DLL=desktop-app\appResources\windows\mpv\libmpv-2.dll"
set "BRIDGE_DLL=desktop-app\appResources\windows\jni\player_bridge.dll"
set "WEBVIEW_DLL=desktop-app\appResources\windows\jni\WebView2Loader.dll"

if exist "%MPV_DLL%" goto :check_bridge
echo.
echo ===============================================================================
echo   [MISSING DEPENDENCY] libmpv-2.dll Not Found
echo ===============================================================================
echo   Because libmpv-2.dll exceeds GitHub's 100MB file size limit,
echo   it is not bundled in the Git repository.
echo.
echo   Expected Location:
echo     %MPV_DLL%
echo.
echo   How to fix:
echo     1. Run `launch.bat setup` ^(requires 7-Zip / 7z^) to download ^& verify SHA-256 automatically
echo     2. Or download 'mpv-dev-x86_64-*.7z' from:
echo        https://github.com/shinchiro/mpv-winbuild-cmake/releases
echo        and extract 'libmpv-2.dll' into desktop-app\appResources\windows\mpv\
echo ===============================================================================
echo.
if "%CLI_MODE%"=="0" (
    set /p "FETCH_NOW=Attempt automatic libmpv-2.dll download now? [y/N]: "
    if /i "!FETCH_NOW!"=="Y" (
        call :fetch_libmpv
        if exist "%MPV_DLL%" goto :check_bridge
    )
    pause
)
exit /b 1

:fetch_libmpv
where 7z >nul 2>&1
if %errorlevel% neq 0 (
    if exist "%ProgramFiles%\7-Zip\7z.exe" (
        set "PATH=%ProgramFiles%\7-Zip;%PATH%"
    ) else if exist "%ProgramFiles(x86)%\7-Zip\7z.exe" (
        set "PATH=%ProgramFiles(x86)%\7-Zip;%PATH%"
    )
)
where 7z >nul 2>&1
if %errorlevel% neq 0 (
    echo [ERROR] 7-Zip ^(7z.exe^) is required by .github\scripts\fetch-libmpv.ps1 to extract libmpv-2.dll.
    echo         Install 7-Zip ^(e.g. winget install 7zip.7zip^) or extract libmpv-2.dll manually.
    exit /b 1
)
where pwsh >nul 2>&1
if %errorlevel% equ 0 (
    pwsh -NoProfile -ExecutionPolicy Bypass -File ".github\scripts\fetch-libmpv.ps1"
) else (
    powershell -NoProfile -ExecutionPolicy Bypass -File ".github\scripts\fetch-libmpv.ps1"
)
exit /b %errorlevel%

:check_bridge
if exist "%BRIDGE_DLL%" goto :check_webview
echo.
echo [ERROR] Missing native bridge library: %BRIDGE_DLL%
echo Please verify your repository clone or run desktop-app\src\main\cpp\build_jni.ps1
echo.
if "%CLI_MODE%"=="0" pause
exit /b 1

:check_webview
if exist "%WEBVIEW_DLL%" goto :binaries_ok
echo.
echo [ERROR] Missing native WebView2 loader: %WEBVIEW_DLL%
echo.
if "%CLI_MODE%"=="0" pause
exit /b 1

:binaries_ok
exit /b 0

:: ── Option 1: Normal Launch ──────────────────────────────────
:run_normal
call :check_prerequisites
if %errorlevel% neq 0 exit /b %errorlevel%
echo.
echo [INFO] Starting CloudStream Desktop Client...
echo [TIP] Press F12 in-app anytime to open the Dev Studio LogCat.
echo.
call gradlew :desktop-app:run
goto :after_run

:: ── Option 2: Dev Studio Launch ──────────────────────────────
:run_dev
call :check_prerequisites
if %errorlevel% neq 0 exit /b %errorlevel%
echo.
echo [INFO] Starting CloudStream Desktop with Dev Studio ^& Live LogCat...
echo.
call gradlew :desktop-app:run --args="--dev"
goto :after_run

:: ── Option 3: Release EXE Launch ─────────────────────────────
:run_release
call :check_prerequisites
if %errorlevel% neq 0 exit /b %errorlevel%
set "EXE_PATH=desktop-app\build\compose\binaries\main\app\CloudStream-Desktop\CloudStream-Desktop.exe"

if not exist "%EXE_PATH%" (
    echo.
    echo [WARN] Release executable not found at:
    echo        %EXE_PATH%
    echo.
    set /p "BUILD_NOW=Would you like to compile it now? (Y/N): "
    if /i "!BUILD_NOW!"=="Y" (
        call :run_build
        if not exist "%EXE_PATH%" goto :after_run
    ) else (
        goto :after_run
    )
)

echo.
echo [INFO] Starting CloudStream-Desktop.exe...
start "" "%EXE_PATH%"
exit /b 0

:: ── Option 4: Build Release EXE ──────────────────────────────
:run_build
call :check_prerequisites
if %errorlevel% neq 0 exit /b %errorlevel%
echo.
echo ===================================================
echo   Compiling CloudStream Desktop (Standalone EXE)
echo ===================================================
echo.
call gradlew clean :desktop-app:createDistributable --no-daemon
if %errorlevel% neq 0 (
    echo.
    echo [ERROR] Compilation failed with error code %errorlevel%
    if "%CLI_MODE%"=="0" pause
    exit /b %errorlevel%
)
echo.
echo [SUCCESS] Standalone EXE compilation complete!
echo Executable located at:
echo desktop-app\build\compose\binaries\main\app\CloudStream-Desktop\CloudStream-Desktop.exe
echo.
if "%CLI_MODE%"=="0" pause
exit /b 0

:: ── Option 5: Package MSI & Portable ZIP ──────────────────────
:run_package
call :check_prerequisites
if %errorlevel% neq 0 exit /b %errorlevel%
echo.
echo ===================================================
echo   Packaging Windows MSI Installer ^& Portable ZIP
echo ===================================================
echo.
call gradlew :desktop-app:packageMsi :desktop-app:packagePortableZip --no-daemon
if %errorlevel% neq 0 (
    echo.
    echo [ERROR] Packaging failed with error code %errorlevel%
    if "%CLI_MODE%"=="0" pause
    exit /b %errorlevel%
)
echo.
echo [SUCCESS] Packaging complete! Outputs under desktop-app\build\
echo.
if "%CLI_MODE%"=="0" pause
exit /b 0

:: ── Option 6: Run Tests ──────────────────────────────────────
:run_test
call :check_prerequisites
if %errorlevel% neq 0 exit /b %errorlevel%
echo.
echo [INFO] Running all unit test suites and privacy verifications...
echo.
call gradlew :common:test :plugin-runtime:test :player-abstraction:test :mihon-ipc:test :mihon-compat:test :mihon-runtime:test :mihon-worker:test :desktop-app:test :desktop-app:verifyTrackedAssetsAndPrivacy --no-daemon
set "TEST_EXIT=%errorlevel%"
if %TEST_EXIT% equ 0 (
    echo.
    echo [SUCCESS] All test suites and verifications passed!
) else (
    echo.
    echo [ERROR] Test or verification failures detected.
)
echo.
if "%CLI_MODE%"=="0" pause
exit /b %TEST_EXIT%

:: ── Option 7: Run Boot Smoke Test ─────────────────────────────
:run_smoke
call :check_prerequisites
if %errorlevel% neq 0 exit /b %errorlevel%
echo.
echo [INFO] Running Windows boot smoke test ^(--smoke-test --require-mpv^)...
echo.
call gradlew :desktop-app:run --args="--smoke-test --require-mpv" --no-daemon
set "SMOKE_EXIT=%errorlevel%"
if %SMOKE_EXIT% equ 0 (
    echo.
    echo [SUCCESS] Windows smoke test passed!
) else (
    echo.
    echo [ERROR] Windows smoke test failed with code %SMOKE_EXIT%.
)
if "%CLI_MODE%"=="0" pause
exit /b %SMOKE_EXIT%

:: ── Option 8: Rebuild Windows JNI Bridge ─────────────────────
:run_natives
call :check_java
if %errorlevel% neq 0 exit /b %errorlevel%
where g++ >nul 2>&1
if %errorlevel% neq 0 (
    echo [ERROR] MinGW-w64 g++ not found in PATH. Install MinGW-w64 to compile player_bridge.dll.
    if "%CLI_MODE%"=="0" pause
    exit /b 1
)
if "%JAVA_HOME%"=="" (
    echo [ERROR] JAVA_HOME is unset and JDK headers could not be auto-detected.
    if "%CLI_MODE%"=="0" pause
    exit /b 1
)
powershell -ExecutionPolicy Bypass -File "desktop-app\src\main\cpp\build_jni.ps1"
set "JNI_EXIT=%errorlevel%"
if "%CLI_MODE%"=="0" pause
exit /b %JNI_EXIT%

:: ── Option 9: Safe Mode Launch ────────────────────────────────
:run_safemode
call :check_prerequisites
if %errorlevel% neq 0 exit /b %errorlevel%
echo.
echo [INFO] Starting CloudStream Desktop in Safe Mode (plugins bypassed)...
echo.
call gradlew :desktop-app:run --args="--safe-mode"
goto :after_run

:: ── Option 10: Check Requirements ─────────────────────────────
:run_check
echo ===================================================
echo   CloudStream Desktop - Windows Requirements Check
echo ===================================================
call :check_prerequisites
if %errorlevel% neq 0 exit /b %errorlevel%
echo Java       : OK ^(Major %JAVA_MAJOR%, JAVA_HOME=%JAVA_HOME%^)
echo Submodule  : OK ^(android-reference present^)
echo Native DLL : OK ^(libmpv-2.dll, player_bridge.dll, WebView2Loader.dll^)
where g++ >nul 2>&1 && (echo MinGW g++  : OK) || (echo MinGW g++  : NOT INSTALLED ^(optional; only needed to rebuild player_bridge.dll^))
echo.
if "%CLI_MODE%"=="0" pause
exit /b 0

:: ── Option 0: First-Time Setup ────────────────────────────────
:run_setup
echo ===================================================
echo   CloudStream Desktop - Windows First-Time Setup
echo ===================================================
call :check_java
if %errorlevel% neq 0 exit /b %errorlevel%
call :check_submodules
if %errorlevel% neq 0 exit /b %errorlevel%
if not exist "desktop-app\appResources\windows\mpv\libmpv-2.dll" (
    echo [INFO] Downloading libmpv-2.dll via .github\scripts\fetch-libmpv.ps1...
    call :fetch_libmpv
    if !errorlevel! neq 0 (
        if "%CLI_MODE%"=="0" pause
        exit /b !errorlevel!
    )
) else (
    echo [OK] libmpv-2.dll already present.
)
call :check_prerequisites
set "SETUP_EXIT=%errorlevel%"
if %SETUP_EXIT% equ 0 (
    echo.
    echo [SUCCESS] Windows setup complete! Run `launch.bat dev` to start.
)
if "%CLI_MODE%"=="0" pause
exit /b %SETUP_EXIT%

:after_run
echo.
echo App exited with code %errorlevel%
if "%CLI_MODE%"=="0" pause
