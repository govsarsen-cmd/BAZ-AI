$ErrorActionPreference = 'Stop'

# Run this script from the BAZ_AI_Starter project root.
$root = (Get-Location).Path
$manifestPath = Join-Path $root 'app\src\main\AndroidManifest.xml'
$commandPath = Join-Path $root 'app\src\main\java\com\bazassistant\app\commands\LocalCommandEngine.kt'

if (-not (Test-Path -LiteralPath $manifestPath -PathType Leaf)) {
    throw 'AndroidManifest.xml was not found. Run this script from the project root.'
}
if (-not (Test-Path -LiteralPath $commandPath -PathType Leaf)) {
    throw 'LocalCommandEngine.kt was not found. Stage 5 does not appear to be installed.'
}

$manifest = [System.IO.File]::ReadAllText($manifestPath)
$manifest = $manifest.Replace("`r`n", "`n")
$permission = '    <uses-permission android:name="com.android.alarm.permission.SET_ALARM" />'

$permissionPattern = '(?m)^\s*<uses-permission\s+android:name="com\.android\.alarm\.permission\.SET_ALARM"\s*/>\s*$'
if ([regex]::IsMatch($manifest, $permissionPattern)) {
    Write-Host 'SET_ALARM permission is already present. No changes were made.'
    exit 0
}

$anchor = '    <uses-permission android:name="android.permission.RECORD_AUDIO" />'
$anchorCount = ([regex]::Matches($manifest, [regex]::Escape($anchor))).Count
if ($anchorCount -ne 1) {
    throw "RECORD_AUDIO permission anchor was found $anchorCount times instead of once. No files were changed."
}
if (-not $manifest.Contains('<application')) {
    throw 'The application element was not found. No files were changed.'
}

$updatedManifest = $manifest.Replace($anchor, $anchor + "`n" + $permission)
if (([regex]::Matches($updatedManifest, [regex]::Escape($permission))).Count -ne 1) {
    throw 'Manifest validation failed. No files were changed.'
}

# Verify XML structure before creating a backup or writing anything.
$xml = New-Object System.Xml.XmlDocument
$xml.LoadXml($updatedManifest)
if ($xml.DocumentElement.LocalName -ne 'manifest') {
    throw 'The XML root is not manifest. No files were changed.'
}

$backupDir = Join-Path $root ('.stage5-backup\timer-permission-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
Copy-Item -LiteralPath $manifestPath -Destination $backupDir
[System.IO.File]::WriteAllText($manifestPath, $updatedManifest, [System.Text.UTF8Encoding]::new($false))

Write-Host 'Stage 5 timer permission has been added.' -ForegroundColor Green
Write-Host "Backup: $backupDir"
Write-Host 'Only AndroidManifest.xml was changed.'
Write-Host 'Next command: .\gradlew.bat assembleDebug' -ForegroundColor Cyan
