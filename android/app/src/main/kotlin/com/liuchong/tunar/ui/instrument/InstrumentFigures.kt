package com.liuchong.tunar.ui.instrument

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.liuchong.tunar.ui.theme.LumenColors
import uniffi.tunar_core.HoleMark
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 与 Apple 端相同的材质色阶。高光位于左上，控件状态色来自主题。 */
private enum class Finish(vararg rgb: Long) {
    ROSEWOOD(0x41202A, 0x87422F, 0xA95D3E, 0x76352A, 0x54232A, 0x341C23),
    KOA(0x66331D, 0xB15D28, 0xE3984E, 0xBA642F, 0x8D4224, 0x532619),
    LACQUER(0x341D21, 0x72342F, 0x462329, 0x241922, 0x17141C, 0x532625),
    GOLD_BAMBOO(0x855022, 0xD99745, 0xFFE298, 0xEAB359, 0xBD752C, 0x72411B),
    PURPLE_BAMBOO(0x261925, 0x573440, 0x976060, 0x5D3440, 0x402433, 0x211725),
    ROOT_BAMBOO(0x6F391E, 0xC07F40, 0xF0C783, 0xCC9456, 0xAD6435, 0x5C301E),
    STEEL(0x565368, 0xFFF8DD, 0xC8CBD3, 0x686C80, 0xF6EEE2, 0x787684);

    val colors = rgb.map { Color(0xFF000000L or it) }
}

private val pearl = Color(0xFFFFE8BD)
private val recess = Color(0xFF28191E)

private fun DrawScope.material(path: Path, finish: Finish, grain: Int = 0) {
    val b = path.getBounds()
    val horizontal = finish == Finish.LACQUER
    val end = when {
        horizontal -> b.bottomLeft
        finish == Finish.STEEL -> b.bottomRight
        else -> b.topRight
    }
    translate(0.7f * density, 1.5f * density) { drawPath(path, Color.Black.copy(alpha = 0.19f)) }
    drawPath(path, Brush.linearGradient(finish.colors, b.topLeft, end))
    if (grain == 0) return

    // 确定性曲线贴合纹理方向，随尺寸缩放，动画时不产生随机闪烁。
    clipPath(path) {
        for (i in 1..grain) {
            val u = (i + 0.32f * kotlin.math.sin(i * 3.7f)) / (grain + 1)
            val bend = 0.034f * kotlin.math.sin(i * 1.8f)
            fun point(across: Float, along: Float) = if (horizontal) {
                Offset(b.left + b.width * along, b.top + b.height * across)
            } else {
                Offset(b.left + b.width * across, b.top + b.height * along)
            }
            val a = point(u, 0f)
            val c = point(u + bend, 0.32f)
            val d = point(u - bend, 0.67f)
            val z = point(u + bend * 0.5f, 1f)
            val fiber = Path().apply {
                moveTo(a.x, a.y)
                cubicTo(c.x, c.y, d.x, d.y, z.x, z.y)
            }
            drawPath(fiber, if (i % 3 == 0) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.12f),
                style = Stroke(density * if (i % 4 == 0) 0.8f else 0.38f))
        }
        drawPath(path, pearl.copy(alpha = 0.42f), style = Stroke(3.4f * density))
    }
}

/** 轮廓、引导与指法配色。 */
@Immutable
data class FigureInk(
    val line: Color,
    val lineFaint: Color,
    val ink: Color,
    val inkFaint: Color,
    val surface: Color,
    val accent: Color,
    val tuneIn: Color,
    val back: Color,
) {
    companion object {
        fun from(colors: LumenColors) = FigureInk(
            line = colors.inkSecondary.copy(alpha = colors.inkSecondary.alpha * 0.7f),
            lineFaint = colors.inkFaint.copy(alpha = colors.inkFaint.alpha * 0.55f),
            ink = colors.inkPrimary,
            inkFaint = colors.inkSecondary.copy(alpha = colors.inkSecondary.alpha * 0.65f),
            surface = colors.bgSurfaceEnd,
            accent = colors.accent,
            tuneIn = colors.tuneIn,
            back = colors.tuneNear,
        )
    }
}

/** 设计坐标 → 视图坐标的等比变换（居中放置）。 */
internal class FigureTransform(design: Size, rect: Rect) {
    val scale: Float = max(min(rect.width / design.width, rect.height / design.height), 0.01f)
    private val originX = rect.left + (rect.width - design.width * scale) / 2f
    private val originY = rect.top + (rect.height - design.height * scale) / 2f

    fun point(x: Float, y: Float) = Offset(originX + x * scale, originY + y * scale)
    fun point(p: Offset) = point(p.x, p.y)
    fun design(p: Offset) = Offset((p.x - originX) / scale, (p.y - originY) / scale)

    /** 用设计坐标构建路径，输出视图坐标。 */
    fun path(build: DesignPath.() -> Unit): Path = DesignPath(this).apply(build).path
}

internal class DesignPath(private val t: FigureTransform) {
    val path = Path()
    private fun p(x: Float, y: Float) = t.point(x, y)

    fun moveTo(x: Float, y: Float) = p(x, y).let { path.moveTo(it.x, it.y) }
    fun lineTo(x: Float, y: Float) = p(x, y).let { path.lineTo(it.x, it.y) }
    fun quadTo(cx: Float, cy: Float, x: Float, y: Float) {
        val c = p(cx, cy)
        val e = p(x, y)
        path.quadraticTo(c.x, c.y, e.x, e.y)
    }
    fun cubicTo(c1x: Float, c1y: Float, c2x: Float, c2y: Float, x: Float, y: Float) {
        val c1 = p(c1x, c1y)
        val c2 = p(c2x, c2y)
        val e = p(x, y)
        path.cubicTo(c1.x, c1.y, c2.x, c2.y, e.x, e.y)
    }
    fun roundRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
        val tl = p(x, y)
        val rs = r * t.scale
        path.addRoundRect(
            RoundRect(tl.x, tl.y, tl.x + w * t.scale, tl.y + h * t.scale, CornerRadius(rs, rs)),
        )
    }
    fun oval(x: Float, y: Float, w: Float, h: Float) {
        val tl = p(x, y)
        path.addOval(Rect(tl.x, tl.y, tl.x + w * t.scale, tl.y + h * t.scale))
    }
    fun close() = path.close()
}

/** 弦的显示状态：已调准 > 实时命中 / 手动选中 > 常态。 */
internal enum class FigureStringState {
    IDLE, EMPHASIZED, IN_TUNE;

    fun color(ink: FigureInk): Color = when (this) {
        IDLE -> ink.inkFaint
        EMPHASIZED -> ink.accent
        IN_TUNE -> ink.tuneIn
    }

    val highlighted: Boolean get() = this != IDLE

    companion object {
        fun of(item: StringItemUi?, selected: Boolean): FigureStringState = when {
            item == null -> IDLE
            item.inTune && (item.active || selected) -> IN_TUNE
            item.active || selected -> EMPHASIZED
            else -> IDLE
        }
    }
}

// region 琴头

internal enum class HeadstockSide { LEFT, RIGHT }

internal data class HeadstockPeg(
    /** 弦号（1 = 最细弦）。 */
    val stringNumber: Int,
    /** 弦轴柱中心（设计坐标）。 */
    val post: Offset,
    /** 旋钮所在侧；音高按钮与旋钮同侧，按弦轴自上而下的顺序排列。 */
    val keySide: HeadstockSide,
)

/**
 * 琴头线稿几何（设计坐标 100 × 160，琴枕在下、琴头朝上，正面视角）。
 * 弦从琴枕出发绕到弦轴柱内侧，同侧越靠近琴枕的弦轴接越外侧的弦，保证琴弦不交叉。
 */
