package io.github.lukas0923xcv.phonelauncher.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chat has to survive when Android builds the home screen anew, which it does after a new
 * wallpaper changed the system colours. These tests play that through without a phone.
 */
class AssistantSessionTest {

    private fun texts(chat: ChatState<String>) = chat.lines.map { (if (it.fromUser) "me: " else "claude: ") + it.text }

    // The chat

    @Test
    fun `a new chat is empty and idle`() {
        val chat = ChatState<String>()
        assertTrue(chat.lines.isEmpty())
        assertTrue(chat.pending.isEmpty())
        assertFalse(chat.busy)
        assertFalse(chat.undoShown)
        assertFalse(chat.reopen)
        assertNull(chat.undoable)
        assertNull(chat.lastRequest)
        assertNull(chat.repeatAfterPhotoAccess)
    }

    @Test
    fun `lines keep their order and who said them`() {
        val chat = ChatState<String>()
        chat.addLine(true, "tidy up")
        chat.addLine(false, "Here is a proposal.")
        chat.addLine(false, "Done.")
        assertEquals(listOf("me: tidy up", "claude: Here is a proposal.", "claude: Done."), texts(chat))
    }

    @Test
    fun `a very long chat drops its oldest lines`() {
        val chat = ChatState<String>()
        repeat(ChatState.MAX_LINES + 30) { chat.addLine(it % 2 == 0, "line $it") }
        assertEquals(ChatState.MAX_LINES, chat.lines.size)
        assertEquals("line 30", chat.lines.first().text)
        assertEquals("line ${ChatState.MAX_LINES + 29}", chat.lines.last().text)
    }

    @Test
    fun `a new chat forgets everything of the old one`() {
        val chat = ChatState<String>()
        chat.addLine(true, "use the green photo")
        chat.pending = listOf("wallpaper")
        chat.undoable = 77
        chat.undoShown = true
        chat.busy = true
        chat.waiting.addLast(ChatState.Sent("and then"))
        chat.lastRequest = "use the green photo"
        chat.repeatAfterPhotoAccess = "use the green photo"
        chat.clear()
        assertTrue(chat.lines.isEmpty())
        assertTrue(chat.pending.isEmpty())
        assertNull(chat.undoable)
        assertFalse(chat.undoShown)
        assertFalse(chat.busy)
        assertTrue(chat.waiting.isEmpty())
        assertNull(chat.lastRequest)
        assertNull(chat.repeatAfterPhotoAccess)
    }

    @Test
    fun `a new chat moves the request counter on, so a late answer is dropped`() {
        val chat = ChatState<String>()
        val request = ++chat.generation
        chat.clear()
        assertTrue(request != chat.generation)
    }

    @Test
    fun `a chat is a new topic after a pause`() {
        val chat = ChatState<String>()
        chat.lastUse = 1_000
        assertFalse(chat.isStale(1_000 + 600_000, 600_000))
        assertTrue(chat.isStale(1_000 + 600_001, 600_000))
    }

    @Test
    fun `a chat with a request still running is never a new topic`() {
        val chat = ChatState<String>()
        chat.lastUse = 0
        chat.busy = true
        assertFalse(chat.isStale(10_000_000, 600_000))
    }

    @Test
    fun `a chat that was never used is a new topic`() {
        assertTrue(ChatState<String>().isStale(System.currentTimeMillis(), 600_000))
    }

    // Answers on their way to the screen

    @Test
    fun `an answer goes straight to the screen that is there`() {
        val handover = Handover<String>()
        val got = ArrayList<String>()
        handover.attach { number, value -> got += "$number $value" }
        handover.deliver(1, "hello")
        handover.deliver(2, "again")
        assertEquals(listOf("1 hello", "2 again"), got)
    }

    @Test
    fun `an answer that arrives while the screen is rebuilt waits for the new one`() {
        val handover = Handover<String>()
        val old = ArrayList<String>()
        val oldScreen: (Int, String) -> Unit = { number, value -> old += "$number $value" }
        handover.attach(oldScreen)
        handover.detach(oldScreen)
        handover.deliver(3, "found the photo")
        assertTrue(old.isEmpty())
        val fresh = ArrayList<String>()
        handover.attach { number, value -> fresh += "$number $value" }
        assertEquals(listOf("3 found the photo"), fresh)
    }

    @Test
    fun `a waiting answer is handed over once only`() {
        val handover = Handover<String>()
        handover.deliver(1, "once")
        val first = ArrayList<String>()
        val firstScreen: (Int, String) -> Unit = { _, value -> first += value }
        handover.attach(firstScreen)
        handover.detach(firstScreen)
        val second = ArrayList<String>()
        handover.attach { _, value -> second += value }
        assertEquals(listOf("once"), first)
        assertTrue(second.isEmpty())
    }

