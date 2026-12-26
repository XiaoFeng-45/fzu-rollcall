package cn.fzu.rollcall.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 液态墨滴导航物理动效与几何求解引擎。
 *
 * 负责模拟底部导航切换时的弹簧阻尼位移、双圆外切圆弧粘滞拉丝（Metaball Bridge / Cusp）
 * 以及落定回弹形变，输出可直接交由 Compose Canvas 绘制的闭合矢量路径。
 */

/** 浮点矩形区域，用于记录每个导航槽位的像素边界。 */
data class InkRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

data class InkPoint(
    val x: Float,
    val y: Float,
)

data class InkCircle(
    val slotIndex: Int,
    val cx: Float,
    val cy: Float,
    val radius: Float,
)

enum class InkShapeKind {
    BRIDGE,
    CUSP,
    GHOST_BRIDGE,
    GHOST_CUSP,
}

sealed interface InkPathCommand {
    data class MoveTo(val x: Float, val y: Float) : InkPathCommand
    data class LineTo(val x: Float, val y: Float) : InkPathCommand
    data class CubicTo(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val x3: Float,
        val y3: Float,
    ) : InkPathCommand

    data class ArcTo(
        val centerX: Float,
        val centerY: Float,
        val radius: Float,
        val startAngleDeg: Float,
        val sweepAngleDeg: Float,
    ) : InkPathCommand

    data object Close : InkPathCommand
}

data class InkClosedPath(
    val kind: InkShapeKind,
    val slotA: Int,
    val slotB: Int,
    val commands: List<InkPathCommand>,
    val waistX: Float = Float.NaN,
    val waistHalfWidth: Float = Float.NaN,
    val alphaA: Float = Float.NaN,
    val alphaB: Float = Float.NaN,
) {
    fun sampleBoundaryPoints(samplesPerCurve: Int = 12): List<InkPoint> {
        if (commands.isEmpty()) return emptyList()
        val steps = max(2, samplesPerCurve)
        val out = ArrayList<InkPoint>(commands.size * steps)
        var curX = 0f
        var curY = 0f
        var startX = 0f
        var startY = 0f
        for (cmd in commands) {
            when (cmd) {
                is InkPathCommand.MoveTo -> {
                    curX = cmd.x
                    curY = cmd.y
                    startX = curX
                    startY = curY
                    out.add(InkPoint(curX, curY))
                }
                is InkPathCommand.LineTo -> {
                    out.add(InkPoint(cmd.x, cmd.y))
                    curX = cmd.x
                    curY = cmd.y
                }
                is InkPathCommand.CubicTo -> {
                    val x0 = curX
                    val y0 = curY
                    for (i in 1..steps) {
                        val t = i.toFloat() / steps
                        val mt = 1f - t
                        val mt2 = mt * mt
                        val t2 = t * t
                        val px = mt2 * mt * x0 +
                            3f * mt2 * t * cmd.x1 +
                            3f * mt * t2 * cmd.x2 +
                            t2 * t * cmd.x3
                        val py = mt2 * mt * y0 +
                            3f * mt2 * t * cmd.y1 +
                            3f * mt * t2 * cmd.y2 +
                            t2 * t * cmd.y3
                        out.add(InkPoint(px, py))
                    }
                    curX = cmd.x3
                    curY = cmd.y3
                }
                is InkPathCommand.ArcTo -> {
                    for (i in 1..steps) {
                        val deg = cmd.startAngleDeg + cmd.sweepAngleDeg * (i.toFloat() / steps)
                        val rad = deg * (PI / 180.0)
                        val px = cmd.centerX + (cmd.radius * cos(rad)).toFloat()
                        val py = cmd.centerY + (cmd.radius * sin(rad)).toFloat()
                        out.add(InkPoint(px, py))
                    }
                    val endRad = (cmd.startAngleDeg + cmd.sweepAngleDeg) * (PI / 180.0)
                    curX = cmd.centerX + (cmd.radius * cos(endRad)).toFloat()
                    curY = cmd.centerY + (cmd.radius * sin(endRad)).toFloat()
                }
                InkPathCommand.Close -> {
                    if (abs(curX - startX) > 1e-4f || abs(curY - startY) > 1e-4f) {
                        out.add(InkPoint(startX, startY))
                    }
                    curX = startX
                    curY = startY
                }
            }
        }
        return out
    }
}

data class InkBridgeSnapshot(
    val active: Boolean,
    val fromSlot: Int,
    val toSlot: Int,
    val waistX: Float,
    val waistHalfWidth: Float,
    val alphaFrom: Float,
    val alphaTo: Float,
    val isCrossTwo: Boolean,
)

data class InkFrame(
    val timestampMs: Long,
    val selectedIndex: Int,
    val layout: InkDockLayout,
    val radii: List<Float>,
    val circles: List<InkCircle>,
    val paths: List<InkClosedPath>,
    val bridge: InkBridgeSnapshot,
    val isAnimating: Boolean,
)

