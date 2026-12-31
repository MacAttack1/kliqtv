package tv.kliq.app.playback

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import tv.kliq.app.ui.util.Strings
import tv.kliq.app.ui.util.tr
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import tv.kliq.app.data.BufferMode
import tv.kliq.app.data.PlayableStream
import tv.kliq.app.data.Settings
import tv.kliq.core.playback.Failure
import tv.kliq.core.playback.Recovery
import tv.kliq.core.playback.RecoveryPolicy

enum class PlayPhase { IDLE, LOADING, PLAYING, PAUSED, RECOVERING, FAILED, ENDED }

data class TrackOption(val id: String, val label: String, val language: String?, val selected: Boolean, val closedCaptions: Boolean = false)

data class PlaybackInfo(val video: String?, val audio: String?, val decoder: String?, val droppedFrames: Int, val bufferedMs: Long, val format: String)

data class PlaybackState(
    val channelId: Long? = null,
    val phase: PlayPhase = PlayPhase.IDLE,
    val failure: Failure? = null,
    val audio: List<TrackOption> = emptyList(),
    val subtitles: List<TrackOption> = emptyList(),
    val subtitlesOn: Boolean = false,
    val videoAspect: Float = 16f / 9f,
    val hasVideo: Boolean = true,
    /** A movie or episode, with an end and a length. */
    val onDemand: Boolean = false,
)

/**
 * Owns the one player in the app. Screens attach a surface and send commands. Moving between the
 * small and full-screen views never touches the player, so the picture does not restart.
 * Main thread only.
 */
@OptIn(UnstableApi::class)
class PlaybackEngine(private val context: Context, private val http: OkHttpClient, private val scope: CoroutineScope, private val onWatched: (channelId: Long, seconds: Long) -> Unit) {
    private val mutable = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = mutable.asStateFlow()

    private val playerState = MutableStateFlow<ExoPlayer?>(null)
    val player: StateFlow<Player?> = playerState.asStateFlow()

    private var session: MediaSession? = null
    private var stream: PlayableStream? = null
    private var useAlternate = false
    private var softwareDecoder = false
    private var policy = RecoveryPolicy()
    private var recovery: Job? = null
    private var stability: Job? = null
    private var watchdog: Job? = null
    private var settings = Settings()
    private var builtFor: BufferMode? = null
    private var watchedSince = 0L
    private var selector: DefaultTrackSelector? = null

    /** Remote and headset next/previous buttons, routed to whichever screen owns the channel order. */
    var onSkip: ((forward: Boolean) -> Unit)? = null
    /** The same buttons while a movie or episode plays. */
    var onDemandSkip: ((forward: Boolean) -> Unit)? = null
    /** Called every few seconds, and when a movie or episode is paused, left or ends. */
    var onPlace: ((stream: PlayableStream, positionMs: Long, durationMs: Long) -> Unit)? = null
    private var places: Job? = null
    /** Where to open again after a dropped connection or time in the background. */
    private var place = 0L

    /** Languages for what is playing: the channel's own, or picked while watching. They come before the ones in Settings. */
    private var audioLanguage: String? = null
    private var subtitleLanguage: String? = null
    /** Turned on or off while watching. It holds for whatever plays next, until it or the switch in Settings changes. */
    private var subtitlesChosen: Boolean? = null
    private var subtitleLanguageChosen: String? = null

    /** Called for every change in Settings, so it leaves the tracks alone unless they are what changed. */
    fun applySettings(new: Settings) {
        val old = settings; settings = new
        if (new.subtitlesOn != old.subtitlesOn) { subtitlesChosen = null; if (stream != null) mutable.update { it.copy(subtitlesOn = new.subtitlesOn) } }
        if (new.subtitleLanguage != old.subtitleLanguage) subtitleLanguageChosen = null
        if (new.subtitlesOn != old.subtitlesOn || new.subtitleLanguage != old.subtitleLanguage || new.audioLanguage != old.audioLanguage) applyTrackPreferences()
    }