    @Test
    fun `of several answers without a screen the newest waits`() {
        val handover = Handover<String>()
        handover.deliver(1, "old")
        handover.deliver(2, "new")
        val got = ArrayList<String>()
        handover.attach { number, value -> got += "$number $value" }
        assertEquals(listOf("2 new"), got)
    }

    @Test
    fun `a screen that is long gone cannot detach the one that took over`() {
        val handover = Handover<String>()
        val oldScreen: (Int, String) -> Unit = { _, _ -> }
        val got = ArrayList<String>()
        val newScreen: (Int, String) -> Unit = { _, value -> got += value }
        handover.attach(oldScreen)
        // Android may build the new screen before it tells the old one that it is over.
        handover.attach(newScreen)
        handover.detach(oldScreen)
        assertTrue(handover.isAttached)
        handover.deliver(1, "still arrives")
        assertEquals(listOf("still arrives"), got)
    }

    @Test
    fun `a failure travels like an answer`() {
        val handover = Handover<Result<String>>()
        handover.deliver(4, Result.failure(IllegalStateException("no connection")))
        var message: String? = null
        handover.attach { _, value -> message = value.exceptionOrNull()?.message }
        assertEquals("no connection", message)
    }

    @Test
    fun `an answer may itself start the next request`() {
        val handover = Handover<String>()
        val got = ArrayList<String>()
        handover.attach { number, value ->
            got += value
            if (number == 1) handover.deliver(2, "next")
        }
        handover.deliver(1, "first")
        assertEquals(listOf("first", "next"), got)
    }

    // The whole course: a wallpaper is applied, Android rebuilds the home screen

    /** Stands in for the home screen with its panel: it shows what the chat holds. */
    private class Screen(val chat: ChatState<String>, val answers: Handover<String>) {
        val shown = ArrayList<String>()
        var preview: List<String> = emptyList()
        var open = false
        var busyShown = false
        var typed = ""
        private val onAnswer: (Int, String) -> Unit = { number, value ->
            if (number == chat.generation) {
                chat.busy = false
                busyShown = false
                say(value)
            }
        }

        init {
            for (line in chat.lines) shown += line.text
            preview = chat.pending
            busyShown = chat.busy
            typed = chat.takeDraft()
            if (chat.reopen) {
                chat.reopen = false
                open = true
            }
            answers.attach(onAnswer)
        }

        fun say(text: String) {
            chat.addLine(false, text)
            shown += text
        }

        fun send(text: String): Int {
            chat.addLine(true, text)
            shown += text
            chat.busy = true
            busyShown = true
            return ++chat.generation
        }

        fun goAway(rebuilding: Boolean) {
            chat.reopen = open && (rebuilding || chat.repeatAfterPhotoAccess != null)
            chat.keepDraft(typed)
            answers.detach(onAnswer)
        }
    }

