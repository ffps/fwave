package com.ffps.fwave

import android.os.Build
import android.view.View
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.*
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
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
    var manualCornerCount by mutableIntStateOf(0)
        private set
    var hasData by mutableStateOf(false)
        private set
    var initialHintVisible by mutableStateOf(true)
        private set
    var cornerExtension by mutableFloatStateOf(initialCornerExtension)
        private set
    var wallpaperColors by mutableStateOf(initialWallpaperColors)
        private set
    var showDebugInfo by mutableStateOf(false)
        private set
    var trackingDiagnostic by mutableStateOf("AR: —")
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
    fun updateInitialHintVisibility(value: Boolean) { initialHintVisible = value }
    fun updateManualCornerCount(value: Int) { manualCornerCount = value }
    fun setSettings(extension: Float, dynamicColors: Boolean, debugInfo: Boolean) {
        cornerExtension = extension
        wallpaperColors = dynamicColors
        showDebugInfo = debugInfo
    }
    fun updateTrackingDiagnostic(value: String) { trackingDiagnostic = value }
    fun updateLogText(value: String) { logText = value }
    fun updateUpdateChecking(value: Boolean) { updateChecking = value }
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
                                painter = painterResource(R.drawable.ic_launcher_foreground),
                                contentDescription = "fWave",
                                modifier = Modifier.size(34.dp),
                                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text("fWave", fontWeight = FontWeight.SemiBold)
                        }
                    },
                    navigationIcon = {
                        if (state.selectedHistoryIndex >= 0) {
                            IconButton(onClick = {
                                activity.leaveHistoryFromCompose()
                                state.selectedHistoryIndex = -1
                            }) { Icon(Icons.Default.ArrowBack, contentDescription = "К текущей карте") }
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
            bottomBar = {}
        ) { innerPadding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            ) {
                BoxWithConstraints(
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    AndroidView(
                        factory = { activity.mapViewForCompose() },
                        modifier = Modifier.fillMaxSize()
                    )
                    if (state.selectedHistoryIndex < 0) Card(
                        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xCC203038)),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(
                                state.statsText,
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge
                            )
                            if (state.showDebugInfo) {
                                Text(
                                    state.trackingDiagnostic,
                                    color = Color.White.copy(alpha = 0.9f),
                                    style = MaterialTheme.typography.labelSmall,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End
                                )
                            }
                        }
                    }
                    if (state.running && state.selectedHistoryIndex < 0) Card(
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
                    if (state.initialHintVisible && state.selectedHistoryIndex < 0) Text(
                        "Угол можно отметить кнопкой или касанием точки на окне камеры.",
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val maxWidthPx = with(density) { maxWidth.toPx() }
                    val maxHeightPx = with(density) { maxHeight.toPx() }
                    // Keep GLSurfaceView attached even while the preview is hidden.
                    // ARCore produces tracking poses only while the GL renderer is drawing frames.
                    AndroidView(
                        factory = { activity.cameraViewForCompose() },
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .offset { IntOffset(cameraOffsetX.roundToInt(), cameraOffsetY.roundToInt()) }
                            .padding(12.dp)
                            .size(if (state.running && state.selectedHistoryIndex < 0) 124.dp else 1.dp,
                                if (state.running && state.selectedHistoryIndex < 0) 176.dp else 1.dp)
                            .then(if (state.running && state.selectedHistoryIndex < 0) {
                                Modifier.clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, Color(0xFFD5E1E5), RoundedCornerShape(12.dp))
                            } else Modifier.alpha(0f))
                            .pointerInput(state.running) {
                                detectTapGestures { offset ->
                                    if(state.running) activity.markCornerAtPreview(offset.x,offset.y)
                                }
                            }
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
                if (state.selectedHistoryIndex >= 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(72.dp)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = { activity.saveHistoryToDownloadsFromCompose(state.selectedHistoryIndex) },
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        ) { Text("СОХРАНИТЬ") }
                        Button(
                            onClick = { state.dialog = "history_delete" },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        ) { Text("УДАЛИТЬ") }
                    }
                } else {
                    if (state.running) {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(76.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            FilledTonalIconButton(onClick = { activity.undoRoomFromCompose() }, modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp).size(52.dp)) {
                                Icon(Icons.Default.Undo, contentDescription = "Отменить построение или удалить комнату")
                            }
                            Button(
                                onClick = { activity.onStartStopFromCompose() },
                                modifier = Modifier.width(180.dp).height(52.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                shape = RoundedCornerShape(26.dp)
                            ) {
                                Text("СТОП", fontWeight = FontWeight.Bold)
                            }
                            FilledTonalIconButton(
                                onClick = { activity.markCornerFromCompose() },
                                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp).size(52.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    CornerMarkGlyph(Modifier.size(25.dp), MaterialTheme.colorScheme.onSecondaryContainer)
                                    if (state.manualCornerCount > 0) {
                                        Surface(
                                            modifier = Modifier.align(Alignment.TopEnd).size(17.dp),
                                            shape = RoundedCornerShape(50),
                                            color = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text((state.manualCornerCount + 1).toString(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(76.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Button(
                                onClick = { activity.onStartStopFromCompose() },
                                modifier = Modifier.width(180.dp).height(52.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                shape = RoundedCornerShape(26.dp)
                            ) {
                                Text("СТАРТ", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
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
            "about" -> Dialog(
                onDismissRequest = { state.dialog = "" },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                    Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                        .verticalScroll(rememberScrollState()).padding(24.dp)
                ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("О программе", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { state.dialog = "" }) { Text("Закрыть") }
                        }
                        Spacer(Modifier.height(28.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(R.drawable.ic_launcher_foreground),
                                contentDescription = "fWave",
                                modifier = Modifier.size(64.dp),
                                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary)
                            )
                            Spacer(Modifier.width(18.dp))
                            Column {
                                Text("fWave", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                Text("Версия " + activity.versionNameForCompose(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(18.dp))
                        Text("Журнал диагностики", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth().height(190.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            SelectionContainer {
                                Text(
                                    state.logText,
                                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedButton(onClick = { activity.copyLogFromCompose() }, modifier = Modifier.weight(1f)) {
                                Text("Копировать")
                            }
                            OutlinedButton(onClick = { activity.clearLogFromCompose() }, modifier = Modifier.weight(1f)) {
                                Text("Очистить")
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        if (state.updateMessage.isNotBlank()) Text(state.updateMessage)
                        Button(
                            enabled = !state.updateChecking,
                            onClick = { activity.checkForUpdateFromCompose() }
                        ) { Text(if (state.updateChecking) "Проверка…" else "Проверить обновление") }
                        Spacer(Modifier.height(24.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(12.dp))
                        Text("Проект на GitHub", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { activity.openProjectFromCompose() }) {
                            Text("github.com/ffps/fwave")
                        }
                    }
                }
            }
            "log" -> Unit
            "history" -> AlertDialog(
                onDismissRequest = { state.dialog = "" },
                title = { Text("История измерений") },
                text = {
                    if (activity.historyCountForCompose() == 0) Text("Сохранённых измерений пока нет.")
                    else Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                        for (index in 0 until activity.historyCountForCompose()) {
                            TextButton(
                                onClick = {
                                    state.selectedHistoryIndex = index
                                    activity.showHistoryFromCompose(index)
                                    state.dialog = ""
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(activity.historyLabelForCompose(index), modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { state.dialog = "" }) { Text("Закрыть") } }
            )
            "history_item" -> Unit
            "history_map" -> Unit
            "history_delete" -> AlertDialog(
                onDismissRequest = { state.dialog = "history" },
                title = { Text("Удалить измерение?") },
                text = { Text("Запись будет удалена из истории.") },
                confirmButton = {
                    TextButton(onClick = {
                        activity.deleteHistoryFromCompose(state.selectedHistoryIndex)
                        state.selectedHistoryIndex = -1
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
private fun CornerMarkGlyph(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Canvas(modifier) {
        val stroke = 2.5.dp.toPx()
        val start = androidx.compose.ui.geometry.Offset(size.width * 0.30f, size.height * 0.18f)
        val bend = androidx.compose.ui.geometry.Offset(size.width * 0.30f, size.height * 0.76f)
        val end = androidx.compose.ui.geometry.Offset(size.width * 0.84f, size.height * 0.76f)
        drawLine(color, start, bend, strokeWidth = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(color, bend, end, strokeWidth = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

@Composable
private fun SettingsDialog(activity: MainActivity, state: FwaveUiState) {
    Dialog(
        onDismissRequest = { state.dialog = "" },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Настройки", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { state.dialog = "" }) { Text("Закрыть") }
                }
                Spacer(Modifier.height(28.dp))
                Text("Длина достраивания угла: " + String.format(Locale.US, "%.1f м", state.cornerExtension))
                Slider(
                    value = state.cornerExtension,
                    onValueChange = {
                        activity.saveSettingsFromCompose(
                            (it * 10f).roundToInt() / 10f, state.wallpaperColors, state.showDebugInfo
                        )
                    },
                    valueRange = 0.5f..2.5f,
                    steps = 19
                )
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Цвет акцента из обоев", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Использовать динамическую палитру Android",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.wallpaperColors,
                        onCheckedChange = {
                            activity.saveSettingsFromCompose(state.cornerExtension, it, state.showDebugInfo)
                        }
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Показывать отладочную информацию", style = MaterialTheme.typography.bodyLarge)
                        Text("Сырые данные AR — тонкие серые пунктирные линии на карте", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = state.showDebugInfo, onCheckedChange = { activity.saveSettingsFromCompose(state.cornerExtension, state.wallpaperColors, it) })
                }
                Spacer(Modifier.weight(1f))
            }
        }
    }
}
