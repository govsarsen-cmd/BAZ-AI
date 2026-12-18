$ErrorActionPreference = 'Stop'

$root = (Get-Location).Path
$manifestPath = Join-Path $root 'app\src\main\AndroidManifest.xml'
$commandPath = Join-Path $root 'app\src\main\java\com\bazassistant\app\commands\LocalCommandEngine.kt'

if (-not (Test-Path -LiteralPath $manifestPath -PathType Leaf)) {
    throw "Не найден AndroidManifest.xml: $manifestPath. Запусти скрипт из корня BAZ_AI_Starter."
}
if (-not (Test-Path -LiteralPath $commandPath -PathType Leaf)) {
    throw 'Не найден LocalCommandEngine.kt. Сначала установи Stage 5.'
}

$manifest = [System.IO.File]::ReadAllText($manifestPath).Replace("`r`n", "`n")
$permission = '    <uses-permission android:name="com.android.alarm.permission.SET_ALARM" />'

if ($manifest.Contains($permission)) {
    Write-Host 'Разрешение SET_ALARM уже добавлено. Ничего менять не нужно.' -ForegroundColor Green
    exit 0
}

$anchor = '    <uses-permission android:name="android.permission.RECORD_AUDIO" />'
$count = ([regex]::Matches($manifest, [regex]::Escape($anchor))).Count
if ($count -ne 1) {
    throw "Исправление остановлено: строка RECORD_AUDIO найдена $count раз вместо одного. Файлы не изменены."
}
if (-not $manifest.Contains('<application')) {
    throw 'Исправление остановлено: не найден блок application. Файл не изменён.'
}

$updatedManifest = $manifest.Replace($anchor, $anchor + "`n" + $permission)
if (([regex]::Matches($updatedManifest, [regex]::Escape($permission))).Count -ne 1) {
    throw 'Проверка нового AndroidManifest.xml не пройдена. Файл не изменён.'
}

$backupDir = Join-Path $root ('.stage5-backup\timer-permission-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
Copy-Item -LiteralPath $manifestPath -Destination $backupDir
[System.IO.File]::WriteAllText($manifestPath, $updatedManifest, [System.Text.UTF8Encoding]::new($false))

Write-Host ''
Write-Host 'Исправление таймера Stage 5 применено.' -ForegroundColor Green
Write-Host 'Добавлено разрешение SET_ALARM для Android ACTION_SET_TIMER.'
Write-Host "Резервная копия: $backupDir"
Write-Host 'Изменён только AndroidManifest.xml. Kotlin-код, модели и Stage 1–4 не затронуты.'
Write-Host ''
Write-Host 'Теперь собери APK:' -ForegroundColor Cyan
Write-Host '.\gradlew.bat assembleDebug'
