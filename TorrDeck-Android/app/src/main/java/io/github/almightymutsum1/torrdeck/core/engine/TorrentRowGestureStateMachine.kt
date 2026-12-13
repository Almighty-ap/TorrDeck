package io.github.almightymutsum1.torrdeck.core.engine

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

object TorrentRowGesturePolicy {
    const val longPressThreshold: Double = 0.35
    const val tapMovementSlop: Double = 8.0
    const val axisLockDistance: Double = 8.0
    const val normalHorizontalBias: Double = 1.15
    const val armedHorizontalBias: Double = 1.0
    const val actionWidth: Double = 84.0
    const val overshootFactor: Double = 0.25
    const val openOffsetRatio: Double = 0.45
    const val closeOffsetRatio: Double = 0.65
    const val openPredictedRatio: Double = 0.85
    const val closePredictedRatio: Double = 0.35
    const val openMinFlickDx: Double = -18.0
    const val velocityProjectionSeconds: Double = 0.14
}

class TorrentRowGestureStateMachine {
    enum class Phase {
        IDLE,
        PRESSING,
        LONG_PRESS_ARMED,
        HORIZONTAL_SWIPE,
        VERTICAL_OR_IGNORED
    }

    data class MoveResult(
        val armedLongPress: Boolean,
        val disarmedLongPress: Boolean,
        val beganHorizontalSwipe: Boolean,
        val liveOffset: Double?,
        val isHorizontalSwipe: Boolean,
        val didInvalidateStationary: Boolean
    )

    sealed class EndAction {
        data object None : EndAction()
        data object OpenDetail : EndAction()
        data object CloseOpenedSwipe : EndAction()
        data object EnterMultiSelect : EndAction()
        data object ToggleSelection : EndAction()
        data class SettleSwipe(val shouldOpen: Boolean) : EndAction()
    }

    var phase: Phase = Phase.IDLE
        private set
    private var startTime: Double = 0.0
    private var maxDistance: Double = 0.0
    private var startOffset: Double = 0.0
    private var startedRowOpened: Boolean = false
    private var startedWithAnyOpenSwipe: Boolean = false
    private var wasScrollingAtTouchDown: Boolean = false
    private var startedInMultiSelectMode: Boolean = false

    fun begin(
        at: Double,
        isRowOpened: Boolean,
        hasAnyOpenSwipe: Boolean,
        isListScrolling: Boolean,
        isMultiSelectMode: Boolean = false
    ) {
        phase = Phase.PRESSING
        startTime = at
        maxDistance = 0.0
        startOffset = if (!isMultiSelectMode && isRowOpened) -TorrentRowGesturePolicy.actionWidth else 0.0
        startedRowOpened = !isMultiSelectMode && isRowOpened
        startedWithAnyOpenSwipe = !isMultiSelectMode && hasAnyOpenSwipe
        wasScrollingAtTouchDown = isListScrolling
        startedInMultiSelectMode = isMultiSelectMode
    }

    fun armLongPressIfEligible(at: Double): Boolean {
        if (phase != Phase.PRESSING ||
            startedInMultiSelectMode ||
            wasScrollingAtTouchDown ||
            startedWithAnyOpenSwipe ||
            maxDistance > TorrentRowGesturePolicy.tapMovementSlop ||
            (at - startTime) + TIME_EPSILON < TorrentRowGesturePolicy.longPressThreshold
        ) {
            return false
        }
        phase = Phase.LONG_PRESS_ARMED
        return true
    }

    fun update(dx: Double, dy: Double, at: Double): MoveResult {
        if (phase == Phase.IDLE) {
            return MoveResult(
                armedLongPress = false,
                disarmedLongPress = false,
                beganHorizontalSwipe = false,
                liveOffset = null,
                isHorizontalSwipe = false,
                didInvalidateStationary = false
            )
        }

        val distance = hypot(dx, dy)
        if (distance > maxDistance) {
            maxDistance = distance
        }

        return when (phase) {
            Phase.PRESSING, Phase.LONG_PRESS_ARMED -> {
                val absDx = abs(dx)
                val absDy = abs(dy)
                if (max(absDx, absDy) >= TorrentRowGesturePolicy.axisLockDistance ||
                    maxDistance > TorrentRowGesturePolicy.tapMovementSlop
                ) {
                    val wasArmed = (phase == Phase.LONG_PRESS_ARMED)
                    if (startedInMultiSelectMode) {
                        phase = Phase.VERTICAL_OR_IGNORED
                        return MoveResult(
                            armedLongPress = false,
                            disarmedLongPress = wasArmed,
                            beganHorizontalSwipe = false,
                            liveOffset = null,
                            isHorizontalSwipe = false,
                            didInvalidateStationary = true
                        )
                    }
                    val bias = if (wasArmed) {
                        TorrentRowGesturePolicy.armedHorizontalBias
                    } else {
                        TorrentRowGesturePolicy.normalHorizontalBias
                    }

                    if (absDx > absDy * bias) {
                        if (!startedRowOpened && dx > 0.0) {
                            phase = Phase.VERTICAL_OR_IGNORED
                            return MoveResult(
                                armedLongPress = false,
                                disarmedLongPress = wasArmed,
                                beganHorizontalSwipe = false,
                                liveOffset = null,
                                isHorizontalSwipe = false,
                                didInvalidateStationary = true
                            )
                        }
                        phase = Phase.HORIZONTAL_SWIPE
                        val offset = clampedOffset(startOffset + dx)
                        MoveResult(
                            armedLongPress = false,
                            disarmedLongPress = wasArmed,
                            beganHorizontalSwipe = true,
                            liveOffset = offset,
                            isHorizontalSwipe = true,
                            didInvalidateStationary = true
                        )
                    } else {
                        phase = Phase.VERTICAL_OR_IGNORED
                        MoveResult(
                            armedLongPress = false,
                            disarmedLongPress = wasArmed,
                            beganHorizontalSwipe = false,
                            liveOffset = null,
                            isHorizontalSwipe = false,
                            didInvalidateStationary = true
                        )
                    }
                } else if (phase == Phase.PRESSING &&
                    !startedInMultiSelectMode &&
                    !wasScrollingAtTouchDown &&
                    !startedWithAnyOpenSwipe &&
                    (at - startTime) + TIME_EPSILON >= TorrentRowGesturePolicy.longPressThreshold
                ) {
                    phase = Phase.LONG_PRESS_ARMED
                    MoveResult(
                        armedLongPress = true,
                        disarmedLongPress = false,
                        beganHorizontalSwipe = false,
                        liveOffset = null,
                        isHorizontalSwipe = false,
                        didInvalidateStationary = false
                    )
                } else {
                    MoveResult(
                        armedLongPress = false,
                        disarmedLongPress = false,
                        beganHorizontalSwipe = false,
                        liveOffset = null,
                        isHorizontalSwipe = false,
                        didInvalidateStationary = false
                    )
                }
            }

            Phase.HORIZONTAL_SWIPE -> {
                val offset = clampedOffset(startOffset + dx)
                MoveResult(
                    armedLongPress = false,
                    disarmedLongPress = false,
                    beganHorizontalSwipe = false,
                    liveOffset = offset,
                    isHorizontalSwipe = true,
                    didInvalidateStationary = true
                )
            }

            Phase.VERTICAL_OR_IGNORED, Phase.IDLE -> MoveResult(
                armedLongPress = false,
                disarmedLongPress = false,
                beganHorizontalSwipe = false,
                liveOffset = null,
                isHorizontalSwipe = false,
                didInvalidateStationary = true
            )
        }
    }