    @Test
    fun `words typed and not sent are in the field again after a rebuild`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.open = true
        first.typed = "put the camera"
        first.goAway(rebuilding = true)
        val second = Screen(chat, answers)
        assertEquals("put the camera", second.typed)
        assertTrue(second.open)
    }

    @Test
    fun `the words come back once and not on every later screen`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.typed = "half a sentence"
        first.goAway(rebuilding = true)
        val second = Screen(chat, answers)
        // Sent or deleted on the second screen.
        second.typed = ""
        second.goAway(rebuilding = true)
        assertEquals("", Screen(chat, answers).typed)
    }

    @Test
    fun `an empty field leaves nothing behind`() {
        val chat = ChatState<String>()
        chat.keepDraft("")
        assertEquals("", chat.takeDraft())
    }

    @Test
    fun `a chat that never kept words hands out none`() {
        assertEquals("", ChatState<String>().takeDraft())
    }

    @Test
    fun `the words are handed out a single time`() {
        val chat = ChatState<String>()
        chat.keepDraft("one")
        assertEquals("one", chat.takeDraft())
        assertEquals("", chat.takeDraft())
    }

    @Test
    fun `words kept later replace the ones kept before`() {
        val chat = ChatState<String>()
        chat.keepDraft("one")
        chat.keepDraft("two")
        assertEquals("two", chat.takeDraft())
    }

    @Test
    fun `words in the field of a closed panel come back too`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.typed = "later"
        first.goAway(rebuilding = false)
        val second = Screen(chat, answers)
        assertFalse(second.open)
        assertEquals("later", second.typed)
    }

    @Test
    fun `starting a new chat keeps the words that are being typed`() {
        val chat = ChatState<String>()
        chat.keepDraft("still typing")
        chat.clear()
        assertEquals("still typing", chat.takeDraft())
    }

    @Test
    fun `the words are kept as typed, with their spaces and line breaks`() {
        val chat = ChatState<String>()
        chat.keepDraft("  two\nlines ")
        assertEquals("  two\nlines ", chat.takeDraft())
    }

    @Test
    fun `after a rebuild the panel is open again with the whole chat`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.open = true
        val request = first.send("use the green photo as wallpaper")
        answers.deliver(request, "Here is the green one.")
        chat.pending = listOf("Wallpaper: the green one")
        chat.pending = emptyList()
        first.say("Done.")

        first.goAway(rebuilding = true)
        val second = Screen(chat, answers)

        assertTrue(second.open)
        assertEquals(listOf("use the green photo as wallpaper", "Here is the green one.", "Done."), second.shown)
        assertTrue(second.preview.isEmpty())
        assertFalse(second.busyShown)
    }

    @Test
    fun `a proposal nobody decided about is shown again after a rebuild`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.open = true
        chat.pending = listOf("Move Camera to the dock")
        first.goAway(rebuilding = true)
        assertEquals(listOf("Move Camera to the dock"), Screen(chat, answers).preview)
    }

    @Test
    fun `a request that runs through a rebuild is answered on the new screen`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.open = true
        val request = first.send("tidy up")
        first.goAway(rebuilding = true)
        // Claude answers while there is no screen.
        answers.deliver(request, "Here is a proposal.")
        val second = Screen(chat, answers)
        assertEquals(listOf("tidy up", "Here is a proposal."), second.shown)
        assertFalse(chat.busy)
        assertFalse(second.busyShown)
    }

    @Test
    fun `a request still running after the rebuild shows as running and is answered later`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.open = true
        val request = first.send("tidy up")
        first.goAway(rebuilding = true)
        val second = Screen(chat, answers)
        assertTrue(second.busyShown)
        answers.deliver(request, "Here is a proposal.")
        assertFalse(second.busyShown)
        assertEquals("Here is a proposal.", second.shown.last())
    }

    @Test
    fun `an answer to a chat that was cleared in the meantime is dropped on the new screen too`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.open = true
        val request = first.send("tidy up")
        first.goAway(rebuilding = true)
        answers.deliver(request, "Too late.")
        chat.clear()
        val second = Screen(chat, answers)
        assertTrue(second.shown.isEmpty())
    }

    @Test
    fun `a panel that was closed stays closed after a rebuild`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.say("Done.")
        first.goAway(rebuilding = true)
        val second = Screen(chat, answers)
        assertFalse(second.open)
        assertEquals(listOf("Done."), second.shown)
    }

    @Test
    fun `a home screen that simply ends does not open the panel the next time`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.open = true
        first.goAway(rebuilding = false)
        assertFalse(Screen(chat, answers).open)
    }

    @Test
    fun `while Android asks about the photos the panel comes back even if the home screen was ended`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.open = true
        chat.repeatAfterPhotoAccess = "use the green photo as wallpaper"
        first.goAway(rebuilding = false)
        val second = Screen(chat, answers)
        assertTrue(second.open)
        assertEquals("use the green photo as wallpaper", chat.repeatAfterPhotoAccess)
    }

    @Test
    fun `the panel opens again only once`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        val first = Screen(chat, answers)
        first.open = true
        first.goAway(rebuilding = true)
        val second = Screen(chat, answers)
        assertTrue(second.open)
        second.open = false
        second.goAway(rebuilding = true)
        assertFalse(Screen(chat, answers).open)
    }

    @Test
    fun `many rebuilds in a row lose nothing`() {
        val chat = ChatState<String>()
        val answers = Handover<String>()
        var screen = Screen(chat, answers)
        screen.open = true
        val said = ArrayList<String>()
        for (round in 1..40) {
            val request = screen.send("request $round")
            said += "request $round"
            if (round % 3 == 0) {
                screen.goAway(rebuilding = true)
                answers.deliver(request, "answer $round")
                screen = Screen(chat, answers)
            } else {
                answers.deliver(request, "answer $round")
                screen.goAway(rebuilding = true)
                screen = Screen(chat, answers)
            }
            said += "answer $round"
            assertTrue(screen.open)
            assertEquals(said, screen.shown)
            assertFalse(chat.busy)
        }
    }
}
