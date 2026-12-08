package dev.penrelay.app

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import androidx.core.graphics.ColorUtils
import org.xmlpull.v1.XmlPullParser

/** 카드 면 뒤의 한 광원에서 생기는 부드러운 우하단 그림자. */
class SoftSurfaceShadow : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var rightSpace = 0
    private var bottomSpace = 0
    private var inset = 0f
    private var tint = Color.TRANSPARENT
    private var opacity = 255
    var cornerRadius = 0f
        set(value) {
            field = value
            invalidateSelf()
        }

    override fun inflate(resources: Resources, parser: XmlPullParser, attrs: AttributeSet, theme: Resources.Theme?) {
        super.inflate(resources, parser, attrs, theme)
        val density = resources.displayMetrics.density
        rightSpace = resources.getDimensionPixelSize(R.dimen.shadow_right)
        bottomSpace = resources.getDimensionPixelSize(R.dimen.shadow_bottom)
        inset = density
        cornerRadius = 14f * density
        tint = resources.getColor(R.color.surface_shadow_tint, theme)
        updatePaint()
    }

    private fun updatePaint() {
        val color = ColorUtils.setAlphaComponent(tint, Color.alpha(tint) * opacity / 255)
        paint.color = color
        paint.setShadowLayer(3.5f * inset, 1.5f * inset, 2.25f * inset, color)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val r = (cornerRadius - inset).coerceAtLeast(0f)
        canvas.drawRoundRect(b.left + inset, b.top + inset,
            b.right - rightSpace - inset, b.bottom - bottomSpace - inset, r, r, paint)
    }

    override fun getAlpha() = opacity
    override fun setAlpha(alpha: Int) {
        opacity = alpha
        updatePaint()
        invalidateSelf()
    }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Android에서 사용하지 않습니다.")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