data class InkDockLayout(
    val screenWidthDp: Float,
    val fontScale: Float,
    val widthDp: Float,
    val heightDp: Float,
    val cyDp: Float,
    val radiusDp: Float,
    val slotsDp: List<Float>,
    val touchZones: List<InkRect>,
    val iconSizeDp: Float,
    val iconCenterYDp: Float,
    val labelSizeSp: Float,
    val labelBaselineOffsetDp: Float,
    val labelCenterYDp: Float,
    val useExactBaseline: Boolean,
) {
    val isValid: Boolean get() = widthDp > 0f && heightDp > 0f && radiusDp > 0f

    companion object {
        const val NARROW_BREAKPOINT_DP: Float = 345f
        private const val EDGE_INSET_DP: Float = 5.5f
        private const val BASE_ICON_SIZE_DP: Float = 21.5f
        private const val BASE_ICON_OFFSET_Y_DP: Float = -7.2f
        private const val BASE_LABEL_BASELINE_OFFSET_DP: Float = 15.8f

        fun compute(
            screenWidthDp: Float,
            fontScale: Float = 1f,
            measuredLabelWidthDp: Float = 0f,
            measuredLabelHeightDp: Float = 0f,
        ): InkDockLayout {
            if (!screenWidthDp.isFinite() || screenWidthDp <= 0f) {
                return InkDockLayout(
                    screenWidthDp = 0f,
                    fontScale = max(0.5f, if (fontScale.isFinite()) fontScale else 1f),
                    widthDp = 0f,
                    heightDp = 0f,
                    cyDp = 0f,
                    radiusDp = 0f,
                    slotsDp = listOf(0f, 0f, 0f),
                    touchZones = listOf(
                        InkRect(0f, 0f, 0f, 0f),
                        InkRect(0f, 0f, 0f, 0f),
                        InkRect(0f, 0f, 0f, 0f),
                    ),
                    iconSizeDp = BASE_ICON_SIZE_DP,
                    iconCenterYDp = 0f,
                    labelSizeSp = 10.5f,
                    labelBaselineOffsetDp = BASE_LABEL_BASELINE_OFFSET_DP,
                    labelCenterYDp = 0f,
                    useExactBaseline = true,
                )
            }

            val safeFontScale = clamp(if (fontScale.isFinite()) fontScale else 1f, 0.85f, 3.0f)
            val isNarrow = screenWidthDp < NARROW_BREAKPOINT_DP
            val labelSizeSp = if (isNarrow) 9.5f else 10.5f

            val baseWidth = if (isNarrow) {
                clamp(screenWidthDp * 0.80f, 244f, 276f).roundToInt().toFloat()
            } else {
                clamp(screenWidthDp * 0.74f, 264f, 316f).roundToInt().toFloat()
            }
            val baseHeight = if (isNarrow) 62f else 68f
            val baseCy = baseHeight * 0.5f
            val baseR = max(22f, baseCy - EDGE_INSET_DP)

            val estLabelW = if (measuredLabelWidthDp > 0f && measuredLabelWidthDp.isFinite()) {
                measuredLabelWidthDp
            } else {
                labelSizeSp * safeFontScale * 2.08f
            }
            val estLabelH = if (measuredLabelHeightDp > 0f && measuredLabelHeightDp.isFinite()) {
                measuredLabelHeightDp
            } else {
                labelSizeSp * safeFontScale * 1.24f
            }

            // Check if default prototype layout encloses icon + label cleanly
            val defaultTopY = BASE_ICON_OFFSET_Y_DP - BASE_ICON_SIZE_DP * 0.5f
            val defaultTextBotY = BASE_LABEL_BASELINE_OFFSET_DP + estLabelH * 0.22f
            val defaultFits = safeFontScale <= 1.05f &&
                hypot(BASE_ICON_SIZE_DP * 0.5f, defaultTopY) <= baseR - 0.5f &&
                hypot(estLabelW * 0.5f, defaultTextBotY) <= baseR - 0.5f

            if (defaultFits) {
                val slots = listOf(baseCy, baseWidth * 0.5f, baseWidth - baseCy)
                val segW = baseWidth / 3f
                val zones = listOf(
                    InkRect(0f, 0f, segW, baseHeight),
                    InkRect(segW, 0f, segW * 2f, baseHeight),
                    InkRect(segW * 2f, 0f, baseWidth, baseHeight),
                )
                return InkDockLayout(
                    screenWidthDp = screenWidthDp,
                    fontScale = safeFontScale,
                    widthDp = baseWidth,
                    heightDp = baseHeight,
                    cyDp = baseCy,
                    radiusDp = baseR,
                    slotsDp = slots,
                    touchZones = zones,
                    iconSizeDp = BASE_ICON_SIZE_DP,
                    iconCenterYDp = baseCy + BASE_ICON_OFFSET_Y_DP,
                    labelSizeSp = labelSizeSp,
                    labelBaselineOffsetDp = BASE_LABEL_BASELINE_OFFSET_DP,
                    labelCenterYDp = baseCy + BASE_LABEL_BASELINE_OFFSET_DP - estLabelH * 0.30f,
                    useExactBaseline = true,
                )
            }

            // Analytical enclosing-circle solve for enlarged font scales (1.5x / 2.0x)
            val iconSize = if (safeFontScale >= 1.85f && isNarrow) 17.5f else BASE_ICON_SIZE_DP
            val gapDp = 1.5f
            val stackH = iconSize + gapDp + estLabelH
            val halfIconW = iconSize * 0.5f
            val halfLabelW = estLabelW * 0.5f
            val a = clamp(
                (stackH * stackH + halfLabelW * halfLabelW - halfIconW * halfIconW) / (2f * stackH),
                iconSize * 0.5f,
                stackH - estLabelH * 0.5f,
            )
            val topReach = a
            val botReach = stackH - a
            val exactR = max(hypot(halfIconW, topReach), hypot(halfLabelW, botReach))
            val desiredR = max(baseR, exactR + 1.8f)

            // Keep adjacent slots separated with clear gap >= 12dp; widen pill within safe margins if needed
            val minWidthForClearance = ceil(6f * desiredR + 24f)
            val maxAllowedWidth = max(baseWidth, screenWidthDp - 16f)
            val width = clamp(max(baseWidth, minWidthForClearance), baseWidth, maxAllowedWidth)
                .roundToInt().toFloat()

            val maxRForWidth = max(baseR, (width * 0.5f - 10f) / 3f)
            val finalR = min(desiredR, maxRForWidth)
            val finalH = max(baseHeight, ceil((finalR + EDGE_INSET_DP) * 2f))
            val finalCy = finalH * 0.5f
            val actualR = max(19.5f, finalCy - EDGE_INSET_DP)

            val slots = listOf(finalCy, width * 0.5f, width - finalCy)
            val segW = width / 3f
            val zones = listOf(
                InkRect(0f, 0f, segW, finalH),
                InkRect(segW, 0f, segW * 2f, finalH),
                InkRect(segW * 2f, 0f, width, finalH),
            )
            val iconCenterY = finalCy - topReach + iconSize * 0.5f
            val labelCenterY = finalCy + botReach - estLabelH * 0.5f

            return InkDockLayout(
                screenWidthDp = screenWidthDp,
                fontScale = safeFontScale,
                widthDp = width,
                heightDp = finalH,
                cyDp = finalCy,
                radiusDp = actualR,
                slotsDp = slots,
                touchZones = zones,
                iconSizeDp = iconSize,
                iconCenterYDp = iconCenterY,
                labelSizeSp = labelSizeSp,
                labelBaselineOffsetDp = (labelCenterY - finalCy) + estLabelH * 0.30f,
                labelCenterYDp = labelCenterY,
                useExactBaseline = false,
            )
        }
    }
}

internal class InkPathBuffer(initialCap: Int = 16) {
    var kind: InkShapeKind = InkShapeKind.BRIDGE
    var slotA: Int = 0
    var slotB: Int = 0
    var waistX: Float = Float.NaN
    var waistHalfWidth: Float = Float.NaN
    var alphaA: Float = Float.NaN
    var alphaB: Float = Float.NaN

    var cmdCount: Int = 0
        private set
    private var cmdTypes = ByteArray(initialCap)
    private var coords = FloatArray(initialCap * 6)
    private var coordCount: Int = 0

    val isNotEmpty: Boolean get() = cmdCount > 0

    fun reset(
        kind: InkShapeKind,
        slotA: Int,
        slotB: Int,
        waistX: Float = Float.NaN,
        waistHalfWidth: Float = Float.NaN,
        alphaA: Float = Float.NaN,
        alphaB: Float = Float.NaN,
    ) {
        this.kind = kind
        this.slotA = slotA
        this.slotB = slotB
        this.waistX = waistX
        this.waistHalfWidth = waistHalfWidth
        this.alphaA = alphaA
        this.alphaB = alphaB
        cmdCount = 0
        coordCount = 0
    }

    private fun ensureCapacity(extraCoords: Int) {
        if (cmdCount + 1 > cmdTypes.size) {
            cmdTypes = cmdTypes.copyOf(cmdTypes.size * 2)
        }
        if (coordCount + extraCoords > coords.size) {
            coords = coords.copyOf(max(coords.size * 2, coordCount + extraCoords))
        }
    }

