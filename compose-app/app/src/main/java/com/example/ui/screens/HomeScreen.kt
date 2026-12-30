package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.TomaUiState
import com.example.ui.components.TomaCharacter
import com.example.ui.theme.TomaButtonShadow
import com.example.ui.theme.TomaPrimary
import com.example.ui.theme.TomaLine
import com.example.ui.theme.TomaPrimaryDeep
import com.example.ui.theme.TomaPrimaryDark
import com.example.ui.theme.TomaSuccess
import com.example.ui.theme.TomaSurface
import com.example.ui.theme.TomaText
import com.example.ui.theme.TomaTextSoft

@Composable
fun HomeScreen(
    state: TomaUiState,
    onToggleReceive: () -> Unit,
    onSimulateCall: () -> Unit,
    onDirectCall: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dotPulse = rememberInfiniteTransition(label = "status_pulse")
    val pulseAlpha by dotPulse.animateFloat(
        initialValue = 1f,
        targetValue = if (state.armed) 0.45f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot_alpha"
    )
    val dotColor by animateColorAsState(
        targetValue = if (state.serviceError.isNotEmpty()) TomaPrimaryDark else TomaSuccess,
        label = "dot_color"
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 560.dp)
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(34.dp))

        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.displaySmall.copy(
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold
            ),
            color = TomaText,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.weight(0.3f))

        // Full-height animated transparent Toma mascot centered cleanly
        TomaCharacter(
            talking = false,
            showSoftDisc = false,
            bobbing = true,
            modifier = Modifier
                .fillMaxWidth()
                .weight(3.2f)
                .padding(vertical = 8.dp)
        )

        Spacer(modifier = Modifier.weight(0.35f))

        // Primary rounded pill orange CTA button matching screenshot
        // تباين مضمون في الحالتين: النص الأبيض على البرتقالي الفاتح كان باهت (2.9:1)،
        // فبقى على برتقالي غامق (5.2:1)، والحالة المفعّلة نص غامق على أبيض (13.7:1).
        val btnContainer = if (state.armed) TomaSurface else TomaPrimaryDeep
        val btnContent = if (state.armed) TomaText else Color.White
        val btnBorder = if (state.armed) BorderStroke(2.dp, TomaPrimary) else null

        Button(
            onClick = onToggleReceive,
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .height(60.dp)
                .then(
                    if (!state.armed) Modifier.shadow(
                        elevation = 14.dp,
                        shape = RoundedCornerShape(999.dp),
                        ambientColor = TomaButtonShadow,
                        spotColor = TomaButtonShadow
                    ) else Modifier
                )
                .testTag("toggle_receive_button"),
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = btnContainer,
                contentColor = btnContent,
                disabledContainerColor = TomaLine,
                disabledContentColor = TomaText
            ),
            border = btnBorder,
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp)
        ) {
            Text(
                text = if (state.armed) stringResource(R.string.action_disable_receive)
                else stringResource(R.string.action_enable_receive),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    // اللون من الـcontentColor بتاع الزرار، مش من الستايل (كان أبيض على أبيض)
                    color = btnContent
                )
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Status line with green dot matching screenshot: "جاهز يستقبل مكالمات •"
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = state.serviceStatusText,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = TomaTextSoft,
                maxLines = 1
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Subtle secondary quick actions (simulate incoming / start direct live call)
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.action_simulate_call),
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = TomaTextSoft,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onSimulateCall() }
                    .padding(horizontal = 14.dp, vertical = 14.dp)
                    .testTag("simulate_call_button")
            )
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(TomaTextSoft.copy(alpha = 0.35f))
            )
            OutlinedButton(
                onClick = onDirectCall,
                modifier = Modifier
                    .height(44.dp)
                    .testTag("direct_call_button"),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.5.dp, TomaPrimary),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TomaPrimaryDark)
            ) {
                Text(
                    text = stringResource(R.string.action_direct_call),
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                    fontSize = 13.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}
