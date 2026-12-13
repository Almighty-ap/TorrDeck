package io.github.almightymutsum1.torrdeck.ui.screens.torrents

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.core.engine.ChartBarBucket
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.model.BarChartSortField
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassSurface
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import java.time.Duration
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong

@Composable
fun SpeedLineChartCard(
    samples: List<SpeedSample>,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val maxSpeed = remember(samples) {
        samples.fold(0L) { acc, s -> max(acc, max(s.uploadSpeed, s.downloadSpeed)) }
    }
    val yUpperBound = max(1024.0, maxSpeed.toDouble() * 1.15)
    val firstTime = samples.firstOrNull()?.timestamp
    val lastTime = samples.lastOrNull()?.timestamp
    val spanSeconds = if (firstTime != null && lastTime != null) {
        max(1L, Duration.between(firstTime, lastTime).seconds)
    } else {
        1L
    }
    val timeFormatter = remember(spanSeconds) {
        DateTimeFormatter.ofPattern(if (spanSeconds < 180L) "HH:mm:ss" else "HH:mm", Locale.US)
    }
    val zone = remember { ZoneId.systemDefault() }

    GlassContentCard(
        cornerRadius = 22.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("speed_line_chart_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.ShowChart,
                        contentDescription = null,
                        tint = tokens.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "速度趋势",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.textSecondary
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "近 ${samples.size} 次采样",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                    color = tokens.textSecondary.copy(alpha = 0.78f)
                )
            }

            if (samples.size < 2) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "等待采集数据…",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary.copy(alpha = 0.7f)
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LegendDot(color = tokens.uploadGreen, label = "上传")
                    Spacer(modifier = Modifier.width(12.dp))
                    LegendDot(color = tokens.downloadBlue, label = "下载")
                }

                val gridColor = tokens.textPrimary.copy(alpha = 0.08f)
                val uploadColor = tokens.uploadGreen
                val downloadColor = tokens.downloadBlue

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(126.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 56.dp, max = 72.dp)
                            .fillMaxHeight()
                            .padding(end = 6.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(
                            text = Formatters.speed(yUpperBound.roundToLong()),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).withTabularDigits(),
                            color = tokens.textSecondary,
                            maxLines = 1
                        )
                        Text(
                            text = Formatters.speed((yUpperBound / 2.0).roundToLong()),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).withTabularDigits(),
                            color = tokens.textSecondary,
                            maxLines = 1
                        )
                        Text(
                            text = "0 B/s",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).withTabularDigits(),
                            color = tokens.textSecondary,
                            maxLines = 1
                        )
                    }

                    Canvas(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        val w = size.width
                        val h = size.height
                        if (w <= 1f || h <= 1f) return@Canvas

                        // Horizontal & vertical gridlines
                        for (i in 0..2) {
                            val y = h * (i / 2f)
                            drawLine(
                                color = gridColor,
                                start = Offset(0f, y),
                                end = Offset(w, y),
                                strokeWidth = 1f
                            )
                        }
                        for (i in 0..3) {
                            val x = w * (i / 3f)
                            drawLine(
                                color = gridColor,
                                start = Offset(x, 0f),
                                end = Offset(x, h),
                                strokeWidth = 1f
                            )
                        }

                        val minTs = samples.first().timestamp.toEpochMilli().toDouble()
                        val rawMaxTs = samples.last().timestamp.toEpochMilli().toDouble()
                        val tsRange = max(1.0, rawMaxTs - minTs)

                        val dlPoints = samples.map { s ->
                            val x = (((s.timestamp.toEpochMilli().toDouble() - minTs) / tsRange) * w).toFloat()
                            val normY = (max(0L, s.downloadSpeed).toDouble() / yUpperBound).coerceIn(0.0, 1.0)
                            val y = (h - normY * h).toFloat()
                            Offset(x, y)
                        }
                        val ulPoints = samples.map { s ->
                            val x = (((s.timestamp.toEpochMilli().toDouble() - minTs) / tsRange) * w).toFloat()
                            val normY = (max(0L, s.uploadSpeed).toDouble() / yUpperBound).coerceIn(0.0, 1.0)
                            val y = (h - normY * h).toFloat()
                            Offset(x, y)
                        }

                        clipRect {
                            val dlLine = buildSmoothPath(dlPoints)
                            val dlArea = Path().apply {
                                addPath(dlLine)
                                lineTo(dlPoints.last().x, h)
                                lineTo(dlPoints.first().x, h)
                                close()
                            }
                            drawPath(
                                path = dlArea,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        downloadColor.copy(alpha = 0.20f),
                                        downloadColor.copy(alpha = 0.02f)
                                    )
                                )
                            )

                            val ulLine = buildSmoothPath(ulPoints)
                            val ulArea = Path().apply {
                                addPath(ulLine)
                                lineTo(ulPoints.last().x, h)
                                lineTo(ulPoints.first().x, h)
                                close()
                            }
                            drawPath(
                                path = ulArea,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        uploadColor.copy(alpha = 0.22f),
                                        uploadColor.copy(alpha = 0.02f)
                                    )
                                )
                            )

                            drawPath(
                                path = dlLine,
                                color = downloadColor,
                                style = Stroke(
                                    width = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )
                            drawPath(
                                path = ulLine,
                                color = uploadColor,
                                style = Stroke(
                                    width = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )
                        }
                    }
                }

                // Time axis ticks
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 62.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val tickIndices = remember(samples.size) {
                        when {
                            samples.size <= 2 -> listOf(0, samples.lastIndex)
                            else -> listOf(0, samples.size / 2, samples.lastIndex)
                        }
                    }
                    tickIndices.forEach { idx ->
                        val label = samples[idx].timestamp.atZone(zone).format(timeFormatter)
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).withTabularDigits(),
                            color = tokens.textSecondary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = tokens.textSecondary
        )
    }
}

