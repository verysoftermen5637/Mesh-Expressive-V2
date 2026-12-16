package ru.mesh.expressive.feature.mo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.mesh.expressive.feature.cdz.shareOrOpenCdzPdf
import ru.mesh.expressive.ui.components.UltraStyleStudioBannerCard
import ru.mesh.expressive.ui.components.UltraStyleStudioDialog
import ru.mesh.expressive.ui.components.cardBackdropBlur
import ru.mesh.expressive.ui.theme.ULTRA_THEME_PRESETS
import ru.mesh.expressive.ui.viewmodel.MeshMainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Composable
fun MoHubScreen(viewModel: MeshMainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val homeworks by viewModel.homeworkList.collectAsState()
    val ultraCustomConfig by viewModel.ultraCustomConfig.collectAsState()

    var sessionHealth by remember { mutableStateOf(MoHubDataProvider.inspectSessionHealth(viewModel.sessionManager)) }
    var savedPdfs by remember { mutableStateOf(MoHubDataProvider.listSavedCdzPdfs(context)) }
    var diagnostics by remember { mutableStateOf<List<MoServerCheckResult>>(emptyList()) }
    var runningDiag by remember { mutableStateOf(false) }
    var showGeminiDialog by remember { mutableStateOf(false) }
    var showUltraStyleStudio by remember { mutableStateOf(false) }

    // Калькулятор целевой оценки МО
    var avgInput by remember { mutableStateOf("4.20") }
    var countInput by remember { mutableStateOf("8") }
    var targetAvg by remember { mutableStateOf(4.50) }

    // Таймер фокуса / Помодоро
    var timerPresetSec by remember { mutableIntStateOf(25 * 60) }
    var timerLeftSec by remember { mutableIntStateOf(25 * 60) }
    var timerRunning by remember { mutableStateOf(false) }

    LaunchedEffect(timerRunning) {
        while (timerRunning && timerLeftSec > 0) {
            delay(1000L)
            timerLeftSec--
        }
        if (timerRunning && timerLeftSec == 0) {
            timerRunning = false
            Toast.makeText(context, "Таймер завершён! Отличная работа!", Toast.LENGTH_LONG).show()
        }
    }

    // Быстрые заметки МО
    var notes by remember { mutableStateOf(MoHubDataProvider.loadQuickNotes(context)) }
    var newNoteText by remember { mutableStateOf("") }

    val cdzCount = remember(homeworks) {
        homeworks.count { !it.isDone && (it.hasDigitalTest || !it.digitalTestUrl.isNullOrBlank()) }
    }
    val cdzBreakdown = remember(homeworks) {
        homeworks
            .filter { !it.isDone && (it.hasDigitalTest || !it.digitalTestUrl.isNullOrBlank()) }
            .groupingBy { MoRegionFeatures.classifyMoCdzProvider(it.digitalTestUrl) }
            .eachCount()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 0. Студия глобального стиля v1.5
        item {
            val activePresetLabel = remember(ultraCustomConfig.activePresetId) {
                ULTRA_THEME_PRESETS.find { it.id == ultraCustomConfig.activePresetId }?.name
                    ?: "Свой стиль"
            }
            UltraStyleStudioBannerCard(
                activePresetName = activePresetLabel,
                activeEffectName = ultraCustomConfig.backgroundEffect.label,
                onOpenStudio = { showUltraStyleStudio = true },
                onRandomize = {
                    viewModel.randomizeUltraStyle()
                    Toast.makeText(context, "Случайный глобальный стиль применён!", Toast.LENGTH_SHORT).show()
                },
            )
        }

        // 1. Карточка статуса сессий МО + Госуслуги + сводка ЦДЗ
        item {
            MoHubCard(title = "Статус сессий МО и ЦДЗ") {
                Text(
                    text = "${sessionHealth.regionName} • Активных ЦДЗ: $cdzCount",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (cdzBreakdown.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = cdzBreakdown.entries.joinToString(" • ") { "${it.key}: ${it.value}" },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                SessionStatusRow("Токен «Моя школа» МО", sessionHealth.hasMosregToken)
                SessionStatusRow("Сессия Госуслуг (для ЦОК/БЦОК/Учи.ру)", sessionHealth.hasGosuslugiCookies)
                SessionStatusRow("Куки БЦОК (apkpro.ru)", sessionHealth.hasApkproCookies)
                SessionStatusRow("Google Gemini (личный веб-аккаунт)", sessionHealth.hasGeminiCookies)
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            viewModel.openTestInAppBrowser(
                                url = MoHubDataProvider.portals.last().url,
                                title = "Вход через Госуслуги",
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Госуслуги")
                    }
                    FilledTonalButton(
                        onClick = { showGeminiDialog = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Gemini")
                    }
                    OutlinedButton(
                        onClick = {
                            sessionHealth = MoHubDataProvider.inspectSessionHealth(viewModel.sessionManager)
                            savedPdfs = MoHubDataProvider.listSavedCdzPdfs(context)
                        },
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // 2. Порталы Московской области (Взлёт, Курсы Взлёт, БЦОК, Учи.ру, Моя школа МО)
        item {
            MoHubCard(title = "Порталы Московской области") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoHubDataProvider.portals.forEach { portal ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.openTestInAppBrowser(portal.url, portal.title)
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = if (portal.badge == "Взлёт") Icons.Rounded.EmojiEvents else Icons.Rounded.OpenInNew,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp),
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = portal.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = portal.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = portal.badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Архив сохранённых PDF ЦДЗ
        item {
            MoHubCard(title = "Архив PDF ЦДЗ (${savedPdfs.size})") {
                if (savedPdfs.isEmpty()) {
                    Text(
                        text = "Пока нет сохранённых PDF. Откройте любое ЦДЗ (Учи.ру, БЦОК, Взлёт, МЭШ, ЯКласс и др.) и нажмите иконку PDF — система сама пройдёт все страницы и соберёт задания целиком.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val fmt = remember { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()) }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        savedPdfs.take(10).forEach { entry ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        Icons.Rounded.Description,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${entry.sizeKb} КБ • ${fmt.format(Date(entry.modifiedAt))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(onClick = { shareOrOpenCdzPdf(context, entry.shareUri, entry.name) }) {
                                        Icon(Icons.Rounded.Share, contentDescription = "Поделиться PDF")
                                    }
                                    IconButton(onClick = {
                                        entry.file.delete()
                                        savedPdfs = MoHubDataProvider.listSavedCdzPdfs(context)
                                    }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Удалить PDF")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Сводка ДЗ на завтра в 1 тап
        item {
            MoHubCard(title = "Сводка ДЗ на завтра") {
                Text(
                    text = "Скопирует чистый список всех домашних заданий на завтра с пометками ЦДЗ (БЦОК / Учи.ру / МЭШ).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = {
                        val digest = MoRegionFeatures.buildTomorrowDigestText(homeworks)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("ДЗ на завтра", digest))
                        Toast.makeText(context, "Сводка ДЗ скопирована в буфер", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Скопировать ДЗ на завтра")
                }
            }
        }

        // 5. Калькулятор целевой оценки МО
        item {
            val curAvg = avgInput.replace(',', '.').toDoubleOrNull() ?: 0.0
            val curCnt = countInput.toIntOrNull() ?: 0
            val neededFives = MoRegionFeatures.calculateGradesNeeded(curAvg, curCnt, targetAvg, gradeValue = 5)
            MoHubCard(title = "Калькулятор целевой оценки МО") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = avgInput,
                        onValueChange = { avgInput = it.take(5) },
                        label = { Text("Текущий балл") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = countInput,
                        onValueChange = { countInput = it.filter(Char::isDigit).take(3) },
                        label = { Text("Кол-во оценок") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(3.50 to "«4» (3.50)", 4.50 to "«5» (4.50)", 4.60 to "«5» (4.60)").forEach { (valTarget, label) ->
                        FilterChip(
                            selected = targetAvg == valTarget,
                            onClick = { targetAvg = valTarget },
                            label = { Text(label) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                val resText = when {
                    neededFives == 0 -> "Цель $targetAvg уже достигнута!"
                    neededFives > 0 -> "Нужно пятёрок подряд: $neededFives шт."
                    else -> "Введите корректный средний балл и число оценок"
                }
                Text(
                    text = resText,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // 6. Таймер фокуса / Олимпиадный таймер
        item {
            val mins = timerLeftSec / 60
            val secs = timerLeftSec % 60
            MoHubCard(title = "Таймер фокуса и олимпиад") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "%02d:%02d".format(mins, secs),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalButton(onClick = { timerRunning = !timerRunning }) {
                            Icon(
                                if (timerRunning) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (timerRunning) "Пауза" else "Старт")
                        }
                        IconButton(onClick = {
                            timerRunning = false
                            timerLeftSec = timerPresetSec
                        }) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = "Сброс")
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(25 to "25 мин", 45 to "45 мин (Тур)", 5 to "5 мин").forEach { (m, label) ->
                        FilterChip(
                            selected = timerPresetSec == m * 60,
                            onClick = {
                                timerRunning = false
                                timerPresetSec = m * 60
                                timerLeftSec = m * 60
                            },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }

        // 7. Быстрые учебные заметки МО
        item {
            MoHubCard(title = "Учебные заметки и дедлайны (${notes.size})") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newNoteText,
                        onValueChange = { newNoteText = it },
                        placeholder = { Text("Например: Сдать Взлёт по алгебре до 18:00") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        val trimmed = newNoteText.trim()
                        if (trimmed.isNotEmpty()) {
                            val updated = listOf(MoQuickNote(UUID.randomUUID().toString(), trimmed)) + notes
                            notes = updated
                            MoHubDataProvider.saveQuickNotes(context, updated)
                            newNoteText = ""
                        }
                    }) {
                        Icon(Icons.Rounded.Add, contentDescription = "Добавить")
                    }
                }
                if (notes.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        notes.forEach { note ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = note.done,
                                    onCheckedChange = { checked ->
                                        val updated = notes.map { if (it.id == note.id) it.copy(done = checked) else it }
                                        notes = updated
                                        MoHubDataProvider.saveQuickNotes(context, updated)
                                    },
                                )
                                Text(
                                    text = note.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    textDecoration = if (note.done) TextDecoration.LineThrough else TextDecoration.None,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = {
                                    val updated = notes.filterNot { it.id == note.id }
                                    notes = updated
                                    MoHubDataProvider.saveQuickNotes(context, updated)
                                }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Удалить", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 8. Диагностика серверов МО и ЦОК
        item {
            MoHubCard(title = "Диагностика серверов МО и ЦОК") {
                FilledTonalButton(
                    enabled = !runningDiag,
                    onClick = {
                        runningDiag = true
                        scope.launch {
                            diagnostics = MoHubDataProvider.runDiagnostics()
                            runningDiag = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (runningDiag) "Проверяем серверы..." else "Проверить доступность серверов МО")
                }
                if (runningDiag) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (diagnostics.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        diagnostics.forEach { res ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Icon(
                                        imageVector = if (res.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                        contentDescription = null,
                                        tint = if (res.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(res.name, style = MaterialTheme.typography.bodySmall)
                                }
                                Text(
                                    text = if (res.ok) "HTTP ${res.httpCode} • ${res.latencyMs} мс" else "Недоступен",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (res.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showGeminiDialog) {
        ru.mesh.expressive.feature.cdz.GeminiWebDialog(
            request = ru.mesh.expressive.feature.cdz.GeminiWebLaunchRequest(
                title = "Google Gemini",
            ),
            onDismiss = {
                showGeminiDialog = false
                sessionHealth = MoHubDataProvider.inspectSessionHealth(viewModel.sessionManager)
            },
        )
    }

    if (showUltraStyleStudio) {
        UltraStyleStudioDialog(
            viewModel = viewModel,
            onDismiss = { showUltraStyleStudio = false },
        )
    }
}

@Composable
private fun MoHubCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val cardShape = RoundedCornerShape(22.dp)
    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .cardBackdropBlur(cardShape),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SessionStatusRow(label: String, active: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodySmall)
        Text(
            text = if (active) "Активна" else "Не найдена",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}
