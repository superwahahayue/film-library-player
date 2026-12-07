package com.muvio.player.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.muvio.player.model.DownloadRecord
import com.muvio.player.model.FilmGroup
import com.muvio.player.model.SearchMode
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MuvioApp(vm: MuvioViewModel) {
    val state by vm.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var tab by remember { mutableIntStateOf(0) }
    var showLinkDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.toast) {
        if (state.toast.isNotBlank()) {
            snackbar.showSnackbar(state.toast)
            vm.clearToast()
        }
    }

    val activePlaying = state.playing
    if (activePlaying != null) {
        PlayerScreen(
            media = activePlaying,
            onClose = { pos, dur -> vm.closePlayer(pos, dur) },
            onDownload = { title, url, ref -> vm.enqueueDownload(title, url, ref) },
        )
        return
    }

    Scaffold(
        containerColor = MuvioColors.Canvas,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MuvioColors.Canvas),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MuvioYMark(modifier = Modifier.size(26.dp))
                        Text("幕影", color = MuvioColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        Text("Muvio", color = MuvioColors.Subdued, fontSize = 12.sp)
                    }
                },
                actions = {
                    IconButton(onClick = { showLinkDialog = true }) {
                        Icon(Icons.Default.Link, contentDescription = "播放链接", tint = MuvioColors.Muted)
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MuvioColors.Rail) {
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
                    label = { Text("片库") },
                    colors = navColors,
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.Layers, contentDescription = "片源") },
                    label = { Text("片源") },
                    colors = navColors,
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = {
                        tab = 2
                        vm.refreshDownloads()
                    },
                    icon = { Icon(Icons.Default.Download, contentDescription = "下载") },
                    label = { Text("下载") },
                    colors = navColors,
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (tab) {
                0 -> SearchTab(state, vm)
                1 -> SourcesTab(state, vm)
                else -> DownloadsTab(state, vm)
            }
        }
    }

    if (state.selectedGroup != null && state.selectedFilm != null) {
        FilmDetailSheet(state = state, vm = vm)
    }

    if (showLinkDialog) {
        var urlText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showLinkDialog = false },
            containerColor = MuvioColors.Panel,
            title = { Text("播放视频链接", color = MuvioColors.Text) },
            text = {
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    placeholder = { Text("粘贴 HTTP(S) MP4 或 .m3u8 地址", color = MuvioColors.Subdued) },
                    singleLine = true,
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
                    colors = ButtonDefaults.buttonColors(containerColor = MuvioColors.Accent, contentColor = MuvioColors.AccentInk),
                ) { Text("播放") }
            },
            dismissButton = {
                TextButton(onClick = { showLinkDialog = false }) { Text("取消", color = MuvioColors.Muted) }
            },
        )
    }
}

