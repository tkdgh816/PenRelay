package dev.penrelay.app.canvas.ui

import dev.penrelay.app.R
import dev.penrelay.app.canvas.editor.Brush
import dev.penrelay.app.canvas.editor.CanvasSurface
import dev.penrelay.app.canvas.editor.PenKind
import dev.penrelay.app.ui.PenRelayUi
import dev.penrelay.app.ui.PopupDialogBuilder
import dev.penrelay.app.ui.popupBody

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.*

internal fun PenRelayUi.buildCanvasToolbar(view: CanvasSurface, clearPage: (() -> Unit) -> Unit, undo: View, redo: View, sidebar: Boolean, changed: () -> Unit): LinearLayout {
    val row = commandGroup(sidebar)
    val history = if (sidebar) row().apply { spaceActions(this, commandGap); gravity = Gravity.CENTER; row.addView(this) } else row
    history.addView(undo)
    history.addView(redo)
    val brush = toolbarAction(view.brush.label) {}
    val erase = toolbarAction("지우개") {}
    val width = toolbarAction("") {}
    if (sidebar) insetButton(width,4,4)
    val selected = intArrayOf(android.R.attr.state_selected)
    val states = arrayOf(selected, intArrayOf())
    val colors = ColorStateList(states, intArrayOf(onAccent, ink))
    for ((button, iconId) in listOf(brush to R.drawable.penrelay_nib, erase to R.drawable.penrelay_eraser)) {
        button.background = android.graphics.drawable.StateListDrawable().apply {
            addState(selected, buttonSurface(accent))
            addState(intArrayOf(), buttonSurface(raised))
        }
        button.setTextColor(colors)
        button.compoundDrawableTintList = colors
        val glyph = context.getDrawable(iconId)!!.mutate().apply { setBounds(0,0,dp(18),dp(18)) }
        button.setCompoundDrawables(glyph,null,null,null)
        button.compoundDrawablePadding = dp(6)
        insetButton(button,4,4)
    }
    if (!sidebar) {
        brush.setSingleLine()
        val labelWidth = PenKind.entries.maxOf { android.text.Layout.getDesiredWidth(it.label,brush.paint) }
        brush.minWidth = maxOf(actionMinWidth, kotlin.math.ceil(labelWidth).toInt() + brush.compoundPaddingLeft + brush.compoundPaddingRight + dp(2))
    }
    fun select(value: Brush, persist: Boolean = true) {
        view.brush = value
        if (value.erases) view.lastEraser = value else view.lastInk = value
        fun label(button: Button, text: String) { if (button.text != text) button.text = text }
        val erasing = value.erases || view.temporaryErasing
        label(width, "굵기 · ${widthText(if (erasing) view.eraserWidth else view.penWidth)} px")
        label(brush, if (view.lastInk == Brush.Pen) view.penTexture.label else view.lastInk.label)
        label(erase, if (erasing) view.lastEraser.label else "지우개")
        brush.isSelected = !erasing
        erase.isSelected = erasing
        if (persist) changed()
    }
    view.onToolChanged = { select(view.brush) }
    view.onTemporaryEraserChanged = { select(view.brush,persist = false) }
    brush.setOnClickListener {
        if (view.brush.erases) select(view.lastInk) else PopupMenu(context,brush).apply {
            for (pen in PenKind.entries) {
                menu.add(1,pen.ordinal,pen.ordinal,pen.label).apply {
                    setOnMenuItemClickListener { view.selectPen(pen); select(view.brush); true }
                }
            }
            menu.setGroupCheckable(1,true,true)
            menu.setGroupDividerEnabled(true)
            menu.findItem(view.currentPen.ordinal).isChecked = true
            menu.add(0,View.NO_ID,PenKind.entries.size,"S펜 버튼으로 전환할 펜").setOnMenuItemClickListener {
                chooseCyclePens(view,changed); true
            }
        }.show()
    }
    fun confirmClear() = clearPage { select(view.lastInk) }
    erase.setOnLongClickListener { confirmClear(); true }
    erase.setOnClickListener {
        if (!view.brush.erases) select(view.lastEraser) else PopupMenu(context,erase).apply {
            for (tool in listOf(Brush.Partial,Brush.Whole))
                menu.add(tool.label).setOnMenuItemClickListener { select(tool); true }
            menu.add("페이지 전체 지우기").setOnMenuItemClickListener {
                confirmClear(); true
            }
        }.show()
    }
    row.addView(brush); row.addView(erase)
    select(view.brush, persist = false)
    val color = toolbarAction("색상") {}
    fun chip() {
        val dot = shape(view.penColor,10).apply { setBounds(0,0,dp(16),dp(16)) }
        color.setCompoundDrawables(dot,null,null,null); color.compoundDrawablePadding = dp(5)
        color.contentDescription = "색상 선택 · #%06X".format(view.penColor and 0xffffff)
    }
    chip()
    color.setOnClickListener {
        openPalette(view.penColor) { picked -> view.penColor = picked; select(view.lastInk); chip() }
    }
    row.addView(color)
    width.setOnClickListener {
        brushSettings(view) { select(view.brush) }
    }
    row.addView(width)
    row.background = shape(card,14); inset(row,0,2)
    return row
}
private fun PenRelayUi.widthText(value: Float) = if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()