    fun play(target: PlayableStream, audioLanguage: String? = null, subtitleLanguage: String? = null) {
        if (stream?.run { channelId == target.channelId && onDemand == target.onDemand && key == target.key } == true && state.value.phase !in setOf(PlayPhase.IDLE, PlayPhase.FAILED, PlayPhase.ENDED)) { playerState.value?.play(); return }
        noteWatched(); notePlace()
        stream = target; place = target.startMs; openedAt = android.os.SystemClock.elapsedRealtime()
        useAlternate = false
        policy = RecoveryPolicy()
        recovery?.cancel()
        if (builtFor != null && builtFor != settings.buffer || softwareDecoder) { softwareDecoder = false; tearDown() }
        mutable.value = PlaybackState(channelId = target.channelId, phase = PlayPhase.LOADING, subtitlesOn = subtitlesChosen ?: (settings.subtitlesOn || subtitleLanguage != null), onDemand = target.onDemand)
        this.audioLanguage = audioLanguage; this.subtitleLanguage = subtitleLanguage
        ensurePlayer()
        applyTrackPreferences()
        open()
    }

    fun retry() { val current = stream?.copy(startMs = place) ?: return; stream = null; mutable.update { it.copy(phase = PlayPhase.IDLE) }; play(current, audioLanguage, subtitleLanguage) }
    fun togglePlay() { playerState.value?.let { if (it.playWhenReady) it.pause() else { if (stream?.onDemand != true) it.seekToDefaultPosition(); it.play() } } }

    // Movies and episodes

    val positionMs get() = playerState.value?.takeIf { it.playbackState != Player.STATE_IDLE }?.currentPosition?.coerceAtLeast(0) ?: place
    val durationMs get() = playerState.value?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0
    val bufferedMs get() = playerState.value?.bufferedPosition ?: 0
    fun seekTo(ms: Long) { val p = playerState.value ?: return; if (stream?.onDemand != true) return; val end = durationMs; place = if (end > 0) ms.coerceIn(0, (end - 1_000).coerceAtLeast(0)) else ms.coerceAtLeast(0); p.seekTo(place) }