    fun moveTo(x: Float, y: Float) {
        ensureCapacity(2)
        cmdTypes[cmdCount++] = CMD_MOVE
        coords[coordCount++] = x
        coords[coordCount++] = y
    }

    fun lineTo(x: Float, y: Float) {
        ensureCapacity(2)
        cmdTypes[cmdCount++] = CMD_LINE
        coords[coordCount++] = x
        coords[coordCount++] = y
    }

    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        ensureCapacity(6)
        cmdTypes[cmdCount++] = CMD_CUBIC
        coords[coordCount++] = x1
        coords[coordCount++] = y1
        coords[coordCount++] = x2
        coords[coordCount++] = y2
        coords[coordCount++] = x3
        coords[coordCount++] = y3
    }

    fun arcTo(cx: Float, cy: Float, r: Float, startAngleDeg: Float, sweepAngleDeg: Float) {
        ensureCapacity(5)
        cmdTypes[cmdCount++] = CMD_ARC
        coords[coordCount++] = cx
        coords[coordCount++] = cy
        coords[coordCount++] = r
        coords[coordCount++] = startAngleDeg
        coords[coordCount++] = sweepAngleDeg
    }

    fun close() {
        ensureCapacity(0)
        cmdTypes[cmdCount++] = CMD_CLOSE
    }

    inline fun forEachCommand(
        onMoveTo: (x: Float, y: Float) -> Unit,
        onLineTo: (x: Float, y: Float) -> Unit,
        onCubicTo: (x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) -> Unit,
        onArcTo: (cx: Float, cy: Float, r: Float, startDeg: Float, sweepDeg: Float) -> Unit,
        onClose: () -> Unit,
    ) {
        var ci = 0
        for (i in 0 until cmdCount) {
            when (cmdTypes[i]) {
                CMD_MOVE -> {
                    onMoveTo(coords[ci], coords[ci + 1])
                    ci += 2
                }
                CMD_LINE -> {
                    onLineTo(coords[ci], coords[ci + 1])
                    ci += 2
                }
                CMD_CUBIC -> {
                    onCubicTo(
                        coords[ci], coords[ci + 1],
                        coords[ci + 2], coords[ci + 3],
                        coords[ci + 4], coords[ci + 5],
                    )
                    ci += 6
                }
                CMD_ARC -> {
                    onArcTo(
                        coords[ci], coords[ci + 1],
                        coords[ci + 2], coords[ci + 3], coords[ci + 4],
                    )
                    ci += 5
                }
                CMD_CLOSE -> onClose()
            }
        }
    }

    fun toImmutable(): InkClosedPath {
        val list = ArrayList<InkPathCommand>(cmdCount)
        forEachCommand(
            onMoveTo = { x, y -> list.add(InkPathCommand.MoveTo(x, y)) },
            onLineTo = { x, y -> list.add(InkPathCommand.LineTo(x, y)) },
            onCubicTo = { x1, y1, x2, y2, x3, y3 ->
                list.add(InkPathCommand.CubicTo(x1, y1, x2, y2, x3, y3))
            },
            onArcTo = { cx, cy, r, startDeg, sweepDeg ->
                list.add(InkPathCommand.ArcTo(cx, cy, r, startDeg, sweepDeg))
            },
            onClose = { list.add(InkPathCommand.Close) },
        )
        return InkClosedPath(
            kind = kind,
            slotA = slotA,
            slotB = slotB,
            commands = list,
            waistX = waistX,
            waistHalfWidth = waistHalfWidth,
            alphaA = alphaA,
            alphaB = alphaB,
        )
    }

    companion object {
        private const val CMD_MOVE: Byte = 0
        private const val CMD_LINE: Byte = 1
        private const val CMD_CUBIC: Byte = 2
        private const val CMD_ARC: Byte = 3
        private const val CMD_CLOSE: Byte = 4
    }
}

internal class MutableInkFrame(maxPaths: Int = 24) {
    var timestampMs: Long = 0L
    var selectedIndex: Int = 0
    var layout: InkDockLayout = InkDockLayout.compute(390f)
    val radii = FloatArray(3)
    var activePathCount: Int = 0
    val pathBuffers = Array(maxPaths) { InkPathBuffer() }

    var bridgeActive: Boolean = false
    var bridgeFrom: Int = 0
    var bridgeTo: Int = 0
    var bridgeXw: Float = 0f
    var bridgeW: Float = 0f
    var bridgeAlphaFrom: Float = 0f
    var bridgeAlphaTo: Float = 0f
    var bridgeIsCrossTwo: Boolean = false
    var isAnimating: Boolean = false

    fun resetPaths() {
        activePathCount = 0
    }

    fun acquirePath(): InkPathBuffer? {
        if (activePathCount >= pathBuffers.size) return null
        return pathBuffers[activePathCount++]
    }

    fun discardLastPath() {
        if (activePathCount > 0) activePathCount--
    }

    fun toImmutable(): InkFrame {
        val slots = layout.slotsDp
        val cy = layout.cyDp
        val circles = ArrayList<InkCircle>(3)
        for (i in 0 until 3) {
            val r = if (radii[i] > 0.05f) radii[i] else 0f
            circles.add(InkCircle(slotIndex = i, cx = slots[i], cy = cy, radius = r))
        }
        val immutablePaths = ArrayList<InkClosedPath>(activePathCount)
        for (i in 0 until activePathCount) {
            if (pathBuffers[i].isNotEmpty) {
                immutablePaths.add(pathBuffers[i].toImmutable())
            }
        }
        return InkFrame(
            timestampMs = timestampMs,
            selectedIndex = selectedIndex,
            layout = layout,
            radii = listOf(radii[0], radii[1], radii[2]),
            circles = circles,
            paths = immutablePaths,
            bridge = InkBridgeSnapshot(
                active = bridgeActive,
                fromSlot = bridgeFrom,
                toSlot = bridgeTo,
                waistX = bridgeXw,
                waistHalfWidth = bridgeW,
                alphaFrom = bridgeAlphaFrom,
                alphaTo = bridgeAlphaTo,
                isCrossTwo = bridgeIsCrossTwo,
            ),
            isAnimating = isAnimating,
        )
    }
}

