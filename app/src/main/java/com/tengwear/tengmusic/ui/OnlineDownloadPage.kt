package com.tengwear.tengmusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Text
import com.tengwear.tengmusic.AppTheme
import com.tengwear.tengmusic.DownloadQuality
import com.tengwear.tengmusic.MusicSource
import com.tengwear.tengmusic.OnlineMusicApi
import com.tengwear.tengmusic.OnlineSong
import com.tengwear.tengmusic.PlayerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 在线歌曲下载页（v1.82）：
 * - 覆盖在在线搜索页之上
 * - 显示歌曲封面 / 歌名 / 歌手
 * - 异步检测是否有歌词并展示
 * - 列出 标准 128K / 高品 320K / 无损 FLAC 三档，并发探测音源是否提供（检测中/可用/不可用）
 * - 选中可用音质后「开始下载」，走 vm.downloadOnlineSong(song, source, quality)
 */
@Composable
internal fun OnlineDownloadPage(
    vm: PlayerViewModel,
    song: OnlineSong,
    source: MusicSource,
    onDismiss: () -> Unit,
) {
    val accent = Color(AppTheme.accent.collectAsState().value)
    var selected by remember(song.id) { mutableStateOf(DownloadQuality.HIGH) }
    // null = 检测中；true/false = 探测结果
    var qualityAvail by remember(song.id) { mutableStateOf<Map<DownloadQuality, Boolean?>>(emptyMap()) }
    var lyricAvail by remember(song.id) { mutableStateOf<Boolean?>(null) }
    var started by remember(song.id) { mutableStateOf(false) }

    LaunchedEffect(song.id, source.baseUrl) {
        // 歌词检测（只用于页面展示，实际下载时会再拉取并保存）
        launch(Dispatchers.IO) {
            val has = runCatching {
                !OnlineMusicApi.fetchLyricsText(song, source.isLxScript, source.baseUrl).isNullOrBlank()
            }.getOrDefault(false)
            withContext(Dispatchers.Main) { lyricAvail = has }
        }
        // 三档音质并发探测，逐项回填
        DownloadQuality.values().forEach { q ->
            launch(Dispatchers.IO) {
                val ok = OnlineMusicApi.probeQuality(song, source.isLxScript, source.baseUrl, q)
                withContext(Dispatchers.Main) {
                    qualityAvail = qualityAvail + (q to ok)
                }
            }
        }
    }

    // 全部探测完成后：当前选中的音质不可用则自动切到优先可用档（高品 > 标准 > 无损）
    LaunchedEffect(qualityAvail) {
        val allDone = DownloadQuality.values().all { qualityAvail.containsKey(it) }
        if (allDone && qualityAvail[selected] == false) {
            val fallback = listOf(DownloadQuality.HIGH, DownloadQuality.STANDARD, DownloadQuality.LOSSLESS)
                .firstOrNull { qualityAvail[it] == true }
            if (fallback != null) selected = fallback
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF06070A))
            // 拦截空白处点击，避免穿透到下面的搜索结果卡片
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 顶部：标题 + 取消
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("下载", fontSize = 12.sp, color = Color.White)
                Text(
                    "取消",
                    fontSize = 10.sp,
                    color = Color(0xAAFFFFFF),
                    modifier = Modifier
                        .clickable { onDismiss() }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }

            Spacer(Modifier.size(4.dp))

            // 歌曲信息：封面 + 歌名/歌手
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OnlineCoverThumb(url = song.coverUrl, size = 36.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        song.title,
                        fontSize = 10.sp,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = listOf(song.artist, song.album)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    Text(
                        if (sub.isBlank()) song.durationText else sub,
                        fontSize = 8.sp,
                        color = Color(0xAAFFFFFF),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.size(5.dp))

            // 歌词状态
            val lyricText = when (lyricAvail) {
                null -> "歌词：检测中…"
                true -> "歌词：有歌词（下载时一并保存）"
                false -> "歌词：暂无歌词（仅下载音频）"
            }
            val lyricColor = when (lyricAvail) {
                true -> accent
                false -> Color(0x99FFFFFF)
                null -> Color(0x99FFFFFF)
            }
            Text(
                text = lyricText,
                fontSize = 8.sp,
                color = lyricColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0x1FFFFFFF), RoundedCornerShape(percent = 50))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            )

            Spacer(Modifier.size(5.dp))

            // 音质选项
            DownloadQuality.values().forEach { q ->
                val avail = qualityAvail[q]
                val enabled = avail != false
                val isSel = selected == q
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .background(
                            if (isSel && enabled) AppTheme.withAlpha(AppTheme.accent.value, 0x33)
                            else Color(0xFF14161B),
                            RoundedCornerShape(percent = 50),
                        )
                        .clickable(enabled = enabled) { selected = q }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (isSel && enabled) "✓" else "○",
                        fontSize = 9.sp,
                        color = if (enabled) accent else Color(0x55FFFFFF),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${q.label} · ${q.detail}",
                        fontSize = 9.sp,
                        color = if (enabled) Color.White else Color(0x55FFFFFF),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        when (avail) {
                            null -> "检测中…"
                            true -> "可用"
                            false -> "不可用"
                        },
                        fontSize = 7.sp,
                        color = when (avail) {
                            true -> accent
                            false -> Color(0x66FFFFFF)
                            null -> Color(0x88FFFFFF)
                        },
                    )
                }
            }

            Spacer(Modifier.size(6.dp))

            val canStart = qualityAvail[selected] == true && !started
            Text(
                text = if (started) "已开始下载…" else "开始下载",
                fontSize = 10.sp,
                color = if (canStart) Color.White else Color(0x77FFFFFF),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .background(
                        if (canStart) accent else Color(0x22FFFFFF),
                        RoundedCornerShape(percent = 50),
                    )
                    .clickable(enabled = canStart) {
                        started = true
                        vm.downloadOnlineSong(song, source, selected)
                        onDismiss()
                    }
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
    }
}