internal class HeadstockLayout(
    val pegs: List<HeadstockPeg>,
    /** 琴枕处各弦 x（自左向右，对应弦号 N…1）。 */
    private val nutXs: List<Float>,
    val neckHalfWidth: Float,
    val outline: DesignPath.() -> Unit,
) {
    val stringCount: Int get() = nutXs.size

    fun nutX(stringNumber: Int): Float = nutXs[stringCount - stringNumber]

    fun attachPoint(peg: HeadstockPeg): Offset {
        val inward = if (peg.post.x < 50f) 1f else -1f
        return Offset(peg.post.x + inward * POST_RADIUS, peg.post.y)
    }

    fun keyCenter(peg: HeadstockPeg) = Offset(
        if (peg.keySide == HeadstockSide.LEFT) LEFT_KEY_X else RIGHT_KEY_X,
        peg.post.y,
    )

    /** 旋钮朝外一侧的边缘中点：引线终点，贴在旋钮上。 */
    fun keyOuterEdge(peg: HeadstockPeg): Offset {
        val center = keyCenter(peg)
        val outward = if (peg.keySide == HeadstockSide.LEFT) -1f else 1f
        return Offset(center.x + outward * KEY_HALF_WIDTH, center.y)
    }

    /** 点中弦轴、旋钮或琴弦时返回弦号。 */
    fun hitString(p: Offset): Int? {
        var best: Pair<Int, Float>? = null
        fun consider(number: Int, distance: Float, limit: Float) {
            if (distance > limit) return
            if (best == null || distance < best!!.second) best = number to distance
        }
        for (peg in pegs) {
            consider(peg.stringNumber, (p - peg.post).getDistance(), 9f)
            consider(peg.stringNumber, (p - keyCenter(peg)).getDistance(), 9f)
            val nut = Offset(nutX(peg.stringNumber), NUT_Y)
            consider(peg.stringNumber, segmentDistance(p, nut, attachPoint(peg)), 3f)
            if (p.y > NUT_Y) consider(peg.stringNumber, abs(p.x - nut.x), 2f)
        }
        return best?.first
    }

    companion object {
        val DESIGN = Size(100f, 160f)
        const val NUT_Y = 125f
        const val POST_RADIUS = 2.6f
        const val BUSHING_RADIUS = 4.6f
        const val LEFT_KEY_X = 6.5f
        const val RIGHT_KEY_X = 93.5f
        const val KEY_HALF_WIDTH = 4f

        private fun segmentDistance(p: Offset, a: Offset, b: Offset): Float {
            val d = b - a
            val lengthSquared = d.x * d.x + d.y * d.y
            if (lengthSquared <= 0f) return (p - a).getDistance()
            val t = (((p.x - a.x) * d.x + (p.y - a.y) * d.y) / lengthSquared).coerceIn(0f, 1f)
            return hypot(p.x - (a.x + t * d.x), p.y - (a.y + t * d.y))
        }

        private fun evenNut(count: Int, from: Float, to: Float) =
            List(count) { from + (to - from) * it / (count - 1) }

        /** Gibson 式 3+3：低音侧自琴枕向上接 6、5、4 弦，高音侧接 1、2、3 弦。 */
        val THREE_PLUS_THREE = HeadstockLayout(
            pegs = listOf(
                HeadstockPeg(6, Offset(30f, 96f), HeadstockSide.LEFT),
                HeadstockPeg(5, Offset(30f, 68f), HeadstockSide.LEFT),
                HeadstockPeg(4, Offset(30f, 40f), HeadstockSide.LEFT),
                HeadstockPeg(1, Offset(70f, 96f), HeadstockSide.RIGHT),
                HeadstockPeg(2, Offset(70f, 68f), HeadstockSide.RIGHT),
                HeadstockPeg(3, Offset(70f, 40f), HeadstockSide.RIGHT),
            ),
            nutXs = evenNut(6, 40.5f, 59.5f),
            neckHalfWidth = 12f,
            outline = {
                moveTo(37f, 125f)
                cubicTo(35f, 114f, 25f, 112f, 21f, 106f)
                cubicTo(17f, 101f, 20f, 86f, 20f, 65f)
                lineTo(15f, 24f)
                quadTo(12f, 18f, 16f, 13f)
                cubicTo(27f, 19f, 37f, 10f, 50f, 6f)
                cubicTo(63f, 10f, 73f, 19f, 84f, 13f)
                quadTo(88f, 18f, 85f, 24f)
                lineTo(80f, 65f)
                cubicTo(80f, 86f, 83f, 101f, 79f, 106f)
                cubicTo(75f, 112f, 65f, 114f, 63f, 125f)
                close()
            },
        )

        /** Fender 式 6-in-line：弦轴全部在低音侧一列，按钮同侧一列、与旋钮顺序一致。 */
        val INLINE_6 = HeadstockLayout(
            pegs = listOf(6, 5, 4, 3, 2, 1).mapIndexed { offset, number ->
                HeadstockPeg(
                    stringNumber = number,
                    post = Offset(30f, 112f - offset * 18f),
                    keySide = HeadstockSide.LEFT,
                )
            },
            nutXs = evenNut(6, 40.5f, 59.5f),
            neckHalfWidth = 12f,
            outline = {
                moveTo(37f, 125f)
                quadTo(21f, 124f, 20f, 110f)
                lineTo(20f, 22f)
                quadTo(20f, 5f, 35f, 5f)
                cubicTo(52f, 5f, 80f, 10f, 80f, 28f)
                cubicTo(80f, 47f, 58f, 43f, 56f, 58f)
                cubicTo(54f, 73f, 74f, 81f, 72f, 93f)
                cubicTo(71f, 104f, 61f, 110f, 63f, 125f)
                close()
            },
        )

        /** 尤克里里 2+2：下排左 4 弦、右 1 弦，上排左 3 弦、右 2 弦。 */
        val UKULELE = HeadstockLayout(
            pegs = listOf(
                HeadstockPeg(4, Offset(34f, 96f), HeadstockSide.LEFT),
                HeadstockPeg(3, Offset(34f, 58f), HeadstockSide.LEFT),
                HeadstockPeg(1, Offset(66f, 96f), HeadstockSide.RIGHT),
                HeadstockPeg(2, Offset(66f, 58f), HeadstockSide.RIGHT),
            ),
            nutXs = evenNut(4, 43f, 57f),
            neckHalfWidth = 10f,
            outline = {
                moveTo(39f, 125f)
                cubicTo(36f, 111f, 23f, 113f, 23f, 95f)
                lineTo(19f, 43f)
                quadTo(19f, 32f, 29f, 32f)
                cubicTo(40f, 32f, 40f, 21f, 50f, 21f)
                cubicTo(60f, 21f, 60f, 32f, 71f, 32f)
                quadTo(81f, 32f, 81f, 43f)
                lineTo(77f, 95f)
                cubicTo(77f, 113f, 64f, 111f, 61f, 125f)
                close()
            },
        )

        fun of(figure: StringFigureKind): HeadstockLayout? = when (figure) {
            is StringFigureKind.Headstock -> when (figure.style) {
                HeadstockStyle.INLINE_6 -> INLINE_6
                HeadstockStyle.THREE_PLUS_THREE -> THREE_PLUS_THREE
            }
            StringFigureKind.UkuleleHeadstock -> UKULELE
            StringFigureKind.Guqin, StringFigureKind.None -> null
        }
    }
}

/**
 * 同侧按钮的纵向中心：尽量贴近各自弦轴高度（[ideal]），相邻中心至少相隔 [spacing]。
 * 会相撞的按钮合并成簇并以簇内理想高度均值居中；整体限制在 [minY, maxY]，
 * 空间不足时均匀压缩间距。返回值与 [ideal] 顺序一致。
 */
internal fun spreadCenters(ideal: List<Float>, spacing: Float, minY: Float, maxY: Float): List<Float> {
    val n = ideal.size
    if (n == 0) return emptyList()
    val step = if (n > 1) min(spacing, (maxY - minY) / (n - 1)).coerceAtLeast(0f) else 0f
    val order = ideal.indices.sortedBy { ideal[it] }

    class Cluster(var count: Int, var sum: Float) {
        val top get() = sum / count - (count - 1) * step / 2f
    }
    val clusters = ArrayList<Cluster>(n)
    for (index in order) {
        clusters += Cluster(1, ideal[index])
        while (clusters.size >= 2) {
            val upper = clusters[clusters.size - 2]
            val lower = clusters.last()
            if (upper.top + upper.count * step <= lower.top) break
            upper.count += lower.count
            upper.sum += lower.sum
            clusters.removeAt(clusters.size - 1)
        }
    }

    val sorted = FloatArray(n)
    var k = 0
    for (cluster in clusters) {
        repeat(cluster.count) { sorted[k++] = cluster.top + it * step }
    }
    for (i in 0 until n) {
        val floor = if (i == 0) minY else sorted[i - 1] + step
        sorted[i] = max(sorted[i], floor)
    }
    for (i in n - 1 downTo 0) {
        val ceiling = if (i == n - 1) maxY else sorted[i + 1] - step
        sorted[i] = min(sorted[i], ceiling)
    }

    val result = FloatArray(n)
    order.forEachIndexed { rank, index -> result[index] = sorted[rank] }
    return result.toList()
}

