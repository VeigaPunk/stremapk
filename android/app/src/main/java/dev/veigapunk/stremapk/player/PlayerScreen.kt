package dev.veigapunk.stremapk.player

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.view.ViewGroup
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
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

private const val SEEK_STEP_MS = 10_000L
private const val SEEK_HINT_MS = 600L

/** [id] makes two equal hints distinct so each double tap restarts the fade timer. */
private data class SeekHint(val forward: Boolean, val id: Int)

@Composable
fun PlayerScreen(vm: PlayerViewModel, onBack: () -> Unit) = StremapkTheme {
    val ui = vm.ui
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var tracksOpen by rememberSaveable { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    var seekHint by remember { mutableStateOf<SeekHint?>(null) }
    val context = LocalContext.current
    // Registered here, not in the controls: they hide after a few seconds of playback and
    // would drop the answer. The download starts whatever the answer; the notification is
    // only how progress shows while the player is gone.
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.toggleDownload()
    }

    LaunchedEffect(controlsVisible, ui.playWhenReady, ui.buffering, ui.ended, tracksOpen, scrubbing, interaction) {
        if (controlsVisible && ui.playWhenReady && !ui.buffering && !ui.ended && !tracksOpen && !scrubbing) {
            delay(CONTROLS_TIMEOUT_MS)
            controlsVisible = false
        }
    }
    LaunchedEffect(ui.ended) { if (ui.ended) controlsVisible = true }
    LaunchedEffect(ui.notice) {
        if (ui.notice != null) {
            delay(NOTICE_MS)
            vm.clearNotice()
        }
    }
    LaunchedEffect(seekHint) {
        if (seekHint != null) {
            delay(SEEK_HINT_MS)
            seekHint = null
        }
    }
    BackHandler(enabled = tracksOpen) { tracksOpen = false }

    Box(Modifier.fillMaxSize().background(Stremapk.Black)) {
        VideoSurface(vm, liftSubtitles = controlsVisible && ui.error == null)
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
                                offset.x < third -> {
                                    vm.seekBy(-SEEK_STEP_MS)
                                    seekHint = SeekHint(forward = false, id = (seekHint?.id ?: 0) + 1)
                                }
                                offset.x > 2 * third -> {
                                    vm.seekBy(SEEK_STEP_MS)
                                    seekHint = SeekHint(forward = true, id = (seekHint?.id ?: 0) + 1)
                                }
                                else -> vm.togglePlay()
                            }
                        },
                        onTap = { controlsVisible = !controlsVisible },
                    )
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
        }
        AnimatedVisibility(
            visible = controlsVisible && ui.error == null,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Controls(
                vm = vm,
                ui = ui,
                onBack = onBack,
                onOpenTracks = { tracksOpen = true },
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
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp)
                    .background(Stremapk.Black.copy(alpha = 0.8f), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        ui.error?.let { error ->
            ErrorPane(error = error, onRetry = vm::retry, onBack = onBack)
        }
        if (tracksOpen) {
            TracksPanel(
                ui = ui,
                onSelect = { track ->
                    vm.selectText(track)
                    tracksOpen = false
                },
                onDismiss = { tracksOpen = false },
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoSurface(vm: PlayerViewModel, liftSubtitles: Boolean) {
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
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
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
            // Keep cues above the seek bar while controls are shown.
            view.subtitleView?.setBottomPaddingFraction(
                if (liftSubtitles) 0.3f else SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION,
            )
        },
        onRelease = { view -> view.player = null },
    )
}

@Composable
private fun Controls(
    vm: PlayerViewModel,
    ui: PlaybackUi,
    onBack: () -> Unit,
    onOpenTracks: () -> Unit,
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

        if (!ui.buffering) {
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
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.38f), CircleShape),
                onClick = {
                    vm.togglePlay()
                    onInteraction()
                },
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = 20.dp, end = 12.dp, top = 28.dp, bottom = 8.dp),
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
                TimeLabel(positionMs = shownPosition, durationMs = ui.durationMs)
                Spacer(Modifier.weight(1f))
                if (running != null && running.total > 0) {
                    Text(
                        text = "${(running.bytes * 100 / running.total).coerceIn(0, 100)}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = Stremapk.ColdWhite,
                    )
                }
                IconAction(
                    icon = R.drawable.ic_player_download,
                    description = "Download",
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
                    onClick = onOpenTracks,
                )
            }
        }
    }
}

/** Elapsed and total time; recomposes when the shown second changes, not on every poll. */
@Composable
private fun TimeLabel(positionMs: () -> Long, durationMs: Long) {
    val elapsed by remember(positionMs) { derivedStateOf { formatTime(positionMs()) } }
    Text(
        text = "$elapsed / " + if (durationMs > 0) formatTime(durationMs) else "--:--",
        style = MaterialTheme.typography.bodySmall,
        color = Stremapk.ColdWhite,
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

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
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
            .padding(24.dp),
    ) {
        Text("PLAYBACK FAILED", style = Stremapk.Caps, color = Stremapk.Accent)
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
private fun TracksPanel(ui: PlaybackUi, onSelect: (TextTrack?) -> Unit, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        )
        // Lazy: OpenSubtitles returns up to PlayerPayload.MAX_SUBTITLES rows.
        LazyColumn(
            contentPadding = PaddingValues(vertical = 16.dp),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .widthIn(min = 240.dp, max = 340.dp)
                .background(Stremapk.Black)
                .pointerInput(Unit) { detectTapGestures { } }
                .windowInsetsPadding(WindowInsets.displayCutout),
        ) {
            item {
                SectionLabel("SUBTITLES")
                TrackRow("Off", null, ui.subtitlesOff) { onSelect(null) }
            }
            tracks("EMBEDDED", ui.embedded, onSelect)
            tracks("EXTERNAL", ui.externals, onSelect)
            if (ui.embedded.isEmpty() && ui.externals.isEmpty()) {
                item {
                    Text(
                        text = "No subtitle tracks",
                        style = MaterialTheme.typography.bodySmall,
                        color = Stremapk.Dim,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

private fun LazyListScope.tracks(label: String, tracks: List<TextTrack>, onSelect: (TextTrack?) -> Unit) {
    if (tracks.isEmpty()) return
    item { SectionLabel(label) }
    items(tracks) { track -> TrackRow(track.label, track.detail, track.selected) { onSelect(track) } }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = Stremapk.Caps.copy(fontSize = 11.sp),
        color = Stremapk.Dim,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
    )
}

@Composable
private fun TrackRow(label: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(if (selected) Stremapk.Accent else Stremapk.Dim.copy(alpha = 0.3f), CircleShape),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected) Stremapk.ColdWhite else Stremapk.ColdWhite.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            detail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Stremapk.Dim, maxLines = 1)
            }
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
