package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.KeyPool
import com.example.data.SettingsStore
import com.example.ui.SettingsSheet
import com.example.ui.TomaUiState
import com.example.ui.components.TomaToggleSwitch
import com.example.ui.theme.TomaBg
import com.example.ui.theme.TomaDanger
import com.example.ui.theme.TomaDangerText
import com.example.ui.theme.TomaLine
import com.example.ui.theme.TomaLogSurface
import com.example.ui.theme.TomaLogText
import com.example.ui.theme.TomaPrimary
import com.example.ui.theme.TomaPrimaryDeep
import com.example.ui.theme.TomaPrimaryDark
import com.example.ui.theme.TomaPrimarySoft
import com.example.ui.theme.TomaSuccess
import com.example.ui.theme.TomaSurface
import com.example.ui.theme.TomaText
import com.example.ui.theme.TomaTextSoft

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsModalSheet(
    state: TomaUiState,
    onDismiss: () -> Unit,
    onSaveAudio: (volume: Int, voice: String, vibrate: Boolean) -> Unit,
    onTestRingtone: () -> Unit,
    onAddKeys: (String) -> Unit,
    onRemoveKey: (String) -> Unit,
    onResetDroppedKeys: () -> Unit,
    onSaveRelay: (url: String, key: String, target: String, device: String, pollSec: Int) -> Unit,
    onCheckRelay: (url: String, key: String) -> Unit,
    onClearDiagnosticLog: () -> Unit,
    onRefreshDiagnosticLog: () -> Unit
) {
    if (state.activeSheet == SettingsSheet.NONE) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = TomaBg,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        when (state.activeSheet) {
            SettingsSheet.AUDIO -> AudioSheetContent(
                initialVolume = state.volume,
                initialVoice = state.voiceName,
                initialVibrate = state.vibrate,
                onSave = onSaveAudio,
                onTestRingtone = onTestRingtone,
                onClose = onDismiss
            )
            SettingsSheet.KEYS -> KeysSheetContent(
                state = state,
                onAddKeys = onAddKeys,
                onRemoveKey = onRemoveKey,
                onResetDropped = onResetDroppedKeys,
                onClose = onDismiss
            )
            SettingsSheet.RELAY -> RelaySheetContent(
                state = state,
                onSave = onSaveRelay,
                onCheckHealth = onCheckRelay,
                onClose = onDismiss
            )
            SettingsSheet.LOG_VIEW -> LogSheetContent(
                logText = state.diagnosticLog,
                onClear = onClearDiagnosticLog,
                onRefresh = onRefreshDiagnosticLog,
                onClose = onDismiss
            )
            SettingsSheet.KEY_TEST_RESULT -> KeyTestSheetContent(
                testing = state.keyTesting,
                result = state.keyTestResult,
                onClose = onDismiss
            )
            SettingsSheet.NONE -> Unit
        }
    }
}

@Composable
private fun SheetHeader(title: String, onClose: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = TomaText
        )
        IconButton(onClick = onClose) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.settings_close),
                tint = TomaTextSoft
            )
        }
    }
}