    fun end(
        dx: Double,
        dy: Double,
        predictedDx: Double,
        at: Double,
        wasCancelled: Boolean = false
    ): EndAction {
        val previousPhase = phase
        val wasOpened = startedRowOpened
        val hadAnyOpen = startedWithAnyOpenSwipe
        val scrollingAtDown = wasScrollingAtTouchDown
        val wasMultiSelect = startedInMultiSelectMode
        val initialOffset = startOffset
        val beganAt = startTime
        val finalMaxDistance = max(maxDistance, hypot(dx, dy))

        reset()

        if (previousPhase == Phase.IDLE) return EndAction.None

        if (wasCancelled) {
            return if (previousPhase == Phase.HORIZONTAL_SWIPE) {
                EndAction.SettleSwipe(shouldOpen = wasOpened)
            } else {
                EndAction.None
            }
        }

        return when (previousPhase) {
            Phase.HORIZONTAL_SWIPE -> {
                val actionW = TorrentRowGesturePolicy.actionWidth
                val finalOffset = initialOffset + dx
                val predictedOffset = initialOffset + predictedDx
                val shouldOpen = if (wasOpened) {
                    !(finalOffset > -actionW * TorrentRowGesturePolicy.closeOffsetRatio ||
                        predictedOffset > -actionW * TorrentRowGesturePolicy.closePredictedRatio)
                } else {
                    finalOffset < -actionW * TorrentRowGesturePolicy.openOffsetRatio ||
                        (predictedOffset < -actionW * TorrentRowGesturePolicy.openPredictedRatio &&
                            dx < TorrentRowGesturePolicy.openMinFlickDx)
                }
                EndAction.SettleSwipe(shouldOpen = shouldOpen)
            }

            Phase.VERTICAL_OR_IGNORED, Phase.IDLE -> EndAction.None

            Phase.PRESSING, Phase.LONG_PRESS_ARMED -> {
                if (scrollingAtDown) return EndAction.None
                if (finalMaxDistance > TorrentRowGesturePolicy.tapMovementSlop) return EndAction.None
                if (wasMultiSelect) return EndAction.ToggleSelection
                if (hadAnyOpen) return EndAction.CloseOpenedSwipe
                val elapsed = max(0.0, at - beganAt)
                if (previousPhase == Phase.LONG_PRESS_ARMED ||
                    elapsed + TIME_EPSILON >= TorrentRowGesturePolicy.longPressThreshold
                ) {
                    EndAction.EnterMultiSelect
                } else {
                    EndAction.OpenDetail
                }
            }
        }
    }

    fun cancel(): EndAction =
        end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = startTime, wasCancelled = true)

    fun reset() {
        phase = Phase.IDLE
        startTime = 0.0
        maxDistance = 0.0
        startOffset = 0.0
        startedRowOpened = false
        startedWithAnyOpenSwipe = false
        wasScrollingAtTouchDown = false
        startedInMultiSelectMode = false
    }

    companion object {
        private const val TIME_EPSILON: Double = 1e-6

        fun clampedOffset(raw: Double): Double {
            val actionW = TorrentRowGesturePolicy.actionWidth
            return when {
                raw >= 0.0 -> 0.0
                raw >= -actionW -> raw
                else -> {
                    val excess = -raw - actionW
                    val damped = min(
                        excess * TorrentRowGesturePolicy.overshootFactor,
                        actionW * TorrentRowGesturePolicy.overshootFactor
                    )
                    -actionW - damped
                }
            }
        }
    }
}
