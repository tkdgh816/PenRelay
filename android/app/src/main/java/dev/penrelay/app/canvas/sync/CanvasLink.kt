package dev.penrelay.app.canvas.sync

import dev.penrelay.app.canvas.library.PageBook
import dev.penrelay.app.canvas.library.PageEntry

import dev.penrelay.session.FrameKind
import dev.penrelay.session.SessionOutbox
import org.json.JSONObject

// 세션이 이어진 동안 실시간 캔버스 송신과 보관함 동기화를 소유한다. UI 스레드에서만 쓴다.
internal class CanvasLink(private val book: PageBook, private val notice: (String) -> Unit,
    private val changed: () -> Unit, private val selectPage: (PageEntry) -> Unit,
    private val runOnUi: (() -> Unit) -> Unit) {
    var live: LiveCanvasPublisher? = null
        private set
    private var library: LibrarySyncPublisher? = null
    var syncStatus = ""
        private set
    // PC가 마지막으로 확인한 캔버스 버전
    var ack = ""
        private set
    var onAck: ((Long,String) -> Unit)? = null

    fun committedEdit(deferEdits: Boolean) {
        live?.notifyOverlayEdit()
        library?.scheduleLibrarySync(deferEdits)
        live?.requestPixelPublish()
    }

    fun selectionChanged() { library?.selectionChanged() }

    fun closeLibrary() {
        library?.close()
        library = null
        syncStatus = ""
    }

    fun closeLive() {
        live?.close()
        live = null
        ack = ""
        changed()
    }

    // PC가 캔버스 모드를 승인하면 그 모드 epoch로 실시간 송신을 연다. 이전 송신은 먼저 닫아 둔다.
    fun openLive(queue: SessionOutbox, modeAck: JSONObject) {
        val epoch = modeAck.getString("modeEpoch")
        live = LiveCanvasPublisher(book.document, queue, epoch, modeAck.getBoolean("liveCanvas"),
            loadFailed = { message -> runOnUi { if (live?.epoch == epoch) notice(message) } }) { revision, hash ->
            ack = "PC r$revision · $hash"; onAck?.invoke(revision,hash); changed()
        }
    }

    fun pageReply(reply: JSONObject, queue: SessionOutbox, reconnect: () -> Unit) {
        if (reply.has("liveCanvas")) {
            live?.takeIf { it.epoch == reply.optString("epoch") }
                ?.setVisible(reply.getBoolean("liveCanvas"))
        } else if (reply.optBoolean("ready")) {
            library?.close()
            library = LibrarySyncPublisher(book,queue,reply.getJSONObject("strokeSync"),
                reconnect = reconnect) { syncStatus = it; changed() }
            library?.scheduleLibrarySync()
        } else if (reply.has("select")) {
            val target = book.documents().firstOrNull { it.id == reply.optString("select") }
            if (target != null && target !== book.selected) selectPage(target)
            else library?.selectionChanged()
        } else library?.reply(reply)
    }

    fun canvasReply(kind: FrameKind, body: JSONObject) {
        if (live?.epoch == body.optString("epoch")) {
            live?.reply(kind, body)
            changed()
        }
    }
}
