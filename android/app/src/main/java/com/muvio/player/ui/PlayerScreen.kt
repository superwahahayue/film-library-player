package com.muvio.player.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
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
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.muvio.player.data.CatalogEngine
import com.muvio.player.data.OfflineDownloads
import com.muvio.player.model.PlayingMedia
import kotlinx.coroutines.delay
import java.net.URI

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    media: PlayingMedia,
    onClose: (positionMs: Long, durationMs: Long) -> Unit,
    onSaveProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onSwitchEpisode: (epIdx: Int, positionMs: Long, durationMs: Long) -> Unit,
    onDownload: (title: String, url: String, referer: String) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = context as? LifecycleOwner
    val window = activity?.window
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    var controlsVisible by remember { mutableStateOf(false) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var gestureFeedback by remember { mutableStateOf<String?>(null) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var subtitleUri by remember(media.url, media.downloadKey) { mutableStateOf<Uri?>(null) }
    var isBuffering by remember(media.url, media.downloadKey) { mutableStateOf(true) }
    var playbackError by remember(media.url, media.downloadKey) { mutableStateOf<String?>(null) }
    var locked by remember { mutableStateOf(false) }
    var lockHintVisible by remember { mutableStateOf(false) }
    var showEpisodeDrawer by remember { mutableStateOf(false) }
    var episodeReverseOrder by remember { mutableStateOf(false) }

    val latestLocked by rememberUpdatedState(locked)
    val latestSpeed by rememberUpdatedState(speed)
    val latestMedia by rememberUpdatedState(media)
    val latestOnSaveProgress by rememberUpdatedState(onSaveProgress)
    val latestOnSwitchEpisode by rememberUpdatedState(onSwitchEpisode)

    val offline = remember(media.downloadKey) {
        media.downloadKey.takeIf(String::isNotBlank)?.let { OfflineDownloads.get(context) }
    }
    val baseItem = remember(media.url, media.downloadKey) {
        offline?.completedRequest(media.downloadKey)?.toMediaItem() ?: MediaItem.fromUri(media.url)
    }
    val exoPlayer = remember(media.url, media.referer, media.downloadKey) {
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
                setMediaItem(baseItem)
                if (media.startPositionMs > 0L) seekTo(media.startPositionMs)
                if (kotlin.math.abs(speed - 1.0f) > 0.02f) {
                    playbackParameters = PlaybackParameters(speed)
                }
                prepare()
                playWhenReady = true
            }
    }

    val subPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            subtitleUri = uri
            val pos = exoPlayer.currentPosition
            val mime = if (uri.toString().lowercase().contains(".vtt")) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
            val sub = MediaItem.SubtitleConfiguration.Builder(uri)
                .setMimeType(mime)
                .setLanguage("zh")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            val item = baseItem.buildUpon()
                .setSubtitleConfigurations(listOf(sub))
                .build()
            exoPlayer.setMediaItem(item, pos)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }
    }

    val finish: () -> Unit = {
        onClose(exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
    }

    BackHandler {
        when {
            showEpisodeDrawer -> showEpisodeDrawer = false
            locked -> lockHintVisible = true
            else -> finish()
        }
    }

    LaunchedEffect(lockHintVisible, locked) {
        if (locked && lockHintVisible) {
            delay(2500)
            lockHintVisible = false
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playbackError = null
                } else if (playbackState == Player.STATE_ENDED) {
                    val cur = latestMedia
                    if (cur.hasNextEpisode) {
                        val dur = exoPlayer.duration.coerceAtLeast(0L)
                        latestOnSwitchEpisode(cur.currentEpisodeIdx + 1, dur, dur)
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                val code = error.errorCodeName
                playbackError = "视频流加载失败（$code）\n可能是当前线路暂时失效、网络波动或需要切换片源"
            }
        }
        exoPlayer.addListener(listener)
        isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING
        if (exoPlayer.playbackState == Player.STATE_READY) {
            playbackError = null
        }
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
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

    DisposableEffect(window, landscape) {
        val controller = window?.takeIf { landscape }?.let {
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = true
                    controllerAutoShow = false
                    controllerHideOnTouch = true
                    controllerShowTimeoutMs = 4000
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                        controlsVisible = if (latestLocked) false else (visibility == View.VISIBLE)
                    })
                    hideController()
                    controlsVisible = false
                    val gestures = PlaybackTouchListener(
                        view = this,
                        window = window,
                        isLocked = { latestLocked },
                        onLockedTap = { lockHintVisible = true },
                        getBaseSpeed = { latestSpeed },
                        showFeedback = { gestureFeedback = it },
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
            update = { it.player = exoPlayer },
            onRelease = {
                it.player = null
                if (playerViewRef === it) playerViewRef = null
            },
        )

        if (isBuffering && playbackError == null && gestureFeedback == null) {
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
                    Text("缓冲中…", color = MuvioColors.Text, fontSize = 13.sp)
                }
            }
        }

        gestureFeedback?.let { feedback ->
            Surface(
                modifier = Modifier.align(Alignment.Center),
                color = Color(0xD9090A0E),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(
                    text = feedback,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    color = MuvioColors.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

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

        AnimatedVisibility(
            visible = locked && lockHintVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .displayCutoutPadding()
                .padding(start = 18.dp),
        ) {
            Surface(
                color = Color(0xD9191D26),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.border(1.dp, MuvioColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(999.dp)),
                onClick = {
                    locked = false
                    lockHintVisible = false
                    playerViewRef?.showController()
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.Lock, contentDescription = "解锁屏幕", tint = MuvioColors.Accent, modifier = Modifier.size(18.dp))
                    Text("点击解锁", color = MuvioColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !locked && !showEpisodeDrawer,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            val canDownload = media.url.startsWith("http") &&
                media.downloadKey.isBlank() &&
                Uri.parse(media.url).scheme in setOf("http", "https")
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .background(Color(0xA6090A0E))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                    if (landscape) {
                        PlayerActionChips(
                            media = media,
                            speed = speed,
                            hasSubtitle = subtitleUri != null,
                            canDownload = canDownload,
                            onNextEpisode = {
                                onSwitchEpisode(
                                    media.currentEpisodeIdx + 1,
                                    exoPlayer.currentPosition,
                                    exoPlayer.duration.coerceAtLeast(0L),
                                )
                            },
                            onOpenEpisodes = {
                                playerViewRef?.hideController()
                                showEpisodeDrawer = true
                            },
                            onCycleSpeed = {
                                val rates = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
                                val next = rates[(rates.indexOfFirst { kotlin.math.abs(it - speed) < 0.02f } + 1) % rates.size]
                                speed = next
                                exoPlayer.playbackParameters = PlaybackParameters(next)
                                playerViewRef?.showController()
                            },
                            onPickSubtitle = {
                                playerViewRef?.showController()
                                subPicker.launch(arrayOf("*/*"))
                            },
                            onDownloadClick = {
                                playerViewRef?.showController()
                                onDownload(media.title, media.url, media.referer)
                            },
                        )
                    }
                    IconButton(
                        onClick = {
                            locked = true
                            controlsVisible = false
                            showEpisodeDrawer = false
                            playerViewRef?.hideController()
                            lockHintVisible = true
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Default.LockOpen, contentDescription = "锁定屏幕", tint = MuvioColors.Text, modifier = Modifier.size(19.dp))
                    }
                    IconButton(
                        onClick = {
                            playerViewRef?.showController()
                            activity?.requestedOrientation = if (landscape) {
                                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            }
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Default.ScreenRotation, contentDescription = "横竖屏切换", tint = MuvioColors.Text, modifier = Modifier.size(20.dp))
                    }
                }
                if (!landscape) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 6.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PlayerActionChips(
                            media = media,
                            speed = speed,
                            hasSubtitle = subtitleUri != null,
                            canDownload = canDownload,
                            onNextEpisode = {
                                onSwitchEpisode(
                                    media.currentEpisodeIdx + 1,
                                    exoPlayer.currentPosition,
                                    exoPlayer.duration.coerceAtLeast(0L),
                                )
                            },
                            onOpenEpisodes = {
                                playerViewRef?.hideController()
                                showEpisodeDrawer = true
                            },
                            onCycleSpeed = {
                                val rates = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
                                val next = rates[(rates.indexOfFirst { kotlin.math.abs(it - speed) < 0.02f } + 1) % rates.size]
                                speed = next
                                exoPlayer.playbackParameters = PlaybackParameters(next)
                                playerViewRef?.showController()
                            },
                            onPickSubtitle = {
                                playerViewRef?.showController()
                                subPicker.launch(arrayOf("*/*"))
                            },
                            onDownloadClick = {
                                playerViewRef?.showController()
                                onDownload(media.title, media.url, media.referer)
                            },
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showEpisodeDrawer && media.episodes.size > 1,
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
                        onClick = { showEpisodeDrawer = false },
                    ),
            )
        }

        AnimatedVisibility(
            visible = showEpisodeDrawer && media.episodes.size > 1,
            enter = slideInHorizontally(initialOffsetX = { it }),
            exit = slideOutHorizontally(targetOffsetX = { it }),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val orderedEpisodes = remember(media.episodes, episodeReverseOrder) {
                val indexed = media.episodes.mapIndexed { idx, ep -> idx to ep }
                if (episodeReverseOrder) indexed.asReversed() else indexed
            }
            Surface(
                color = MuvioColors.Panel.copy(alpha = 0.96f),
                modifier = Modifier
                    .fillMaxHeight()
                    .width(270.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "选集 (${media.currentEpisodeIdx + 1}/${media.episodes.size})",
                            color = MuvioColors.Text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { episodeReverseOrder = !episodeReverseOrder },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = if (episodeReverseOrder) "倒序" else "正序",
                                color = MuvioColors.Accent,
                                fontSize = 12.sp,
                            )
                        }
                        IconButton(
                            onClick = { showEpisodeDrawer = false },
                            modifier = Modifier.size(32.dp),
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
                            Surface(
                                color = if (isCurrent) MuvioColors.AccentSoft else MuvioColors.Elevated,
                                shape = itemShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (isCurrent) Modifier.border(1.dp, MuvioColors.Accent, itemShape) else Modifier
                                    ),
                                onClick = {
                                    showEpisodeDrawer = false
                                    if (!isCurrent) {
                                        onSwitchEpisode(
                                            idx,
                                            exoPlayer.currentPosition,
                                            exoPlayer.duration.coerceAtLeast(0L),
                                        )
                                    }
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
                                        Text(
                                            text = "播放中",
                                            color = MuvioColors.Accent,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerActionChips(
    media: PlayingMedia,
    speed: Float,
    hasSubtitle: Boolean,
    canDownload: Boolean,
    onNextEpisode: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onCycleSpeed: () -> Unit,
    onPickSubtitle: () -> Unit,
    onDownloadClick: () -> Unit,
) {
    if (media.hasNextEpisode) {
        Surface(
            color = MuvioColors.AccentSoft,
            shape = RoundedCornerShape(14.dp),
            onClick = onNextEpisode,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(Icons.Default.SkipNext, contentDescription = "下一集", tint = MuvioColors.Accent, modifier = Modifier.size(16.dp))
                Text("下集", color = MuvioColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (media.episodes.size > 1) {
        Surface(
            color = MuvioColors.Elevated,
            shape = RoundedCornerShape(14.dp),
            onClick = onOpenEpisodes,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.List, contentDescription = "选集", tint = MuvioColors.Text, modifier = Modifier.size(15.dp))
                Text("选集", color = MuvioColors.Text, fontSize = 11.sp)
            }
        }
    }
    Surface(
        color = MuvioColors.Elevated,
        shape = RoundedCornerShape(14.dp),
        onClick = onCycleSpeed,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(Icons.Default.Speed, contentDescription = "倍速", tint = MuvioColors.Accent, modifier = Modifier.size(15.dp))
            Text("${speed}x", color = MuvioColors.Text, fontSize = 11.sp)
        }
    }
    Surface(
        color = if (hasSubtitle) MuvioColors.AccentSoft else MuvioColors.Elevated,
        shape = RoundedCornerShape(14.dp),
        onClick = onPickSubtitle,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                Icons.Default.ClosedCaption,
                contentDescription = "外挂字幕",
                tint = if (hasSubtitle) MuvioColors.Accent else MuvioColors.Text,
                modifier = Modifier.size(15.dp),
            )
            Text("字幕", color = if (hasSubtitle) MuvioColors.Accent else MuvioColors.Text, fontSize = 11.sp)
        }
    }
    if (canDownload) {
        Surface(
            color = MuvioColors.Elevated,
            shape = RoundedCornerShape(14.dp),
            onClick = onDownloadClick,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(Icons.Default.Download, contentDescription = "下载", tint = MuvioColors.Text, modifier = Modifier.size(15.dp))
                Text("下载", color = MuvioColors.Text, fontSize = 11.sp)
            }
        }
    }
}
