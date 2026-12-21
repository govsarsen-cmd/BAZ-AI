package com.bazassistant.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

internal object BazModelInstallValidation {
    const val MODEL_NAME = "model.int8.onnx"
    const val MODEL_MIN_BYTES = 100_000_000L
    const val MODEL_MAX_BYTES = 2_000_000_000L

    const val TOKENS_NAME = "tokens.txt"
    const val TOKENS_MIN_BYTES = 100L
    const val TOKENS_MAX_BYTES = 20_000_000L

    const val VAD_NAME = "silero_vad.int8.onnx"
    const val VAD_MIN_BYTES = 50_000L
    const val VAD_MAX_BYTES = 2_000_000L

    fun isValidSize(size: Long, minBytes: Long, maxBytes: Long): Boolean =
        size in minBytes..maxBytes

    fun isReady(file: File, minBytes: Long, maxBytes: Long): Boolean =
        file.isFile && isValidSize(file.length(), minBytes, maxBytes)

    fun isModelReady(file: File): Boolean = isReady(file, MODEL_MIN_BYTES, MODEL_MAX_BYTES)
    fun isTokensReady(file: File): Boolean = isReady(file, TOKENS_MIN_BYTES, TOKENS_MAX_BYTES)
    fun isVadReady(file: File): Boolean = isReady(file, VAD_MIN_BYTES, VAD_MAX_BYTES)
}

@Composable
fun BazModelInstallScreen(
    onBack: () -> Unit,
    onInstalled: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var modelReady by remember { mutableStateOf(BazModelInstallValidation.isModelReady(File(context.filesDir, "models/gigaam-v4/${BazModelInstallValidation.MODEL_NAME}"))) }
    var tokensReady by remember { mutableStateOf(BazModelInstallValidation.isTokensReady(File(context.filesDir, "models/gigaam-v4/${BazModelInstallValidation.TOKENS_NAME}"))) }
    var vadReady by remember { mutableStateOf(BazModelInstallValidation.isVadReady(File(context.filesDir, "models/gigaam-v4/${BazModelInstallValidation.VAD_NAME}"))) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Выбери три файла модели. Они будут скопированы во внутреннюю память приложения.") }

    fun copyToTarget(
        uri: android.net.Uri,
        targetName: String,
        minBytes: Long,
        maxBytes: Long,
        onResult: (Boolean, String) -> Unit
    ) {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val directory = File(context.filesDir, "models/gigaam-v4").apply { mkdirs() }
                val target = File(directory, targetName)
                val temporary = File(directory, "$targetName.installing")
                val backup = File(directory, "$targetName.previous")
                try {
                    // Recover the previous good file if the process was interrupted mid-replace.
                    if (!target.exists() && backup.exists() && !backup.renameTo(target)) {
                        throw IllegalStateException("Не удалось восстановить предыдущий файл $targetName.")
                    }

                    context.contentResolver.openInputStream(uri)?.use { source ->
                        FileOutputStream(temporary).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var total = 0L
                            while (true) {
                                val count = source.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                total += count
                                if (total > maxBytes) {
                                    throw IllegalArgumentException("Файл $targetName превышает допустимый размер.")
                                }
                                output.write(buffer, 0, count)
                            }
                            output.fd.sync()
                        }
                    } ?: throw IllegalStateException("Не удалось открыть выбранный файл.")

                    val fileSize = temporary.length()
                    if (fileSize < minBytes || fileSize > maxBytes) {
                        throw IllegalArgumentException("Размер файла $targetName не подходит.")
                    }

                    // Keep the installed version until the replacement file is fully copied
                    // and validated. Restore it if the final rename fails.
                    if (backup.exists() && !backup.delete()) {
                        throw IllegalStateException("Не удалось очистить резервную копию $targetName.")
                    }
                    val hadPrevious = target.exists()
                    if (hadPrevious && !target.renameTo(backup)) {
                        throw IllegalStateException("Не удалось сохранить предыдущую версию $targetName.")
                    }
                    if (!temporary.renameTo(target)) {
                        val restored = !hadPrevious || backup.renameTo(target)
                        throw IllegalStateException(
                            if (restored) "Не удалось сохранить новый файл $targetName. Старая версия восстановлена."
                            else "Не удалось сохранить новый файл и восстановить резервную копию $targetName."
                        )
                    }
                    if (backup.exists()) backup.delete()
                    true to "Файл $targetName установлен."
                } catch (error: Exception) {
                    temporary.delete()
                    false to (error.message ?: "Ошибка копирования")
                } finally {
                    if (temporary.exists()) temporary.delete()
                }
            }
            busy = false
            onResult(result.first, result.second)
        }
    }

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyToTarget(
            uri,
            BazModelInstallValidation.MODEL_NAME,
            BazModelInstallValidation.MODEL_MIN_BYTES,
            BazModelInstallValidation.MODEL_MAX_BYTES
        ) { _, message ->
            val file = File(context.filesDir, "models/gigaam-v4/${BazModelInstallValidation.MODEL_NAME}")
            modelReady = BazModelInstallValidation.isModelReady(file)
            status = message
        }
    }
    val tokensPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyToTarget(
            uri,
            BazModelInstallValidation.TOKENS_NAME,
            BazModelInstallValidation.TOKENS_MIN_BYTES,
            BazModelInstallValidation.TOKENS_MAX_BYTES
        ) { _, message ->
            val file = File(context.filesDir, "models/gigaam-v4/${BazModelInstallValidation.TOKENS_NAME}")
            tokensReady = BazModelInstallValidation.isTokensReady(file)
            status = message
        }
    }
    val vadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyToTarget(
            uri,
            BazModelInstallValidation.VAD_NAME,
            BazModelInstallValidation.VAD_MIN_BYTES,
            BazModelInstallValidation.VAD_MAX_BYTES
        ) { _, message ->
            val file = File(context.filesDir, "models/gigaam-v4/${BazModelInstallValidation.VAD_NAME}")
            vadReady = BazModelInstallValidation.isVadReady(file)
            status = message
        }
    }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.Start
    ) {
        TextButton(onClick = onBack) { Text("‹ Назад") }
        Text("Установить модель", style = MaterialTheme.typography.headlineMedium)
        Text("Модель GigaAM-v4 и Silero VAD нужны для офлайн-распознавания. Выбранные файлы копируются сюда: files/models/gigaam-v4/.")
        InstallFileRow("GigaAM-v4 · model.int8.onnx", modelReady, enabled = !busy) { modelPicker.launch(arrayOf("*/*")) }
        InstallFileRow("Токены · tokens.txt", tokensReady, enabled = !busy) { tokensPicker.launch(arrayOf("text/plain", "*/*")) }
        InstallFileRow("Silero VAD · silero_vad.int8.onnx", vadReady, enabled = !busy) { vadPicker.launch(arrayOf("*/*")) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            onClick = onInstalled,
            enabled = modelReady && tokensReady && vadReady && !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Готово · загрузить модель") }
        Text("Файлы остаются на устройстве. Ничего не отправляется в сеть.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InstallFileRow(title: String, ready: Boolean, enabled: Boolean, onChoose: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(if (ready) "Скопирован" else "Не выбран", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = onChoose, enabled = enabled) { Text(if (ready) "Заменить" else "Выбрать") }
        }
    }
}
