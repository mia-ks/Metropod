package com.metrolist.shared.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.click_wheel_menu
import com.metrolist.shared.generated.resources.click_wheel_mode
import com.metrolist.shared.generated.resources.click_wheel_mode_queue
import com.metrolist.shared.generated.resources.click_wheel_mode_seek
import com.metrolist.shared.generated.resources.click_wheel_mode_volume
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.repeat
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.playback.LocalPlayerSession
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.viewmodels.PlayerViewModel
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

internal enum class ClickWheelMode {
    SEEK,
    VOLUME,
    QUEUE,
}

/** What the artwork area shows. */
internal enum class PlayerPane {
    ARTWORK,
    LYRICS,
    WHEEL_QUEUE,
}

/** Shared by the wheel and the artwork area, which shows the queue while the wheel scrolls it. */
@Stable
internal class ClickWheelState(
    val queueListState: LazyListState,
) {
    var mode by mutableStateOf(ClickWheelMode.SEEK)

    fun nextMode() {
        mode = ClickWheelMode.entries[(mode.ordinal + 1) % ClickWheelMode.entries.size]
    }
}

@Composable
internal fun rememberClickWheelState(isLyricsVisible: Boolean): ClickWheelState {
    val queueListState = rememberLazyListState()
    val state = remember(queueListState) { ClickWheelState(queueListState) }
    LaunchedEffect(isLyricsVisible) {
        // The queue covers the lyrics, so opening them has to leave queue mode.
        if (isLyricsVisible && state.mode == ClickWheelMode.QUEUE) state.mode = ClickWheelMode.SEEK
    }
    return state
}