/** 选中按钮最上层，其次是自动识别到的弦；重叠时不会被相邻按钮遮住。 */
internal fun buttonZIndex(selected: Boolean, active: Boolean): Float = when {
    selected -> 2f
    active -> 1f
    else -> 0f
}

/**
 * 琴头 + 音高按钮：按钮与旋钮同侧、顺序一致，虚线引到旋钮外缘并以圆点收尾；
 * 同侧按钮过多时自动压低按钮高度。点中弦轴、旋钮或琴弦即选中该弦。
 */
@Composable
internal fun HeadstockPanel(
    layout: HeadstockLayout,
    strings: List<StringItemUi>,
    selectedIndex: Int?,
    ink: FigureInk,
    buttonWidth: Dp,
    buttonHeight: Dp,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    button: @Composable (StringItemUi) -> Unit,
) {
    val currentOnSelect by rememberUpdatedState(onSelect)
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val gapPx = with(density) { 6.dp.toPx() }
        val pitchGapPx = with(density) { 4.dp.toPx() }
        val buttonW = with(density) { buttonWidth.toPx() }
        val perSide = HeadstockSide.entries.maxOf { side -> layout.pegs.count { it.keySide == side } }
        val buttonH = min(
            with(density) { buttonHeight.toPx() },
            (heightPx - (perSide - 1) * pitchGapPx) / max(perSide, 1),
        ).coerceAtLeast(with(density) { 30.dp.toPx() })
        val buttonHeightDp = with(density) { buttonH.toDp() }
        val columnWidth = buttonW + gapPx
        val hasLeft = layout.pegs.any { it.keySide == HeadstockSide.LEFT }
        val hasRight = layout.pegs.any { it.keySide == HeadstockSide.RIGHT }
        val figureLeft = if (hasLeft) columnWidth else 0f
        val figureRight = if (hasRight) widthPx - columnWidth else widthPx
        val t = FigureTransform(
            HeadstockLayout.DESIGN,
            Rect(figureLeft, 0f, max(figureRight, figureLeft + 1f), heightPx),
        )
        val leftX = max(buttonW / 2f, t.point(0f, 0f).x - gapPx - buttonW / 2f)
        val rightX = min(
            widthPx - buttonW / 2f,
            t.point(HeadstockLayout.DESIGN.width, 0f).x + gapPx + buttonW / 2f,
        )
        val buttonYs = HashMap<Int, Float>(layout.pegs.size)
        HeadstockSide.entries.forEach { side ->
            val pegs = layout.pegs.filter { it.keySide == side }
            val ys = spreadCenters(
                ideal = pegs.map { t.point(it.post).y },
                spacing = buttonH + pitchGapPx,
                minY = buttonH / 2f,
                maxY = max(heightPx - buttonH / 2f, buttonH / 2f),
            )
            pegs.forEachIndexed { i, peg -> buttonYs[peg.stringNumber] = ys[i] }
        }
        fun buttonY(peg: HeadstockPeg) = buttonYs.getValue(peg.stringNumber)

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(layout, t.scale, widthPx) {
                    detectTapGestures { offset ->
                        layout.hitString(t.design(offset))?.let { currentOnSelect(it - 1) }
                    }
                }
                .semantics {
                    contentDescription = layout.pegs
                        .sortedBy { it.stringNumber }
                        .mapNotNull { peg ->
                            strings.getOrNull(peg.stringNumber - 1)?.let {
                                val side = if (peg.keySide == HeadstockSide.LEFT) "左侧" else "右侧"
                                "${peg.stringNumber}弦${it.noteName}在${side}弦轴"
                            }
                        }
                        .joinToString("，", prefix = "琴头弦轴对应，")
                },
        ) {
            layout.pegs.forEach { peg ->
                val item = strings.getOrNull(peg.stringNumber - 1) ?: return@forEach
                val state = FigureStringState.of(item, selectedIndex == peg.stringNumber - 1)
                val y = buttonY(peg)
                val left = peg.keySide == HeadstockSide.LEFT
                val start = Offset(if (left) leftX + buttonW / 2f else rightX - buttonW / 2f, y)
                val end = t.point(layout.keyOuterEdge(peg))
                val color = if (state.highlighted) state.color(ink) else ink.line.copy(alpha = 0.55f)
                val elbow = Offset(start.x + (end.x - start.x) * 0.35f, y)
                val leader = Path().apply {
                    moveTo(start.x, start.y)
                    lineTo(elbow.x, elbow.y)
                    lineTo(end.x, end.y)
                }
                drawPath(
                    leader,
                    color = color,
                    style = Stroke(
                        width = (if (state.highlighted) 1.5f else 1f).dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx())),
                    ),
                )
                drawCircle(color, radius = (if (state.highlighted) 2.6f else 2f).dp.toPx(), center = end)
            }
            drawHeadstock(layout, strings, selectedIndex, ink, t)
        }

        layout.pegs.forEach { peg ->
            val item = strings.getOrNull(peg.stringNumber - 1) ?: return@forEach
            val cx = if (peg.keySide == HeadstockSide.LEFT) leftX else rightX
            val y = buttonY(peg)
            Box(
                modifier = Modifier
                    .zIndex(buttonZIndex(selected = selectedIndex == peg.stringNumber - 1, active = item.active))
                    .offset { IntOffset((cx - buttonW / 2f).roundToInt(), (y - buttonH / 2f).roundToInt()) }
                    .size(buttonWidth, buttonHeightDp),
            ) { button(item) }
        }
    }
}

