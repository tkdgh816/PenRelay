package dev.penrelay.app.canvas.ui

import dev.penrelay.app.R
import dev.penrelay.app.canvas.editor.Brush
import dev.penrelay.app.canvas.editor.CanvasSurface
import dev.penrelay.app.canvas.editor.InkTexture
import dev.penrelay.app.canvas.editor.PenKind
import dev.penrelay.app.canvas.editor.PreviewMode
import dev.penrelay.app.canvas.library.CanvasOrientation
import dev.penrelay.app.canvas.library.PageBook
import dev.penrelay.app.canvas.library.PageEntry
import dev.penrelay.app.canvas.sync.LiveCanvasPublisher
import dev.penrelay.app.ui.PenRelayUi

import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity

internal class CanvasEditorScreen(
    private val activity: ComponentActivity,
    private val ui: PenRelayUi,
    private val book: PageBook,
    private val publisher: () -> LiveCanvasPublisher?,
    private val onCommittedEdit: (Boolean) -> Unit,
    private val selectPage: (PageEntry) -> Unit,
    private val workCommands: (Boolean, (View) -> Unit) -> LinearLayout,
    private val returnHome: () -> Unit,
    private val openDigitizer: () -> Unit
) {
    private val document get() = book.document
    var canvasView: CanvasSurface? = null
        private set
    private var canvasPageSelector: Button? = null
    private var undoButton: ImageButton? = null
    private var redoButton: ImageButton? = null
    var notesOpen = false
    var filmstripOpen = false
    private var filmstrip: CanvasStrip? = null
    val pageActions = PageActions(activity,{ book },selectPage,{
        updateCanvasPageTitle()
        filmstrip?.refresh()
        onCommittedEdit(false)
    }) {
        Toast.makeText(activity,it,Toast.LENGTH_SHORT).show()
    }
    private fun updateCanvasPageTitle() {
        canvasPageSelector?.let { button ->
            val title = book.title(book.selected)
            button.contentDescription = "노트 선택 · $title"
            button.tooltipText = "$title · 길게 눌러 새 노트 추가"
        }
    }

    fun refreshCommittedPage() {
        updateHistoryButtons()
        canvasView?.invalidate()
        filmstrip?.findViewWithTag<View>(document.id)?.invalidate()
    }

    fun detach() {
        canvasView = null
        canvasPageSelector = null
        undoButton = null
        redoButton = null
        filmstrip = null
    }
    private fun updateHistoryButtons() {
        fun update(button: ImageButton?, enabled: Boolean) {
            button?.isEnabled = enabled
            button?.alpha = if (enabled) 1f else .38f
        }
        update(undoButton,document.canUndo)
        update(redoButton,document.canRedo)
    }
    fun build(): View {
        val view = CanvasSurface(activity, document, { ink, action, points, offset -> publisher()?.preview(ink, action, points, offset) },
            { onCommittedEdit(true) }, { filmstrip?.findViewWithTag<View>(document.id)?.invalidate() },
            { stroke -> publisher()?.offerSavedStrokePreview(stroke) },
            { gesture, hits -> publisher()?.wholePreview(gesture, hits) })
        canvasView = view
        val tools = activity.getPreferences(android.content.Context.MODE_PRIVATE)
        restoreBrushPreferences(view, tools)
        fun historyAction(edit: () -> Unit) {
            view.cancelStroke()
            try { edit(); onCommittedEdit(true) }
            catch (e: java.io.IOException) { Toast.makeText(activity,"필기 저장 실패 · ${e.localizedMessage}",Toast.LENGTH_LONG).show() }
        }
        val undo = ui.historyButton("실행 취소",R.drawable.penrelay_undo) { historyAction(view.document::undo) }
        val redo = ui.historyButton("다시 실행",R.drawable.penrelay_redo) { historyAction(view.document::redo) }
        undoButton = undo
        redoButton = redo
        updateHistoryButtons()
        val sidebar = CanvasOrientation.from(activity.resources.configuration) == CanvasOrientation.Landscape
        val toolsView = ui.buildCanvasToolbar(view, pageActions::clearPage, undo, redo, sidebar) {
            saveBrushPreferences(view, tools)
        }
        val pages = ui.commandGroup(sidebar)
        canvasPageSelector = ui.toolbarAction("노트") {}.apply {
            setSingleLine()
            setOnLongClickListener { pageActions.confirmAddNote(); true }
        }.also(pages::addView)
        updateCanvasPageTitle()
        val stripHost = FrameLayout(activity)
        val stripButton = ui.toolbarAction("페이지") {}.apply {
            setSingleLine()
            tooltipText = "길게 눌러 새 페이지 추가"
            setOnLongClickListener { pageActions.confirmAddPage(); true }
        }.also(pages::addView)
        fun displayStrip() {
            stripHost.removeAllViews()
            stripHost.visibility = if (filmstripOpen || notesOpen) View.VISIBLE else View.GONE
            filmstrip = if (filmstripOpen || notesOpen) CanvasStrip(activity,book,{ page ->
                if (notesOpen) {
                    notesOpen = false
                    filmstripOpen = true
                    if (book.selected === page) displayStrip() else selectPage(page)
                } else selectPage(page)
            },pageActions,sidebar,notesOpen) else null
            filmstrip?.let { stripHost.addView(it, FrameLayout.LayoutParams(-1, if (sidebar) -1 else -2)) }
            for ((button, open) in listOf(stripButton to filmstripOpen, canvasPageSelector!! to notesOpen)) {
                ui.showExpanded(button, open)
            }
        }
        stripButton.setOnClickListener { notesOpen = false; filmstripOpen = !filmstripOpen; displayStrip() }
        canvasPageSelector?.setOnClickListener { filmstripOpen = false; notesOpen = !notesOpen; displayStrip() }
        displayStrip()
        val commands = workCommands(sidebar) { anchor ->
            pageActions.mainMenu(anchor,view.previewMode,{ mode ->
                view.previewMode = mode
                tools.edit().putString("preview-mode",mode.name).apply()
            },returnHome, openDigitizer)
        }
        return ui.workArea(sidebar,pages,toolsView,commands,view,stripHost)
    }

    private fun restoreBrushPreferences(view: CanvasSurface, tools: android.content.SharedPreferences) {
        val savedMode = tools.getString("preview-mode", null)
        view.previewMode = when (savedMode) {
            "PenUp", PreviewMode.CompletedFirst.name -> PreviewMode.CompletedFirst
            PreviewMode.Realtime.name -> PreviewMode.Realtime
            else -> if (tools.getBoolean("realtime-preview", true)) PreviewMode.Realtime else PreviewMode.CompletedFirst
        }
        if (savedMode != view.previewMode.name) {
            tools.edit().putString("preview-mode", view.previewMode.name).apply()
        }
        val cycle = tools.getStringSet("cycle-pens",null)
        view.cyclePens = PenKind.entries.filter { cycle == null || it.name in cycle }.toSet()
            .ifEmpty { PenKind.entries.toSet() }
        view.penColor = tools.getInt("ink-color", CanvasSurface.INK)
        view.penWidth = tools.getFloat("ink-width", CanvasSurface.BRUSH)
        view.eraserWidth = tools.getFloat("eraser-width",(view.penWidth*3).coerceIn(1f,288f))
        view.lastInk = Brush.entries.firstOrNull { !it.erases && it.name == tools.getString("last-ink","Pen") } ?: Brush.Pen
        view.lastEraser = Brush.entries.firstOrNull { it.erases && it.name == tools.getString("last-eraser","Partial") } ?: Brush.Partial
        view.pressureEnabled = tools.getBoolean("ink-pressure", true)
        view.pressureStrength = tools.getInt("pressure-strength", 100).coerceIn(0, 100)
        view.penTexture = InkTexture.entries.firstOrNull {
            it != InkTexture.Graphite && it.name == tools.getString("pen-texture", null)
        } ?: InkTexture.Smooth
        view.brush = Brush.entries.firstOrNull { it.name == tools.getString("ink-brush","Pen") } ?: Brush.Pen
    }

    private fun saveBrushPreferences(view: CanvasSurface, tools: android.content.SharedPreferences) {
        tools.edit().putInt("ink-color", view.penColor).putFloat("ink-width", view.penWidth)
            .putFloat("eraser-width",view.eraserWidth).putString("last-ink",view.lastInk.name).putString("last-eraser",view.lastEraser.name)
            .putInt("pressure-strength",view.pressureStrength).putString("pen-texture",view.penTexture.name)
            .putStringSet("cycle-pens",view.cyclePens.map { it.name }.toSet())
            .putBoolean("ink-pressure", view.pressureEnabled).putString("ink-brush",view.brush.name).apply()
    }
}
