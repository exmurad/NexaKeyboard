package com.murad.nexakeyboard

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.view.animation.LinearInterpolator

/**
 * v2.10.26 — মোটা লোডিং স্পিনার (মুরাদের নির্দেশ ১১ ডিসেম্বর
 * ২০২৬): platform-এর progressBarStyleSmall রিং অনেক চিকন,
 * চোখে পড়ে না। এটা কাস্টম — প্রায় ৪dp মোটা আর্ক, গোল
 * মাথা, সমান গতিতে ঘোরে। অ্যাকাউন্ট বাটন (সাদা, ডার্ক
 * ব্যাকগ্রাউন্ডে) আর ভয়েস প্রসেসিং ইন্ডিকেটর (থিমের
 * textColor) — দুই জায়গাতেই একই স্পিনার, শুধু রং/আকার
 * আলাদা করে দেওয়া হয়।
 */
class ThickSpinnerDrawable(
    private val sizePx: Int,
    strokePx: Float,
    color: Int
) : Drawable(), Animatable {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        strokeCap = Paint.Cap.ROUND
        this.color = color
    }
    private val arcRect = RectF()
    private var angle = -90f
    private var animator: ValueAnimator? = null

    var color: Int
        get() = paint.color
        set(value) {
            if (paint.color != value) {
                paint.color = value
                invalidateSelf()
            }
        }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val inset = paint.strokeWidth / 2f
        arcRect.set(
            b.left + inset, b.top + inset,
            b.right - inset, b.bottom - inset
        )
        canvas.drawArc(arcRect, angle, 270f, false, paint)
    }

    override fun start() {
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                angle = -90f + (it.animatedValue as Float)
                invalidateSelf()
            }
            start()
        }
    }

    override fun stop() {
        animator?.cancel()
        animator = null
    }

    override fun isRunning(): Boolean = animator?.isRunning == true

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = sizePx
    override fun getIntrinsicHeight(): Int = sizePx
}
