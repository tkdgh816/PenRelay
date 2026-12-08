package dev.penrelay.app

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import androidx.core.graphics.ColorUtils
import org.xmlpull.v1.XmlPullParser

/** 면 바깥의 둥근 가장자리에서 번진 빛만 안쪽에 그린다. */
class SurfaceHighlight : Drawable() {
    private val face = Path()
    private val outside = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var density = 1f
    private var tint = Color.WHITE
    private var drawableAlpha = 255
    var cornerRadius = 0f
        set(value) {
            field = value
            onBoundsChange(bounds)
            invalidateSelf()
        }

    override fun inflate(resources: Resources, parser: XmlPullParser, attrs: AttributeSet, theme: Resources.Theme?) {
        super.inflate(resources, parser, attrs, theme)
        density = resources.displayMetrics.density
        val attributes = resources.obtainAttributes(attrs, intArrayOf(android.R.attr.radius))
        try {
            cornerRadius = attributes.getDimension(0, 14f * density)
        } finally {
            attributes.recycle()
        }
        tint = resources.getColor(R.color.surface_highlight, theme)
        setAlpha(drawableAlpha)
    }

    override fun onBoundsChange(bounds: Rect) {
        face.rewind()
        outside.rewind()
        val left = bounds.left.toFloat()
        val top = bounds.top.toFloat()
        val right = bounds.right.toFloat()
        val bottom = bounds.bottom.toFloat()
        face.addRoundRect(left, top, right, bottom, cornerRadius, cornerRadius, Path.Direction.CW)
        val margin = 10f * density
        outside.addRect(left - margin, top - margin, right + margin, bottom + margin, Path.Direction.CW)
        outside.addPath(face)
        outside.fillType = Path.FillType.EVEN_ODD
    }

    override fun draw(canvas: Canvas) {
        val saved = canvas.save()
        canvas.clipPath(face)
        canvas.drawPath(outside, paint)
        canvas.restoreToCount(saved)
    }

    override fun getAlpha() = drawableAlpha
    override fun setAlpha(alpha: Int) {
        drawableAlpha = alpha
        val color = ColorUtils.setAlphaComponent(tint, Color.alpha(tint) * alpha / 255)
        paint.color = color
        paint.setShadowLayer(2.8f * density, 1.5f * density, 2f * density, color)
        invalidateSelf()
    }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Android에서 사용하지 않습니다.")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