@Composable
internal fun ClickWheel(
    viewModel: PlayerViewModel,
    state: ClickWheelState,
    transport: PlayerTransport,
    isPlaying: Boolean,
    canSeek: Boolean,
    durationMs: Long,
    isCasting: Boolean,
    contentColor: Color,
    onShowMenu: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = ClickWheelSize,
    playPauseFocusRequester: FocusRequester? = null,
) {
    val haptics = rememberMetrolistHaptics()
    val platform = LocalPlayerPlatform.current
    val session = LocalPlayerSession.current
    // The gesture outlives recompositions, so it must read these through state.
    val seekable by rememberUpdatedState(canSeek && durationMs > 0L)
    val trackDuration by rememberUpdatedState(durationMs)
    val casting by rememberUpdatedState(isCasting)
    val scale = size / ClickWheelSize

    fun stepVolume(up: Boolean) {
        if (!casting && platform.stepDeviceVolume(up)) return
        session?.let { it.setVolume((it.volume.value + if (up) VOLUME_STEP else -VOLUME_STEP).coerceIn(0f, 1f)) }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .size(size)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(contentColor.copy(alpha = 0.35f), contentColor.copy(alpha = 0.2f))))
                .border(
                    1.dp,
                    Brush.horizontalGradient(listOf(contentColor.copy(alpha = 0.45f), contentColor.copy(alpha = 0.2f))),
                    CircleShape,
                ).pointerInput(viewModel, state, session, platform) {
                    var sinceTick = 0f
                    var seekTarget: Long? = null
                    var lastSeek = TimeSource.Monotonic.markNow()

                    fun commitSeek() {
                        seekTarget?.let { viewModel.seekToPosition(it, PlaybackSeekSource("click_wheel")) }
                        lastSeek = TimeSource.Monotonic.markNow()
                    }

                    fun finish() {
                        commitSeek()
                        seekTarget = null
                    }

                    detectDragGestures(
                        onDragStart = {
                            sinceTick = 0f
                            seekTarget = null
                        },
                        onDragEnd = ::finish,
                        onDragCancel = ::finish,
                    ) { change, dragAmount ->
                        change.consume()
                        val center = Offset(this.size.width / 2f, this.size.height / 2f)
                        val delta = degreesBetween(change.position - dragAmount - center, change.position - center)
                        sinceTick += delta
                        val ticked = abs(sinceTick) >= DEGREES_PER_TICK
                        if (ticked) {
                            sinceTick %= DEGREES_PER_TICK
                            haptics.perform(HapticEvent.WHEEL_TICK)
                        }
                        when (state.mode) {
                            ClickWheelMode.SEEK -> {
                                if (seekable) {
                                    val from = seekTarget ?: viewModel.currentPosition.value
                                    seekTarget = (from + (delta * SEEK_MS_PER_DEGREE).toLong()).coerceIn(0L, trackDuration)
                                    // Remote devices only get the final position; local playback scrubs along.
                                    if (!casting && lastSeek.elapsedNow() >= SEEK_INTERVAL) commitSeek()
                                }
                            }

                            ClickWheelMode.VOLUME -> {
                                if (ticked) stepVolume(up = delta > 0f)
                            }

                            ClickWheelMode.QUEUE -> {
                                val _ = state.queueListState.dispatchRawDelta(delta * QUEUE_SCROLL_PER_DEGREE.toPx())
                            }
                        }
                    }
                },
    ) {
        val moreOptions = stringResource(Res.string.more_options)
        Text(
            text = stringResource(Res.string.click_wheel_menu),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = contentColor,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .wheelButton {
                        haptics.perform(HapticEvent.PRESS)
                        onShowMenu()
                    }.semantics { contentDescription = moreOptions }
                    .padding(horizontal = 16.dp, vertical = 18.dp * scale),
        )
        WheelIcon(
            icon = if (isPlaying) MetrolistIcons.Rounded.Pause else MetrolistIcons.Rounded.PlayArrow,
            description = stringResource(if (isPlaying) Res.string.pause else Res.string.play),
            tint = contentColor,
            alignment = Alignment.BottomCenter,
            modifier = playPauseFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier,
        ) {
            haptics.perform(HapticEvent.PRESS)
            transport.togglePlay()
        }
        // An iPod's previous button stays on the left in right-to-left layouts too.
        WheelIcon(
            icon = MetrolistIcons.Rounded.SkipPrevious,
            description = stringResource(Res.string.previous),
            tint = contentColor,
            alignment = AbsoluteAlignment.CenterLeft,
            onClick = transport::skipPrevious,
        )
        WheelIcon(
            icon = MetrolistIcons.Rounded.SkipNext,
            description = stringResource(Res.string.next),
            tint = contentColor,
            alignment = AbsoluteAlignment.CenterRight,
            onClick = transport::skipNext,
        )

        val modeLabel = stringResource(Res.string.click_wheel_mode)
        val modeName =
            stringResource(
                when (state.mode) {
                    ClickWheelMode.SEEK -> Res.string.click_wheel_mode_seek
                    ClickWheelMode.VOLUME -> Res.string.click_wheel_mode_volume
                    ClickWheelMode.QUEUE -> Res.string.click_wheel_mode_queue
                },
            )
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .size(90.dp * scale)
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(contentColor.copy(alpha = 0.45f), contentColor.copy(alpha = 0.2f))))
                    .border(1.dp, contentColor.copy(alpha = 0.3f), CircleShape)
                    .clickable(role = Role.Button) {
                        haptics.perform(HapticEvent.PRESS)
                        state.nextMode()
                    }.semantics {
                        contentDescription = modeLabel
                        stateDescription = modeName
                    },
        ) {
            when (state.mode) {
                ClickWheelMode.SEEK -> Box(Modifier.size(20.dp).border(2.dp, contentColor, CircleShape))
                ClickWheelMode.VOLUME -> Icon(MetrolistIcons.AutoMirrored.Outlined.VolumeUp, null, tint = contentColor)
                ClickWheelMode.QUEUE -> Icon(MetrolistIcons.AutoMirrored.Rounded.QueueMusic, null, tint = contentColor)
            }
        }
    }
}

@Composable
private fun BoxScope.WheelIcon(
    icon: ImageVector,
    description: String,
    tint: Color,
    alignment: Alignment,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Icon(
        imageVector = icon,
        contentDescription = description,
        tint = tint,
        modifier =
            Modifier
                .align(alignment)
                .then(modifier)
                .wheelButton(onClick)
                .padding(12.dp)
                .size(30.dp),
    )
}

@Composable
private fun Modifier.wheelButton(onClick: () -> Unit): Modifier =
    clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        role = Role.Button,
        onClick = onClick,
    )