private fun DrawScope.drawHeadstock(
    layout: HeadstockLayout,
    strings: List<StringItemUi>,
    selectedIndex: Int?,
    ink: FigureInk,
    t: FigureTransform,
) {
    fun state(number: Int) =
        FigureStringState.of(strings.getOrNull(number - 1), selectedIndex == number - 1)
    val s = t.scale
    val nutY = HeadstockLayout.NUT_Y
    val neckLeft = 50f - layout.neckHalfWidth
    val neckRight = 50f + layout.neckHalfWidth
    val lineWidth = max(1.2f * density, s * 0.8f)

    val neck = t.path {
        moveTo(neckLeft, nutY)
        lineTo(neckRight, nutY)
        lineTo(neckRight, 160f)
        lineTo(neckLeft, 160f)
        close()
    }
    material(neck, Finish.LACQUER, 10)
    drawPath(neck, ink.line, style = Stroke(lineWidth))
    drawLine(pearl.copy(alpha = 0.65f), t.point(neckLeft, 148f), t.point(neckRight, 148f), max(density, s * 0.6f))

    layout.pegs.forEach { peg ->
        val state = state(peg.stringNumber)
        val key = layout.keyCenter(peg)
        val side = if (peg.keySide == HeadstockSide.LEFT) 1f else -1f
        val shaft = t.path {
            roundRect(min(key.x, peg.post.x), key.y - 1.8f, abs(key.x - peg.post.x), 3.6f, 0.9f)
            roundRect(key.x + side * 7f - 1.6f, key.y - 3f, 3.2f, 6f, 0.7f)
        }
        material(shaft, Finish.STEEL)
        val knob = t.path {
            val x = key.x
            val y = key.y
            moveTo(x - 4f * side, y - 5f)
            quadTo(x - 3f * side, y - 9f, x + 3f * side, y - 6f)
            quadTo(x + 6f * side, y, x + 3f * side, y + 6f)
            quadTo(x - 3f * side, y + 9f, x - 4f * side, y + 5f)
            close()
        }
        material(knob, Finish.STEEL)
        drawPath(
            knob,
            if (state.highlighted) state.color(ink) else ink.line,
            style = Stroke(if (state.highlighted) max(1.6f * density, s * 1.1f) else lineWidth),
        )
    }

    val head = t.path(layout.outline)
    translate(left = s * 0.8f, top = 2.4f * s) { drawPath(head, recess) }
    material(head, if (layout.stringCount == 4) Finish.KOA else Finish.ROSEWOOD, 30)
    drawPath(head, recess, style = Stroke(lineWidth * 0.65f, join = StrokeJoin.Round))
    // 琴冠贝母菱花，避开弦路和轴孔。
    val y = if (layout.stringCount == 4) 44f else 26f
    val x = if (layout === HeadstockLayout.INLINE_6) 51f else 50f
    drawPath(t.path {
        moveTo(x, y - 5f)
        lineTo(x + 3f, y)
        lineTo(x, y + 5f)
        lineTo(x - 3f, y)
        close()
    }, pearl)
    drawCircle(pearl, s, t.point(x - 6f, y))
    drawCircle(pearl, s, t.point(x + 6f, y))
    drawPath(t.path { roundRect(neckLeft - 1f, nutY - 3f, neckRight - neckLeft + 2f, 3f, 1f) }, pearl)

    layout.pegs
        .sortedBy { if (state(it.stringNumber).highlighted) 1 else 0 }
        .forEach { peg ->
            val state = state(peg.stringNumber)
            val x = layout.nutX(peg.stringNumber)
            val gauge = (0.7f + (peg.stringNumber - 1f) / max(layout.stringCount - 1, 1) * 0.9f) * density
            val string = t.path {
                moveTo(x, 160f)
                lineTo(x, nutY)
                val attach = layout.attachPoint(peg)
                lineTo(attach.x, attach.y)
            }
            drawPath(string, Color.Black.copy(alpha = 0.6f), style = Stroke(gauge + density))
            if (state.highlighted) {
                drawPath(string, state.color(ink).copy(alpha = 0.22f), style = Stroke(gauge + 6f * density))
            }
            drawPath(
                string,
                if (state.highlighted) state.color(ink) else pearl,
                style = Stroke(
                    width = if (state.highlighted) gauge + 1.4f * density else gauge,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }

    layout.pegs.forEach { peg ->
        val state = state(peg.stringNumber)
        val center = t.point(peg.post)
        val r = HeadstockLayout.BUSHING_RADIUS * s
        material(Path().apply { addOval(Rect(center, r)) }, Finish.STEEL)
        drawCircle(if (state.highlighted) state.color(ink) else ink.line, r, center, style = Stroke(lineWidth))
        drawCircle(
            if (state.highlighted) state.color(ink) else recess,
            HeadstockLayout.POST_RADIUS * s,
            center,
        )
        drawCircle(Color.White.copy(alpha = 0.82f), r * 0.17f, center - Offset(r * 0.14f, r * 0.19f))
    }
}

// endregion

// region 古琴

/**
 * 古琴俯视线稿几何（设计坐标 300 × 80）：琴首（岳山）在右、琴尾（龙龈）在左，
 * 一弦在上（离演奏者最远），徽位沿近身一侧。
 */
internal object GuqinGeometry {
    val DESIGN = Size(300f, 80f)
    const val BRIDGE_X = 266f
    const val TAIL_X = 11f

    /** 十三徽相对有效弦长（自岳山量起）的位置。 */
    val HUI_FRACTIONS = listOf(
        1f / 8, 1f / 6, 1f / 5, 1f / 4, 1f / 3, 2f / 5, 1f / 2,
        3f / 5, 2f / 3, 3f / 4, 4f / 5, 5f / 6, 7f / 8,
    )

    fun stringY(index: Int, count: Int, x: Float): Float {
        val step = index.toFloat() / max(count - 1, 1)
        val atBridge = 20f + 36f * step
        val atTail = 28f + 24f * step
        val progress = ((x - TAIL_X) / (BRIDGE_X - TAIL_X)).coerceIn(0f, 1f)
        return atTail + (atBridge - atTail) * progress
    }

    fun huiX(fraction: Float) = BRIDGE_X - fraction * (BRIDGE_X - TAIL_X)

    fun huiY(x: Float) = if (x < 70f) 62f + 5f * (x - 4f) / 66f - 3.4f else 63.6f

    fun nearestString(p: Offset, count: Int): Int? {
        if (count <= 0 || p.x < 0f || p.x > DESIGN.width || p.y < 0f || p.y > DESIGN.height) return null
        return (0 until count).minByOrNull { abs(stringY(it, count, p.x) - p.y) }
    }

    /** 仲尼式：项、腰各有一处方折内收。 */
    val outline: DesignPath.() -> Unit = {
        moveTo(5f, 17f)
        lineTo(62f, 11f)
        quadTo(67f, 11f, 69f, 16f)
        lineTo(86f, 16f)
        lineTo(88f, 10f)
        lineTo(233f, 7f)
        quadTo(244f, 7f, 248f, 15f)
        lineTo(257f, 15f)
        lineTo(261f, 7f)
        lineTo(290f, 7f)
        quadTo(298f, 7f, 298f, 18f)
        lineTo(298f, 62f)
        quadTo(298f, 73f, 290f, 73f)
        lineTo(261f, 73f)
        lineTo(257f, 65f)
        lineTo(248f, 65f)
        quadTo(244f, 73f, 233f, 73f)
        lineTo(88f, 70f)
        lineTo(86f, 65f)
        lineTo(69f, 65f)
        quadTo(67f, 69f, 62f, 69f)
        lineTo(5f, 63f)
        quadTo(1f, 63f, 1f, 59f)
        lineTo(1f, 21f)
        quadTo(1f, 17f, 5f, 17f)
        close()
    }
}

/** 古琴图：当前弦加粗高亮；点按或沿琴面滑动即选中最近的弦。 */
@Composable
internal fun GuqinFigure(
    strings: List<StringItemUi>,
    selectedIndex: Int?,
    ink: FigureInk,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnSelect by rememberUpdatedState(onSelect)
    val count = strings.size
    val measurer = rememberTextMeasurer()
    val current = selectedIndex ?: strings.indexOfFirst { it.active }.takeIf { it >= 0 }
    val stateText = current?.let { strings.getOrNull(it) }?.let { "${it.index}弦 ${it.noteName}" } ?: "未选中"

    Canvas(
        modifier = modifier
            .pointerInput(count) {
                awaitEachGesture {
                    var last: Int? = null
                    fun pick(position: Offset) {
                        val t = FigureTransform(GuqinGeometry.DESIGN, Rect(Offset.Zero, size.toSize()))
                        val index = GuqinGeometry.nearestString(t.design(position), count) ?: return
                        if (index != last) {
                            last = index
                            currentOnSelect(index)
                        }
                    }
                    pick(awaitFirstDown().position)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        pick(change.position)
                        change.consume()
                    }
                }
            }
            .semantics {
                contentDescription = "古琴七弦"
                stateDescription = stateText
                customActions = listOf(
                    CustomAccessibilityAction("下一弦") {
                        val next = (current ?: -1) + 1
                        if (next in strings.indices) currentOnSelect(next)
                        true
                    },
                    CustomAccessibilityAction("上一弦") {
                        val prev = (current ?: 1) - 1
                        if (prev in strings.indices) currentOnSelect(prev)
                        true
                    },
                )
            },
    ) {
        val t = FigureTransform(GuqinGeometry.DESIGN, Rect(Offset.Zero, size))
        val s = t.scale
        val lineWidth = max(1.2f * density, s)
        val body = t.path(GuqinGeometry.outline)
        translate(top = s * 4) { drawPath(body, recess) }
        material(body, Finish.LACQUER, 19)
        clipPath(body) {
            drawPath(body, pearl.copy(alpha = 0.40f), style = Stroke(2.4f * s))
        }
        drawPath(body, ink.line, style = Stroke(lineWidth * 1.2f, join = StrokeJoin.Round))

        val bridge = t.path {
            moveTo(262f, 11f)
            quadTo(269f, 7f, 271f, 13f)
            quadTo(268f, 40f, 271f, 67f)
            quadTo(269f, 73f, 262f, 69f)
            quadTo(265f, 40f, 262f, 11f)
            close()
        }
        material(bridge, Finish.KOA)
        drawPath(bridge, ink.line, style = Stroke(lineWidth))
        drawPath(
            t.path { roundRect(GuqinGeometry.TAIL_X - 3f, 23f, 3.5f, 34f, 1.5f) },
            ink.line,
            style = Stroke(lineWidth),
        )

        GuqinGeometry.HUI_FRACTIONS.forEachIndexed { index, fraction ->
            val x = GuqinGeometry.huiX(fraction)
            drawCircle(
                pearl,
                (if (index == 6) 1.9f else 1.25f) * s,
                t.point(x, GuqinGeometry.huiY(x)),
            )
        }

        val states = strings.mapIndexed { index, item ->
            FigureStringState.of(item, selectedIndex == index)
        }
        states.indices.sortedBy { if (states[it].highlighted) 1 else 0 }.forEach { index ->
            val state = states[index]
            val gauge = (2.1f - index * 0.19f) * density
            val from = t.point(GuqinGeometry.TAIL_X, GuqinGeometry.stringY(index, count, GuqinGeometry.TAIL_X))
            val toY = GuqinGeometry.stringY(index, count, GuqinGeometry.BRIDGE_X)
            val to = t.point(GuqinGeometry.BRIDGE_X + 7f, toY)
            if (state.highlighted) {
                drawLine(state.color(ink).copy(alpha = 0.2f), from, to, gauge + 7f * density)
                drawLine(state.color(ink), from, to, gauge + 1.8f * density, cap = StrokeCap.Round)
            } else {
                drawLine(pearl.copy(alpha = 0.86f), from, to, gauge, cap = StrokeCap.Round)
            }
            val label = measurer.measure(
                "${index + 1}",
                TextStyle(
                    fontSize = max(8f, 7f * s / density).sp,
                    fontWeight = if (state.highlighted) FontWeight.Bold else FontWeight.Medium,
                    color = if (state.highlighted) state.color(ink) else pearl,
                ),
            )
            val anchor = t.point(283f, toY)
            drawText(
                label,
                topLeft = Offset(anchor.x - label.size.width / 2f, anchor.y - label.size.height / 2f),
            )
        }
    }
}

private fun androidx.compose.ui.unit.IntSize.toSize() = Size(width.toFloat(), height.toFloat())

// endregion

// region 管乐

internal object WindFigureGeometry {
    private val SHAKUHACHI_HOLES = listOf(0.78f, 0.68f, 0.57f, 0.47f, 0.36f)

    fun outletFraction(kind: WindFigureKind) = when (kind) {
        WindFigureKind.XIAO -> 0.93f
        WindFigureKind.DIZI -> 0.91f
        WindFigureKind.SHAKUHACHI -> 0.92f
        WindFigureKind.XUN, WindFigureKind.OCARINA -> 0.5f
    }

    /** 孔心的归一化纵坐标；`holeIndex == null` 表示筒音（出音口）。 */
    fun fraction(kind: WindFigureKind, holeIndex: Int?, holeCount: Int): Float {
        if (holeIndex == null || holeCount <= 0) return outletFraction(kind)
        val index = holeIndex.coerceIn(0, holeCount - 1)
        return when {
            kind == WindFigureKind.SHAKUHACHI && holeCount == SHAKUHACHI_HOLES.size ->
                SHAKUHACHI_HOLES[index]
            holeCount <= 1 -> 0.5f
            else -> 0.22f + (0.77f - 0.22f) * (holeCount - 1 - index).toFloat() / (holeCount - 1)
        }
    }
}

/**
 * 横笛、竖管和容器笛共用指法标记。竖管孔心与指法行共用 [WindFigureGeometry]。
 * 实心闭孔、空心开孔、下半填充为半孔，背孔用专色。
 */
@Composable
internal fun WindTubeFigure(
    kind: WindFigureKind,
    holes: List<HoleMark>,
    backHoleCount: Int,
    highlighted: Boolean,
    ink: FigureInk,
    modifier: Modifier = Modifier,
) {
    val description = holes.mapIndexed { index, mark ->
        val name = when {
            index < holes.size - backHoleCount -> "第${index + 1}孔"
            backHoleCount == 1 -> "背孔"
            index == holes.lastIndex -> "右背孔"
            else -> "左背孔"
        }
        name + when (mark) {
            HoleMark.CLOSED -> "闭"
            HoleMark.OPEN -> "开"
            HoleMark.HALF -> "半开"
        }
    }.joinToString("，", prefix = "${holes.size}孔${kind.displayName}，")

    Canvas(modifier = modifier.semantics { contentDescription = description }) {
        val art = WindArt(this, kind, ink.ink)
        art.paint()
        holes.forEachIndexed { index, mark ->
            val isBack = index >= holes.size - backHoleCount
            val port = art.port(index, holes.size, isBack) ?: return@forEachIndexed
            drawFingerHole(mark, port.first, port.second, if (isBack) ink.back else if (highlighted) ink.accent else ink.ink, ink.surface)
        }
    }
}

private data class Port(val x: Int, val y: Int, val radius: Int)

/** 指法标记和器形共享设计坐标。竖管随表格高度伸缩，容器笛和横笛等比缩放。 */
private class WindArt(
    private val canvas: DrawScope,
    private val kind: WindFigureKind,
    private val labelColor: Color,
) {
    private val design = when (kind) {
        WindFigureKind.OCARINA -> Size(320f, 263f)
        WindFigureKind.XUN -> Size(220f, 275f)
        WindFigureKind.DIZI -> Size(640f, 120f)
        else -> Size(100f, 400f)
    }
    private val fit = min(canvas.size.width / design.width, canvas.size.height / design.height)
    private val sx = if (kind == WindFigureKind.SHAKUHACHI) min(fit * 0.88f, canvas.size.width / 100f) else fit
    private val sy = if (kind.wide) fit else canvas.size.height / 400f
    private val origin = Offset((canvas.size.width - design.width * sx) / 2f, (canvas.size.height - design.height * sy) / 2f)
    private val ports = when (kind) {
        WindFigureKind.OCARINA -> listOf(
            Port(34, 49, 9),
            Port(68, 42, 11),
            Port(101, 32, 11),
            Port(128, 68, 12),
            Port(74, 65, 6),
            Port(162, 65, 11),
            Port(193, 50, 10),
            Port(223, 39, 10),
            Port(255, 40, 8),
            Port(185, 29, 6),
            Port(106, 240, 11),
            Port(211, 240, 11),
        )
        WindFigureKind.XUN -> listOf(
            Port(82, 174, 11),
            Port(80, 144, 11),
            Port(68, 114, 11),
            Port(54, 86, 10),
            Port(138, 174, 11),
            Port(140, 144, 11),
            Port(152, 114, 11),
            Port(166, 86, 10),
            Port(80, 250, 10),
            Port(140, 250, 10),
        )
        WindFigureKind.DIZI -> listOf(
            Port(491, 41, 11),
            Port(457, 41, 11),
            Port(423, 41, 11),
            Port(355, 41, 11),
            Port(321, 41, 11),
            Port(287, 41, 10),
        )
        else -> emptyList()
    }

    fun port(index: Int, count: Int, back: Boolean): Pair<Offset, Float>? {
        if (kind.wide) {
            val p = ports.getOrNull(index) ?: return null
            return (origin + Offset(p.x * sx, p.y * sy)) to p.radius * sx
        }
        val x = when {
            back -> 87f
            index == 0 && kind == WindFigureKind.XIAO -> 46f
            else -> 50f
        }
        return Offset(origin.x + x * sx, canvas.size.height * WindFigureGeometry.fraction(kind, index, count)) to 9f * sx
    }

    fun paint() {
        if (fit <= 0f) return
        canvas.withTransform({
            translate(origin.x, origin.y)
            scale(sx, sy, Offset.Zero)
        }) {
            when (kind) {
                WindFigureKind.OCARINA -> ocarina()
                WindFigureKind.XUN -> xun()
                WindFigureKind.DIZI -> dizi()
                WindFigureKind.XIAO -> xiao()
                WindFigureKind.SHAKUHACHI -> shakuhachi()
            }
        }
    }

    private val BAMBOO = intArrayOf(0x743815, 0xDB852C, 0xFFDF89, 0xE6A348, 0xA54A19, 0x603117)
    private val BONE = intArrayOf(0xB89668, 0xF5DFB1, 0xFFFFEC, 0xEBD2A7, 0xAA7954)
    private val BRONZE = intArrayOf(0x562A15, 0xE39928, 0xFFF6AB, 0xBD742A, 0x643315)
    private val SILVER = intArrayOf(0x584F4B, 0xEDEDEA, 0xA89889, 0xFFFFEE, 0x746564)
    private val HORN = intArrayOf(0x130E14, 0x36242A, 0x705553, 0x2D1822, 0x0D0B13)
    private val PURPLE = intArrayOf(0x1A111F, 0x54313E, 0x895348, 0x4B2937, 0x271A2A, 0x140F17)
    private val ROOT = intArrayOf(0x5A2B12, 0xCA8540, 0xFDE1A0, 0xE0AD66, 0xA16530, 0x633520)

    private fun rgb(hex: Int) = Color(hex or 0xFF000000.toInt())
    private fun contour(x: Int, y: Int, vararg c: Int) = Path().apply {
        moveTo(x.toFloat(), y.toFloat())
        for (i in c.indices step 6) {
            cubicTo(c[i].toFloat(), c[i+1].toFloat(), c[i+2].toFloat(), c[i+3].toFloat(), c[i+4].toFloat(), c[i+5].toFloat())
        }
    }
    private fun stroke(path: Path, color: Int, width: Int) =
        canvas.drawPath(path, rgb(color), style = Stroke(width.toFloat(), cap = StrokeCap.Round))
    private fun fill(path: Path, color: Int) = canvas.drawPath(path, rgb(color))
    private fun oval(x: Int, y: Int, rx: Int, ry: Int, color: Int) =
        canvas.drawOval(rgb(color), Offset((x-rx).toFloat(), (y-ry).toFloat()), Size(rx*2f, ry*2f))
    private fun line(x: Int, y: Int, u: Int, v: Int, color: Int, w: Int) =
        canvas.drawLine(rgb(color), Offset(x.toFloat(), y.toFloat()), Offset(u.toFloat(), v.toFloat()), w.toFloat())

    private fun band(x: Int, y: Int, w: Int, h: Int, stops: IntArray) {
        val start = Offset(x.toFloat(), y.toFloat())
        val end = start + if (kind == WindFigureKind.DIZI) Offset(0f,h.toFloat()) else Offset(w.toFloat(),0f)
        val light = Brush.linearGradient(stops.map(::rgb), start, end)
        val extent = Size(w.toFloat(), h.toFloat())
        val corners = CornerRadius(min(3f, min(w, h) / 2f))
        if (w > 300 || h > 300) {
            canvas.drawRoundRect(recess.copy(alpha = 0.2f), start + Offset(2f, 4f), extent, corners)
        }
        canvas.drawRoundRect(light, start, extent, corners)
        if (w > 300 || h > 300) {
            val horizontal = w > h
            for (i in 1..23) {
                val u = i * min(w, h) / 24f
                val a = (i * 59 % 190).toFloat()
                val b = a + 120f + (i * 79 % 60)
                fun point(t: Float, v: Float) = start + if (horizontal) Offset(t, v) else Offset(v, t)
                val color = if (i % 3 == 0) pearl.copy(alpha = 0.18f) else recess.copy(alpha = 0.17f)
                canvas.drawLine(color, point(a, u), point(b, u + 0.7f), 0.7f)
            }
        }
    }

    private fun shell(path: Path, x: Int, y: Int, radius: Int, vararg colors: Int) {
        val light = Brush.radialGradient(colors.map(::rgb), Offset(x.toFloat(), y.toFloat()), radius.toFloat())
        canvas.translate(2f, 4f) { drawPath(path, recess.copy(alpha = 0.18f)) }
        canvas.drawPath(path, light)
        canvas.clipPath(path) {
            drawPath(path, pearl.copy(alpha = 0.32f), style = Stroke(5f))
            if (kind == WindFigureKind.XUN) {
                for (i in 1..520) {
                    val dot = Offset((i * 53 % 191).toFloat(), (i * i % 223).toFloat())
                    drawCircle(if (i % 3 == 0) pearl.copy(alpha = 0.18f) else recess.copy(alpha = 0.13f), 0.8f, dot)
                }
            }
        }
    }

    private fun cane(path: Path) {
        canvas.drawPath(path, Brush.horizontalGradient(ROOT.map(::rgb), 26f, 74f))
        canvas.clipPath(path) {
            for (i in 1..100) {
                val dot = Offset(27f + (i * 11 % 45), (i * i % 397).toFloat())
                drawOval(recess.copy(alpha = 0.2f), dot, Size(1.7f, 4f))
            }
        }
    }

    private fun wash(path: Path, x: Int, y: Int, u: Int, v: Int, vararg colors: Int) {
        canvas.drawPath(path, Brush.linearGradient(
            colors.map(::rgb), Offset(x.toFloat(), y.toFloat()), Offset(u.toFloat(), v.toFloat()),
        ))
    }

    private fun porcelain(body: Path) {
        for (i in 1..8) {
            canvas.translate(i * 0.35f, i.toFloat()) {
                drawPath(body, rgb(0x1F395E).copy(alpha = 0.025f))
            }
        }
        wash(body, 112, 9, 123, 133, 0x8EABC4, 0xEFF6F6, 0xFCFDF8, 0xCEDEE7, 0x93AEC6, 0x3A5F86)
    }

    private fun glaze(body: Path) {
        canvas.clipPath(body) {
            val light = listOf(
                Color.White.copy(alpha = 0.28f), Color.Transparent, Color.Transparent,
                rgb(0x0D2E5E).copy(alpha = 0.48f),
            )
            drawPath(body, Brush.radialGradient(light, Offset(145f, 65f), 173f))
            drawPath(body, Color.White.copy(alpha = 0.36f), style = Stroke(5f))
            drawPath(body, rgb(0x193C66).copy(alpha = 0.54f), style = Stroke(2f))
            val gleam = contour(31, 33, 55, 11, 156, 10, 202, 18, 152, 17, 67, 15, 31, 33)
            drawPath(gleam, Color.White.copy(alpha = 0.82f))
            drawPath(contour(229, 20, 262, 21, 295, 27, 301, 32, 279, 27, 250, 26, 229, 20),
                Color.White.copy(alpha = 0.72f))
        }
    }

    private fun thumbLabels() {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 18f
            textAlign = android.graphics.Paint.Align.CENTER
            color = labelColor.copy(alpha = 0.68f).toArgb()
        }
        val baseline = 240f - (paint.ascent() + paint.descent()) / 2f
        val native = canvas.drawContext.canvas.nativeCanvas
        native.drawText("左", 79f, baseline, paint)
        native.drawText("右", 238f, baseline, paint)
        canvas.drawLine(labelColor.copy(alpha = 0.27f), Offset(142f, 240f), Offset(175f, 240f), 1.5f)
    }

    private fun ocarina() {
        // 演奏者俯视：左侧共鸣腔较宽，右端收尖。吹嘴两侧延续器腹的曲线。
        val body = contour(9, 54,
            10, 21, 51, 11, 108, 9,
            171, 6, 243, 15, 289, 22,
            307, 25, 314, 29, 310, 39,
            306, 48, 278, 53, 247, 64,
            184, 86, 143, 110, 121, 140,
            103, 164, 97, 184, 86, 203,
            83, 209, 56, 201, 53, 196,
            51, 191, 69, 166, 68, 140,
            67, 113, 55, 108, 33, 94,
            17, 84, 8, 71, 9, 54)
        porcelain(body)
        // 风道从肩部逐渐收窄，末端保留扁平的吹口。
        val neck = contour(68, 133,
            85, 139, 103, 136, 129, 130,
            108, 156, 98, 182, 86, 203,
            83, 209, 56, 201, 53, 196,
            51, 191, 71, 163, 68, 133)
        wash(neck, 61, 158, 107, 174, 0x6685A3, 0xABC8D9, 0xF2F9F6, 0xFFFFFF, 0xBED4DE, 0x587DA0)
        stroke(contour(59, 181, 65, 186, 82, 191, 92, 189), 0x265084, 4)
        stroke(contour(57, 186, 65, 191, 80, 195, 89, 194), 0xBB8D43, 2)
        val lip = contour(53, 195, 55, 189, 88, 198, 86, 204, 83, 211, 51, 201, 53, 195)
        wash(lip, 53, 195, 86, 204, 0x855733, 0xFDE5AD, 0xF7CA7B, 0x895431)
        fill(contour(58, 196, 60, 193, 83, 200, 82, 203, 80, 206, 57, 199, 58, 196), 0x182A40)

        // 釉下山水沿左肩展开，避开十个音孔。
        oval(98, 86, 11, 11, 0xDDA64D)
        val distant = contour(18, 76,
            32, 80, 38, 63, 48, 69,
            62, 81, 65, 89, 78, 84,
            90, 78, 96, 98, 109, 91,
            123, 86, 127, 77, 135, 85,
            146, 94, 155, 87, 172, 83,
            145, 112, 94, 143, 53, 104,
            34, 95, 24, 87, 18, 76)
        wash(distant, 90, 67, 90, 117, 0x4778A9, 0xA8CBDB, 0xF3FAF7)
        val ridge = contour(22, 83,
            36, 91, 48, 74, 57, 84,
            70, 98, 74, 87, 87, 93,
            101, 99, 109, 105, 127, 99,
            140, 95, 151, 90, 162, 96,
            121, 138, 80, 144, 53, 106,
            43, 100, 31, 94, 22, 83)
        wash(ridge, 95, 83, 95, 120, 0x184D8A, 0x639DC4, 0xD9ECF1)
        val shore = contour(41, 98,
            62, 109, 67, 94, 79, 102,
            99, 116, 103, 115, 132, 107,
            146, 102, 153, 99, 158, 99,
            141, 114, 128, 125, 119, 143,
            94, 151, 73, 145, 68, 137,
            66, 119, 58, 108, 41, 98)
        wash(shore, 102, 102, 91, 147, 0x346FA7, 0x153F77, 0x08234D)
        stroke(contour(70, 134, 78, 143, 101, 145, 119, 138), 0xEBD097, 2)
        stroke(contour(85, 104, 95, 105, 110, 104, 117, 103), 0xF8FAEB, 2)
        stroke(contour(136, 43, 140, 43, 143, 45, 145, 48,
            147, 43, 151, 41, 155, 41), 0x234772, 2)
        stroke(contour(148, 33, 151, 33, 153, 34, 155, 36,
            156, 33, 158, 31, 162, 30), 0x234772, 2)
        glaze(body)
        thumbLabels()
    }

    private fun xun() {
        // 正面向上展示吹口，指序从足部向上。
        val body = contour(92, 12,
            100, 6, 120, 6, 128, 12,
            160, 36, 198, 90, 191, 156,
            188, 188, 172, 217, 150, 222,
            129, 227, 91, 227, 70, 222,
            48, 217, 32, 188, 29, 156,
            22, 90, 60, 36, 92, 12)
        shell(body, 77, 75, 152, 0xFFD196, 0xCF7542, 0x923D26, 0x401F1C)
        oval(110, 15, 19, 8, 0xEEAC6D)
        oval(110, 15, 14, 6, 0x371B1A)
        oval(109, 13, 11, 3, 0x170E11)
        stroke(contour(60, 53, 84, 63, 136, 63, 160, 53), 0x713423, 3)
        stroke(contour(57, 57, 89, 69, 131, 69, 163, 57), 0xF5BB7A, 2)
        stroke(contour(39, 186, 78, 204, 142, 204, 181, 186), 0x60261E, 4)
        stroke(contour(46, 197, 84, 213, 136, 213, 174, 197), 0xEFA967, 2)
        stroke(contour(52, 205, 78, 217, 142, 217, 168, 205), 0x53221C, 4)
        // 刻划菱纹。
        diamond(110, 94, 10, 17)
        diamond(110, 131, 15, 20)
        diamond(110, 169, 9, 13)
        oval(110, 131, 5, 7, 0x71341D)
        thumbRest(110, 250, 0x75331F, 0xD6804A)
    }

    private fun thumbRest(x: Int, y: Int, edge: Int, glaze: Int) {
        oval(x, y, 58, 20, edge)
        oval(x, y - 2, 56, 17, glaze)
        stroke(contour(x - 35, y - 12, x - 19, y - 17, x + 19, y - 17, x + 35, y - 12), 0xFFE4B0, 2)
        diamond(x, y, 5, 8)
    }

    private fun diamond(x: Int, y: Int, w: Int, h: Int) {
        line(x, y - h, x - w, y, 0x6B301F, 3)
        line(x, y - h, x + w, y, 0x6B301F, 3)
        line(x, y + h, x - w, y, 0xFFCE83, 2)
        line(x, y + h, x + w, y, 0xFFCE83, 2)
    }

    private fun dizi() {
        band(8, 25, 624, 33, BAMBOO)
        line(18, 33, 624, 33, 0xFEE3A0, 2)
        line(18, 48, 624, 49, 0xB36D29, 1)
        band(5, 24, 51, 35, HORN)
        band(9, 24, 11, 35, BONE)
        band(50, 24, 9, 35, BONE)
        band(582, 24, 50, 35, HORN)
        band(583, 24, 8, 35, BONE)
        band(621, 24, 10, 35, BONE)
        for (x in listOf(69, 92, 145, 176, 226, 269, 300, 334, 373, 396, 437, 471, 507, 567)) {
            band(x, 24, 7, 35, HORN)
            line(x + 2, 25, x + 2, 57, 0xBA5140, 1)
        }
        band(247, 23, 20, 37, BRONZE)
        band(252, 23, 10, 37, SILVER)
        line(257, 23, 257, 59, 0x48342D, 2)
        oval(122, 41, 12, 10, 0xFFD588)
        oval(122, 40, 11, 9, 0x241517)
        oval(205, 41, 12, 10, 0x8F5026)
        oval(205, 40, 11, 9, 0xFFF1C7)
        line(199, 38, 211, 38, 0xDCC597, 1)
        line(199, 42, 211, 42, 0xDCC597, 1)
        oval(541, 41, 6, 6, 0x291B1D)
        oval(558, 41, 5, 5, 0x291B1D)
        stroke(contour(600, 25, 596, 98, 561, 72, 544, 97), 0x94202A, 4)
        oval(541, 98, 10, 9, 0x145747)
        oval(538, 95, 4, 3, 0x72C7AA)
        fill(contour(532, 99, 515, 99, 492, 96, 466, 110, 487, 116, 520, 119, 532, 105), 0xA01E2C)
        stroke(contour(526, 103, 510, 105, 497, 104, 477, 109), 0xF4623A, 2)
        band(525, 95, 5, 15, BRONZE)
    }

    private fun xiao() {
        band(36, 11, 28, 376, PURPLE)
        line(44, 19, 43, 380, 0xA67661, 1)
        line(56, 19, 57, 379, 0x42212A, 1)
        for (y in listOf(58, 132, 227, 325, 369)) {
            band(34, y, 32, 6, PURPLE)
            line(35, y + 1, 65, y + 1, 0xCEA17A, 1)
        }
        oval(50, 12, 15, 6, 0xDEA767)
        oval(50, 12, 12, 4, 0x130E14)
        stroke(contour(43, 14, 45, 34, 55, 34, 57, 14), 0xF3C77F, 3)
        fill(contour(44, 12, 45, 31, 55, 31, 56, 12), 0x150F13)
        band(35, 37, 30, 8, HORN)
        band(35, 40, 30, 2, BRONZE)
        oval(44, 341, 3, 4, 0x10090B)
        oval(56, 341, 3, 4, 0x10090B)
        oval(50, 352, 3, 4, 0x10090B)
        band(35, 377, 30, 9, BONE)
        oval(50, 387, 15, 4, 0x372421)
        oval(50, 387, 11, 2, 0x170E12)
        stroke(contour(38, 326, 2, 305, 10, 339, 12, 344), 0x842031, 3)
        oval(12, 345, 7, 7, 0x247160)
        oval(10, 343, 3, 2, 0x9AD3AD)
        fill(contour(11, 351, 4, 363, 10, 374, 3, 390, 11, 393, 18, 391, 23, 390, 15, 378, 22, 360, 14, 351), 0x9F1F31)
        line(13, 354, 12, 388, 0xEF5D38, 2)
        band(7, 354, 12, 4, BRONZE)
    }

    private fun shakuhachi() {
        val body = contour(28, 15,
            31, 103, 37, 244, 28, 327,
            27, 348, 19, 370, 12, 381,
            37, 393, 69, 396, 88, 381,
            72, 345, 67, 333, 68, 277,
            69, 218, 68, 106, 73, 15)
        cane(body)
        oval(50, 14, 23, 8, 0xE8BB74)
        oval(50, 14, 18, 6, 0x301718)
        fill(contour(29, 15, 39, 33, 61, 33, 72, 15, 69, 29, 60, 35, 50, 40, 38, 35, 34, 26, 29, 15), 0x231A1C)
        stroke(contour(31, 14, 40, 27, 60, 27, 70, 14), 0xFFF1BB, 2)
        node(64, 22)
        node(120, 21)
        band(29, 158, 42, 18, HORN)
        band(29, 159, 42, 3, BRONZE)
        band(29, 172, 42, 3, BRONZE)
        band(29, 166, 42, 2, SILVER)
        node(249, 20)
        node(290, 22)
        root(329, 24)
        root(346, 27)
        root(362, 32)
        root(377, 38)
        oval(50, 386, 36, 7, 0x794324)
        oval(50, 386, 24, 4, 0x28181A)
    }

    private fun node(y: Int, w: Int) {
        band(50 - w, y, w * 2, 7, ROOT)
        stroke(contour(50 - w, y, 43, y + 4, 55, y + 5, 50 + w, y), 0x865028, 2)
        stroke(contour(50 - w, y + 1, 43, y + 6, 55, y + 7, 50 + w, y + 1), 0xFCD581, 1)
    }

    private fun root(y: Int, w: Int) {
        node(y, w)
        for (i in -2..2) {
            val x = 50 + i * (w - 3) / 2
            oval(x, y - 3, 4, 5, 0x764428)
            oval(x, y - 3, 3, 3, 0xC08341)
            oval(x, y - 4, 2, 2, 0x502B1B)
        }
    }
}