@Composable
private fun MuvioYMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.21f
        val lTop = Offset(w * 0.18f, h * 0.16f)
        val rTop = Offset(w * 0.82f, h * 0.16f)
        val fork = Offset(w * 0.50f, h * 0.54f)
        val bot = Offset(w * 0.50f, h * 0.88f)
        val backBrush = Brush.linearGradient(
            colors = listOf(Color(0xFFFFC792), Color(0xFFF48A56), Color(0xFFD65640)),
            start = rTop,
            end = bot,
        )
        drawLine(backBrush, rTop, fork, strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(backBrush, fork, bot, strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(Color(0x66240C0A), Offset(w * 0.44f, h * 0.48f), Offset(w * 0.53f, h * 0.57f), strokeWidth = stroke * 1.15f, cap = StrokeCap.Round)
        val frontBrush = Brush.linearGradient(
            colors = listOf(Color(0xFFFFF5E4), Color(0xFFFFD19F), Color(0xFFF59A58)),
            start = lTop,
            end = fork,
        )
        drawLine(frontBrush, lTop, fork, strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
private fun SearchTab(state: MuvioUiState, vm: MuvioViewModel) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = { vm.setQuery(it) },
                placeholder = { Text("搜索片名或番号（如 ABC-123）", color = MuvioColors.Subdued, fontSize = 13.sp) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = textFieldColors(),
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { vm.clearSearch() }) {
                            Icon(Icons.Default.Close, contentDescription = "清空", tint = MuvioColors.Muted)
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.runSearch() }),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { vm.runSearch() },
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MuvioColors.Accent, contentColor = MuvioColors.AccentInk),
            ) {
                Text("搜索", fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SearchMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.searchMode == mode,
                    onClick = { vm.setSearchMode(mode) },
                    label = { Text(mode.label, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MuvioColors.AccentSoft,
                        selectedLabelColor = MuvioColors.Accent,
                        containerColor = MuvioColors.Panel,
                        labelColor = MuvioColors.Muted,
                    ),
                )
            }
            Spacer(Modifier.weight(1f))
            if (state.searching || state.searched) {
                TextButton(onClick = { vm.clearSearch() }) {
                    Text(if (state.searching) "停止" else "清空", color = MuvioColors.Muted, fontSize = 12.sp)
                }
            }
        }

        if (state.searching) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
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
                text = "${state.results.size} 部结果" + if (state.searchErrors > 0) " · ${state.searchErrors} 个源连接失败" else "",
                color = MuvioColors.Subdued,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
        ) {
            if (!state.searched && state.history.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("最近观看", color = MuvioColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { vm.clearHistory() }) {
                            Text("清空", color = MuvioColors.Subdued, fontSize = 12.sp)
                        }
                    }
                }
                items(state.history, key = { it.key }) { rec ->
                    Surface(
                        color = MuvioColors.Panel,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { vm.playHistory(rec) },
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (rec.poster.isNotBlank()) {
                                AsyncImage(
                                    model = rec.poster,
                                    contentDescription = rec.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 44.dp, height = 60.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rec.title, color = MuvioColors.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (rec.positionMs > 0L) {
                                    Text("续播 ${formatMs(rec.positionMs)}", color = MuvioColors.Accent, fontSize = 11.sp)
                                }
                            }
                            Icon(Icons.Default.PlayArrow, contentDescription = "播放", tint = MuvioColors.Accent)
                        }
                    }
                }
            } else {
                items(state.results, key = { it.key }) { group ->
                    FilmResultCard(group = group, onClick = { vm.selectGroup(group) })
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
            if (group.poster.isNotBlank()) {
                AsyncImage(
                    model = group.poster,
                    contentDescription = film.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 50.dp, height = 68.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MuvioColors.Elevated),
                )
            }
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

    ModalBottomSheet(
        onDismissRequest = { vm.closeDetail() },
        containerColor = MuvioColors.Panel,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val poster = film.poster.ifBlank { group.poster }
                if (poster.isNotBlank()) {
                    AsyncImage(
                        model = poster,
                        contentDescription = film.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(width = 96.dp, height = 132.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(film.title, color = MuvioColors.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 3)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(film.code, film.year, film.category, film.note).filter(String::isNotBlank).forEach { tag ->
                            Surface(color = MuvioColors.Elevated, shape = RoundedCornerShape(8.dp)) {
                                Text(tag, color = MuvioColors.Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                            }
                        }
                    }
                    if (film.description.isNotBlank()) {
                        Text(film.description, color = MuvioColors.Muted, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (group.items.size > 1) {
                Text("切换片源", color = MuvioColors.Subdued, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.items.forEachIndexed { idx, item ->
                        FilterChip(
                            selected = state.selectedSourceIdx == idx,
                            onClick = { vm.selectSourceInDetail(idx) },
                            label = { Text(item.source.name, fontSize = 12.sp) },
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
                            FilterChip(
                                selected = state.selectedLineIdx == idx,
                                onClick = { vm.selectLineInDetail(idx) },
                                label = { Text(line.name, fontSize = 12.sp) },
                            )
                        }
                    }
                }
                val lineIdx = state.selectedLineIdx.coerceIn(0, film.lines.lastIndex)
                val episodes = film.lines[lineIdx].episodes
                var selectedEpIdx by remember(film.id, state.selectedSourceIdx, lineIdx) { mutableIntStateOf(0) }
                var batchMode by remember(film.id, state.selectedSourceIdx, lineIdx) { mutableStateOf(false) }
                var batchSelected by remember(film.id, state.selectedSourceIdx, lineIdx) { mutableStateOf(setOf<Int>()) }
                val safeEpIdx = selectedEpIdx.coerceIn(0, (episodes.size - 1).coerceAtLeast(0))
                val currentEp = episodes.getOrNull(safeEpIdx)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (batchMode) "勾选要下载的剧集（已选 ${batchSelected.size} / ${episodes.size} 集）"
                        else if (episodes.size > 1) "剧集（点击选中后可播放或下载）" else "剧集",
                        color = if (batchMode) MuvioColors.Accent else MuvioColors.Subdued,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (episodes.size > 1) {
                        if (batchMode) {
                            TextButton(onClick = {
                                batchSelected = if (batchSelected.size == episodes.size) emptySet()
                                else episodes.indices.toSet()
                            }) {
                                Text(if (batchSelected.size == episodes.size) "清空" else "全选", color = MuvioColors.Accent, fontSize = 12.sp)
                            }
                        } else {
                            TextButton(onClick = {
                                batchMode = true
                                batchSelected = setOf(safeEpIdx)
                            }) {
                                Text("多选下载", color = MuvioColors.Muted, fontSize = 12.sp)
                            }
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    episodes.forEachIndexed { epIdx, ep ->
                        val isBatchChecked = batchMode && epIdx in batchSelected
                        val isSelected = if (batchMode) isBatchChecked else (epIdx == safeEpIdx)
                        Surface(
                            color = if (isSelected) MuvioColors.AccentSoft else MuvioColors.Elevated,
                            shape = RoundedCornerShape(10.dp),
                            modifier = if (isSelected) Modifier.border(1.dp, MuvioColors.Accent, RoundedCornerShape(10.dp)) else Modifier,
                            onClick = {
                                if (batchMode) {
                                    batchSelected = if (epIdx in batchSelected) batchSelected - epIdx else batchSelected + epIdx
                                } else {
                                    selectedEpIdx = epIdx
                                }
                            },
                        ) {
                            Text(
                                text = (if (isBatchChecked) "✓ " else "") + ep.name,
                                color = if (isSelected) MuvioColors.Accent else MuvioColors.Text,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                if (batchMode) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                batchSelected.sorted().forEach { idx ->
                                    val ep = episodes.getOrNull(idx) ?: return@forEach
                                    val dlTitle = if (episodes.size <= 1) film.title else "${film.title} - ${ep.name}"
                                    vm.enqueueDownload(dlTitle, ep.url, film.streamReferers[ep.url] ?: film.pageUrl)
                                }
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
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { vm.playEpisode(film, lineIdx, safeEpIdx) },
                            colors = ButtonDefaults.buttonColors(containerColor = MuvioColors.Accent, contentColor = MuvioColors.AccentInk),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (episodes.size > 1 && currentEp != null) "播放 ${currentEp.name}" else "立即播放",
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
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, tint = MuvioColors.Text)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (episodes.size > 1 && currentEp != null) "下载 ${currentEp.name}" else "下载",
                                color = MuvioColors.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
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
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SourcesTab(state: MuvioUiState, vm: MuvioViewModel) {
    var input by remember { mutableStateOf("") }
    var subTab by remember { mutableIntStateOf(0) } // 0=已添加片源, 1=官方插件仓库

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = subTab == 0,
                onClick = { subTab = 0 },
                label = { Text("已添加片源 (${state.sources.size})") },
            )
            FilterChip(
                selected = subTab == 1,
                onClick = {
                    subTab = 1
                    if (state.repoPlugins.isEmpty()) vm.syncOfficialRepo()
                },
                label = { Text("插件仓库") },
            )
            Spacer(Modifier.weight(1f))
            if (subTab == 1) {
                IconButton(onClick = { vm.syncOfficialRepo() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新仓库", tint = MuvioColors.Accent)
                }
            }
        }

        if (subTab == 0) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("粘贴 MacCMS 地址或 JSON 清单", color = MuvioColors.Subdued, fontSize = 12.sp) },
                    singleLine = true,
                    colors = textFieldColors(),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        vm.addSourceInput(input)
                        input = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MuvioColors.Accent, contentColor = MuvioColors.AccentInk),
                ) {
                    Icon(Icons.Default.Add, contentDescription = "添加")
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(state.sources, key = { it.url }) { src ->
                    Surface(color = MuvioColors.Panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(src.name, color = MuvioColors.Text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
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
                                colors = SwitchDefaults.colors(checkedThumbColor = MuvioColors.AccentInk, checkedTrackColor = MuvioColors.Accent),
                            )
                            IconButton(onClick = { vm.removeSource(src.url) }) {
                                Icon(Icons.Default.Delete, contentDescription = "移除", tint = MuvioColors.Subdued)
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
                        Surface(color = MuvioColors.Panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("${entry.name}  v${entry.version}", color = MuvioColors.Text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                    Text(entry.description, color = MuvioColors.Subdued, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Button(
                                    onClick = { vm.installPlugin(entry) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (entry.installed) MuvioColors.Elevated else MuvioColors.Accent,
                                        contentColor = if (entry.installed) MuvioColors.Text else MuvioColors.AccentInk,
                                    ),
                                ) {
                                    Text(if (entry.installed) "重装" else "安装", fontSize = 12.sp)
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
                    onClick = { vm.clearFinishedDownloads() },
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
                    DownloadItemCard(rec = rec, vm = vm)
                }
            }
        }
    }
}

@Composable
private fun DownloadItemCard(rec: DownloadRecord, vm: MuvioViewModel) {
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
            .border(1.dp, borderColor, cardShape),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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

            if (isDownloading && rec.progress < 0) {
                LinearProgressIndicator(
                    color = MuvioColors.Accent,
                    trackColor = MuvioColors.Elevated,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(barShape),
                )
            } else {
                val fraction = if (isDone) 1f else (rec.progress.coerceIn(0, 100) / 100f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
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
                        shape = RoundedCornerShape(9.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MuvioColors.Accent,
                            contentColor = MuvioColors.AccentInk,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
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
                }
                if (rec.downloadKey.isNotBlank() && rec.status in setOf("下载中", "排队中")) {
                    OutlinedButton(
                        onClick = { vm.pauseDownload(rec) },
                        shape = RoundedCornerShape(9.dp),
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
                        shape = RoundedCornerShape(9.dp),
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
                    onClick = { vm.removeDownload(rec) },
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
        return if (size > 0L) "已下载 ${formatBytes(size)}" else "已保存到离线缓存"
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

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