@Composable
internal fun ClickWheelQueue(
    viewModel: PlayerViewModel,
    uiState: PlayerViewModel.PlayerUiState,
    state: ClickWheelState,
    textColor: Color,
    hasBusyBackdrop: Boolean,
    modifier: Modifier = Modifier,
) {
    val currentIndex = uiState.currentQueueIndex
    LaunchedEffect(currentIndex) {
        if (currentIndex >= 0) state.queueListState.animateScrollToItem((currentIndex - ROWS_ABOVE_CURRENT).coerceAtLeast(0))
    }
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(PlayerArtworkCornerRadius))
                .background(if (hasBusyBackdrop) Color.Black.copy(alpha = 0.45f) else Color.Transparent)
                .padding(horizontal = if (hasBusyBackdrop) 12.dp else 0.dp),
    ) {
        ClickWheelHeader(uiState, textColor)
        LazyColumn(state = state.queueListState, modifier = Modifier.weight(1f).fillMaxWidth()) {
            itemsIndexed(
                items = uiState.queueItems,
                key = { index, _ -> uiState.queueEntryKeys.getOrNull(index) ?: "index_$index" },
            ) { index, song ->
                val isCurrent = index == currentIndex
                val rowAlpha by animateFloatAsState(if (isCurrent) 1f else 0.75f, label = "clickWheelQueueRow")
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isCurrent, role = Role.Button) {
                                uiState.queueEntryKeys.getOrNull(index)?.let { viewModel.playQueueEntry(it, backward = index < currentIndex) }
                            }.graphicsLayer { alpha = rowAlpha }
                            .padding(vertical = 8.dp),
                )
            }
        }
    }
}

/** Names what is playing, left-aligned like an iPod's title bar. */
@Composable
internal fun ClickWheelHeader(
    uiState: PlayerViewModel.PlayerUiState,
    textColor: Color,
) {
    val playingFrom = uiState.queueTitle?.takeIf { it.isNotBlank() } ?: uiState.currentSong?.album
    Text(
        text = playingFrom.orEmpty(),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Normal,
        color = textColor.copy(alpha = 0.8f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
    )
}

@Composable
internal fun ClickWheelPlayModes(
    viewModel: PlayerViewModel,
    isShuffleOn: Boolean,
    repeatMode: Int,
    contentColor: Color,
) {
    val haptics = rememberMetrolistHaptics()
    Row {
        IconToggleButton(
            checked = isShuffleOn,
            onCheckedChange = {
                haptics.toggle(it)
                viewModel.toggleShuffle()
            },
        ) {
            Icon(
                MetrolistIcons.Rounded.Shuffle,
                contentDescription = stringResource(Res.string.shuffle),
                tint = if (isShuffleOn) contentColor else contentColor.copy(alpha = INACTIVE_ALPHA),
            )
        }
        IconToggleButton(
            checked = repeatMode != REPEAT_OFF,
            onCheckedChange = {
                haptics.perform(HapticEvent.PRESS)
                viewModel.toggleRepeat()
            },
        ) {
            Icon(
                if (repeatMode == REPEAT_ONE) MetrolistIcons.Rounded.RepeatOne else MetrolistIcons.Rounded.Repeat,
                contentDescription = stringResource(Res.string.repeat),
                tint = if (repeatMode != REPEAT_OFF) contentColor else contentColor.copy(alpha = INACTIVE_ALPHA),
            )
        }
    }
}

/** Signed angle in degrees swept around the wheel's center, clockwise positive. */
private fun degreesBetween(
    from: Offset,
    to: Offset,
): Float {
    val degrees = (atan2(to.y, to.x) - atan2(from.y, from.x)) * 180f / PI.toFloat()
    return when {
        degrees > 180f -> degrees - 360f
        degrees < -180f -> degrees + 360f
        else -> degrees
    }
}

internal val ClickWheelSize = 250.dp
private val QUEUE_SCROLL_PER_DEGREE = 2.dp
private val SEEK_INTERVAL = 100.milliseconds
private const val DEGREES_PER_TICK = 30f
private const val SEEK_MS_PER_DEGREE = 100f
private const val INACTIVE_ALPHA = 0.4f

// Media3 repeat mode constants, as in PlayerSession.repeatMode.
private const val REPEAT_OFF = 0
private const val REPEAT_ONE = 1
private const val VOLUME_STEP = 0.05f
private const val ROWS_ABOVE_CURRENT = 4
