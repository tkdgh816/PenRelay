package dev.penrelay.app.canvas.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel

internal class CanvasBookViewModel(app: Application) : AndroidViewModel(app) {
    val book = PageBook(app)
    override fun onCleared() = book.store.close()
}
