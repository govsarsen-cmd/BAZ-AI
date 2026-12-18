$ErrorActionPreference = 'Stop'

function Replace-ExactlyOnce {
    param(
        [Parameter(Mandatory = $true)][string]$Text,
        [Parameter(Mandatory = $true)][string]$Old,
        [Parameter(Mandatory = $true)][string]$New,
        [Parameter(Mandatory = $true)][string]$Label
    )
    $count = ([regex]::Matches($Text, [regex]::Escape($Old))).Count
    if ($count -ne 1) {
        throw "Flashlight patch stopped: '$Label' matched $count times; expected exactly 1. No source files were written."
    }
    return $Text.Replace($Old, $New)
}

$root = (Get-Location).Path
$sourcePath = Join-Path $root 'app\src\main\java\com\bazassistant\app\commands\LocalCommandEngine.kt'
if (-not (Test-Path -LiteralPath $sourcePath -PathType Leaf)) {
    throw "LocalCommandEngine.kt not found: $sourcePath. Run this script from the BAZ_AI_Starter project root."
}

$source = [System.IO.File]::ReadAllText($sourcePath, [System.Text.Encoding]::UTF8).Replace("`r`n", "`n")
if ($source.Contains('BAZ_FLASHLIGHT_COMMANDS')) {
    throw 'Flashlight commands are already installed. No files were changed.'
}
if (-not $source.Contains('BAZ_STAGE5_COMMAND_ENGINE')) {
    throw 'The Stage 5 command engine marker is missing. This does not look like the expected Stage 5 source. No files were changed.'
}

# Prepare all replacements in memory first. The script is ASCII-only for Windows PowerShell compatibility.
$importsOld = 'import android.media.AudioManager'
$importsNew = @'
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
'@
$updated = Replace-ExactlyOnce $source $importsOld $importsNew 'Camera2 imports'

$routeOld = '        if (isQuieter(text)) return adjustVolume(lower = true)'
$routeNew = @'
        if (isFlashlightOn(text)) return setFlashlight(enabled = true)
        if (isFlashlightOff(text)) return setFlashlight(enabled = false)

        if (isQuieter(text)) return adjustVolume(lower = true)
'@
$updated = Replace-ExactlyOnce $updated $routeOld $routeNew 'Flashlight command routing'

