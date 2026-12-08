package dev.penrelay.app.canvas.library

import dev.penrelay.app.canvas.editor.CanvasDocument
import dev.penrelay.app.canvas.editor.PageImage

import android.content.Context
import android.content.res.Configuration
import android.util.Size
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

import java.util.UUID

internal data class PageEntry(val width: Int, val height: Int, val id: String = UUID.randomUUID().toString(),
    var revision: Long = 0, var textured: Boolean? = false)

internal enum class CanvasOrientation(val label: String, val preferenceKey: String) {
    Landscape("가로 모드", "canvas-landscape"),
    Portrait("세로 모드", "canvas-portrait");

    companion object {
        fun from(config: Configuration) = when (config.orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> Landscape
            Configuration.ORIENTATION_PORTRAIT -> Portrait
            else -> if (config.screenWidthDp > config.screenHeightDp) Landscape else Portrait
        }
    }
}

internal class PageBook(private val context: Context) {
    val store = StrokeStore(context)
    private val prefs = context.getSharedPreferences("penrelay-book", Context.MODE_PRIVATE)
    private val pages = store.documents().toMutableList()
    private val titles = store.titles()
    private data class Note(val id: String, val pageIds: List<String>)
    private var groups = store.value("groups")?.let { json ->
        val array = JSONArray(json)
        List(array.length()) { i ->
            val row = array.getJSONObject(i)
            val ids = row.getJSONArray("canvases")
            Note(row.getString("id"),List(ids.length()) { ids.getString(it) })
        }
    } ?: emptyList()
    lateinit var selected: PageEntry
        private set
    var pendingExport: PageImage? = null
    private var editor: CanvasDocument? = null
    val document: CanvasDocument get() = editor ?: open(selected).also { editor = it }

    private fun open(page: PageEntry, image: PageImage? = null): CanvasDocument {
        val version = page.copy()
        return CanvasDocument(page.width,page.height,page.id,page.revision,image?.strokes.orEmpty(),
            load = if (image == null) ({ store.loadPage(version) }) else null,
            save = { before, next ->
                page.textured = store.savePageRevision(page,before,next)
                page.revision = next.revision
            })
    }

