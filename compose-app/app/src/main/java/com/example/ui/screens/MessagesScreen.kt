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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.MessageStore
import com.example.ui.theme.TomaDanger
import com.example.ui.theme.TomaLine
import com.example.ui.theme.TomaPrimary
import com.example.ui.theme.TomaPrimarySoft
import com.example.ui.theme.TomaSurface
import com.example.ui.theme.TomaText
import com.example.ui.theme.TomaTextSoft
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val CAIRO_MSG: TimeZone = TimeZone.getTimeZone("Africa/Cairo")

private fun clock(ms: Long): String {
    if (ms <= 0L) return ""
    val f = SimpleDateFormat("h:mm a", Locale("ar", "EG"))
    f.timeZone = CAIRO_MSG
    return f.format(Date(ms)).replace("ص", "ص").replace("م", "م")
}

private fun dayStamp(ms: Long): String {
    if (ms <= 0L) return ""
    val f = SimpleDateFormat("d MMM", Locale("ar", "EG"))
    f.timeZone = CAIRO_MSG
    return f.format(Date(ms))
}

/** عنوان قصير ونضيف بدل النص الخام. */
private fun rowTitle(m: MessageStore.Entry): String = when (m.kind) {
    "missed" -> "فاتت — ${clock(m.ts)}"
    "delivered" -> "مكالمة نتيجة — ${clock(m.ts)}"
    else -> "مكالمة — ${clock(m.ts)}"
}

private fun preview(text: String): String {
    val one = text.replace("\n", " ").trim()
    return if (one.length > 60) one.take(60) + "…" else one
}

@Composable
fun MessagesScreen(
    messages: List<MessageStore.Entry>,
    onOpen: (MessageStore.Entry) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    var openId by remember { mutableStateOf<String?>(null) }
    val open = messages.firstOrNull { it.id == openId }

    if (open != null) {
        MessageDetail(open) {
            openId = null
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 600.dp)
            .padding(horizontal = 20.dp)
    ) {
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "الرسايل",
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = TomaText
            )
            if (messages.isNotEmpty()) {
                IconButton(
                    onClick = onClearAll,
                    modifier = Modifier.testTag("messages_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "مسح الرسايل",
                        tint = TomaDanger,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        if (messages.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "مفيش رسايل لسه.\nكل مكالمة وكل رسالة من تومة هتظهر هنا.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TomaTextSoft
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages, key = { it.id }) { m ->
                    MessageRow(m) {
                        openId = m.id
                        onOpen(m)
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageRow(m: MessageStore.Entry, onClick: () -> Unit) {
    Surface(
        color = TomaSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, TomaLine),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (m.unread) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(TomaPrimary)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = rowTitle(m),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (m.unread) FontWeight.Bold else FontWeight.SemiBold
                    ),
                    color = TomaText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (m.body.isNotBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = preview(m.body),
                        style = MaterialTheme.typography.bodySmall,
                        color = TomaTextSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (m.sources.isNotEmpty()) {
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(TomaPrimarySoft)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "${m.sources.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TomaPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageDetail(m: MessageStore.Entry, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 600.dp)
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
                text = rowTitle(m),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = TomaText
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = listOf(
                    dayStamp(m.ts),
                    clock(m.ts),
                    if (m.seconds > 0) "المدة ${m.seconds} ث" else ""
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
                    text = m.body.ifBlank { "مفيش تفاصيل." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TomaText,
                    modifier = Modifier.padding(16.dp)
                )
            }
            if (m.sources.isNotEmpty()) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "المصادر (${m.sources.size})",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = TomaText
                )
                Spacer(modifier = Modifier.height(6.dp))
                m.sources.forEach { s ->
                    Text(
                        text = "• $s",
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
