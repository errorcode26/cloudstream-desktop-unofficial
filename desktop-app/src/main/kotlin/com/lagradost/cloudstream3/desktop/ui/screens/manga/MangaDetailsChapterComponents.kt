package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.downloader.MangaChapterDownloadStatus
import com.lagradost.cloudstream3.desktop.downloader.MangaChapterDownloadTask
import com.lagradost.cloudstream3.desktop.ui.components.AppDropdownMenu
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.mihon.ipc.MihonChapterDto
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val markdownLinkRegex = Regex("\\[([^\\]]+)]\\([^)]+\\)")
private val trackerBlockRegex = Regex("(?is)\\bTrackers?\\s*\\(?s?\\)?\\s*:\\s*(.+)$")

internal data class ChapterItemActions(
    val onMarkRead: (Boolean) -> Unit,
    val onMarkPreviousRead: () -> Unit,
    val onDownload: () -> Unit,
    val onPauseDownload: () -> Unit,
    val onResumeDownload: () -> Unit,
    val onDeleteDownload: () -> Unit,
)

@Composable
internal fun StatusBadge(status: Int) {
    val theme = LocalDesktopTheme.current
    val (label, dotColor) = when (status) {
        1 -> "Ongoing" to Color(0xFF22C55E)
        2 -> "Completed" to Color(0xFF38BDF8)
        3 -> "Licensed" to Color(0xFFA855F7)
        4 -> "Publishing Finished" to Color(0xFF38BDF8)
        5 -> "Cancelled" to Color(0xFFEF4444)
        6 -> "On Hiatus" to Color(0xFFF59E0B)
        else -> "Unknown" to theme.TextMuted
    }
    DesktopBadgePill(
        text = label,
        containerColor = theme.SurfaceElevated.copy(alpha = 0.85f),
        contentColor = theme.TextPrimary,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)),
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        itemSpacing = 5.dp,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        },
    )
}

@Composable
internal fun ChapterViewModeToggle(
    activeMode: MangaChapterViewMode,
    onSelectMode: (MangaChapterViewMode) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = theme.SurfaceElevated.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
        modifier = Modifier.height(36.dp),
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewModeChip(
                icon = Icons.Default.GridView,
                label = "Cards",
                selected = activeMode == MangaChapterViewMode.CARDS,
                onClick = { onSelectMode(MangaChapterViewMode.CARDS) },
            )
            ViewModeChip(
                icon = Icons.Default.Apps,
                label = "Compact",
                selected = activeMode == MangaChapterViewMode.COMPACT,
                onClick = { onSelectMode(MangaChapterViewMode.COMPACT) },
            )
            ViewModeChip(
                icon = Icons.AutoMirrored.Filled.ViewList,
                label = "List",
                selected = activeMode == MangaChapterViewMode.LIST,
                onClick = { onSelectMode(MangaChapterViewMode.LIST) },
            )
        }
    }
}

@Composable
private fun ViewModeChip(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.20f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) else null,
        modifier = Modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(7.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.primary else theme.TextMuted,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else theme.TextMuted,
            )
        }
    }
}

