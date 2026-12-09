package io.github.lukas0923xcv.phonelauncher.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

/** Pictures the user attaches in the Claude panel: how they reach Claude, and for how long. */
class PictureChatTest {

    private val fast = ClaudeClient.Model.FAST
    private val strong = ClaudeClient.Model.STRONG

    private fun tools(model: ClaudeClient.Model): JSONArray {
        val list = ArrayList<JSONObject>()
        list += ClaudeClient.tool("use_picture_as_wallpaper", "Wallpaper.", JSONObject())
        if (model == fast) list += ClaudeClient.tool(Conversation.ESCALATE, "Hand over.", JSONObject())
        return JSONArray(list)
    }

    private fun chat() = Conversation("system prompt", ::tools)

    private val noTools = Conversation.ToolHandler { name, _ -> "handled $name" }

    private fun picture(ref: String, data: String = "data-$ref") = Conversation.Picture(ref, "image/jpeg", data)

    private fun Conversation.say(fake: FakeClaude, request: String, vararg pictures: Conversation.Picture) =
        ask(fake, request, "state", noTools, pictures.toList())

    private fun refsShown(request: FakeClaude.Request) = request.firstPictures.map { it.first }

    private fun dataShown(request: FakeClaude.Request) =
        request.firstPictures.map { it.second.getJSONObject("source").getString("data") }

    // One request with pictures

    @Test
    fun `a request without pictures is plain text as before`() {
        val fake = FakeClaude()
        chat().say(fake, "hi")
        assertTrue(fake.requests[0].message(0).get("content") is String)
        assertTrue(fake.requests[0].firstPictures.isEmpty())
    }

    @Test
    fun `an attached picture comes before the text, after a line with its ref`() {
        val fake = FakeClaude()
        chat().say(fake, "what is this?", picture("P1"))
        val content = fake.requests[0].message(0).getJSONArray("content")
        assertEquals(3, content.length())
        assertEquals(JSONObject().put("type", "text").put("text", "Picture P1:").toString(), content.getJSONObject(0).toString())
        val image = content.getJSONObject(1)
        assertEquals("image", image.getString("type"))
        val source = image.getJSONObject("source")
        assertEquals("base64", source.getString("type"))
        assertEquals("image/jpeg", source.getString("media_type"))
        assertEquals("data-P1", source.getString("data"))
        assertEquals("text", content.getJSONObject(2).getString("type"))
        assertTrue(content.getJSONObject(2).getString("text").endsWith("The user's request: what is this?"))
    }

    @Test
    fun `several pictures keep the order they were attached in`() {
        val fake = FakeClaude()
        chat().say(fake, "compare", picture("P1"), picture("P2"), picture("P3"))
        assertEquals(listOf("Picture P1:", "Picture P2:", "Picture P3:"), refsShown(fake.requests[0]))
        assertEquals(listOf("data-P1", "data-P2", "data-P3"), dataShown(fake.requests[0]))
    }

    @Test
    fun `the text says which pictures came with the request`() {
        val fake = FakeClaude()
        chat().say(fake, "compare", picture("P1"), picture("P2"))
        assertTrue(fake.requests[0].firstText.contains("The user attached pictures P1, P2 to this request."))
        val single = FakeClaude()
        chat().say(single, "what is it", picture("P1"))
        assertTrue(single.requests[0].firstText.contains("The user attached picture P1 to this request."))
    }

    @Test
    fun `pictures without words are a request of their own`() {
        val fake = FakeClaude()
        chat().say(fake, "", picture("P1"))
        assertTrue(fake.requests[0].firstText.endsWith("The user's request: " + Conversation.NO_WORDS))
        val blank = FakeClaude()
        chat().say(blank, "   ", picture("P1"))
        assertTrue(blank.requests[0].firstText.endsWith("The user's request: " + Conversation.NO_WORDS))
    }

    @Test
    fun `the media type is passed on as given`() {
        val fake = FakeClaude()
        chat().ask(fake, "x", "state", noTools, listOf(Conversation.Picture("P1", "image/png", "abc")))
        assertEquals("image/png", fake.requests[0].firstPictures.single().second.getJSONObject("source").getString("media_type"))
    }

    @Test
    fun `the pictures stay word for word the same in every round of one request`() {
        val fake = FakeClaude()
            .thenTool("use_picture_as_wallpaper", JSONObject().put("picture", "P1"), id = "toolu_a")
            .thenText("Proposed.")
        chat().say(fake, "make it the wallpaper", picture("P1"))
        assertEquals(2, fake.requests.size)
        assertEquals(fake.requests[0].message(0).toString(), fake.requests[1].message(0).toString())
    }

