package dev.gallerykeeper

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.animation.DecelerateInterpolator

internal object GalleryStyle {
    const val BACKGROUND = 0xFF090A09.toInt()
    const val SURFACE = 0xFF171815.toInt()
    const val SURFACE_HIGH = 0xFF20211C.toInt()
    const val BORDER = 0xFF393A2E.toInt()
    const val YELLOW = 0xFFFFD438.toInt()
    const val TEXT = 0xFFF5F3EA.toInt()
    const val MUTED = 0xFFAAA99A.toInt()

    fun dp(context: Context, value: Number): Int =
        (value.toFloat() * context.resources.displayMetrics.density + 0.5f).toInt()

    fun shape(context: Context, fill: Int, radius: Number = 16, border: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = dp(context, radius).toFloat()
            if (border != null) setStroke(dp(context, 1), border)
        }

    fun ripple(context: Context, fill: Int, radius: Number = 14, border: Int? = null): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x55FFD438), shape(context, fill, radius, border),
            shape(context, Color.WHITE, radius))

    fun enter(view: View, index: Int = 0) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        view.alpha = 0f
        view.translationY = dp(view.context, 10).toFloat()
        view.animate().alpha(1f).translationY(0f).setStartDelay((index * 28L).coerceAtMost(140L))
            .setDuration(210).setInterpolator(DecelerateInterpolator(1.6f)).start()
    }
}

internal class GridBackground(context: Context) : Drawable() {
    private val step = GalleryStyle.dp(context, 28).toFloat()
    private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GalleryStyle.BACKGROUND }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF242419.toInt()
        strokeWidth = GalleryStyle.dp(context, 0.7).toFloat().coerceAtLeast(1f)
    }
    private val intersection = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF343326.toInt() }

    override fun draw(canvas: Canvas) {
        val bounds = bounds
        canvas.drawRect(bounds, base)
        var x = bounds.left.toFloat()
        while (x <= bounds.right) {
            canvas.drawLine(x, bounds.top.toFloat(), x, bounds.bottom.toFloat(), line)
            x += step
        }
        var y = bounds.top.toFloat()
        while (y <= bounds.bottom) {
            canvas.drawLine(bounds.left.toFloat(), y, bounds.right.toFloat(), y, line)
            y += step
        }
        var dotX = bounds.left + step * 2
        while (dotX < bounds.right) {
            var dotY = bounds.top + step * 2
            while (dotY < bounds.bottom) {
                canvas.drawCircle(dotX, dotY, GalleryStyle.dpFromStep(step), intersection)
                dotY += step * 4
            }
            dotX += step * 4
        }
    }

    override fun setAlpha(alpha: Int) { base.alpha = alpha; line.alpha = alpha; intersection.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) {
        base.colorFilter = colorFilter; line.colorFilter = colorFilter; intersection.colorFilter = colorFilter
    }
    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = PixelFormat.OPAQUE
}

private fun GalleryStyle.dpFromStep(step: Float): Float = (step / 28f).coerceAtLeast(1f)
