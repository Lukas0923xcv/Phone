package io.github.lukas0923xcv.phonelauncher.home

/**
 * Says when a part of the home screen may be rebuilt.
 *
 * A rebuild replaces the views of that part. A view that goes away under a resting finger loses
 * its long press: the drag never starts, and the move that follows counts as a swipe. A view that
 * is being dragged has to stay until the finger lifts. So a rebuild asked for in either state
 * waits, and is due once the screen is free again. An app that updates in the background asks
 * for one at any moment.
 */
internal class RebuildGate<Part> {

    /** True from the moment a finger goes down until it lifts or Android takes the touch away. */
    var fingerDown = false
        private set

    private val waiting = LinkedHashSet<Part>()

    /** True when [part] may be rebuilt now. Otherwise it is noted and comes back from [due]. */
    fun ask(part: Part, dragging: Boolean): Boolean {
        if (dragging || fingerDown) {
            waiting.add(part)
            return false
        }
        waiting.remove(part)
        return true
    }

    fun isWaiting(part: Part): Boolean = part in waiting

    fun fingerWentDown() {
        fingerDown = true
    }

    fun fingerLifted() {
        fingerDown = false
    }

    /** What waited and may be rebuilt now, in the order it was first asked for. Empty while the screen is busy. */
    fun due(dragging: Boolean): List<Part> = if (dragging || fingerDown) emptyList() else waiting.toList()
}