    @Test
    fun `a request that moves to the stronger model takes its pictures along`() {
        val fake = FakeClaude()
            .thenTool(Conversation.ESCALATE, JSONObject().put("reason", "big"))
            .thenText("Done.")
        val outcome = chat().say(fake, "redo my home screen like this", picture("P1"))
        assertTrue(outcome.usedStrongModel)
        assertEquals(listOf(fast, strong), fake.requests.map { it.model })
        assertEquals(1, fake.requests[1].messages.length())
        assertEquals(fake.requests[0].message(0).toString(), fake.requests[1].message(0).toString())
    }

    // Later requests

    @Test
    fun `a picture goes along with the next request, named as one from earlier`() {
        val chat = chat()
        chat.say(FakeClaude().thenText("A cat."), "what is this?", picture("P1"))
        val fake = FakeClaude()
        chat.say(fake, "make it the wallpaper")
        assertEquals(listOf("Picture P1:"), refsShown(fake.requests[0]))
        assertEquals(listOf("data-P1"), dataShown(fake.requests[0]))
        val text = fake.requests[0].firstText
        assertTrue(text.contains("Shown above again from earlier in this chat: P1."))
        assertFalse(text.contains("The user attached"))
        assertTrue(text.contains("User: what is this? [attached P1]"))
        assertTrue(text.contains("You: A cat."))
    }

    @Test
    fun `only the newest three pictures of a chat go along`() {
        val chat = chat()
        chat.say(FakeClaude(), "one", picture("P1"), picture("P2"))
        chat.say(FakeClaude(), "two", picture("P3"), picture("P4"))
        val fake = FakeClaude()
        chat.say(fake, "and now", picture("P5"))
        assertEquals(listOf("Picture P3:", "Picture P4:", "Picture P5:"), refsShown(fake.requests[0]))
        assertTrue(fake.requests[0].firstText.contains("The user attached picture P5 to this request."))
        assertTrue(fake.requests[0].firstText.contains("Shown above again from earlier in this chat: P3, P4."))
        assertEquals(listOf("P4", "P5"), chat.pictureRefs.takeLast(2))
        assertEquals(Conversation.MAX_PICTURES, chat.pictureRefs.size)
    }

    @Test
    fun `the history still names a picture that no longer goes along`() {
        val chat = chat()
        chat.say(FakeClaude(), "first", picture("P1"))
        chat.say(FakeClaude(), "second", picture("P2"), picture("P3"), picture("P4"))
        val fake = FakeClaude()
        chat.say(fake, "third")
        assertEquals(listOf("Picture P2:", "Picture P3:", "Picture P4:"), refsShown(fake.requests[0]))
        assertTrue(fake.requests[0].firstText.contains("User: first [attached P1]"))
        assertTrue(fake.requests[0].firstText.contains("User: second [attached P2, P3, P4]"))
    }

    @Test
    fun `a request that failed keeps none of its pictures`() {
        val chat = chat()
        try {
            chat.say(FakeClaude().thenFail(ClaudeClient.Reason.BUSY, "overloaded", 529), "what is this", picture("P1"))
            fail("the request should have failed")
        } catch (e: ClaudeClient.ClaudeException) {
            // As planned.
        }
        assertTrue(chat.pictureRefs.isEmpty())
        val fake = FakeClaude()
        chat.say(fake, "hello")
        assertTrue(fake.requests[0].firstPictures.isEmpty())
        assertFalse(fake.requests[0].firstText.contains("P1"))
    }

    @Test
    fun `a new chat forgets the pictures`() {
        val chat = chat()
        chat.say(FakeClaude(), "look", picture("P1"))
        chat.reset()
        assertTrue(chat.pictureRefs.isEmpty())
        val fake = FakeClaude()
        chat.say(fake, "hello")
        assertTrue(fake.requests[0].message(0).get("content") is String)
    }

    @Test
    fun `the reasoning of a request with pictures is accepted in its later rounds`() {
        // The fake refuses reasoning that comes back after other messages, as the API does.
        val fake = FakeClaude()
            .thenTool("use_picture_as_wallpaper", JSONObject().put("picture", "P1"), id = "toolu_a")
            .thenTool("use_picture_as_wallpaper", JSONObject().put("picture", "P1"), id = "toolu_b")
            .thenText("Proposed.")
        val outcome = chat().say(fake, "wallpaper", picture("P1"))
        assertEquals("Proposed.", outcome.reply)
        assertEquals(3, fake.requests.size)
    }

