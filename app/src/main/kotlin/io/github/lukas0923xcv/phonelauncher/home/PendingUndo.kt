package io.github.lukas0923xcv.phonelauncher.home

/**
 * One change that can still be taken back. It ends in exactly one of two ways, and only once:
 * its undo runs, or its final step does. The step is forgotten before it runs, so a step that
 * leads back here, for example by removing the next item, finds nothing left to run twice.
 */
internal class PendingUndo {

    private var onUndo: (() -> Unit)? = null
    private var onFinal: (() -> Unit)? = null

    val isPending: Boolean
        get() = onUndo != null || onFinal != null

    /** A new change takes the place of the one before, which becomes final first. */
    fun set(onUndo: () -> Unit, onFinal: () -> Unit) {
        finish()
        this.onUndo = onUndo
        this.onFinal = onFinal
    }

    /** Takes the change back. Nothing happens when none is pending. */
    fun undo() {
        val step = onUndo
        clear()
        step?.invoke()
    }

    /** Makes the change final. Nothing happens when none is pending. */
    fun finish() {
        val step = onFinal
        clear()
        step?.invoke()
    }

    private fun clear() {
        onUndo = null
        onFinal = null
    }
}