private fun DrawScope.drawFingerHole(mark: HoleMark, center: Offset, radius: Float, color: Color, surface: Color) {
    if (radius <= 0f) return
    val ring = radius * 0.22f
    drawCircle(recess.copy(alpha = 0.65f), radius * 1.21f, center + Offset(0f, density))
    drawCircle(pearl, radius * 1.12f, center)
    when (mark) {
        HoleMark.CLOSED -> drawCircle(color, radius, center)
        HoleMark.OPEN -> {
            drawCircle(surface, radius, center)
            drawCircle(color, radius - ring / 2f, center, style = Stroke(ring))
        }
        HoleMark.HALF -> {
            drawCircle(surface, radius, center)
            clipRect(top = center.y, bottom = center.y + radius) { drawCircle(color, radius, center) }
            drawCircle(color, radius - ring / 2f, center, style = Stroke(ring))
        }
    }
}

// endregion

// region 乐器图标

/** 乐器切换条的线稿图标（设计坐标 24 × 24）。 */
@Composable
internal fun InstrumentGlyph(instrumentId: String, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val t = FigureTransform(Size(24f, 24f), Rect(Offset.Zero, size))
        val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(t.path { glyphShape(instrumentId) }, color, style = stroke)
        glyphDots(instrumentId).forEach { (x, y, r) -> drawCircle(color, r * t.scale, t.point(x, y)) }
    }
}

