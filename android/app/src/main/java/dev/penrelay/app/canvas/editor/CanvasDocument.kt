package dev.penrelay.app.canvas.editor

import android.graphics.Canvas
import java.util.UUID

internal class CanvasDocument(val width: Int = 1024, val height: Int = 640,
    val id: String = UUID.randomUUID().toString(), private val initialRevision: Long = 0,
    initialStrokes: List<InkStroke> = emptyList(), private val load: (() -> PageImage)? = null,
    private val save: (PageImage, PageImage) -> Unit = { _, _ -> }) {
    @Volatile var loadedImage: PageImage? = if (load == null) PageImage(id, initialRevision, width, height, initialStrokes) else null
        private set
    val revision get() = loadedImage?.revision ?: initialRevision
    fun frozen(): PageImage = loadedImage ?: synchronized(this) {
        loadedImage ?: checkNotNull(load).invoke().also { loadedImage = it }
    }
    private val image get() = frozen()
    fun draw(canvas: Canvas) = image.draw(canvas)
    var strokeId = ""
        private set
    var previousOverlayBase = initialRevision
        private set
    @Volatile var overlayBase = initialRevision
        private set
    private val undoStack = ArrayDeque<List<InkStroke>>()
    private val redoStack = ArrayDeque<List<InkStroke>>()
    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()
    private fun edit(strokes: List<InkStroke>, gesture: String, additive: Boolean = false) {
        val before = image.strokes
        replace(strokes,gesture,additive)
        if (undoStack.size == 64) undoStack.removeFirst()
        undoStack.addLast(before)
        redoStack.clear()
    }
    fun undo() = restore(undoStack,redoStack)
    fun redo() = restore(redoStack,undoStack)
    private fun restore(from: ArrayDeque<List<InkStroke>>, to: ArrayDeque<List<InkStroke>>) {
        val strokes = from.lastOrNull() ?: return
        val before = image.strokes
        replace(strokes,"")
        from.removeLast()
        to.addLast(before)
    }
    @Synchronized private fun replace(strokes: List<InkStroke>, id: String, additive: Boolean = false) {
        val next = image.copy(revision = revision + 1, strokes = strokes)
        save(image, next)
        strokeId = id
        if (!additive) {
            previousOverlayBase = overlayBase
            overlayBase = next.revision
        }
        loadedImage = next
    }
    fun clear() {
        if (image.strokes.isNotEmpty()) edit(emptyList(),"")
    }
    fun commit(stroke: InkStroke) {
        require(stroke.brush != Brush.Whole)
        edit(image.strokes + stroke.copy(layer = revision + 1), stroke.id, additive = !stroke.brush.erases)
    }
    fun eraseStrokes(ids: Set<String>, gesture: String) {
        if (ids.isEmpty()) return
        edit(image.strokes.filterNot { it.id in ids }, gesture)
    }
    class Snapshot(val revision: Long, val pixels: IntArray, val stroke: String, val overlayBase: Long)
    fun snapshot(): Snapshot {
        val (page, last, baseForOverlay) = synchronized(this) { Triple(image, strokeId, overlayBase) }
        val pixels = IntArray(width*height)
        val bitmap = page.bitmap(false)
        try { bitmap.getPixels(pixels,0,width,0,0,width,height) } finally { bitmap.recycle() }
        return Snapshot(page.revision, pixels, last, baseForOverlay)
    }
}
