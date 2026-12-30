package com.example.ui.components

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ListAlt
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.ListAlt
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.ui.AppScreen
import com.example.ui.theme.TomaBg
import com.example.ui.theme.TomaBgWarm
import com.example.ui.theme.TomaDisc
import com.example.ui.theme.TomaLine
import com.example.ui.theme.TomaPrimary
import com.example.ui.theme.TomaSurface
import com.example.ui.theme.TomaSwitchOffTrack
import com.example.ui.theme.TomaTextSoft
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun TomaBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(TomaBg, TomaBg, TomaBgWarm)
                )
            ),
        content = content
    )
}

@Composable
fun TomaCharacter(
    talking: Boolean,
    modifier: Modifier = Modifier,
    showSoftDisc: Boolean = true,
    bobbing: Boolean = true,
    contentDescriptionText: String = stringResource(R.string.cd_toma_character)
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val infinite = rememberInfiniteTransition(label = "toma_bob")
    val offsetY by infinite.animateFloat(
        initialValue = 0f,
        targetValue = if (bobbing) -10f else 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bob_y"
    )
    val resId = if (talking) R.raw.char_talk else R.raw.char_idle

    val drawable by androidx.compose.runtime.produceState<Drawable?>(
        initialValue = CharacterDrawableCache.get(resId),
        key1 = resId
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            CharacterDrawableCache.getOrDecode(context.applicationContext, resId)
        }
    }

    androidx.compose.runtime.DisposableEffect(drawable) {
        startDrawable(drawable)
        onDispose {
            stopDrawable(drawable)
        }
    }

    Box(
        modifier = modifier.semantics { contentDescription = contentDescriptionText },
        contentAlignment = Alignment.BottomCenter
    ) {
        if (showSoftDisc) {
            Box(
                modifier = Modifier
                    .size(270.dp)
                    .align(Alignment.Center)
                    .offset(y = 20.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                TomaDisc.copy(alpha = 0.55f),
                                TomaDisc.copy(alpha = 0.18f),
                                Color.Transparent
                            )
                        )
                    )
            )
        }
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = offsetY },
            factory = { ctx ->
                android.view.TextureView(ctx).also { tv ->
                    TomaVideo.attach(ctx, tv, if (talking) R.raw.char_talk else R.raw.char_idle)
                }
            },
            update = { tv ->
                TomaVideo.switchTo(tv, if (talking) R.raw.char_talk else R.raw.char_idle)
            }
        )
    }
}

private object CharacterDrawableCache {
    private val map = HashMap<Int, Drawable?>()

    fun get(resId: Int): Drawable? = synchronized(map) { map[resId] }

    fun getOrDecode(ctx: android.content.Context, resId: Int): Drawable? {
        synchronized(map) {
            map[resId]?.let { return it }
        }
        val decoded = decodeCharacterDrawable(ctx, resId)
        synchronized(map) { map[resId] = decoded }
        return decoded
    }
}

private fun decodeCharacterDrawable(ctx: android.content.Context, resId: Int): Drawable? {
    return runCatching {
        if (Build.VERSION.SDK_INT >= 28) {
            val source = ImageDecoder.createSource(ctx.resources, resId)
            val drawable = ImageDecoder.decodeDrawable(source)
            if (drawable is AnimatedImageDrawable) {
                drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
            }
            drawable
        } else {
            BitmapDrawable(ctx.resources, BitmapFactory.decodeResource(ctx.resources, resId))
        }
    }.getOrNull()
}

private fun startDrawable(drawable: Drawable?) {
    if (Build.VERSION.SDK_INT >= 28 && drawable is AnimatedImageDrawable) {
        runCatching { drawable.start() }
    }
}

private fun stopDrawable(drawable: Drawable?) {
    if (Build.VERSION.SDK_INT >= 28 && drawable is AnimatedImageDrawable) {
        runCatching { drawable.stop() }
    }
}

/**
 * 7-bar orange waveform matching the active call design screenshot.
 */
