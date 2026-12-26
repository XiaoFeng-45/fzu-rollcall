package cn.fzu.rollcall.ui

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import cn.fzu.rollcall.ui.theme.RollcallTheme
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.roundToLong

private val InkDockLabels = listOf("首页", "历史", "设置")

private val LightPillBg = Color(0xFFFFFFFF)
private val LightPillBorder = Color(0xFF171719).copy(alpha = 0.075f)
private val LightInkFill = Color(0xFF171719)
private val LightGlyphUnselected = Color(0xFF171719).copy(alpha = 0.72f)
private val LightGlyphSelected = Color(0xFFFFFFFF)
private val LightPillShadow = Color(0x2A171719)

private val DarkPillBg = Color(0xFF1E1E22)
private val DarkPillBorder = Color(0xFFFFFFFF).copy(alpha = 0.10f)
private val DarkInkFill = Color(0xFFF3F1EC)
private val DarkGlyphUnselected = Color(0xFFF3F1EC).copy(alpha = 0.70f)
private val DarkGlyphSelected = Color(0xFF171719)
private val DarkPillShadow = Color(0x55000000)

private class DockClockState {
    var virtualTimeMs: Long = 0L
    var hasPreviousSelection: Boolean = false
}

/**
 * 底部悬浮液态墨滴导航栏（InkDock）：
 * 驱动 InkMotionEngine 逐帧计算粘滞熔合轮廓并绘制反色裁剪图标，同时响应系统减弱动效设置。
 */
