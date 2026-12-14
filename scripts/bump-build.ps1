param(
    [switch]$ReadOnly
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$VersionFile = Join-Path $RepoRoot "VERSION"

if (-not (Test-Path $VersionFile)) {
    throw "VERSION file not found at $VersionFile"
}

$raw = (Get-Content -Path $VersionFile -Raw).Trim()
if ($raw -notmatch '^(\d+)\.(\d+)\.(\d+)$') {
    throw "Invalid VERSION format '$raw'. Expected major.minor.build (e.g. 0.1.0)."
}

$major = [int]$Matches[1]
$minor = [int]$Matches[2]
$build = [int]$Matches[3]

if (-not $ReadOnly) {
    $build += 1
    $next = "$major.$minor.$build"
    Set-Content -Path $VersionFile -Value $next -NoNewline
    Add-Content -Path $VersionFile -Value ""
    Write-Output $next
} else {
    Write-Output "$major.$minor.$build"
}
