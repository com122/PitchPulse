package com.pitchpulse.wear

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import kotlin.math.hypot
import kotlin.math.min

/** Draws the compact and open states in one fixed bounds so metrics stay in place. */
internal class PauseSliderView(
    context: Context,
    private val confirmPause: () -> Unit,
    private val onPause: () -> Unit,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val rail = RectF()
    private val density = resources.displayMetrics.density
    private val labelSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val easeOut = PathInterpolator(.23f, 1f, .32f, 1f)
    private var expansion = 0f
    private var progress = 0f
    private var opened = false
    private var committed = false
    private var animator: ValueAnimator? = null
    private var pointer = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var moved = false

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "点开暂停"
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (committed) return true
        if (opened) confirmPause()
        else {
            opened = true
            contentDescription = "向右滑动暂停，可点两次打开确认"
            stateDescription = "已展开"
            settle(1f, 0f, 190L)
        }
        return true
    }

    fun collapse(): Boolean {
        if (!opened || committed) return false
        opened = false
        contentDescription = "点开暂停"
        stateDescription = null
        releasePointer()
        settle(0f, 0f, 160L)
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (committed) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointer = event.getPointerId(0)
                downX = event.x
                downY = event.y
                moved = false
                isPressed = true
                if (opened) {
                    animator?.cancel()
                    expansion = 1f
                    progress = 0f
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(pointer)
                if (index < 0) return true
                val dx = event.getX(index) - downX
                val dy = event.getY(index) - downY
                moved = moved || hypot(dx, dy) > slop
                if (opened) {
                    progress = (dx / swipeTravel()).coerceIn(0f, 1f)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (pointer == MotionEvent.INVALID_POINTER_ID) return true
                val dx = event.x - downX
                val dy = event.y - downY
                val tap = !moved && hypot(dx, dy) <= slop && event.x in 0f..width.toFloat() &&
                    event.y in 0f..height.toFloat()
                releasePointer()
                if (opened && completesPauseSwipe(dx, dy, swipeTravel())) {
                    progress = 1f
                    committed = true
                    invalidate()
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    onPause()
                } else if (tap) performClick()
                else if (opened) settle(1f, 0f, 160L)
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                releasePointer()
                if (opened) settle(1f, 0f, 160L)
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val halfWidth = width / 2f
        val inset = width * .09f * (1f - expansion)
        val centerY = height / 2f + (1f - expansion) * 4f * density
        val radius = min((19f + 4f * expansion) * density, height / 2f - 2f * density)
        rail.set(inset, centerY - radius, width - inset, centerY + radius)
        paint.style = Paint.Style.FILL
        paint.color = if (opened) 0xFF263E2C.toInt() else 0xFF1D3023.toInt()
        canvas.drawRoundRect(rail, radius, radius, paint)
        val thumbRadius = radius - 3.5f * density
        val thumbX = rail.left + radius + (rail.width() - 2 * radius) * progress
        if (progress > 0f) {
            val saved = canvas.save()
            canvas.clipRect(rail.left, rail.top, thumbX, rail.bottom)
            paint.color = 0xFF456B4B.toInt()
            canvas.drawRoundRect(rail, radius, radius, paint)
            canvas.restoreToCount(saved)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = if (opened || isFocused) 0xFF91CB93.toInt() else 0xFF54745A.toInt()
        canvas.drawRoundRect(rail, radius, radius, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFB5F59C.toInt()
        canvas.drawCircle(thumbX, centerY, thumbRadius * if (isPressed) .97f else 1f, paint)
        paint.color = 0xFF112419.toInt()
        for (side in -1..1 step 2) {
            val x = thumbX + side * 2.6f * density
            canvas.drawRoundRect(x - density, centerY - 4.5f * density, x + density,
                centerY + 4.5f * density, density, density, paint)
        }
        val ready = progress >= PAUSE_SWIPE_FRACTION
        val label = if (ready) "松手暂停" else if (opened) "右滑暂停  ›" else "点开暂停"
        paint.color = if (progress >= .18f && !ready) 0xA0E7F2E7.toInt() else 0xFFE7F2E7.toInt()
        paint.textSize = min(labelSize, rail.width() * .091f)
        canvas.drawText(label, halfWidth + if (ready) 0f else 10f * density,
            centerY - (paint.ascent() + paint.descent()) / 2f, paint)
    }

    private fun swipeTravel(): Float = (width - 46f * density).coerceAtLeast(1f)

    private fun releasePointer() {
        pointer = MotionEvent.INVALID_POINTER_ID
        isPressed = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun settle(toExpansion: Float, toProgress: Float, duration: Long) {
        animator?.cancel()
        val fromExpansion = expansion
        val fromProgress = progress
        if (!ValueAnimator.areAnimatorsEnabled() || !isShown) {
            expansion = toExpansion
            progress = toProgress
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = easeOut
            addUpdateListener {
                val fraction = it.animatedValue as Float
                expansion = fromExpansion + (toExpansion - fromExpansion) * fraction
                progress = fromProgress + (toProgress - fromProgress) * fraction
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        releasePointer()
        super.onDetachedFromWindow()
    }
}
