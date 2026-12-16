package ru.mesh.expressive.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ru.mesh.expressive.data.model.MarkItem
import ru.mesh.expressive.ui.theme.LocalIsDarkTheme
import ru.mesh.expressive.ui.theme.ULTRA_THEME_PRESETS
import ru.mesh.expressive.ui.theme.UltraBackgroundEffect
import ru.mesh.expressive.ui.theme.UltraCardBorderStyle
import ru.mesh.expressive.ui.theme.UltraColorVibrancy
import ru.mesh.expressive.ui.theme.UltraCustomConfig
import ru.mesh.expressive.ui.theme.UltraDockIndicatorStyle
import ru.mesh.expressive.ui.theme.UltraEdgeGlowStyle
import ru.mesh.expressive.ui.theme.UltraFontStyle
import ru.mesh.expressive.ui.theme.UltraHeaderStyle
import ru.mesh.expressive.ui.theme.UltraLetterSpacing
import ru.mesh.expressive.ui.theme.UltraMarkPalette
import ru.mesh.expressive.ui.theme.UltraMarkShape
import ru.mesh.expressive.ui.theme.UltraShapeStyle
import ru.mesh.expressive.ui.theme.UltraThemePreset
import ru.mesh.expressive.ui.theme.ultraCardBorderStroke
import ru.mesh.expressive.ui.viewmodel.MeshMainViewModel
import kotlin.math.roundToInt