private fun DesignPath.glyphShape(id: String) {
    when (id) {
        // 竖立正视：吉他细腰、下箱宽、长琴颈、3+3 弦轴；尤克里里圆胖、短琴颈、2+2 弦轴。
        "guitar" -> {
            moveTo(12f, 22.6f)
            cubicTo(15.4f, 22.6f, 17.2f, 21f, 17.2f, 18.6f)
            cubicTo(17.2f, 16.6f, 15f, 16.4f, 15f, 14.8f)
            cubicTo(15f, 13.6f, 15.9f, 13.6f, 15.9f, 12.3f)
            cubicTo(15.9f, 10.9f, 14.4f, 10.2f, 13f, 10.2f)
            lineTo(11f, 10.2f)
            cubicTo(9.6f, 10.2f, 8.1f, 10.9f, 8.1f, 12.3f)
            cubicTo(8.1f, 13.6f, 9f, 13.6f, 9f, 14.8f)
            cubicTo(9f, 16.4f, 6.8f, 16.6f, 6.8f, 18.6f)
            cubicTo(6.8f, 21f, 8.6f, 22.6f, 12f, 22.6f)
            close()
            moveTo(11f, 10.2f); lineTo(11f, 5.2f)
            moveTo(13f, 10.2f); lineTo(13f, 5.2f)
            roundRect(10.1f, 0.8f, 3.8f, 4.4f, 1f)
            oval(10.4f, 13.1f, 3.2f, 3.2f)
            moveTo(9.8f, 19.6f); lineTo(14.2f, 19.6f)
        }
        "ukulele" -> {
            // 整体约为吉他的 0.78 倍、与吉他同一底线，一眼能看出是小一号的琴；尺寸小，省去琴码免得糊成一团。
            moveTo(12f, 22.4f)
            cubicTo(14.34f, 22.4f, 15.43f, 21.31f, 15.43f, 19.9f)
            cubicTo(15.43f, 18.66f, 14.57f, 18.42f, 14.57f, 17.56f)
            cubicTo(14.57f, 16.78f, 15.04f, 16.63f, 15.04f, 15.93f)
            cubicTo(15.04f, 14.99f, 13.95f, 14.44f, 12.78f, 14.44f)
            lineTo(11.22f, 14.44f)
            cubicTo(10.05f, 14.44f, 8.96f, 14.99f, 8.96f, 15.93f)
            cubicTo(8.96f, 16.63f, 9.43f, 16.78f, 9.43f, 17.56f)
            cubicTo(9.43f, 18.42f, 8.57f, 18.66f, 8.57f, 19.9f)
            cubicTo(8.57f, 21.31f, 9.66f, 22.4f, 12f, 22.4f)
            close()
            moveTo(11.22f, 14.44f); lineTo(11.22f, 10.7f)
            moveTo(12.78f, 14.44f); lineTo(12.78f, 10.7f)
            roundRect(10.67f, 8.2f, 2.65f, 2.5f, 0.8f)
            oval(10.99f, 16.24f, 2.03f, 2.03f)
        }
        "guqin" -> {
            moveTo(2f, 10f)
            lineTo(19f, 8.5f)
            quadTo(22.5f, 8.5f, 22.5f, 12f)
            quadTo(22.5f, 15.5f, 19f, 15.5f)
            lineTo(2f, 14f)
            close()
            for (y in listOf(11f, 12.3f, 13.4f)) {
                moveTo(3.5f, y - 0.4f)
                lineTo(18.5f, y)
            }
        }
        "ocarina" -> {
            moveTo(2f, 8f)
            cubicTo(2f, 3f, 14f, 4f, 21f, 5.5f)
            quadTo(24f, 6.5f, 21f, 8f)
            cubicTo(12f, 11f, 11f, 13f, 8f, 20f)
            lineTo(5f, 19f)
            cubicTo(9f, 10f, 2f, 13f, 2f, 8f)
            close()
        }
        "xun" -> {
            moveTo(10f, 3f)
            cubicTo(3f, 8f, 1f, 22f, 12f, 22f)
            cubicTo(23f, 22f, 21f, 8f, 14f, 3f)
            close()
        }
        "zhudi" -> {
            moveTo(3f, 19f); lineTo(19f, 3f)
            moveTo(5f, 21f); lineTo(21f, 5f)
            moveTo(3f, 19f); lineTo(5f, 21f)
            moveTo(19f, 3f); lineTo(21f, 5f)
        }
        "dongxiao" -> {
            roundRect(9.5f, 2.5f, 5f, 19.5f, 1.6f)
            moveTo(10.8f, 2.6f)
            quadTo(12f, 5f, 13.2f, 2.6f)
        }
        else -> {
            moveTo(10f, 2.5f)
            lineTo(14f, 2.5f)
            lineTo(15f, 18.5f)
            quadTo(16.2f, 22f, 12f, 22f)
            quadTo(7.8f, 22f, 9f, 18.5f)
            close()
            moveTo(9.6f, 8.5f); lineTo(14.4f, 8.5f)
            moveTo(9.3f, 14.5f); lineTo(14.7f, 14.5f)
        }
    }
}

