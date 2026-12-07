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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.muvio.player.data.CatalogEngine
import com.muvio.player.data.OfflineDownloads
import com.muvio.player.model.PlayingMedia
import java.net.URI

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    media: PlayingMedia,
    onClose: (positionMs: Long, durationMs: Long) -> Unit,
    onDownload: (title: String, url: String, referer: String) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val window = activity?.window
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var controlsVisible by remember { mutableStateOf(false) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var gestureFeedback by remember { mutableStateOf<String?>(null) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var subtitleUri by remember { mutableStateOf<Uri?>(null) }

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

    BackHandler(onBack = finish)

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

    DisposableEffect(exoPlayer) {
        onDispose { exoPlayer.release() }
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
                        controlsVisible = visibility == View.VISIBLE
                    })
                    hideController()
                    controlsVisible = false
                    val gestures = PlaybackTouchListener(this, window) { gestureFeedback = it }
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

        gestureFeedback?.let { feedback ->
            Surface(
                modifier = Modifier.align(Alignment.Center),
                color = Color(0xD9090A0E),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(feedback, Modifier.padding(horizontal = 18.dp, vertical = 10.dp), color = MuvioColors.Text)
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .background(Color(0x99090A0E))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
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
                Surface(
                    color = MuvioColors.Elevated,
                    shape = RoundedCornerShape(14.dp),
                    onClick = {
                        val rates = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
                        val next = rates[(rates.indexOfFirst { kotlin.math.abs(it - speed) < 0.02f } + 1) % rates.size]
                        speed = next
                        exoPlayer.playbackParameters = PlaybackParameters(next)
                        playerViewRef?.showController()
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Default.Speed, contentDescription = "倍速", tint = MuvioColors.Accent)
                        Text("${speed}x", color = MuvioColors.Text, fontSize = 12.sp)
                    }
                }
                IconButton(onClick = {
                    playerViewRef?.showController()
                    subPicker.launch(arrayOf("*/*"))
                }) {
                    Icon(
                        Icons.Default.ClosedCaption,
                        contentDescription = "外挂字幕",
                        tint = if (subtitleUri != null) MuvioColors.Accent else MuvioColors.Text,
                    )
                }
                if (media.url.startsWith("http")) {
                    if (media.downloadKey.isBlank() && Uri.parse(media.url).scheme in setOf("http", "https")) {
                        IconButton(onClick = {
                            playerViewRef?.showController()
                            onDownload(media.title, media.url, media.referer)
                        }) {
                            Icon(Icons.Default.Download, contentDescription = "下载", tint = MuvioColors.Text)
                        }
                    }
                }
                IconButton(onClick = {
                    playerViewRef?.showController()
                    activity?.requestedOrientation = if (landscape) {
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    }
                }) {
                    Icon(Icons.Default.ScreenRotation, contentDescription = "横竖屏切换", tint = MuvioColors.Text)
                }
            }
        }
    }
}