    @Test
    fun `random chats never show more than three pictures, always the newest, in order`() {
        for (seed in 0 until 60) {
            val random = Random(seed)
            val chat = chat()
            var next = 1
            val sent = ArrayList<String>()
            repeat(8) {
                val count = random.nextInt(4)
                val attached = (0 until count).map { picture("P${next++}") }
                val fake = FakeClaude()
                val fails = random.nextInt(5) == 0
                if (fails) fake.thenFail(ClaudeClient.Reason.NO_CONNECTION, "offline", 0)
                try {
                    chat.ask(fake, "request", "state", noTools, attached)
                } catch (e: ClaudeClient.ClaudeException) {
                    // A failed request leaves the chat as it was.
                }
                val expected = (sent + attached.map { it.ref }).takeLast(Conversation.MAX_PICTURES)
                assertEquals("seed $seed", expected.map { "Picture $it:" }, refsShown(fake.requests[0]))
                if (!fails) sent += attached.map { it.ref }
                assertEquals("seed $seed", sent.takeLast(Conversation.MAX_PICTURES), chat.pictureRefs)
            }
        }
    }

    // The choice in the panel

    @Test
    fun `up to three pictures wait for the next request`() {
        val chat = ChatState<String>()
        assertTrue(chat.attach("content://a"))
        assertTrue(chat.attach("content://b"))
        assertTrue(chat.attach("content://c"))
        assertFalse(chat.attach("content://d"))
        assertEquals(listOf("content://a", "content://b", "content://c"), chat.attached)
        assertEquals(Conversation.MAX_PICTURES, ChatState.MAX_ATTACHED)
    }

    @Test
    fun `the same picture is not attached twice, and an empty one not at all`() {
        val chat = ChatState<String>()
        assertTrue(chat.attach("content://a"))
        assertFalse(chat.attach("content://a"))
        assertFalse(chat.attach(""))
        assertFalse(chat.attach("  "))
        assertEquals(listOf("content://a"), chat.attached)
    }

    @Test
    fun `pictures are numbered on through the whole chat`() {
        val chat = ChatState<String>()
        chat.attach("content://a")
        chat.attach("content://b")
        assertEquals(listOf("P1" to "content://a", "P2" to "content://b"), chat.takeAttached().map { it.ref to it.uri })
        assertTrue(chat.attached.isEmpty())
        assertTrue(chat.takeAttached().isEmpty())
        chat.attach("content://a")
        assertEquals(listOf("P3"), chat.takeAttached().map { it.ref })
    }

    @Test
    fun `a new chat starts the numbers over and drops the choice`() {
        val chat = ChatState<String>()
        chat.attach("content://a")
        chat.takeAttached()
        chat.attach("content://b")
        chat.clear()
        assertTrue(chat.attached.isEmpty())
        chat.attach("content://c")
        assertEquals(listOf("P1"), chat.takeAttached().map { it.ref })
    }

    @Test
    fun `a picture can be taken off the choice by its place`() {
        val chat = ChatState<String>()
        chat.attach("content://a")
        chat.attach("content://b")
        chat.attach("content://c")
        chat.detach(1)
        assertEquals(listOf("content://a", "content://c"), chat.attached)
        chat.detach(5)
        chat.detach(-1)
        assertEquals(listOf("content://a", "content://c"), chat.attached)
        assertTrue(chat.attach("content://d"))
    }

    @Test
    fun `a request that waits for the one before keeps its pictures`() {
        val chat = ChatState<String>()
        chat.attach("content://a")
        chat.waiting.addLast(ChatState.Sent("and this one?", chat.takeAttached()))
        val waiting = chat.waiting.removeFirst()
        assertEquals("and this one?", waiting.text)
        assertEquals(listOf("P1"), waiting.pictures.map { it.ref })
        assertTrue(ChatState.Sent("plain").pictures.isEmpty())
    }

    @Test
    fun `the choice is still there when the home screen is rebuilt`() {
        // The chat state lives as long as the process; the home screen only reads it again.
        val chat = ChatState<String>()
        chat.attach("content://a")
        chat.keepDraft("look at")
        assertEquals("look at", chat.takeDraft())
        assertEquals(listOf("content://a"), chat.attached)
    }

    // What Claude is told when something goes wrong

    @Test
    fun `a picture that could not be read is named so Claude can say so`() {
        assertEquals(
            "(The launcher could not read the attached picture P2, so it is not shown. Tell the user.)",
            Assistant.unreadableNote(listOf("P2")),
        )
        assertEquals(
            "(The launcher could not read the attached pictures P1, P3, so they are not shown. Tell the user.)",
            Assistant.unreadableNote(listOf("P1", "P3")),
        )
    }

    @Test
    fun `an unknown picture ref lists the ones there are, in their order`() {
        assertEquals("The user has attached no picture in this chat. Nothing is queued.", Assistant.unknownPicture(emptyList()))
        assertEquals(
            "Unknown picture. Use one of: P1, P2, P10. Nothing is queued.",
            Assistant.unknownPicture(listOf("P10", "P2", "P1")),
        )
    }
}
