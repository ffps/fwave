package com.ffps.fwave

import android.os.Build
import android.view.View
import androidx.compose.foundation.Image
import androidx.compose.foundation.SelectionContainer
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import java.util.Locale
import kotlin.math.roundToInt

class FwaveUiState(initialCornerExtension: Float, initialWallpaperColors: Boolean) {
    var rssiText by mutableStateOf("— dBm")
        private set
    var statsText by mutableStateOf("Обходов: 0 · Точек: 0")
        private set
    var running by mutableStateOf(false)
        private set
    var hasData by mutableStateOf(false)
        private set
    var cornerExtension by mutableFloatStateOf(initialCornerExtension)
        private set
    var wallpaperColors by mutableStateOf(initialWallpaperColors)
        private set
    var logText by mutableStateOf("Журнал пока пуст.")
        private set
    var dialog by mutableStateOf("")
    var selectedHistoryIndex by mutableIntStateOf(-1)
    var updateChecking by mutableStateOf(false)
    var updateMessage by mutableStateOf("")
    var updateUrl by mutableStateOf("")

    fun setMeasurement(rssi: String, stats: String, isRunning: Boolean, hasMeasurement: Boolean) {
        rssiText = rssi
        statsText = stats
        running = isRunning
        hasData = hasMeasurement
    }
    fun setSettings(extension: Float, dynamicColors: Boolean) {
        cornerExtension = extension
        wallpaperColors = dynamicColors
    }
    fun setLogText(value: String) { logText = value }
    fun setUpdateChecking(value: Boolean) { updateChecking = value }
    fun setUpdateResult(message: String, url: String) {
        updateMessage = message
        updateUrl = url
        dialog = "update"
    }
}