@Composable
fun TomaWaveform(
    level: Float,
    muted: Boolean,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "wave")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )
    val baseRatios = remember { floatArrayOf(0.28f, 0.56f, 0.80f, 1.0f, 0.72f, 0.50f, 0.28f) }

    Canvas(modifier = modifier) {
        val count = baseRatios.size
        val barWidth = 6.dp.toPx()
        val gap = 6.dp.toPx()
        val totalWidth = count * barWidth + (count - 1) * gap
        val startX = (size.width - totalWidth) / 2f
        val maxBarHeight = size.height
        val color = if (muted) TomaPrimary.copy(alpha = 0.28f) else TomaPrimary

        for (i in 0 until count) {
            val dynamic = if (muted) {
                0.14f
            } else {
                val wave = 0.58f + 0.42f * abs(sin(phase + i * 0.75f))
                (baseRatios[i] * wave * level.coerceIn(0.2f, 1f)).coerceIn(0.16f, 1f)
            }
            val barH = maxBarHeight * dynamic
            val x = startX + i * (barWidth + gap)
            val y = (size.height - barH) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

/**
 * Custom orange pill toggle matching the Settings screen design (52x30dp visual, >=48dp touch).
 */
@Composable
fun TomaToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    contentDescriptionText: String = ""
) {
    val trackColor by animateColorAsState(
        targetValue = if (checked) TomaPrimary else TomaSwitchOffTrack,
        animationSpec = tween(180),
        label = "switch_track"
    )
    // In RTL, moving thumb toward end shifts negatively or positively depending on Alignment.CenterStart
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 0.dp,
        animationSpec = tween(180),
        label = "switch_thumb"
    )

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch
            ) { onCheckedChange(!checked) }
            .semantics { if (contentDescriptionText.isNotEmpty()) contentDescription = contentDescriptionText }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(trackColor)
                .padding(3.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(24.dp)
                    .shadow(elevation = 2.dp, shape = CircleShape)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

private data class NavTab(
    val screen: AppScreen,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
    val badge: Int = 0
)

@Composable
fun TomaBottomBar(
    currentScreen: AppScreen,
    onNavigate: (AppScreen) -> Unit,
    unreadMessages: Int = 0,
    modifier: Modifier = Modifier
) {
    val tabs = remember {
        listOf(
            NavTab(AppScreen.HOME, R.string.nav_home, Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),

            NavTab(AppScreen.TASKS, R.string.nav_tasks, Icons.Rounded.ListAlt, Icons.Outlined.ListAlt, "nav_tasks"),
            NavTab(AppScreen.LOG, R.string.nav_log, Icons.Rounded.History, Icons.Outlined.History, "nav_log"),
            NavTab(AppScreen.MESSAGES, R.string.nav_messages, Icons.Rounded.MailOutline, Icons.Outlined.MailOutline, "nav_messages"),
            NavTab(AppScreen.SETTINGS, R.string.nav_settings, Icons.Rounded.Tune, Icons.Outlined.Tune, "nav_settings")
        )
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = TomaSurface,
        tonalElevation = 0.dp
    ) {
        Column(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
            HorizontalDivider(thickness = 1.dp, color = TomaLine)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                tabs.forEach { tab ->
                    val selected = currentScreen == tab.screen
                    val tint by animateColorAsState(
                        targetValue = if (selected) TomaPrimary else TomaTextSoft,
                        animationSpec = tween(160),
                        label = "nav_tint"
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(68.dp)
                            .clickable { onNavigate(tab.screen) }
                            .testTag(tab.testTag),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = stringResource(tab.labelRes),
                                tint = tint,
                                modifier = Modifier.size(24.dp)
                            )
                            val badge = if (tab.screen == AppScreen.MESSAGES) unreadMessages else tab.badge
                            if (badge > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 8.dp, y = (-6).dp)
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(TomaPrimary),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (badge > 9) "9+" else badge.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        fontSize = 9.sp
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = stringResource(tab.labelRes),
                            style = MaterialTheme.typography.labelSmall,
                            color = tint
                        )
                    }
                }
            }
        }
    }
}
