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