$functionMarker = '    private fun adjustVolume(lower: Boolean): CommandOutcome {'
$flashlightFunctions = @'
    // BAZ_FLASHLIGHT_COMMANDS
    private fun isFlashlightOn(text: String): Boolean = listOf(
        "\u0432\u043a\u043b\u044e\u0447\u0438 \u0444\u043e\u043d\u0430\u0440\u0438\u043a",
        "\u0432\u043a\u043b\u044e\u0447\u0438 \u0444\u043e\u043d\u0430\u0440\u044c",
        "\u0437\u0430\u0436\u0433\u0438 \u0444\u043e\u043d\u0430\u0440\u0438\u043a",
        "\u0437\u0430\u0436\u0433\u0438 \u0444\u043e\u043d\u0430\u0440\u044c",
        "\u0432\u043a\u043b\u044e\u0447\u0438 \u0432\u0441\u043f\u044b\u0448\u043a\u0443",
        "\u0444\u043e\u043d\u0430\u0440\u0438\u043a \u0432\u043a\u043b\u044e\u0447\u0438",
        "\u0444\u043e\u043d\u0430\u0440\u044c \u0432\u043a\u043b\u044e\u0447\u0438"
    ).any { text.contains(it) }

    private fun isFlashlightOff(text: String): Boolean = listOf(
        "\u0432\u044b\u043a\u043b\u044e\u0447\u0438 \u0444\u043e\u043d\u0430\u0440\u0438\u043a",
        "\u0432\u044b\u043a\u043b\u044e\u0447\u0438 \u0444\u043e\u043d\u0430\u0440\u044c",
        "\u043f\u043e\u0433\u0430\u0441\u0438 \u0444\u043e\u043d\u0430\u0440\u0438\u043a",
        "\u043f\u043e\u0433\u0430\u0441\u0438 \u0444\u043e\u043d\u0430\u0440\u044c",
        "\u0432\u044b\u043a\u043b\u044e\u0447\u0438 \u0432\u0441\u043f\u044b\u0448\u043a\u0443",
        "\u0444\u043e\u043d\u0430\u0440\u0438\u043a \u0432\u044b\u043a\u043b\u044e\u0447\u0438",
        "\u0444\u043e\u043d\u0430\u0440\u044c \u0432\u044b\u043a\u043b\u044e\u0447\u0438"
    ).any { text.contains(it) }

    private fun setFlashlight(enabled: Boolean): CommandOutcome {
        val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return outcome(false,
                "\u0421\u043b\u0443\u0436\u0431\u0430 \u043a\u0430\u043c\u0435\u0440\u044b \u043d\u0435\u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430.",
                "\u0421\u043b\u0443\u0436\u0431\u0430 \u043a\u0430\u043c\u0435\u0440\u044b \u043d\u0435\u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430.")

        return try {
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return outcome(false,
                "\u041d\u0430 \u044d\u0442\u043e\u043c \u0443\u0441\u0442\u0440\u043e\u0439\u0441\u0442\u0432\u0435 \u043d\u0435 \u043d\u0430\u0439\u0434\u0435\u043d\u0430 \u0432\u0441\u043f\u044b\u0448\u043a\u0430.",
                "\u041d\u0430 \u044d\u0442\u043e\u043c \u0443\u0441\u0442\u0440\u043e\u0439\u0441\u0442\u0432\u0435 \u043d\u0435\u0442 \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u043e\u0433\u043e \u0444\u043e\u043d\u0430\u0440\u0438\u043a\u0430.")

            cameraManager.setTorchMode(cameraId, enabled)
            if (enabled) {
                outcome(true,
                    "\u0424\u043e\u043d\u0430\u0440\u0438\u043a \u0432\u043a\u043b\u044e\u0447\u0451\u043d.",
                    "\u0412\u043a\u043b\u044e\u0447\u0438\u043b \u0444\u043e\u043d\u0430\u0440\u0438\u043a.")
            } else {
                outcome(true,
                    "\u0424\u043e\u043d\u0430\u0440\u0438\u043a \u0432\u044b\u043a\u043b\u044e\u0447\u0435\u043d.",
                    "\u0412\u044b\u043a\u043b\u044e\u0447\u0438\u043b \u0444\u043e\u043d\u0430\u0440\u0438\u043a.")
            }
        } catch (e: CameraAccessException) {
            val message = if (e.reason == CameraAccessException.CAMERA_IN_USE ||
                e.reason == CameraAccessException.MAX_CAMERAS_IN_USE) {
                "\u041a\u0430\u043c\u0435\u0440\u0430 \u0441\u0435\u0439\u0447\u0430\u0441 \u0437\u0430\u043d\u044f\u0442\u0430. \u0417\u0430\u043a\u0440\u043e\u0439 \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0435 \u043a\u0430\u043c\u0435\u0440\u044b \u0438 \u043f\u043e\u0432\u0442\u043e\u0440\u0438 \u043a\u043e\u043c\u0430\u043d\u0434\u0443."
            } else {
                "\u041d\u0435 \u0443\u0434\u0430\u043b\u043e\u0441\u044c \u043f\u043e\u043b\u0443\u0447\u0438\u0442\u044c \u0434\u043e\u0441\u0442\u0443\u043f \u043a \u0432\u0441\u043f\u044b\u0448\u043a\u0435. \u041f\u043e\u043f\u0440\u043e\u0431\u0443\u0439 \u0435\u0449\u0451 \u0440\u0430\u0437."
            }
            outcome(false, message, message)
        } catch (_: SecurityException) {
            outcome(false,
                "\u0414\u043e\u0441\u0442\u0443\u043f \u043a \u043a\u0430\u043c\u0435\u0440\u0435 \u0437\u0430\u0431\u043b\u043e\u043a\u0438\u0440\u043e\u0432\u0430\u043d \u0441\u0438\u0441\u0442\u0435\u043c\u043e\u0439.",
                "\u0414\u043e\u0441\u0442\u0443\u043f \u043a \u043a\u0430\u043c\u0435\u0440\u0435 \u0437\u0430\u0431\u043b\u043e\u043a\u0438\u0440\u043e\u0432\u0430\u043d.")
        } catch (_: IllegalArgumentException) {
            outcome(false,
                "\u042d\u0442\u0430 \u0432\u0441\u043f\u044b\u0448\u043a\u0430 \u043d\u0435 \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430.",
                "\u042d\u0442\u0430 \u0432\u0441\u043f\u044b\u0448\u043a\u0430 \u043d\u0435 \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430.")
        } catch (_: Exception) {
            outcome(false,
                "\u041d\u0435 \u0443\u0434\u0430\u043b\u043e\u0441\u044c \u0443\u043f\u0440\u0430\u0432\u0438\u0442\u044c \u0444\u043e\u043d\u0430\u0440\u0438\u043a\u043e\u043c.",
                "\u041d\u0435 \u0443\u0434\u0430\u043b\u043e\u0441\u044c \u0443\u043f\u0440\u0430\u0432\u0438\u0442\u044c \u0444\u043e\u043d\u0430\u0440\u0438\u043a\u043e\u043c.")
        }
    }

