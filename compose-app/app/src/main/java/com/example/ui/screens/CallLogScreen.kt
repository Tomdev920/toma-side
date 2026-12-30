package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallMissed
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PhoneCallback
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.CallLogStore
import com.example.ui.TomaViewModel
import com.example.ui.theme.TomaDanger
import com.example.ui.theme.TomaDangerText
import com.example.ui.theme.TomaDangerSoft
import com.example.ui.theme.TomaLine
import com.example.ui.theme.TomaPrimary
import com.example.ui.theme.TomaPrimaryDeep
import com.example.ui.theme.TomaPrimarySoft
import com.example.ui.theme.TomaSurface
import com.example.ui.theme.TomaText
import com.example.ui.theme.TomaTextSoft
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun CallLogScreen(
    calls: List<CallLogStore.Entry>,
    onSimulateCall: () -> Unit,
    onClearAll: () -> Unit,
    onOpenDiagnosticLog: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 600.dp)
            .padding(horizontal = 20.dp)
    ) {
        Spacer(modifier = Modifier.height(14.dp))

        // Header matching screenshot: bold title on start (visual right in RTL), ... menu on end (visual left)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.log_title),
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = TomaText
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
            if (calls.isNotEmpty()) {
                IconButton(
                    onClick = { onClearAll() },
                    modifier = Modifier.testTag("log_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "مسح السجل",
                        tint = TomaDanger,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.testTag("log_more_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreHoriz,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = TomaText,
                        modifier = Modifier.size(28.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = TomaSurface
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_simulate_call), color = TomaText) },
                        onClick = {
                            menuOpen = false
                            onSimulateCall()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.settings_log), color = TomaText) },
                        onClick = {
                            menuOpen = false
                            onOpenDiagnosticLog()
                        }
                    )
                    if (calls.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.log_clear_all), color = TomaDangerText) },
                            onClick = {
                                menuOpen = false
                                onClearAll()
                            }
                        )
                    }
                }
            }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (calls.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 24.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(TomaPrimarySoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhoneInTalk,
                            contentDescription = null,
                            tint = TomaPrimary,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.log_empty_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = TomaText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.log_empty_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TomaTextSoft,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(22.dp))
                    Button(
                        onClick = onSimulateCall,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TomaPrimaryDeep,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                        modifier = Modifier.testTag("empty_log_simulate_button")
                    ) {
                        Text(
                            text = stringResource(R.string.action_simulate_call),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                itemsIndexed(calls, key = { _, item -> item.id }) { index, entry ->
                    CallLogRow(
                        entry = entry,
                        onClick = onSimulateCall
                    )
                    if (index < calls.lastIndex) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = TomaLine.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CallLogRow(
    entry: CallLogStore.Entry,
    onClick: () -> Unit
) {
    val isMissed = entry.isMissed
    val badgeBg = if (isMissed) TomaDangerSoft else TomaPrimarySoft
    val accentColor = if (isMissed) TomaDanger else TomaPrimary
    val titleColor = if (isMissed) TomaDanger else TomaText
    val subColor = if (isMissed) TomaDanger else TomaTextSoft
    val timeOnly = remember(entry.ts) {
        SimpleDateFormat("HH:mm", Locale.US).format(Date(entry.ts))
    }
    val dayLabel = remember(entry.ts) { formatArabicDay(entry.ts) }
    val subText = if (isMissed) {
        "$dayLabel، $timeOnly"
    } else {
        "$dayLabel، $timeOnly • ${TomaViewModel.formatDuration(entry.seconds)}"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 16.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Circular icon badge on start (visual right in RTL) matching screenshot
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isMissed) Icons.Rounded.CallMissed else Icons.Rounded.PhoneCallback,
                contentDescription = if (isMissed) stringResource(R.string.log_missed) else stringResource(R.string.log_call_from_toma),
                tint = accentColor,
                modifier = Modifier.size(24.dp)
            )
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.log_call_from_toma),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = titleColor
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subText,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 14.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = subColor
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = timeOnly,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp,
                fontFeatureSettings = "tnum"
            ),
            color = TomaTextSoft
        )
    }
}

private fun formatArabicDay(ts: Long): String {
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { timeInMillis = ts }
    val sameDay = now.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return "اليوم"

    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    val isYesterday = yesterday.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        yesterday.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    if (isYesterday) return "أمس"

    return when (target.get(Calendar.DAY_OF_WEEK)) {
        Calendar.SUNDAY -> "الأحد"
        Calendar.MONDAY -> "الاثنين"
        Calendar.TUESDAY -> "الثلاثاء"
        Calendar.WEDNESDAY -> "الأربعاء"
        Calendar.THURSDAY -> "الخميس"
        Calendar.FRIDAY -> "الجمعة"
        Calendar.SATURDAY -> "السبت"
        else -> SimpleDateFormat("MM/dd", Locale.US).format(Date(ts))
    }
}
