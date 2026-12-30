package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.BrainFeed
import com.example.ui.theme.TomaDanger
import com.example.ui.theme.TomaDangerSoft
import com.example.ui.theme.TomaLine
import com.example.ui.theme.TomaPrimary
import com.example.ui.theme.TomaPrimaryDeep
import com.example.ui.theme.TomaPrimarySoft
import com.example.ui.theme.TomaSuccess
import com.example.ui.theme.TomaSurface
import com.example.ui.theme.TomaText
import com.example.ui.theme.TomaTextSoft
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun shortTime(ms: Long): String {
    if (ms <= 0L) return "—"
    val f = SimpleDateFormat("d MMM · h:mm a", Locale("ar", "EG"))
    return f.format(Date(ms))
}

private fun repeatLabel(r: String): String = when (r.lowercase()) {
    "daily" -> "كل يوم"
    "weekdays" -> "أيام الأسبوع"
    else -> "مرة واحدة"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    tasks: List<BrainFeed.Task>,
    calls: BrainFeed.Calls,
    loading: Boolean,
    error: String,
    onRefresh: () -> Unit
) {
    LaunchedEffect(Unit) {
        onRefresh()
        while (true) {
            delay(15_000)
            onRefresh()
        }
    }

    var openTask by remember { mutableStateOf<BrainFeed.Task?>(null) }
    openTask?.let { t ->
        TaskDetail(t) { openTask = null }
        return
    }

    val now = System.currentTimeMillis()
    val dayAgo = now - 24 * 60 * 60 * 1000L
    val running = tasks.filter { it.running || it.state.equals("queued", true) }
    val done = tasks.filter { it.done && it.finishedAt >= dayAgo }
    val failed = tasks.filter { it.failed }
    val waiting = tasks.filter { it.done && it.finishedAt == 0L }
    val scheduled = calls.scheduled
    val inCall = calls.active.isNotEmpty()

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Text(
                text = "المهام",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = TomaText
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Counter("شغالة", running.size, TomaPrimary, Modifier.weight(1f))
                Counter("خلصت", done.size, TomaSuccess, Modifier.weight(1f))
                Counter("مجدولة", scheduled.size, TomaTextSoft, Modifier.weight(1f))
            }
        }

        PullToRefreshBox(
            isRefreshing = loading,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize()
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (error.isNotEmpty()) {
                    item {
                        Surface(
                            color = TomaDangerSoft,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = "مش قادر أجيب البيانات",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = TomaDanger
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = onRefresh,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = TomaDanger,
                                        contentColor = Color.White
                                    )
                                ) { Text("جرب تاني", fontSize = 13.sp) }
                            }
                        }
                    }
                }

                if (tasks.isEmpty() && scheduled.isEmpty() && calls.queue.isEmpty()) {
                    item { EmptyLine("مفيش مهام دلوقتي") }
                }

                section("شغالة دلوقتي", running.isEmpty()) {
                    items(running, key = { "r" + it.id }) { t -> TaskRow(t) { openTask = t } }
                }

                if (waiting.isNotEmpty() || calls.queue.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "في انتظار المكالمة",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = TomaText
                        )
                        if (inCall) {
                            Text(
                                text = "مستنية المكالمة اللي شغالة تخلص",
                                style = MaterialTheme.typography.bodySmall,
                                color = TomaPrimary
                            )
                        }
                    }
                    items(waiting, key = { "w" + it.id }) { t -> TaskRow(t) { openTask = t } }
                    items(calls.queue, key = { "q" + it.id }) { c ->
                        CallRow(c, prefix = "في الطابور")
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "مجدولة",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = TomaText
                    )
                }
                if (scheduled.isEmpty()) {
                    item { EmptyLine("مفيش مكالمات مجدولة") }
                } else {
                    items(scheduled, key = { "s" + it.id }) { c ->
                        CallRow(c, prefix = repeatLabel(c.repeat))
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "خلصت",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = TomaText
                    )
                }
                if (done.isEmpty()) {
                    item { EmptyLine("مفيش مهام خلصت في آخر ٢٤ ساعة") }
                } else {
                    items(done, key = { "d" + it.id }) { t -> TaskRow(t) { openTask = t } }
                }

                if (failed.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "فشلت",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = TomaText
                        )
                    }
                    items(failed, key = { "f" + it.id }) { t -> TaskRow(t) { openTask = t } }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    title: String,
    empty: Boolean,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit
) {
    item {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = TomaText,
            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
        )
    }
    if (empty) {
        item { EmptyLine("مفيش حاجة هنا") }
    } else {
        content()
    }
}

@Composable
private fun Counter(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = TomaSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, TomaLine)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = color
            )
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = TomaTextSoft)
        }
    }
}

@Composable
private fun EmptyLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = TomaTextSoft,
        modifier = Modifier.padding(vertical = 6.dp)
    )
}

private fun stateLabel(t: BrainFeed.Task): String = when {
    t.running -> "شغال"
    t.state.equals("queued", true) -> "في الطابور"
    t.done -> "خلصت"
    t.failed -> "فشلت"
    else -> "في الانتظار"
}

private fun stateColor(t: BrainFeed.Task): Color = when {
    t.running || t.state.equals("queued", true) -> TomaPrimary
    t.done -> TomaSuccess
    t.failed -> TomaDanger
    else -> TomaTextSoft
}

@Composable
private fun TaskRow(t: BrainFeed.Task, onClick: () -> Unit) {
    val label = stateLabel(t)
    val color = stateColor(t)
    Surface(
        color = TomaSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, TomaLine),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(color)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                    color = color
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = shortTime(if (t.finishedAt > 0) t.finishedAt else t.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = TomaTextSoft
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = t.what.ifEmpty { "مهمة" },
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = TomaText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (t.result.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = t.result.replace("\n", " ").take(80),
                    style = MaterialTheme.typography.bodySmall,
                    color = TomaTextSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (t.sources.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(TomaPrimarySoft)
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "${t.sources.size} مصدر",
                        style = MaterialTheme.typography.bodySmall,
                        color = TomaPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun CallRow(c: BrainFeed.Call, prefix: String) {
    Surface(
        color = TomaSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, TomaLine),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                text = c.reason.ifEmpty { "مكالمة من تومة" },
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = TomaText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = listOf(shortTime(c.atMs), prefix).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = TomaTextSoft
            )
        }
    }
}

@Composable
private fun TaskDetail(t: BrainFeed.Task, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "رجوع",
                    tint = TomaText
                )
            }
            Text(
                text = stateLabel(t),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = stateColor(t)
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = t.what.ifEmpty { "مهمة" },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = TomaText
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = listOf(
                    shortTime(t.createdAt),
                    if (t.finishedAt > 0) "خلصت " + shortTime(t.finishedAt) else ""
                ).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = TomaTextSoft
            )
            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                color = TomaSurface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, TomaLine),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = t.result.ifBlank { "مفيش خلاصة لسه." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TomaText,
                    modifier = Modifier.padding(16.dp)
                )
            }
            if (t.sources.isNotEmpty()) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "المصادر (${t.sources.size})",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = TomaText
                )
                Spacer(modifier = Modifier.height(6.dp))
                t.sources.forEach { s ->
                    Text(
                        text = "• " + s.title.ifEmpty { s.url },
                        style = MaterialTheme.typography.bodySmall,
                        color = TomaTextSoft,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
