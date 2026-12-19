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

    fun copyToTarget(uri: android.net.Uri, targetName: String, minBytes: Long, onResult: (Boolean, String) -> Unit) {
        scope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) {
                try {
                    val directory = File(context.filesDir, "models/gigaam-v4").apply { mkdirs() }
                    val target = File(directory, targetName)
                    val temporary = File(directory, "$targetName.installing")
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Не удалось открыть выбранный файл.")
                    input.use { source -> FileOutputStream(temporary).use { output -> source.copyTo(output) } }
                    if (temporary.length() < minBytes) {
                        temporary.delete()
                        throw IllegalArgumentException("Файл слишком маленький или выбран не тот файл.")
                    }
                    if (target.exists() && !target.delete()) throw IllegalStateException("Не удалось заменить старый файл.")
                    if (!temporary.renameTo(target)) throw IllegalStateException("Не удалось сохранить файл.")
                    target.length()
                } catch (error: Exception) {
                    -1L to (error.message ?: "Ошибка копирования")
                }
            }
            busy = false
            if (result is Long && result >= minBytes) {
                onResult(true, "Файл $targetName установлен.")
            } else {
                val message = if (result is Pair<*, *>) result.second.toString() else "Не удалось установить файл."
                onResult(false, message)
            }
        }
    }

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyToTarget(uri, "model.int8.onnx", 100_000_000L) { ok, message -> modelReady = ok; status = message }
    }
    val tokensPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyToTarget(uri, "tokens.txt", 100L) { ok, message -> tokensReady = ok; status = message }
    }
    val vadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyToTarget(uri, "silero_vad.int8.onnx", 50_000L) { ok, message -> vadReady = ok; status = message }
    }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.Start
    ) {
        TextButton(onClick = onBack) { Text("‹ Назад") }
        Text("Установить модель", style = MaterialTheme.typography.headlineMedium)
        Text("Модель GigaAM-v4 и Silero VAD нужны для офлайн-распознавания. Выбранные файлы копируются сюда: files/models/gigaam-v4/.")
        InstallFileRow("GigaAM-v4 · model.int8.onnx", modelReady) { modelPicker.launch(arrayOf("*/*")) }
        InstallFileRow("Токены · tokens.txt", tokensReady) { tokensPicker.launch(arrayOf("text/plain", "*/*")) }
        InstallFileRow("Silero VAD · silero_vad.int8.onnx", vadReady) { vadPicker.launch(arrayOf("*/*")) }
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
private fun InstallFileRow(title: String, ready: Boolean, onChoose: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(if (ready) "Скопирован" else "Не выбран", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = onChoose) { Text(if (ready) "Заменить" else "Выбрать") }
        }
    }
}