@Composable
private fun AudioSheetContent(
    initialVolume: Int,
    initialVoice: String,
    initialVibrate: Boolean,
    onSave: (Int, String, Boolean) -> Unit,
    onTestRingtone: () -> Unit,
    onClose: () -> Unit
) {
    var volume by remember { mutableIntStateOf(initialVolume) }
    var voice by remember { mutableStateOf(initialVoice) }
    var vibrate by remember { mutableStateOf(initialVibrate) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
    ) {
        SheetHeader(stringResource(R.string.settings_audio), onClose)
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = TomaSurface,
                border = BorderStroke(1.dp, TomaLine)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("حجم صوت تومة", style = MaterialTheme.typography.bodyLarge, color = TomaText)
                        Text("$volume%", style = MaterialTheme.typography.bodyLarge, color = TomaPrimaryDark)
                    }
                    Slider(
                        value = volume.toFloat(),
                        onValueChange = { volume = it.toInt() },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = TomaPrimary,
                            activeTrackColor = TomaPrimary,
                            inactiveTrackColor = TomaPrimarySoft
                        )
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("التنبيه بالاهتزاز", style = MaterialTheme.typography.bodyLarge, color = TomaText)
                        TomaToggleSwitch(checked = vibrate, onCheckedChange = { vibrate = it })
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text("صوت تومة (Gemini Live)", style = MaterialTheme.typography.bodyMedium, color = TomaPrimaryDark)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsStore.AVAILABLE_VOICES.forEach { v ->
                    val selected = v == voice
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) TomaPrimary else TomaSurface,
                        border = BorderStroke(1.dp, if (selected) TomaPrimary else TomaLine),
                        modifier = Modifier.clickable { voice = v }
                    ) {
                        Text(
                            text = v,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (selected) Color.White else TomaText,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
            OutlinedButton(
                onClick = onTestRingtone,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.5.dp, TomaPrimary)
            ) {
                Text("جرّب صوت الرنة", color = TomaPrimaryDark, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = { onSave(volume, voice, vibrate) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TomaPrimaryDeep, contentColor = Color.White)
            ) {
                Text(stringResource(R.string.settings_save), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun KeysSheetContent(
    state: TomaUiState,
    onAddKeys: (String) -> Unit,
    onRemoveKey: (String) -> Unit,
    onResetDropped: () -> Unit,
    onClose: () -> Unit
) {
    var input by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
    ) {
        SheetHeader(stringResource(R.string.settings_keys), onClose)
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            val ctx = LocalContext.current
            val parsedCount = remember(input) { KeyPool.parse(input).size }
            Text(
                text = "الصق كل المفاتيح مرة واحدة — سطر لكل مفتاح، أو مفصولة بمسافة أو فاصلة. " +
                    "بيتقروا كلهم في مرة واحدة (label=key كمان شغال).",
                style = MaterialTheme.typography.bodySmall,
                color = TomaTextSoft
            )
            Spacer(modifier = Modifier.height(12.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("API Keys") },
                    visualTransformation = PasswordVisualTransformation(),
                    minLines = 2,
                    maxLines = 6,
                    shape = RoundedCornerShape(14.dp),
                    colors = tomaTextFieldColors()
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (input.isBlank()) "المفاتيح اللي هتتحفظ: 0"
                    else "المفاتيح اللي هتتحفظ: $parsedCount",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (input.isBlank() || parsedCount > 0) TomaTextSoft else TomaDanger
                )
                OutlinedButton(
                    onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = cm?.primaryClip
                        val text = if (clip != null && clip.itemCount > 0) {
                            (0 until clip.itemCount).joinToString("\n") { clip.getItemAt(it).coerceToText(ctx).toString() }
                        } else ""
                        if (text.isBlank()) {
                            // nothing in the clipboard: keep what is typed
                        } else {
                            input = if (input.isBlank()) text else input.trimEnd() + "\n" + text
                        }
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("لصق من الحافظة", fontSize = 13.sp)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = {
                    if (input.isNotBlank()) {
                        onAddKeys(input)
                        input = ""
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TomaPrimaryDeep, contentColor = Color.White)
            ) {
                Text("إضافة المفتاح", fontWeight = FontWeight.Bold)
            }

            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "المفاتيح المحفوظة (${state.keys.count { !it.dropped }})",
                    style = MaterialTheme.typography.bodyLarge,
                    color = TomaText
                )
                if (state.keys.any { it.dropped }) {
                    Text(
                        text = "إعادة تفعيل الكل",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                        color = TomaPrimaryDark,
                        modifier = Modifier
                            .clickable { onResetDropped() }
                            .padding(8.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (state.keys.isEmpty()) {
                Text("مفيش مفاتيح محفوظة لسه.", style = MaterialTheme.typography.bodyMedium, color = TomaTextSoft)
            } else {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = TomaSurface,
                    border = BorderStroke(1.dp, TomaLine)
                ) {
                    Column {
                        state.keys.forEach { k ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(k.label, style = MaterialTheme.typography.bodyLarge, color = TomaText)
                                    Text(
                                        text = if (k.dropped) "${k.masked} • موقوف مؤقتاً" else k.masked,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        color = if (k.dropped) TomaDanger else TomaTextSoft
                                    )
                                }
                                IconButton(onClick = { onRemoveKey(k.key) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "حذف المفتاح",
                                        tint = TomaDanger
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RelaySheetContent(
    state: TomaUiState,
    onSave: (String, String, String, String, Int) -> Unit,
    onCheckHealth: (String, String) -> Unit,
    onClose: () -> Unit
) {
    var url by remember { mutableStateOf(state.relayUrl) }
    var key by remember { mutableStateOf(state.relayKey) }
    var target by remember { mutableStateOf(state.target) }
    var device by remember { mutableStateOf(state.device) }
    var poll by remember { mutableStateOf(state.pollSeconds.toString()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
    ) {
        SheetHeader(stringResource(R.string.settings_relay), onClose)
        Column(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Relay URL") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = tomaTextFieldColors()
                )
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Relay Key (X-Toma-Key)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(14.dp),
                    colors = tomaTextFieldColors()
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("الحساب") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = tomaTextFieldColors()
                )
                OutlinedTextField(
                    value = poll,
                    onValueChange = { poll = it.filter { ch -> ch.isDigit() } },
                    modifier = Modifier.width(100.dp),
                    label = { Text("كل (ث)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = tomaTextFieldColors()
                )
            }
            OutlinedTextField(
                value = device,
                onValueChange = { device = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("اسم الجهاز") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = tomaTextFieldColors()
            )
            OutlinedButton(
                onClick = { onCheckHealth(url, key) },
                enabled = !state.relayChecking,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.5.dp, TomaPrimary)
            ) {
                if (state.relayChecking) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = TomaPrimary, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text("افحص الريلاي", color = TomaPrimaryDark, fontWeight = FontWeight.Bold)
            }
            if (state.relayCheckResult.isNotEmpty()) {
                Text(
                    text = state.relayCheckResult,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (state.relayCheckResult.contains("بنجاح")) TomaSuccess else TomaDanger
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = { onSave(url, key, target, device, poll.toIntOrNull() ?: 2) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TomaPrimaryDeep, contentColor = Color.White)
            ) {
                Text(stringResource(R.string.settings_save), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun LogSheetContent(
    logText: String,
    onClear: () -> Unit,
    onRefresh: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 28.dp)
    ) {
        SheetHeader(stringResource(R.string.settings_log), onClose)
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            // مسح اللوج: زرار ظاهر فوق على اليمين، بيمسح الملف كله فورًا
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.testTag("diag_log_clear")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "مسح اللوج",
                        tint = TomaDanger,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 200.dp, max = 380.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(TomaLogSurface)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(14.dp)
                ) {
                    Text(
                        text = logText.ifBlank { "No log entries yet." },
                        color = TomaLogText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        lineHeight = 18.sp
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onRefresh,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, TomaLine)
                ) {
                    Text("تحديث", color = TomaText, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onClear,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, TomaDanger.copy(alpha = 0.5f))
                ) {
                    Text("مسح", color = TomaDangerText, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Toma Side Log")
                            putExtra(Intent.EXTRA_TEXT, logText.ifBlank { "empty" })
                        }
                        context.startActivity(Intent.createChooser(send, "مشاركة اللوج"))
                    },
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TomaPrimaryDeep, contentColor = Color.White)
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("مشاركة", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun KeyTestSheetContent(
    testing: Boolean,
    result: String,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 28.dp)
    ) {
        SheetHeader(stringResource(R.string.settings_test_keys), onClose)
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            if (testing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 18.dp)
                ) {
                    CircularProgressIndicator(color = TomaPrimary, modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(result, style = MaterialTheme.typography.bodyLarge, color = TomaText)
                }
            } else {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(TomaLogSurface)
                            .padding(16.dp)
                    ) {
                        Text(
                            text = result,
                            color = TomaLogText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp,
                            lineHeight = 20.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onClose,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TomaPrimaryDeep, contentColor = Color.White)
                ) {
                    Text("تمام", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun tomaTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = TomaPrimary,
    unfocusedBorderColor = TomaLine,
    focusedContainerColor = TomaSurface,
    unfocusedContainerColor = TomaSurface,
    focusedTextColor = TomaText,
    unfocusedTextColor = TomaText,
    cursorColor = TomaPrimary
)
