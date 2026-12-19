package com.bazassistant.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bazassistant.app.MainActivity
import com.bazassistant.app.ai.AiSettingsActivity
import com.bazassistant.app.music.MusicActivity

class BazHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialStyle = BazUiPrefs.style(this)
        val initialDark = BazUiPrefs.darkMode(this)
        val initialReduceMotion = BazUiPrefs.reduceMotion(this)
        val showOnboarding = !BazUiPrefs.onboardingDone(this)

        setContent {
            var style by rememberSaveable { mutableStateOf(initialStyle) }
            var darkMode by rememberSaveable { mutableStateOf(initialDark) }
            var reduceMotion by rememberSaveable { mutableStateOf(initialReduceMotion) }
            var page by rememberSaveable {
                mutableStateOf(if (showOnboarding) BazPage.ONBOARDING else BazPage.HOME)
            }

            BazTheme(style, darkMode, reduceMotion) {
                BazRoot(
                    page = page,
                    onPage = { page = it },
                    style = style,
                    onStyle = {
                        style = it
                        BazUiPrefs.saveStyle(this, it)
                    },
                    darkMode = darkMode,
                    onDarkMode = {
                        darkMode = it
                        BazUiPrefs.saveDarkMode(this, it)
                    },
                    reduceMotion = reduceMotion,
                    onReduceMotion = {
                        reduceMotion = it
                        BazUiPrefs.saveReduceMotion(this, it)
                    },
                    onFinishOnboarding = {
                        BazUiPrefs.completeOnboarding(this)
                        page = BazPage.HOME
                    },
                    onDeveloperMode = {
                        startActivity(Intent(this, MainActivity::class.java))
                    },
                    onAiSettings = {
                        startActivity(Intent(this, AiSettingsActivity::class.java))
                    },
                    onMusic = {
                        startActivity(Intent(this, MusicActivity::class.java))
                    }
                )
            }
        }
    }
}