object FwaveComposeUi {
    @JvmStatic
    fun install(view: androidx.compose.ui.platform.ComposeView, activity: MainActivity, state: FwaveUiState) {
        view.setContent { FwaveApp(activity, state) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FwaveApp(activity: MainActivity, state: FwaveUiState) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = if (state.wallpaperColors && Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (dark) {
        darkColorScheme(
            primary = Color(0xFF80CBC4),
            secondary = Color(0xFFB0C9C5),
            surface = Color(0xFF11191D),
            background = Color(0xFF11191D)
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF006B5F),
            secondary = Color(0xFF426B65),
            surface = Color(0xFFF8FAF9),
            background = Color(0xFFF8FAF9)
        )
    }

    MaterialTheme(colorScheme = scheme) {
        var menuExpanded by remember { mutableStateOf(false) }
        var cameraOffsetX by remember { mutableFloatStateOf(0f) }
        var cameraOffsetY by remember { mutableFloatStateOf(0f) }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(id = R.mipmap.ic_launcher),
                                contentDescription = "fWave",
                                modifier = Modifier.size(34.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text("fWave", fontWeight = FontWeight.SemiBold)
                        }
                    },
                    actions = {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Меню")
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            if (state.hasData) {
                                DropdownMenuItem(
                                    text = { Text("Очистить") },
                                    leadingIcon = { Icon(Icons.Default.Delete, null) },
                                    onClick = { menuExpanded = false; state.dialog = "clear" }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("История") },
                                leadingIcon = { Icon(Icons.Default.History, null) },
                                onClick = { menuExpanded = false; state.dialog = "history" }
                            )
                            DropdownMenuItem(
                                text = { Text("Настройки") },
                                leadingIcon = { Icon(Icons.Default.Settings, null) },
                                onClick = { menuExpanded = false; state.dialog = "settings" }
                            )
                            DropdownMenuItem(
                                text = { Text("О приложении") },
                                leadingIcon = { Icon(Icons.Default.Info, null) },
                                onClick = { menuExpanded = false; state.dialog = "about" }
                            )
                        }
                    }
                )
            },
            bottomBar = {
                Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
                    Box(
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Button(
                            onClick = { activity.onStartStopFromCompose() },
                            modifier = Modifier.width(150.dp).height(48.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.running) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            ),
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            Text(if (state.running) "СТОП" else "СТАРТ", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            ) {
                AndroidView(
                    factory = { activity.mapViewForCompose() },
                    modifier = Modifier.fillMaxSize()
                )
                Card(
                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xCC203038)),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text(
                        state.statsText,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                Card(
                    modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xCC203038)),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text(
                        state.rssiText,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                val density = androidx.compose.ui.platform.LocalDensity.current
                val maxWidthPx = with(density) { maxWidth.toPx() }
                val maxHeightPx = with(density) { maxHeight.toPx() }
                AndroidView(
                    factory = { activity.cameraViewForCompose() },
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .offset { IntOffset(cameraOffsetX.roundToInt(), cameraOffsetY.roundToInt()) }
                        .padding(12.dp).size(124.dp, 176.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, Color(0xFFD5E1E5), RoundedCornerShape(12.dp))
                        .pointerInput(maxWidthPx, maxHeightPx) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                val minX = -maxOf(0f, maxWidthPx - 148.dp.toPx())
                                val minY = -maxOf(0f, maxHeightPx - 200.dp.toPx())
                                cameraOffsetX = (cameraOffsetX + drag.x).coerceIn(minX, 0f)
                                cameraOffsetY = (cameraOffsetY + drag.y).coerceIn(minY, 0f)
                            }
                        }
                )
            }
        }

        when (state.dialog) {
            "clear" -> AlertDialog(
                onDismissRequest = { state.dialog = "" },
                title = { Text("Очистить измерение?") },
                text = { Text("Текущая карта и все несохранённые данные будут удалены. История останется.") },
                confirmButton = {
                    TextButton(onClick = { state.dialog = ""; activity.clearMeasurementFromCompose() }) {
                        Text("Очистить")
                    }
                },
                dismissButton = { TextButton(onClick = { state.dialog = "" }) { Text("Отмена") } }
            )
            "settings" -> SettingsDialog(activity, state)
            "about" -> AlertDialog(
                onDismissRequest = { state.dialog = "" },
                icon = {
                    Image(painter = painterResource(R.mipmap.ic_launcher), contentDescription = null, modifier = Modifier.size(64.dp))
                },
                title = { Text("fWave " + activity.versionNameForCompose()) },
                text = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        TextButton(onClick = { activity.openProjectFromCompose() }) { Text("github.com/ffps/fwave") }
                    }
                },
                confirmButton = {
                    TextButton(enabled = !state.updateChecking, onClick = { activity.checkForUpdateFromCompose() }) {
                        Text(if (state.updateChecking) "Проверка…" else "Проверить обновление")
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { state.dialog = "log" }) { Text("Журнал") }
                        TextButton(onClick = { state.dialog = "" }) { Text("Закрыть") }
                    }
                }
            )
            "log" -> AlertDialog(
                onDismissRequest = { state.dialog = "about" },
                title = { Text("Журнал диагностики") },
                text = {
                    SelectionContainer {
                        Text(
                            state.logText,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { activity.clearLogFromCompose() }) { Text("Очистить") } },
                dismissButton = { TextButton(onClick = { state.dialog = "about" }) { Text("Назад") } },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            )
            "history" -> AlertDialog(
                onDismissRequest = { state.dialog = "" },
                title = { Text("История измерений") },
                text = {
                    if (activity.historyCountForCompose() == 0) Text("Сохранённых измерений пока нет.")
                    else Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                        for (index in 0 until activity.historyCountForCompose()) {
                            TextButton(
                                onClick = { state.selectedHistoryIndex = index; state.dialog = "history_item" },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(activity.historyLabelForCompose(index), modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { state.dialog = "" }) { Text("Закрыть") } }
            )
            "history_item" -> {
                val index = state.selectedHistoryIndex
                AlertDialog(
                    onDismissRequest = { state.dialog = "history" },
                    title = { Text(activity.historyDateForCompose(index)) },
                    text = { Text("Что сделать с сохранённым измерением?") },
                    confirmButton = {
                        TextButton(onClick = { activity.exportHistoryFromCompose(index); state.dialog = "" }) {
                            Text("Выгрузить JSON")
                        }
                    },
                    dismissButton = {
                        Row {
                            TextButton(onClick = { state.dialog = "history_map" }) { Text("Карта") }
                            TextButton(onClick = { state.dialog = "history_delete" }) { Text("Удалить") }
                        }
                    }
                )
            }
            "history_map" -> {
                val index = state.selectedHistoryIndex
                AlertDialog(
                    onDismissRequest = { state.dialog = "history_item" },
                    title = { Text(activity.historyDateForCompose(index)) },
                    text = {
                        AndroidView(
                            factory = { activity.historyMapForCompose(index) },
                            modifier = Modifier.fillMaxWidth().height(360.dp)
                        )
                    },
                    confirmButton = { TextButton(onClick = { state.dialog = "history_item" }) { Text("Назад") } }
                )
            }
            "history_delete" -> AlertDialog(
                onDismissRequest = { state.dialog = "history_item" },
                title = { Text("Удалить измерение?") },
                text = { Text("Запись будет удалена из истории.") },
                confirmButton = {
                    TextButton(onClick = {
                        activity.deleteHistoryFromCompose(state.selectedHistoryIndex)
                        state.dialog = "history"
                    }) { Text("Удалить") }
                },
                dismissButton = { TextButton(onClick = { state.dialog = "history_item" }) { Text("Отмена") } }
            )
            "update" -> AlertDialog(
                onDismissRequest = { state.dialog = "about" },
                title = { Text("Обновление fWave") },
                text = { Text(state.updateMessage) },
                confirmButton = {
                    TextButton(onClick = {
                        val url = state.updateUrl
                        state.dialog = "about"
                        if (url.isNotBlank()) activity.openUrlFromCompose(url)
                    }) { Text(if (state.updateUrl.isBlank()) "OK" else "Открыть релиз") }
                }
            )
        }
    }
}

@Composable
private fun SettingsDialog(activity: MainActivity, state: FwaveUiState) {
    var extension by remember { mutableFloatStateOf(state.cornerExtension) }
    var dynamicColors by remember { mutableStateOf(state.wallpaperColors) }
    AlertDialog(
        onDismissRequest = { state.dialog = "" },
        title = { Text("Настройки") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Длина достраивания угла: " + String.format(Locale.US, "%.1f м", extension))
                Slider(
                    value = extension,
                    onValueChange = { extension = (it * 10f).roundToInt() / 10f },
                    valueRange = 0.5f..2.5f,
                    steps = 19
                )
                HorizontalDivider()
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Цвет акцента из обоев", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Использовать динамическую палитру Android",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = dynamicColors, onCheckedChange = { dynamicColors = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { activity.saveSettingsFromCompose(extension, dynamicColors); state.dialog = "" }) {
                Text("Сохранить")
            }
        },
        dismissButton = { TextButton(onClick = { state.dialog = "" }) { Text("Отмена") } }
    )
}
