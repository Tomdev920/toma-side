package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.ActiveCallUi
import com.example.ui.TomaViewModel
import com.example.ui.components.TomaCharacter
import com.example.ui.components.TomaWaveform
import com.example.ui.theme.TomaDanger
import com.example.ui.theme.TomaLine
import com.example.ui.theme.TomaPrimary
import com.example.ui.theme.TomaPrimarySoft
import com.example.ui.theme.TomaSurface
import com.example.ui.theme.TomaText
import com.example.ui.theme.TomaTextSoft

@Composable
fun ActiveCallScreen(
    call: ActiveCallUi,
    onToggleSpeaker: () -> Unit,
    onToggleMute: () -> Unit,
    onEndCall: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 560.dp)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(22.dp))

        Text(
            text = call.title,
            style = MaterialTheme.typography.displaySmall.copy(
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold
            ),
            color = TomaText,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = call.subtitle,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = TomaPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = TomaViewModel.formatDuration(call.elapsedSeconds),
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum"
            ),
            color = TomaTextSoft,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Orange 7-bar audio waveform matching screenshot
        TomaWaveform(
            level = call.audioLevel,
            muted = call.muted,
            modifier = Modifier
                .width(120.dp)
                .height(48.dp)
        )

        Spacer(modifier = Modifier.weight(0.15f))

        TomaCharacter(
            talking = call.talking && !call.muted,
            showSoftDisc = false,
            bobbing = true,
            modifier = Modifier
                .fillMaxWidth()
                .weight(3.1f)
                .padding(vertical = 4.dp)
        )

        Spacer(modifier = Modifier.weight(0.25f))

        // Bottom 3 circular buttons matching screenshot:
        // In RTL Row: End (red, right? Wait in screenshot red hangup is on visual RIGHT, mic center, speaker visual LEFT!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Start (visual right in RTL) = Red End Call button
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .shadow(
                        elevation = 10.dp,
                        shape = CircleShape,
                        ambientColor = TomaDanger.copy(alpha = 0.35f),
                        spotColor = TomaDanger.copy(alpha = 0.35f)
                    )
                    .clip(CircleShape)
                    .background(TomaDanger)
                    .clickable { onEndCall() }
                    .testTag("end_call_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.CallEnd,
                    contentDescription = stringResource(R.string.cd_end_call),
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }

            // Center = Mic button
            CallControlCircle(
                icon = if (call.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                contentDescription = stringResource(R.string.cd_toggle_mute),
                highlighted = call.muted,
                onClick = onToggleMute,
                testTag = "mute_call_button"
            )

            // End (visual left in RTL) = Speaker button
            CallControlCircle(
                icon = if (call.speakerOn) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                contentDescription = stringResource(R.string.cd_toggle_speaker),
                highlighted = call.speakerOn,
                onClick = onToggleSpeaker,
                testTag = "speaker_call_button"
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
    }
}

@Composable
private fun CallControlCircle(
    icon: ImageVector,
    contentDescription: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        modifier = Modifier
            .size(66.dp)
            .shadow(
                elevation = 8.dp,
                shape = CircleShape,
                ambientColor = Color(0x183A2A1E),
                spotColor = Color(0x183A2A1E)
            )
            .clip(CircleShape)
            .clickable { onClick() }
            .testTag(testTag),
        shape = CircleShape,
        color = if (highlighted) TomaPrimarySoft else TomaSurface,
        border = if (highlighted) BorderStroke(1.dp, TomaPrimary.copy(alpha = 0.45f))
        else BorderStroke(1.dp, TomaLine.copy(alpha = 0.5f))
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = TomaPrimary,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}
