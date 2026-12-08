package dev.penrelay.app.digitizer

import dev.penrelay.app.canvas.library.CanvasOrientation
import dev.penrelay.app.ui.PenRelayUi

import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import dev.penrelay.session.*
import org.json.JSONObject

internal class DigitizerScreen(private val ui: PenRelayUi, private val ack: JSONObject) {
    val width = ack.optInt("width")
    val height = ack.optInt("height")
    private val mapping = ack.optJSONObject("mapping")

    fun createInputSurface(queue: SessionOutbox, onQueueFull: () -> Unit): DigitizerSurface {
        val epoch = ack.getString("modeEpoch")
        val key = mapping?.optString("MonitorKey")?.takeIf { it.matches(Regex("[A-F0-9]{64}")) }
        return DigitizerSurface(ui.context, width, height, key, mapping?.optInt("QuarterTurns") ?: 0,
            mapping?.optBoolean("KeepAspect", true) ?: true, mapping?.optBoolean("Calibrate") ?: false) { samples ->
            val payload = JSONObject().put("epoch", epoch).put("samples", samples).toString().encodeToByteArray()
            if (queue.offer(FrameKind.PEN_BATCH, payload) == OfferResult.BUSY) {
                onQueueFull()
            }
        }
    }

    fun build(pen: DigitizerSurface, workCommands: (Boolean, (View) -> Unit) -> LinearLayout,
              returnHome: () -> Unit, openCanvas: () -> Unit): View {
        val sidebar = CanvasOrientation.from(ui.context.resources.configuration) == CanvasOrientation.Landscape
        val monitor = mapping?.optString("MonitorName").orEmpty().ifBlank { "PC 선택 모니터" }
        val target = ui.column().apply {
            ui.inset(this,6,4)
            addView(ui.label(monitor,14,ui.ink,true).apply {
                maxWidth = ui.dp(180); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addView(ui.label("${width}×$height"))
        }
        val tools = ui.commandGroup(sidebar).apply {
            background = ui.shape(ui.card,14)
            addView(ui.action("90° 회전",pen::rotate))
            addView(ui.action("비율 전환",pen::toggleAspect))
            addView(ui.action("세 점 보정",pen::calibrate))
        }
        val commands = workCommands(sidebar) { anchor ->
            PopupMenu(ui.context,anchor).apply {
                menu.add("홈").setOnMenuItemClickListener { returnHome(); true }
                menu.add("캔버스 모드").setOnMenuItemClickListener { openCanvas(); true }
            }.show()
        }
        return ui.workArea(sidebar,target,tools,commands,pen)
    }
}
