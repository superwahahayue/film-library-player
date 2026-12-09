package com.muvio.player.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.muvio.player.data.CatalogEngine
import com.muvio.player.model.DownloadRecord
import com.muvio.player.model.FavoriteRecord
import com.muvio.player.model.FilmGroup
import com.muvio.player.model.SearchMode
import com.muvio.player.model.SourceItem
import com.muvio.player.model.WatchRecord
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MuvioApp(vm: MuvioViewModel) {
    val state by vm.state.collectAsState()
    val haptic = LocalHapticFeedback.current
    var tab by remember { mutableIntStateOf(0) }
    var showLinkDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.toastSeq) {
        if (state.toast.isNotBlank()) {
            delay(2400)
            vm.clearToast()
        }
    }

    val activeDownloadCount = state.downloads.count { it.status == "下载中" || it.status == "排队中" }
    val activePlaying = state.playing

    Box(modifier = Modifier.fillMaxSize()) {
        if (activePlaying != null) {
            PlayerScreen(
                media = activePlaying,
                autoFailoverBusy = state.autoFailoverBusy,
                onClose = { pos, dur -> vm.closePlayer(pos, dur) },
                onSaveProgress = { pos, dur -> vm.savePlaybackProgress(pos, dur) },
                onSwitchEpisode = { idx, pos, dur -> vm.switchPlayingEpisode(idx, pos, dur) },
                onPreloadedTransition = { newIdx, prevDur -> vm.onPreloadedEpisodeTransition(newIdx, prevDur) },
                onAutoFailover = { failedPos, onExhausted -> vm.tryAutoFailover(failedPos, onExhausted) },
                onDownload = { title, url, ref -> vm.enqueueDownload(title, url, ref) },
                onOpenCast = { title, url -> vm.openCastSheet(title, url) },
            )
        } else {
            Scaffold(
                containerColor = MuvioColors.Canvas,
                topBar = {
                    Column {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = MuvioColors.Canvas),
                            title = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    VesperVMark(modifier = Modifier.size(25.dp))
                                    Text(
                                        "Vesper",
                                        color = MuvioColors.Text,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 18.sp,
                                        letterSpacing = 0.4.sp,
                                    )
                                }
                            },
                            actions = {
                                val modeShape = RoundedCornerShape(999.dp)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .clip(modeShape)
                                        .background(if (state.adultMode) MuvioColors.AccentSoft else MuvioColors.Panel)
                                        .border(
                                            width = 1.dp,
                                            color = if (state.adultMode) MuvioColors.Accent.copy(alpha = 0.55f) else MuvioColors.LineStrong,
                                            shape = modeShape,
                                        )
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            vm.setAdultMode(!state.adultMode)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(if (state.adultMode) MuvioColors.Accent else MuvioColors.Subdued),
                                    )
                                    Text(
                                        text = if (state.adultMode) "完整模式" else "普通模式",
                                        color = if (state.adultMode) MuvioColors.Accent else MuvioColors.Muted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                                IconButton(onClick = { showLinkDialog = true }) {
                                    Icon(Icons.Default.Link, contentDescription = "播放链接", tint = MuvioColors.Muted, modifier = Modifier.size(21.dp))
                                }
                            },
                        )
                        HorizontalDivider(color = MuvioColors.Line)
                    }
                },
                bottomBar = {
                    Column {
                        HorizontalDivider(color = MuvioColors.Line)
                        NavigationBar(
                            containerColor = MuvioColors.Rail,
                            tonalElevation = 0.dp,
                        ) {
                            val navColors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MuvioColors.Accent,
                                selectedTextColor = MuvioColors.Accent,
                                indicatorColor = MuvioColors.AccentSoft,
                                unselectedIconColor = MuvioColors.Subdued,
                                unselectedTextColor = MuvioColors.Subdued,
                            )
                            NavigationBarItem(
                                selected = tab == 0,
                                onClick = { tab = 0 },
                                icon = { Icon(Icons.Default.Search, contentDescription = "片库") },
                                label = { Text("片库", fontSize = 11.sp) },
                                colors = navColors,
                            )
                            NavigationBarItem(
                                selected = tab == 1,
                                onClick = { tab = 1 },
                                icon = { Icon(Icons.Default.Layers, contentDescription = "片源") },
                                label = { Text("片源", fontSize = 11.sp) },
                                colors = navColors,
                            )
                            NavigationBarItem(
                                selected = tab == 2,
                                onClick = {
                                    tab = 2
                                    vm.refreshDownloads()
                                },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (activeDownloadCount > 0) {
                                                Badge(
                                                    containerColor = MuvioColors.Accent,
                                                    contentColor = MuvioColors.AccentInk,
                                                ) {
                                                    Text(
                                                        text = if (activeDownloadCount > 99) "99+" else "$activeDownloadCount",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                }
                                            }
                                        },
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = "下载")
                                    }
                                },
                                label = { Text("下载", fontSize = 11.sp) },
                                colors = navColors,
                            )
                        }
                    }
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    Crossfade(
                        targetState = tab,
                        animationSpec = tween(durationMillis = 180),
                        label = "main_tab_crossfade",
                    ) { activeTab ->
                        when (activeTab) {
                            0 -> SearchTab(state, vm)
                            1 -> SourcesTab(state, vm)
                            else -> DownloadsTab(state, vm)
                        }
                    }
                }
            }

            if (state.selectedGroup != null && state.selectedFilm != null) {
                FilmDetailSheet(state = state, vm = vm)
            }
        }

        AnimatedVisibility(
            visible = state.toast.isNotBlank() && state.castTarget == null && (activePlaying != null || state.selectedGroup == null),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = if (activePlaying != null) 28.dp else 88.dp),
        ) {
            MuvioToastPill(message = state.toast)
        }
    }

    if (state.castTarget != null) {
        CastActionSheet(state = state, vm = vm)
    }

    if (showLinkDialog) {
        var urlText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showLinkDialog = false },
            containerColor = MuvioColors.Panel,
            title = { Text("播放视频链接", color = MuvioColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    placeholder = { Text("粘贴 HTTP(S) MP4 或 .m3u8 地址", color = MuvioColors.Subdued, fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = textFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLinkDialog = false
                        vm.playDirectUrl(urlText)
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MuvioColors.Accent, contentColor = MuvioColors.AccentInk),
                ) { Text("播放", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showLinkDialog = false }) { Text("取消", color = MuvioColors.Muted) }
            },
        )
    }
}