@Composable
fun InkDock(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasSelection = selectedIndex in InkDockLabels.indices
    val clampedIndex = selectedIndex.coerceIn(0, InkDockLabels.lastIndex)
    val density = LocalDensity.current
    val darkTheme = RollcallTheme.isDark
    val systemAnimDisabled = rememberSystemAnimatorDisabled()

    val navBarBottomDp = with(density) {
        WindowInsets.navigationBars.getBottom(this).toDp()
    }
    val bottomMarginDp = if (navBarBottomDp > 18.dp) navBarBottomDp else 18.dp

    val textMeasurer = rememberTextMeasurer()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = bottomMarginDp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val availWidthDp = if (constraints.hasBoundedWidth) maxWidth.value else 390f
        val isNarrow = availWidthDp < InkDockLayout.NARROW_BREAKPOINT_DP
        val labelSizeSp = if (isNarrow) 9.5f else 10.5f

        val labelStyle = remember(labelSizeSp) {
            TextStyle(
                fontSize = labelSizeSp.sp,
                fontWeight = FontWeight(620),
                letterSpacing = 0.02.em,
            )
        }

        val labelLayouts = remember(textMeasurer, labelStyle, density) {
            InkDockLabels.map { label ->
                textMeasurer.measure(
                    text = label,
                    style = labelStyle,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        val maxLabelWidthDp = remember(labelLayouts, density) {
            var maxW = 0f
            for (res in labelLayouts) {
                maxW = max(maxW, res.size.width.toFloat())
            }
            maxW / density.density
        }

        val maxLabelHeightDp = remember(labelLayouts, density) {
            var maxH = 0f
            for (res in labelLayouts) {
                maxH = max(maxH, res.size.height.toFloat())
            }
            maxH / density.density
        }

        val layout = remember(availWidthDp, density.fontScale, maxLabelWidthDp, maxLabelHeightDp) {
            InkDockLayout.compute(
                screenWidthDp = availWidthDp,
                fontScale = density.fontScale,
                measuredLabelWidthDp = maxLabelWidthDp,
                measuredLabelHeightDp = maxLabelHeightDp,
            )
        }

        val clockState = remember { DockClockState() }
        val engine = remember { InkMotionEngine(layout, clampedIndex) }
        val drawFrame = remember { MutableInkFrame() }
        val drawVersion = remember { mutableLongStateOf(0L) }

        // Synchronously align layout geometry before draw on resize/density/fontScale changes
        remember(layout) {
            engine.updateLayout(layout, clockState.virtualTimeMs)
        }

        LaunchedEffect(selectedIndex, systemAnimDisabled, layout) {
            if (!hasSelection) {
                clockState.hasPreviousSelection = false
                engine.setReducedMotion(true, clockState.virtualTimeMs)
                drawVersion.longValue = drawVersion.longValue + 1L
                return@LaunchedEffect
            }
            if (!clockState.hasPreviousSelection) {
                // An unresolved destination is not a selected tab. The first known tab
                // must appear settled rather than animate from an invented previous tab.
                engine.setReducedMotion(true, clockState.virtualTimeMs)
                engine.select(clampedIndex, clockState.virtualTimeMs)
                clockState.hasPreviousSelection = true
            }
            val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
            val reduced = systemAnimDisabled || scale <= 0f
            engine.setReducedMotion(reduced, clockState.virtualTimeMs)
            engine.updateLayout(layout, clockState.virtualTimeMs)
            engine.select(clampedIndex, clockState.virtualTimeMs)
            drawVersion.longValue = drawVersion.longValue + 1L

            if (!engine.isAnimating) {
                return@LaunchedEffect
            }

            var prevFrameNanos = -1L
            while (engine.isAnimating) {
                val frameNanos = withFrameNanos { it }
                val liveScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                if (systemAnimDisabled || liveScale <= 0f) {
                    engine.setReducedMotion(true, clockState.virtualTimeMs)
                    drawVersion.longValue = drawVersion.longValue + 1L
                    break
                }
                if (prevFrameNanos >= 0L) {
                    val deltaNanos = max(0L, frameNanos - prevFrameNanos)
                    val scaledDeltaMs = ((deltaNanos / 1_000_000.0) / liveScale.toDouble()).roundToLong()
                    clockState.virtualTimeMs += max(0L, scaledDeltaMs)
                }
                prevFrameNanos = frameNanos

                val keepRunning = engine.step(clockState.virtualTimeMs)
                drawVersion.longValue = drawVersion.longValue + 1L
                if (!keepRunning) {
                    break
                }
            }
        }

        val pillBg = if (darkTheme) DarkPillBg else LightPillBg
        val pillBorder = if (darkTheme) DarkPillBorder else LightPillBorder
        val inkFill = if (darkTheme) DarkInkFill else LightInkFill
        val glyphUnselected = if (darkTheme) DarkGlyphUnselected else LightGlyphUnselected
        val glyphSelected = if (darkTheme) DarkGlyphSelected else LightGlyphSelected
        val pillShadow = if (darkTheme) DarkPillShadow else LightPillShadow

        val hairlineWidth = with(density) { max(1f, density.density * 0.75f).toDp() }

        Box(
            modifier = Modifier
                .size(width = layout.widthDp.dp, height = layout.heightDp.dp)
                .shadow(
                    elevation = 14.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = pillShadow,
                    spotColor = pillShadow,
                )
                .clip(CircleShape)
                .background(pillBg, CircleShape)
                .border(hairlineWidth, pillBorder, CircleShape),
        ) {
            // Single Canvas layer: dark glyphs -> ink droplet/bridge/cusps -> clipped white glyphs
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val pxPerDp = this.density
                        val iconPx = layout.iconSizeDp * pxPerDp
                        val iconStrokeWidth = iconPx * (1.85f / 24f)
                        val iconStroke = Stroke(
                            width = iconStrokeWidth,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        )
                        val iconPaths = buildDockIconPaths(iconPx)
                        val inkPath = Path().apply { fillType = PathFillType.NonZero }

                        val slotCentersX = FloatArray(3) { i -> layout.slotsDp[i] * pxPerDp }
                        val iconTopY = layout.iconCenterYDp * pxPerDp - iconPx * 0.5f
                        val labelTopsY = FloatArray(3) { i ->
                            val res = labelLayouts[i]
                            if (layout.useExactBaseline) {
                                (layout.cyDp + layout.labelBaselineOffsetDp) * pxPerDp - res.firstBaseline
                            } else {
                                layout.labelCenterYDp * pxPerDp - res.size.height * 0.5f
                            }
                        }
                        val labelLeftsX = FloatArray(3) { i ->
                            slotCentersX[i] - labelLayouts[i].size.width * 0.5f
                        }

                        onDrawBehind {
                            // Read animation tick strictly in draw phase
                            @Suppress("UNUSED_VARIABLE")
                            val tick = drawVersion.longValue
                            if (!layout.isValid) return@onDrawBehind

                            if (hasSelection) {
                                engine.fillFrame(clockState.virtualTimeMs, drawFrame)
                                rebuildComposeInkPath(inkPath, drawFrame, pxPerDp)
                            } else {
                                inkPath.reset()
                            }

                            // 1) Unselected dark icons & labels
                            drawDockGlyphs(
                                iconPaths = iconPaths,
                                iconStroke = iconStroke,
                                iconPx = iconPx,
                                iconTopY = iconTopY,
                                slotCentersX = slotCentersX,
                                labelLayouts = labelLayouts,
                                labelLeftsX = labelLeftsX,
                                labelTopsY = labelTopsY,
                                color = glyphUnselected,
                            )

                            if (!hasSelection) return@onDrawBehind

                            // 2) Solid ink circles + G1 bridge + cusps + ghosts
                            drawPath(path = inkPath, color = inkFill)

                            // 3) Selected inverted icons & labels clipped cleanly to ink silhouette
                            clipPath(path = inkPath) {
                                drawDockGlyphs(
                                    iconPaths = iconPaths,
                                    iconStroke = iconStroke,
                                    iconPx = iconPx,
                                    iconTopY = iconTopY,
                                    slotCentersX = slotCentersX,
                                    labelLayouts = labelLayouts,
                                    labelLeftsX = labelLeftsX,
                                    labelTopsY = labelTopsY,
                                    color = glyphSelected,
                                )
                            }
                        }
                    },
            )

            // Canvas 槽位从左到右排列，点击与无障碍目标沿用同一物理顺序。
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .selectableGroup(),
                ) {
                    InkDockLabels.forEachIndexed { index, label ->
                        val isSelected = hasSelection && index == selectedIndex
                        val interactionSource = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .semantics {
                                    contentDescription = label
                                }
                                .selectable(
                                    selected = isSelected,
                                    onClick = { onSelect(index) },
                                    role = Role.Tab,
                                    interactionSource = interactionSource,
                                    indication = null,
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberSystemAnimatorDisabled(): Boolean {
    val context = LocalContext.current
    fun readDisabled(): Boolean = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) <= 0f
    }.getOrDefault(false)

    var disabled by remember(context) { mutableStateOf(readDisabled()) }

    DisposableEffect(context) {
        val resolver = context.contentResolver
        val uri = runCatching {
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        }.getOrNull()
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                disabled = readDisabled()
            }
        }
        val registered = if (uri != null) {
            runCatching {
                resolver.registerContentObserver(uri, false, observer)
                true
            }.getOrDefault(false)
        } else {
            false
        }
        disabled = readDisabled()
        onDispose {
            if (registered) {
                runCatching { resolver.unregisterContentObserver(observer) }
            }
        }
    }
    return disabled
}

private fun DrawScope.drawDockGlyphs(
    iconPaths: Array<Path>,
    iconStroke: Stroke,
    iconPx: Float,
    iconTopY: Float,
    slotCentersX: FloatArray,
    labelLayouts: List<TextLayoutResult>,
    labelLeftsX: FloatArray,
    labelTopsY: FloatArray,
    color: Color,
) {
    val halfIcon = iconPx * 0.5f
    for (i in 0 until 3) {
        translate(left = slotCentersX[i] - halfIcon, top = iconTopY) {
            drawPath(path = iconPaths[i], color = color, style = iconStroke)
        }
        drawText(
            textLayoutResult = labelLayouts[i],
            color = color,
            topLeft = Offset(labelLeftsX[i], labelTopsY[i]),
        )
    }
}

private fun rebuildComposeInkPath(
    target: Path,
    frame: MutableInkFrame,
    pxPerDp: Float,
) {
    target.rewind()
    val slots = frame.layout.slotsDp
    val cyPx = frame.layout.cyDp * pxPerDp

    // Add active slot circles with explicit CLOCKWISE winding to match bridges & cusps
    for (i in 0 until 3) {
        val rDp = frame.radii[i]
        if (rDp > 0.05f) {
            val cxPx = slots[i] * pxPerDp
            val rPx = rDp * pxPerDp
            val rect = Rect(cxPx - rPx, cyPx - rPx, cxPx + rPx, cyPx + rPx)
            target.moveTo(cxPx + rPx, cyPx)
            target.arcTo(rect, 0f, 180f, false)
            target.arcTo(rect, 180f, 180f, false)
            target.close()
        }
    }

    // Replay all closed clockwise bridges, cusps, and retracting ghosts from engine
    for (pIdx in 0 until frame.activePathCount) {
        val buf = frame.pathBuffers[pIdx]
        if (!buf.isNotEmpty) continue
        buf.forEachCommand(
            onMoveTo = { x, y -> target.moveTo(x * pxPerDp, y * pxPerDp) },
            onLineTo = { x, y -> target.lineTo(x * pxPerDp, y * pxPerDp) },
            onCubicTo = { x1, y1, x2, y2, x3, y3 ->
                target.cubicTo(
                    x1 * pxPerDp, y1 * pxPerDp,
                    x2 * pxPerDp, y2 * pxPerDp,
                    x3 * pxPerDp, y3 * pxPerDp,
                )
            },
            onArcTo = { cx, cy, r, startDeg, sweepDeg ->
                val cxPx = cx * pxPerDp
                val cyPx = cy * pxPerDp
                val rPx = r * pxPerDp
                target.arcTo(
                    rect = Rect(cxPx - rPx, cyPx - rPx, cxPx + rPx, cyPx + rPx),
                    startAngleDegrees = startDeg,
                    sweepAngleDegrees = sweepDeg,
                    forceMoveTo = false,
                )
            },
            onClose = { target.close() },
        )
    }
}

private fun buildDockIconPaths(iconPx: Float): Array<Path> {
    val s = iconPx / 24f

    // 0: 首页（房屋）
    val home = Path().apply {
        moveTo(4.2f * s, 11.0f * s)
        lineTo(12.0f * s, 4.4f * s)
        lineTo(19.8f * s, 11.0f * s)

        moveTo(6.2f * s, 9.6f * s)
        lineTo(6.2f * s, 18.2f * s)
        quadraticBezierTo(6.2f * s, 19.4f * s, 7.4f * s, 19.4f * s)
        lineTo(16.6f * s, 19.4f * s)
        quadraticBezierTo(17.8f * s, 19.4f * s, 17.8f * s, 18.2f * s)
        lineTo(17.8f * s, 9.6f * s)

        moveTo(10.0f * s, 19.4f * s)
        lineTo(10.0f * s, 14.6f * s)
        quadraticBezierTo(10.0f * s, 13.6f * s, 11.0f * s, 13.6f * s)
        lineTo(13.0f * s, 13.6f * s)
        quadraticBezierTo(14.0f * s, 13.6f * s, 14.0f * s, 14.6f * s)
        lineTo(14.0f * s, 19.4f * s)
    }

    // 1: 历史（时钟）
    val history = Path().apply {
        val cRect = Rect(4.5f * s, 4.5f * s, 19.5f * s, 19.5f * s)
        moveTo(19.5f * s, 12.0f * s)
        arcTo(cRect, 0f, 180f, false)
        arcTo(cRect, 180f, 180f, false)
        close()

        moveTo(12.0f * s, 7.8f * s)
        lineTo(12.0f * s, 12.2f * s)
        lineTo(15.2f * s, 14.0f * s)
    }

    // 2: 设置（横向滑杆）
    val settings = Path().apply {
        fun addSliderRow(y: Float, knobX: Float) {
            val kr = 2.0f * s
            val yPx = y * s
            val kxPx = knobX * s
            if (knobX - 2.0f > 4.2f) {
                moveTo(4.2f * s, yPx)
                lineTo((knobX - 2.0f) * s, yPx)
            }
            val kRect = Rect(kxPx - kr, yPx - kr, kxPx + kr, yPx + kr)
            moveTo(kxPx + kr, yPx)
            arcTo(kRect, 0f, 180f, false)
            arcTo(kRect, 180f, 180f, false)
            close()
            if (knobX + 2.0f < 19.8f) {
                moveTo((knobX + 2.0f) * s, yPx)
                lineTo(19.8f * s, yPx)
            }
        }
        addSliderRow(y = 6.8f, knobX = 9.2f)
        addSliderRow(y = 12.0f, knobX = 14.8f)
        addSliderRow(y = 17.2f, knobX = 10.4f)
    }

    return arrayOf(home, history, settings)
}
