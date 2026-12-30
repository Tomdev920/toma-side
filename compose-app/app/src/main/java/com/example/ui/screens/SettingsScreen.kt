package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.ListAlt
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.TomaPrimaryDeep
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.SettingsSheet
import com.example.ui.TomaUiState
import com.example.ui.components.TomaToggleSwitch
import com.example.ui.theme.TomaCardShadow
import com.example.ui.theme.TomaLine
import com.example.ui.theme.TomaPrimary
import com.example.ui.theme.TomaPrimarySoft
import com.example.ui.theme.TomaSurface
import com.example.ui.theme.TomaText
import com.example.ui.theme.TomaTextSoft

@Composable
fun SettingsScreen(
    state: TomaUiState,
    onOpenSheet: (SettingsSheet) -> Unit,
    onToggleAutoAnswer: (Boolean) -> Unit,
    onPickFont: (String) -> Unit,
    onTestKeys: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 600.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(modifier = Modifier.height(22.dp))

        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineLarge.copy(
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold
            ),
            color = TomaText,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        Spacer(modifier = Modifier.height(22.dp))

        // Single rounded elevated white card matching screenshot _____-6_7327d302.webp 100%
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 16.dp,
                    shape = RoundedCornerShape(28.dp),
                    ambientColor = TomaCardShadow,
                    spotColor = TomaCardShadow
                ),
            shape = RoundedCornerShape(28.dp),
            color = TomaSurface,
            border = BorderStroke(1.dp, TomaLine.copy(alpha = 0.5f))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsRowItem(
                    icon = Icons.Rounded.VolumeUp,
                    title = stringResource(R.string.settings_audio),
                    onClick = { onOpenSheet(SettingsSheet.AUDIO) },
                    testTag = "settings_audio_row"
                )
                SettingsDivider()
                SettingsRowItem(
                    icon = Icons.Rounded.Keyboard,
                    title = stringResource(R.string.settings_keys),
                    onClick = { onOpenSheet(SettingsSheet.KEYS) },
                    testTag = "settings_keys_row"
                )
                SettingsDivider()
                SettingsRowItem(
                    icon = Icons.Rounded.Hub,
                    title = stringResource(R.string.settings_relay),
                    onClick = { onOpenSheet(SettingsSheet.RELAY) },
                    testTag = "settings_relay_row"
                )
                SettingsDivider()
                SettingsToggleRowItem(
                    icon = Icons.Rounded.Sensors,
                    title = stringResource(R.string.settings_auto_receive),
                    checked = state.autoAnswer,
                    onCheckedChange = onToggleAutoAnswer,
                    testTag = "settings_auto_receive_switch"
                )
                SettingsDivider()
                FontPickerRow(
                    current = state.fontName,
                    onPick = onPickFont
                )
                SettingsDivider()
                SettingsRowItem(
                    icon = Icons.Rounded.FactCheck,
                    title = stringResource(R.string.settings_test_keys),
                    onClick = onTestKeys,
                    testTag = "settings_test_keys_row"
                )
                SettingsDivider()
                SettingsRowItem(
                    icon = Icons.Rounded.ListAlt,
                    title = stringResource(R.string.settings_log),
                    onClick = { onOpenSheet(SettingsSheet.LOG_VIEW) },
                    testTag = "settings_log_row"
                )
            }
        }

        Spacer(modifier = Modifier.height(28.dp))
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 20.dp),
        thickness = 1.dp,
        color = TomaLine.copy(alpha = 0.7f)
    )
}

@Composable
private fun SettingsRowItem(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 18.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(TomaPrimarySoft),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = TomaPrimary,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(16.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = TomaText,
            modifier = Modifier.weight(1f)
        )

        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = TomaTextSoft.copy(alpha = 0.75f),
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
private fun SettingsToggleRowItem(
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(TomaPrimarySoft),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = TomaPrimary,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(16.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = TomaText,
            modifier = Modifier.weight(1f)
        )

        TomaToggleSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            contentDescriptionText = title,
            modifier = Modifier.testTag(testTag)
        )
    }
}


/** قسم «الخط»: كل خط مكتوب بخطه نفسه، والاختيار بيتطبق فورًا. */
@Composable
private fun FontPickerRow(current: String, onPick: (String) -> Unit) {
    val expandedState = remember { androidx.compose.runtime.mutableStateOf(false) }
    val expanded = expandedState.value
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expandedState.value = !expandedState.value }
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(TomaPrimarySoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.TextFields,
                    contentDescription = "الخط",
                    tint = TomaPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "الخط",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = TomaText
                )
                Text(
                    text = current,
                    style = MaterialTheme.typography.bodySmall,
                    color = TomaTextSoft
                )
            }
            Text(
                text = if (expanded) "▲" else "▼",
                style = MaterialTheme.typography.bodyMedium,
                color = TomaTextSoft
            )
        }
        if (expanded) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                com.example.ui.theme.TomaFontNames.forEach { name ->
                    val selected = name == current
                    val family = com.example.ui.theme.TomaFontFamilies[name]
                        ?: com.example.ui.theme.Cairo
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) TomaPrimarySoft else TomaSurface,
                        border = BorderStroke(1.dp, if (selected) TomaPrimary else TomaLine),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable { onPick(name) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = name,
                                fontFamily = family,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = TomaText,
                                modifier = Modifier.weight(1f)
                            )
                            if (selected) {
                                Text("✓", color = TomaPrimaryDeep, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}
