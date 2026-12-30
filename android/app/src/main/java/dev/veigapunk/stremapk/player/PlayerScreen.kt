package dev.veigapunk.stremapk.player

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.CaptioningManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.AccessibilityManager as ComposeAccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as Media3R
import androidx.media3.ui.SubtitleView
import dev.veigapunk.stremapk.R
import dev.veigapunk.stremapk.download.DownloadState
import dev.veigapunk.stremapk.download.StreamDownload
import dev.veigapunk.stremapk.ui.PillButton
import dev.veigapunk.stremapk.ui.Stremapk
import dev.veigapunk.stremapk.ui.StremapkTheme
import kotlinx.coroutines.delay

private const val CONTROLS_TIMEOUT_MS = 3_500L
private const val POSITION_POLL_MS = 250L
private const val NOTICE_MS = 3_000L

private const val SEEK_HINT_MS = 600L

/** How long the player may be opening a stream before the spinner says what it waits for. */
private const val OPENING_HINT_MS = 3_000L
private const val SEEK_STEP_MS = PlayerViewModel.SEEK_STEP_MS

/** [id] makes two equal hints distinct so each double tap restarts the fade timer. */
private data class SeekHint(val forward: Boolean, val id: Int)

@Composable
fun PlayerScreen(vm: PlayerViewModel, onBack: () -> Unit) = StremapkTheme {
    val ui = vm.ui
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var panel by rememberSaveable { mutableStateOf<PlayerPanel?>(null) }
    var scrubbing by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    var seekHint by remember { mutableStateOf<SeekHint?>(null) }
    val context = LocalContext.current
    val accessibility = LocalAccessibilityManager.current
    val touchExploration = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    // Registered here, not in the controls: they hide after a few seconds of playback and
    // would drop the answer. The download starts whatever the answer; the notification is
    // only how progress shows while the player is gone.
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.toggleDownload()
    }

    LaunchedEffect(controlsVisible, ui.playWhenReady, ui.buffering, ui.ended, panel, scrubbing, interaction) {
        if (controlsVisible && ui.playWhenReady && !ui.buffering && !ui.ended && panel == null && !scrubbing) {
            // A screen reader user cannot tap an empty screen to bring the controls back.
            if (touchExploration?.isTouchExplorationEnabled == true) return@LaunchedEffect
            delay(accessibility.timeout(CONTROLS_TIMEOUT_MS, controls = true))
            controlsVisible = false
        }
    }
    // Paused by a key, a headset or another app: show the way back to playing.
    LaunchedEffect(ui.playWhenReady, ui.ended) { if (!ui.playWhenReady || ui.ended) controlsVisible = true }
    LaunchedEffect(vm.keyPresses) {
        if (vm.keyPresses > 0) {
            controlsVisible = true
            interaction++
        }
    }
    LaunchedEffect(ui.error) { if (ui.error != null) panel = null }
    LaunchedEffect(panel) { vm.panelOpen = panel != null }
    LaunchedEffect(ui.notice, ui.noticePersistent) {
        if (ui.notice != null && !ui.noticePersistent) {
            delay(accessibility.timeout(NOTICE_MS, controls = false))
            vm.clearNotice()
        }
    }
    LaunchedEffect(seekHint) {
        if (seekHint != null) {
            delay(SEEK_HINT_MS)
            seekHint = null
        }
    }
    BackHandler(enabled = panel != null) { panel = null }

    Box(Modifier.fillMaxSize().background(Stremapk.Black)) {
        VideoSurface(vm, liftSubtitles = controlsVisible && ui.error == null)
        val seek = { deltaMs: Long ->
            if (vm.seekBy(deltaMs)) seekHint = SeekHint(forward = deltaMs > 0, id = (seekHint?.id ?: 0) + 1)
        }
        // Single tap toggles the controls; double tap seeks on the outer thirds
        // and toggles playback in the middle.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { offset ->
                            val third = size.width / 3f
                            when {
                                offset.x < third -> seek(-SEEK_STEP_MS)
                                offset.x > 2 * third -> seek(SEEK_STEP_MS)
                                else -> vm.togglePlay()
                            }
                        },
                        onTap = { controlsVisible = !controlsVisible },
                    )
                }
                .semantics {
                    contentDescription = "Video"
                    onClick(label = if (controlsVisible) "Hide controls" else "Show controls") {
                        controlsVisible = !controlsVisible
                        true
                    }
                    if (panel != null) invisibleToUser()
                },
        )
        seekHint?.let { hint ->
            Text(
                text = if (hint.forward) "+10s" else "\u221210s",
                style = Stremapk.Caps,
                color = Stremapk.ColdWhite,
                modifier = Modifier
                    .align(if (hint.forward) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 64.dp)
                    .background(Stremapk.Black.copy(alpha = 0.6f), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        if (ui.buffering && ui.error == null) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(44.dp),
                color = Stremapk.Accent,
                trackColor = Color.Transparent,
                strokeWidth = 3.dp,
            )
            if (!ui.started) OpeningHint(isTorrent = vm.payload?.isTorrent == true)
        }
        AnimatedVisibility(
            visible = controlsVisible && ui.error == null,
            modifier = Modifier
                .focusProperties { canFocus = panel == null }
                .semantics { if (panel != null) invisibleToUser() },
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Controls(
                vm = vm,
                ui = ui,
                onBack = onBack,
                onOpen = { panel = it },
                onScrubbing = { scrubbing = it },
                onInteraction = { interaction++ },
                onDownload = {
                    val starts = ui.downloadable && StreamDownload.state.value !is DownloadState.Running
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && starts &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        vm.toggleDownload()
                    }
                },
            )
        }
        ui.notice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp, start = 24.dp, end = 24.dp)
                    .background(Stremapk.Black.copy(alpha = 0.8f), RoundedCornerShape(18.dp))
                    .clip(RoundedCornerShape(18.dp))
                    .then(
                        if (ui.noticePersistent) {
                            Modifier.clickable(role = Role.Button, onClick = vm::clearNotice)
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        ui.error?.let { error ->
            ErrorPane(error = error, onRetry = vm::retry, onBack = onBack)
        }
        when (panel) {
            PlayerPanel.Subtitles -> SubtitlesPanel(
                ui = ui,
                size = vm.subtitleSize,
                onSize = vm::chooseSubtitleSize,
                onSelect = { track ->
                    vm.selectText(track)
                    panel = null
                },
                onDismiss = { panel = null },
            )
            PlayerPanel.Options -> OptionsPanel(
                ui = ui,
                picture = vm.picture,
                onAudio = vm::selectAudio,
                onSpeed = vm::chooseSpeed,
                onPicture = vm::choosePicture,
                onDismiss = { panel = null },
            )
            null -> Unit
        }
    }
}