@Composable
private fun MuvioChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 999.dp,
    fontSizeSp: Int = 12,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) MuvioColors.AccentSoft else MuvioColors.Panel)
            .border(
                width = 1.dp,
                color = if (selected) MuvioColors.Accent.copy(alpha = 0.68f) else MuvioColors.Line,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) MuvioColors.Accent else MuvioColors.Muted,
            fontSize = fontSizeSp.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PosterThumbnail(
    poster: String,
    title: String,
    width: Dp,
    height: Dp,
    cornerRadius: Dp = 9.dp,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(MuvioColors.Elevated, MuvioColors.Canvas),
                )
            )
            .border(1.dp, MuvioColors.Line, shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Movie,
            contentDescription = null,
            tint = MuvioColors.Subdued.copy(alpha = 0.55f),
            modifier = Modifier.size((width.value * 0.42f).coerceIn(18f, 30f).dp),
        )
        if (poster.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(poster)
                    .crossfade(220)
                    .build(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun MuvioConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    dangerous: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MuvioColors.Panel,
        title = { Text(title, color = MuvioColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = { Text(message, color = MuvioColors.Muted, fontSize = 13.sp, lineHeight = 19.sp) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (dangerous) MuvioColors.Danger else MuvioColors.Accent,
                    contentColor = MuvioColors.AccentInk,
                ),
            ) {
                Text(confirmLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = MuvioColors.Muted, fontSize = 13.sp)
            }
        },
    )
}

@Composable
private fun ContinueWatchingCard(
    rec: WatchRecord,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    val ratio = if (rec.durationMs > 0L && rec.positionMs > 0L) {
        (rec.positionMs.toFloat() / rec.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val cardShape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .width(214.dp)
            .height(126.dp)
            .clip(cardShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(MuvioColors.Elevated, MuvioColors.Panel, MuvioColors.Canvas),
                )
            )
            .border(1.dp, MuvioColors.LineStrong, cardShape)
            .clickable(onClick = onPlay),
    ) {
        if (rec.poster.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(rec.poster)
                    .crossfade(220)
                    .build(),
                contentDescription = rec.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Movie,
                    contentDescription = null,
                    tint = MuvioColors.Subdued.copy(alpha = 0.35f),
                    modifier = Modifier.size(36.dp),
                )
            }
        }
        // Cinema gradient scrim so foreground text & controls are always razor-sharp.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0x28090B0F), Color(0x66090B0F), Color(0xEC0B0D12)),
                    )
                ),
        )
        // Frosted circular play badge in upper-left/center-left for instant affordance.
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = 18.dp)
                .size(36.dp)
                .clip(CircleShape)
                .background(Color(0xA611141C))
                .border(1.dp, MuvioColors.Accent.copy(alpha = 0.65f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = "继续播放",
                tint = MuvioColors.Accent,
                modifier = Modifier.size(22.dp),
            )
        }
        // Subtle remove button in top-right corner.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(7.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(Color(0x99090B0F))
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "移除记录",
                tint = MuvioColors.Text,
                modifier = Modifier.size(13.dp),
            )
        }
        // Bottom info + edge-to-edge progress bar.
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = rec.title,
                color = MuvioColors.Text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subText = when {
                rec.positionMs > 0L && rec.durationMs > 0L -> "续播 ${formatMs(rec.positionMs)} / ${formatMs(rec.durationMs)}"
                rec.positionMs > 0L -> "续播 ${formatMs(rec.positionMs)}"
                else -> "已看完 · 点击重播"
            }
            Text(
                text = subText,
                color = if (rec.positionMs > 0L) MuvioColors.Accent else MuvioColors.Muted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (ratio > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color(0x40FFFFFF)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(ratio)
                        .background(MuvioColors.Accent),
                )
            }
        }
    }
}