private fun glyphDots(id: String): List<Triple<Float, Float, Float>> = when (id) {
    "guitar" -> listOf(1.7f, 3f, 4.3f).flatMap { y -> listOf(Triple(8.6f, y, 0.55f), Triple(15.4f, y, 0.55f)) }
    "ukulele" -> listOf(8.91f, 10f).flatMap { y -> listOf(Triple(9.58f, y, 0.5f), Triple(14.42f, y, 0.5f)) }
    "zhudi" -> listOf(Triple(16.6f, 7.4f, 0.9f)) +
        (0 until 3).map { Triple(12.6f - it * 1.9f, 11.4f + it * 1.9f, 0.75f) }
    "dongxiao" -> (0 until 4).map { Triple(12f, 8.5f + it * 3.2f, 0.8f) }
    "ocarina" -> listOf(Triple(5f, 8f, 0.9f), Triple(8f, 7f, 0.9f), Triple(11f, 9f, 0.9f), Triple(14f, 7f, 0.9f))
    "xun" -> listOf(9f, 15f).flatMap { x -> listOf(Triple(x, 11f, 1f), Triple(x, 15f, 1f)) }
    "guqin", "shakuhachi" -> emptyList()
    else -> listOf(Triple(12f, 11.5f, 0.75f), Triple(12f, 17f, 0.75f))
}

// endregion
