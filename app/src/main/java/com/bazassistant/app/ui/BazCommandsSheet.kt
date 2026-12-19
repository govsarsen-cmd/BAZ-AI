package com.bazassistant.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private data class BazCommandExample(val title: String, val phrase: String, val available: Boolean = true)

private val bazCommandCatalog = listOf(
    "Время и таймеры" to listOf(
        BazCommandExample("Поставить таймер", "Поставь таймер на 10 минут"),
        BazCommandExample("Спросить время", "Который час?")
    ),
    "Управление телефоном" to listOf(
        BazCommandExample("Включить фонарик", "Включи фонарик"),
        BazCommandExample("Изменить громкость", "Сделай громче")
    ),
    "Приложения и музыка" to listOf(
        BazCommandExample("Открыть Telegram", "Открой Telegram"),
        BazCommandExample("Открыть YouTube", "Открой YouTube"),
        BazCommandExample("Открыть SoundCloud", "Открой SoundCloud")
    ),
    "Скоро" to listOf(
        BazCommandExample("Сценарии по расписанию", "Запусти мой утренний сценарий", false),
        BazCommandExample("Управление умным домом", "Включи свет в комнате", false),
        BazCommandExample("Глубокая интеграция с приложениями", "Прочитай новые сообщения", false)
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BazCommandsSheet(onTry: (String) -> Unit) {
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(horizontal = 22.dp),
        contentPadding = PaddingValues(bottom = 34.dp)
    ) {
        item {
            Text("Что я умею", style = MaterialTheme.typography.headlineMedium)
            Text("Нажми «Попробовать», чтобы отправить фразу в локальный обработчик команд.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
        }
        bazCommandCatalog.forEach { (group, commands) ->
            item {
                Text(group, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = 10.dp))
            }
            items(commands) { command ->
                Surface(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.large,
                    tonalElevation = 1.dp
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(command.title, style = MaterialTheme.typography.titleSmall)
                            Text(command.phrase, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (!command.available) Text("Скоро", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                        }
                        Button(onClick = { onTry(command.phrase) }, enabled = command.available) {
                            Text("Попробовать")
                        }
                    }
                }
            }
        }
    }
}