/** [timeoutMs], or longer when the user asked Android for more time to act or read. */
private fun ComposeAccessibilityManager?.timeout(timeoutMs: Long, controls: Boolean): Long =
    this?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = timeoutMs,
        containsIcons = controls,
        containsText = true,
        containsControls = controls,
    ) ?: timeoutMs

/** Under the spinner, once opening a stream takes long enough to wonder whether it works. */
@Composable
private fun BoxScope.OpeningHint(isTorrent: Boolean) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(OPENING_HINT_MS)
        visible = true
    }
    if (visible) {
        Text(
            text = if (isTorrent) "Looking for peers and the first pieces" else "Waiting for the stream",
            style = MaterialTheme.typography.bodySmall,
            color = Stremapk.Dim,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(top = 96.dp, start = 24.dp, end = 24.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoSurface(vm: PlayerViewModel, liftSubtitles: Boolean) {
    val picture = vm.picture
    val subtitleSize = vm.subtitleSize
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            PlayerView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                useController = false
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                setShutterBackgroundColor(AndroidColor.BLACK)
                setBackgroundColor(AndroidColor.BLACK)
                setKeepContentOnPlayerReset(true)
                keepScreenOn = true
                subtitleView?.setStyle(
                    CaptionStyleCompat(
                        0xFFE7EFF9.toInt(),
                        AndroidColor.TRANSPARENT,
                        AndroidColor.TRANSPARENT,
                        CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                        AndroidColor.BLACK,
                        ResourcesCompat.getFont(context, R.font.jetbrains_mono_nl_bold),
                    ),
                )
                player = vm.player
            }
        },
        update = { view ->
            view.player = vm.player
            view.showPicture(picture)
            view.subtitleView?.setFractionalTextSize(
                SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * systemCaptionScale(view.context) * subtitleSize.scale,
            )
            // Keep cues above the seek bar while controls are shown.
            view.subtitleView?.setBottomPaddingFraction(
                if (liftSubtitles) 0.3f else SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION,
            )
        },
        onRelease = { view -> view.player = null },
    )
}

/**
 * [PictureSize.Fill] crops the video frame, and PlayerView draws subtitles inside that frame,
 * so they would be cropped too: they move to the overlay, which always matches the screen.
 */
