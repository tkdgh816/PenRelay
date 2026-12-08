package dev.penrelay.app.ui

import dev.penrelay.app.R

import android.app.AlertDialog
import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.core.view.doOnAttach

/** 대화상자의 본문과 버튼 줄이 같은 높이를 두고 경쟁하지 않도록 한다. */
internal class PopupDialogBuilder(context: Context) : AlertDialog.Builder(context) {
    override fun create(): AlertDialog = super.create().also { dialog ->
        dialog.window?.decorView?.doOnAttach {
            dialog.listView?.let(::padPopupViewport)
            fitActionPanel(dialog)
        }
    }

    private fun fitActionPanel(dialog: AlertDialog) {
        val actions = listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)
            .mapNotNull(dialog::getButton).filter { it.visibility == View.VISIBLE }
        val row = actions.firstOrNull()?.parent as? ViewGroup ?: return
        for (button in actions) {
            button.layoutParams = button.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        }
        row.layoutParams = row.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        val viewport = generateSequence(row.parent as? View) { it.parent as? View }
            .filterIsInstance<ScrollView>().firstOrNull() ?: return
        viewport.isFillViewport = false
        padPopupViewport(viewport)
        val content = viewport.getChildAt(0)
        val frame = Rect()
        viewport.viewTreeObserver.addOnGlobalLayoutListener {
            viewport.getWindowVisibleDisplayFrame(frame)
            if (frame.height() <= 0 || content.measuredHeight == 0) return@addOnGlobalLayoutListener
            val padding = viewport.paddingTop + viewport.paddingBottom
            val margins = content.layoutParams as? ViewGroup.MarginLayoutParams
            val wanted = content.measuredHeight + padding + (margins?.topMargin ?: 0) + (margins?.bottomMargin ?: 0)
            // 키보드나 분할 화면이 차지한 공간을 빼고, 작은 창에서도 본문을 스크롤할 자리를 남긴다.
            val limit = maxOf(frame.height() * 2 / 3, actions.maxOf { it.measuredHeight } + padding)
            val height = minOf(wanted, limit, frame.height())
            if (viewport.minimumHeight != height) viewport.minimumHeight = height
        }
    }
}

private fun padPopupViewport(view: ViewGroup) {
    val gap = view.resources.getDimensionPixelSize(R.dimen.popup_content_inset)
    view.setPadding(view.paddingLeft, maxOf(view.paddingTop, gap), view.paddingRight, maxOf(view.paddingBottom, gap))
    view.isVerticalFadingEdgeEnabled = false
}

internal fun popupBody(content: View) = ScrollView(content.context).apply {
    padPopupViewport(this)
    addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
}
