package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.LauncherApp
import io.github.lukas0923xcv.phonelauncher.apps.AppEntry
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * What the Claude panel holds, kept for as long as the app's process lives. Android builds the
 * home screen anew now and then: a new wallpaper changes the system colours, which restarts every
 * open screen of every app. The chat, a proposal and a request that is still running have to be
 * there afterwards, so they live here and not in the home screen.
 */
class AssistantSession(app: LauncherApp) {

    val assistant = Assistant(app, app)

    /** One background thread for everything that talks to Claude, so requests keep their order. */
    val worker: ExecutorService = Executors.newSingleThreadExecutor()

    val chat = ChatState<PlannedAction>()

    /** Answers on their way from the background thread to whichever home screen is there. */
    val answers = Handover<Result<Assistant.Turn>>()

    /** Claude's answer about where newly installed apps belong. */
    class Sorted(val fresh: List<AppEntry>, val answer: String)

    val sorted = Handover<Sorted>()

    @Volatile
    var client: ClaudeClient? = null
}

/**
 * The state of the panel without any Android class, so that unit tests can check what survives a
 * rebuild of the home screen. [A] is the kind of action a proposal holds.
 */
class ChatState<A> {

    class Line(val fromUser: Boolean, val text: String)

    /** A picture that goes with a request: its ref in the chat (P1, P2 ...) and where Android keeps it. */
    class Attached(val ref: String, val uri: String)

    /** A request as it was sent: the words and the pictures that came with them. */
    class Sent(val text: String, val pictures: List<Attached> = emptyList())

    private val written = ArrayList<Line>()

    /** The conversation as the panel shows it, oldest first. */
    val lines: List<Line> get() = written

    /** The proposal the user has not decided about yet. */
    var pending: List<A> = emptyList()

    /** The history entry of the last change applied in the panel, which its Undo button takes back. */
    var undoable: Long? = null

    /** Whether the Undo button shows. */
    var undoShown = false

    /** Counts requests. An answer for an older number than the current one is thrown away. */
    @Volatile
    var generation = 0

    var busy = false

    /** Requests sent while Claude was still working on the one before. They run in order. */
    val waiting = ArrayDeque<Sent>()

    private val chosen = ArrayList<String>()

    /** Pictures chosen for the next request and not sent yet, as content URIs. */
    val attached: List<String> get() = chosen

    /** How many pictures this chat has numbered so far. */
    private var pictureCount = 0

    /** Adds a picture for the next request. Returns false when it is there already or there are enough. */
    fun attach(uri: String): Boolean {
        if (uri.isBlank() || uri in chosen || chosen.size >= MAX_ATTACHED) return false
        chosen.add(uri)
        return true
    }

    fun detach(index: Int) {
        if (index in chosen.indices) chosen.removeAt(index)
    }

    /** Hands out the chosen pictures, numbered on from the last one of this chat, and empties the choice. */
    fun takeAttached(): List<Attached> {
        val out = chosen.map { Attached("P${++pictureCount}", it) }
        chosen.clear()
        return out
    }

    var lastRequest: String? = null

    /** The request that runs again by itself once the user has granted access to the photos. */
    var repeatAfterPhotoAccess: String? = null

    var lastUse = 0L

    /** True while the home screen is being rebuilt with the panel open. */
    var reopen = false

    private var draft = ""

    /** Keeps what was typed and not sent when the home screen goes away. */
    fun keepDraft(typed: String) {
        draft = typed
    }

    /** The words to put back into the input field of the next home screen. They are handed out once. */
    fun takeDraft(): String {
        val kept = draft
        draft = ""
        return kept
    }

    fun addLine(fromUser: Boolean, text: String) {
        written.add(Line(fromUser, text))
        // A chat this long has scrolled its start far out of sight. The oldest lines go first.
        while (written.size > MAX_LINES) written.removeAt(0)
    }

    /** Everything back to an empty chat. The request counter moves on, so a late answer is dropped. */
    fun clear() {
        generation++
        written.clear()
        pending = emptyList()
        undoable = null
        undoShown = false
        busy = false
        waiting.clear()
        lastRequest = null
        repeatAfterPhotoAccess = null
        chosen.clear()
        pictureCount = 0
    }

    /** Whether so much time has passed since the last use that the next request is a new topic. */
    fun isStale(now: Long, freshFor: Long): Boolean = !busy && now - lastUse > freshFor

    companion object {
        const val MAX_LINES = 200

        /** Pictures for one request, as many as Claude is shown at once. */
        const val MAX_ATTACHED = Conversation.MAX_PICTURES
    }
}

/**
 * Hands results from a background thread to the screen that is there right now. While no screen
 * is attached, the newest result waits. All calls come from the main thread.
 */
class Handover<T> {

    private var receiver: ((Int, T) -> Unit)? = null
    private var waitingNumber = 0
    private var waiting: T? = null
    private var hasWaiting = false

    /** [number] says which request the result answers. The receiver decides whether it is still wanted. */
    fun deliver(number: Int, value: T) {
        val to = receiver
        if (to != null) {
            to(number, value)
        } else {
            waitingNumber = number
            waiting = value
            hasWaiting = true
        }
    }

    /** A new screen takes over and gets what arrived in between. */
    fun attach(to: (Int, T) -> Unit) {
        receiver = to
        if (hasWaiting) {
            val number = waitingNumber
            @Suppress("UNCHECKED_CAST")
            val value = waiting as T
            hasWaiting = false
            waiting = null
            to(number, value)
        }
    }

    /** The screen goes away. Only the one that is attached can detach. */
    fun detach(from: (Int, T) -> Unit) {
        if (receiver === from) receiver = null
    }

    val isAttached: Boolean get() = receiver != null
}
