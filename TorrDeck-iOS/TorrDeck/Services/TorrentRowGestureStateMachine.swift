import Foundation

/// 种子列表行统一手势判定策略：
/// - `< longPressThreshold` 秒且位移不超过 `tapMovementSlop`：短按进入详情（若已有展开删除行则先收起）
/// - `>= longPressThreshold` 秒且位移不超过 `tapMovementSlop`：松手进入批量多选并选中当前种子
/// - 左滑（无论直接左滑，还是长按 `>= longPressThreshold` 秒后再左滑）：滑出右侧删除按钮，绝不误触发详情页
enum TorrentRowGesturePolicy {
    static let longPressThreshold: TimeInterval = 0.35
    static let tapMovementSlop: Double = 8.0
    static let axisLockDistance: Double = 8.0
    static let normalHorizontalBias: Double = 1.15
    static let armedHorizontalBias: Double = 1.0
    static let actionWidth: Double = 84.0
    static let overshootFactor: Double = 0.25
    static let openOffsetRatio: Double = 0.45
    static let closeOffsetRatio: Double = 0.65
    static let openPredictedRatio: Double = 0.85
    static let closePredictedRatio: Double = 0.35
    static let openMinFlickDx: Double = -18.0
    static let velocityProjectionSeconds: Double = 0.14
}

struct TorrentRowGestureStateMachine: Sendable {
    enum Phase: Equatable, Sendable {
        case idle
        case pressing
        case longPressArmed
        case horizontalSwipe
        case verticalOrIgnored
    }

    struct MoveResult: Equatable, Sendable {
        let armedLongPress: Bool
        let disarmedLongPress: Bool
        let beganHorizontalSwipe: Bool
        let liveOffset: Double?
        let isHorizontalSwipe: Bool
        let didInvalidateStationary: Bool
    }

    enum EndAction: Equatable, Sendable {
        case none
        case openDetail
        case closeOpenedSwipe
        case enterMultiSelect
        case toggleSelection
        case settleSwipe(shouldOpen: Bool)
    }

    private(set) var phase: Phase = .idle
    private var startTime: TimeInterval = 0
    private var maxDistance: Double = 0
    private var startOffset: Double = 0
    private var startedRowOpened: Bool = false
    private var startedWithAnyOpenSwipe: Bool = false
    private var wasScrollingAtTouchDown: Bool = false
    private var startedInMultiSelectMode: Bool = false

    init() {}

    mutating func begin(
        at time: TimeInterval,
        isRowOpened: Bool,
        hasAnyOpenSwipe: Bool,
        isListScrolling: Bool,
        isMultiSelectMode: Bool = false
    ) {
        phase = .pressing
        startTime = time
        maxDistance = 0
        startOffset = (!isMultiSelectMode && isRowOpened) ? -TorrentRowGesturePolicy.actionWidth : 0
        startedRowOpened = !isMultiSelectMode && isRowOpened
        startedWithAnyOpenSwipe = !isMultiSelectMode && hasAnyOpenSwipe
        wasScrollingAtTouchDown = isListScrolling
        startedInMultiSelectMode = isMultiSelectMode
    }

    /// 供定时器在满 `longPressThreshold` 时调用，进入“长按就绪”态（松手进多选，若此时左滑则转为删种左滑）。
    mutating func armLongPressIfEligible(at time: TimeInterval) -> Bool {
        guard phase == .pressing,
              !startedInMultiSelectMode,
              !wasScrollingAtTouchDown,
              !startedWithAnyOpenSwipe,
              maxDistance <= TorrentRowGesturePolicy.tapMovementSlop,
              (time - startTime) >= TorrentRowGesturePolicy.longPressThreshold
        else {
            return false
        }
        phase = .longPressArmed
        return true
    }

