package com.github.maplesukid.lreader.feature.reader.paging

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 起点 / 番茄风格贝塞尔仿真翻页控制器。
 *
 * 与生硬的直线折页不同，按真实书角物理坐标 `(touchX, touchY)` 驱动：
 * - 右半区 / 上下角起拖：跟着手指实时弯曲折角与柱面弧度，背面透出镜像反白页内容；
 * - 左半区右滑 / 点上一页：将上一页从左侧卷回铺平；
 * - 轻点左/右或音量键翻页：沿柔和斜弧抛物线自然掀起翻过。
 */
@Stable
internal class SimulationCurlController(
    private val pagerState: PagerState,
    private val scope: CoroutineScope,
    private val getWidth: () -> Float,
    private val getHeight: () -> Float,
    private val getPageCount: () -> Int,
) {
    var active by mutableStateOf(false)
        private set

    /** 1 = 翻向下一页（cur 页向左掀起）；-1 = 翻回上一页（cur-1 页从左向右铺平） */
    var dir by mutableStateOf(1)
        private set

    /** 触发本次翻页时所处的页码（防止 scrollToPage 提交瞬间把下一页误判成正在卷曲页导致闪帧） */
    var anchorPage by mutableStateOf(-1)
        private set

    /** true = 从右上角起卷；false = 从右下角起卷 */
    var fromTop by mutableStateOf(false)
        private set

    /** 当前页角尖在屏幕坐标的位置 */
    var touchX by mutableStateOf(0f)
        private set
    var touchY by mutableStateOf(0f)
        private set

    private val progressAnim = Animatable(0f)
    private var animJob: Job? = null
    private var pendingCommitPage: Int? = null

    fun reset() {
        animJob?.cancel()
        animJob = null
        pendingCommitPage = null
        anchorPage = -1
        active = false
    }

    /** 开始手指拖拽翻页 */
    fun beginDrag(turnDir: Int, curlFromTop: Boolean, initTipX: Float, initTipY: Float) {
        val pending = pendingCommitPage
        animJob?.cancel()
        animJob = null
        pendingCommitPage = null
        if (pending != null) {
            scope.launch { runCatching { pagerState.scrollToPage(pending) } }
        }
        anchorPage = pagerState.currentPage
        dir = turnDir
        fromTop = curlFromTop
        touchX = initTipX
        touchY = initTipY
        active = true
    }

    /** 跟手刷新角尖位置 */
    fun updateDrag(tipX: Float, tipY: Float) {
        if (!active) return
        touchX = tipX
        touchY = tipY
    }

    /** 松手收尾：过半或带足够甩手速度则顺滑翻完整页，否则回弹恢复 */
    fun finishDrag(complete: Boolean, targetPage: Int) {
        val w = getWidth().coerceAtLeast(1f)
        val h = getHeight().coerceAtLeast(1f)
        val sx = touchX
        val sy = touchY
        val isForwardExit = (dir > 0 && complete) || (dir < 0 && !complete)
        val ex = if (isForwardExit) -w * 0.92f else w
        val ey = if (isForwardExit) {
            if (fromTop) h * 0.08f else h * 0.92f
        } else {
            if (fromTop) 0f else h
        }
        val distFrac = (hypot((ex - sx).toDouble(), (ey - sy).toDouble()).toFloat() / w)
            .coerceIn(0.15f, 1.4f)
        val durMs = (160 + distFrac * 150f).toInt().coerceIn(170, 320)
        pendingCommitPage = if (complete) targetPage else null
        animJob?.cancel()
        animJob = scope.launch {
            try {
                progressAnim.snapTo(0f)
                progressAnim.animateTo(1f, tween(durMs, easing = FastOutSlowInEasing)) {
                    touchX = sx + (ex - sx) * value
                    touchY = sy + (ey - sy) * value
                }
                if (complete && targetPage in 0 until getPageCount()) {
                    runCatching { pagerState.scrollToPage(targetPage) }
                }
            } finally {
                pendingCommitPage = null
                anchorPage = -1
                active = false
            }
        }
    }

    /** 点击左右翻页键 / 音量键 / 自动跟读：沿自然拱弧翻过整页 */
    fun animateTapTurn(turnDir: Int, curlFromTop: Boolean, targetPage: Int) {
        val prevPending = pendingCommitPage
        animJob?.cancel()
        pendingCommitPage = targetPage
        animJob = scope.launch {
            try {
                if (prevPending != null && prevPending in 0 until getPageCount()) {
                    runCatching { pagerState.scrollToPage(prevPending) }
                }
                val total = getPageCount()
                if (targetPage !in 0 until total) return@launch
                val w = getWidth().coerceAtLeast(1f)
                val h = getHeight().coerceAtLeast(1f)
                anchorPage = pagerState.currentPage
                dir = turnDir
                fromTop = curlFromTop
                progressAnim.snapTo(0f)
                val startX = if (turnDir > 0) w * 0.94f else -w * 0.72f
                val endX = if (turnDir > 0) -w * 0.92f else w
                val durMs = if (turnDir > 0) 340 else 310
                touchX = startX
                touchY = computeTapArchY(0f, h, curlFromTop, turnDir)
                active = true
                progressAnim.animateTo(1f, tween(durMs, easing = FastOutSlowInEasing)) {
                    touchX = startX + (endX - startX) * value
                    touchY = computeTapArchY(value, h, curlFromTop, turnDir)
                }
                if (targetPage in 0 until getPageCount()) {
                    runCatching { pagerState.scrollToPage(targetPage) }
                }
            } finally {
                pendingCommitPage = null
                anchorPage = -1
                active = false
            }
        }
    }

    private fun computeTapArchY(p: Float, h: Float, top: Boolean, turnDir: Int): Float {
        val baseLift = if (turnDir > 0) 0.08f else 0.06f
        val peakLift = if (turnDir > 0) 0.16f else 0.12f
        val lift = h * (baseLift + peakLift * sin(PI * p).toFloat())
        return if (top) lift else (h - lift)
    }
}