private enum class BazPage { HOME, COMMANDS, SETTINGS, ONBOARDING }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BazRoot(
    page: BazPage,
    onPage: (BazPage) -> Unit,
    style: BazStyle,
    onStyle: (BazStyle) -> Unit,
    darkMode: Boolean,
    onDarkMode: (Boolean) -> Unit,
    reduceMotion: Boolean,
    onReduceMotion: (Boolean) -> Unit,
    onFinishOnboarding: () -> Unit,
    onDeveloperMode: () -> Unit,
    onAiSettings: () -> Unit,
    onMusic: () -> Unit
) {
    BackHandler(enabled = page != BazPage.HOME) {
        onPage(if (page == BazPage.ONBOARDING) BazPage.HOME else BazPage.HOME)
    }

    val title = when (page) {
        BazPage.HOME -> "БАЗ"
        BazPage.COMMANDS -> "Что я умею"
        BazPage.SETTINGS -> "Настройки"
        BazPage.ONBOARDING -> "Добро пожаловать"
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(title, fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            if (page != BazPage.ONBOARDING) {
                NavigationBar {
                    NavigationBarItem(
                        selected = page == BazPage.HOME,
                        onClick = { onPage(BazPage.HOME) },
                        icon = { Text("◉") },
                        label = { Text("Главная") }
                    )
                    NavigationBarItem(
                        selected = page == BazPage.COMMANDS,
                        onClick = { onPage(BazPage.COMMANDS) },
                        icon = { Text("⌘") },
                        label = { Text("Команды") }
                    )
                    NavigationBarItem(
                        selected = page == BazPage.SETTINGS,
                        onClick = { onPage(BazPage.SETTINGS) },
                        icon = { Text("⚙") },
                        label = { Text("Настройки") }
                    )
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets)) {
            when (page) {
                BazPage.HOME -> HomeScreen(onCommands = { onPage(BazPage.COMMANDS) }, onMusic = onMusic)
                BazPage.COMMANDS -> CommandsScreen()
                BazPage.SETTINGS -> SettingsScreen(
                    style, onStyle, darkMode, onDarkMode, reduceMotion, onReduceMotion,
                    onDeveloperMode, onAiSettings
                )
                BazPage.ONBOARDING -> OnboardingScreen(onFinishOnboarding)
            }
        }
    }
}

@Composable
private fun HomeScreen(onCommands: () -> Unit, onMusic: () -> Unit) {
    val context = LocalContext.current
    var voiceLevel by remember { mutableFloatStateOf(0.18f) }
    val orbScale by animateFloatAsState(
        targetValue = if (voiceLevel > 0.5f) 1.06f else 1f,
        animationSpec = tween(650, easing = FastOutSlowInEasing),
        label = "orbScale"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 18.dp, bottom = 28.dp)
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill("Распознавание готово", true)
                StatusPill("Облачный ИИ: выкл", false)
            }
            Spacer(Modifier.height(32.dp))
            Canvas(Modifier.size(208.dp)) {
                val radius = size.minDimension * 0.42f * orbScale
                drawCircle(
                    brush = Brush.linearGradient(
                        listOf(Color(0xFF69B7FF), Color(0xFF496BE8), Color(0xFF9B83F5))
                    ),
                    radius = radius,
                    center = center
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.18f),
                    radius = radius * 0.55f,
                    center = androidx.compose.ui.geometry.Offset(center.x - radius * 0.18f, center.y - radius * 0.2f)
                )
            }
            Spacer(Modifier.height(24.dp))
            Text("Я БАЗ. Чем помочь?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Новый интерфейс подключается поэтапно. Голосовой контроллер — следующий этап.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(22.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text("Попробуй", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    Suggestion("Поставь таймер на 10 минут")
                    Suggestion("Включи фонарик")
                    Suggestion("Открой Telegram")
                    TextButton(onClick = onCommands) { Text("Все команды") }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onMusic) { Text("♫ Музыка") }
                Button(onClick = { voiceLevel = if (voiceLevel < 0.5f) 0.72f else 0.18f }) {
                    Text("Предпросмотр шара")
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Кнопка голосового управления появится после подключения AssistantController.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun StatusPill(label: String, ready: Boolean) {
    Row(
        modifier = Modifier.clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(if (ready) Color(0xFF34C759) else MaterialTheme.colorScheme.outline))
        Spacer(Modifier.width(7.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Suggestion(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("✦", color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun CommandsScreen() {
    val groups = listOf(
        "Телефон" to listOf("Включи фонарик", "Сделай громче", "Открой настройки"),
        "Время" to listOf("Поставь таймер на 10 минут", "Который час?"),
        "Приложения" to listOf("Открой Telegram", "Открой YouTube"),
        "Медиа" to listOf("Включи музыку из телефона", "Следующий трек", "Пауза")
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)
    ) {
        groups.forEach { (heading, commands) ->
            item {
                Text(
                    heading,
                    modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        commands.forEachIndexed { index, command ->
                            Text(command, Modifier.fillMaxWidth().padding(vertical = 14.dp))
                            if (index != commands.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
        item {
            Text(
                "Каталог будет расширен после подключения обработчика команд нового интерфейса.",
                Modifier.padding(12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun SettingsScreen(
    style: BazStyle,
    onStyle: (BazStyle) -> Unit,
    darkMode: Boolean,
    onDarkMode: (Boolean) -> Unit,
    reduceMotion: Boolean,
    onReduceMotion: (Boolean) -> Unit,
    onDeveloperMode: () -> Unit,
    onAiSettings: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 28.dp)
    ) {
        item { SettingsGroupTitle("Оформление") }
        item {
            SettingsCard {
                Text("Стиль интерфейса", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onStyle(BazStyle.CLEAN) }, enabled = style != BazStyle.CLEAN) { Text("iOS-стиль") }
                    Button(onClick = { onStyle(BazStyle.MATERIAL) }, enabled = style != BazStyle.MATERIAL) { Text("Material You") }
                }
                Text("Авто использует Material You.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                SettingSwitch("Тёмная тема", darkMode, onDarkMode)
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                SettingSwitch("Меньше анимаций", reduceMotion, onReduceMotion)
            }
        }
        item { SettingsGroupTitle("Облачный ИИ") }
        item {
            SettingsCard {
                Text("Провайдер и модель", fontWeight = FontWeight.SemiBold)
                Text(
                    "Настройка ключей и выбор модели остаются в старом экране настроек.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                TextButton(onClick = onAiSettings) { Text("Модель и ключи") }
            }
        }
        item { SettingsGroupTitle("Режим разработчика") }
        item {
            SettingsCard {
                Text("Старые экраны BAZ", fontWeight = FontWeight.SemiBold)
                Text(
                    "Открывает прежний интерфейс с тестами и диагностикой. Новый интерфейс останется в стеке.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Button(onClick = onDeveloperMode) { Text("Открыть режим разработчика") }
            }
        }
        item {
            Text(
                "Другие разделы настроек будут добавлены на следующем этапе.",
                Modifier.padding(12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun SettingsGroupTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp),
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label)
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun OnboardingScreen(onFinish: () -> Unit) {
    var step by rememberSaveable { mutableStateOf(0) }
    val pages = listOf(
        "Личный помощник" to "БАЗ помогает выполнять команды и отвечать на вопросы.",
        "Голосовое управление" to "Для распознавания речи понадобится доступ к микрофону. Запись звука на диск не ведётся.",
        "Облачный ИИ — по желанию" to "Облачные ответы будут выключены, пока ты сам не включишь их и не дашь согласие."
    )
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("БАЗ", fontSize = 42.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(28.dp))
        Text(pages[step].first, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(12.dp))
        Text(pages[step].second, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(30.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            pages.indices.forEach { index ->
                Box(
                    Modifier.size(if (index == step) 22.dp else 8.dp, 8.dp)
                        .clip(CircleShape)
                        .background(if (index == step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                )
            }
        }
        Spacer(Modifier.height(28.dp))
        Button(onClick = { if (step < pages.lastIndex) step++ else onFinish() }) {
            Text(if (step < pages.lastIndex) "Далее" else "Начать")
        }
        if (step > 0) TextButton(onClick = { step-- }) { Text("Назад") }
        if (step < pages.lastIndex) TextButton(onClick = onFinish) { Text("Пропустить") }
    }
}
