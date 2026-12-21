package com.bazassistant.app.ui

import android.provider.OpenableColumns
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
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Composable
fun BazModelInstallScreen(
    onBack: () -> Unit,
    onInstalled: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var modelReady by remember { mutableStateOf(File(context.filesDir, "models/gigaam-v4/model.int8.onnx").let { it.isFile && it.length() > 100_000_000L }) }
    var tokensReady by remember { mutableStateOf(File(context.filesDir, "models/gigaam-v4/tokens.txt").let { it.isFile && it.length() >= 100L }) }
    var vadReady by remember { mutableStateOf(File(context.filesDir, "models/gigaam-v4/silero_vad.int8.onnx").let { it.isFile && it.length() in 50_000L..2_000_000L }) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Выбери три файла модели. Они будут скопированы во внутреннюю память приложения.") }

    fun queryDisplayName(uri: android.net.Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null else {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            }
        }

    fun copyToTarget(uri: android.net.Uri, targetName: String, minBytes: Long, onResult: (Boolean, String) -> Unit) {
        scope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) {
                try {
                    val directory = File(context.filesDir, "models/gigaam-v4").apply { mkdirs() }
                    val target = File(directory, targetName)
                    val temporary = File(directory, "$targetName.installing")
                    temporary.delete()

                    val displayName = queryDisplayName(uri).orEmpty()
                    val expectedExtension = if (targetName == "tokens.txt") ".txt" else ".onnx"
                    require(displayName.isBlank() || displayName.endsWith(expectedExtension, ignoreCase = true)) {
                        "Выбран файл «$displayName». Нужен файл с расширением $expectedExtension."
                    }

                    val maximumBytes = when (targetName) {
                        "model.int8.onnx" -> 1_000_000_000L
                        "tokens.txt" -> 10_000_000L
                        "silero_vad.int8.onnx" -> 2_000_000L
                        else -> throw IllegalArgumentException("Неизвестный тип файла модели.")
                    }

                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Не удалось открыть выбранный файл.")
                    var copiedBytes = 0L
                    input.use { source ->
                        FileOutputStream(temporary).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = source.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                copiedBytes += count
                                if (copiedBytes > maximumBytes) {
                                    throw IllegalArgumentException("Файл слишком большой. Максимум: 1 ГБ для модели, 10 МБ для токенов и 2 МБ для VAD.")
                                }
                                output.write(buffer, 0, count)
                            }
                            output.fd.sync()
                        }
                    }

                    if (copiedBytes < minBytes) {
                        throw IllegalArgumentException("Файл слишком маленький или выбран не тот файл.")
                    }
                    if (targetName == "tokens.txt") {
                        val tokenText = temporary.readText(Charsets.UTF_8)
                        if (tokenText.isBlank() || '\u0000' in tokenText || tokenText.lineSequence().count() < 2) {
                            throw IllegalArgumentException("Файл tokens.txt не похож на текстовый словарь модели.")
                        }
                    }

                    // Replace the previous model atomically where the filesystem supports it.
                    // A failed copy/validation never deletes the last working model.
                    try {
                        Files.move(
                            temporary.toPath(),
                            target.toPath(),
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                    true to "Файл $targetName установлен."
                } catch (error: Exception) {
                    File(File(context.filesDir, "models/gigaam-v4"), "$targetName.installing").delete()
                    false to (error.message ?: "Ошибка копирования")
                }
            }
            busy = false
            onResult(result.first, result.second)
        }
    }

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyToTarget(uri, "model.int8.onnx", 100_000_000L) { _, message ->
            val file = File(context.filesDir, "models/gigaam-v4/model.int8.onnx")
            modelReady = file.isFile && file.length() > 100_000_000L
            status = message
        }
    }
    val tokensPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyToTarget(uri, "tokens.txt", 100L) { _, message ->
            val file = File(context.filesDir, "models/gigaam-v4/tokens.txt")
            tokensReady = file.isFile && file.length() >= 100L
            status = message
        }
    }
    val vadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyToTarget(uri, "silero_vad.int8.onnx", 50_000L) { _, message ->
            val file = File(context.filesDir, "models/gigaam-v4/silero_vad.int8.onnx")
            vadReady = file.isFile && file.length() in 50_000L..2_000_000L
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