private fun PenRelayUi.chooseCyclePens(view: CanvasSurface, changed: () -> Unit) {
    val pens = PenKind.entries
    val checked = BooleanArray(pens.size) { pens[it] in view.cyclePens }
    PopupDialogBuilder(context).setTitle("S펜 버튼으로 전환할 펜")
        .setMultiChoiceItems(pens.map { it.label }.toTypedArray(),checked) { dialog, index, enabled ->
            checked[index] = enabled
            (dialog as android.app.AlertDialog).getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = checked.any { it }
        }.setNegativeButton("취소",null).setPositiveButton("적용") { _,_ ->
            view.cyclePens = pens.filterIndexed { index,_ -> checked[index] }.toSet()
            changed()
        }.show()
}

private fun PenRelayUi.brushSettings(view: CanvasSurface, applied: () -> Unit) {
    val panel = column().apply { inset(this,20,8) }
    val erasing = view.brush.erases
    val widths = if (erasing) (1..288).map { it.toFloat() }
        else (1..20).map { it / 5f } + (5..96).map { it.toFloat() }
    val start = widths.indices.minBy { kotlin.math.abs(widths[it] - view.activeWidth) }
    val amount = label("굵기 · ${widthText(widths[start])} px", 18)
    val bar = slider("굵기", widths.lastIndex, start) { amount.text = "굵기 · ${widthText(widths[it])} px" }
    panel.addView(amount)
    panel.addView(row().apply {
        spaceActions(this)
        addView(symbolAction("−") { bar.progress-- }.apply { contentDescription = "굵기 한 단계 줄이기" })
        addView(bar, LinearLayout.LayoutParams(0, -2, 1f))
        addView(symbolAction("+") { bar.progress++ }.apply { contentDescription = "굵기 한 단계 늘리기" })
    }, afterDescription())
    var strength = if (view.pressureEnabled) view.pressureStrength else 0
    if (!erasing) {
        val level = label("필압 반영 · $strength%")
        panel.addView(level)
        panel.addView(slider("필압 반영 정도", 100, strength) {
            strength = it
            level.text = "필압 반영 · $it%"
        })
    }
    PopupDialogBuilder(context).setTitle(if (erasing) "지우개 굵기" else "${view.brush.label} 설정")
        .setView(popupBody(panel))
        .setNegativeButton("취소",null).setPositiveButton("적용") { _,_ ->
            view.activeWidth = widths[bar.progress]
            if (!erasing) {
                view.pressureStrength = strength
                view.pressureEnabled = strength > 0
            }
            applied()
        }.show()
}

