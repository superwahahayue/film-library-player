package com.muvio.player.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.muvio.player.MainActivity
import com.muvio.player.data.CatalogEngine
import com.muvio.player.data.OfflineDownloads
import com.muvio.player.data.SubtitleCue
import com.muvio.player.data.SubtitleCues
import com.muvio.player.model.PlayingMedia
import kotlinx.coroutines.delay
import java.net.URI

private data class SelectableTrack(
    val label: String,
    val group: TrackGroup,
    val trackIndex: Int,
    val selected: Boolean,
)

@androidx.annotation.OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(
    media: PlayingMedia,
    autoFailoverBusy: Boolean,
    onClose: (positionMs: Long, durationMs: Long) -> Unit,
    onSaveProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onSwitchEpisode: (epIdx: Int, positionMs: Long, durationMs: Long) -> Unit,
    onPreloadedTransition: (newEpIdx: Int, prevDurationMs: Long) -> Unit,
    onAutoFailover: (failedPositionMs: Long, onExhausted: () -> Unit) -> Unit,
    onDownload: (title: String, url: String, referer: String) -> Unit,
    onOpenCast: (title: String, url: String) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val mainActivity = context as? MainActivity
    val lifecycleOwner = context as? LifecycleOwner
    val window = activity?.window
    val haptic = LocalHapticFeedback.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val inPip = mainActivity?.inPipMode == true

    var controlsVisible by remember { mutableStateOf(false) }
    var controlsTick by remember { mutableIntStateOf(0) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var gestureHud by remember { mutableStateOf<GestureHud?>(null) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var boostPercent by remember { mutableIntStateOf(100) }
    var audioSessionId by remember { mutableIntStateOf(0) }
    var autoNextEnabled by remember { mutableStateOf(true) }
    var skipIntroDismissed by remember(media.url, media.downloadKey) { mutableStateOf(false) }

    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember(media.url, media.downloadKey) { mutableLongStateOf(media.startPositionMs) }
    var bufferedMs by remember(media.url, media.downloadKey) { mutableLongStateOf(media.startPositionMs) }
    var durationMs by remember(media.url, media.downloadKey) { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }

    var subtitleCues by remember(media.url, media.downloadKey) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var subtitleOffsetMs by remember(media.url, media.downloadKey) { mutableLongStateOf(0L) }
    var subtitleFontSp by remember { mutableIntStateOf(17) }
    var videoTracks by remember(media.url, media.downloadKey) { mutableStateOf<List<SelectableTrack>>(emptyList()) }
    var audioTracks by remember(media.url, media.downloadKey) { mutableStateOf<List<SelectableTrack>>(emptyList()) }
    var videoTrackManual by remember(media.url, media.downloadKey) { mutableStateOf(false) }

    var isBuffering by remember(media.url, media.downloadKey) { mutableStateOf(true) }
    var playbackError by remember(media.url, media.downloadKey) { mutableStateOf<String?>(null) }
    var locked by remember { mutableStateOf(false) }
    var lockHintVisible by remember { mutableStateOf(false) }
    var showEpisodeDrawer by remember { mutableStateOf(false) }
    var showSettingsDrawer by remember { mutableStateOf(false) }
    var episodeReverseOrder by remember { mutableStateOf(false) }

    val latestLocked by rememberUpdatedState(locked)
    val latestSpeed by rememberUpdatedState(speed)
    val latestMedia by rememberUpdatedState(media)
    val latestAutoNext by rememberUpdatedState(autoNextEnabled)
    val latestOnSaveProgress by rememberUpdatedState(onSaveProgress)
    val latestOnSwitchEpisode by rememberUpdatedState(onSwitchEpisode)
    val latestOnPreloadedTransition by rememberUpdatedState(onPreloadedTransition)
    val latestOnAutoFailover by rememberUpdatedState(onAutoFailover)

    val keepControlsAlive: () -> Unit = {
        controlsVisible = true
        controlsTick++
    }

    val offline = remember(media.downloadKey) {
        media.downloadKey.takeIf(String::isNotBlank)?.let { OfflineDownloads.get(context) }
    }
    val unifiedReferer = remember(media.episodes, media.referer, media.downloadKey, media.streamReferers, media.pageUrl) {
        media.episodes.size > 1 &&
            media.downloadKey.isBlank() &&
            media.episodes.all { ep -> (media.streamReferers[ep.url] ?: media.pageUrl) == media.referer }
    }
    val playerSessionKey = remember(media.sourceUrl, media.filmId, media.referer, media.downloadKey, unifiedReferer, media.episodes.firstOrNull()?.url, media.url) {
        if (unifiedReferer) {
            "playlist:${media.sourceUrl}|${media.filmId}|${media.referer}|${media.episodes.first().url}|${media.episodes.size}"
        } else {
            "single:${media.downloadKey}|${media.url}|${media.referer}"
        }
    }

    val exoPlayer = remember(playerSessionKey) {
        val headers = mutableMapOf("User-Agent" to CatalogEngine.USER_AGENT)
        if (media.referer.isNotBlank()) {
            headers["Referer"] = media.referer
            runCatching {
                val u = URI(media.referer)
                if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) {
                    headers["Origin"] = "${u.scheme}://${u.host}"
                }
            }
        }
        val httpFactory = OkHttpDataSource.Factory(CatalogEngine.httpClient)
            .setDefaultRequestProperties(headers)
        val dataSourceFactory = offline?.playbackFactory(media.downloadKey)
            ?: DefaultDataSource.Factory(context, httpFactory)
        val sourceFactory = DefaultMediaSourceFactory(context).setDataSourceFactory(dataSourceFactory)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(sourceFactory)
            .build()
            .apply {
                if (unifiedReferer) {
                    val items = media.episodes.map { ep ->
                        MediaItem.Builder().setUri(ep.url).setMediaId(ep.url).build()
                    }
                    setMediaItems(items, media.currentEpisodeIdx.coerceIn(0, items.lastIndex), media.startPositionMs)
                } else {
                    val item = offline?.completedRequest(media.downloadKey)?.toMediaItem() ?: MediaItem.fromUri(media.url)
                    setMediaItem(item)
                    if (media.startPositionMs > 0L) seekTo(media.startPositionMs)
                }
                if (kotlin.math.abs(speed - 1.0f) > 0.02f) {
                    playbackParameters = PlaybackParameters(speed)
                }
                prepare()
                playWhenReady = true
            }
    }

    // Keep multi-item playlist index in sync when user picks another episode inside the same playlist.
    LaunchedEffect(media.currentEpisodeIdx, unifiedReferer, exoPlayer) {
        if (unifiedReferer && media.currentEpisodeIdx in 0 until exoPlayer.mediaItemCount) {
            if (exoPlayer.currentMediaItemIndex != media.currentEpisodeIdx) {
                exoPlayer.seekTo(media.currentEpisodeIdx, media.startPositionMs)
                exoPlayer.playWhenReady = true
            }
        }
    }

    val subPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val loaded = SubtitleCues.load(context, uri)
            subtitleCues = loaded
            subtitleOffsetMs = 0L
            gestureHud = GestureHud.Message(
                if (loaded.isNotEmpty()) "已加载外挂字幕（${loaded.size} 条）" else "未能解析该字幕文件（支持 .srt / .vtt）"
            )
        }
    }

    val finish: () -> Unit = {
        onClose(exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
    }

    BackHandler {
        when {
            showSettingsDrawer -> showSettingsDrawer = false
            showEpisodeDrawer -> showEpisodeDrawer = false
            locked -> lockHintVisible = true
            else -> finish()
        }
    }

    // Enable automatic PiP on leaving app while actively playing.
    DisposableEffect(mainActivity, isPlaying, playbackError) {
        mainActivity?.pipEnabledForPlayback = isPlaying && playbackError == null
        onDispose {
            mainActivity?.pipEnabledForPlayback = false
        }
    }

    // Attach Android LoudnessEnhancer for 100% / 150% / 200% audio boost.
    DisposableEffect(audioSessionId, boostPercent) {
        val enhancer = if (audioSessionId > 0 && boostPercent > 100) {
            runCatching {
                LoudnessEnhancer(audioSessionId).apply {
                    val gainMb = ((boostPercent - 100) * 12).coerceIn(0, 1200)
                    setTargetGain(gainMb)
                    enabled = true
                }
            }.getOrNull()
        } else null
        onDispose {
            runCatching { enhancer?.release() }
        }
    }

    // Poll playback position & buffered position smoothly for custom Muvio progress bar & subtitle overlay.
    LaunchedEffect(exoPlayer) {
        while (true) {
            val dur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val buf = exoPlayer.bufferedPosition.coerceAtLeast(pos)
            durationMs = dur
            if (!isScrubbing) {
                positionMs = pos
            }
            bufferedMs = if (dur > 0L) buf.coerceAtMost(dur) else buf
            delay(250)
        }
    }

    // Auto-hide controls after 4s while playing and not scrubbing.
    LaunchedEffect(controlsVisible, controlsTick, isPlaying, isScrubbing, showEpisodeDrawer, showSettingsDrawer) {
        if (controlsVisible && isPlaying && !isScrubbing && !showEpisodeDrawer && !showSettingsDrawer) {
            delay(4000)
            controlsVisible = false
        }
    }

    LaunchedEffect(lockHintVisible, locked) {
        if (locked && lockHintVisible) {
            delay(2500)
            lockHintVisible = false
        }
    }

    LaunchedEffect(gestureHud) {
        if (gestureHud is GestureHud.Message) {
            delay(1600)
            gestureHud = null
        }
    }

    DisposableEffect(exoPlayer) {
        fun refreshTracks(tracks: Tracks) {
            val vids = mutableListOf<SelectableTrack>()
            val auds = mutableListOf<SelectableTrack>()
            for (group in tracks.groups) {
                when (group.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        for (i in 0 until group.length) {
                            if (!group.isTrackSupported(i)) continue
                            val fmt = group.getTrackFormat(i)
                            val h = fmt.height
                            val label = when {
                                h > 0 -> "${h}p" + if (fmt.bitrate > 0) " · ${"%.1f".format(fmt.bitrate / 1_000_000.0)}M" else ""
                                else -> "视频轨 ${vids.size + 1}"
                            }
                            vids.add(SelectableTrack(label, group.mediaTrackGroup, i, group.isTrackSelected(i)))
                        }
                    }
                    C.TRACK_TYPE_AUDIO -> {
                        for (i in 0 until group.length) {
                            if (!group.isTrackSupported(i)) continue
                            val fmt = group.getTrackFormat(i)
                            val parts = listOfNotNull(
                                fmt.label?.takeIf(String::isNotBlank),
                                fmt.language?.takeIf { it.isNotBlank() && !it.equals("und", true) }?.uppercase(),
                                if (fmt.channelCount > 0) "${fmt.channelCount}ch" else null,
                            )
                            val label = if (parts.isNotEmpty()) parts.joinToString(" · ") else "音轨 ${auds.size + 1}"
                            auds.add(SelectableTrack(label, group.mediaTrackGroup, i, group.isTrackSelected(i)))
                        }
                    }
                }
            }
            videoTracks = vids.sortedByDescending { it.group.getFormat(it.trackIndex).height }
            audioTracks = auds
        }

        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playbackError = null
                    audioSessionId = exoPlayer.audioSessionId
                } else if (playbackState == Player.STATE_ENDED) {
                    val cur = latestMedia
                    if (!unifiedReferer && latestAutoNext && cur.hasNextEpisode) {
                        val dur = exoPlayer.duration.coerceAtLeast(0L)
                        latestOnSwitchEpisode(cur.currentEpisodeIdx + 1, dur, dur)
                    }
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onAudioSessionIdChanged(id: Int) {
                audioSessionId = id
            }

            override fun onTracksChanged(tracks: Tracks) {
                refreshTracks(tracks)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (!unifiedReferer) return
                val newIdx = exoPlayer.currentMediaItemIndex
                val cur = latestMedia
                if (newIdx != cur.currentEpisodeIdx && newIdx in cur.episodes.indices) {
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                        if (!latestAutoNext) {
                            exoPlayer.pause()
                        }
                        latestOnPreloadedTransition(newIdx, durationMs)
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                val failedPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                latestOnAutoFailover(failedPos) {
                    playbackError = "视频流加载失败（${error.errorCodeName}）\n已尝试全部备用线路，可重试或返回手动切换片源"
                }
            }
        }
        exoPlayer.addListener(listener)
        isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING
        isPlaying = exoPlayer.isPlaying
        audioSessionId = exoPlayer.audioSessionId
        refreshTracks(exoPlayer.currentTracks)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                // Keep playing smoothly when entering Android Picture-in-Picture mode.
                if (activity?.isInPictureInPictureMode != true) {
                    if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
                        exoPlayer.pause()
                    }
                    latestOnSaveProgress(exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
                }
            } else if (event == Lifecycle.Event.ON_STOP) {
                if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
                    exoPlayer.pause()
                }
                latestOnSaveProgress(exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose {
            lifecycleOwner?.lifecycle?.removeObserver(observer)
        }
    }

    DisposableEffect(activity) {
        val originalOrientation = activity?.requestedOrientation
        val originalBrightness = window?.attributes?.screenBrightness
        onDispose {
            if (originalOrientation != null) activity.requestedOrientation = originalOrientation
            if (originalBrightness != null) {
                window.attributes = window.attributes.apply { screenBrightness = originalBrightness }
            }
        }
    }

    DisposableEffect(window, landscape, inPip) {
        val controller = window?.takeIf { landscape && !inPip }?.let {
            WindowCompat.getInsetsController(it, it.decorView)
        }
        val previousBehavior = controller?.systemBarsBehavior
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            if (controller != null && previousBehavior != null) {
                controller.systemBarsBehavior = previousBehavior
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val activeSubtitleText = remember(subtitleCues, positionMs, subtitleOffsetMs) {
        SubtitleCues.activeText(subtitleCues, positionMs, subtitleOffsetMs)
    }
    val canDownload = media.url.startsWith("http") &&
        media.downloadKey.isBlank() &&
        Uri.parse(media.url).scheme in setOf("http", "https")
    val canCast = canDownload
    val aspectLabel = when (resizeMode) {
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "铺满"
        AspectRatioFrameLayout.RESIZE_MODE_FILL -> "拉伸"
        else -> "适应"
    }

    val jumpEpisode: (Int) -> Unit = { targetIdx ->
        if (targetIdx in media.episodes.indices && targetIdx != media.currentEpisodeIdx) {
            onSwitchEpisode(targetIdx, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    this.resizeMode = resizeMode
                    val gestures = PlaybackTouchListener(
                        view = this,
                        window = window,
                        isLocked = { latestLocked },
                        onLockedTap = { lockHintVisible = true },
                        onToggleControls = {
                            if (showEpisodeDrawer || showSettingsDrawer) {
                                showEpisodeDrawer = false
                                showSettingsDrawer = false
                            } else {
                                controlsVisible = !controlsVisible
                                if (controlsVisible) controlsTick++
                            }
                        },
                        onPinchZoom = { zoomToFill ->
                            resizeMode = if (zoomToFill) {
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            } else {
                                AspectRatioFrameLayout.RESIZE_MODE_FIT
                            }
                        },
                        getBaseSpeed = { latestSpeed },
                        showHud = { gestureHud = it },
                    )
                    setOnTouchListener(gestures)
                    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(view: View) = Unit
                        override fun onViewDetachedFromWindow(view: View) = gestures.cancel()
                    })
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }.also { playerViewRef = it }
            },
            modifier = Modifier.fillMaxSize(),
            update = {
                it.player = exoPlayer
                it.resizeMode = resizeMode
            },
            onRelease = {
                it.player = null
                if (playerViewRef === it) playerViewRef = null
            },
        )

        val animatedOverlayBottom by animateDpAsState(
            targetValue = if (inPip) 8.dp else if (controlsVisible && !locked) 114.dp else 24.dp,
            animationSpec = tween(durationMillis = 200),
            label = "player_overlay_bottom",
        )

        // External .srt / .vtt subtitle overlay with smooth vertical lift animation.
        if (activeSubtitleText.isNotEmpty()) {
            Surface(
                color = Color(0xBF090B0F),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        bottom = animatedOverlayBottom,
                    ),
            ) {
                Text(
                    text = activeSubtitleText,
                    color = MuvioColors.Text,
                    fontSize = (if (inPip) 11 else subtitleFontSp).sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = (if (inPip) 15 else subtitleFontSp + 6).sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }

        // Center Frosted-Glass Play / Pause button for effortless one-handed control.
        val showCenterPlayPause = !inPip && controlsVisible && !locked &&
            !showEpisodeDrawer && !showSettingsDrawer &&
            !isBuffering && !autoFailoverBusy && playbackError == null &&
            (gestureHud == null || gestureHud is GestureHud.SpeedBoost)
        AnimatedVisibility(
            visible = showCenterPlayPause,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Color(0x9E10131B))
                    .border(1.dp, Color(0x38FFFFFF), CircleShape)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                        } else {
                            if (exoPlayer.playbackState == Player.STATE_ENDED) exoPlayer.seekTo(0L)
                            exoPlayer.play()
                        }
                        keepControlsAlive()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "播放",
                    tint = MuvioColors.Accent,
                    modifier = Modifier.size(34.dp),
                )
            }
        }

        if (!inPip && (isBuffering || autoFailoverBusy) && playbackError == null && gestureHud == null) {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                color = Color(0xCC090A0E),
                shape = RoundedCornerShape(14.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MuvioColors.Accent,
                    )
                    Text(
                        text = if (autoFailoverBusy) "正在自动切换备用线路…" else "缓冲中…",
                        color = MuvioColors.Text,
                        fontSize = 13.sp,
                    )
                }
            }
        }

        // Rich visual Gesture HUD overlays (Brightness/Volume bars, Top 2x Speed Pill, Side ±10s Ripple, Drag Seek Card).
        if (!inPip) {
            when (val hud = gestureHud) {
                is GestureHud.Brightness -> {
                    PlayerLevelHud(
                        icon = Icons.Default.Brightness6,
                        percent = hud.percent,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                is GestureHud.Volume -> {
                    PlayerLevelHud(
                        icon = if (hud.percent <= 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        percent = hud.percent,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                is GestureHud.SpeedBoost -> {
                    val pillShape = RoundedCornerShape(999.dp)
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 18.dp)
                            .clip(pillShape)
                            .background(Color(0xDC11141C))
                            .border(1.dp, MuvioColors.Accent.copy(alpha = 0.55f), pillShape)
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.FastForward,
                            contentDescription = null,
                            tint = MuvioColors.Accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "${hud.label} 倍速播放中",
                            color = MuvioColors.Text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                is GestureHud.DoubleTapSeek -> {
                    Box(
                        modifier = Modifier
                            .align(if (hud.forward) Alignment.CenterEnd else Alignment.CenterStart)
                            .padding(horizontal = 42.dp)
                            .size(86.dp)
                            .clip(CircleShape)
                            .background(Color(0xB811141C))
                            .border(1.dp, MuvioColors.Accent.copy(alpha = 0.42f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = if (hud.forward) Icons.Default.FastForward else Icons.Default.FastRewind,
                                contentDescription = null,
                                tint = MuvioColors.Accent,
                                modifier = Modifier.size(26.dp),
                            )
                            Text(
                                text = if (hud.forward) "+${hud.seconds}s" else "-${hud.seconds}s",
                                color = MuvioColors.Text,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                is GestureHud.DragSeek -> {
                    val cardShape = RoundedCornerShape(14.dp)
                    val ratio = if (hud.durationMs > 0L) (hud.targetMs.toFloat() / hud.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                    val deltaText = if (hud.deltaSec >= 0L) "+${hud.deltaSec}s" else "${hud.deltaSec}s"
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .widthIn(min = 196.dp)
                            .clip(cardShape)
                            .background(Color(0xDE10131B))
                            .border(1.dp, MuvioColors.LineStrong, cardShape)
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = formatPlayerMs(hud.targetMs),
                                color = MuvioColors.Accent,
                                fontSize = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "/ ${formatPlayerMs(hud.durationMs)}",
                                color = MuvioColors.Muted,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.75f)
                                .height(4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0x38FFFFFF)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(ratio)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(MuvioColors.Accent),
                            )
                        }
                        Text(
                            text = deltaText,
                            color = MuvioColors.Text,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                is GestureHud.Message -> {
                    val msgShape = RoundedCornerShape(999.dp)
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(msgShape)
                            .background(Color(0xD90E1117))
                            .border(1.dp, MuvioColors.LineStrong, msgShape)
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = hud.text,
                            color = MuvioColors.Text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                null -> Unit
            }
        }

        if (!inPip) {
            playbackError?.let { err ->
                val errShape = RoundedCornerShape(16.dp)
                Surface(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 24.dp)
                        .widthIn(max = 360.dp)
                        .border(1.dp, MuvioColors.Danger.copy(alpha = 0.4f), errShape),
                    color = MuvioColors.Panel.copy(alpha = 0.96f),
                    shape = errShape,
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "播放遇到问题",
                            color = MuvioColors.Danger,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = err,
                            color = MuvioColors.Muted,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = {
                                    playbackError = null
                                    isBuffering = true
                                    exoPlayer.prepare()
                                    exoPlayer.playWhenReady = true
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MuvioColors.Accent,
                                    contentColor = MuvioColors.AccentInk,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("重试", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (media.episodes.size > 1) {
                                OutlinedButton(
                                    onClick = { showEpisodeDrawer = true },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Text("选集", color = MuvioColors.Text, fontSize = 12.sp)
                                }
                            }
                            OutlinedButton(
                                onClick = finish,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text("返回换源", color = MuvioColors.Muted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        // Skip Intro (+85s) floating pill during opening 3s..95s of videos >= 10 minutes.
        val showSkipIntro = !inPip && !locked && !showEpisodeDrawer && !showSettingsDrawer &&
            !skipIntroDismissed && playbackError == null && durationMs >= 600_000L &&
            positionMs in 3_000L..95_000L
        AnimatedVisibility(
            visible = showSkipIntro,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .displayCutoutPadding()
                .navigationBarsPadding()
                .padding(start = 16.dp, bottom = animatedOverlayBottom),
        ) {
            val pillShape = RoundedCornerShape(999.dp)
            Surface(
                color = Color(0xD9191D26),
                shape = pillShape,
                modifier = Modifier.border(1.dp, MuvioColors.Accent.copy(alpha = 0.45f), pillShape),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val next = (exoPlayer.currentPosition + 85_000L).coerceAtMost((durationMs - 1000L).coerceAtLeast(0L))
                                exoPlayer.seekTo(next)
                                skipIntroDismissed = true
                                gestureHud = GestureHud.Message("已跳过片头 +85s")
                            }
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                    ) {
                        Icon(Icons.Default.SkipNext, contentDescription = null, tint = MuvioColors.Accent, modifier = Modifier.size(16.dp))
                        Text("跳过片头 +85s", color = MuvioColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(
                        onClick = { skipIntroDismissed = true },
                        modifier = Modifier.size(24.dp),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "隐藏", tint = MuvioColors.Subdued, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }

        // Netflix-style Next Episode countdown card during final 12 seconds.
        val remainingMs = if (durationMs > 30_000L) (durationMs - positionMs).coerceAtLeast(0L) else 0L
        val showNextUp = !inPip && !locked && !showEpisodeDrawer && !showSettingsDrawer &&
            isPlaying && autoNextEnabled && media.hasNextEpisode && remainingMs in 1_000L..12_000L
        AnimatedVisibility(
            visible = showNextUp,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .displayCutoutPadding()
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = animatedOverlayBottom),
        ) {
            val nextEpName = media.episodes.getOrNull(media.currentEpisodeIdx + 1)?.name ?: "下一集"
            val remainSec = ((remainingMs + 999L) / 1000L).toInt()
            val cardShape = RoundedCornerShape(14.dp)
            Surface(
                color = MuvioColors.Panel.copy(alpha = 0.94f),
                shape = cardShape,
                modifier = Modifier
                    .widthIn(max = 268.dp)
                    .border(1.dp, MuvioColors.Accent.copy(alpha = 0.4f), cardShape),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "${remainSec}s 后无缝连播 · $nextEpName",
                        color = MuvioColors.Text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { jumpEpisode(media.currentEpisodeIdx + 1) },
                            shape = RoundedCornerShape(9.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MuvioColors.Accent,
                                contentColor = MuvioColors.AccentInk,
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("立即下集", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(
                            onClick = { autoNextEnabled = false },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("取消连播", color = MuvioColors.Muted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // Screen lock unlock pill.
        AnimatedVisibility(
            visible = !inPip && locked && lockHintVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .displayCutoutPadding()
                .padding(start = 18.dp),
        ) {
            val pillShape = RoundedCornerShape(999.dp)
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(Color(0xD9191D26))
                    .border(1.dp, MuvioColors.Accent.copy(alpha = 0.45f), pillShape)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        locked = false
                        lockHintVisible = false
                        keepControlsAlive()
                    }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Default.Lock, contentDescription = "解锁屏幕", tint = MuvioColors.Accent, modifier = Modifier.size(16.dp))
                Text("点击解锁", color = MuvioColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        // Top Navigation Bar (hidden by default in both portrait & landscape; appears on tap).
        AnimatedVisibility(
            visible = !inPip && controlsVisible && !locked && !showEpisodeDrawer && !showSettingsDrawer,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xCC090A0E), Color(0x66090A0E), Color.Transparent),
                        )
                    )
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = finish) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = MuvioColors.Text)
                }
                Text(
                    text = media.title,
                    color = MuvioColors.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (canCast) {
                    IconButton(
                        onClick = {
                            keepControlsAlive()
                            onOpenCast(media.title, media.url)
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Default.Cast, contentDescription = "DLNA 投屏", tint = MuvioColors.Text, modifier = Modifier.size(20.dp))
                    }
                }
                if (canDownload) {
                    IconButton(
                        onClick = {
                            keepControlsAlive()
                            onDownload(media.title, media.url, media.referer)
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Default.Download, contentDescription = "下载", tint = MuvioColors.Text, modifier = Modifier.size(20.dp))
                    }
                }
                IconButton(
                    onClick = {
                        controlsVisible = false
                        showEpisodeDrawer = false
                        showSettingsDrawer = false
                        mainActivity?.enterVideoPip()
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Default.PictureInPictureAlt, contentDescription = "画中画小窗", tint = MuvioColors.Text, modifier = Modifier.size(20.dp))
                }
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        locked = true
                        controlsVisible = false
                        showEpisodeDrawer = false
                        showSettingsDrawer = false
                        lockHintVisible = true
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Default.LockOpen, contentDescription = "锁定屏幕", tint = MuvioColors.Text, modifier = Modifier.size(19.dp))
                }
            }
        }

        // Custom Muvio Amber-Gold Frosted-Glass Bottom Control Bar (with Dual-Layer Buffered Bar).
        AnimatedVisibility(
            visible = !inPip && controlsVisible && !locked && !showEpisodeDrawer && !showSettingsDrawer,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val shownPos = if (isScrubbing) scrubPositionMs else positionMs
            val safeDur = durationMs.coerceAtLeast(1L)
            val playedFrac = if (durationMs > 0L) (shownPos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f) else 0f
            val bufferedFrac = if (durationMs > 0L) (bufferedMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f) else 0f

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0x99090A0E), Color(0xDF090A0E)),
                        )
                    )
                    .displayCutoutPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Live scrub preview bubble above the seek bar.
                if (isScrubbing && durationMs > 0L) {
                    val bubbleShape = RoundedCornerShape(999.dp)
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 4.dp)
                            .clip(bubbleShape)
                            .background(Color(0xE014171F))
                            .border(1.dp, MuvioColors.Accent.copy(alpha = 0.45f), bubbleShape)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "${formatPlayerMs(scrubPositionMs)} / ${formatPlayerMs(durationMs)}",
                            color = MuvioColors.Accent,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Time + custom precision dual-layer buffered progress bar.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = formatPlayerMs(shownPos),
                        color = MuvioColors.Text,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    PlayerSeekBar(
                        playedFraction = playedFrac,
                        bufferedFraction = bufferedFrac,
                        enabled = durationMs > 0L,
                        isScrubbing = isScrubbing,
                        onScrubStart = { frac ->
                            isScrubbing = true
                            scrubPositionMs = (frac * durationMs).toLong().coerceIn(0L, durationMs)
                            keepControlsAlive()
                        },
                        onScrubMove = { frac ->
                            scrubPositionMs = (frac * durationMs).toLong().coerceIn(0L, durationMs)
                            keepControlsAlive()
                        },
                        onScrubEnd = { frac ->
                            val targetMs = (frac * durationMs).toLong().coerceIn(0L, durationMs)
                            if (durationMs > 0L) {
                                exoPlayer.seekTo(targetMs)
                                positionMs = targetMs
                            }
                            isScrubbing = false
                            keepControlsAlive()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (durationMs > 0L) formatPlayerMs(durationMs) else "--:--",
                        color = MuvioColors.Muted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }

                // Bottom action row (portrait stays crisp & uncrowded; landscape expands aspect ratio pill).
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (media.hasPrevEpisode) {
                        IconButton(
                            onClick = { jumpEpisode(media.currentEpisodeIdx - 1) },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "上一集", tint = MuvioColors.Text, modifier = Modifier.size(21.dp))
                        }
                    }
                    IconButton(
                        onClick = {
                            if (exoPlayer.isPlaying) {
                                exoPlayer.pause()
                            } else {
                                if (exoPlayer.playbackState == Player.STATE_ENDED) exoPlayer.seekTo(0L)
                                exoPlayer.play()
                            }
                            keepControlsAlive()
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "暂停" else "播放",
                            tint = MuvioColors.Accent,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    if (media.hasNextEpisode) {
                        IconButton(
                            onClick = { jumpEpisode(media.currentEpisodeIdx + 1) },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(Icons.Default.SkipNext, contentDescription = "下一集", tint = MuvioColors.Text, modifier = Modifier.size(21.dp))
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    if (media.episodes.size > 1) {
                        PlayerHudPill(
                            label = "选集",
                            active = false,
                            onClick = {
                                controlsVisible = false
                                showEpisodeDrawer = true
                            },
                        )
                    }

                    PlayerHudPill(
                        label = if (kotlin.math.abs(speed - 1.0f) < 0.02f) "倍速" else "${speed}x",
                        active = kotlin.math.abs(speed - 1.0f) > 0.02f,
                        onClick = {
                            val rates = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
                            val next = rates[(rates.indexOfFirst { kotlin.math.abs(it - speed) < 0.02f } + 1) % rates.size]
                            speed = next
                            exoPlayer.playbackParameters = PlaybackParameters(next)
                            keepControlsAlive()
                        },
                    )

                    if (landscape) {
                        PlayerHudPill(
                            label = aspectLabel,
                            active = resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT,
                            onClick = {
                                resizeMode = when (resizeMode) {
                                    AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                }
                                keepControlsAlive()
                            },
                        )
                    }

                    PlayerHudPill(
                        label = "设置",
                        active = subtitleCues.isNotEmpty() || boostPercent > 100 || videoTrackManual || (!landscape && resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT),
                        onClick = {
                            controlsVisible = false
                            showSettingsDrawer = true
                        },
                    )

                    IconButton(
                        onClick = {
                            keepControlsAlive()
                            activity?.requestedOrientation = if (landscape) {
                                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            }
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(Icons.Default.ScreenRotation, contentDescription = "横竖屏切换", tint = MuvioColors.Text, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        // Scrim for right-side drawers.
        AnimatedVisibility(
            visible = !inPip && (showEpisodeDrawer || showSettingsDrawer),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x88000000))
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = {
                            showEpisodeDrawer = false
                            showSettingsDrawer = false
                        },
                    ),
            )
        }

        // Right-side Episode Drawer.
        AnimatedVisibility(
            visible = !inPip && showEpisodeDrawer && media.episodes.size > 1,
            enter = slideInHorizontally(initialOffsetX = { it }),
            exit = slideOutHorizontally(targetOffsetX = { it }),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val orderedEpisodes = remember(media.episodes, episodeReverseOrder) {
                val indexed = media.episodes.mapIndexed { idx, ep -> idx to ep }
                if (episodeReverseOrder) indexed.asReversed() else indexed
            }
            val drawerShape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
            Surface(
                color = MuvioColors.Panel.copy(alpha = 0.96f),
                shape = drawerShape,
                modifier = Modifier
                    .fillMaxHeight()
                    .width(280.dp)
                    .border(1.dp, MuvioColors.LineStrong, drawerShape),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "选集 (${media.currentEpisodeIdx + 1}/${media.episodes.size})",
                            color = MuvioColors.Text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        PlayerHudPill(
                            label = "自动连播",
                            active = autoNextEnabled,
                            onClick = { autoNextEnabled = !autoNextEnabled },
                        )
                        PlayerHudPill(
                            label = if (episodeReverseOrder) "倒序" else "正序",
                            active = episodeReverseOrder,
                            onClick = { episodeReverseOrder = !episodeReverseOrder },
                        )
                        IconButton(
                            onClick = { showEpisodeDrawer = false },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "关闭选集", tint = MuvioColors.Muted, modifier = Modifier.size(18.dp))
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        items(orderedEpisodes, key = { (idx, _) -> idx }) { (idx, ep) ->
                            val isCurrent = idx == media.currentEpisodeIdx
                            val itemShape = RoundedCornerShape(10.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(itemShape)
                                    .background(if (isCurrent) MuvioColors.AccentSoft else MuvioColors.Elevated)
                                    .border(
                                        width = 1.dp,
                                        color = if (isCurrent) MuvioColors.Accent.copy(alpha = 0.72f) else MuvioColors.Line,
                                        shape = itemShape,
                                    )
                                    .clickable {
                                        showEpisodeDrawer = false
                                        jumpEpisode(idx)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = ep.name,
                                    color = if (isCurrent) MuvioColors.Accent else MuvioColors.Text,
                                    fontSize = 13.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isCurrent) {
                                    Text("播放中", color = MuvioColors.Accent, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Right-side Settings Drawer (Quality / Audio Tracks / 200% Audio Boost / Subtitle Offset & Size / Aspect).
        AnimatedVisibility(
            visible = !inPip && showSettingsDrawer,
            enter = slideInHorizontally(initialOffsetX = { it }),
            exit = slideOutHorizontally(targetOffsetX = { it }),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val drawerShape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
            Surface(
                color = MuvioColors.Panel.copy(alpha = 0.96f),
                shape = drawerShape,
                modifier = Modifier
                    .fillMaxHeight()
                    .width(292.dp)
                    .border(1.dp, MuvioColors.LineStrong, drawerShape),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("播放设置", color = MuvioColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { showSettingsDrawer = false }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "关闭设置", tint = MuvioColors.Muted, modifier = Modifier.size(18.dp))
                        }
                    }

                    // Video Quality selection
                    if (videoTracks.size > 1) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("画质清晰度", color = MuvioColors.Subdued, fontSize = 12.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SettingChip(
                                    label = "自动",
                                    selected = !videoTrackManual,
                                    onClick = {
                                        videoTrackManual = false
                                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                            .buildUpon()
                                            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                                            .build()
                                    },
                                )
                                videoTracks.forEach { tr ->
                                    SettingChip(
                                        label = tr.label,
                                        selected = videoTrackManual && tr.selected,
                                        onClick = {
                                            videoTrackManual = true
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                                                .addOverride(TrackSelectionOverride(tr.group, tr.trackIndex))
                                                .build()
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // Audio Tracks
                    if (audioTracks.size > 1) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("音轨切换", color = MuvioColors.Subdued, fontSize = 12.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                audioTracks.forEach { tr ->
                                    SettingChip(
                                        label = tr.label,
                                        selected = tr.selected,
                                        onClick = {
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                                                .addOverride(TrackSelectionOverride(tr.group, tr.trackIndex))
                                                .build()
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // Audio Boost (100% / 150% / 200%)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = MuvioColors.Accent, modifier = Modifier.size(15.dp))
                            Text("音量增益（人声增强）", color = MuvioColors.Subdued, fontSize = 12.sp)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(100 to "标准 100%", 150 to "增强 150%", 200 to "最大 200%").forEach { (pct, label) ->
                                SettingChip(
                                    label = label,
                                    selected = boostPercent == pct,
                                    onClick = { boostPercent = pct },
                                )
                            }
                        }
                    }

                    // Aspect Ratio
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("画面比例（支持双指缩放）", color = MuvioColors.Subdued, fontSize = 12.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                AspectRatioFrameLayout.RESIZE_MODE_FIT to "适应屏幕",
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "铺满裁切",
                                AspectRatioFrameLayout.RESIZE_MODE_FILL to "全屏拉伸",
                            ).forEach { (mode, label) ->
                                SettingChip(
                                    label = label,
                                    selected = resizeMode == mode,
                                    onClick = { resizeMode = mode },
                                )
                            }
                        }
                    }

                    // External Subtitles + Time Offset (±0.5s) + Font Size
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.ClosedCaption, contentDescription = null, tint = MuvioColors.Accent, modifier = Modifier.size(15.dp))
                            Text(
                                text = if (subtitleCues.isNotEmpty()) "外挂字幕（${subtitleCues.size} 条）" else "外挂字幕 (.srt / .vtt)",
                                color = MuvioColors.Subdued,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { subPicker.launch(arrayOf("*/*")) },
                                shape = RoundedCornerShape(9.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MuvioColors.Accent, contentColor = MuvioColors.AccentInk),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text(if (subtitleCues.isEmpty()) "选择字幕文件" else "更换字幕", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (subtitleCues.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { subtitleCues = emptyList(); subtitleOffsetMs = 0L },
                                    shape = RoundedCornerShape(9.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Text("关闭", color = MuvioColors.Muted, fontSize = 12.sp)
                                }
                            }
                        }
                        if (subtitleCues.isNotEmpty()) {
                            Text("字幕时间轴校准", color = MuvioColors.Subdued, fontSize = 11.sp)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                SettingChip(label = "-0.5s", selected = false, onClick = { subtitleOffsetMs -= 500L })
                                val sec = subtitleOffsetMs / 1000.0
                                val label = (if (sec >= 0) "+" else "") + "%.1fs".format(sec)
                                SettingChip(label = label, selected = subtitleOffsetMs != 0L, onClick = { subtitleOffsetMs = 0L })
                                SettingChip(label = "+0.5s", selected = false, onClick = { subtitleOffsetMs += 500L })
                            }
                            Text("字幕字号", color = MuvioColors.Subdued, fontSize = 11.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(14 to "小", 17 to "标准", 20 to "大", 24 to "特大").forEach { (sz, label) ->
                                    SettingChip(label = label, selected = subtitleFontSp == sz, onClick = { subtitleFontSp = sz })
                                }
                            }
                        }
                    }

                    // Quick Skip Intro action
                    if (durationMs > 120_000L) {
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val next = (exoPlayer.currentPosition + 85_000L).coerceAtMost((durationMs - 1000L).coerceAtLeast(0L))
                                exoPlayer.seekTo(next)
                                showSettingsDrawer = false
                                gestureHud = GestureHud.Message("已跳过片头 +85s")
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MuvioColors.LineStrong),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = MuvioColors.Elevated),
                            modifier = Modifier.fillMaxWidth().height(38.dp),
                        ) {
                            Icon(Icons.Default.SkipNext, contentDescription = null, tint = MuvioColors.Accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("一键跳过片头 (+85s)", color = MuvioColors.Text, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun PlayerLevelHud(
    icon: ImageVector,
    percent: Int,
    modifier: Modifier = Modifier,
) {
    val safePct = percent.coerceIn(0, 100)
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(Color(0xDE10131B))
            .border(1.dp, MuvioColors.LineStrong, shape)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MuvioColors.Accent,
            modifier = Modifier.size(19.dp),
        )
        Box(
            modifier = Modifier
                .width(108.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0x38FFFFFF)),
        ) {
            if (safePct > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(safePct / 100f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MuvioColors.Accent),
                )
            }
        }
        Text(
            text = "$safePct%",
            color = MuvioColors.Text,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(34.dp),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun PlayerHudPill(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (active) MuvioColors.AccentSoft else Color(0x991C212C))
            .border(
                width = 1.dp,
                color = if (active) MuvioColors.Accent.copy(alpha = 0.65f) else Color(0x26FFFFFF),
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (active) MuvioColors.Accent else MuvioColors.Text,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun PlayerSeekBar(
    playedFraction: Float,
    bufferedFraction: Float,
    enabled: Boolean,
    isScrubbing: Boolean,
    onScrubStart: (Float) -> Unit,
    onScrubMove: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnStart by rememberUpdatedState(onScrubStart)
    val latestOnMove by rememberUpdatedState(onScrubMove)
    val latestOnEnd by rememberUpdatedState(onScrubEnd)
    var dragFrac by remember { mutableFloatStateOf(playedFraction) }

    Box(
        modifier = modifier
            .height(30.dp)
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (!latestEnabled) return@detectTapGestures
                    val frac = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
                    latestOnStart(frac)
                    latestOnEnd(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (!latestEnabled) return@detectHorizontalDragGestures
                        dragFrac = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
                        latestOnStart(dragFrac)
                    },
                    onHorizontalDrag = { change, _ ->
                        if (!latestEnabled) return@detectHorizontalDragGestures
                        change.consume()
                        dragFrac = (change.position.x / widthPx.toFloat()).coerceIn(0f, 1f)
                        latestOnMove(dragFrac)
                    },
                    onDragEnd = {
                        if (!latestEnabled) return@detectHorizontalDragGestures
                        latestOnEnd(dragFrac)
                    },
                    onDragCancel = {
                        if (!latestEnabled) return@detectHorizontalDragGestures
                        latestOnEnd(dragFrac)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp),
        ) {
            val cy = size.height / 2f
            val thumbR = if (isScrubbing) 7.5.dp.toPx() else 5.5.dp.toPx()
            val trackH = if (isScrubbing) 4.8.dp.toPx() else 3.4.dp.toPx()
            val startX = thumbR
            val endX = (size.width - thumbR).coerceAtLeast(startX + 1f)
            val span = endX - startX

            drawLine(
                color = Color(0x3DFFFFFF),
                start = Offset(startX, cy),
                end = Offset(endX, cy),
                strokeWidth = trackH,
                cap = StrokeCap.Round,
            )
            val bufX = startX + span * bufferedFraction.coerceIn(0f, 1f)
            if (bufX > startX) {
                drawLine(
                    color = Color(0x6BFFFFFF),
                    start = Offset(startX, cy),
                    end = Offset(bufX, cy),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round,
                )
            }
            val playX = startX + span * playedFraction.coerceIn(0f, 1f)
            if (playX > startX) {
                drawLine(
                    color = MuvioColors.Accent,
                    start = Offset(startX, cy),
                    end = Offset(playX, cy),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round,
                )
            }
            if (enabled) {
                drawCircle(
                    color = MuvioColors.Accent.copy(alpha = if (isScrubbing) 0.34f else 0.20f),
                    radius = thumbR * 1.75f,
                    center = Offset(playX, cy),
                )
                drawCircle(
                    color = MuvioColors.Accent,
                    radius = thumbR,
                    center = Offset(playX, cy),
                )
                drawCircle(
                    color = Color(0xFFFFF4E6),
                    radius = thumbR * 0.42f,
                    center = Offset(playX, cy),
                )
            }
        }
    }
}

@Composable
private fun SettingChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) MuvioColors.AccentSoft else MuvioColors.Elevated)
            .border(
                width = 1.dp,
                color = if (selected) MuvioColors.Accent.copy(alpha = 0.72f) else MuvioColors.Line,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) MuvioColors.Accent else MuvioColors.Text,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

private fun formatPlayerMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