/** 复用路径对象，避免翻页拖动每帧分配内存触发 GC 掉帧 */
internal class SimulationCurlPaths {
    val cutout = Path()
    val backFlap = Path()
    val castShadow = Path()
    val overhangShadowAB = Path()
    val overhangShadowAK = Path()
}

private fun lineIntersect(p1: Offset, p2: Offset, p3: Offset, p4: Offset): Offset {
    val a1 = p2.y - p1.y
    val b1 = p1.x - p2.x
    val c1 = a1 * p1.x + b1 * p1.y
    val a2 = p4.y - p3.y
    val b2 = p3.x - p4.x
    val c2 = a2 * p3.x + b2 * p3.y
    val det = a1 * b2 - a2 * b1
    if (abs(det) < 1e-3f) return p2
    return Offset(
        (b2 * c1 - b1 * c2) / det,
        (a1 * c2 - a2 * c1) / det,
    )
}

private fun normalizeOrZero(v: Offset): Offset {
    val len = hypot(v.x.toDouble(), v.y.toDouble()).toFloat()
    return if (len < 1e-3f) Offset.Zero else Offset(v.x / len, v.y / len)
}

/**
 * 贝塞尔卷曲页面绘制（前景裁切 + 下层投影 + 背面镜像反白透印 + 柱面立体高光）。
 */