@Composable
private fun VesperVMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.205f
        val lTop = Offset(w * 0.175f, h * 0.165f)
        val rTop = Offset(w * 0.825f, h * 0.165f)
        val apex = Offset(w * 0.500f, h * 0.845f)
        val backBrush = Brush.linearGradient(
            colors = listOf(Color(0xFFFFC994), Color(0xFFF48A56), Color(0xFFD4553F)),
            start = rTop,
            end = apex,
        )
        drawLine(backBrush, rTop, apex, strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(
            color = Color(0x66220B08),
            start = Offset(w * 0.545f, h * 0.59f),
            end = Offset(w * 0.505f, h * 0.79f),
            strokeWidth = stroke * 0.76f,
            cap = StrokeCap.Round,
        )
        val frontBrush = Brush.linearGradient(
            colors = listOf(Color(0xFFFFF6E6), Color(0xFFFFD19F), Color(0xFFF59A58)),
            start = lTop,
            end = apex,
        )
        drawLine(frontBrush, lTop, apex, strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
private fun MuvioToastPill(message: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(999.dp)
    Surface(
        color = MuvioColors.Elevated.copy(alpha = 0.96f),
        shape = shape,
        shadowElevation = 6.dp,
        modifier = modifier.border(1.dp, MuvioColors.Accent.copy(alpha = 0.35f), shape),
    ) {
        Text(
            text = message,
            color = MuvioColors.Text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchTab(state: MuvioUiState, vm: MuvioViewModel) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var resultFilter by remember(state.query, state.searched) { mutableStateOf("全部") }
    val resultFilters = remember(state.results) {
        if (state.results.isEmpty()) listOf("全部")
        else buildList {
            add("全部")
            if (state.results.any { it.providerCount > 1 }) add("仅多源")
            val catCounts = LinkedHashMap<String, Int>()
            state.results.forEach { g ->
                val c = g.primary.category.trim()
                if (c.isNotEmpty()) catCounts[c] = (catCounts[c] ?: 0) + 1
            }
            catCounts.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(8)
                .forEach { add(it.key) }
        }
    }
    val activeResultFilter = if (resultFilter in resultFilters) resultFilter else "全部"
    val displayedResults = remember(state.results, activeResultFilter) {
        when (activeResultFilter) {
            "全部" -> state.results
            "仅多源" -> state.results.filter { it.providerCount > 1 }
            else -> state.results.filter { g -> g.items.any { it.category.trim() == activeResultFilter } }
        }
    }
    val availableModes = remember(state.adultMode) {
        if (state.adultMode) SearchMode.entries else listOf(SearchMode.AUTO, SearchMode.TITLE)
    }
    val triggerSearch: () -> Unit = {
        focusManager.clearFocus()
        keyboard?.hide()
        resultFilter = "全部"
        vm.runSearch()
    }

    var searchFocused by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }

    when (confirmAction) {
        "history" -> MuvioConfirmDialog(
            title = "清空观看记录",
            message = "将清除全部 ${state.history.size} 条播放进度记录，此操作不可撤销。",
            confirmLabel = "清空记录",
            onConfirm = {
                confirmAction = null
                vm.clearHistory()
            },
            onDismiss = { confirmAction = null },
        )
        "favorites" -> MuvioConfirmDialog(
            title = "清空收藏片单",
            message = "将移除全部 ${state.favorites.size} 部已收藏影片，此操作不可撤销。",
            confirmLabel = "清空收藏",
            onConfirm = {
                confirmAction = null
                vm.clearFavorites()
            },
            onDismiss = { confirmAction = null },
        )
        "search_history" -> MuvioConfirmDialog(
            title = "清空搜索历史",
            message = "将删除全部最近搜索关键词。",
            confirmLabel = "清空",
            onConfirm = {
                confirmAction = null
                vm.clearSearchHistory()
            },
            onDismiss = { confirmAction = null },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        val searchShape = RoundedCornerShape(14.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(searchShape)
                .background(MuvioColors.Panel)
                .border(
                    width = 1.dp,
                    color = if (searchFocused) MuvioColors.Accent.copy(alpha = 0.72f) else MuvioColors.LineStrong,
                    shape = searchShape,
                )
                .padding(start = 12.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = if (searchFocused) MuvioColors.Accent else MuvioColors.Subdued,
                modifier = Modifier.size(18.dp),
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (state.query.isEmpty()) {
                    Text(
                        text = if (state.adultMode) "搜索片名或番号（如 ABC-123）" else "搜索电影、剧集或动漫",
                        color = MuvioColors.Subdued,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = state.query,
                    onValueChange = { vm.setQuery(it) },
                    singleLine = true,
                    textStyle = TextStyle(color = MuvioColors.Text, fontSize = 14.sp),
                    cursorBrush = SolidColor(MuvioColors.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { triggerSearch() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { searchFocused = it.isFocused },
                )
            }
            if (state.query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .clickable { vm.clearSearch() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "清空",
                        tint = MuvioColors.Muted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Button(
                onClick = triggerSearch,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MuvioColors.Accent, contentColor = MuvioColors.AccentInk),
                modifier = Modifier.height(34.dp),
            ) {
                Text("搜索", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            availableModes.forEach { mode ->
                MuvioChip(
                    text = mode.label,
                    selected = state.searchMode == mode,
                    onClick = {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        vm.setSearchMode(mode)
                    },
                )
            }
            Spacer(Modifier.weight(1f))
            if (state.searching || state.searched) {
                TextButton(
                    onClick = { vm.clearSearch() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    Text(if (state.searching) "停止" else "清空", color = MuvioColors.Muted, fontSize = 12.sp)
                }
            }
        }

        if (state.searching) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("正在查询 ${state.searchDone} / ${state.searchTotal}", color = MuvioColors.Subdued, fontSize = 12.sp)
                LinearProgressIndicator(
                    progress = { if (state.searchTotal > 0) state.searchDone.toFloat() / state.searchTotal else 0f },
                    color = MuvioColors.Accent,
                    trackColor = MuvioColors.Elevated,
                    modifier = Modifier
                        .weight(1f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                )
            }
        } else if (state.searched) {
            Text(
                text = (if (activeResultFilter == "全部") "${state.results.size} 部结果" else "筛选出 ${displayedResults.size} / ${state.results.size} 部") +
                    if (state.searchErrors > 0) " · ${state.searchErrors} 个源连接失败" else "",
                color = MuvioColors.Subdued,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
            )
        }

        if (state.searched && resultFilters.size > 1) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
            ) {
                items(resultFilters, key = { it }) { tag ->
                    MuvioChip(
                        text = tag,
                        selected = activeResultFilter == tag,
                        fontSizeSp = 11,
                        onClick = { resultFilter = tag },
                    )
                }
            }
        }

        if (state.searched && !state.searching && state.results.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 28.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MuvioColors.Elevated),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = MuvioColors.Muted,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Text(
                        "未找到相关影片",
                        color = MuvioColors.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "试试简化关键词、切换「片名 / 番号」搜索模式，或在「片源」页启用更多片源",
                        color = MuvioColors.Subdued,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else if (!state.searched && state.searchHistory.isEmpty() && state.favorites.isEmpty() && state.history.isEmpty()) {
            val activeSourceCount = remember(state.sources, state.adultMode) {
                state.sources.count { it.enabled && (state.adultMode || !CatalogEngine.isAdultSource(it)) }
            }
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(horizontal = 32.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(MuvioColors.Panel)
                            .border(1.dp, MuvioColors.LineStrong, RoundedCornerShape(18.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        VesperVMark(modifier = Modifier.size(34.dp))
                    }
                    Text(
                        "开始探索片库",
                        color = MuvioColors.Text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (state.adultMode) {
                            "已启用 $activeSourceCount 个片源，输入片名或番号立即检索"
                        } else {
                            "已启用 $activeSourceCount 个普通片源，输入电影、剧集或动漫名搜索"
                        },
                        color = MuvioColors.Subdued,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 18.sp,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
            ) {
                if (!state.searched) {
                    if (state.history.isNotEmpty()) {
                        item(key = "continue_watching_section") {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("继续观看", color = MuvioColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.weight(1f))
                                    TextButton(
                                        onClick = { confirmAction = "history" },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) {
                                        Text("清空", color = MuvioColors.Subdued, fontSize = 12.sp)
                                    }
                                }
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    items(state.history, key = { it.key }) { rec ->
                                        ContinueWatchingCard(
                                            rec = rec,
                                            onPlay = { vm.playHistory(rec) },
                                            onRemove = { vm.removeHistory(rec.key) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                        }
                    }
                    if (state.favorites.isNotEmpty()) {
                        item(key = "favorites_section") {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("我的收藏 · 追番", color = MuvioColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.weight(1f))
                                    TextButton(
                                        onClick = { confirmAction = "favorites" },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) {
                                        Text("清空", color = MuvioColors.Subdued, fontSize = 12.sp)
                                    }
                                }
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    items(state.favorites, key = { it.key }) { fav ->
                                        FavoritePosterCard(
                                            fav = fav,
                                            onOpen = { vm.openFavorite(fav) },
                                            onRemove = { vm.removeFavorite(fav.key) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                        }
                    }
                    if (state.searchHistory.isNotEmpty()) {
                        item(key = "search_history_section") {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("最近搜索", color = MuvioColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.weight(1f))
                                    TextButton(
                                        onClick = { confirmAction = "search_history" },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) {
                                        Text("清空", color = MuvioColors.Subdued, fontSize = 12.sp)
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    state.searchHistory.forEach { term ->
                                        val chipShape = RoundedCornerShape(999.dp)
                                        Surface(
                                            color = MuvioColors.Panel,
                                            shape = chipShape,
                                            modifier = Modifier.border(1.dp, MuvioColors.Line, chipShape),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .clickable {
                                                        focusManager.clearFocus()
                                                        keyboard?.hide()
                                                        vm.searchFromHistory(term)
                                                    }
                                                    .padding(start = 12.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Text(
                                                    text = term,
                                                    color = MuvioColors.Text,
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Icon(
                                                    Icons.Default.Close,
                                                    contentDescription = "删除历史",
                                                    tint = MuvioColors.Subdued,
                                                    modifier = Modifier
                                                        .size(20.dp)
                                                        .clip(CircleShape)
                                                        .clickable { vm.removeSearchHistory(term) }
                                                        .padding(3.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                        }
                    }
                } else {
                    items(displayedResults, key = { it.key }) { group ->
                        FilmResultCard(group = group, onClick = { vm.selectGroup(group) })
                    }
                }
            }
        }
    }
}

@Composable
private fun FilmResultCard(group: FilmGroup, onClick: () -> Unit) {
    val film = group.primary
    Surface(
        color = MuvioColors.Panel,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MuvioColors.Line, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PosterThumbnail(
                poster = group.poster,
                title = film.title,
                width = 50.dp,
                height = 68.dp,
                cornerRadius = 8.dp,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = film.title,
                    color = MuvioColors.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (film.code.isNotBlank()) {
                        Text(film.code, color = MuvioColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    val meta = listOf(film.year, film.category, film.source.name).filter(String::isNotBlank).joinToString(" · ")
                    Text(meta, color = MuvioColors.Subdued, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (group.providerCount > 1) {
                Surface(color = MuvioColors.AccentSoft, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        "${group.providerCount} 源",
                        color = MuvioColors.Accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilmDetailSheet(state: MuvioUiState, vm: MuvioViewModel) {
    val group = state.selectedGroup ?: return
    val film = state.selectedFilm ?: return
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val downloadStatusByUrl = remember(state.downloads) {
        state.downloads.associate { it.url to it.status }
    }

    val lineIdx = if (film.lines.isNotEmpty()) state.selectedLineIdx.coerceIn(0, film.lines.lastIndex) else 0
    val episodes = film.lines.getOrNull(lineIdx)?.episodes.orEmpty()
    var selectedEpIdx by remember(film.id, state.selectedSourceIdx, lineIdx) { mutableIntStateOf(0) }
    var batchMode by remember(film.id, state.selectedSourceIdx, lineIdx) { mutableStateOf(false) }
    var batchSelected by remember(film.id, state.selectedSourceIdx, lineIdx) { mutableStateOf(setOf<Int>()) }
    var reverseOrder by remember(film.id, state.selectedSourceIdx, lineIdx) { mutableStateOf(false) }
    var descExpanded by remember(film.id) { mutableStateOf(false) }
    val safeEpIdx = selectedEpIdx.coerceIn(0, (episodes.size - 1).coerceAtLeast(0))
    val currentEp = episodes.getOrNull(safeEpIdx)
    val orderedEpisodes = remember(episodes, reverseOrder) {
        val indexed = episodes.mapIndexed { idx, ep -> idx to ep }
        if (reverseOrder) indexed.asReversed() else indexed
    }

    ModalBottomSheet(
        onDismissRequest = { vm.closeDetail() },
        containerColor = MuvioColors.Panel,
    ) {
        val heroPoster = film.poster.ifBlank { group.poster }
        Box(modifier = Modifier.fillMaxWidth()) {
            // Cinema Ambient Backdrop glow melting smoothly into the dark sheet.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp),
            ) {
                if (heroPoster.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(heroPoster)
                            .crossfade(260)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(0.18f),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    MuvioColors.Accent.copy(alpha = 0.10f),
                                    MuvioColors.Panel.copy(alpha = 0.72f),
                                    MuvioColors.Panel,
                                ),
                            )
                        ),
                )
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        PosterThumbnail(
                            poster = heroPoster,
                            title = film.title,
                            width = 92.dp,
                            height = 128.dp,
                            cornerRadius = 12.dp,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    film.title,
                                    color = MuvioColors.Text,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 3,
                                    modifier = Modifier.weight(1f),
                                )
                                val isFav = vm.isFavorite(film)
                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        vm.toggleFavorite(film, fallbackPoster = group.poster)
                                    },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = if (isFav) "取消收藏" else "加入收藏",
                                        tint = if (isFav) MuvioColors.Accent else MuvioColors.Muted,
                                    )
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(film.code, film.year, film.category, film.note).filter(String::isNotBlank).forEach { tag ->
                                    Surface(color = MuvioColors.Elevated, shape = RoundedCornerShape(8.dp)) {
                                        Text(tag, color = MuvioColors.Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                                    }
                                }
                            }
                            if (film.description.isNotBlank()) {
                                val canExpand = film.description.length > 68
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (canExpand) Modifier.clickable { descExpanded = !descExpanded } else Modifier),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = film.description,
                                        color = MuvioColors.Muted,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        maxLines = if (descExpanded) Int.MAX_VALUE else 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (canExpand) {
                                        Text(
                                            text = if (descExpanded) "收起简介" else "展开全部",
                                            color = MuvioColors.Accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (group.items.size > 1) {
                        Text("切换片源", color = MuvioColors.Subdued, fontSize = 12.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            group.items.forEachIndexed { idx, item ->
                                MuvioChip(
                                    text = item.source.name,
                                    selected = state.selectedSourceIdx == idx,
                                    cornerRadius = 10.dp,
                                    onClick = { vm.selectSourceInDetail(idx) },
                                )
                            }
                        }
                    }

                    if (state.detailLoading) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MuvioColors.Accent)
                            Text("正在解析播放线路…", color = MuvioColors.Muted, fontSize = 13.sp)
                        }
                    } else if (state.detailError.isNotBlank()) {
                        Text(state.detailError, color = MuvioColors.Danger, fontSize = 13.sp)
                    } else if (film.lines.isNotEmpty()) {
                        if (film.lines.size > 1) {
                            Text("播放线路", color = MuvioColors.Subdued, fontSize = 12.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                film.lines.forEachIndexed { idx, line ->
                                    MuvioChip(
                                        text = line.name,
                                        selected = state.selectedLineIdx == idx,
                                        cornerRadius = 10.dp,
                                        onClick = { vm.selectLineInDetail(idx) },
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (batchMode) "勾选要下载的剧集（已选 ${batchSelected.size} / ${episodes.size} 集）"
                                else if (episodes.size > 1) "剧集（共 ${episodes.size} 集 · 点选后播放/下载）" else "剧集",
                                color = if (batchMode) MuvioColors.Accent else MuvioColors.Subdued,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            if (episodes.size > 1) {
                                TextButton(
                                    onClick = { reverseOrder = !reverseOrder },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text(if (reverseOrder) "倒序" else "正序", color = MuvioColors.Subdued, fontSize = 12.sp)
                                }
                                if (batchMode) {
                                    TextButton(
                                        onClick = {
                                            batchSelected = if (batchSelected.size == episodes.size) emptySet()
                                            else episodes.indices.toSet()
                                        },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text(if (batchSelected.size == episodes.size) "清空" else "全选", color = MuvioColors.Accent, fontSize = 12.sp)
                                    }
                                } else {
                                    TextButton(
                                        onClick = {
                                            batchMode = true
                                            batchSelected = setOf(safeEpIdx)
                                        },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text("多选下载", color = MuvioColors.Muted, fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            orderedEpisodes.forEach { (epIdx, ep) ->
                                val isBatchChecked = batchMode && epIdx in batchSelected
                                val isSelected = if (batchMode) isBatchChecked else (epIdx == safeEpIdx)
                                val dlStatus = downloadStatusByUrl[ep.url]
                                val isDownloaded = dlStatus == "已完成"
                                val isDownloading = dlStatus == "下载中" || dlStatus == "排队中"
                                val chipShape = RoundedCornerShape(10.dp)
                                Row(
                                    modifier = Modifier
                                        .clip(chipShape)
                                        .background(if (isSelected) MuvioColors.AccentSoft else MuvioColors.Elevated)
                                        .border(
                                            width = 1.dp,
                                            color = if (isSelected) MuvioColors.Accent.copy(alpha = 0.78f) else MuvioColors.Line,
                                            shape = chipShape,
                                        )
                                        .clickable {
                                            if (batchMode) {
                                                batchSelected = if (epIdx in batchSelected) batchSelected - epIdx else batchSelected + epIdx
                                            } else {
                                                selectedEpIdx = epIdx
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Text(
                                        text = (if (isBatchChecked) "✓ " else "") + ep.name,
                                        color = if (isSelected) MuvioColors.Accent else MuvioColors.Text,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    if (isDownloaded || isDownloading) {
                                        Text(
                                            text = if (isDownloaded) "已下" else "下中",
                                            color = if (isDownloaded) MuvioColors.Ok else MuvioColors.Accent,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (film.pageUrl.isNotBlank()) {
                        TextButton(
                            onClick = {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(film.pageUrl))) }
                            },
                        ) {
                            Icon(Icons.Default.OpenInBrowser, contentDescription = null, tint = MuvioColors.Muted)
                            Spacer(Modifier.width(6.dp))
                            Text("在浏览器打开来源网页", color = MuvioColors.Muted)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }

                if (!state.detailLoading && state.detailError.isBlank() && episodes.isNotEmpty()) {
                    HorizontalDivider(color = MuvioColors.Line)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MuvioColors.Panel)
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        if (batchMode) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = {
                                        val batchItems = batchSelected.sorted().mapNotNull { idx ->
                                            val ep = episodes.getOrNull(idx) ?: return@mapNotNull null
                                            val dlTitle = if (episodes.size <= 1) film.title else "${film.title} - ${ep.name}"
                                            Triple(dlTitle, ep.url, film.streamReferers[ep.url] ?: film.pageUrl)
                                        }
                                        vm.enqueueDownloadsBatch(batchItems)
                                        batchMode = false
                                        batchSelected = emptySet()
                                    },
                                    enabled = batchSelected.isNotEmpty(),
                                    colors = ButtonDefaults.buttonColors(containerColor = MuvioColors.Accent, contentColor = MuvioColors.AccentInk),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("下载已选 (${batchSelected.size} 集)", fontWeight = FontWeight.SemiBold)
                                }
                                OutlinedButton(onClick = {
                                    batchMode = false
                                    batchSelected = emptySet()
                                }) {
                                    Text("取消", color = MuvioColors.Text)
                                }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = { vm.playEpisode(film, lineIdx, safeEpIdx) },
                                    shape = RoundedCornerShape(11.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MuvioColors.Accent, contentColor = MuvioColors.AccentInk),
                                    modifier = Modifier.weight(1f).height(42.dp),
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = if (episodes.size > 1 && currentEp != null) "播放 ${currentEp.name}" else "立即播放",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        val ep = currentEp ?: return@OutlinedButton
                                        val dlTitle = if (episodes.size <= 1) film.title else "${film.title} - ${ep.name}"
                                        vm.enqueueDownload(dlTitle, ep.url, film.streamReferers[ep.url] ?: film.pageUrl)
                                    },
                                    shape = RoundedCornerShape(11.dp),
                                    border = BorderStroke(1.dp, MuvioColors.LineStrong),
                                    colors = ButtonDefaults.outlinedButtonColors(containerColor = MuvioColors.Elevated),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                    modifier = Modifier.height(42.dp),
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, tint = MuvioColors.Text, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "下载",
                                        color = MuvioColors.Text,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        val ep = currentEp ?: return@OutlinedButton
                                        val castTitle = if (episodes.size <= 1) film.title else "${film.title} · ${ep.name}"
                                        vm.openCastSheet(castTitle, ep.url)
                                    },
                                    shape = RoundedCornerShape(11.dp),
                                    border = BorderStroke(1.dp, MuvioColors.LineStrong),
                                    colors = ButtonDefaults.outlinedButtonColors(containerColor = MuvioColors.Elevated),
                                    contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
                                    modifier = Modifier.height(42.dp),
                                ) {
                                    Icon(Icons.Default.Cast, contentDescription = "投屏或外部播放", tint = MuvioColors.Accent, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }

            FloatingToastOverlay(
                visible = state.toast.isNotBlank(),
                message = state.toast,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun SourcesTab(state: MuvioUiState, vm: MuvioViewModel) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    var subTab by remember { mutableIntStateOf(0) } // 0=已添加片源, 1=官方插件仓库
    var selectedCategory by remember { mutableStateOf("全部") }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(vm.exportBackupJson().toByteArray(Charsets.UTF_8))
                }
            }.isSuccess
            vm.showToast(if (ok) "已导出配置备份（支持导入桌面端）" else "导出配置失败")
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val raw = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
            if (raw != null) vm.importBackupJson(raw) else vm.showToast("无法读取所选备份文件")
        }
    }

    val visibleSources = remember(state.sources, state.adultMode) {
        if (state.adultMode) state.sources
        else state.sources.filterNot { CatalogEngine.isAdultSource(it) }
    }
    val categories = remember(visibleSources) {
        val cats = visibleSources
            .map { it.category.trim().ifEmpty { "其他" } }
            .distinct()
        listOf("全部") + cats
    }
    val activeCategory = if (selectedCategory in categories) selectedCategory else "全部"
    val filteredSources = remember(visibleSources, activeCategory) {
        if (activeCategory == "全部") visibleSources
        else visibleSources.filter { it.category.trim().ifEmpty { "其他" } == activeCategory }
    }
    val enabledCount = filteredSources.count { it.enabled }
    val hasFailedProbe = state.sourceProbes.values.any { !it.ok }

    var sourceInputFocused by remember { mutableStateOf(false) }
    var backupMenuExpanded by remember { mutableStateOf(false) }
    var pendingDeleteSource by remember { mutableStateOf<SourceItem?>(null) }

    pendingDeleteSource?.let { src ->
        MuvioConfirmDialog(
            title = "移除片源",
            message = "确认移除「${src.name}」吗？后续可从插件仓库或重新粘贴地址恢复。",
            confirmLabel = "移除",
            onConfirm = {
                pendingDeleteSource = null
                vm.removeSource(src.url)
            },
            onDismiss = { pendingDeleteSource = null },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.height(0.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MuvioChip(
                text = "片源 (${visibleSources.size})",
                selected = subTab == 0,
                onClick = { subTab = 0 },
            )
            MuvioChip(
                text = "插件仓库",
                selected = subTab == 1,
                onClick = {
                    subTab = 1
                    if (state.repoPlugins.isEmpty()) vm.syncOfficialRepo()
                },
            )
            Spacer(Modifier.weight(1f))
            if (subTab == 0) {
                Box {
                    MuvioChip(
                        text = "备份",
                        selected = backupMenuExpanded,
                        onClick = { backupMenuExpanded = true },
                    )
                    DropdownMenu(
                        expanded = backupMenuExpanded,
                        onDismissRequest = { backupMenuExpanded = false },
                        containerColor = MuvioColors.Elevated,
                    ) {
                        DropdownMenuItem(
                            text = { Text("导出配置备份 (.json)", color = MuvioColors.Text, fontSize = 13.sp) },
                            onClick = {
                                backupMenuExpanded = false
                                exportBackupLauncher.launch("vesper-backup.json")
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("导入配置备份 (.json)", color = MuvioColors.Text, fontSize = 13.sp) },
                            onClick = {
                                backupMenuExpanded = false
                                importBackupLauncher.launch(arrayOf("application/json", "*/*"))
                            },
                        )
                    }
                }
            } else {
                IconButton(onClick = { vm.syncOfficialRepo() }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新仓库", tint = MuvioColors.Accent, modifier = Modifier.size(20.dp))
                }
            }
        }

        if (subTab == 0) {
            val addShape = RoundedCornerShape(14.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(addShape)
                    .background(MuvioColors.Panel)
                    .border(
                        width = 1.dp,
                        color = if (sourceInputFocused) MuvioColors.Accent.copy(alpha = 0.72f) else MuvioColors.LineStrong,
                        shape = addShape,
                    )
                    .padding(start = 12.dp, end = 5.dp),
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (input.isEmpty()) {
                        Text(
                            "粘贴 MacCMS 地址或 JSON 清单",
                            color = MuvioColors.Subdued,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        textStyle = TextStyle(color = MuvioColors.Text, fontSize = 13.sp),
                        cursorBrush = SolidColor(MuvioColors.Accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { sourceInputFocused = it.isFocused },
                    )
                }
                Button(
                    onClick = {
                        vm.addSourceInput(input)
                        input = ""
                    },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MuvioColors.Accent, contentColor = MuvioColors.AccentInk),
                    modifier = Modifier.height(34.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = "添加", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("添加", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (categories.size > 2) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(categories, key = { it }) { cat ->
                        MuvioChip(
                            text = cat,
                            selected = activeCategory == cat,
                            fontSizeSp = 11,
                            onClick = { selectedCategory = cat },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "已启用 $enabledCount / ${filteredSources.size}",
                    color = MuvioColors.Subdued,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        val allEnabled = enabledCount == filteredSources.size && filteredSources.isNotEmpty()
                        vm.setSourcesEnabled(filteredSources.map { it.url }.toSet(), !allEnabled)
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = if (enabledCount == filteredSources.size && filteredSources.isNotEmpty()) "全关" else "全开",
                        color = MuvioColors.Muted,
                        fontSize = 12.sp,
                    )
                }
                if (hasFailedProbe) {
                    TextButton(
                        onClick = { vm.disableFailedSources() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("停用异常", color = MuvioColors.Danger, fontSize = 12.sp)
                    }
                }
                TextButton(
                    onClick = { vm.probeSources(filteredSources) },
                    enabled = !state.probingSources && filteredSources.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    if (state.probingSources) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MuvioColors.Accent,
                        )
                        Spacer(Modifier.width(5.dp))
                        Text("测速中", color = MuvioColors.Accent, fontSize = 12.sp)
                    } else {
                        Text("检测可用性", color = MuvioColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(filteredSources, key = { it.url }) { src ->
                    val probe = state.sourceProbes[src.url]
                    val cardShape = RoundedCornerShape(14.dp)
                    Surface(
                        color = MuvioColors.Panel,
                        shape = cardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MuvioColors.Line, cardShape),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        src.name,
                                        color = MuvioColors.Text,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (probe != null) {
                                        Surface(
                                            color = if (probe.ok) MuvioColors.OkSoft else MuvioColors.DangerSoft,
                                            shape = RoundedCornerShape(999.dp),
                                        ) {
                                            Text(
                                                text = probe.label,
                                                color = if (probe.ok) MuvioColors.Ok else MuvioColors.Danger,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    listOf(src.category, src.url).filter(String::isNotBlank).joinToString(" · "),
                                    color = MuvioColors.Subdued,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Switch(
                                checked = src.enabled,
                                onCheckedChange = { vm.toggleSource(src.url) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = MuvioColors.AccentInk,
                                    checkedTrackColor = MuvioColors.Accent,
                                    uncheckedThumbColor = MuvioColors.Muted,
                                    uncheckedTrackColor = MuvioColors.Elevated,
                                    uncheckedBorderColor = MuvioColors.LineStrong,
                                ),
                                modifier = Modifier.scale(0.84f),
                            )
                            IconButton(
                                onClick = { pendingDeleteSource = src },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "移除", tint = MuvioColors.Subdued, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        } else {
            if (state.repoLoading) {
                Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MuvioColors.Accent)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(state.repoPlugins, key = { it.id }) { entry ->
                        val pluginShape = RoundedCornerShape(14.dp)
                        Surface(
                            color = MuvioColors.Panel,
                            shape = pluginShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MuvioColors.Line, pluginShape),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text("${entry.name}  v${entry.version}", color = MuvioColors.Text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                    Text(entry.description, color = MuvioColors.Subdued, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Button(
                                    onClick = { vm.installPlugin(entry) },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (entry.installed) MuvioColors.Elevated else MuvioColors.Accent,
                                        contentColor = if (entry.installed) MuvioColors.Text else MuvioColors.AccentInk,
                                    ),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text(if (entry.installed) "重装" else "安装", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
private fun DownloadsTab(state: MuvioUiState, vm: MuvioViewModel) {
    LaunchedEffect(vm) {
        while (true) {
            vm.refreshDownloads()
            delay(1000)
        }
    }
    val activeCount = state.downloads.count { it.status == "下载中" || it.status == "排队中" }
    val doneCount = state.downloads.count { it.status == "已完成" }
    val totalSpeed = state.downloads
        .filter { it.status == "下载中" }
        .sumOf { it.speedBytesPerSec }
    val hasClearable = state.downloads.any {
        it.status !in setOf("下载中", "排队中", "已暂停", "等待网络")
    }
    var confirmClearFinished by remember { mutableStateOf(false) }
    var pendingRemoveDownload by remember { mutableStateOf<DownloadRecord?>(null) }

    if (confirmClearFinished) {
        MuvioConfirmDialog(
            title = "清空已完成记录",
            message = "将清理所有已完成与已失效的下载任务及对应的离线缓存文件。",
            confirmLabel = "确认清空",
            onConfirm = {
                confirmClearFinished = false
                vm.clearFinishedDownloads()
            },
            onDismiss = { confirmClearFinished = false },
        )
    }
    pendingRemoveDownload?.let { rec ->
        MuvioConfirmDialog(
            title = "移除下载任务",
            message = "确认移除「${rec.title}」吗？${if (rec.status == "已完成") "同时会释放本地离线缓存空间。" else ""}",
            confirmLabel = "移除",
            onConfirm = {
                pendingRemoveDownload = null
                vm.removeDownload(rec)
            },
            onDismiss = { pendingRemoveDownload = null },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "下载管理",
                        color = MuvioColors.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (totalSpeed > 0L) {
                        Surface(
                            color = MuvioColors.AccentSoft,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(
                                text = "↓ ${formatBytes(totalSpeed)}/s",
                                color = MuvioColors.Accent,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = if (state.downloads.isEmpty()) {
                        "支持离线缓存与直接播放"
                    } else {
                        "进行中 $activeCount · 已完成 $doneCount · 共 ${state.downloads.size} 条"
                    },
                    color = MuvioColors.Subdued,
                    fontSize = 12.sp,
                )
            }
            if (hasClearable) {
                TextButton(
                    onClick = { confirmClearFinished = true },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("清空已完成", color = MuvioColors.Muted, fontSize = 12.sp)
                }
            }
            IconButton(onClick = { vm.refreshDownloads() }) {
                Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = MuvioColors.Accent)
            }
        }
        if (state.downloads.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 28.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MuvioColors.AccentSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Download,
                            contentDescription = null,
                            tint = MuvioColors.Accent,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Text(
                        "暂无下载任务",
                        color = MuvioColors.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "在影片详情选集下载，或在播放器顶栏点下载即可离线保存",
                        color = MuvioColors.Subdued,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(state.downloads, key = { it.recordKey }) { rec ->
                    DownloadItemCard(
                        rec = rec,
                        vm = vm,
                        onRequestRemove = { pendingRemoveDownload = rec },
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadItemCard(
    rec: DownloadRecord,
    vm: MuvioViewModel,
    onRequestRemove: () -> Unit,
) {
    val isDone = rec.status == "已完成"
    val isDownloading = rec.status == "下载中"
    val isError = rec.status in setOf("失败", "文件不可用", "需重新下载")
    val cardShape = RoundedCornerShape(14.dp)
    val borderColor = when {
        isError -> MuvioColors.Danger.copy(alpha = 0.35f)
        isDownloading -> MuvioColors.Accent.copy(alpha = 0.30f)
        isDone -> MuvioColors.Ok.copy(alpha = 0.22f)
        else -> MuvioColors.Line
    }
    val badgeBg = when {
        isDone -> MuvioColors.OkSoft
        isError -> MuvioColors.DangerSoft
        isDownloading -> MuvioColors.AccentSoft
        else -> MuvioColors.Elevated
    }
    val badgeFg = when {
        isDone -> MuvioColors.Ok
        isError -> MuvioColors.Danger
        isDownloading -> MuvioColors.Accent
        else -> MuvioColors.Muted
    }
    val badgeLabel = when {
        isDownloading && rec.progress >= 0 -> "下载中 ${rec.progress}%"
        else -> rec.status
    }
    val barColor = when {
        isDone -> MuvioColors.Ok
        isError -> MuvioColors.Danger
        else -> MuvioColors.Accent
    }
    val barShape = RoundedCornerShape(999.dp)

    Surface(
        color = MuvioColors.Panel,
        shape = cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .border(1.dp, borderColor, cardShape)
            .then(if (rec.canPlay) Modifier.clickable { vm.playDownload(rec) } else Modifier),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(if (isDone) 8.dp else 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = rec.title,
                    color = MuvioColors.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    color = badgeBg,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = badgeLabel,
                        color = badgeFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }

            if (!isDone) {
                if (isDownloading && rec.progress < 0) {
                    LinearProgressIndicator(
                        color = MuvioColors.Accent,
                        trackColor = MuvioColors.Elevated,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(barShape),
                    )
                } else {
                    val fraction = rec.progress.coerceIn(0, 100) / 100f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(barShape)
                            .background(MuvioColors.Elevated),
                    ) {
                        if (fraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(fraction)
                                    .clip(barShape)
                                    .background(barColor),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = formatDownloadSize(rec),
                    color = if (isError) MuvioColors.Danger else MuvioColors.Muted,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isDownloading) {
                    val speedLabel = when {
                        rec.speedBytesPerSec > 0L -> "${formatBytes(rec.speedBytesPerSec)}/s"
                        rec.downloadedBytes > 0L -> "缓冲中…"
                        else -> ""
                    }
                    if (speedLabel.isNotEmpty()) {
                        Text(
                            text = speedLabel,
                            color = if (rec.speedBytesPerSec > 0L) MuvioColors.Accent else MuvioColors.Subdued,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (rec.speedBytesPerSec > 0L) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                } else if (!isDone && rec.progress in 1..99) {
                    Text(
                        text = "${rec.progress}%",
                        color = MuvioColors.Subdued,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (rec.canPlay) {
                    Button(
                        onClick = { vm.playDownload(rec) },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MuvioColors.Accent,
                            contentColor = MuvioColors.AccentInk,
                        ),
                        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text("播放", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (rec.url.startsWith("http://", ignoreCase = true) || rec.url.startsWith("https://", ignoreCase = true)) {
                        OutlinedButton(
                            onClick = { vm.openCastSheet(rec.title, rec.url) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MuvioColors.LineStrong),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = MuvioColors.Elevated),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Icon(Icons.Default.Cast, contentDescription = "投屏", tint = MuvioColors.Muted, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("投屏", color = MuvioColors.Text, fontSize = 12.sp)
                        }
                    }
                }
                if (rec.downloadKey.isNotBlank() && rec.status in setOf("下载中", "排队中")) {
                    OutlinedButton(
                        onClick = { vm.pauseDownload(rec) },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MuvioColors.LineStrong),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = MuvioColors.Elevated),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text("暂停", color = MuvioColors.Text, fontSize = 12.sp)
                    }
                }
                if (rec.status in setOf("已暂停", "失败", "需重新下载", "文件不可用") ||
                    (rec.downloadKey.isBlank() && rec.status == "等待网络")
                ) {
                    OutlinedButton(
                        onClick = { vm.resumeDownload(rec) },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MuvioColors.Accent.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = MuvioColors.AccentSoft),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text(
                            text = when {
                                rec.downloadKey.isBlank() -> "重新下载"
                                rec.status == "失败" -> "重试"
                                else -> "继续"
                            },
                            color = MuvioColors.Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onRequestRemove,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Text("移除", color = MuvioColors.Subdued, fontSize = 12.sp)
                }
            }
        }
    }
}

private fun formatDownloadSize(rec: DownloadRecord): String {
    if (rec.status == "已完成") {
        val size = if (rec.totalBytes > 0L) rec.totalBytes else rec.downloadedBytes
        return if (size > 0L) "${formatBytes(size)} · 离线可播" else "离线可播"
    }
    if (rec.totalBytes > 0L) {
        val prefix = if (rec.totalEstimated) "约 " else ""
        return "${formatBytes(rec.downloadedBytes)} / $prefix${formatBytes(rec.totalBytes)}"
    }
    if (rec.downloadedBytes > 0L) {
        return "已下载 ${formatBytes(rec.downloadedBytes)}"
    }
    return when (rec.status) {
        "排队中" -> "排队等待中…"
        "已暂停" -> "任务已暂停"
        "等待网络" -> "等待网络连接…"
        "下载中" -> "正在连接视频流…"
        "需重新下载" -> "旧版列表记录，需重新下载"
        "文件不可用" -> "本地文件不可用"
        else -> "下载失败，可点击重试"
    }
}

private fun formatBytes(bytes: Long): String {
    val n = bytes.coerceAtLeast(0L)
    return when {
        n < 1024L -> "$n B"
        n < 1024L * 1024L -> "%.1f KB".format(n / 1024.0)
        n < 1024L * 1024L * 1024L -> "%.1f MB".format(n / (1024.0 * 1024.0))
        else -> "%.2f GB".format(n / (1024.0 * 1024.0 * 1024.0))
    }
}

@Composable
private fun textFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MuvioColors.Accent,
    unfocusedBorderColor = MuvioColors.LineStrong,
    focusedContainerColor = MuvioColors.Panel,
    unfocusedContainerColor = MuvioColors.Panel,
    focusedTextColor = MuvioColors.Text,
    unfocusedTextColor = MuvioColors.Text,
    cursorColor = MuvioColors.Accent,
)

@Composable
private fun FavoritePosterCard(
    fav: FavoriteRecord,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    val cardShape = RoundedCornerShape(12.dp)
    Surface(
        color = MuvioColors.Panel,
        shape = cardShape,
        modifier = Modifier
            .width(106.dp)
            .border(1.dp, MuvioColors.Line, cardShape)
            .clickable(onClick = onOpen),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .background(MuvioColors.Elevated),
            ) {
                if (fav.poster.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(fav.poster)
                            .crossfade(220)
                            .build(),
                        contentDescription = fav.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = null,
                            tint = MuvioColors.Accent.copy(alpha = 0.55f),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color(0x99090A0E))
                        .clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "取消收藏",
                        tint = MuvioColors.Text,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = fav.title,
                    color = MuvioColors.Text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = fav.code.ifBlank { fav.note.ifBlank { fav.source.name } },
                    color = MuvioColors.Subdued,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CastActionSheet(state: MuvioUiState, vm: MuvioViewModel) {
    val target = state.castTarget ?: return
    val context = LocalContext.current
    val (title, url) = target

    ModalBottomSheet(
        onDismissRequest = { vm.closeCastSheet() },
        containerColor = MuvioColors.Panel,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Default.Cast, contentDescription = null, tint = MuvioColors.Accent)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("DLNA 投屏与外部播放", color = MuvioColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(title, color = MuvioColors.Subdued, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(
                        onClick = { vm.scanDlnaDevices() },
                        enabled = !state.dlnaScanning,
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "重新扫描", tint = MuvioColors.Accent)
                    }
                }

                Surface(
                    color = MuvioColors.Canvas,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.dlnaScanning) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MuvioColors.Accent)
                        }
                        Text(
                            text = state.dlnaFeedback.ifBlank { "点击右上角刷新扫描局域网电视/盒子" },
                            color = MuvioColors.Muted,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (state.dlnaDevices.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.dlnaDevices.forEach { dev ->
                            val devShape = RoundedCornerShape(12.dp)
                            Surface(
                                color = MuvioColors.Elevated,
                                shape = devShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, MuvioColors.Line, devShape),
                                onClick = { vm.castToDlna(dev) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(Icons.Default.Cast, contentDescription = null, tint = MuvioColors.Accent, modifier = Modifier.size(20.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(dev.name, color = MuvioColors.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(dev.location, color = MuvioColors.Subdued, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text("投屏", color = MuvioColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MuvioColors.Line)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val mime = if (url.lowercase().contains(".m3u8")) "application/x-mpegURL" else "video/*"
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(Uri.parse(url), mime)
                                putExtra("title", title)
                            }
                            val ok = runCatching {
                                context.startActivity(Intent.createChooser(intent, "选择外部播放器"))
                            }.isSuccess
                            if (!ok) vm.showToast("未找到可用的外部播放器应用")
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = null, tint = MuvioColors.Text, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("外部播放器", color = MuvioColors.Text, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Vesper Stream URL", url))
                            vm.showToast("已复制视频流直链")
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, tint = MuvioColors.Accent, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("复制直链", color = MuvioColors.Accent, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            FloatingToastOverlay(
                visible = state.toast.isNotBlank(),
                message = state.toast,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun FloatingToastOverlay(
    visible: Boolean,
    message: String,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        MuvioToastPill(message = message)
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