    private fun activate(page: PageEntry) {
        if (!::selected.isInitialized || selected !== page) editor = null
        selected = page
    }
    init {
        val selectedId = store.value("selected")
        selected = pages.firstOrNull { it.id == selectedId } ?: pages.firstOrNull() ?: addNote()
    }
    fun documents() = pages.toList()
    private fun group(id: String) = groups.first { id in it.pageIds }
    fun pagesInSelectedNote() = group(selected.id).pageIds.map { id -> pages.first { it.id == id } }
    fun pageCount(page: PageEntry) = group(page.id).pageIds.size
    fun noteChoices() = groups.map { g -> if (selected.id in g.pageIds) selected else pages.first { it.id == g.pageIds.first() } }
    private fun encode(rows: List<Note>) = JSONArray().apply {
        rows.forEach { put(JSONObject().put("id",it.id).put("canvases",JSONArray(it.pageIds))) }
    }
    fun layout() = encode(groups)
    fun movePage(source: String, destination: String): Boolean {
        val row = group(selected.id)
        val order = row.pageIds.toMutableList()
        val target = order.indexOf(destination)
        if (source == destination || target < 0 || !order.remove(source)) return false
        order.add(target,source)
        commit(groups.map { if (it == row) it.copy(pageIds = order) else it },selected)
        return true
    }
    fun moveNote(source: String, destination: String): Boolean {
        val from = groups.indexOfFirst { source in it.pageIds }
        val to = groups.indexOfFirst { destination in it.pageIds }
        if (from < 0 || to < 0 || from == to) return false

        val reordered = groups.toMutableList()
        reordered.add(to,reordered.removeAt(from))
        // 위치에서 생성된 기본 제목도 노트를 옮길 때 함께 유지한다.
        val savedTitles = mutableMapOf<String,String>()
        for (index in minOf(from,to)..maxOf(from,to)) {
            val id = groups[index].id
            if (id !in titles) savedTitles[id] = defaultTitle(index)
        }
        commit(reordered,selected,savedTitles = savedTitles)
        return true
    }
    private fun commit(rows: List<Note>, active: PageEntry, created: PageEntry? = null,
        removed: List<String> = emptyList(), savedTitles: Map<String,String> = emptyMap()) {
        store.edit { db, _ ->
            if (created != null) store.create(db,created)
            for (id in removed) store.remove(db,id)
            for (group in groups) {
                if (rows.none { it.id == group.id }) db.delete("meta","k=?",arrayOf("title-" + group.id))
            }
            for ((id,title) in savedTitles) store.put("title-$id",title)
            store.put("groups",encode(rows).toString())
            store.put("selected",active.id)
        }
        pages.removeAll { it.id in removed }
        if (created != null) pages.add(created)
        titles.keys.retainAll(rows.map { it.id }.toSet())
        titles.putAll(savedTitles)
        groups = rows
        activate(active)
    }
    fun customTitle(id: String): String? = titles[group(id).id]
    private fun defaultTitle(index: Int) = "노트 ${index + 1}"
    fun title(page: PageEntry): String = customTitle(page.id) ?: defaultTitle(groups.indexOf(group(page.id)))
    fun renameNote(title: String, page: PageEntry = selected) {
        require(title.isNotBlank() && title.length <= 80)
        val id = group(page.id).id
        if (titles[id] == title) return
        store.edit { _, _ -> store.put("title-$id", title) }
        titles[id] = title
    }
    fun select(page: PageEntry) {
        if (selected.id != page.id) store.put("selected",page.id)
        activate(page)
    }
    fun defaultSize(config: Configuration, orientation: CanvasOrientation = CanvasOrientation.from(config)): Size {
        val key = orientation.preferenceKey
        val width = prefs.getInt("$key-width",0)
        val height = prefs.getInt("$key-height",0)
        if (width in 64..2048 && height in 64..2048) return Size(width,height)

        val w = config.screenWidthDp.coerceAtLeast(1)
        val h = config.screenHeightDp.coerceAtLeast(1)
        val shortSide = (1024 * minOf(w,h) / maxOf(w,h)).coerceAtLeast(64)
        return if (orientation == CanvasOrientation.Landscape) Size(1024,shortSide) else Size(shortSide,1024)
    }
    fun setDefaultSize(orientation: CanvasOrientation, size: Size) {
        require(size.width in 64..2048 && size.height in 64..2048)
        val key = orientation.preferenceKey
        if (!prefs.edit().putInt("$key-width",size.width).putInt("$key-height",size.height).commit())
            throw IOException("기본 크기를 저장할 수 없습니다.")
    }
    fun addNote(config: Configuration = context.resources.configuration) = create(defaultSize(config)) { groups + Note(it,listOf(it)) }
    fun addPage(config: Configuration = context.resources.configuration) = create(defaultSize(config)) { id ->
        groups.map { if (selected.id in it.pageIds) it.copy(pageIds = it.pageIds + id) else it }
    }
    private fun create(size: Size, removed: List<String> = emptyList(), layout: (String) -> List<Note>): PageEntry {
        val page = PageEntry(size.width,size.height)
        commit(layout(page.id),page,page,removed)
        editor = open(page,PageImage(page.id,0,page.width,page.height,emptyList()))
        return page
    }
    fun resize(width: Int,height: Int, old: PageEntry = selected): PageEntry {
        val before = if (old === selected) document.frozen() else store.loadPage(old)
        val next = before.resized(width,height)
        val textured = store.savePageRevision(old,before,next)
        val page = PageEntry(width,height,old.id,next.revision,textured)
        pages[pages.indexOf(old)] = page
        if (selected === old) {
            activate(page)
            editor = open(page,next)
        }
        return page
    }
    fun deleteNote(target: PageEntry = selected, config: Configuration = context.resources.configuration): PageEntry {
        val old = group(target.id)
        val remaining = groups - old
        if (remaining.isEmpty()) create(defaultSize(config),old.pageIds) { listOf(Note(it,listOf(it))) }
        else {
            val neighbor = remaining[groups.indexOf(old).coerceAtMost(remaining.lastIndex)]
            commit(remaining,if (selected.id in old.pageIds) pages.first { it.id == neighbor.pageIds.first() } else selected,removed = old.pageIds)
        }
        return selected
    }
    fun deletePage(target: PageEntry = selected): PageEntry {
        val old = group(target.id)
        require(old.pageIds.size > 1) { "노트에는 페이지가 한 장 이상 필요합니다." }
        val id = target.id
        val ids = old.pageIds - id
        val next = ids[old.pageIds.indexOf(id).coerceAtMost(ids.lastIndex)]
        commit(groups.map { if (it == old) old.copy(pageIds = ids) else it },if (selected === target) pages.first { it.id == next } else selected,removed = listOf(id))
        return selected
    }
}
