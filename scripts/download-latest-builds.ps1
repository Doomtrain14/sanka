param(
    [string]$Destination = (Join-Path $env:USERPROFILE "Downloads"),
    [string]$AndroidRunId = "",
    [string]$IosRunId = ""
)

$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Force -Path $Destination | Out-Null

if (-not $AndroidRunId) {
    $AndroidRunId = (gh run list --workflow "android.yml" --status success --limit 1 --json databaseId --jq ".[0].databaseId").Trim()
}
if (-not $IosRunId) {
    $IosRunId = (gh run list --workflow "ios.yml" --status success --limit 1 --json databaseId --jq ".[0].databaseId").Trim()
}

$tmpDir = Join-Path ([System.IO.Path]::GetTempPath()) ("sanka-builds-" + [Guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null

try {
    $copied = @()

    if ($AndroidRunId) {
        $andDir = Join-Path $tmpDir "android"
        New-Item -ItemType Directory -Force -Path $andDir | Out-Null
        gh run download $AndroidRunId --name "sanka-android-apk" --dir $andDir
        Get-ChildItem -Path $andDir -Filter "*.apk" -Recurse | ForEach-Object {
            $destFile = Join-Path $Destination $_.Name
            Copy-Item -Path $_.FullName -Destination $destFile -Force
            $copied += $destFile
        }
    }

    if ($IosRunId) {
        $iosDir = Join-Path $tmpDir "ios"
        New-Item -ItemType Directory -Force -Path $iosDir | Out-Null
        gh run download $IosRunId --name "sanka-ios-ipa" --dir $iosDir
        Get-ChildItem -Path $iosDir -Filter "*.ipa" -Recurse | ForEach-Object {
            $destFile = Join-Path $Destination $_.Name
            Copy-Item -Path $_.FullName -Destination $destFile -Force
            $copied += $destFile
        }
    }

    if ($copied.Count -eq 0) {
        throw "No APK or IPA artifacts were downloaded."
    }

    Write-Output "Copied latest Sanka builds to ${Destination}:"
    foreach ($f in $copied) {
        $item = Get-Item $f
        $mb = [Math]::Round($item.Length / 1MB, 2)
        Write-Output "  - $($item.FullName) ($mb MB)"
    }
} finally {
    if (Test-Path $tmpDir) {
        Remove-Item -Path $tmpDir -Recurse -Force -ErrorAction SilentlyContinue
    }
}