@Composable
private fun ChapterActionMenuButton(
    isRead: Boolean,
    downloadTask: MangaChapterDownloadTask?,
    visible: Boolean,
    actions: ChapterItemActions,
) {
    var expanded by remember { mutableStateOf(false) }
    val theme = LocalDesktopTheme.current
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier
                .size(22.dp)
                .alpha(if (visible || expanded) 1f else 0f),
        ) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = "Chapter options",
                tint = theme.TextMuted,
                modifier = Modifier.size(14.dp),
            )
        }
        AppDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(if (isRead) "Mark as Unread" else "Mark as Read", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp)) },
                onClick = {
                    expanded = false
                    actions.onMarkRead(!isRead)
                },
            )
            DropdownMenuItem(
                text = { Text("Mark Previous as Read", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Default.DoneAll, contentDescription = null, modifier = Modifier.size(15.dp)) },
                onClick = {
                    expanded = false
                    actions.onMarkPreviousRead()
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            when (downloadTask?.status) {
                MangaChapterDownloadStatus.DOWNLOADING,
                MangaChapterDownloadStatus.QUEUED,
                -> {
                    DropdownMenuItem(
                        text = { Text("Pause Download", fontSize = 12.sp) },
                        leadingIcon = { Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        onClick = {
                            expanded = false
                            actions.onPauseDownload()
                        },
                    )
                }
                MangaChapterDownloadStatus.PAUSED,
                MangaChapterDownloadStatus.FAILED,
                -> {
                    DropdownMenuItem(
                        text = { Text("Resume Download", fontSize = 12.sp) },
                        leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        onClick = {
                            expanded = false
                            actions.onResumeDownload()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Remove Partial Download", fontSize = 12.sp, color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(15.dp)) },
                        onClick = {
                            expanded = false
                            actions.onDeleteDownload()
                        },
                    )
                }
                MangaChapterDownloadStatus.COMPLETED -> {
                    DropdownMenuItem(
                        text = { Text("Delete Offline Chapter", fontSize = 12.sp, color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(15.dp)) },
                        onClick = {
                            expanded = false
                            actions.onDeleteDownload()
                        },
                    )
                }
                null -> {
                    DropdownMenuItem(
                        text = { Text("Download Offline", fontSize = 12.sp) },
                        leadingIcon = { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        onClick = {
                            expanded = false
                            actions.onDownload()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ChapterDownloadStatusControl(
    downloadTask: MangaChapterDownloadTask?,
    alwaysShowDownloadIcon: Boolean,
    actions: ChapterItemActions,
) {
    val theme = LocalDesktopTheme.current
    when (downloadTask?.status) {
        MangaChapterDownloadStatus.COMPLETED -> {
            IconButton(
                onClick = actions.onDeleteDownload,
                modifier = Modifier.size(22.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.DownloadDone,
                    contentDescription = "Downloaded offline",
                    tint = Color(0xFF10B981),
                    modifier = Modifier.size(15.dp),
                )
            }
        }
        MangaChapterDownloadStatus.DOWNLOADING -> {
            IconButton(
                onClick = actions.onPauseDownload,
                modifier = Modifier.size(22.dp),
            ) {
                if (downloadTask.totalPages > 0) {
                    CircularProgressIndicator(
                        progress = { downloadTask.progressFraction },
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(15.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(15.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        MangaChapterDownloadStatus.QUEUED -> {
            IconButton(
                onClick = actions.onPauseDownload,
                modifier = Modifier.size(22.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.HourglassTop,
                    contentDescription = "Queued for download",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        MangaChapterDownloadStatus.PAUSED,
        MangaChapterDownloadStatus.FAILED,
        -> {
            IconButton(
                onClick = actions.onResumeDownload,
                modifier = Modifier.size(22.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Retry or resume download",
                    tint = if (downloadTask.status == MangaChapterDownloadStatus.FAILED) MaterialTheme.colorScheme.error else theme.TextMuted,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
        null -> {
            IconButton(
                onClick = actions.onDownload,
                modifier = Modifier
                    .size(22.dp)
                    .alpha(if (alwaysShowDownloadIcon) 1f else 0f),
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = "Download chapter",
                    tint = theme.TextMuted,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
internal fun MangaChapterGridCard(
    chapter: MihonChapterDto,
    chapterProgress: MangaChapterProgress?,
    isHighlighted: Boolean,
    isRead: Boolean,
    downloadTask: MangaChapterDownloadTask?,
    actions: ChapterItemActions,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = RoundedCornerShape(12.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val metaLine = buildChapterMetaLine(chapter)

    Surface(
        shape = shape,
        color = when {
            isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            isHovered -> theme.SurfaceElevated.copy(alpha = 0.90f)
            isRead -> theme.SurfaceElevated.copy(alpha = 0.34f)
            else -> theme.SurfaceElevated.copy(alpha = 0.60f)
        },
        border = BorderStroke(
            width = if (isHighlighted) 1.3.dp else 1.dp,
            color = when {
                isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                isRead -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.10f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f)
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = shape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isRead) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Read",
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = chapter.name,
                        fontSize = 13.sp,
                        fontWeight = if (isHighlighted) FontWeight.Bold else FontWeight.SemiBold,
                        color = when {
                            isHighlighted -> MaterialTheme.colorScheme.primary
                            isRead -> theme.TextMuted
                            else -> theme.TextPrimary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChapterDownloadStatusControl(
                        downloadTask = downloadTask,
                        alwaysShowDownloadIcon = isHovered,
                        actions = actions,
                    )
                    ChapterActionMenuButton(
                        isRead = isRead,
                        downloadTask = downloadTask,
                        visible = isHovered,
                        actions = actions,
                    )
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Read chapter",
                        tint = if (isHighlighted || isHovered) MaterialTheme.colorScheme.primary else theme.TextMuted.copy(alpha = 0.75f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val dlSub = when (downloadTask?.status) {
                    MangaChapterDownloadStatus.DOWNLOADING ->
                        if (downloadTask.totalPages > 0) "Downloading ${downloadTask.downloadedPages}/${downloadTask.totalPages}" else "Downloading..."
                    MangaChapterDownloadStatus.QUEUED -> "Queued"
                    MangaChapterDownloadStatus.COMPLETED -> "Offline"
                    else -> null
                }
                val secondaryText = when {
                    dlSub != null && downloadTask?.status == MangaChapterDownloadStatus.DOWNLOADING -> dlSub
                    chapterProgress != null && chapterProgress.totalPages > 0 ->
                        "Page ${chapterProgress.pageIndex + 1}/${chapterProgress.totalPages}" + (if (dlSub != null) " • $dlSub" else "")
                    metaLine.isNotBlank() -> metaLine + (if (dlSub != null) " • $dlSub" else "")
                    isRead -> "Completed" + (if (dlSub != null) " • $dlSub" else "")
                    else -> dlSub ?: "Unread"
                }
                Text(
                    text = secondaryText,
                    fontSize = 11.sp,
                    color = if (isHighlighted || (chapterProgress != null && !isRead)) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        theme.TextMuted.copy(alpha = if (isRead) 0.65f else 0.85f)
                    },
                    fontWeight = if (isHighlighted || (chapterProgress != null && !isRead)) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            if (chapterProgress != null && chapterProgress.totalPages > 0) {
                val fraction = ((chapterProgress.pageIndex + 1).toFloat() / chapterProgress.totalPages.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                )
            }
        }
    }
}

@Composable
internal fun MangaChapterCompactTile(
    chapter: MihonChapterDto,
    isHighlighted: Boolean,
    isRead: Boolean,
    downloadTask: MangaChapterDownloadTask?,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = RoundedCornerShape(10.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val dateLabel = if (chapter.dateUpload > 0L) formatUploadDate(chapter.dateUpload) else ""

    Surface(
        shape = shape,
        color = when {
            isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
            isHovered -> theme.SurfaceElevated.copy(alpha = 0.90f)
            isRead -> theme.SurfaceElevated.copy(alpha = 0.34f)
            else -> theme.SurfaceElevated.copy(alpha = 0.56f)
        },
        border = BorderStroke(
            1.dp,
            when {
                isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.60f)
                isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f)
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = shape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isRead) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Read",
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
                        modifier = Modifier.size(12.dp),
                    )
                }
                Text(
                    text = chapter.name,
                    fontSize = 12.sp,
                    fontWeight = if (isHighlighted) FontWeight.Bold else FontWeight.SemiBold,
                    color = when {
                        isHighlighted -> MaterialTheme.colorScheme.primary
                        isRead -> theme.TextMuted
                        else -> theme.TextPrimary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (downloadTask?.status == MangaChapterDownloadStatus.COMPLETED) {
                    Icon(
                        imageVector = Icons.Default.DownloadDone,
                        contentDescription = "Offline",
                        tint = Color(0xFF10B981),
                        modifier = Modifier.size(12.dp),
                    )
                } else if (downloadTask?.status == MangaChapterDownloadStatus.DOWNLOADING) {
                    CircularProgressIndicator(
                        strokeWidth = 1.6.dp,
                        modifier = Modifier.size(11.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (dateLabel.isNotBlank()) {
                Text(
                    text = dateLabel,
                    fontSize = 10.sp,
                    color = theme.TextMuted.copy(alpha = if (isRead) 0.65f else 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun MangaChapterListRow(
    chapter: MihonChapterDto,
    chapterProgress: MangaChapterProgress?,
    isHighlighted: Boolean,
    isRead: Boolean,
    downloadTask: MangaChapterDownloadTask?,
    actions: ChapterItemActions,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = RoundedCornerShape(10.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val metaLine = buildChapterMetaLine(chapter)

    Surface(
        shape = shape,
        color = when {
            isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
            isHovered -> theme.SurfaceElevated.copy(alpha = 0.84f)
            isRead -> theme.SurfaceElevated.copy(alpha = 0.34f)
            else -> theme.SurfaceElevated.copy(alpha = 0.56f)
        },
        border = BorderStroke(
            1.dp,
            when {
                isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.48f)
                isHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.34f)
                else -> Color.Transparent
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = shape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isRead) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Read",
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
                        modifier = Modifier.size(15.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = chapter.name,
                        fontSize = 13.sp,
                        fontWeight = if (isHighlighted) FontWeight.Bold else FontWeight.Medium,
                        color = when {
                            isHighlighted -> MaterialTheme.colorScheme.primary
                            isRead -> theme.TextMuted
                            else -> theme.TextPrimary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (metaLine.isNotBlank()) {
                        Text(
                            text = metaLine,
                            fontSize = 11.sp,
                            color = theme.TextMuted.copy(alpha = if (isRead) 0.65f else 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (downloadTask?.status == MangaChapterDownloadStatus.DOWNLOADING) {
                    Text(
                        text = if (downloadTask.totalPages > 0) "${downloadTask.downloadedPages}/${downloadTask.totalPages}" else "Downloading...",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                } else if (downloadTask?.status == MangaChapterDownloadStatus.COMPLETED) {
                    Text(
                        text = "Offline",
                        fontSize = 11.sp,
                        color = Color(0xFF10B981),
                        fontWeight = FontWeight.Medium,
                    )
                }
                if (chapterProgress != null && chapterProgress.totalPages > 0) {
                    Text(
                        text = "Page ${chapterProgress.pageIndex + 1}/${chapterProgress.totalPages}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
                ChapterDownloadStatusControl(
                    downloadTask = downloadTask,
                    alwaysShowDownloadIcon = isHovered,
                    actions = actions,
                )
                ChapterActionMenuButton(
                    isRead = isRead,
                    downloadTask = downloadTask,
                    visible = isHovered,
                    actions = actions,
                )
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Read chapter",
                    tint = if (isHighlighted || isHovered) MaterialTheme.colorScheme.primary else theme.TextMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

internal fun cleanScanlator(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isBlank() || trimmed.equals("unknown", ignoreCase = true)) {
        return null
    }
    return trimmed
}

private fun buildChapterMetaLine(chapter: MihonChapterDto): String {
    val parts = buildList {
        cleanScanlator(chapter.scanlator)?.let { add(it) }
        if (chapter.dateUpload > 0L) {
            val formatted = formatUploadDate(chapter.dateUpload)
            if (formatted.isNotBlank()) add(formatted)
        }
    }
    return parts.joinToString(" • ")
}

internal data class ParsedMangaDescription(
    val synopsis: String,
    val trackers: List<String>,
)

internal fun parseSynopsisAndTrackers(raw: String?): ParsedMangaDescription {
    if (raw.isNullOrBlank()) return ParsedMangaDescription("", emptyList())
    val cleaned = markdownLinkRegex.replace(raw.trim()) { match -> match.groupValues[1] }
        .replace(Regex("\\n{3,}"), "\n\n")
    val match = trackerBlockRegex.find(cleaned) ?: return ParsedMangaDescription(cleaned, emptyList())
    val synopsis = cleaned.substring(0, match.range.first).trim()
    val trackers = match.groupValues[1]
        .lineSequence()
        .map { it.trim().removePrefix("-").removePrefix("•").trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .toList()
    return ParsedMangaDescription(synopsis, trackers)
}

internal fun formatUploadDate(epochMs: Long): String = runCatching {
    SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(epochMs))
}.getOrDefault("")
