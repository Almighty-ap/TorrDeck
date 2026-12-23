package io.github.almightymutsum1.torrdeck.ui.screens.torrents

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.core.engine.HRGuardEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentRowGesturePolicy
import io.github.almightymutsum1.torrdeck.core.engine.TorrentRowGestureStateMachine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentTrackerDiagnostic
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.ui.screens.tools.HRStatusChip
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassSurface
import io.github.almightymutsum1.torrdeck.ui.theme.LocalGlassCapabilities
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.icon
import io.github.almightymutsum1.torrdeck.ui.theme.tintColor
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
fun SwipeToDeleteRow(
    itemId: String,
    openedId: String?,
    onOpenedIdChange: (String?) -> Unit,
    isMultiSelectMode: Boolean,
    isListScrollingProvider: () -> Boolean,
    onTap: () -> Unit,
    onMultiSelectToggle: () -> Unit,
    onLongPressMultiSelect: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val capabilities = LocalGlassCapabilities.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val actionWidthDp = TorrentRowGesturePolicy.actionWidth.toFloat()
    val actionGapDp = 8f

    val isOpened = !isMultiSelectMode && openedId == itemId
    val hasAnyOpenSwipe = !isMultiSelectMode && openedId != null

    val currentIsMultiSelect by rememberUpdatedState(isMultiSelectMode)
    val currentIsOpened by rememberUpdatedState(isOpened)
    val currentHasAnyOpenSwipe by rememberUpdatedState(hasAnyOpenSwipe)
    val currentScrollingProvider by rememberUpdatedState(isListScrollingProvider)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnToggle by rememberUpdatedState(onMultiSelectToggle)
    val currentOnLongPress by rememberUpdatedState(onLongPressMultiSelect)
    val currentOnOpenedIdChange by rememberUpdatedState(onOpenedIdChange)

    val machine = remember(itemId) { TorrentRowGestureStateMachine() }
    var liveOffsetDp by remember { mutableStateOf<Float?>(null) }
    var isLongPressArmed by remember { mutableStateOf(false) }

    val settledOffsetAnim = remember(itemId) { Animatable(if (isOpened) -actionWidthDp else 0f) }

    LaunchedEffect(isOpened, isMultiSelectMode) {
        if (isMultiSelectMode) {
            isLongPressArmed = false
            liveOffsetDp = null
            if (settledOffsetAnim.value != 0f) {
                settledOffsetAnim.snapTo(0f)
            }
        } else if (liveOffsetDp == null) {
            val target = if (isOpened) -actionWidthDp else 0f
            if (settledOffsetAnim.value != target) {
                settledOffsetAnim.animateTo(
                    targetValue = target,
                    animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium)
                )
            }
        }
    }

    val effectiveOffsetDp = when {
        isMultiSelectMode -> 0f
        liveOffsetDp != null -> liveOffsetDp!!
        else -> settledOffsetAnim.value
    }
    val revealWidthDp = max(0f, -effectiveOffsetDp)
    val slotWidthDp = max(0f, revealWidthDp - actionGapDp)
    val progress = min(1f, max(0f, revealWidthDp / actionWidthDp))

    val cardScale by animateFloatAsState(
        targetValue = if (isLongPressArmed) 0.985f else 1f,
        animationSpec = tween(durationMillis = if (isLongPressArmed) 140 else 120),
        label = "rowScale"
    )

    fun handleEndAction(action: TorrentRowGestureStateMachine.EndAction) {
        when (action) {
            TorrentRowGestureStateMachine.EndAction.None -> {
                liveOffsetDp = null
                coroutineScope.launch {
                    settledOffsetAnim.animateTo(
                        if (currentIsOpened) -actionWidthDp else 0f,
                        animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium)
                    )
                }
            }
            TorrentRowGestureStateMachine.EndAction.OpenDetail -> {
                liveOffsetDp = null
                currentOnTap()
            }
            TorrentRowGestureStateMachine.EndAction.ToggleSelection -> {
                liveOffsetDp = null
                currentOnToggle()
            }
            TorrentRowGestureStateMachine.EndAction.CloseOpenedSwipe -> {
                liveOffsetDp = null
                currentOnOpenedIdChange(null)
            }
            TorrentRowGestureStateMachine.EndAction.EnterMultiSelect -> {
                liveOffsetDp = null
                currentOnLongPress()
            }
            is TorrentRowGestureStateMachine.EndAction.SettleSwipe -> {
                val snapFrom = liveOffsetDp ?: effectiveOffsetDp
                liveOffsetDp = null
                if (action.shouldOpen) {
                    currentOnOpenedIdChange(itemId)
                } else if (openedId == itemId) {
                    currentOnOpenedIdChange(null)
                }
                coroutineScope.launch {
                    settledOffsetAnim.snapTo(snapFrom)
                    settledOffsetAnim.animateTo(
                        targetValue = if (action.shouldOpen) -actionWidthDp else 0f,
                        animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium)
                    )
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .testTag("torrent_swipe_row_$itemId")
    ) {
        if (!isMultiSelectMode && slotWidthDp > 4f) {
            val deleteShape = RoundedCornerShape(18.dp)
            // Single-pass height matching via matchParentSize() eliminates IntrinsicSize.Min double measurement.
            Box(
                modifier = Modifier.matchParentSize(),
                contentAlignment = Alignment.CenterEnd
            ) {
                Box(
                    modifier = Modifier
                        .width(slotWidthDp.dp)
                        .fillMaxHeight()
                        .alpha(progress)
                        .clip(deleteShape)
                        .clickable {
                            liveOffsetDp = null
                            onOpenedIdChange(null)
                            onDelete()
                        }
                        .testTag("torrent_swipe_delete_button_$itemId")
                ) {
                    if (capabilities.reduceTransparency) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(tokens.red, tokens.red.copy(alpha = 0.86f))
                                    ),
                                    deleteShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            DeleteRevealLabel()
                        }
                    } else {
                        LiquidGlassSurface(
                            shape = deleteShape,
                            tint = tokens.red,
                            isSelected = true,
                            modifier = Modifier.matchParentSize()
                        ) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(tokens.red.copy(alpha = 0.78f), deleteShape),
                                contentAlignment = Alignment.Center
                            ) {
                                DeleteRevealLabel()
                            }
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset {
                    val px = with(density) { effectiveOffsetDp.dp.toPx() }
                    IntOffset(x = px.roundToInt(), y = 0)
                }
                .then(if (cardScale != 1f) Modifier.scale(cardScale) else Modifier)
                .then(
                    if (isLongPressArmed) {
                        Modifier.border(
                            width = 2.dp,
                            color = tokens.accent.copy(alpha = 0.85f),
                            shape = RoundedCornerShape(18.dp)
                        )
                    } else {
                        Modifier
                    }
                )
                .semantics {
                    onClick(label = if (isMultiSelectMode) "切换选中状态" else "打开种子详情") {
                        when {
                            isMultiSelectMode -> onMultiSelectToggle()
                            hasAnyOpenSwipe -> onOpenedIdChange(null)
                            else -> onTap()
                        }
                        true
                    }
                    onLongClick(label = "加入批量多选") {
                        if (!isMultiSelectMode) {
                            onOpenedIdChange(null)
                            onLongPressMultiSelect()
                        }
                        true
                    }
                    customActions = listOf(
                        CustomAccessibilityAction("删除种子") {
                            onDelete()
                            true
                        }
                    )
                }
                .pointerInput(itemId) {
                    val densityPx = density.density
                    awaitPointerEventScope {
                        while (true) {
                            val firstEvent = awaitPointerEvent(PointerEventPass.Main)
                            val down = firstEvent.changes.firstOrNull { it.pressed && !it.previousPressed }
                                ?: continue

                            val pointerId = down.id
                            val startPos = down.position
                            val startUptimeMs = down.uptimeMillis
                            val startTimeSec = 0.0
                            var lastX = startPos.x
                            var lastSampleTimeSec = startTimeSec
                            var velocityXDp = 0.0
                            var lastDxDp = 0.0
                            var lastDyDp = 0.0

                            machine.begin(
                                at = startTimeSec,
                                isRowOpened = currentIsOpened,
                                hasAnyOpenSwipe = currentHasAnyOpenSwipe,
                                isListScrolling = currentScrollingProvider(),
                                isMultiSelectMode = currentIsMultiSelect
                            )

                            val longPressJob = if (!currentIsMultiSelect && !currentHasAnyOpenSwipe && !currentScrollingProvider()) {
                                coroutineScope.launch {
                                    delay((TorrentRowGesturePolicy.longPressThreshold * 1000.0).toLong())
                                    if (!currentScrollingProvider()) {
                                        val armed = machine.armLongPressIfEligible(
                                            TorrentRowGesturePolicy.longPressThreshold
                                        )
                                        if (armed) {
                                            isLongPressArmed = true
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                    }
                                }
                            } else {
                                null
                            }

                            var finished = false
                            while (!finished) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val change = event.changes.firstOrNull { it.id == pointerId } ?: break

                                val nowSec = max(0.0, (change.uptimeMillis - startUptimeMs) / 1000.0)
                                val dxDp = (change.position.x - startPos.x) / densityPx.toDouble()
                                val dyDp = (change.position.y - startPos.y) / densityPx.toDouble()
                                lastDxDp = dxDp
                                lastDyDp = dyDp

                                if (change.isConsumed && machine.phase != TorrentRowGestureStateMachine.Phase.HORIZONTAL_SWIPE) {
                                    longPressJob?.cancel()
                                    isLongPressArmed = false
                                    val action = machine.cancel()
                                    liveOffsetDp = null
                                    handleEndAction(action)
                                    finished = true
                                    continue
                                }

                                if (change.pressed) {
                                    if (machine.phase != TorrentRowGestureStateMachine.Phase.HORIZONTAL_SWIPE &&
                                        currentScrollingProvider()
                                    ) {
                                        longPressJob?.cancel()
                                        isLongPressArmed = false
                                        machine.cancel()
                                        liveOffsetDp = null
                                        finished = true
                                        continue
                                    }

                                    val dt = nowSec - lastSampleTimeSec
                                    if (dt > 0.001) {
                                        val instantVxDp = ((change.position.x - lastX) / densityPx.toDouble()) / dt
                                        velocityXDp = if (velocityXDp == 0.0) {
                                            instantVxDp
                                        } else {
                                            velocityXDp * 0.35 + instantVxDp * 0.65
                                        }
                                        lastX = change.position.x
                                        lastSampleTimeSec = nowSec
                                    }

                                    val move = machine.update(dx = dxDp, dy = dyDp, at = nowSec)
                                    if (move.didInvalidateStationary) {
                                        longPressJob?.cancel()
                                    }
                                    if (move.armedLongPress && !isLongPressArmed) {
                                        isLongPressArmed = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    } else if (move.disarmedLongPress && isLongPressArmed) {
                                        isLongPressArmed = false
                                    }

                                    if (move.beganHorizontalSwipe && currentHasAnyOpenSwipe) {
                                        currentOnOpenedIdChange(null)
                                    }

                                    if (move.isHorizontalSwipe) {
                                        change.consume()
                                        move.liveOffset?.let { offset ->
                                            liveOffsetDp = offset.toFloat()
                                        }
                                    } else if (machine.phase == TorrentRowGestureStateMachine.Phase.VERTICAL_OR_IGNORED) {
                                        longPressJob?.cancel()
                                        isLongPressArmed = false
                                        machine.reset()
                                        liveOffsetDp = null
                                        finished = true
                                    }
                                } else {
                                    longPressJob?.cancel()
                                    isLongPressArmed = false
                                    val wasHorizontal = (machine.phase == TorrentRowGestureStateMachine.Phase.HORIZONTAL_SWIPE)
                                    val predictedDx = if (wasHorizontal) {
                                        lastDxDp + velocityXDp * TorrentRowGesturePolicy.velocityProjectionSeconds
                                    } else {
                                        lastDxDp
                                    }
                                    val cancelledByScroll = !wasHorizontal && currentScrollingProvider()
                                    val action = machine.end(
                                        dx = lastDxDp,
                                        dy = lastDyDp,
                                        predictedDx = predictedDx,
                                        at = nowSec,
                                        wasCancelled = cancelledByScroll
                                    )
                                    if (action != TorrentRowGestureStateMachine.EndAction.None) {
                                        change.consume()
                                    }
                                    handleEndAction(action)
                                    finished = true
                                }
                            }
                            longPressJob?.cancel()
                            isLongPressArmed = false
                        }
                    }
                }
        ) {
            content()
        }
    }
}