internal fun ContentDrawScope.drawSimulationCurl(
    touchX: Float,
    touchY: Float,
    fromTop: Boolean,
    paletteBg: Color,
    isNight: Boolean,
    paths: SimulationCurlPaths,
) {
    val w = size.width
    val h = size.height
    if (w < 2f || h < 2f || touchX >= w - 1.5f) {
        drawContent()
        return
    }

    val rawAyCanon = if (fromTop) (h - touchY) else touchY
    val ax = touchX.coerceAtMost(w - 1.5f)
    // 保留最小折角高度，水平横滑时同样给出柔和自然的小斜角，并规避垂直渐近线除零
    val minPullUp = maxOf(10f, minOf(h * 0.10f, (w - ax).coerceAtLeast(0f) * 0.08f))
    val ay = rawAyCanon.coerceIn(h * 0.08f, (h - minPullUp).coerceAtLeast(h * 0.08f))

    val gx = (ax + w) * 0.5f
    val gy = (ay + h) * 0.5f
    val wg = (w - gx).coerceAtLeast(1f)
    val hg = (h - gy).coerceAtLeast(1f)

    val ex = gx - (hg * hg) / wg
    val hy = gy - (wg * wg) / hg
    val cx = ex - (w - ex) * 0.5f
    val jy = hy - (h - hy) * 0.5f

    fun pt(x: Float, y: Float) = Offset(x, if (fromTop) h - y else y)

    val aPt = pt(ax, ay)
    val fPt = pt(w, h)
    val ePt = pt(ex, h)
    val hPt = pt(w, hy)
    val cPt = pt(cx, h)
    val jPt = pt(w, jy)
    val bPt = lineIntersect(aPt, ePt, cPt, jPt)
    val kPt = lineIntersect(aPt, hPt, cPt, jPt)

    // De Casteljau 精准二分点：背面轮廓与正面裁切曲线共用同一二阶贝塞尔后半段，零缝隙无重影
    val cbMidCtrl = (ePt + bPt) * 0.5f
    val dPt = (cPt + ePt * 2f + bPt) * 0.25f
    val jkMidCtrl = (hPt + kPt) * 0.5f
    val iPt = (jPt + hPt * 2f + kPt) * 0.25f

    val cutout = paths.cutout
    cutout.reset()
    cutout.moveTo(jPt.x, jPt.y)
    cutout.quadraticTo(hPt.x, hPt.y, kPt.x, kPt.y)
    cutout.lineTo(aPt.x, aPt.y)
    cutout.lineTo(bPt.x, bPt.y)
    cutout.quadraticTo(ePt.x, ePt.y, cPt.x, cPt.y)
    cutout.lineTo(fPt.x, fPt.y)
    cutout.close()

    val backFlap = paths.backFlap
    backFlap.reset()
    backFlap.moveTo(dPt.x, dPt.y)
    backFlap.quadraticTo(cbMidCtrl.x, cbMidCtrl.y, bPt.x, bPt.y)
    backFlap.lineTo(aPt.x, aPt.y)
    backFlap.lineTo(kPt.x, kPt.y)
    backFlap.quadraticTo(jkMidCtrl.x, jkMidCtrl.y, iPt.x, iPt.y)
    backFlap.close()

    val pullDist = hypot((w - ax).toDouble(), (h - ay).toDouble()).toFloat()
    val liftStrength = (pullDist / (w * 0.16f)).coerceIn(0f, 1f)
    val uOut = normalizeOrZero(fPt - aPt)

    // 1) 当前页正面：抠除折角覆盖与下一页揭示区域，再补一层折角外缘投到正面上的软阴影
    clipPath(cutout, clipOp = ClipOp.Difference) {
        this@drawSimulationCurl.drawContent()

        val overhangW = 18.dp.toPx() * liftStrength
        if (overhangW > 0.5f) {
            val overhangAlpha = (if (isNight) 0.42f else 0.22f) * liftStrength
            // 沿 a -> b 外侧投影（远离 k 的一侧即为当前页正面）
            val nAB0 = normalizeOrZero(Offset(-(bPt.y - aPt.y), bPt.x - aPt.x))
            val nAB = if ((nAB0.x * (kPt.x - aPt.x) + nAB0.y * (kPt.y - aPt.y)) > 0f) {
                Offset(-nAB0.x, -nAB0.y)
            } else nAB0
            if (nAB != Offset.Zero) {
                val pShAB = paths.overhangShadowAB
                pShAB.reset()
                pShAB.moveTo(aPt.x, aPt.y)
                pShAB.lineTo(bPt.x, bPt.y)
                pShAB.lineTo(bPt.x + nAB.x * overhangW, bPt.y + nAB.y * overhangW)
                pShAB.lineTo(aPt.x + nAB.x * overhangW, aPt.y + nAB.y * overhangW)
                pShAB.close()
                drawPath(
                    path = pShAB,
                    brush = Brush.linearGradient(
                        colors = listOf(Color.Black.copy(alpha = overhangAlpha), Color.Transparent),
                        start = aPt,
                        end = aPt + nAB * overhangW,
                    ),
                )
            }

            // 沿 a -> k 外侧投影（远离 b 的一侧即为当前页正面）
            val nAK0 = normalizeOrZero(Offset(-(kPt.y - aPt.y), kPt.x - aPt.x))
            val nAK = if ((nAK0.x * (bPt.x - aPt.x) + nAK0.y * (bPt.y - aPt.y)) > 0f) {
                Offset(-nAK0.x, -nAK0.y)
            } else nAK0
            if (nAK != Offset.Zero) {
                val pShAK = paths.overhangShadowAK
                pShAK.reset()
                pShAK.moveTo(aPt.x, aPt.y)
                pShAK.lineTo(kPt.x, kPt.y)
                pShAK.lineTo(kPt.x + nAK.x * overhangW, kPt.y + nAK.y * overhangW)
                pShAK.lineTo(aPt.x + nAK.x * overhangW, aPt.y + nAK.y * overhangW)
                pShAK.close()
                drawPath(
                    path = pShAK,
                    brush = Brush.linearGradient(
                        colors = listOf(Color.Black.copy(alpha = overhangAlpha), Color.Transparent),
                        start = aPt,
                        end = aPt + nAK * overhangW,
                    ),
                )
            }
        }
    }

    // 2) 折痕右下投影：投向被露出的下一页纸面（先于背面绘制，会被不透明背面自然裁齐在折脊之下）
    val castW = minOf(w * 0.09f, 30.dp.toPx()) * liftStrength
    if (castW > 0.5f && uOut != Offset.Zero) {
        val off = uOut * castW
        val castShadow = paths.castShadow
        castShadow.reset()
        castShadow.moveTo(cPt.x, cPt.y)
        castShadow.quadraticTo(ePt.x, ePt.y, dPt.x, dPt.y)
        castShadow.lineTo(iPt.x, iPt.y)
        castShadow.quadraticTo(hPt.x, hPt.y, jPt.x, jPt.y)
        castShadow.lineTo(jPt.x + off.x, jPt.y + off.y)
        castShadow.quadraticTo(hPt.x + off.x, hPt.y + off.y, iPt.x + off.x, iPt.y + off.y)
        castShadow.lineTo(dPt.x + off.x, dPt.y + off.y)
        castShadow.quadraticTo(ePt.x + off.x, ePt.y + off.y, cPt.x + off.x, cPt.y + off.y)
        castShadow.close()

        val midRidge = (dPt + iPt) * 0.5f
        clipPath(cutout) {
            drawPath(
                path = castShadow,
                brush = Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Black.copy(alpha = (if (isNight) 0.50f else 0.28f) * liftStrength),
                        0.45f to Color.Black.copy(alpha = (if (isNight) 0.20f else 0.10f) * liftStrength),
                        1.0f to Color.Transparent,
                    ),
                    start = midRidge,
                    end = midRidge + off,
                ),
            )
        }
    }

    // 3) 卷曲纸页背面：当前页按折痕中垂线镜像翻转 + 纸背半透底色压淡 + 柱面卷曲高光与折痕暗部
    clipPath(backFlap) {
        val gPt = (aPt + fPt) * 0.5f
        val fa = aPt - fPt
        val angleDeg = Math.toDegrees(atan2(fa.y.toDouble(), fa.x.toDouble())).toFloat()
        withTransform({
            translate(left = gPt.x, top = gPt.y)
            rotate(degrees = angleDeg, pivot = Offset.Zero)
            scale(scaleX = -1f, scaleY = 1f, pivot = Offset.Zero)
            rotate(degrees = -angleDeg, pivot = Offset.Zero)
            translate(left = -gPt.x, top = -gPt.y)
        }) {
            this@drawSimulationCurl.drawContent()
        }

        // 模拟真实纸背透印感：盖一层同色半透纸底，让镜像文字隐约透出而不喧宾夺主
        drawRect(color = paletteBg.copy(alpha = if (isNight) 0.72f else 0.76f))

        // 柱面弯曲光影：从折脊 d-i 垂直扫向角尖 a（暗沟 → 柱面反光高光 → 平滑纸背）
        val ridgeMid = (dPt + iPt) * 0.5f
        val ridgeSpan = (aPt - ridgeMid).let {
            hypot(it.x.toDouble(), it.y.toDouble()).toFloat().coerceAtLeast(6f)
        }
        val toTip = if (uOut != Offset.Zero) Offset(-uOut.x, -uOut.y) else Offset(-1f, 0f)
        drawRect(
            brush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to Color.Black.copy(alpha = (if (isNight) 0.36f else 0.18f) * liftStrength),
                    0.16f to Color.White.copy(alpha = (if (isNight) 0.10f else 0.32f) * liftStrength),
                    0.48f to Color.Transparent,
                    1.0f to Color.Black.copy(alpha = (if (isNight) 0.16f else 0.07f) * liftStrength),
                ),
                start = ridgeMid,
                end = ridgeMid + toTip * ridgeSpan,
            ),
        )
    }
}