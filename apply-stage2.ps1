$ErrorActionPreference = 'Stop'

$projectRoot = (Get-Location).Path
$mainActivity = Join-Path $projectRoot 'app\src\main\java\com\bazassistant\app\MainActivity.kt'
$manifest = Join-Path $projectRoot 'app\src\main\AndroidManifest.xml'
$appGradle = Join-Path $projectRoot 'app\build.gradle.kts'
$activitySource = Join-Path $PSScriptRoot 'files\app\src\main\java\com\bazassistant\app\GigaAmTestActivity.kt'
$libsDir = Join-Path $projectRoot 'app\libs'
$aarPath = Join-Path $libsDir 'sherpa-onnx-2.0.4.aar'
$expectedSha = '1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc'
$aarUrl = 'https://sourceforge.net/projects/sherpa-onnx.mirror/files/v2.0.4/sherpa-onnx-2.0.4.aar/download'

foreach ($path in @($mainActivity, $manifest, $appGradle, $activitySource)) {
    if (-not (Test-Path $path)) { throw "Required file not found: $path" }
}

New-Item -ItemType Directory -Force -Path $libsDir | Out-Null

if (-not (Test-Path $aarPath)) {
    Write-Host 'Downloading sherpa-onnx Android AAR 2.0.4...' -ForegroundColor Cyan
    $temporaryAar = "$aarPath.download"
    try {
        Invoke-WebRequest -Uri $aarUrl -OutFile $temporaryAar -MaximumRedirection 10 -UseBasicParsing
    } catch {
        Remove-Item $temporaryAar -Force -ErrorAction SilentlyContinue
        throw "Could not download AAR. Download it in your browser and save it as $aarPath. Details: $($_.Exception.Message)"
    }
    $downloadSha = (Get-FileHash -Path $temporaryAar -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($downloadSha -ne $expectedSha) {
        Remove-Item $temporaryAar -Force -ErrorAction SilentlyContinue
        throw "AAR SHA-256 mismatch. Expected $expectedSha, got $downloadSha. The file was rejected."
    }
    Move-Item $temporaryAar $aarPath -Force
}

$actualSha = (Get-FileHash -Path $aarPath -Algorithm SHA256).Hash.ToLowerInvariant()
if ($actualSha -ne $expectedSha) {
    throw "AAR SHA-256 mismatch. Expected $expectedSha, got $actualSha. Replace the AAR before continuing."
}

$backupDir = Join-Path $projectRoot ('.stage2-backup\' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Force -Path $backupDir | Out-Null
Copy-Item $mainActivity (Join-Path $backupDir 'MainActivity.kt')
Copy-Item $manifest (Join-Path $backupDir 'AndroidManifest.xml')
Copy-Item $appGradle (Join-Path $backupDir 'app.build.gradle.kts')

Copy-Item $activitySource (Join-Path (Split-Path $mainActivity -Parent) 'GigaAmTestActivity.kt') -Force

$encoding = New-Object System.Text.UTF8Encoding($true)
$mainText = [System.IO.File]::ReadAllText($mainActivity, [System.Text.Encoding]::UTF8)
if (-not $mainText.Contains('GigaAmTestActivity::class.java')) {
    $pattern = '(?m)^\s*root\.addView\(text\(\r?\n\s*"Перед ночным тестом:'
    $button = @'
        root.addView(makeButton("ТЕСТ РАСПОЗНАВАНИЯ GIGAAM-v4", Color.rgb(32, 132, 108)) {
            startActivity(Intent(this, GigaAmTestActivity::class.java))
        }.withTop(14))

'@
    $regex = [regex]::new($pattern)
    if (-not $regex.IsMatch($mainText)) {
        throw 'Could not find MainActivity insertion point. No source was changed beyond backup/new activity; edit MainActivity manually.'
    }
    $mainText = $regex.Replace($mainText, [System.Text.RegularExpressions.MatchEvaluator]{ param($m) $button + $m.Value }, 1)
    [System.IO.File]::WriteAllText($mainActivity, $mainText, $encoding)
}

$manifestText = [System.IO.File]::ReadAllText($manifest, [System.Text.Encoding]::UTF8)
if (-not $manifestText.Contains('GigaAmTestActivity')) {
    $serviceAnchor = '        <service'
    if (-not $manifestText.Contains($serviceAnchor)) { throw 'Could not find service insertion point in AndroidManifest.xml.' }
    $activityEntry = @"
        <activity
            android:name=".GigaAmTestActivity"
            android:exported="false"
            android:label="GigaAM-v4 ASR test" />

"@
    $manifestText = $manifestText.Replace($serviceAnchor, $activityEntry + $serviceAnchor)
    [System.IO.File]::WriteAllText($manifest, $manifestText, $encoding)
}

$gradleText = [System.IO.File]::ReadAllText($appGradle, [System.Text.Encoding]::UTF8)
if (-not $gradleText.Contains('sherpa-onnx-2.0.4.aar')) {
    $gradleText += @"

dependencies {
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
}
"@
}
if (-not $gradleText.Contains('abiFilters')) {
    $defaultConfigPattern = '(?m)^([ \t]*)defaultConfig\s*\{'
    $defaultConfigRegex = [regex]::new($defaultConfigPattern)
    if (-not $defaultConfigRegex.IsMatch($gradleText)) {
        throw 'Could not find android.defaultConfig block to set arm64-v8a ABI filter.'
    }
    $gradleText = $defaultConfigRegex.Replace($gradleText, [System.Text.RegularExpressions.MatchEvaluator]{
        param($m)
        $m.Value + "`r`n" + $m.Groups[1].Value + '    ndk {' + "`r`n" + $m.Groups[1].Value + '        abiFilters += setOf("arm64-v8a")' + "`r`n" + $m.Groups[1].Value + '    }'
    }, 1)
}
[System.IO.File]::WriteAllText($appGradle, $gradleText, $encoding)

Write-Host ''
Write-Host 'Stage 2 GigaAM-v4 integration files applied.' -ForegroundColor Green
Write-Host "AAR: $aarPath"
Write-Host "Backup: $backupDir"
Write-Host 'Next: run .\gradlew.bat assembleDebug'