@Composable
private fun DeleteRevealLabel() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = TorrDeckIcons.Delete,
            contentDescription = "删除种子",
            tint = Color.White,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = "删除",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TorrentRowCard(
    torrent: TorrentItem,
    isMultiSelectMode: Boolean,
    isSelected: Boolean,
    diagnostic: TorrentTrackerDiagnostic? = null,
    modifier: Modifier = Modifier,
    hrEvaluation: HRGuardEngine.HREvaluation? = null
) {
    val tokens = LocalTorrDeckTheme.current
    val stateTint = torrent.state.tintColor(tokens)
    val pct = torrent.progress.coerceIn(0.0, 1.0)
    val visibleHrEvaluation = hrEvaluation?.takeIf { it.state != HRGuardEngine.HRStateKind.UNTRACKED }

    GlassContentCard(
        cornerRadius = 18.dp,
        tint = if (isSelected) tokens.accent.copy(alpha = 0.16f) else null,
        isSelected = isSelected,
        modifier = modifier
            .fillMaxWidth()
            .testTag("torrent_row_card_${torrent.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (isMultiSelectMode) {
                Icon(
                    imageVector = if (isSelected) TorrDeckIcons.CheckCircle else TorrDeckIcons.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "已选中" else "未选中",
                    tint = if (isSelected) tokens.accent else tokens.textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = torrent.state.icon,
                        contentDescription = null,
                        tint = stateTint,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(16.dp)
                    )
                    Text(
                        text = torrent.name,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = tokens.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = torrent.state.displayName,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = stateTint,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(stateTint.copy(alpha = 0.16f))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(tokens.textPrimary.copy(alpha = 0.10f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(pct.toFloat())
                            .clip(CircleShape)
                            .background(stateTint)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "${Formatters.bytes(torrent.size)} · ${(pct * 100.0).toInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                        color = tokens.textSecondary
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    if (torrent.upSpeed > 0L) {
                        Text(
                            text = "↑ ${Formatters.speed(torrent.upSpeed)}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            ).withTabularDigits(),
                            color = tokens.uploadGreen
                        )
                    }
                    if (torrent.dlSpeed > 0L) {
                        Text(
                            text = "↓ ${Formatters.speed(torrent.dlSpeed)}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            ).withTabularDigits(),
                            color = tokens.downloadBlue
                        )
                    }
                    if (torrent.dlSpeed == 0L && torrent.upSpeed == 0L) {
                        Text(
                            text = formatRatioLabel(torrent.ratio),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                            color = tokens.textSecondary
                        )
                    }
                }

                if (diagnostic != null ||
                    visibleHrEvaluation != null ||
                    torrent.trackerDomain.isNotEmpty() ||
                    torrent.category.isNotEmpty() ||
                    torrent.tags.isNotEmpty() ||
                    (torrent.eta > 0L && torrent.eta < 8_640_000L)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (diagnostic != null) {
                                val badgeColor = if (diagnostic.isHardRed) tokens.red else tokens.orange
                                val badgePrefix = if (diagnostic.isHardRed) "红种" else "辅报错"
                                RowBadgePill(
                                    text = "$badgePrefix · ${diagnostic.primaryCategory.shortTitle}",
                                    bgColor = badgeColor.copy(alpha = 0.16f),
                                    textColor = badgeColor,
                                    bold = true
                                )
                            }
                            if (visibleHrEvaluation != null) {
                                HRStatusChip(
                                    evaluation = visibleHrEvaluation,
                                    compact = true
                                )
                            }
                            if (torrent.trackerDomain.isNotEmpty() && torrent.trackerDomain != "无 Tracker") {
                                RowBadgePill(
                                    text = torrent.trackerDomain,
                                    bgColor = tokens.textPrimary.copy(alpha = 0.08f),
                                    textColor = tokens.textSecondary
                                )
                            }
                            if (torrent.category.isNotEmpty()) {
                                RowBadgePill(
                                    text = torrent.category,
                                    bgColor = tokens.downloadBlue.copy(alpha = 0.14f),
                                    textColor = tokens.downloadBlue
                                )
                            }
                            torrent.tags.take(2).forEach { tag ->
                                RowBadgePill(
                                    text = tag,
                                    bgColor = tokens.purple.copy(alpha = 0.14f),
                                    textColor = tokens.purple
                                )
                            }
                        }

                        if (torrent.eta > 0L && torrent.eta < 8_640_000L) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "ETA ${Formatters.duration(torrent.eta)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                                color = tokens.textSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun formatRatioLabel(ratio: Double): String {
    if (!ratio.isFinite()) return String.format(Locale.US, "R: %.2f", ratio)
    val scaledDouble = ratio * 100.0
    if (scaledDouble <= Long.MIN_VALUE.toDouble() || scaledDouble >= Long.MAX_VALUE.toDouble()) {
        return String.format(Locale.US, "R: %.2f", ratio)
    }
    val scaled = scaledDouble.roundToLong()
    if (scaled == Long.MIN_VALUE) {
        return String.format(Locale.US, "R: %.2f", ratio)
    }
    val sign = if (scaled < 0L) "-" else ""
    val absScaled = abs(scaled)
    val whole = absScaled / 100L
    val frac = (absScaled % 100L).toInt()
    return if (frac < 10) "R: $sign$whole.0$frac" else "R: $sign$whole.$frac"
}

@Composable
private fun RowBadgePill(
    text: String,
    bgColor: Color,
    textColor: Color,
    bold: Boolean = false
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 11.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal
        ),
        color = textColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(CircleShape)
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}
