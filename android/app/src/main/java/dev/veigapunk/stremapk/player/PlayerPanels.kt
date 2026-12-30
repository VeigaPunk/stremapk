package dev.veigapunk.stremapk.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.veigapunk.stremapk.ui.Stremapk
import kotlinx.coroutines.flow.first

/** The side panels of the player, opened from the bottom row of the controls. */
enum class PlayerPanel { Subtitles, Options }

/** Off, the tracks in the file, the addons' tracks, and the text size. */
@Composable
internal fun SubtitlesPanel(
    ui: PlaybackUi,
    size: SubtitleSize,
    onSize: (SubtitleSize) -> Unit,
    onSelect: (TextTrack?) -> Unit,
    onDismiss: () -> Unit,
) = SidePanel("Subtitles", onDismiss) { firstModifier ->
    // First, not last: a title can come with 200 external tracks.
    item {
        Choices(
            "TEXT SIZE", SubtitleSize.entries, size, SubtitleSize::label, onSize,
            firstOptionModifier = firstModifier,
        )
    }
    item {
        SectionLabel("SUBTITLES")
        TrackRow("Off", null, ui.subtitlesOff) { onSelect(null) }
    }
    tracks("EMBEDDED", ui.embedded, onSelect)
    tracks("EXTERNAL", ui.externals, onSelect)
    if (ui.embedded.isEmpty() && ui.externals.isEmpty()) item { Remark("No subtitles for this stream") }
}

/** Audio track, speed and picture size. Stays open, so that a choice can be compared. */
@Composable
internal fun OptionsPanel(
    ui: PlaybackUi,
    picture: PictureSize,
    onAudio: (AudioTrack) -> Unit,
    onSpeed: (Float) -> Unit,
    onPicture: (PictureSize) -> Unit,
    onDismiss: () -> Unit,
) = SidePanel("Audio and picture", onDismiss) { firstModifier ->
    item { SectionLabel("AUDIO") }
    itemsIndexed(ui.audio) { index, track ->
        TrackRow(
            track.label, track.detail, track.selected, track.supported,
            modifier = if (index == 0) firstModifier else Modifier,
        ) { onAudio(track) }
    }
    if (ui.audio.isEmpty()) item { Remark("No audio track found yet") }
    // A live stream has nothing ahead to speed into.
    if (!ui.live) {
        item {
            Choices(
                "SPEED", PLAYBACK_SPEEDS, ui.speed, ::speedLabel, onSpeed,
                firstOptionModifier = if (ui.audio.isEmpty()) firstModifier else Modifier,
            )
        }
    }
    item {
        Choices(
            "PICTURE", PictureSize.entries, picture, PictureSize::label, onPicture,
            firstOptionModifier = if (ui.audio.isEmpty() && ui.live) firstModifier else Modifier,
        )
    }
}

@Composable
private fun SidePanel(
    title: String,
    onDismiss: () -> Unit,
    content: LazyListScope.(Modifier) -> Unit,
) {
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // LazyColumn composes its rows on the first measure pass, after composition.
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
        focusRequester.requestFocus()
    }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } }
                .semantics {
                    contentDescription = "Close panel"
                    onClick {
                        onDismiss()
                        true
                    }
                },
        )
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(vertical = 16.dp),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .widthIn(min = 240.dp, max = 340.dp)
                .background(Stremapk.Black)
                .pointerInput(Unit) { detectTapGestures { } }
                .windowInsetsPadding(WindowInsets.displayCutout)
                .semantics { paneTitle = title },
            content = { content(Modifier.focusRequester(focusRequester)) },
        )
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
        modifier = Modifier
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp)
            .semantics { heading() },
    )
}

@Composable
private fun Remark(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = Stremapk.Dim,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
    )
}

@Composable
private fun TrackRow(
    label: String,
    detail: String?,
    selected: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 20.dp, vertical = 8.dp),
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
                color = when {
                    !enabled -> Stremapk.Dim
                    selected -> Stremapk.ColdWhite
                    else -> Stremapk.ColdWhite.copy(alpha = 0.8f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            detail?.let {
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
}

/** A labelled row of pills of which one is chosen; wraps when large text needs the room. */
@Composable
private fun <T> Choices(
    label: String,
    options: List<T>,
    chosen: T,
    name: (T) -> String,
    onChoose: (T) -> Unit,
    firstOptionModifier: Modifier = Modifier,
) {
    SectionLabel(label)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    ) {
        options.forEachIndexed { index, option ->
            val selected = option == chosen
            Box(
                contentAlignment = Alignment.Center,
                modifier = (if (index == 0) firstOptionModifier else Modifier)
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .clip(CircleShape)
                    .background(if (selected) Stremapk.Accent.copy(alpha = 0.35f) else Color.Transparent)
                    .border(
                        BorderStroke(1.dp, if (selected) Stremapk.Accent else Stremapk.Dim.copy(alpha = 0.5f)),
                        CircleShape,
                    )
                    .selectable(selected = selected, role = Role.RadioButton) { onChoose(option) }
                    .padding(horizontal = 14.dp),
            ) {
                Text(name(option), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
