package dev.veigapunk.stremapk.player

import android.app.Application
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import dev.veigapunk.stremapk.bridge.PlayerPayload
import dev.veigapunk.stremapk.bridge.SubtitleSource
import dev.veigapunk.stremapk.bridge.WebChannel
import dev.veigapunk.stremapk.download.DownloadState
import dev.veigapunk.stremapk.download.StreamDownload
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * One row of the subtitle picker. Embedded rows carry their track [group];
 * external rows point at `payload.subtitles[external]` and are attached lazily.
 */
data class TextTrack(
    val label: String,
    val detail: String?,
    val selected: Boolean,
    val group: Tracks.Group? = null,
    val index: Int = 0,
    val external: Int? = null,
)

/** One row of the audio picker: track [index] of the [group]th audio group. */
data class AudioTrack(
    val label: String,
    val detail: String?,
    val selected: Boolean,
    val supported: Boolean,
    val group: Int,
    val index: Int,
)

data class PlaybackError(val message: String, val code: String)

data class PlaybackUi(
    val playWhenReady: Boolean = false,
    val buffering: Boolean = true,
    /** The current payload has been ready to play once; until then the player is still opening it. */
    val started: Boolean = false,
    val ended: Boolean = false,
    val durationMs: Long = 0L,
    val error: PlaybackError? = null,
    val subtitlesOff: Boolean = true,
    val embedded: List<TextTrack> = emptyList(),
    val externals: List<TextTrack> = emptyList(),
    val audio: List<AudioTrack> = emptyList(),
    val speed: Float = 1f,
    val live: Boolean = false,
    val seekable: Boolean = false,
    val notice: String? = null,
    /** True for failures that stay on screen until tapped or replaced, instead of timing out. */
    val noticePersistent: Boolean = false,
    /**
     * False for adaptive and live streams: an HLS or DASH URL is a playlist, not the
     * media, and a live stream has no end. The download button shows it disabled.
     */
    val downloadable: Boolean = false,
)

/**
 * Owns the ExoPlayer so playback survives Activity recreation and reports
 * progress to stremio-core through [WebChannel] (docs/contract.md §3).
 *
 * External subtitles are attached one at a time, only when picked: OpenSubtitles
 * returns dozens of entries and a single dead URL would otherwise fail the
 * whole MergingMediaSource before playback starts.
 */