    mutating func update(dx: Double, dy: Double, at time: TimeInterval) -> MoveResult {
        guard phase != .idle else {
            return MoveResult(
                armedLongPress: false,
                disarmedLongPress: false,
                beganHorizontalSwipe: false,
                liveOffset: nil,
                isHorizontalSwipe: false,
                didInvalidateStationary: false
            )
        }

        let distance = hypot(dx, dy)
        if distance > maxDistance {
            maxDistance = distance
        }

        switch phase {
        case .pressing, .longPressArmed:
            let absDx = abs(dx)
            let absDy = abs(dy)
            if max(absDx, absDy) >= TorrentRowGesturePolicy.axisLockDistance
                || maxDistance > TorrentRowGesturePolicy.tapMovementSlop
            {
                let wasArmed = (phase == .longPressArmed)
                if startedInMultiSelectMode {
                    phase = .verticalOrIgnored
                    return MoveResult(
                        armedLongPress: false,
                        disarmedLongPress: wasArmed,
                        beganHorizontalSwipe: false,
                        liveOffset: nil,
                        isHorizontalSwipe: false,
                        didInvalidateStationary: true
                    )
                }
                let bias = wasArmed
                    ? TorrentRowGesturePolicy.armedHorizontalBias
                    : TorrentRowGesturePolicy.normalHorizontalBias

                if absDx > absDy * bias {
                    // 未展开行向右滑动时不拦截，保留系统返回与左边缘侧栏手势
                    if !startedRowOpened && dx > 0 {
                        phase = .verticalOrIgnored
                        return MoveResult(
                            armedLongPress: false,
                            disarmedLongPress: wasArmed,
                            beganHorizontalSwipe: false,
                            liveOffset: nil,
                            isHorizontalSwipe: false,
                            didInvalidateStationary: true
                        )
                    }
                    phase = .horizontalSwipe
                    let offset = Self.clampedOffset(startOffset + dx)
                    return MoveResult(
                        armedLongPress: false,
                        disarmedLongPress: wasArmed,
                        beganHorizontalSwipe: true,
                        liveOffset: offset,
                        isHorizontalSwipe: true,
                        didInvalidateStationary: true
                    )
                } else {
                    phase = .verticalOrIgnored
                    return MoveResult(
                        armedLongPress: false,
                        disarmedLongPress: wasArmed,
                        beganHorizontalSwipe: false,
                        liveOffset: nil,
                        isHorizontalSwipe: false,
                        didInvalidateStationary: true
                    )
                }
            }

            if phase == .pressing,
               !startedInMultiSelectMode,
               !wasScrollingAtTouchDown,
               !startedWithAnyOpenSwipe,
               (time - startTime) >= TorrentRowGesturePolicy.longPressThreshold
            {
                phase = .longPressArmed
                return MoveResult(
                    armedLongPress: true,
                    disarmedLongPress: false,
                    beganHorizontalSwipe: false,
                    liveOffset: nil,
                    isHorizontalSwipe: false,
                    didInvalidateStationary: false
                )
            }

            return MoveResult(
                armedLongPress: false,
                disarmedLongPress: false,
                beganHorizontalSwipe: false,
                liveOffset: nil,
                isHorizontalSwipe: false,
                didInvalidateStationary: false
            )

        case .horizontalSwipe:
            let offset = Self.clampedOffset(startOffset + dx)
            return MoveResult(
                armedLongPress: false,
                disarmedLongPress: false,
                beganHorizontalSwipe: false,
                liveOffset: offset,
                isHorizontalSwipe: true,
                didInvalidateStationary: true
            )

        case .verticalOrIgnored, .idle:
            return MoveResult(
                armedLongPress: false,
                disarmedLongPress: false,
                beganHorizontalSwipe: false,
                liveOffset: nil,
                isHorizontalSwipe: false,
                didInvalidateStationary: true
            )
        }
    }

    mutating func end(
        dx: Double,
        dy: Double,
        predictedDx: Double,
        at time: TimeInterval,
        wasCancelled: Bool = false
    ) -> EndAction {
        let previousPhase = phase
        let wasOpened = startedRowOpened
        let hadAnyOpen = startedWithAnyOpenSwipe
        let scrollingAtDown = wasScrollingAtTouchDown
        let wasMultiSelect = startedInMultiSelectMode
        let initialOffset = startOffset
        let beganAt = startTime
        let finalMaxDistance = max(maxDistance, hypot(dx, dy))

        reset()

        guard previousPhase != .idle else { return .none }

        if wasCancelled {
            return previousPhase == .horizontalSwipe ? .settleSwipe(shouldOpen: wasOpened) : .none
        }

        switch previousPhase {
        case .horizontalSwipe:
            let actionW = TorrentRowGesturePolicy.actionWidth
            let finalOffset = initialOffset + dx
            let predictedOffset = initialOffset + predictedDx
            let shouldOpen: Bool
            if wasOpened {
                shouldOpen = !(finalOffset > -actionW * TorrentRowGesturePolicy.closeOffsetRatio
                    || predictedOffset > -actionW * TorrentRowGesturePolicy.closePredictedRatio)
            } else {
                shouldOpen = finalOffset < -actionW * TorrentRowGesturePolicy.openOffsetRatio
                    || (predictedOffset < -actionW * TorrentRowGesturePolicy.openPredictedRatio
                        && dx < TorrentRowGesturePolicy.openMinFlickDx)
            }
            return .settleSwipe(shouldOpen: shouldOpen)

        case .verticalOrIgnored, .idle:
            return .none

        case .pressing, .longPressArmed:
            guard !scrollingAtDown else { return .none }
            guard finalMaxDistance <= TorrentRowGesturePolicy.tapMovementSlop else { return .none }
            if wasMultiSelect {
                return .toggleSelection
            }
            if hadAnyOpen {
                return .closeOpenedSwipe
            }
            let elapsed = max(0, time - beganAt)
            if previousPhase == .longPressArmed || elapsed >= TorrentRowGesturePolicy.longPressThreshold {
                return .enterMultiSelect
            }
            return .openDetail
        }
    }

    mutating func cancel() -> EndAction {
        end(dx: 0, dy: 0, predictedDx: 0, at: startTime, wasCancelled: true)
    }

    mutating func reset() {
        phase = .idle
        startTime = 0
        maxDistance = 0
        startOffset = 0
        startedRowOpened = false
        startedWithAnyOpenSwipe = false
        wasScrollingAtTouchDown = false
        startedInMultiSelectMode = false
    }

    static func clampedOffset(_ raw: Double) -> Double {
        let actionW = TorrentRowGesturePolicy.actionWidth
        if raw >= 0 {
            return 0
        } else if raw >= -actionW {
            return raw
        } else {
            let excess = -raw - actionW
            let damped = min(excess * TorrentRowGesturePolicy.overshootFactor, actionW * TorrentRowGesturePolicy.overshootFactor)
            return -actionW - damped
        }
    }
}