'@
$updated = Replace-ExactlyOnce $updated $functionMarker ($flashlightFunctions + $functionMarker) 'Flashlight helper functions'

$oldCapabilities = @'
                "\u0421\u0435\u0439\u0447\u0430\u0441 \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u044b \u0442\u0430\u0439\u043c\u0435\u0440, \u0433\u0440\u043e\u043c\u043a\u043e\u0441\u0442\u044c, \u0437\u0430\u043f\u0443\u0441\u043a Telegram, YouTube \u0438 SoundCloud, \u0430 \u0442\u0430\u043a\u0436\u0435 \u043a\u043e\u0440\u043e\u0442\u043a\u0438\u0439 \u0434\u0438\u0430\u043b\u043e\u0433.",
                "\u0421\u0435\u0439\u0447\u0430\u0441 \u044f \u0443\u043c\u0435\u044e \u0441\u0442\u0430\u0432\u0438\u0442\u044c \u0442\u0430\u0439\u043c\u0435\u0440, \u043c\u0435\u043d\u044f\u0442\u044c \u0433\u0440\u043e\u043c\u043a\u043e\u0441\u0442\u044c, \u043e\u0442\u043a\u0440\u044b\u0432\u0430\u0442\u044c Telegram, YouTube \u0438 SoundCloud, \u0430 \u0442\u0430\u043a\u0436\u0435 \u043e\u0442\u0432\u0435\u0447\u0430\u0442\u044c \u043d\u0430 \u043f\u0440\u043e\u0441\u0442\u044b\u0435 \u043f\u0440\u0438\u0432\u0435\u0442\u0441\u0442\u0432\u0438\u044f.")
'@
$oldCapabilities = [regex]::Unescape($oldCapabilities)
$newCapabilities = @'
                "\u0421\u0435\u0439\u0447\u0430\u0441 \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u044b \u0442\u0430\u0439\u043c\u0435\u0440, \u0433\u0440\u043e\u043c\u043a\u043e\u0441\u0442\u044c, \u0444\u043e\u043d\u0430\u0440\u0438\u043a, \u0437\u0430\u043f\u0443\u0441\u043a Telegram, YouTube \u0438 SoundCloud, \u0430 \u0442\u0430\u043a\u0436\u0435 \u043a\u043e\u0440\u043e\u0442\u043a\u0438\u0439 \u0434\u0438\u0430\u043b\u043e\u0433.",
                "\u0421\u0435\u0439\u0447\u0430\u0441 \u044f \u0443\u043c\u0435\u044e \u0441\u0442\u0430\u0432\u0438\u0442\u044c \u0442\u0430\u0439\u043c\u0435\u0440, \u0432\u043a\u043b\u044e\u0447\u0430\u0442\u044c \u0438 \u0432\u044b\u043a\u043b\u044e\u0447\u0430\u0442\u044c \u0444\u043e\u043d\u0430\u0440\u0438\u043a, \u043c\u0435\u043d\u044f\u0442\u044c \u0433\u0440\u043e\u043c\u043a\u043e\u0441\u0442\u044c, \u043e\u0442\u043a\u0440\u044b\u0432\u0430\u0442\u044c Telegram, YouTube \u0438 SoundCloud, \u0430 \u0442\u0430\u043a\u0436\u0435 \u043e\u0442\u0432\u0435\u0447\u0430\u0442\u044c \u043d\u0430 \u043f\u0440\u043e\u0441\u0442\u044b\u0435 \u043f\u0440\u0438\u0432\u0435\u0442\u0441\u0442\u0432\u0438\u044f.")
'@
$newCapabilities = [regex]::Unescape($newCapabilities)
$updated = Replace-ExactlyOnce $updated $oldCapabilities $newCapabilities 'Supported commands description'

# All checks passed. Make a timestamped backup, then write only LocalCommandEngine.kt.
$backupRoot = Join-Path $root '.stage5-backup'
New-Item -ItemType Directory -Path $backupRoot -Force | Out-Null
$backupDir = Join-Path $backupRoot ('flashlight-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
Copy-Item -LiteralPath $sourcePath -Destination $backupDir
[System.IO.File]::WriteAllText($sourcePath, $updated, [System.Text.UTF8Encoding]::new($false))

Write-Host 'Flashlight commands added to LocalCommandEngine.kt.'
Write-Host 'Backup created in:' $backupDir
Write-Host 'No other source files were modified.'