private fun buildSmoothPath(points: List<Offset>): Path {
    val path = Path()
    if (points.isEmpty()) return path
    path.moveTo(points.first().x, points.first().y)
    if (points.size == 1) return path
    if (points.size == 2) {
        path.lineTo(points[1].x, points[1].y)
        return path
    }
    for (i in 0 until points.lastIndex) {
        val p0 = points[max(0, i - 1)]
        val p1 = points[i]
        val p2 = points[i + 1]
        val p3 = points[minOf(points.lastIndex, i + 2)]

        val c1x = p1.x + (p2.x - p0.x) / 6f
        val c1y = p1.y + (p2.y - p0.y) / 6f
        val c2x = p2.x - (p3.x - p1.x) / 6f
        val c2y = p2.y - (p3.y - p1.y) / 6f

        val minY = minOf(p1.y, p2.y)
        val maxY = maxOf(p1.y, p2.y)
        path.cubicTo(
            c1x.coerceIn(p1.x, p2.x),
            c1y.coerceIn(minY, maxY),
            c2x.coerceIn(p1.x, p2.x),
            c2y.coerceIn(minY, maxY),
            p2.x,
            p2.y
        )
    }
    return path
}

@Composable
fun TrackerBarChartCard(
    appState: AppState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val sortField = BarChartSortField.fromRaw(appState.settings.barChartSortFieldsIndex)
    val byTrackers = appState.settings.displayBarChartTrackers
    val reverseOrder = appState.settings.barChartReverseOrder
    val buckets = remember(appState.filteredTorrents, byTrackers, sortField, reverseOrder) {
        TorrentEngine.computeChartBuckets(
            torrents = appState.filteredTorrents,
            byTrackers = byTrackers,
            sortField = sortField,
            reverseOrder = reverseOrder,
            limit = 8
        )
    }
    val maxMetric = remember(buckets, sortField) {
        buckets.maxOfOrNull { it.metricValue(sortField) }?.coerceAtLeast(1e-6) ?: 1.0
    }
    var showSortMenu by remember { mutableStateOf(false) }

    GlassContentCard(
        cornerRadius = 22.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("tracker_bar_chart_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (byTrackers) "站点分布图" else "状态分布图",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.textPrimary,
                    modifier = Modifier.weight(1f)
                )

                LiquidGlassSurface(
                    shape = CircleShape,
                    modifier = Modifier
                        .clickable {
                            appState.updateSettings {
                                it.copy(displayBarChartTrackers = !it.displayBarChartTrackers)
                            }
                        }
                        .testTag("chart_mode_toggle_button")
                ) {
                    Text(
                        text = if (byTrackers) "切至状态" else "切至站点",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = tokens.accent,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                Box {
                    LiquidGlassSurface(
                        shape = CircleShape,
                        modifier = Modifier
                            .clickable { showSortMenu = true }
                            .testTag("chart_sort_menu_button")
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.SwapVert,
                            contentDescription = "图表排序",
                            tint = tokens.accent,
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                .size(16.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false }
                    ) {
                        BarChartSortField.entries.forEach { field ->
                            DropdownMenuItem(
                                text = { Text(field.displayName) },
                                trailingIcon = {
                                    if (sortField == field) {
                                        Icon(TorrDeckIcons.Check, contentDescription = null, tint = tokens.accent)
                                    }
                                },
                                onClick = {
                                    showSortMenu = false
                                    appState.updateSettings {
                                        it.copy(barChartSortFieldsIndex = field.rawValue)
                                    }
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("反转排序") },
                            trailingIcon = {
                                if (reverseOrder) {
                                    Icon(TorrDeckIcons.Check, contentDescription = null, tint = tokens.accent)
                                }
                            },
                            onClick = {
                                showSortMenu = false
                                appState.updateSettings {
                                    it.copy(barChartReverseOrder = !it.barChartReverseOrder)
                                }
                            }
                        )
                    }
                }
            }

            if (buckets.isEmpty()) {
                Text(
                    text = "暂无图表数据",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    buckets.forEach { bucket ->
                        val ratio = (bucket.metricValue(sortField) / maxMetric).toFloat().coerceIn(0.04f, 1f)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = bucket.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = tokens.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(88.dp)
                            )

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(16.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(tokens.textPrimary.copy(alpha = 0.06f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(ratio)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            Brush.horizontalGradient(
                                                colors = listOf(
                                                    tokens.accent.copy(alpha = 0.72f),
                                                    tokens.accent
                                                )
                                            )
                                        )
                                )
                            }

                            Text(
                                text = chartMetricLabel(bucket, sortField),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                                color = tokens.textSecondary,
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                modifier = Modifier.widthIn(min = 42.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun chartMetricLabel(bucket: ChartBarBucket, field: BarChartSortField): String = when (field) {
    BarChartSortField.TORRENT_COUNT -> "${bucket.count}"
    BarChartSortField.TOTAL_SIZE -> Formatters.bytes(bucket.totalSize)
    BarChartSortField.ACTIVE_SPEED -> Formatters.speed(bucket.activeSpeed)
}