class InkMotionEngine(
    initialLayout: InkDockLayout,
    initialSelectedIndex: Int = 0,
) {
    private class CarryBridge(
        var startW: Float,
        var startXw: Float,
        var startAlphaFrom: Float,
        var startAlphaTo: Float,
    )

    private class ActiveAnim(
        var t0Ms: Long,
        var durationMs: Float,
        var fromSlot: Int,
        var toSlot: Int,
        var isCrossTwo: Boolean,
        val startRadii: FloatArray,
        var carryBridge: CarryBridge?,
    )

    private class LastBridgeState {
        var active: Boolean = false
        var fromSlot: Int = 0
        var toSlot: Int = 0
        var xw: Float = 0f
        var w: Float = 0f
        var alphaFrom: Float = 0f
        var alphaTo: Float = 0f
        var isCrossTwo: Boolean = false

        fun clear() {
            active = false
        }
    }

    private class LastCuspState {
        var active: Boolean = false
        var slotIdx: Int = 0
        var dir: Float = 1f
        var ext: Float = 0f
        var tipR: Float = 0.85f
        var maxAlpha: Float = 0.68f

        fun clear() {
            active = false
        }
    }

    private enum class GhostKind { BRIDGE, CUSP }

    private class GhostSlot {
        var active: Boolean = false
        var kind: GhostKind = GhostKind.BRIDGE
        var t0Ms: Long = 0L
        var durationMs: Float = GHOST_DURATION_MS
        // BRIDGE fields
        var aIdx: Int = 0
        var bIdx: Int = 0
        var xw: Float = 0f
        var startW: Float = 0f
        var alphaA: Float = 0f
        var alphaB: Float = 0f
        var isCrossTwo: Boolean = false
        // CUSP fields
        var slotIdx: Int = 0
        var dir: Float = 1f
        var startExt: Float = 0f
        var startTipR: Float = 0.85f
        var maxAlpha: Float = 0.62f

        fun clear() {
            active = false
        }
    }

    private class BridgeBuildOut {
        var wx: Float = 0f
        var safeW: Float = 0f
        var effectiveAlpha1: Float = 0f
        var effectiveAlpha2: Float = 0f
    }

    var layout: InkDockLayout = initialLayout
        private set

    var selectedIndex: Int = initialSelectedIndex.coerceIn(0, 2)
        private set

    var reducedMotion: Boolean = false
        private set

    val isAnimating: Boolean
        get() = activeAnim != null || hasActiveGhosts()

    private val radii = FloatArray(3)
    private var activeAnim: ActiveAnim? = null
    private val lastBridge = LastBridgeState()
    private val lastCuspA = LastCuspState()
    private val lastCuspB = LastCuspState()
    private val ghostPool = Array(MAX_GHOSTS) { GhostSlot() }
    private val scratchFrame = MutableInkFrame()
    private val bridgeOut = BridgeBuildOut()

    init {
        if (layout.isValid) {
            radii[selectedIndex] = layout.radiusDp
        }
    }

    fun snapTo(index: Int) {
        val target = index.coerceIn(0, 2)
        selectedIndex = target
        activeAnim = null
        clearAllGhosts()
        lastBridge.clear()
        lastCuspA.clear()
        lastCuspB.clear()
        radii[0] = 0f
        radii[1] = 0f
        radii[2] = 0f
        if (layout.isValid) {
            radii[target] = layout.radiusDp
        }
    }

    fun setReducedMotion(enabled: Boolean, nowMs: Long) {
        if (reducedMotion == enabled) return
        reducedMotion = enabled
        if (enabled) {
            snapTo(selectedIndex)
        } else if (layout.isValid && !isAnimating) {
            // Ensure consistent resting radius
            snapTo(selectedIndex)
        }
    }

    fun updateLayout(newLayout: InkDockLayout, nowMs: Long) {
        if (newLayout == layout) return
        val oldLayout = layout
        if (oldLayout.isValid && isAnimating) {
            evaluateInto(nowMs, scratchFrame)
        }
        layout = newLayout
        if (!newLayout.isValid) {
            return
        }
        if (!oldLayout.isValid || !isAnimating || reducedMotion) {
            snapTo(selectedIndex)
            return
        }

        val ratio = if (oldLayout.radiusDp > 0.1f) {
            newLayout.radiusDp / oldLayout.radiusDp
        } else {
            1f
        }
        for (i in 0 until 3) {
            radii[i] *= ratio
        }
        activeAnim?.let { anim ->
            for (i in 0 until 3) {
                anim.startRadii[i] *= ratio
            }
            anim.carryBridge?.let { cb ->
                cb.startW *= ratio
                cb.startXw = remapX(cb.startXw, anim.fromSlot, anim.toSlot, oldLayout, newLayout)
            }
        }
        if (lastBridge.active) {
            lastBridge.w *= ratio
            lastBridge.xw = remapX(
                lastBridge.xw,
                lastBridge.fromSlot,
                lastBridge.toSlot,
                oldLayout,
                newLayout,
            )
        }
        if (lastCuspA.active) {
            lastCuspA.ext *= ratio
            lastCuspA.tipR *= ratio
        }
        if (lastCuspB.active) {
            lastCuspB.ext *= ratio
            lastCuspB.tipR *= ratio
        }
        for (g in ghostPool) {
            if (!g.active) continue
            when (g.kind) {
                GhostKind.BRIDGE -> {
                    g.startW *= ratio
                    g.xw = remapX(g.xw, g.aIdx, g.bIdx, oldLayout, newLayout)
                }
                GhostKind.CUSP -> {
                    g.startExt *= ratio
                    g.startTipR *= ratio
                }
            }
        }
    }

    fun select(targetIndex: Int, nowMs: Long) {
        val target = targetIndex.coerceIn(0, 2)
        if (reducedMotion || !layout.isValid) {
            snapTo(target)
            return
        }

        // Evaluate exact current contour at the interruption timestamp first
        if (isAnimating) {
            evaluateInto(nowMs, scratchFrame)
        }

        // Tapping current target while already targeting it is a no-op (no jump/restart)
        if (target == selectedIndex) {
            return
        }

        selectedIndex = target
        val startRadii = radii.copyOf()
        val othersSum = (0 until 3).fold(0f) { acc, i -> if (i == target) acc else acc + startRadii[i] }

        if (abs(startRadii[target] - layout.radiusDp) < 0.05f &&
            othersSum < 0.05f &&
            !lastBridge.active &&
            !lastCuspA.active &&
            !lastCuspB.active &&
            !hasActiveGhosts()
        ) {
            snapTo(target)
            return
        }

        // Select bridge source: prefer nearest sufficiently large non-target droplet
        var fromIndex = -1
        var bestScore = -1f
        for (i in 0 until 3) {
            if (i == target) continue
            val r = startRadii[i]
            if (r < 2f) continue
            val distBonus = if (abs(i - target) == 1) 1.22f else 1.0f
            val score = r * distBonus
            if (score > bestScore) {
                bestScore = score
                fromIndex = i
            }
        }
        if (fromIndex == -1) {
            fromIndex = if (target == 0) 1 else 0
        }

        val isCrossTwo = abs(target - fromIndex) == 2
        val durationMs = if (isCrossTwo) CROSS_DURATION_MS else ADJACENT_DURATION_MS

        var carryBridge: CarryBridge? = null
        if (lastBridge.active) {
            val samePair =
                (lastBridge.fromSlot == fromIndex && lastBridge.toSlot == target) ||
                    (lastBridge.fromSlot == target && lastBridge.toSlot == fromIndex)
            if (samePair && startRadii[fromIndex] > 8f && startRadii[target] > 8f) {
                val swapped = lastBridge.fromSlot == target && lastBridge.toSlot == fromIndex
                carryBridge = CarryBridge(
                    startW = lastBridge.w,
                    startXw = lastBridge.xw,
                    startAlphaFrom = if (swapped) lastBridge.alphaTo else lastBridge.alphaFrom,
                    startAlphaTo = if (swapped) lastBridge.alphaFrom else lastBridge.alphaTo,
                )
            } else {
                pushGhostBridge(
                    nowMs = nowMs,
                    aIdx = lastBridge.fromSlot,
                    bIdx = lastBridge.toSlot,
                    xw = lastBridge.xw,
                    startW = lastBridge.w,
                    alphaA = lastBridge.alphaFrom,
                    alphaB = lastBridge.alphaTo,
                    isCrossTwo = lastBridge.isCrossTwo,
                )
            }
        }

        // Preserve any active pre-connect / post-break cusps so p=0 contour never drops them
        if (lastCuspA.active) {
            pushGhostCusp(
                nowMs = nowMs,
                slotIdx = lastCuspA.slotIdx,
                dir = lastCuspA.dir,
                startExt = lastCuspA.ext,
                startTipR = lastCuspA.tipR,
                maxAlpha = lastCuspA.maxAlpha,
            )
        }
        if (lastCuspB.active) {
            pushGhostCusp(
                nowMs = nowMs,
                slotIdx = lastCuspB.slotIdx,
                dir = lastCuspB.dir,
                startExt = lastCuspB.ext,
                startTipR = lastCuspB.tipR,
                maxAlpha = lastCuspB.maxAlpha,
            )
        }

        lastBridge.clear()
        lastCuspA.clear()
        lastCuspB.clear()

        activeAnim = ActiveAnim(
            t0Ms = nowMs,
            durationMs = durationMs,
            fromSlot = fromIndex,
            toSlot = target,
            isCrossTwo = isCrossTwo,
            startRadii = startRadii,
            carryBridge = carryBridge,
        )
    }

    fun frame(nowMs: Long): InkFrame {
        evaluateInto(nowMs, scratchFrame)
        return scratchFrame.toImmutable()
    }

    internal fun fillFrame(nowMs: Long, out: MutableInkFrame): Boolean {
        return evaluateInto(nowMs, out)
    }

    internal fun step(nowMs: Long): Boolean {
        return evaluateInto(nowMs, scratchFrame)
    }

    private fun evaluateInto(nowMs: Long, out: MutableInkFrame): Boolean {
        out.timestampMs = nowMs
        out.selectedIndex = selectedIndex
        out.layout = layout
        out.resetPaths()
        out.bridgeActive = false

        if (!layout.isValid) {
            out.radii[0] = 0f
            out.radii[1] = 0f
            out.radii[2] = 0f
            out.isAnimating = false
            return false
        }

        if (reducedMotion) {
            snapTo(selectedIndex)
            out.radii[0] = radii[0]
            out.radii[1] = radii[1]
            out.radii[2] = radii[2]
            out.isAnimating = false
            return false
        }

        val slots = layout.slotsDp
        val cy = layout.cyDp
        val rMax = layout.radiusDp
        var keepRunning = false

        lastBridge.clear()
        lastCuspA.clear()
        lastCuspB.clear()

        val anim = activeAnim
        if (anim != null) {
            val p = clamp((nowMs - anim.t0Ms).toFloat() / anim.durationMs, 0f, 1f)
            val from = anim.fromSlot
            val to = anim.toSlot
            val isCrossTwo = anim.isCrossTwo
            val startRadii = anim.startRadii
            val carryBridge = anim.carryBridge

            // 1) Target droplet grows (0.00 -> 0.54 easeOutCubic, >0.46 damped settle wave)
            val growU = clamp(p / 0.54f, 0f, 1f)
            val growCurve = easeOutCubic(growU)
            val remainRatio = clamp(1f - startRadii[to] / max(rMax, 1f), 0f, 1f)
            val settleWave = if (p > 0.46f) {
                (sin(((p - 0.46f) / 0.54f) * PI * 1.45) *
                    exp(-3.4 * (p - 0.46f)) *
                    0.042 * rMax * remainRatio).toFloat()
            } else {
                0f
            }
            radii[to] = clamp(
                lerp(startRadii[to], rMax, growCurve) + settleWave,
                0f,
                rMax * 1.045f,
            )

            // 2) Source droplet drains smoothly to 0 by p = 0.88
            val drainDelay = if (carryBridge != null) 0.04f else 0.15f
            val drainU = clamp((p - drainDelay) / (0.88f - drainDelay), 0f, 1f)
            radii[from] = max(0f, startRadii[from] * (1f - easeInOutQuad(drainU)))

            // 3) Third droplet (if any from rapid taps) shrinks to 0 by p = 0.48
            for (i in 0 until 3) {
                if (i == from || i == to) continue
                if (startRadii[i] > 0.001f) {
                    val fadeU = clamp(p / 0.48f, 0f, 1f)
                    radii[i] = max(0f, startRadii[i] * (1f - easeOutQuad(fadeU)))
                } else {
                    radii[i] = 0f
                }
            }

            // 4) Pinched-waist bridge & teardrop cusps
            val r1 = radii[from]
            val r2 = radii[to]
            val x1 = slots[from]
            val x2 = slots[to]
            val dir = if (x2 >= x1) 1f else -1f
            val dist = abs(x2 - x1)
            val clearGap = dist - r1 - r2

            val sizeBias = r1 / max(r1 + r2, 1f)
            val targetXw = x1 + dir * (r1 + max(clearGap, 0f) * clamp(0.28f + 0.44f * sizeBias, 0.26f, 0.74f))

            val pReachStart = if (carryBridge != null) 0f else 0.09f
            val pConnect = if (carryBridge != null) 0f else if (isCrossTwo) 0.21f else 0.19f
            val pBreak = if (isCrossTwo) 0.48f else 0.60f
            val pRetractEnd = if (isCrossTwo) 0.69f else 0.83f

            if (r1 > 3.5f && r2 > 3.5f && clearGap > 2f) {
                if (p >= pReachStart && p < pConnect) {
                    // Phase A: opposing cusps reach out toward contact point
                    val ru = clamp((p - pReachStart) / max(pConnect - pReachStart, 0.01f), 0f, 1f)
                    val reachEase = easeInQuad(ru)
                    val ext1 = max(0f, (targetXw - x1) * dir - r1) * reachEase
                    val ext2 = max(0f, (x2 - targetXw) * dir - r2) * reachEase
                    val maxA = if (isCrossTwo) 0.56f else 0.72f

                    emitCusp(out, InkShapeKind.CUSP, from, x1, cy, r1, dir, ext1, 0.85f, maxA, lastCuspA)
                    emitCusp(out, InkShapeKind.CUSP, to, x2, cy, r2, -dir, ext2, 0.85f, maxA, lastCuspB)
                } else if (p >= pConnect && p <= pBreak) {
                    // Phase B: pinched-waist G1 cubic Bezier bridge
                    val bp = clamp((p - pConnect) / max(pBreak - pConnect, 0.01f), 0f, 1f)
                    val peakFactor = if (isCrossTwo) 0.145f else 0.385f
                    val peakCap = if (isCrossTwo) 3.2f else 9.2f
                    val peakW = min(min(r1, r2) * peakFactor, peakCap)

                    val env = when {
                        carryBridge != null -> (1f - bp).pow(1.25f)
                        bp < 0.26f -> easeOutQuad(bp / 0.26f)
                        else -> (1f - (bp - 0.26f) / 0.74f).pow(1.32f)
                    }

                    val minW = if (isCrossTwo) 0.65f else 0.9f
                    val wBase = minW + max(0f, peakW - minW) * env
                    val aLo = if (isCrossTwo) 0.34f else 0.44f
                    val aHi = if (isCrossTwo) 0.66f else 0.96f
                    val alphaBase = lerp(aLo, aHi, env)

                    val w: Float
                    val xw: Float
                    val alpha1: Float
                    val alpha2: Float
                    if (carryBridge != null) {
                        val blendW = easeOutQuad(clamp(bp / 0.25f, 0f, 1f))
                        val blendXw = easeOutQuad(clamp(bp / 0.30f, 0f, 1f))
                        w = lerp(carryBridge.startW, wBase, blendW)
                        xw = lerp(carryBridge.startXw, targetXw, blendXw)
                        alpha1 = lerp(carryBridge.startAlphaFrom, alphaBase, blendW)
                        alpha2 = lerp(carryBridge.startAlphaTo, alphaBase, blendW)
                    } else {
                        w = wBase
                        xw = targetXw
                        alpha1 = alphaBase
                        alpha2 = alphaBase
                    }

                    val buf = out.acquirePath()
                    if (buf != null && buildBridgePath(
                            buf = buf,
                            kind = InkShapeKind.BRIDGE,
                            slot1 = from,
                            x1 = x1,
                            r1 = r1,
                            slot2 = to,
                            x2 = x2,
                            r2 = r2,
                            cy = cy,
                            xw = xw,
                            w = w,
                            alpha1 = alpha1,
                            alpha2 = alpha2,
                            isCrossTwo = isCrossTwo,
                            outMeta = bridgeOut,
                        )
                    ) {
                        lastBridge.active = true
                        lastBridge.fromSlot = from
                        lastBridge.toSlot = to
                        lastBridge.xw = bridgeOut.wx
                        lastBridge.w = bridgeOut.safeW
                        lastBridge.alphaFrom = bridgeOut.effectiveAlpha1
                        lastBridge.alphaTo = bridgeOut.effectiveAlpha2
                        lastBridge.isCrossTwo = isCrossTwo

                        out.bridgeActive = true
                        out.bridgeFrom = from
                        out.bridgeTo = to
                        out.bridgeXw = bridgeOut.wx
                        out.bridgeW = bridgeOut.safeW
                        out.bridgeAlphaFrom = bridgeOut.effectiveAlpha1
                        out.bridgeAlphaTo = bridgeOut.effectiveAlpha2
                        out.bridgeIsCrossTwo = isCrossTwo
                    } else if (buf != null) {
                        out.discardLastPath()
                    }
                } else if (p > pBreak && p < pRetractEnd) {
                    // Phase C: snap-break and bilateral cusp retraction
                    val tu = clamp((p - pBreak) / max(pRetractEnd - pBreak, 0.01f), 0f, 1f)
                    val remain = 1f - easeOutQuart(tu)
                    val maxTail = if (isCrossTwo) rMax * 1.35f else clearGap
                    val fullExt1 = min(max(0f, (targetXw - x1) * dir - r1), maxTail)
                    val fullExt2 = min(max(0f, (x2 - targetXw) * dir - r2), maxTail)
                    val ext1 = fullExt1 * remain
                    val ext2 = fullExt2 * remain
                    val tipR = lerp(0.85f, 0.45f, tu)
                    val maxA = if (isCrossTwo) 0.54f else 0.68f

                    emitCusp(out, InkShapeKind.CUSP, from, x1, cy, r1, dir, ext1, tipR, maxA, lastCuspA)
                    emitCusp(out, InkShapeKind.CUSP, to, x2, cy, r2, -dir, ext2, tipR, maxA, lastCuspB)
                }
            }

            if (p < 1f) {
                keepRunning = true
            } else {
                activeAnim = null
                radii[0] = 0f
                radii[1] = 0f
                radii[2] = 0f
                radii[to] = rMax
            }
        }

        // 5) Multi-ghost retraction pool for interrupted bridges & cusps
        for (g in ghostPool) {
            if (!g.active) continue
            val gu = clamp((nowMs - g.t0Ms).toFloat() / g.durationMs, 0f, 1f)
            if (gu >= 1f) {
                g.clear()
                continue
            }
            when (g.kind) {
                GhostKind.BRIDGE -> {
                    val xa = slots[g.aIdx]
                    val xb = slots[g.bIdx]
                    val ra = radii[g.aIdx]
                    val rb = radii[g.bIdx]
                    val gDir = if (xb >= xa) 1f else -1f
                    var drewGhost = false

                    if (gu <= GHOST_BRIDGE_PINCH_END) {
                        val pu = gu / GHOST_BRIDGE_PINCH_END
                        val w = lerp(g.startW, 0.36f, easeInQuad(pu))
                        val buf = out.acquirePath()
                        if (buf != null && buildBridgePath(
                                buf = buf,
                                kind = InkShapeKind.GHOST_BRIDGE,
                                slot1 = g.aIdx,
                                x1 = xa,
                                r1 = ra,
                                slot2 = g.bIdx,
                                x2 = xb,
                                r2 = rb,
                                cy = cy,
                                xw = g.xw,
                                w = w,
                                alpha1 = g.alphaA,
                                alpha2 = g.alphaB,
                                isCrossTwo = g.isCrossTwo,
                                outMeta = bridgeOut,
                            )
                        ) {
                            drewGhost = true
                        } else if (buf != null) {
                            out.discardLastPath()
                        }
                    }

                    if (!drewGhost) {
                        val tu = clamp(
                            (gu - GHOST_BRIDGE_PINCH_END) / (1f - GHOST_BRIDGE_PINCH_END),
                            0f,
                            1f,
                        )
                        val remain = (1f - tu).pow(2.4f)
                        val fullExtA = max(0f, (g.xw - xa) * gDir - ra)
                        val fullExtB = max(0f, (xb - g.xw) * gDir - rb)
                        val extA = fullExtA * remain
                        val extB = fullExtB * remain
                        val tipR = lerp(0.55f, 0.45f, tu)
                        val maxA = if (g.isCrossTwo) 0.54f else 0.62f
                        if (ra >= 3f && extA > 0.5f) {
                            emitCusp(out, InkShapeKind.GHOST_CUSP, g.aIdx, xa, cy, ra, gDir, extA, tipR, maxA, null)
                        }
                        if (rb >= 3f && extB > 0.5f) {
                            emitCusp(out, InkShapeKind.GHOST_CUSP, g.bIdx, xb, cy, rb, -gDir, extB, tipR, maxA, null)
                        }
                    }
                    keepRunning = true
                }
                GhostKind.CUSP -> {
                    val remain = 1f - easeOutCubic(gu)
                    val ext = g.startExt * remain
                    val tipR = lerp(g.startTipR, 0.45f, gu)
                    val xc = slots[g.slotIdx]
                    val rc = radii[g.slotIdx]
                    if (rc >= 3f && ext > 0.5f) {
                        emitCusp(
                            out = out,
                            kind = InkShapeKind.GHOST_CUSP,
                            slotIdx = g.slotIdx,
                            xc = xc,
                            cy = cy,
                            r = rc,
                            dir = g.dir,
                            ext = ext,
                            tipR = tipR,
                            maxAlpha = g.maxAlpha,
                            record = null,
                        )
                    }
                    keepRunning = true
                }
            }
        }

        if (!keepRunning) {
            // Final resting invariant: exact single circle at selectedIndex, zero residual bridges
            radii[0] = 0f
            radii[1] = 0f
            radii[2] = 0f
            radii[selectedIndex] = rMax
            out.resetPaths()
            out.bridgeActive = false
            lastBridge.clear()
            lastCuspA.clear()
            lastCuspB.clear()
            clearAllGhosts()
        }

        out.radii[0] = radii[0]
        out.radii[1] = radii[1]
        out.radii[2] = radii[2]
        out.isAnimating = keepRunning
        return keepRunning
    }

    private fun emitCusp(
        out: MutableInkFrame,
        kind: InkShapeKind,
        slotIdx: Int,
        xc: Float,
        cy: Float,
        r: Float,
        dir: Float,
        ext: Float,
        tipR: Float,
        maxAlpha: Float,
        record: LastCuspState?,
    ) {
        val buf = out.acquirePath() ?: return
        if (buildCuspPath(buf, kind, slotIdx, xc, cy, r, dir, ext, tipR, maxAlpha)) {
            if (record != null) {
                record.active = true
                record.slotIdx = slotIdx
                record.dir = dir
                record.ext = ext
                record.tipR = tipR
                record.maxAlpha = maxAlpha
            }
        } else {
            out.discardLastPath()
        }
    }

    private fun pushGhostBridge(
        nowMs: Long,
        aIdx: Int,
        bIdx: Int,
        xw: Float,
        startW: Float,
        alphaA: Float,
        alphaB: Float,
        isCrossTwo: Boolean,
    ) {
        val slot = allocateGhostSlot(nowMs)
        slot.active = true
        slot.kind = GhostKind.BRIDGE
        slot.t0Ms = nowMs
        slot.durationMs = GHOST_DURATION_MS
        slot.aIdx = aIdx
        slot.bIdx = bIdx
        slot.xw = xw
        slot.startW = startW
        slot.alphaA = alphaA
        slot.alphaB = alphaB
        slot.isCrossTwo = isCrossTwo
    }

    private fun pushGhostCusp(
        nowMs: Long,
        slotIdx: Int,
        dir: Float,
        startExt: Float,
        startTipR: Float,
        maxAlpha: Float,
    ) {
        val slot = allocateGhostSlot(nowMs)
        slot.active = true
        slot.kind = GhostKind.CUSP
        slot.t0Ms = nowMs
        slot.durationMs = GHOST_DURATION_MS
        slot.slotIdx = slotIdx
        slot.dir = dir
        slot.startExt = startExt
        slot.startTipR = startTipR
        slot.maxAlpha = maxAlpha
    }

    private fun allocateGhostSlot(nowMs: Long): GhostSlot {
        var bestOldest = ghostPool[0]
        var highestProgress = -1f
        for (g in ghostPool) {
            if (!g.active) return g
            val prog = (nowMs - g.t0Ms).toFloat() / g.durationMs
            if (prog > highestProgress) {
                highestProgress = prog
                bestOldest = g
            }
        }
        return bestOldest
    }

    private fun hasActiveGhosts(): Boolean {
        for (g in ghostPool) {
            if (g.active) return true
        }
        return false
    }

    private fun clearAllGhosts() {
        for (g in ghostPool) {
            g.clear()
        }
    }

    private fun remapX(
        oldX: Float,
        aIdx: Int,
        bIdx: Int,
        oldLayout: InkDockLayout,
        newLayout: InkDockLayout,
    ): Float {
        val oldA = oldLayout.slotsDp[aIdx]
        val oldB = oldLayout.slotsDp[bIdx]
        val span = oldB - oldA
        val u = if (abs(span) > 0.1f) (oldX - oldA) / span else 0.5f
        val newA = newLayout.slotsDp[aIdx]
        val newB = newLayout.slotsDp[bIdx]
        return newA + u * (newB - newA)
    }

    companion object {
        private const val ADJACENT_DURATION_MS: Float = 420f
        private const val CROSS_DURATION_MS: Float = 450f
        private const val GHOST_DURATION_MS: Float = 115f
        private const val GHOST_BRIDGE_PINCH_END: Float = 0.35f
        private const val MAX_GHOSTS: Int = 8

        /**
         * Builds a G1-tangent-continuous pinched-waist bridge with uniform CLOCKWISE winding
         * (canonicalized left-to-right so NonZero fill never cancels overlapping clockwise circles).
         */
        private fun buildBridgePath(
            buf: InkPathBuffer,
            kind: InkShapeKind,
            slot1: Int,
            x1: Float,
            r1: Float,
            slot2: Int,
            x2: Float,
            r2: Float,
            cy: Float,
            xw: Float,
            w: Float,
            alpha1: Float,
            alpha2: Float,
            isCrossTwo: Boolean,
            outMeta: BridgeBuildOut,
        ): Boolean {
            if (!x1.isFinite() || !r1.isFinite() || !x2.isFinite() || !r2.isFinite() ||
                !cy.isFinite() || !xw.isFinite() || !w.isFinite() ||
                !alpha1.isFinite() || !alpha2.isFinite()
            ) {
                return false
            }
            if (r1 < 3f || r2 < 3f || w < 0.35f) return false

            val swapped = x2 < x1
            val lx = if (swapped) x2 else x1
            val lr = if (swapped) r2 else r1
            val lAlpha = if (swapped) alpha2 else alpha1
            val rx = if (swapped) x1 else x2
            val rr = if (swapped) r1 else r2
            val rAlpha = if (swapped) alpha1 else alpha2

            val dist = rx - lx
            if (dist <= lr + rr + 1f) return false

            val safeW = min(w, min(lr, rr) * 0.78f - 1.1f)
            if (safeW < 0.35f) return false

            val minA1 = asin(clamp((safeW + 1.1f) / lr, 0.12f, 0.92f).toDouble()).toFloat()
            val minA2 = asin(clamp((safeW + 1.1f) / rr, 0.12f, 0.92f).toDouble()).toFloat()
            val a1 = clamp(max(lAlpha, minA1), 0.24f, 1.18f)
            val a2 = clamp(max(rAlpha, minA2), 0.24f, 1.18f)

            val cos1Raw = cos(a1.toDouble()).toFloat()
            val sin1Raw = sin(a1.toDouble()).toFloat()
            val cos2Raw = cos(a2.toDouble()).toFloat()
            val sin2Raw = sin(a2.toDouble()).toFloat()

            val p1x = lx + lr * cos1Raw
            val p1yTop = cy - lr * sin1Raw
            val p1yBot = cy + lr * sin1Raw

            val p2x = rx - rr * cos2Raw
            val p2yTop = cy - rr * sin2Raw
            val p2yBot = cy + rr * sin2Raw

            val loX = min(p1x, p2x) + 2.5f
            val hiX = max(p1x, p2x) - 2.5f
            if (loX >= hiX) return false
            val wx = clamp(xw, loX, hiX)

            val dx1 = abs(wx - p1x)
            val dy1 = (cy - safeW) - p1yTop
            val dx2 = abs(p2x - wx)
            val dy2 = (cy - safeW) - p2yTop
            if (dy1 <= 0.2f || dy2 <= 0.2f) return false

            val cos1 = max(cos1Raw, 0.18f)
            val sin1 = max(sin1Raw, 0.18f)
            val cos2 = max(cos2Raw, 0.18f)
            val sin2 = max(sin2Raw, 0.18f)

            val k = if (isCrossTwo) 0.44f else 0.56f
            val h1 = min((dy1 / cos1) * 0.84f, (dx1 / sin1) * k)
            val h2 = min((dy2 / cos2) * 0.84f, (dx2 / sin2) * k)

            val c1ax = p1x + h1 * sin1Raw
            val c1ayTop = p1yTop + h1 * cos1Raw
            val c1ayBot = p1yBot - h1 * cos1Raw

            val waistTension = if (isCrossTwo) 0.56f else 0.44f
            val c1bx = wx - dx1 * waistTension
            val c2ax = wx + dx2 * waistTension

            val c2bx = p2x - h2 * sin2Raw
            val c2byTop = p2yTop + h2 * cos2Raw
            val c2byBot = p2yBot - h2 * cos2Raw

            val wyTop = cy - safeW
            val wyBot = cy + safeW

            if (!c1ax.isFinite() || !c1ayTop.isFinite() || !c2bx.isFinite() || !c2byTop.isFinite()) {
                return false
            }

            outMeta.wx = wx
            outMeta.safeW = safeW
            outMeta.effectiveAlpha1 = if (swapped) a2 else a1
            outMeta.effectiveAlpha2 = if (swapped) a1 else a2

            buf.reset(
                kind = kind,
                slotA = slot1,
                slotB = slot2,
                waistX = wx,
                waistHalfWidth = safeW,
                alphaA = outMeta.effectiveAlpha1,
                alphaB = outMeta.effectiveAlpha2,
            )
            // Always clockwise (left-top -> waist-top -> right-top -> right-center -> right-bot -> waist-bot -> left-bot -> left-center)
            buf.moveTo(p1x, p1yTop)
            buf.cubicTo(c1ax, c1ayTop, c1bx, wyTop, wx, wyTop)
            buf.cubicTo(c2ax, wyTop, c2bx, c2byTop, p2x, p2yTop)
            buf.lineTo(rx, cy)
            buf.lineTo(p2x, p2yBot)
            buf.cubicTo(c2bx, c2byBot, c2ax, wyBot, wx, wyBot)
            buf.cubicTo(c1bx, wyBot, c1ax, c1ayBot, p1x, p1yBot)
            buf.lineTo(lx, cy)
            buf.close()
            return true
        }

        /**
         * Builds a rounded-tip teardrop cusp with uniform CLOCKWISE winding for both dir > 0 and dir < 0.
         */
        private fun buildCuspPath(
            buf: InkPathBuffer,
            kind: InkShapeKind,
            slotIdx: Int,
            xc: Float,
            cy: Float,
            r: Float,
            dir: Float,
            ext: Float,
            tipR: Float,
            maxAlpha: Float,
        ): Boolean {
            if (!xc.isFinite() || !cy.isFinite() || !r.isFinite() || !ext.isFinite() || !tipR.isFinite()) {
                return false
            }
            if (r < 3f || ext <= 0.5f) return false

            val rt = clamp(tipR, 0.45f, min(1.8f, r * 0.32f))
            val reachRatio = clamp(ext / max(r * 1.1f, 1f), 0f, 1f)
            var alpha = clamp(0.24f + (maxAlpha - 0.24f) * reachRatio, 0.22f, maxAlpha)

            if (r * sin(alpha.toDouble()).toFloat() < rt + 0.85f) {
                alpha = min(1.12f, asin(clamp((rt + 0.85f) / r, 0.12f, 0.92f).toDouble()).toFloat())
            }

            val cosARaw = cos(alpha.toDouble()).toFloat()
            val sinARaw = sin(alpha.toDouble()).toFloat()

            val px = xc + dir * r * cosARaw
            val pyTop = cy - r * sinARaw
            val pyBot = cy + r * sinARaw
            val xtip = xc + dir * (r + ext)

            val dx = abs(xtip - px)
            val dy = (cy - rt) - pyTop
            if (dx < 0.7f || dy < 0.35f) return false

            val cosA = max(cosARaw, 0.18f)
            val sinA = max(sinARaw, 0.18f)
            val h = min((dy / cosA) * 0.8f, (dx / sinA) * 0.46f)

            val c1x = px + dir * h * sinARaw
            val c1yTop = pyTop + h * cosARaw
            val c1yBot = pyBot - h * cosARaw
            val c2x = xtip - dir * dx * 0.48f

            if (!c1x.isFinite() || !c1yTop.isFinite() || !c2x.isFinite()) return false

            buf.reset(kind = kind, slotA = slotIdx, slotB = slotIdx, alphaA = alpha)
            if (dir >= 0f) {
                // Clockwise: top -> right-tip top -> CW +180 arc -> right-tip bot -> bot -> center
                buf.moveTo(px, pyTop)
                buf.cubicTo(c1x, c1yTop, c2x, cy - rt, xtip, cy - rt)
                buf.arcTo(xtip, cy, rt, -90f, 180f)
                buf.cubicTo(c2x, cy + rt, c1x, c1yBot, px, pyBot)
                buf.lineTo(xc, cy)
                buf.close()
            } else {
                // Clockwise: bot -> left-tip bot -> CW +180 arc -> left-tip top -> top -> center
                buf.moveTo(px, pyBot)
                buf.cubicTo(c1x, c1yBot, c2x, cy + rt, xtip, cy + rt)
                buf.arcTo(xtip, cy, rt, 90f, 180f)
                buf.cubicTo(c2x, cy - rt, c1x, c1yTop, px, pyTop)
                buf.lineTo(xc, cy)
                buf.close()
            }
            return true
        }
    }
}

private fun clamp(v: Float, lo: Float, hi: Float): Float = max(lo, min(hi, v))
private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
private fun easeOutCubic(t: Float): Float {
    val inv = 1f - t
    return 1f - inv * inv * inv
}

private fun easeOutQuart(t: Float): Float {
    val inv = 1f - t
    val inv2 = inv * inv
    return 1f - inv2 * inv2
}

private fun easeInQuad(t: Float): Float = t * t
private fun easeOutQuad(t: Float): Float {
    val inv = 1f - t
    return 1f - inv * inv
}

private fun easeInOutQuad(t: Float): Float =
    if (t < 0.5f) 2f * t * t else 1f - (-2f * t + 2f).let { it * it } * 0.5f
