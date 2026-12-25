param(
    [string]$OutputDir = "desktop-app/appResources/windows/mpv"
)

$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null

Write-Host "Fetching latest libmpv release from shinchiro/mpv-winbuild-cmake..."
$headers = @{
    "Accept" = "application/vnd.github.v3+json"
    "User-Agent" = "CloudStream-Desktop-CI"
}
if ($env:GITHUB_TOKEN) {
    $headers["Authorization"] = "Bearer $env:GITHUB_TOKEN"
}

$release = Invoke-RestMethod -Uri "https://api.github.com/repos/shinchiro/mpv-winbuild-cmake/releases/latest" -Headers $headers
$asset = $release.assets | Where-Object { $_.name -like "mpv-dev-x86_64-*.7z" } | Select-Object -First 1

if ($null -eq $asset) {
    Write-Error "Could not find a matching mpv-dev-x86_64-*.7z asset in the latest release!"
    exit 1
}

$archivePath = Join-Path $env:RUNNER_TEMP "mpv-dev.7z"
if (-not $env:RUNNER_TEMP) {
    $archivePath = "mpv-dev.7z"
}

Write-Host "Downloading: $($asset.name) from $($asset.browser_download_url)"
Invoke-WebRequest -Uri $asset.browser_download_url -OutFile $archivePath

$digestAsset = $release.assets | Where-Object { $_.name -like "$($asset.name)*sha256*" -or $_.name -like "*sha256*sum*" } | Select-Object -First 1
if ($null -ne $digestAsset) {
    $expectedSha = (Invoke-RestMethod -Uri $digestAsset.browser_download_url -Headers $headers).Trim().Split("`n")[0].Split(" ")[0].Trim().ToLower()
    $actualSha = (Get-FileHash -Path $archivePath -Algorithm SHA256).Hash.ToLower()
    if ($expectedSha.Length -eq 64 -and $expectedSha -ne $actualSha) {
        Write-Error "SHA256 mismatch for mpv-dev.7z! Expected $expectedSha but got $actualSha"
        exit 1
    }
    Write-Host "Verified mpv-dev.7z SHA-256: $actualSha"
}

7z e $archivePath "libmpv-2.dll" "-o$OutputDir" -r -y | Out-Null
Remove-Item -Path $archivePath -Force -ErrorAction SilentlyContinue

$dllPath = Join-Path $OutputDir "libmpv-2.dll"
if (-not (Test-Path $dllPath)) {
    Write-Error "libmpv-2.dll was not extracted to $dllPath!"
    exit 1
}
Write-Host "libmpv-2.dll ready at $dllPath."

# Bundle a fallback Vulkan 1.1+ loader in vulkan-fallback/ so pre-Vulkan-1.1 Windows machines
# (missing vkGetPhysicalDeviceProperties2 in System32\vulkan-1.dll) can load libmpv-2.dll
# without shadowing healthy OS Vulkan loaders on modern systems.
$vulkanFallbackDir = Join-Path $OutputDir "vulkan-fallback"
$vulkanZipPath = if ($env:RUNNER_TEMP) {
    Join-Path $env:RUNNER_TEMP "vulkan-rt.zip"
} else {
    "vulkan-rt.zip"
}
try {
    New-Item -ItemType Directory -Force -Path $vulkanFallbackDir | Out-Null
    Write-Host "Fetching fallback Vulkan loader (x64/vulkan-1.dll) from LunarG..."
    Invoke-WebRequest -Uri "https://sdk.lunarg.com/sdk/download/latest/windows/vulkan-runtime-components.zip" -OutFile $vulkanZipPath
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($vulkanZipPath)
    try {
        $dllEntry = $zip.Entries | Where-Object { $_.FullName -match '(?i)/x64/vulkan-1\.dll$' } | Select-Object -First 1
        if ($null -eq $dllEntry) {
            throw "x64/vulkan-1.dll not found inside vulkan-runtime-components.zip"
        }
        $dstDll = Join-Path $vulkanFallbackDir "vulkan-1.dll"
        [System.IO.Compression.ZipFileExtensions]::ExtractToFile($dllEntry, $dstDll, $true)
        $licEntry = $zip.Entries | Where-Object { $_.FullName -match '(?i)/VulkanRT-License\.txt$' } | Select-Object -First 1
        if ($null -ne $licEntry) {
            [System.IO.Compression.ZipFileExtensions]::ExtractToFile($licEntry, (Join-Path $vulkanFallbackDir "VulkanRT-License.txt"), $true)
        }
        Write-Host "Fallback Vulkan loader ready at $dstDll."
    } finally {
        $zip.Dispose()
    }
} catch {
    Write-Warning "Failed to fetch fallback vulkan-1.dll: $($_.Exception.Message). Older pre-Vulkan-1.1 systems will fall back to WebView2's loader or system Vulkan Runtime."
} finally {
    Remove-Item -Path $vulkanZipPath -Force -ErrorAction SilentlyContinue
}
