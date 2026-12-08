package dev.penrelay.app.canvas.ui

import dev.penrelay.app.R
import dev.penrelay.app.canvas.library.PageBook
import dev.penrelay.app.canvas.library.PageEntry
import dev.penrelay.app.ui.PenRelayUi

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Color
import android.graphics.Paint
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ScrollView

internal class CanvasStrip(context: Context, private val book: PageBook, private val select: (PageEntry) -> Unit,
    private val actions: PageActions, private val vertical: Boolean = false, private val notes: Boolean = false) : FrameLayout(context) {
    companion object {
        private const val TILE_WIDTH = 96
        private const val TILE_HEIGHT = 80
        private const val TILE_RADIUS = 14
        private const val EDGE_SPACE = 8
        fun sidebarWidth(context: Context): Int {
            val density = context.resources.displayMetrics.density
            return (TILE_WIDTH * density + .5f).toInt() + 2 * (EDGE_SPACE * density + .5f).toInt() +
                context.resources.getDimensionPixelSize(R.dimen.shadow_right)
        }
    }
    private val ui = PenRelayUi(context)
    private val row = if (vertical) ui.column() else ui.row()
    private val scroll: FrameLayout = if (vertical) ScrollView(context) else HorizontalScrollView(context)
    private data class CanvasDrag(val strip: CanvasStrip, val id: String)
    private var hover: View? = null
    private var dragPosition = 0f
    private fun highlight(tile: View?) {
        if (tile === hover) return
        val previous = hover
        hover = tile
        previous?.let(::updateOutline)
        tile?.let(::updateOutline)
    }
    private fun updateOutline(tile: View) {
        val face = (tile as FrameLayout).getChildAt(0)
        face.foreground = when {
            tile === hover -> ui.shape(Color.TRANSPARENT,TILE_RADIUS).apply { setStroke(ui.dp(3),ui.accent) }
            tile.isSelected -> ui.shape(Color.TRANSPARENT,TILE_RADIUS).apply { setStroke(ui.dp(2),ui.accent) }
            else -> null
        }
    }
    private fun target(): View? {
        val point = dragPosition + if (vertical) scroll.scrollY else scroll.scrollX
        return (0 until row.childCount).map { row.getChildAt(it) }.filter { it.tag is PageEntry }.minByOrNull {
            kotlin.math.abs(point - if (vertical) (it.top + it.bottom) / 2f else (it.left + it.right) / 2f)
        }
    }
    private val edgeScroll = object : Runnable {
        override fun run() {
            val extent = if (vertical) scroll.height else scroll.width
            val edge = ui.dp(28)
            val step = when {
                dragPosition < edge -> -ui.dp(8)
                dragPosition > extent - edge -> ui.dp(8)
                else -> return
            }
            val canScroll = if (vertical) scroll.canScrollVertically(step) else scroll.canScrollHorizontally(step)
            if (canScroll) {
                if (vertical) scroll.scrollBy(0,step) else scroll.scrollBy(step,0)
                highlight(target())
                scroll.postOnAnimation(this)
            }
        }
    }
    init {
        scroll.isScrollbarFadingEnabled = false
        setBackgroundColor(ui.card)
        ui.inset(row, EDGE_SPACE, EDGE_SPACE)
        ui.spaceActions(row)
        scroll.addView(row)
        addView(scroll, LayoutParams(-1, if (vertical) -1 else -2))
        scroll.setOnDragListener { _,event ->
            val drag = event.localState as? CanvasDrag
            if (drag?.strip !== this) return@setOnDragListener false
            when (event.action) {
                DragEvent.ACTION_DRAG_LOCATION -> {
                    dragPosition = if (vertical) event.y else event.x
                    highlight(target())
                    scroll.removeCallbacks(edgeScroll)
                    edgeScroll.run()
                }
                DragEvent.ACTION_DROP -> {
                    dragPosition = if (vertical) event.y else event.x
                    (target()?.tag as? PageEntry)?.let { target ->
                        if (notes) actions.moveNote(drag.id,target.id) else actions.movePage(drag.id,target.id)
                    }
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    scroll.removeCallbacks(edgeScroll)
                    highlight(null)
                }
            }
            true
        }
        refresh()
    }
    fun refresh() {
        highlight(null)
        row.removeAllViews()
        if (notes) {
            val choices = book.noteChoices()
            for (note in choices) {
                val card = noteCard(note)
                enableDrag(card,note,choices.size)
                addTile(card,note)
            }
            addButton("새 노트",actions::addNote)
            return
        }
        val docs = book.pagesInSelectedNote()
        docs.forEachIndexed { index, doc ->
            val thumb = PageThumbnail(context,book,doc).apply {
                background = ui.shape(ui.raised,TILE_RADIUS)
                clipToOutline = true
                tag = doc.id
                isSelected = doc === book.selected
                contentDescription = "페이지 ${index + 1}"
                isFocusable = true
                setOnClickListener { if (doc !== book.selected) select(doc) }
                enableDrag(this,doc,docs.size)
            }
            val tile = FrameLayout(context).apply {
                // 썸네일 뷰의 문서 태그는 필기 변경 시 다시 그리기에 사용한다.
                addView(thumb,FrameLayout.LayoutParams(-1,-1))
                addMenuButton(this,"페이지 ${index + 1} 작업") { actions.pageMenu(it,doc,index) }
            }
            addTile(tile,doc)
        }
        addButton("페이지 바로 추가",actions::addPage)
    }
    private fun reveal(tile: View) = post {
        if (tile.parent === row) {
            if (vertical) scroll.scrollTo(0, tile.top - row.paddingTop)
            else scroll.scrollTo(tile.left - row.paddingLeft, 0)
        }
    }
    private fun enableDrag(handle: View, item: PageEntry, count: Int) {
        if (count > 1) handle.setOnLongClickListener {
            handle.startDragAndDrop(null,View.DragShadowBuilder(handle),CanvasDrag(this,item.id),0)
        }
    }
    private fun addTile(tile: View, item: PageEntry) {
        val width = ui.dp(TILE_WIDTH)
        val height = ui.dp(TILE_HEIGHT)
        val frame = FrameLayout(context).apply {
            tag = item
            isSelected = item === book.selected
            background = context.getDrawable(R.drawable.surface_shadow)
            setPadding(0, 0, 0, 0)
            addView(tile, LayoutParams(width, height, Gravity.TOP or Gravity.LEFT))
        }
        val right = resources.getDimensionPixelSize(R.dimen.shadow_right)
        val bottom = resources.getDimensionPixelSize(R.dimen.shadow_bottom)
        row.addView(frame, LinearLayout.LayoutParams(width + right, height + bottom))
        updateOutline(frame)
        if (frame.isSelected) reveal(frame)
    }
    private fun noteCard(note: PageEntry): FrameLayout {
        val title = book.title(note)
        val count = book.pageCount(note)
        val card = FrameLayout(context).apply {
            background = ui.shape(ui.accent,TILE_RADIUS)
            clipToOutline = true
            addView(object : View(context) {
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ui.raised }
                val folder = Path()
                override fun onSizeChanged(w: Int,h: Int,oldw: Int,oldh: Int) {
                    folder.reset()
                    folder.moveTo(0f,h*.24f)
                    folder.lineTo(w*.40f,h*.24f)
                    folder.cubicTo(w*.48f,h*.24f,w*.50f,h*.34f,w*.57f,h*.34f)
                    folder.lineTo(w.toFloat(),h*.34f)
                    folder.lineTo(w.toFloat(),h.toFloat())
                    folder.lineTo(0f,h.toFloat())
                    folder.close()
                }
                override fun onDraw(canvas: Canvas) = canvas.drawPath(folder,fill)
            })
            val labels = ui.column().apply {
                addView(ui.label(count.toString(),12))
                addView(ui.label(title,14,ui.ink,true).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }
            addView(labels,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM).apply {
                setMargins(ui.dp(8),0,ui.dp(6),ui.dp(4))
            })
            contentDescription = "$title, 페이지 ${count}개"
            tooltipText = title
            isFocusable = true
            setOnClickListener { select(note) }
        }
        addMenuButton(card,"$title 노트 작업") { anchor -> actions.noteMenu(anchor, note) }
        return card
    }
    private fun addMenuButton(tile: FrameLayout, label: String, open: (View) -> Unit) {
        val button = ui.symbolAction("⋮") {}.apply {
            contentDescription = label
            tooltipText = label
            minHeight = 0
            minimumHeight = 0
            textSize = 18f
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = ui.buttonSurface(ui.raised,16)
            ui.insetButton(this,0,0)
            setOnClickListener(open)
        }
        tile.addView(button,FrameLayout.LayoutParams(ui.dp(28),ui.dp(28),Gravity.TOP or Gravity.END).apply {
            topMargin = ui.dp(3)
            marginEnd = ui.dp(3)
        })
    }
    private fun addButton(label: String, action: () -> Unit) {
        row.addView(ui.symbolAction("＋",action).apply {
            contentDescription = label
            tooltipText = contentDescription
        },LinearLayout.LayoutParams(ui.dp(if (vertical) 96 else 56),ui.dp(if (vertical) 48 else TILE_HEIGHT)))
    }
}