    private fun notePlace() {
        val s = stream?.takeIf { it.onDemand } ?: return; val p = playerState.value ?: return
        if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_BUFFERING && p.currentPosition <= s.startMs) return
        val end = durationMs; if (end <= 0) return
        place = p.currentPosition; onPlace?.invoke(s, place, end)
    }
    fun pause() { playerState.value?.pause() }

    fun stop() {
        noteWatched(); notePlace(); places?.cancel()
        recovery?.cancel(); watchdog?.cancel(); stability?.cancel()
        stream = null
        tearDown()
        mutable.value = PlaybackState()
    }

    /** Frees the decoder and network while the app is in the background. [resume] reopens the stream. */
    fun suspendPlayback() { noteWatched(); notePlace(); places?.cancel(); recovery?.cancel(); watchdog?.cancel(); stability?.cancel(); tearDown() }
    fun resume() { if (stream != null && playerState.value == null && state.value.phase != PlayPhase.ENDED) { policy = RecoveryPolicy(); mutable.update { it.copy(phase = PlayPhase.LOADING, failure = null) }; ensurePlayer(); applyTrackPreferences(); open() } }

    fun selectAudio(id: String) { state.value.audio.find { it.id == id }?.language?.let { audioLanguage = it }; select(C.TRACK_TYPE_AUDIO, id) }
    fun selectSubtitle(id: String?) {
        val p = playerState.value ?: return
        subtitlesChosen = id != null
        state.value.subtitles.find { it.id == id }?.language?.let { subtitleLanguage = it; subtitleLanguageChosen = it }
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, id == null).build()
        if (id != null) select(C.TRACK_TYPE_TEXT, id)
        mutable.update { it.copy(subtitlesOn = id != null) }
        readTracks(p.currentTracks)
    }

    fun info(): PlaybackInfo? {
        val p = playerState.value ?: return null
        val v = p.videoFormat; val a = p.audioFormat
        return PlaybackInfo(
            video = v?.let { listOfNotNull(if (it.width > 0) "${it.width} × ${it.height}" else null, if (it.frameRate > 0) "%.0f fps".format(it.frameRate) else null, codec(it.sampleMimeType)).joinToString(", ") },
            audio = a?.let { listOfNotNull(codec(it.sampleMimeType), when (it.channelCount) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> null }, if (it.sampleRate > 0) "${it.sampleRate / 1000} kHz" else null).joinToString(", ") },
            decoder = if (softwareDecoder) "Software" else "Hardware when available",
            droppedFrames = p.videoDecoderCounters?.droppedBufferCount ?: 0,
            bufferedMs = p.totalBufferedDuration,
            format = when { useAlternate || currentUrl().contains(".m3u8") -> "HLS"; currentUrl().contains(".mpd") -> "DASH"; else -> "MPEG-TS or other" },
        )
    }

    private fun currentUrl() = stream?.let { if (useAlternate) it.alternateUrl else it.url }.orEmpty()

    private fun open() {
        val p = playerState.value ?: return
        val s = stream ?: return
        val url = currentUrl()
        val item = MediaItem.Builder().setUri(Uri.parse(url)).setMediaId(s.channelId.toString()).setMimeType(mime(url))
            .apply { if (!s.onDemand) setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setMaxPlaybackSpeed(1.02f).build()) }
            .setMediaMetadata(MediaMetadata.Builder().setTitle(s.name).build()).build()
        headers = buildMap { s.referrer?.let { put("Referer", it) }; s.userAgent?.let { put("User-Agent", it) } }
        if (s.onDemand && place > 0) p.setMediaItem(item, place) else p.setMediaItem(item)
        p.prepare()
        p.play()
        startWatchdog()
        places?.cancel()
        if (s.onDemand) places = scope.launch { while (true) { delay(PLACE_EVERY); if (state.value.phase == PlayPhase.PLAYING) notePlace() } }
    }

    private var openedAt = 0L
    @Volatile private var headers: Map<String, String> = emptyMap()

    private fun mime(url: String): String? {
        val path = url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".m3u8") || "type=m3u8" in url || "output=hls" in url || "output=m3u8" in url -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> null
        }
    }

    /** Catches streams that connect but never deliver a picture, which raise no error by themselves. */
    private fun startWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(STALL_TIMEOUT)
            if (playerState.value?.playbackState == Player.STATE_BUFFERING) recover(Failure.TIMEOUT)
        }
    }

    private fun ensurePlayer() {
        if (playerState.value != null) return
        val lowRam = (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).let { it.isLowRamDevice || it.memoryClass <= 128 }
        val buffers = when (settings.buffer) { BufferMode.LOW_DELAY -> Triple(8_000, 15_000, 1_000); BufferMode.BALANCED -> Triple(15_000, 30_000, 1_500); BufferMode.STABLE -> Triple(30_000, 60_000, 4_000) }
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(buffers.first, buffers.second, buffers.third, buffers.third * 2)
            .setTargetBufferBytes(if (lowRam) 16 * 1024 * 1024 else 48 * 1024 * 1024)
            // On a small device memory wins over duration, or a 4K stream would fill the heap.
            .setPrioritizeTimeOverSizeThresholds(!lowRam).build()
        val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        if (softwareDecoder) renderers.setMediaCodecSelector { mime, secure, tunneling -> MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling).sortedBy { it.hardwareAccelerated } }
        val okhttp = OkHttpDataSource.Factory(http)
        val source = androidx.media3.datasource.ResolvingDataSource.Factory(DefaultDataSource.Factory(context, okhttp)) { spec -> if (headers.isEmpty()) spec else spec.withAdditionalHeaders(headers) }
        val extractors = DefaultExtractorsFactory().setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS)
            // US and Canadian channels carry captions inside the picture and often do not say so. HLS is treated this way already.
            .setTsSubtitleFormats(listOf(Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_CEA608).setAccessibilityChannel(1).build()))
        val tracks = DefaultTrackSelector(context).also { selector = it }
        val p = ExoPlayer.Builder(context, renderers, DefaultMediaSourceFactory(source, extractors).setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(2)))
            .setLoadControl(load).setTrackSelector(tracks)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).build()
        p.addListener(Listener(p))
        builtFor = settings.buffer
        playerState.value = p
        session = MediaSession.Builder(context, SkippingPlayer(p)).setId("kliq").build()
    }

    /** Makes a remote's channel or track buttons change the channel, not seek inside the stream. */
    private inner class SkippingPlayer(p: Player) : androidx.media3.common.ForwardingPlayer(p) {
        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().addAll(COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM).build()
        override fun isCommandAvailable(command: Int) = availableCommands.contains(command)
        private fun skip(forward: Boolean) { (if (stream?.onDemand == true) onDemandSkip else onSkip)?.invoke(forward) }
        override fun seekToNext() = skip(true)
        override fun seekToNextMediaItem() = skip(true)
        override fun seekToPrevious() = skip(false)
        override fun seekToPreviousMediaItem() = skip(false)
    }

    private fun tearDown() {
        session?.release(); session = null
        playerState.value?.let { p -> playerState.value = null; p.release() }
        selector = null; builtFor = null
    }

    private inner class Listener(private val p: ExoPlayer) : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) = refreshPhase()
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = refreshPhase()
        override fun onVideoSizeChanged(size: VideoSize) { if (size.height > 0) mutable.update { it.copy(videoAspect = size.width * size.pixelWidthHeightRatio / size.height) } }
        override fun onRenderedFirstFrame() { if (openedAt > 0) { Log.i(TAG, "Picture after ${android.os.SystemClock.elapsedRealtime() - openedAt} ms"); openedAt = 0 } }
        override fun onTracksChanged(tracks: Tracks) = readTracks(tracks)
        // Closing a player on a slow device can report a timeout after the fact. It is not the stream's fault.
        override fun onPlayerError(error: PlaybackException) { if (playerState.value !== p) return; Log.w(TAG, "Playback error ${error.errorCodeName}"); recover(classify(error)) }

        private fun refreshPhase() {
            if (playerState.value !== p) return
            val phase = when (p.playbackState) {
                Player.STATE_READY -> if (p.playWhenReady) PlayPhase.PLAYING else PlayPhase.PAUSED
                Player.STATE_BUFFERING -> if (state.value.phase == PlayPhase.RECOVERING) PlayPhase.RECOVERING else PlayPhase.LOADING
                Player.STATE_ENDED if stream?.onDemand == true -> PlayPhase.ENDED
                // A live stream that "ends" was dropped by the server.
                Player.STATE_ENDED -> { recover(Failure.NETWORK); return }
                else -> return
            }
            when (phase) {
                PlayPhase.PLAYING -> { watchdog?.cancel(); if (watchedSince == 0L) watchedSince = android.os.SystemClock.elapsedRealtime(); stability?.cancel(); stability = scope.launch { delay(STABLE_AFTER); policy.onStable() } }
                PlayPhase.PAUSED -> { stability?.cancel(); noteWatched(); notePlace() }
                PlayPhase.ENDED -> { stability?.cancel(); watchdog?.cancel(); places?.cancel(); noteWatched(); notePlace(); place = 0 }
                else -> { stability?.cancel(); startWatchdog() }
            }
            mutable.update { it.copy(phase = phase, failure = null) }
        }
    }

    private fun recover(failure: Failure) {
        val current = stream ?: return
        watchdog?.cancel(); stability?.cancel(); recovery?.cancel()
        // Reopen a movie where it broke off, not where it began.
        if (current.onDemand) playerState.value?.currentPosition?.takeIf { it > 0 }?.let { place = it }
        when (val step = policy.next(failure, current.alternateUrl != null && !useAlternate)) {
            is Recovery.Retry -> { mutable.update { it.copy(phase = PlayPhase.RECOVERING, failure = failure) }; recovery = scope.launch { delay(step.delayMs); playerState.value?.stop(); open() } }
            Recovery.JumpToLive -> playerState.value?.run { seekToDefaultPosition(); prepare() }
            Recovery.SwitchFormat -> { useAlternate = true; mutable.update { it.copy(phase = PlayPhase.RECOVERING, failure = failure) }; playerState.value?.stop(); open() }
            Recovery.SwitchDecoder -> { softwareDecoder = true; mutable.update { it.copy(phase = PlayPhase.RECOVERING, failure = failure) }; tearDown(); ensurePlayer(); applyTrackPreferences(); open() }
            is Recovery.GiveUp -> { noteWatched(); playerState.value?.stop(); mutable.update { it.copy(phase = PlayPhase.FAILED, failure = step.failure) } }
        }
    }

    private fun classify(e: PlaybackException): Failure {
        val status = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        return when {
            status == 401 || status == 403 -> Failure.UNAUTHORIZED
            status == 404 || status == 410 -> Failure.NOT_FOUND
            // 456 and 458 are how Xtream panels say every allowed connection is in use.
            status == 429 || status == 456 || status == 458 || (status != null && status >= 500) -> Failure.SERVER_BUSY
            e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> Failure.BEHIND_LIVE
            e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> Failure.TIMEOUT
            e.errorCode in 2000..2999 -> Failure.NETWORK
            e.errorCode in 3000..3999 -> Failure.UNSUPPORTED
            e.errorCode in 4000..4999 -> Failure.DECODER
            e.errorCode in 6000..6999 -> Failure.UNSUPPORTED
            else -> Failure.UNKNOWN
        }
    }

    private fun applyTrackPreferences() {
        val p = playerState.value ?: return
        val device = Strings.locale.language
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverrides()
            .setPreferredAudioLanguages(*listOfNotNull(audioLanguage ?: settings.audioLanguage).toTypedArray())
            .setPreferredTextLanguages(*listOfNotNull(subtitleLanguage ?: subtitleLanguageChosen ?: settings.subtitleLanguage, device).distinct().toTypedArray())
            // Somebody who turned subtitles on wants to see them, also when they do not say their language.
            .setSelectUndeterminedTextLanguage(true).setSelectTextByDefault(true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !state.value.subtitlesOn).build()
    }

    private fun readTracks(tracks: Tracks) {
        fun options(type: Int, fallback: String) = tracks.groups.filter { it.type == type }.flatMapIndexed { g, group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { i ->
                val f = group.getTrackFormat(i)
                val language = f.language?.takeIf { it != "und" }
                val captions = f.sampleMimeType == MimeTypes.APPLICATION_CEA608 || f.sampleMimeType == MimeTypes.APPLICATION_CEA708
                val spoken = language?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(Strings.locale).replaceFirstChar(Char::uppercase) }
                val name = if (captions) listOfNotNull(tr("Closed captions"), spoken).joinToString(", ") else f.label ?: spoken ?: "${tr(fallback)} ${g + 1}"
                val channels = if (type == C.TRACK_TYPE_AUDIO && f.channelCount >= 6) ", surround" else ""
                TrackOption("${group.mediaTrackGroup.id}/$g/$i", name + channels, language, group.isTrackSelected(i), captions)
            }
        }.let { all -> all.mapIndexed { n, t -> if (all.count { it.label == t.label } > 1) t.copy(label = "${t.label} ${all.take(n + 1).count { it.label == t.label }}") else t } }
        val video = tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
        mutable.update { it.copy(audio = options(C.TRACK_TYPE_AUDIO, "Audio"), subtitles = options(C.TRACK_TYPE_TEXT, "Subtitles"), hasVideo = video || tracks.isEmpty) }
    }

    private fun select(type: Int, id: String) {
        val p = playerState.value ?: return
        val (g, i) = id.split('/').takeLast(2).map(String::toInt)
        val group = p.currentTracks.groups.filter { it.type == type }.getOrNull(g) ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
    }

    private fun noteWatched() {
        val since = watchedSince; val id = state.value.channelId
        watchedSince = 0
        if (since == 0L || id == null || stream?.onDemand == true) return
        val seconds = (android.os.SystemClock.elapsedRealtime() - since) / 1000
        if (seconds >= MIN_WATCH) onWatched(id, seconds)
    }

    private fun codec(mime: String?) = when (mime) {
        MimeTypes.VIDEO_H264 -> "H.264"; MimeTypes.VIDEO_H265 -> "HEVC"; MimeTypes.VIDEO_MPEG2 -> "MPEG-2"; MimeTypes.VIDEO_AV1 -> "AV1"; MimeTypes.VIDEO_VP9 -> "VP9"
        MimeTypes.AUDIO_AAC -> "AAC"; MimeTypes.AUDIO_AC3 -> "Dolby Digital"; MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital Plus"; MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L2 -> "MPEG audio"; MimeTypes.AUDIO_DTS -> "DTS"
        else -> mime?.substringAfter('/')
    }

    private companion object { const val TAG = "KliqPlayer"; const val STALL_TIMEOUT = 20_000L; const val STABLE_AFTER = 30_000L; const val MIN_WATCH = 10L; const val PLACE_EVERY = 10_000L }
}