@OptIn(UnstableApi::class)
class PlayerViewModel(
    application: Application,
    private val saved: SavedStateHandle,
) : AndroidViewModel(application) {

    val player: ExoPlayer = ExoPlayer.Builder(application)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()

    var payload: PlayerPayload? by mutableStateOf(null)
        private set

    var ui: PlaybackUi by mutableStateOf(PlaybackUi())
        private set

    private val prefs = PlayerPrefs(application)

    var picture: PictureSize by mutableStateOf(prefs.picture)
        private set

    var subtitleSize: SubtitleSize by mutableStateOf(prefs.subtitleSize)
        private set

    /** Counts key presses the player acted on; the screen shows its controls for each. */
    var keyPresses: Int by mutableIntStateOf(0)
        private set

    /** True while a side panel covers the player, so keys go to the panel instead of playback. */
    var panelOpen: Boolean = false

    private var mediaSourceFactory: DefaultMediaSourceFactory? = null
    private var notice: String? = null
    private var noticePersistent = false
    private var loadedPayloadJson: String? = null

    /** The notice on screen asks for a second tap on the download button; only that tap acts. */
    private var confirmArmed = false
    private var started = false

    /** The missing decoder was already reported for the current payload. */
    private var decoderNoticeShown = false
    private var closedByWeb = false

    /** Index into payload.subtitles currently attached to the media source. */
    private var attachedExternal: Int?
        get() = saved.get<Int>(KEY_EXTERNAL)
        set(value) {
            saved[KEY_EXTERNAL] = value
        }

    /**
     * The picked audio track as (group, index) among the audio groups; null leaves the choice
     * to Media3. Kept by position because attaching an external subtitle wraps the source and
     * gives every track group a new identity, which drops the override ([applyAudioChoice]).
     */
    private var audioChoice: IntArray?
        get() = saved.get<IntArray>(KEY_AUDIO)
        set(value) {
            saved[KEY_AUDIO] = value
        }

    /** True once playback reached READY with [attachedExternal] attached. */
    private var externalConfirmed = false

    /** Select [attachedExternal]'s track as soon as it shows up in currentTracks. */
    private var selectExternalPending = false

    /**
     * Picker rows of the payload's external subtitles, unselected. Naming and sorting up to
     * 200 languages is done once per payload, not on every player event ([refreshUi]).
     */
    private var externalRows: List<TextTrack> = emptyList()

    /** External subtitles whose download failed for the current payload. */
    private val failedExternals = mutableSetOf<Int>()

    /** [attachedExternal] follows the profile's language; nobody picked it. A failure then falls back quietly. */
    private var autoExternal = false

    /** Load errors of [attachedExternal] since it last loaded; Media3 retries transient failures. */
    private var externalLoadFailures = 0

    /**
     * Media3 keeps playing when a side-loaded subtitle download fails; surface
     * it instead of leaving a silently empty track selected. onLoadError also fires
     * before Media3 retries, so only mark the subtitle once it gives up (`wasCanceled`)
     * or has failed [MAX_SUBTITLE_LOAD_FAILURES] times in a row.
     */
    private val subtitleLoadErrors = object : AnalyticsListener {
        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) {
            if (attachedFrom(loadEventInfo) != null) externalLoadFailures = 0
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: java.io.IOException,
            wasCanceled: Boolean,
        ) {
            val index = attachedFrom(loadEventInfo) ?: return
            externalLoadFailures += 1
            if (!wasCanceled && externalLoadFailures < MAX_SUBTITLE_LOAD_FAILURES) return
            if (!failedExternals.add(index)) return
            selectExternalPending = false
            val embedded = if (autoExternal) embeddedChoice(player.currentTracks) else null
            val params = player.trackSelectionParameters.buildUpon()
            if (embedded != null) {
                params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(embedded)
            } else {
                notice = SUBTITLE_FAILED
                noticePersistent = true
                params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            }
            player.trackSelectionParameters = params.build()
            refreshUi()
        }

        /** [attachedExternal] when [info] is about its file. */
        private fun attachedFrom(info: LoadEventInfo): Int? {
            val index = attachedExternal ?: return null
            val url = payload?.subtitles?.getOrNull(index)?.url ?: return null
            return index.takeIf { info.dataSpec.uri.toString() == url || info.uri.toString() == url }
        }
    }

    /** Content-Type of the last answer for the stream URL itself, for [StreamType.afterUnrecognized]. */
    private var streamContentType: String? = null

    private val streamResponses = object : AnalyticsListener {
        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) = record(loadEventInfo)

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: java.io.IOException,
            wasCanceled: Boolean,
        ) = record(loadEventInfo)

        private fun record(info: LoadEventInfo) {
            if (info.dataSpec.uri.toString() != payload?.url) return
            info.responseHeaders.entries
                .firstOrNull { (name, _) -> name.equals("Content-Type", ignoreCase = true) }
                ?.value?.firstOrNull()
                ?.let { streamContentType = it }
        }
    }

    /**
     * HLS or DASH MIME type when known ([StreamType]); null lets Media3 pick, which means
     * progressive for a URL without `.m3u8`/`.mpd`.
     */
    private var streamMime: String?
        get() = saved.get<String>(KEY_MIME)
        set(value) {
            saved[KEY_MIME] = value
        }

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (payload == null) return
            reportTime()
            WebChannel.pausedChanged(!playWhenReady)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (payload == null) return
            when (playbackState) {
                Player.STATE_READY -> {
                    externalConfirmed = true
                    started = true
                }
                Player.STATE_ENDED -> {
                    reportTime()
                    WebChannel.ended()
                }
                else -> Unit
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            applyAudioChoice(tracks)
            reportMissingDecoder(tracks)
            if (selectExternalPending) {
                val group = attachedGroup(tracks) ?: return
                selectExternalPending = false
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
                    .build()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // Paused or stalled past the live window: rejoin at the live edge.
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                player.seekToDefaultPosition()
                player.prepare()
                return
            }
            // No known container in the bytes: an adaptive stream behind a URL without
            // `.m3u8`/`.mpd`. Retry once with the type its Content-Type suggests. Torrent
            // files are always progressive.
            val current = payload
            if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
                streamMime == null && current != null && !current.isTorrent
            ) {
                val retryAs = StreamType.afterUnrecognized(streamContentType)
                if (retryAs != null) {
                    streamMime = retryAs
                    prepareSource(player.currentPosition)
                    return
                }
            }
            // A picked subtitle that never played is the likely culprit: drop it and resume. One that came
            // with the video may be innocent, so it stays in the picker while the video tries again without it.
            if (attachedExternal != null && !externalConfirmed) {
                if (!autoExternal) {
                    notice = SUBTITLE_FAILED
                    noticePersistent = true
                    attachedExternal?.let(failedExternals::add)
                }
                attachedExternal = null
                autoExternal = false
                selectExternalPending = false
                prepareSource(player.currentPosition)
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            refreshUi()
        }
    }

    init {
        saved.get<Float>(KEY_SPEED)?.let(player::setPlaybackSpeed)
        player.addListener(listener)
        player.addAnalyticsListener(subtitleLoadErrors)
        player.addAnalyticsListener(streamResponses)
        viewModelScope.launch {
            while (isActive) {
                delay(PROGRESS_INTERVAL_MS)
                if (player.isPlaying) {
                    reportTime()
                    savePosition()
                }
            }
        }
        // drop(1) skips the value replayed on subscription, so an old download result is
        // not announced when a player opens after it happened.
        viewModelScope.launch {
            StreamDownload.state.drop(1).collect { state ->
                when (state) {
                    is DownloadState.Done -> show("Saved to ${state.location}")
                    is DownloadState.Failed -> show("Download failed: ${state.message}", persistent = true)
                    else -> Unit
                }
            }
        }
    }

    /**
     * Loads [payloadJson] unless it is already playing. Resumes from the saved
     * position after process recreation, otherwise from `startPositionMs`.
     * Returns false (after notifying the web) when the payload is invalid.
     */
    fun load(payloadJson: String?): Boolean {
        // Keep only a hash in SavedStateHandle: the payload string itself is tens or
        // hundreds of KB and a saved-state Bundle rides a Binder transaction on onStop.
        val loadedHash = saved.get<Int>(KEY_PAYLOAD_HASH)
        val payloadHash = payloadJson?.hashCode() ?: 0
        if (payload != null && payloadJson != null && payloadJson == loadedPayloadJson) return true
        val parsed = PlayerPayload.parse(payloadJson).getOrElse { error ->
            WebChannel.playError(error.message ?: "Invalid play payload")
            return false
        }
        val restoring = loadedHash != null && payloadHash == loadedHash
        val start = if (restoring) {
            saved.get<Long>(KEY_POSITION) ?: parsed.startPositionMs
        } else {
            parsed.startPositionMs
        }
        if (!restoring) {
            attachedExternal = preferredExternal(parsed.subtitles, parsed.subtitlesLanguage)
            autoExternal = attachedExternal != null
            audioChoice = null
            failedExternals.clear()
            externalLoadFailures = 0
            streamMime = StreamType.fromContentType(parsed.contentType) ?: StreamType.fromUrl(parsed.url)
        }
        streamContentType = null
        loadedPayloadJson = payloadJson
        saved[KEY_PAYLOAD_HASH] = payloadHash
        saved[KEY_POSITION] = start
        payload = parsed
        externalRows = nameExternals(parsed.subtitles)
        notice = null
        noticePersistent = false
        started = false
        decoderNoticeShown = false
        mediaSourceFactory = DefaultMediaSourceFactory(StreamDataSources.factory(getApplication(), parsed))
            .setLoadErrorHandlingPolicy(NoRetryOnClientError)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, parsed.subtitlesLanguage.isNullOrBlank())
            .setPreferredAudioLanguage(parsed.audioLanguage?.let(Util::normalizeLanguageCode))
            .setPreferredTextLanguage(parsed.subtitlesLanguage?.let(Util::normalizeLanguageCode))
            .build()
        selectExternalPending = attachedExternal != null
        prepareSource(start)
        player.playWhenReady = true
        return true
    }

    fun togglePlay() {
        when {
            player.playbackState == Player.STATE_ENDED -> {
                player.seekTo(0L)
                player.play()
            }
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val duration = player.duration
        val target = if (duration == C.TIME_UNSET) positionMs else positionMs.coerceIn(0L, duration)
        player.seekTo(target.coerceAtLeast(0L))
        savePosition()
    }

    /** False, and no change, while the stream cannot seek: Media3 would restart it instead. */
    fun seekBy(deltaMs: Long): Boolean {
        if (!player.isCurrentMediaItemSeekable) return false
        seekTo(player.currentPosition + deltaMs)
        return true
    }

    /** Acts on a [playerKey]. False when an error pane or side panel is up, so its controls get the key. */
    internal fun onKey(key: PlayerKey, repeated: Boolean): Boolean {
        if (payload == null || ui.error != null || panelOpen) return false
        when (key) {
            PlayerKey.Back -> seekBy(-SEEK_STEP_MS)
            PlayerKey.Forward -> seekBy(SEEK_STEP_MS)
            PlayerKey.Toggle -> if (!repeated) togglePlay()
            PlayerKey.Play -> if (!player.playWhenReady || ui.ended) togglePlay()
            PlayerKey.Pause -> player.pause()
        }
        keyPresses++
        return true
    }

    fun choosePicture(size: PictureSize) {
        picture = size
        prefs.picture = size
    }

    fun chooseSubtitleSize(size: SubtitleSize) {
        subtitleSize = size
        prefs.subtitleSize = size
    }

    /** Lasts until the player closes; the next video starts at normal speed. */
    fun chooseSpeed(speed: Float) {
        saved[KEY_SPEED] = speed
        player.setPlaybackSpeed(speed)
    }

    fun selectAudio(track: AudioTrack) {
        audioChoice = intArrayOf(track.group, track.index)
        applyAudioChoice(player.currentTracks)
        refreshUi()
    }

    fun retry() {
        if (payload == null) return
        notice = null
        noticePersistent = false
        player.prepare()
        player.play()
    }

    /**
     * Starts, reports or cancels the one download slot. A second tap while the
     * "tap again" notice is on screen cancels; once it clears, a tap reports instead.
     */
    fun toggleDownload() {
        val current = payload ?: return
        val state = StreamDownload.state.value
        when {
            !ui.downloadable -> show("HLS, DASH and live streams cannot be downloaded")
            state is DownloadState.Running && state.url == current.url -> {
                if (confirmArmed) {
                    StreamDownload.cancel(getApplication())
                    show("Download cancelled")
                } else {
                    val percent = if (state.total > 0) " ${state.bytes * 100 / state.total}%" else ""
                    show("Downloading$percent. Tap again to cancel")
                    confirmArmed = true
                }
            }
            state is DownloadState.Running -> show("Another download is running")
            state is DownloadState.Done && state.url == current.url && !confirmArmed -> {
                show("Already saved to ${state.location}. Tap again for another copy")
                confirmArmed = true
            }
            else -> {
                val container = player.videoFormat?.containerMimeType ?: player.audioFormat?.containerMimeType
                if (StreamDownload.start(getApplication(), current, container)) show("Download started")
            }
        }
    }

    private fun show(text: String, persistent: Boolean = false) {
        notice = text
        noticePersistent = persistent
        confirmArmed = false
        refreshUi()
    }

    /** `null` turns subtitles off. */
    fun selectText(track: TextTrack?) {
        notice = null
        noticePersistent = false
        externalLoadFailures = 0
        if (track?.external != null && track.external in failedExternals) {
            notice = SUBTITLE_FAILED
            noticePersistent = true
            refreshUi()
            return
        }
        // The picked external subtitle, when it is the one already in the media source.
        val attached = if (track?.external == attachedExternal) attachedGroup(player.currentTracks) else null
        val params = player.trackSelectionParameters.buildUpon()
        when {
            track == null -> params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            track.group != null -> params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.index))
            attached != null -> params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(attached.mediaTrackGroup, 0))
            else -> {
                attachedExternal = track.external
                autoExternal = false
                selectExternalPending = true
                prepareSource(player.currentPosition)
                refreshUi()
                return
            }
        }
        player.trackSelectionParameters = params.build()
        refreshUi()
    }

    /** Activity went to the background. */
    fun onBackground() {
        player.pause()
        savePosition()
    }

    /** The web asked to close the player; it already knows, so skip `player-closed`. */
    fun markClosedByWeb() {
        closedByWeb = true
    }

    fun clearNotice() {
        notice = null
        noticePersistent = false
        confirmArmed = false
        refreshUi()
    }

    override fun onCleared() {
        if (payload != null) {
            reportTime()
            if (!closedByWeb) {
                WebChannel.playerClosed(
                    timeMs = player.currentPosition,
                    durationMs = knownDuration(),
                    ended = player.playbackState == Player.STATE_ENDED,
                )
            }
        }
        player.removeAnalyticsListener(subtitleLoadErrors)
        player.removeAnalyticsListener(streamResponses)
        player.removeListener(listener)
        player.release()
    }

    private fun prepareSource(positionMs: Long) {
        val current = payload ?: return
        val factory = mediaSourceFactory ?: return
        val source: MediaSource = factory.createMediaSource(mediaItem(current, attachedExternal))
        externalConfirmed = false
        player.setMediaSource(source, positionMs)
        player.prepare()
    }

    private fun reportTime() {
        if (payload == null || player.playbackState == Player.STATE_IDLE) return
        val duration = knownDuration()
        if (duration == 0L && !player.isCurrentMediaItemLive) return
        val time = if (player.playbackState == Player.STATE_ENDED) duration else player.currentPosition
        WebChannel.timeChanged(time, duration)
    }

    private fun savePosition() {
        if (payload != null) saved[KEY_POSITION] = player.currentPosition
    }

    private fun applyAudioChoice(tracks: Tracks) {
        val (groupIndex, trackIndex) = audioChoice ?: return
        val group = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.getOrNull(groupIndex)?.mediaTrackGroup ?: return
        if (trackIndex >= group.length) return
        val wanted = TrackSelectionOverride(group, trackIndex)
        val params = player.trackSelectionParameters
        if (params.overrides[group] == wanted) return
        player.trackSelectionParameters = params.buildUpon().setOverrideForType(wanted).build()
    }

    /** Media3 plays what it can and stays silent about the rest: no sound, or no picture. */
    private fun reportMissingDecoder(tracks: Tracks) {
        if (decoderNoticeShown) return
        fun missing(type: Int) = tracks.containsType(type) && !tracks.isTypeSupported(type, true)
        val text = when {
            missing(C.TRACK_TYPE_VIDEO) -> "This device cannot decode the picture of this stream"
            missing(C.TRACK_TYPE_AUDIO) -> "This device cannot decode the sound of this stream"
            else -> return
        }
        decoderNoticeShown = true
        show(text, persistent = true)
    }

    private fun knownDuration(): Long = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L

    /** The embedded subtitles in the profile's language, for when the external ones in it cannot be loaded. */
    private fun embeddedChoice(tracks: Tracks): TrackSelectionOverride? {
        val wanted = normalized(payload?.subtitlesLanguage).ifEmpty { return null }
        val attached = attachedGroup(tracks)
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_TEXT || group == attached) continue
            val index = (0 until group.length).firstOrNull {
                group.isTrackSupported(it) && normalized(group.getTrackFormat(it).language) == wanted
            } ?: continue
            return TrackSelectionOverride(group.mediaTrackGroup, index)
        }
        return null
    }

    private fun attachedGroup(tracks: Tracks): Tracks.Group? {
        val id = attachedExternal?.let(::externalId) ?: return null
        return tracks.groups.firstOrNull { group ->
            group.type == C.TRACK_TYPE_TEXT && group.getTrackFormat(0).id?.contains(id) == true
        }
    }

    private fun refreshUi() {
        val state = player.playbackState
        val tracks = player.currentTracks
        // A failed download leaves Media3 reporting the dead track as selected; show it as off.
        val attached = attachedGroup(tracks)
        val liveAttached = attached?.takeUnless { attachedExternal in failedExternals }
        val textSelected = tracks.groups.any {
            it.type == C.TRACK_TYPE_TEXT && it.isSelected && (it != attached || liveAttached != null)
        }
        ui = PlaybackUi(
            playWhenReady = player.playWhenReady,
            buffering = state == Player.STATE_BUFFERING ||
                (state == Player.STATE_IDLE && player.playerError == null),
            started = started,
            ended = state == Player.STATE_ENDED,
            durationMs = knownDuration(),
            error = player.playerError?.let(::describe),
            subtitlesOff = !textSelected && !selectExternalPending,
            embedded = embeddedTracks(tracks, attached),
            externals = externalTracks(liveAttached),
            audio = audioTracks(tracks),
            speed = player.playbackParameters.speed,
            live = player.isCurrentMediaItemLive,
            seekable = player.isCurrentMediaItemSeekable,
            notice = notice,
            noticePersistent = noticePersistent,
            downloadable = streamMime == null && !player.isCurrentMediaItemLive,
        )
    }

    private fun embeddedTracks(tracks: Tracks, attached: Tracks.Group?): List<TextTrack> {
        var n = 0
        return tracks.groups
            .filter { it.type == C.TRACK_TYPE_TEXT && it != attached }
            .flatMap { group ->
                (0 until group.length).filter(group::isTrackSupported).map { index ->
                    val format = group.getTrackFormat(index)
                    n += 1
                    TextTrack(
                        label = languageName(format.language) ?: format.label ?: "Track $n",
                        detail = format.label?.takeIf { languageName(format.language) != null },
                        selected = group.isTrackSelected(index),
                        group = group,
                        index = index,
                    )
                }
            }
    }

    private fun audioTracks(tracks: Tracks): List<AudioTrack> {
        var n = 0
        return tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMapIndexed { groupIndex, group ->
            (0 until group.length).map { index ->
                val format = group.getTrackFormat(index)
                val language = languageName(format.language)
                val supported = group.isTrackSupported(index)
                n += 1
                AudioTrack(
                    label = language ?: format.label ?: "Track $n",
                    detail = if (supported) {
                        listOfNotNull(
                            format.label?.takeIf { language != null && it != language },
                            audioDetail(format.channelCount, format.sampleMimeType),
                        ).joinToString(" · ").ifEmpty { null }
                    } else {
                        "Not supported by this device"
                    },
                    selected = group.isTrackSelected(index),
                    supported = supported,
                    group = groupIndex,
                    index = index,
                )
            }
        }
    }

    /** [externalRows] with the current selection and failures applied. */
    private fun externalTracks(attached: Tracks.Group?): List<TextTrack> = externalRows.map { row ->
        val selected = row.external == attachedExternal && (selectExternalPending || attached?.isSelected == true)
        val failed = row.external in failedExternals
        if (selected || failed) {
            row.copy(selected = selected, detail = if (failed) "Unavailable" else row.detail)
        } else {
            row
        }
    }

    private fun nameExternals(subs: List<SubtitleSource>): List<TextTrack> {
        val device = Locale.getDefault().language
        val seen = HashMap<String, Int>()
        return subs.indices
            .sortedBy { i -> if (normalized(subs[i].lang) == device) 0 else 1 }
            .map { i ->
                val sub = subs[i]
                val name = languageName(sub.lang) ?: sub.lang ?: "Subtitle"
                val count = seen.merge(name, 1, Int::plus)!!
                TextTrack(
                    label = if (count > 1) "$name $count" else name,
                    detail = sub.label,
                    selected = false,
                    external = i,
                )
            }
    }

    private fun mediaItem(payload: PlayerPayload, external: Int?): MediaItem {
        val subtitle = external?.let(payload.subtitles::getOrNull)?.let { sub ->
            MediaItem.SubtitleConfiguration.Builder(sub.url.toUri())
                .setId(externalId(external))
                .setMimeType(subtitleMime(sub))
                .setLanguage(sub.lang)
                .setLabel(sub.label)
                .build()
        }
        return MediaItem.Builder()
            .setUri(payload.url)
            .setMimeType(streamMime)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(payload.title)
                    .setSubtitle(payload.subtitle)
                    .setArtworkUri(payload.poster?.toUri())
                    .build(),
            )
            .setSubtitleConfigurations(listOfNotNull(subtitle))
            .build()
    }

    private fun describe(error: PlaybackException): PlaybackError {
        val http = error.cause as? HttpDataSource.InvalidResponseCodeException
        val message = if (http != null) {
            // The torrent server explains 503s in plain text; HTML error pages are noise.
            // HttpURLConnection maps the status line under a null key.
            val plain = http.headerFields.entries.any { entry ->
                val key: String? = entry.key
                key.equals("Content-Type", ignoreCase = true) &&
                    entry.value.orEmpty().any { it.startsWith("text/plain") }
            }
            val body = if (plain) http.responseBody.decodeToString().trim().take(240) else ""
            httpErrorMessage(http.responseCode, body)
        } else {
            playbackErrorMessage(error.errorCode, payload?.isTorrent == true, error.message)
        }
        return PlaybackError(message = message, code = error.errorCodeName)
    }

    /**
     * 4xx answers (dead subtitle links, expired direct URLs) will not heal by
     * retrying; fail at once so the error pane or subtitle fallback shows. 5xx,
     * e.g. the torrent server's 503 while peers are found, keeps default retries.
     */
    private object NoRetryOnClientError : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val http = info.exception as? HttpDataSource.InvalidResponseCodeException
            if (http != null && http.responseCode in 400..499) return C.TIME_UNSET
            return super.getRetryDelayMsFor(info)
        }
    }

    internal companion object {
        const val SEEK_STEP_MS = 10_000L
        private const val PROGRESS_INTERVAL_MS = 5_000L
        private const val MAX_SUBTITLE_LOAD_FAILURES = 3
        private const val KEY_PAYLOAD_HASH = "payloadHash"
        private const val KEY_POSITION = "positionMs"
        private const val KEY_EXTERNAL = "external"
        private const val KEY_MIME = "streamMime"
        private const val KEY_AUDIO = "audio"
        private const val KEY_SPEED = "speed"
        private const val SUBTITLE_FAILED = "Subtitle could not be loaded"

        private fun externalId(index: Int) = "stremapk-ext-$index"

        private fun languageName(tag: String?): String? {
            if (tag.isNullOrBlank() || tag == C.LANGUAGE_UNDETERMINED) return null
            return Locale.forLanguageTag(normalized(tag)).getDisplayLanguage(Locale.ENGLISH)
                .takeIf { it.isNotBlank() && !it.equals(tag, ignoreCase = true) }
                ?.replaceFirstChar { it.uppercase() }
        }

        /** ISO 639-2 (`eng`, as sent by Stremio addons) to the 2-letter form Locale prefers. */
        private fun normalized(tag: String?): String =
            tag?.let(Util::normalizeLanguageCode)?.substringBefore('-').orEmpty()

        private fun preferredExternal(subs: List<SubtitleSource>, language: String?): Int? {
            if (language.isNullOrBlank()) return null
            val wanted = normalized(language)
            if (wanted.isEmpty()) return null
            return subs.indices.firstOrNull { normalized(subs[it].lang) == wanted }
        }

        private fun subtitleMime(sub: SubtitleSource): String {
            sub.mimeType?.let { return it }
            val path = sub.url.toUri().lastPathSegment.orEmpty().lowercase()
            return when {
                path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
                path.endsWith(".ttml") || path.endsWith(".dfxp") -> MimeTypes.APPLICATION_TTML
                // Stremio subtitle addons (OpenSubtitles v3) serve SRT without an extension.
                else -> MimeTypes.APPLICATION_SUBRIP
            }
        }
    }
}