@OptIn(UnstableApi::class)
private fun PlayerView.showPicture(size: PictureSize) {
    val fill = size == PictureSize.Fill
    resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
    val subtitles = subtitleView ?: return
    val home = (if (fill) overlayFrameLayout else findViewById(Media3R.id.exo_content_frame)) ?: return
    if (subtitles.parent === home) return
    (subtitles.parent as? ViewGroup)?.removeView(subtitles)
    home.addView(subtitles)
}

/** The text size of Android's caption settings, which PlayerView applies until a size is set. */
private fun systemCaptionScale(context: Context): Float =
    context.getSystemService(CaptioningManager::class.java)?.takeIf { it.isEnabled }?.fontScale ?: 1f

@Composable
private fun Controls(
    vm: PlayerViewModel,
    ui: PlaybackUi,
    onBack: () -> Unit,
    onOpen: (PlayerPanel) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    onInteraction: () -> Unit,
    onDownload: () -> Unit,
) {
    val payload = vm.payload
    val download by StreamDownload.state.collectAsState()
    val running = (download as? DownloadState.Running)?.takeIf { it.url == payload?.url }
    var positionMs by remember { mutableLongStateOf(vm.player.currentPosition) }
    var bufferedMs by remember { mutableLongStateOf(vm.player.bufferedPosition) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    // Read only inside these lambdas: the 4 Hz poll then redraws the seek bar without
    // recomposing the controls around it.
    val shownPosition = { scrubMs ?: positionMs }
    LaunchedEffect(Unit) {
        while (true) {
            positionMs = vm.player.currentPosition
            bufferedMs = vm.player.bufferedPosition
            delay(POSITION_POLL_MS)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)))
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = 8.dp, end = 20.dp, top = 12.dp, bottom = 28.dp),
        ) {
            IconAction(R.drawable.ic_player_back, "Back", onClick = onBack)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = payload?.title.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                payload?.subtitle?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = Stremapk.Dim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            modifier = Modifier.align(Alignment.Center),
        ) {
            val disc = Modifier.background(Color.Black.copy(alpha = 0.38f), CircleShape)
            val seek = { deltaMs: Long ->
                vm.seekBy(deltaMs)
                onInteraction()
            }
            // The seek buttons stay while a seek buffers, so that they can be tapped again.
            if (ui.seekable) {
                IconAction(R.drawable.ic_player_rewind, "Back 10 seconds", disc, 56.dp, 30.dp) { seek(-SEEK_STEP_MS) }
            }
            if (ui.buffering) {
                Spacer(Modifier.size(72.dp))
            } else {
                IconAction(
                    icon = when {
                        ui.ended -> R.drawable.ic_player_replay
                        ui.playWhenReady -> R.drawable.ic_player_pause
                        else -> R.drawable.ic_player_play
                    },
                    description = when {
                        ui.ended -> "Replay"
                        ui.playWhenReady -> "Pause"
                        else -> "Play"
                    },
                    size = 72.dp,
                    iconSize = 44.dp,
                    // A dark disc keeps the glyph readable over bright frames and title cards.
                    modifier = disc,
                    onClick = {
                        vm.togglePlay()
                        onInteraction()
                    },
                )
            }
            if (ui.seekable) {
                IconAction(R.drawable.ic_player_forward, "Forward 10 seconds", disc, 56.dp, 30.dp) { seek(SEEK_STEP_MS) }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
        ) {
            SeekBar(
                positionMs = shownPosition,
                bufferedMs = { bufferedMs },
                durationMs = ui.durationMs,
                onScrub = { ms ->
                    scrubMs = ms
                    onScrubbing(ms != null)
                },
                onSeek = { ms ->
                    vm.seekTo(ms)
                    positionMs = ms
                    onInteraction()
                },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TimeLabel(shownPosition, ui.durationMs, ui.live, Modifier.weight(1f))
                val percent = running?.takeIf { it.total > 0 }?.let { (it.bytes * 100 / it.total).coerceIn(0, 100) }
                if (percent != null) {
                    Text(
                        text = "$percent%",
                        style = MaterialTheme.typography.bodySmall,
                        color = Stremapk.ColdWhite,
                    )
                }
                IconAction(
                    icon = R.drawable.ic_player_download,
                    description = when {
                        !ui.downloadable -> "Download, not available for this stream"
                        running != null -> "Downloading" + percent?.let { ", $it percent" }.orEmpty()
                        else -> "Download"
                    },
                    tint = when {
                        !ui.downloadable -> Stremapk.Dim
                        running != null -> Stremapk.Accent
                        else -> Stremapk.ColdWhite
                    },
                    onClick = {
                        onInteraction()
                        onDownload()
                    },
                )
                IconAction(
                    icon = R.drawable.ic_player_subtitles,
                    description = "Subtitles",
                    tint = if (ui.subtitlesOff) Stremapk.Dim else Stremapk.ColdWhite,
                    onClick = { onOpen(PlayerPanel.Subtitles) },
                )
                IconAction(
                    icon = R.drawable.ic_player_options,
                    description = "Audio, speed and picture",
                    tint = if (ui.speed == 1f) Stremapk.ColdWhite else Stremapk.Accent,
                    onClick = { onOpen(PlayerPanel.Options) },
                )
            }
        }
    }
}

