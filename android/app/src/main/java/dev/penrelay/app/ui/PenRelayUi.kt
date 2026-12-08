package dev.penrelay.app.ui

import dev.penrelay.app.R
import dev.penrelay.app.SoftSurfaceShadow
import dev.penrelay.app.SurfaceHighlight
import dev.penrelay.app.canvas.editor.CanvasSurface
import dev.penrelay.app.canvas.ui.CanvasStrip

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.graphics.ColorUtils

internal class PenRelayUi(val context: Context) {
    val ink = context.getColor(R.color.satin_ink)
    val accent = context.getColor(R.color.satin_accent)
    val onAccent = context.getColor(R.color.satin_on_accent)
    val card = context.getColor(R.color.satin_card)
    val raised = context.getColor(R.color.satin_raised)
    val paper = context.getColor(R.color.satin_canvas)
    private val muted = context.getColor(R.color.satin_secondary)
    private val rim = context.getColor(R.color.satin_rim)
    private val focus = context.getColor(R.color.satin_focus)
    val actionMinWidth = context.resources.getDimensionPixelSize(R.dimen.action_min_width)
    val commandGap = context.resources.getDimensionPixelSize(R.dimen.command_gap)
    private val font = context.resources.getFont(R.font.pretendard)
    fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
    fun shape(color: Int, radius: Int = 14) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    fun label(value: String, size: Int = 14, color: Int = muted, bold: Boolean = false) = TextView(context).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        typeface = Typeface.create(font, if (bold) 600 else 400, false)
    }
    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun afterDescription() = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = context.resources.getDimensionPixelSize(R.dimen.description_action_gap)
    }
    fun inset(view: View, h: Int, v: Int) = view.setPadding(dp(h), dp(v), dp(h), dp(v))
    fun insetButton(view: View, h: Int, v: Int) {
        val shadow = context.resources.getDimensionPixelSize(R.dimen.shadow_bottom)
        val top = (dp(v) - shadow / 2).coerceAtLeast(0)
        view.setPadding(dp(h), top, dp(h), top + shadow)
    }
    private fun controlSurface(fill: Int, radius: Int): RippleDrawable {
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(fill, radius).apply { setStroke(dp(2), focus) })
            addState(intArrayOf(), shape(fill, radius).apply { setStroke(dp(1), rim) })
        }
        return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 48)), states, null)
    }
    fun raisedSurface(face: Drawable, radius: Int): Drawable {
        val surface = context.getDrawable(R.drawable.raised_surface)!!.mutate() as LayerDrawable
        val shadow = surface.findDrawableByLayerId(R.id.surface_shadow) as SoftSurfaceShadow
        shadow.cornerRadius = dp(radius).toFloat()
        val light = surface.findDrawableByLayerId(R.id.surface_highlight) as SurfaceHighlight
        light.cornerRadius = dp(radius).toFloat()
        surface.setDrawableByLayerId(R.id.surface_face, face)
        return surface
    }
    fun buttonSurface(fill: Int, radius: Int = 14) =
        InsetDrawable(raisedSurface(controlSurface(fill, radius), radius), dp(1), 0, 0, 0)

    fun spaceActions(group: LinearLayout) = spaceActions(group, context.resources.getDimensionPixelSize(R.dimen.action_gap))
    fun spaceActions(group: LinearLayout, gap: Int) {
        group.dividerDrawable = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setSize(gap, gap)
        }
        group.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }
    fun radioGroup() = RadioGroup(context).apply {
        orientation = LinearLayout.VERTICAL
        val fill = ColorUtils.blendARGB(card, raised, .5f)
        background = raisedSurface(shape(fill, 16).apply { setStroke(dp(1), rim) }, 16)
        val right = resources.getDimensionPixelSize(R.dimen.shadow_right)
        val bottom = resources.getDimensionPixelSize(R.dimen.shadow_bottom)
        setPadding(dp(4), dp(4), dp(4) + right, dp(4) + bottom)
        dividerDrawable = GradientDrawable().apply {
            setColor(ColorUtils.setAlphaComponent(muted, 42))
            setSize(1, dp(1))
        }
        dividerPadding = dp(10)
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }
    private fun style(button: Button, fill: Int, foreground: Int) {
        button.backgroundTintList = null
        button.background = buttonSurface(fill)
        button.stateListAnimator = null
        button.elevation = 0f
        button.setTextColor(foreground)
        button.gravity = Gravity.CENTER
        button.includeFontPadding = false
        button.typeface = Typeface.create(font, 500, false)
        insetButton(button,12,8)
    }
    fun card(title: String, compact: Boolean = false) = column().apply {
        val radius = if (compact) 20 else 24
        val face = GradientDrawable(GradientDrawable.Orientation.TL_BR, null).apply {
            setColors(intArrayOf(raised, card, card, raised), floatArrayOf(0f, .035f, .985f, 1f))
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), rim)
        }
        background = raisedSurface(face, radius)
        inset(this, 18, 16)
        addView(label(title, 19, ink).apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(10) })
    }
    fun primary(button: Button) = style(button, accent, onAccent)
    fun action(title: String, click: () -> Unit): Button = Button(context).apply {
        text = title; isAllCaps = false; minHeight = dp(48)
        minWidth = actionMinWidth; minimumWidth = actionMinWidth; letterSpacing = 0f; textSize = 14f
        style(this,raised,ink)
        setOnClickListener { click() }
    }
    fun symbolAction(symbol: String, click: () -> Unit) = action(symbol, click).apply {
        minWidth = 0
        minimumWidth = 0
    }
    fun showExpanded(button: Button, expanded: Boolean) {
        button.isSelected = expanded
        button.stateDescription = if (expanded) "펼쳐짐" else "접힘"
        button.background = buttonSurface(if (expanded) accent else raised)
        button.setTextColor(if (expanded) onAccent else ink)
        insetButton(button, 8, 4)
    }
    fun pageTitle(title: String) = label(title, 30, ink).apply {
        typeface = Typeface.create(font, 350, false)
        isAccessibilityHeading = true
    }
    fun modeText(title: String, detail: String) = android.text.SpannableString("$title\n$detail").apply {
        val start = title.length + 1
        setSpan(android.text.style.RelativeSizeSpan(.78f), start, length, 0)
        setSpan(android.text.style.ForegroundColorSpan(muted), start, length, 0)
    }
    fun mode(caption: CharSequence, glyph: Int, click: () -> Unit) = Button(context).apply {
        backgroundTintList = null
        background = raisedSurface(controlSurface(context.getColor(R.color.satin_mode_card), 20), 20)
        stateListAnimator = null
        elevation = 0f
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        includeFontPadding = false
        isAllCaps = false
        minWidth = actionMinWidth
        minHeight = dp(88)
        maxLines = 3
        ellipsize = android.text.TextUtils.TruncateAt.END
        textSize = 19f
        letterSpacing = 0f
        typeface = Typeface.create(font, 500, false)
        setTextColor(ink)
        text = caption
        insetButton(this, 20, 14)
        val icon = context.getDrawable(glyph)!!.mutate().apply { setTint(accent); setBounds(0, 0, dp(28), dp(28)) }
        compoundDrawablePadding = dp(16)
        setCompoundDrawablesRelative(icon, null, null, null)
        setOnClickListener { click() }
    }
    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    fun commandGroup(sidebar: Boolean) = (if (sidebar) column() else row()).also { spaceActions(it, commandGap) }
    fun toolbarAction(title: String, click: () -> Unit) = action(title,click).apply { height = dp(48) }
    fun workArea(sidebar: Boolean, navigation: LinearLayout, tools: LinearLayout, commands: LinearLayout,
        surface: View, strip: View? = null) = LinearLayout(context).apply {
        setBackgroundColor(paper)
        if (sidebar) {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            val width = maxOf(dp(112), dp(48) * 2 + commandGap + dp(4) * 2)
            addView(workSidebar(navigation,tools,commands),LinearLayout.LayoutParams(width,-1))
            if (strip != null) addView(strip,LinearLayout.LayoutParams(CanvasStrip.sidebarWidth(context),-1))
            addView(surface,LinearLayout.LayoutParams(0,-1,1f))
        } else {
            orientation = LinearLayout.VERTICAL
            addView(if (surface is CanvasSurface) canvasToolbar(navigation, tools, commands)
                else workToolbar(navigation, tools, commands))
            if (strip != null) addView(strip,LinearLayout.LayoutParams(-1,-2))
            addView(surface,LinearLayout.LayoutParams(-1,0,1f))
        }
    }
    private fun canvasToolbar(pages: LinearLayout, editor: LinearLayout, commands: LinearLayout): View {
        val content = row()
        for (group in listOf(pages, editor, commands)) {
            for (index in 0 until group.childCount) {
                (group.getChildAt(index) as? Button)?.setSingleLine()
            }
            content.addView(group, LinearLayout.LayoutParams(-2, -2).apply {
                if (group !== pages) marginStart = commandGap
            })
        }
        return rail(content).apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = true
            setBackgroundColor(card)
        }
    }
    private fun workToolbar(pages: LinearLayout, editor: LinearLayout, commands: LinearLayout): View {
        // 탐색과 세션 명령은 양끝에 고정하고, 손가락으로 넘길 수 있는 편집 도구만 별도 줄에 둔다.
        val navigation = row().apply {
            addView(pages)
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(commands)
        }
        return column().apply {
            spaceActions(this, commandGap)
            setBackgroundColor(card)
            addView(rail(navigation).apply { isFillViewport = true })
            addView(rail(editor).apply {
                isFillViewport = true
                editor.gravity = Gravity.CENTER
            })
        }
    }
    fun rail(row: LinearLayout) = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(row); inset(this, 8, 0)
    }
    private fun workSidebar(pages: LinearLayout, editor: View, commands: LinearLayout): View {
        return ScrollView(context).apply {
            isFillViewport = true
            setBackgroundColor(card)
            addView(object : FrameLayout(context) {
                init {
                    inset(this,4,4)
                    addView(pages,LayoutParams(-1,-2,Gravity.TOP))
                    addView(editor,LayoutParams(-1,-2,Gravity.CENTER_VERTICAL))
                    addView(commands,LayoutParams(-1,-2,Gravity.BOTTOM))
                }
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    super.onMeasure(widthMeasureSpec,heightMeasureSpec)
                    val needed = editor.measuredHeight + 2 * (maxOf(pages.measuredHeight,commands.measuredHeight) + commandGap) +
                        paddingTop + paddingBottom
                    setMeasuredDimension(measuredWidth,resolveSize(needed,heightMeasureSpec))
                }
            })
        }
    }
    fun historyButton(title: String, glyph: Int, click: () -> Unit) = ImageButton(context).apply {
        contentDescription = title
        tooltipText = title
        layoutParams = LinearLayout.LayoutParams(dp(48),dp(48))
        backgroundTintList = null
        background = buttonSurface(raised)
        insetButton(this, 0, 0)
        stateListAnimator = null
        elevation = 0f
        setImageResource(glyph)
        setColorFilter(accent)
        scaleType = ImageView.ScaleType.CENTER
        setOnClickListener { click() }
    }
}
