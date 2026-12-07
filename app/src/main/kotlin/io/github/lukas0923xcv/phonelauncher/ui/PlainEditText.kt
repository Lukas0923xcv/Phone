package io.github.lukas0923xcv.phonelauncher.ui

import android.content.Context
import android.view.DragEvent
import android.widget.EditText

/**
 * A text field that stays out of drag and drop. A normal text field offers
 * itself as a drop target for every drag in its window, which would swallow
 * icons dragged across the place where it sits.
 */
class PlainEditText(context: Context) : EditText(context) {
    override fun onDragEvent(event: DragEvent): Boolean = false
}