/**
 * Полноэкранная «Студия глобального стиля v1.5» с живым превью, 12 авторскими Theme Packs,
 * 9 анимированными фонами, геометрией, типографикой, оценками, доком и экспортом/импортом кода стиля.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UltraStyleStudioDialog(
    viewModel: MeshMainViewModel,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val config by viewModel.ultraCustomConfig.collectAsState()
    val isDark = LocalIsDarkTheme.current

    val tabs = remember {
        listOf(
            "PRESETS" to "Темы (12)",
            "BACKGROUND" to "Фоны",
            "STYLE" to "Цвета и формы",
            "TYPO_MARKS" to "Шрифт и оценки",
            "HEADER_DOCK" to "Шапка и док",
        )
    }
    var selectedTab by remember { mutableStateOf(tabs.first()) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BackHandler(onBack = onDismiss)
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.96f),
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "Студия стиля v1.5",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Глобальный кастом всего приложения",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    navigationIcon = {
                        ExpressiveIconButton(tooltipText = "Закрыть", onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Закрыть")
                        }
                    },
                    actions = {
                        ExpressiveIconButton(
                            tooltipText = "Случайный безумный стиль",
                            onClick = {
                                viewModel.randomizeUltraStyle()
                                Toast.makeText(context, "Применён случайный стиль!", Toast.LENGTH_SHORT).show()
                            },
                        ) {
                            Icon(Icons.Rounded.Casino, contentDescription = "Случайный стиль")
                        }
                        ExpressiveIconButton(
                            tooltipText = "Сбросить стиль",
                            onClick = {
                                viewModel.resetUltraStyle()
                                Toast.makeText(context, "Стиль сброшен к стандарту", Toast.LENGTH_SHORT).show()
                            },
                        ) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = "Сбросить")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.95f),
                    ),
                )
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 1. Живое интерактивное превью
                item {
                    UltraLivePreviewCard(config = config, isDark = isDark)
                }

                // 2. Быстрые действия: Случайный / Экспорт / Импорт / Сброс
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                viewModel.randomizeUltraStyle()
                                Toast.makeText(context, "Новый случайный стиль готов!", Toast.LENGTH_SHORT).show()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Casino, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Микс", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                val code = viewModel.buildCurrentUltraStyleCode()
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Mesh Style Code", code))
                                Toast.makeText(context, "Код стиля MESH1 скопирован — можно скинуть другу!", Toast.LENGTH_LONG).show()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Экспорт", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                importInput = if (clip.trim().startsWith("MESH1:")) clip.trim() else ""
                                showImportDialog = true
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Импорт", maxLines = 1)
                        }
                    }
                }

                // 3. Вкладки студии
                item {
                    M3ConnectedButtonGroup(
                        items = tabs,
                        selectedItem = selectedTab,
                        onItemSelected = { selectedTab = it },
                        label = { it.second },
                        showCheckmark = true,
                        scrollable = true,
                    )
                }

                // 4. Контент выбранной вкладки
                when (selectedTab.first) {
                    "PRESETS" -> {
                        item {
                            Text(
                                text = "Авторские темы в 1 клик (меняют палитру, живой фон, формы, шрифт, оценки и док)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val pairs = ULTRA_THEME_PRESETS.chunked(2)
                        items(pairs.size) { rowIdx ->
                            val row = pairs[rowIdx]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                row.forEach { preset ->
                                    UltraPresetTile(
                                        preset = preset,
                                        selected = config.activePresetId == preset.id,
                                        onClick = {
                                            viewModel.applyUltraThemePreset(preset)
                                            Toast.makeText(context, "Тема «${preset.name}» применена", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (row.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    "BACKGROUND" -> {
                        item {
                            StudioSectionCard(title = "Живой анимированный фон (9 режимов)") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    UltraBackgroundEffect.entries.forEach { eff ->
                                        val active = config.backgroundEffect == eff
                                        Surface(
                                            shape = MaterialTheme.shapes.medium,
                                            color = if (active) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerHigh
                                            },
                                            border = if (active) {
                                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                            } else {
                                                null
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    viewModel.updateUltraCustom {
                                                        it.copy(activePresetId = "CUSTOM", backgroundEffect = eff)
                                                    }
                                                },
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = eff.label,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                    )
                                                    Text(
                                                        text = eff.subtitle,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                                if (active) {
                                                    Icon(
                                                        Icons.Rounded.Check,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (config.hasActiveAmbientBackground) {
                            item {
                                StudioSectionCard(title = "Параметры живого фона") {
                                    StudioSliderRow(
                                        label = "Интенсивность сияния",
                                        valueLabel = "${(config.backgroundIntensity * 100).roundToInt()}%",
                                        value = config.backgroundIntensity,
                                        range = 0.15f..1.0f,
                                        onValueChange = { v ->
                                            viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", backgroundIntensity = v) }
                                        },
                                    )
                                    StudioSliderRow(
                                        label = "Скорость движения (0x = стоп-кадр)",
                                        valueLabel = "${"%.1f".format(config.backgroundSpeed)}x",
                                        value = config.backgroundSpeed,
                                        range = 0.0f..2.5f,
                                        onValueChange = { v ->
                                            viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", backgroundSpeed = v) }
                                        },
                                    )
                                }
                            }
                        }

                        item {
                            StudioSectionCard(title = "Свечение краёв экрана") {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    UltraEdgeGlowStyle.entries.forEach { glow ->
                                        FilterChip(
                                            selected = config.edgeGlowStyle == glow,
                                            onClick = {
                                                viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", edgeGlowStyle = glow) }
                                            },
                                            label = { Text(glow.label) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    "STYLE" -> {
                        item {
                            StudioSectionCard(title = "Насыщенность и тонировка палитры") {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    UltraColorVibrancy.entries.forEach { vib ->
                                        FilterChip(
                                            selected = config.colorVibrancy == vib,
                                            onClick = {
                                                viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", colorVibrancy = vib) }
                                            },
                                            label = { Text(vib.label) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                StudioSliderRow(
                                    label = "Окрашивание карточек в цвет акцента",
                                    valueLabel = "${(config.surfaceTintStrength * 100).roundToInt()}%",
                                    value = config.surfaceTintStrength,
                                    range = 0f..1f,
                                    onValueChange = { v ->
                                        viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", surfaceTintStrength = v) }
                                    },
                                )
                            }
                        }

                        item {
                            StudioSectionCard(title = "Глобальная геометрия и углы") {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    UltraShapeStyle.entries.forEach { sh ->
                                        FilterChip(
                                            selected = config.shapeStyle == sh,
                                            onClick = {
                                                viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", shapeStyle = sh) }
                                            },
                                            label = { Text(sh.label) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                StudioSliderRow(
                                    label = "Масштаб скругления / среза углов",
                                    valueLabel = "${(config.cornerScale * 100).roundToInt()}%",
                                    value = config.cornerScale,
                                    range = 0.0f..1.6f,
                                    onValueChange = { v ->
                                        viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", cornerScale = v) }
                                    },
                                )
                            }
                        }

                        item {
                            StudioSectionCard(title = "Обводка и неоновый контур карточек") {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    UltraCardBorderStyle.entries.forEach { b ->
                                        FilterChip(
                                            selected = config.cardBorderStyle == b,
                                            onClick = {
                                                viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", cardBorderStyle = b) }
                                            },
                                            label = { Text(b.label) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    "TYPO_MARKS" -> {
                        item {
                            StudioSectionCard(title = "Глобальная типографика") {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    UltraFontStyle.entries.forEach { f ->
                                        FilterChip(
                                            selected = config.fontStyle == f,
                                            onClick = {
                                                viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", fontStyle = f) }
                                            },
                                            label = { Text(f.label) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                StudioSliderRow(
                                    label = "Размер шрифта по всему приложению",
                                    valueLabel = "${(config.fontScale * 100).roundToInt()}%",
                                    value = config.fontScale,
                                    range = 0.85f..1.20f,
                                    onValueChange = { v ->
                                        viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", fontScale = v) }
                                    },
                                )
                                Text(
                                    text = "Межбуквенный интервал",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    UltraLetterSpacing.entries.forEach { ls ->
                                        FilterChip(
                                            selected = config.letterSpacing == ls,
                                            onClick = {
                                                viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", letterSpacing = ls) }
                                            },
                                            label = { Text(ls.label) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("Ультра-жирные заголовки", style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = config.boldHeaders,
                                        onCheckedChange = { checked ->
                                            viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", boldHeaders = checked) }
                                        },
                                    )
                                }
                            }
                        }

                        item {
                            StudioSectionCard(title = "Стиль плашек оценок (5, 4, 3, 2)") {
                                Text(
                                    text = "Форма оценок",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    UltraMarkShape.entries.forEach { ms ->
                                        FilterChip(
                                            selected = config.markShape == ms,
                                            onClick = {
                                                viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", markShape = ms) }
                                            },
                                            label = { Text(ms.label) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "Цветовая палитра оценок",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    UltraMarkPalette.entries.forEach { mp ->
                                        FilterChip(
                                            selected = config.markPalette == mp,
                                            onClick = {
                                                viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", markPalette = mp) }
                                            },
                                            label = { Text(mp.label) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("Цветная неоновая обводка оценок", style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = config.markGlowEnabled,
                                        onCheckedChange = { checked ->
                                            viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", markGlowEnabled = checked) }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    "HEADER_DOCK" -> {
                        item {
                            StudioSectionCard(title = "Шапка и личный бейдж") {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    UltraHeaderStyle.entries.forEach { hs ->
                                        FilterChip(
                                            selected = config.headerStyle == hs,
                                            onClick = {
                                                viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", headerStyle = hs) }
                                            },
                                            label = { Text(hs.label) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = config.customHeaderTag,
                                    onValueChange = { txt ->
                                        viewModel.updateUltraCustom {
                                            it.copy(activePresetId = "CUSTOM", customHeaderTag = txt.take(14))
                                        }
                                    },
                                    label = { Text("Свой бейдж рядом с заголовком (до 14 симв.)") },
                                    placeholder = { Text("Например: PRO, VIP, МО, 🔥") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("", "PRO", "VIP", "МО", "CYBER", "✨").forEach { quickTag ->
                                        FilterChip(
                                            selected = config.customHeaderTag == quickTag,
                                            onClick = {
                                                viewModel.updateUltraCustom {
                                                    it.copy(activePresetId = "CUSTOM", customHeaderTag = quickTag)
                                                }
                                            },
                                            label = { Text(if (quickTag.isEmpty()) "Убрать" else quickTag) },
                                        )
                                    }
                                }
                            }
                        }

                        item {
                            StudioSectionCard(title = "Нижний док и индикатор вкладок") {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    UltraDockIndicatorStyle.entries.forEach { ds ->
                                        FilterChip(
                                            selected = config.dockIndicatorStyle == ds,
                                            onClick = {
                                                viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", dockIndicatorStyle = ds) }
                                            },
                                            label = { Text(ds.label) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("Градиентная неоновая рамка дока", style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = config.dockNeonBorder,
                                        onCheckedChange = { checked ->
                                            viewModel.updateUltraCustom { it.copy(activePresetId = "CUSTOM", dockNeonBorder = checked) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Импорт кода стиля") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Вставьте код, начинающийся с MESH1:, чтобы мгновенно применить чужую тему.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = importInput,
                        onValueChange = { importInput = it },
                        placeholder = { Text("MESH1:...") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val ok = viewModel.applyImportedUltraStyleCode(importInput)
                    if (ok) {
                        showImportDialog = false
                        Toast.makeText(context, "Стиль успешно импортирован!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Неверный код стиля (ожидается MESH1:...)", Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Text("Применить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun UltraLivePreviewCard(
    config: UltraCustomConfig,
    isDark: Boolean,
) {
    val previewBase = if (isDark) Color(0xFF0A0C12) else Color(0xFFF3F5FA)
    val cardBorder = ultraCardBorderStroke(config, MaterialTheme.colorScheme, isDark)
    val cardShape = MaterialTheme.shapes.large
    val sampleMarks = remember {
        listOf(
            MarkItem(id = "p1", value = 5, rawValue = "5", weight = 2.0),
            MarkItem(id = "p2", value = 4, rawValue = "4", weight = 1.0),
            MarkItem(id = "p3", value = 3, rawValue = "3", weight = 1.0),
            MarkItem(id = "p4", value = 5, rawValue = "5.", isPoint = true, weight = 1.0),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(previewBase)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(24.dp)),
    ) {
        if (config.hasActiveAmbientBackground) {
            UltraAmbientBackground(
                effect = config.backgroundEffect,
                intensity = config.backgroundIntensity,
                speed = config.backgroundSpeed,
                baseColor = previewBase,
                modifier = Modifier.matchParentSize(),
            )
        }
        if (config.edgeGlowStyle != UltraEdgeGlowStyle.NONE) {
            UltraEdgeGlowOverlay(
                style = config.edgeGlowStyle,
                modifier = Modifier.matchParentSize(),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Мини-шапка
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val titleStr = if (config.headerStyle == UltraHeaderStyle.TERMINAL) ">_ Моя школа МО" else "Моя школа МО"
                val titleBlock: @Composable () -> Unit = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = titleStr,
                            style = if (config.headerStyle == UltraHeaderStyle.GRADIENT_TEXT) {
                                MaterialTheme.typography.titleMedium.copy(
                                    brush = Brush.linearGradient(
                                        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary),
                                    ),
                                )
                            } else {
                                MaterialTheme.typography.titleMedium
                            },
                            fontWeight = FontWeight.Bold,
                        )
                        if (config.customHeaderTag.isNotBlank()) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = config.customHeaderTag,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
                if (config.headerStyle == UltraHeaderStyle.PILL_BADGE) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp)) { titleBlock() }
                    }
                } else {
                    titleBlock()
                }
            }

            // Мини-карточка оценок
            Surface(
                shape = cardShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = cardBorder,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Алгебра • 4.75",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Живое превью стиля",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        sampleMarks.forEach { m ->
                            ExpressiveMarkPlaque(mark = m, size = 32.dp)
                        }
                    }
                }
            }

            // Мини-док
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                val dockBorder = if (config.dockNeonBorder) {
                    BorderStroke(
                        1.4.dp,
                        Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)),
                    )
                } else {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = dockBorder,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val activeBgMod = when (config.dockIndicatorStyle) {
                            UltraDockIndicatorStyle.GRADIENT_PILL -> Modifier.background(
                                Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)),
                                CircleShape,
                            )
                            UltraDockIndicatorStyle.NEON_RING -> Modifier
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), CircleShape)
                                .border(1.2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                            UltraDockIndicatorStyle.GLOW_DOT -> Modifier
                            UltraDockIndicatorStyle.PILL -> Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                        }
                        val activeTint = when (config.dockIndicatorStyle) {
                            UltraDockIndicatorStyle.GRADIENT_PILL -> MaterialTheme.colorScheme.onPrimary
                            UltraDockIndicatorStyle.NEON_RING, UltraDockIndicatorStyle.GLOW_DOT -> MaterialTheme.colorScheme.primary
                            UltraDockIndicatorStyle.PILL -> MaterialTheme.colorScheme.onPrimaryContainer
                        }
                        Row(
                            modifier = activeBgMod.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.Home, contentDescription = null, tint = activeTint, modifier = Modifier.size(16.dp))
                            Text("Главная", style = MaterialTheme.typography.labelSmall, color = activeTint, fontWeight = FontWeight.Bold)
                        }
                        Icon(Icons.Rounded.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Icon(Icons.Rounded.Star, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun UltraPresetTile(
    preset: UltraThemePreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (selected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        },
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(preset.previewBg, preset.previewPrimary.copy(alpha = 0.45f), preset.previewSecondary.copy(alpha = 0.55f)),
                        ),
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(preset.previewPrimary))
                    Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(preset.previewSecondary))
                }
                if (selected) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(20.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(13.dp))
                        }
                    }
                }
            }
            Text(
                text = preset.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = preset.tagline,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StudioSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun StudioSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Яркая Hero-карточка входа в «Студию стиля v1.5» для вкладки Настройки -> Вид и Центра МО.
 */
@Composable
fun UltraStyleStudioBannerCard(
    activePresetName: String,
    activeEffectName: String,
    onOpenStudio: () -> Unit,
    onRandomize: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(24.dp)
    Surface(
        shape = shape,
        color = Color.Transparent,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.tertiaryContainer,
                    ),
                ),
            )
            .border(
                1.2.dp,
                Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.65f),
                    ),
                ),
                shape,
            )
            .clickable(onClick = onOpenStudio),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Palette,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Студия глобального стиля v1.5",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = "12 тем • 9 живых фонов • неон • шрифты • оценки ($activePresetName • $activeEffectName)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                modifier = Modifier
                    .size(38.dp)
                    .clickable(onClick = onRandomize),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "Случайный стиль",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}