private fun PenRelayUi.openPalette(initial: Int, apply: (Int) -> Unit) {
    val config = context.resources.configuration
    val wide = config.screenWidthDp >= 560
    val dialogWidth = (config.screenWidthDp-32).coerceIn(240,780)
    val panel = LinearLayout(context).apply {
        orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        inset(this,16,8); gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
    }
    val options = column().apply { inset(this,10,8) }
    val sample = label("",15,ink,true).apply { gravity = Gravity.CENTER; minHeight = dp(40) }
    fun preview(color: Int) {
        sample.background = shape(color,16)
        sample.text = "#%06X".format(color and 0xffffff)
        sample.setTextColor(if (Color.luminance(color) > .4f) Color.BLACK else Color.WHITE)
    }
    val wheel = InkPalette(context,initial,::preview).apply {
        contentDescription = "바깥 고리에서 색상, 안쪽 면에서 채도와 밝기 선택"
    }
    val wheelSize = minOf(if (wide) (dialogWidth-48)*3/5 else dialogWidth-40,
        (config.screenHeightDp-180).coerceAtLeast(256),420)
    panel.addView(wheel,LinearLayout.LayoutParams(dp(wheelSize),dp(wheelSize)))
    panel.addView(options,if (wide) LinearLayout.LayoutParams(0,-2,1f) else LinearLayout.LayoutParams(-1,-2))
    options.addView(sample,LinearLayout.LayoutParams(-1,dp(44)))
    options.addView(label("추천 색상",15,ink,true).apply { inset(this,2,8) })
    val colors = listOf("먹색" to 0xff20212c, "회색" to 0xff888895, "흰색" to 0xffffffff,
        "빨강" to 0xffd94950, "주황" to 0xfff48a43, "노랑" to 0xfff6d45e,
        "초록" to 0xff309e66, "청록" to 0xff32aaa3, "하늘" to 0xff62b7e7,
        "파랑" to 0xff356dc5, "보라" to 0xff6550c9, "분홍" to 0xffdc6892)
    val paletteRows = column().also(::spaceActions)
    options.addView(paletteRows)
    val optionsWidth = if (wide) dialogWidth - wheelSize - 52 else dialogWidth - 52
    val columns = ((optionsWidth + 8) / (42 + 8)).coerceIn(1, if (wide) 3 else 6)
    for (group in colors.chunked(columns)) {
        val swatches = row().also(::spaceActions)
        for ((name,argb) in group) {
            val button = ImageButton(context).apply {
                contentDescription = name
                backgroundTintList = null
                background = buttonSurface(card)
                stateListAnimator = null
                elevation = 0f
                minimumHeight = dp(48)
                insetButton(this,3,8)
                val disc = shape(argb.toInt(),30).apply { setStroke(dp(1),0x28000000) }
                setImageDrawable(disc.apply { setSize(dp(30),dp(30)) })
                scaleType = ImageView.ScaleType.CENTER
                setOnClickListener { wheel.select(argb.toInt()) }
            }
            swatches.addView(button,LinearLayout.LayoutParams(0,-2,1f))
        }
        repeat(columns - group.size) { swatches.addView(Space(context), LinearLayout.LayoutParams(0,1,1f)) }
        paletteRows.addView(swatches,LinearLayout.LayoutParams(-1,-2))
    }
    preview(initial)
    PopupDialogBuilder(context).setTitle("색상 팔레트")
        .setView(popupBody(panel))
        .setNegativeButton("취소",null).setPositiveButton("적용") { _,_ -> apply(wheel.color) }
        .show().window?.apply {
            setLayout(dp(dialogWidth),-2)
        }
}
private fun PenRelayUi.slider(name: String, limit: Int, value: Int, update: (Int) -> Unit) = SeekBar(context).apply {
    contentDescription = name; max = limit; progress = value; minimumHeight = dp(48)
    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = update(progress)
        override fun onStartTrackingTouch(bar: SeekBar) {}
        override fun onStopTrackingTouch(bar: SeekBar) {}
    })
}