/** Elapsed and total time; recomposes when the shown second changes, not on every poll. */
@Composable
private fun TimeLabel(positionMs: () -> Long, durationMs: Long, live: Boolean, modifier: Modifier) {
    val elapsed by remember(positionMs) { derivedStateOf { formatTime(positionMs()) } }
    Text(
        text = if (live) "LIVE" else "$elapsed / " + if (durationMs > 0) formatTime(durationMs) else "--:--",
        style = MaterialTheme.typography.bodySmall,
        color = Stremapk.ColdWhite,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * Seek bar with buffered range; drag or tap to seek, commits on release. The positions are
 * read while drawing, so playback progress costs a redraw and no recomposition.
 */
@Composable
private fun SeekBar(
    positionMs: () -> Long,
    bufferedMs: () -> Long,
    durationMs: Long,
    onScrub: (Long?) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val enabled = durationMs > 0
    var dragging by remember { mutableStateOf(false) }
    var width by remember { mutableFloatStateOf(1f) }
    fun fraction(x: Float) = (x / width).coerceIn(0f, 1f)
    // Whole percents: a screen reader focused on the bar would otherwise hear every poll.
    val percent by remember(positionMs, durationMs) {
        derivedStateOf { if (durationMs > 0) (positionMs() * 100 / durationMs).toInt().coerceIn(0, 100) else 0 }
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .semantics {
                contentDescription = "Position"
                if (enabled) {
                    stateDescription = "${formatTime(durationMs * percent / 100)} of ${formatTime(durationMs)}"
                    progressBarRangeInfo = ProgressBarRangeInfo(percent / 100f, 0f..1f)
                    setProgress { target ->
                        onSeek((target.coerceIn(0f, 1f) * durationMs).toLong())
                        true
                    }
                } else {
                    disabled()
                }
            }
            .pointerInput(enabled, durationMs) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    dragging = true
                    var f = fraction(down.position.x)
                    onScrub((f * durationMs).toLong())
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        f = fraction(change.position.x)
                        onScrub((f * durationMs).toLong())
                        change.consume()
                    }
                    dragging = false
                    onScrub(null)
                    onSeek((f * durationMs).toLong())
                }
            },
    ) {
        width = size.width
        val track = 3.dp.toPx()
        val y = size.height / 2
        val radius = CornerRadius(track / 2)
        fun bar(to: Float, color: Color) = drawRoundRect(
            color = color,
            topLeft = Offset(0f, y - track / 2),
            size = Size(size.width * to.coerceIn(0f, 1f), track),
            cornerRadius = radius,
        )
        bar(1f, Stremapk.ColdWhite.copy(alpha = 0.18f))
        if (enabled) {
            bar(bufferedMs().toFloat() / durationMs, Stremapk.ColdWhite.copy(alpha = 0.4f))
            val played = (positionMs().toFloat() / durationMs).coerceIn(0f, 1f)
            bar(played, Stremapk.Accent)
            drawCircle(
                color = Stremapk.Accent,
                radius = (if (dragging) 8.dp else 6.dp).toPx(),
                center = Offset(size.width * played, y),
            )
        }
    }
}

@Composable
private fun BoxScope.ErrorPane(error: PlaybackError, onRetry: () -> Unit, onBack: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .align(Alignment.Center)
            .widthIn(max = 460.dp)
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(24.dp),
    ) {
        Text(
            text = "PLAYBACK FAILED",
            style = Stremapk.Caps,
            color = Stremapk.Accent,
            modifier = Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = error.message,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(error.code, style = MaterialTheme.typography.bodySmall, color = Stremapk.Dim)
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("RETRY", primary = true, onClick = onRetry)
            PillButton("BACK", primary = false, onClick = onBack)
        }
    }
}

@Composable
private fun IconAction(
    @DrawableRes icon: Int,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    iconSize: Dp = 24.dp,
    tint: Color = Stremapk.ColdWhite,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Icon(painterResource(icon), contentDescription = description, tint = tint, modifier = Modifier.size(iconSize))
    }
}

private fun formatTime(ms: Long): String {
    if (ms == C.TIME_UNSET || ms < 0) return "--:--"
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
