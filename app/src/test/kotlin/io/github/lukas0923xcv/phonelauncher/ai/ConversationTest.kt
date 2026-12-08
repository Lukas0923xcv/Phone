package io.github.lukas0923xcv.phonelauncher.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ConversationTest {

    private val fast = ClaudeClient.Model.FAST
    private val strong = ClaudeClient.Model.STRONG

    private fun tools(model: ClaudeClient.Model): JSONArray {
        val list = ArrayList<JSONObject>()
        list += ClaudeClient.tool("set_timer", "Start a timer.", JSONObject())
        list += ClaudeClient.tool("launch_app", "Open an app.", JSONObject())
        if (model == fast) list += ClaudeClient.tool(Conversation.ESCALATE, "Hand over.", JSONObject())
        return JSONArray(list)
    }

    private fun chat() = Conversation("system prompt", ::tools)

    private val noTools = Conversation.ToolHandler { name, _ -> "handled $name" }

    private fun Conversation.say(fake: FakeClaude, request: String, state: String = "state", handler: Conversation.ToolHandler = noTools) =
        ask(fake, request, state, handler)

    // One request

    @Test
    fun `a plain answer comes back as the reply`() {
        val fake = FakeClaude().thenText("Hello there.")
        val outcome = chat().say(fake, "hi")
        assertEquals("Hello there.", outcome.reply)
        assertFalse(outcome.usedStrongModel)
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun `the first message holds the state and the request`() {
        val fake = FakeClaude()
        chat().say(fake, "open maps", state = "Grid: 4 columns")
        val first = fake.requests[0].firstText
        assertTrue(first.startsWith("Current state of the phone:\nGrid: 4 columns"))
        assertTrue(first.endsWith("The user's request: open maps"))
        assertEquals("user", fake.requests[0].message(0).getString("role"))
        assertEquals(1, fake.requests[0].messages.length())
    }

    @Test
    fun `every request starts on the fast model with the system prompt and the tools`() {
        val fake = FakeClaude()
        chat().say(fake, "hi")
        assertEquals(fast, fake.requests[0].model)
        assertEquals("system prompt", fake.requests[0].system)
        assertEquals(listOf("set_timer", "launch_app", Conversation.ESCALATE), fake.requests[0].toolNames)
    }

    // Tool calls

    @Test
    fun `a tool call is run and its result goes back`() {
        val fake = FakeClaude()
            .thenTool("set_timer", JSONObject().put("seconds", 300), id = "toolu_a")
            .thenText("Timer set.")
        val calls = ArrayList<String>()
        val outcome = chat().say(fake, "timer 5 min") { name, input ->
            calls += "$name ${input.optInt("seconds")}"
            "Queued."
        }
        assertEquals(listOf("set_timer 300"), calls)
        assertEquals("Timer set.", outcome.reply)
        val second = fake.requests[1]
        assertEquals(3, second.messages.length())
        assertEquals("assistant", second.message(1).getString("role"))
        val result = second.message(2).getJSONArray("content").getJSONObject(0)
        assertEquals("tool_result", result.getString("type"))
        assertEquals("toolu_a", result.getString("tool_use_id"))
        assertEquals("Queued.", result.getString("content"))
        assertFalse(result.getBoolean("is_error"))
    }

    @Test
    fun `Claude's answer goes back unchanged inside one request, reasoning included`() {
        val fake = FakeClaude().thenTool("set_timer").thenText("done")
        chat().say(fake, "timer")
        val sentBack = fake.requests[1].message(1).getJSONArray("content")
        assertEquals("thinking", sentBack.getJSONObject(0).getString("type"))
        assertTrue(sentBack.getJSONObject(0).getString("signature").isNotEmpty())
        assertEquals("tool_use", sentBack.getJSONObject(1).getString("type"))
    }

    @Test
    fun `several tool calls in one answer get all their results in one message`() {
        val fake = FakeClaude()
            .then { it2 ->
                FakeClaude().reply(
                    it2, FakeClaude.toolUse("t1", "set_timer"), FakeClaude.toolUse("t2", "launch_app"), stop = "tool_use",
                )
            }
            .thenText("both done")
        val names = ArrayList<String>()
        chat().say(fake, "two things") { name, _ ->
            names += name
            "ok"
        }
        assertEquals(listOf("set_timer", "launch_app"), names)
        val results = fake.requests[1].message(2).getJSONArray("content")
        assertEquals(2, results.length())
        assertEquals("t1", results.getJSONObject(0).getString("tool_use_id"))
        assertEquals("t2", results.getJSONObject(1).getString("tool_use_id"))
        assertEquals(3, fake.requests[1].messages.length())
    }

    @Test
    fun `a tool that throws becomes an error result and the chat goes on`() {
        val fake = FakeClaude().thenTool("set_timer").thenText("Sorry, that did not work.")
        val outcome = chat().say(fake, "timer") { _, _ -> throw IllegalStateException("no clock app") }
        val result = fake.requests[1].message(2).getJSONArray("content").getJSONObject(0)
        assertTrue(result.getBoolean("is_error"))
        assertEquals("Error: no clock app", result.getString("content"))
        assertEquals("Sorry, that did not work.", outcome.reply)
    }

    @Test
    fun `a network failure inside a tool ends the request`() {
        val fake = FakeClaude().thenTool("set_timer")
        val chat = chat()
        try {
            chat.say(fake, "timer") { _, _ -> throw ClaudeClient.ClaudeException(ClaudeClient.Reason.NO_CONNECTION, "offline") }
            fail("expected a failure")
        } catch (e: ClaudeClient.ClaudeException) {
            assertEquals(ClaudeClient.Reason.NO_CONNECTION, e.reason)
        }
        assertEquals(0, chat.size)
    }

    @Test
    fun `a call without input reaches the tool with an empty object`() {
        val fake = FakeClaude()
            .then { FakeClaude().reply(it, JSONObject().put("type", "tool_use").put("id", "t").put("name", "launch_app"), stop = "tool_use") }
            .thenText("ok")
        var seen: JSONObject? = null
        chat().say(fake, "x") { _, input ->
            seen = input
            "ok"
        }
        assertNotNull(seen)
        assertEquals(0, seen!!.length())
    }

    @Test
    fun `text next to a tool call is kept as the reply when nothing follows`() {
        val fake = FakeClaude()
            .then { FakeClaude().reply(it, FakeClaude.text("Setting it up."), FakeClaude.toolUse("t", "set_timer"), stop = "tool_use") }
            .then { FakeClaude().reply(it) }
        val outcome = chat().say(fake, "timer")
        assertEquals("Setting it up.", outcome.reply)
    }

    @Test
    fun `the last text wins over an earlier one`() {
        val fake = FakeClaude()
            .then { FakeClaude().reply(it, FakeClaude.text("First."), FakeClaude.toolUse("t", "set_timer"), stop = "tool_use") }
            .thenText("Second.")
        assertEquals("Second.", chat().say(fake, "timer").reply)
    }

    @Test
    fun `an answer with nothing in it gives an empty reply`() {
        val fake = FakeClaude().then { JSONObject().put("content", JSONArray()).put("stop_reason", "end_turn") }
        assertEquals("", chat().say(fake, "hm").reply)
    }

    @Test
    fun `an answer without content does not crash`() {
        val fake = FakeClaude().then { JSONObject().put("stop_reason", "end_turn") }
        assertEquals("", chat().say(fake, "hm").reply)
    }

    @Test
    fun `the tool list does not change between the rounds of one request`() {
        val fake = FakeClaude().thenTool("set_timer").thenTool("launch_app").thenText("done")
        chat().say(fake, "x")
        assertEquals(3, fake.requests.size)
        assertEquals(fake.requests[0].tools.toString(), fake.requests[1].tools.toString())
        assertEquals(fake.requests[1].tools.toString(), fake.requests[2].tools.toString())
    }

    @Test
    fun `tool calls stop after the last allowed round`() {
        val fake = FakeClaude()
        repeat(20) { fake.thenTool("set_timer") }
        var handled = 0
        val outcome = chat().say(fake, "loop") { _, _ ->
            handled++
            "again"
        }
        assertEquals(Conversation.MAX_ROUNDS, fake.requests.size)
        assertEquals(Conversation.MAX_ROUNDS, handled)
        assertEquals("", outcome.reply)
    }

    @Test
    fun `an answer that was cut off is an error`() {
        val fake = FakeClaude().then { FakeClaude().reply(it, FakeClaude.text("Half an ans"), stop = "max_tokens") }
        val chat = chat()
        try {
            chat.say(fake, "long")
            fail("expected a failure")
        } catch (e: ClaudeClient.ClaudeException) {
            assertEquals(ClaudeClient.Reason.OTHER, e.reason)
            assertTrue(e.message!!.contains("cut off"))
        }
        assertEquals(0, chat.size)
    }

    // The stronger model

    @Test
    fun `a large job starts over on the stronger model`() {
        val fake = FakeClaude()
            .thenTool(Conversation.ESCALATE, JSONObject().put("reason", "big"))
            .thenTool("set_timer")
            .thenText("Done by the strong one.")
        var restarts = 0
        val outcome = chat().ask(fake, "tidy everything", "state", noTools) { restarts++ }
        assertTrue(outcome.usedStrongModel)
        assertEquals(1, restarts)
        assertEquals("Done by the strong one.", outcome.reply)
        assertEquals(listOf(fast, strong, strong), fake.requests.map { it.model })
    }

    @Test
    fun `the stronger model starts from the first message alone`() {
        val fake = FakeClaude().thenTool(Conversation.ESCALATE).thenText("ok")
        chat().say(fake, "tidy")
        assertEquals(1, fake.requests[1].messages.length())
        assertEquals(fake.requests[0].firstText, fake.requests[1].firstText)
    }

    @Test
    fun `the stronger model is not offered the hand-over tool`() {
        val fake = FakeClaude().thenTool(Conversation.ESCALATE).thenText("ok")
        chat().say(fake, "tidy")
        assertTrue(Conversation.ESCALATE in fake.requests[0].toolNames)
        assertFalse(Conversation.ESCALATE in fake.requests[1].toolNames)
    }

    @Test
    fun `the hand-over is not run as a tool`() {
        val fake = FakeClaude().thenTool(Conversation.ESCALATE).thenText("ok")
        val names = ArrayList<String>()
        chat().say(fake, "tidy") { name, _ ->
            names += name
            "ok"
        }
        assertTrue(names.isEmpty())
    }

    @Test
    fun `what the fast model did next to the hand-over is dropped`() {
        val fake = FakeClaude()
            .then {
                FakeClaude().reply(it, FakeClaude.toolUse("a", "set_timer"), FakeClaude.toolUse("b", Conversation.ESCALATE), stop = "tool_use")
            }
            .thenText("ok")
        val names = ArrayList<String>()
        chat().say(fake, "tidy") { name, _ ->
            names += name
            "ok"
        }
        assertTrue(names.isEmpty())
    }

    @Test
    fun `the stronger model asking for itself gets an ordinary tool answer`() {
        val fake = FakeClaude().thenTool(Conversation.ESCALATE).thenTool(Conversation.ESCALATE).thenText("fine")
        val names = ArrayList<String>()
        val outcome = chat().say(fake, "tidy") { name, _ ->
            names += name
            "Unknown tool."
        }
        assertEquals(listOf(Conversation.ESCALATE), names)
        assertEquals("fine", outcome.reply)
        assertEquals(3, fake.requests.size)
    }

    // Follow-up requests: the error seen on the phone

    @Test
    fun `a follow-up after a job on the stronger model is accepted`() {
        // First request: handed to the strong model, whose tool list differs. Second: back on the fast one.
        val fake = FakeClaude().thenTool(Conversation.ESCALATE).thenTool("set_timer").thenText("Tidied.").thenText("Sure.")
        val chat = chat()
        chat.say(fake, "tidy my home screen")
        val outcome = chat.say(fake, "and now make the icons bigger")
        assertEquals("Sure.", outcome.reply)
        assertEquals(fast, fake.requests.last().model)
    }

    @Test
    fun `a follow-up after tool calls is accepted`() {
        val fake = FakeClaude().thenTool("set_timer").thenText("Timer set.").thenTool("launch_app").thenText("Opened.")
        val chat = chat()
        chat.say(fake, "timer 5 min")
        assertEquals("Opened.", chat.say(fake, "open the clock").reply)
    }

    @Test
    fun `ten requests in a row are all accepted`() {
        val fake = FakeClaude()
        val chat = chat()
        repeat(10) { n ->
            if (n % 3 == 0) fake.thenTool(Conversation.ESCALATE)
            if (n % 2 == 0) fake.thenTool("set_timer")
            fake.thenText("answer $n")
            assertEquals("answer $n", chat.say(fake, "request $n").reply)
        }
    }

    @Test
    fun `no reasoning from an earlier request is ever sent again`() {
        val fake = FakeClaude().thenTool("set_timer").thenText("one").thenText("two")
        val chat = chat()
        chat.say(fake, "first")
        chat.say(fake, "second")
        val followUp = fake.requests.last()
        assertEquals(1, followUp.messages.length())
        assertFalse(followUp.messages.toString().contains("thinking"))
        assertFalse(followUp.messages.toString().contains("signature"))
    }

    @Test
    fun `the stand-in refuses reused reasoning like the real API`() {
        // The old way of keeping the chat: one growing list of messages, sent under changing tools.
        val fake = FakeClaude().thenText("first")
        val messages = JSONArray().put(ClaudeClient.userText("one"))
        val answer = fake.send(strong, "s", messages, tools(strong))
        messages.put(JSONObject().put("role", "assistant").put("content", answer.getJSONArray("content")))
        messages.put(ClaudeClient.userText("two"))
        try {
            fake.send(fast, "s", messages, tools(fast))
            fail("expected the refusal")
        } catch (e: ClaudeClient.ClaudeException) {
            assertTrue(e.message!!.startsWith("messages.1.content.0: Invalid `signature` in `thinking` block"))
            assertTrue(Conversation.isReasoningRejected(e))
        }
    }

    // What a follow-up knows about the chat

    @Test
    fun `a follow-up is told what was said before`() {
        val fake = FakeClaude().thenText("I put the games into a folder.").thenText("ok")
        val chat = chat()
        chat.say(fake, "put my games in a folder")
        chat.say(fake, "name it Fun instead")
        val text = fake.requests.last().firstText
        assertTrue(text.startsWith("Earlier in this chat"))
        assertTrue(text.contains("User: put my games in a folder\n"))
        assertTrue(text.contains("You: I put the games into a folder.\n"))
        assertTrue(text.endsWith("The user's request: name it Fun instead"))
        assertTrue(text.indexOf("Earlier in this chat") < text.indexOf("Current state of the phone:"))
    }

    @Test
    fun `a follow-up is told which tools were called`() {
        val fake = FakeClaude().thenTool("set_timer", JSONObject().put("seconds", 60)).thenText("Set.").thenText("ok")
        val chat = chat()
        chat.say(fake, "timer one minute") { _, _ -> "Queued." }
        chat.say(fake, "make it two")
        val text = fake.requests.last().firstText
        assertTrue(text.contains("(You called set_timer {\"seconds\":60} -> Queued.)"))
    }

    @Test
    fun `what the user did with a proposal is passed on`() {
        val fake = FakeClaude().thenText("Proposal.").thenText("ok")
        val chat = chat()
        chat.say(fake, "do something")
        chat.note("The user applied the proposal.")
        chat.say(fake, "next")
        assertTrue(fake.requests.last().firstText.contains("You: Proposal.\n(The user applied the proposal.)\n"))
    }

    @Test
    fun `a note before the first request is not lost`() {
        val fake = FakeClaude()
        val chat = chat()
        chat.note("The user undid the last change.")
        chat.say(fake, "what happened")
        assertTrue(fake.requests[0].firstText.contains("(The user undid the last change.)"))
    }

    @Test
    fun `the first request of a chat has no history block`() {
        val fake = FakeClaude()
        chat().say(fake, "hi")
        assertFalse(fake.requests[0].firstText.contains("Earlier in this chat"))
    }

    @Test
    fun `the state of an earlier request is not repeated`() {
        val fake = FakeClaude()
        val chat = chat()
        chat.say(fake, "one", state = "OLD-STATE-MARKER")
        chat.say(fake, "two", state = "NEW-STATE-MARKER")
        val text = fake.requests.last().firstText
        assertFalse(text.contains("OLD-STATE-MARKER"))
        assertTrue(text.contains("NEW-STATE-MARKER"))
    }

    @Test
    fun `a new chat forgets everything`() {
        val fake = FakeClaude()
        val chat = chat()
        chat.say(fake, "remember this")
        chat.note("a note")
        chat.reset()
        assertEquals(0, chat.size)
        chat.say(fake, "fresh")
        assertFalse(fake.requests.last().firstText.contains("remember this"))
        assertFalse(fake.requests.last().firstText.contains("a note"))
    }

    @Test
    fun `only the last exchanges are kept`() {
        val fake = FakeClaude()
        val chat = chat()
        repeat(Conversation.MAX_EXCHANGES + 5) { chat.say(fake, "request number $it.") }
        assertEquals(Conversation.MAX_EXCHANGES, chat.size)
        val text = fake.requests.last().firstText
        assertFalse(text.contains("request number 0."))
        assertFalse(text.contains("request number 3."))
        assertTrue(text.contains("request number 4."))
    }

    @Test
    fun `a very long request is shortened in the history`() {
        val fake = FakeClaude()
        val chat = chat()
        chat.say(fake, "x".repeat(5000))
        chat.say(fake, "next")
        assertTrue(fake.requests.last().firstText.length < 3000)
    }

    @Test
    fun `a long tool result is shortened in the history`() {
        val fake = FakeClaude().thenTool("set_timer").thenText("ok").thenText("ok")
        val chat = chat()
        chat.say(fake, "one") { _, _ -> "r".repeat(5000) }
        chat.say(fake, "two")
        assertTrue(fake.requests.last().firstText.length < 2000)
    }

    @Test
    fun `an exchange without a reply still shows the request`() {
        val fake = FakeClaude().then { FakeClaude().reply(it) }.thenText("ok")
        val chat = chat()
        chat.say(fake, "silent one")
        chat.say(fake, "two")
        val text = fake.requests.last().firstText
        assertTrue(text.contains("User: silent one\n"))
        assertFalse(text.contains("You: \n"))
    }

    // Failures

    @Test
    fun `a failed request leaves the chat as it was`() {
        val fake = FakeClaude().thenText("fine").thenFail(ClaudeClient.Reason.BUSY, "overloaded", 529).thenText("again fine")
        val chat = chat()
        chat.say(fake, "one")
        try {
            chat.say(fake, "two")
            fail("expected a failure")
        } catch (e: ClaudeClient.ClaudeException) {
            assertEquals(ClaudeClient.Reason.BUSY, e.reason)
        }
        assertEquals(1, chat.size)
        chat.say(fake, "three")
        val text = fake.requests.last().firstText
        assertTrue(text.contains("User: one"))
        assertFalse(text.contains("User: two"))
    }

    @Test
    fun `a failure in the middle of tool calls leaves no half exchange`() {
        val fake = FakeClaude().thenTool("set_timer").thenFail(ClaudeClient.Reason.NO_CONNECTION, "offline", 0)
        val chat = chat()
        try {
            chat.say(fake, "timer")
            fail("expected a failure")
        } catch (e: ClaudeClient.ClaudeException) {
            assertEquals(ClaudeClient.Reason.NO_CONNECTION, e.reason)
        }
        assertEquals(0, chat.size)
    }

    @Test
    fun `refused reasoning is sent once more without it`() {
        val fake = FakeClaude()
            .thenTool("set_timer")
            .thenFail(ClaudeClient.Reason.OTHER, "messages.1.content.0: Invalid `signature` in `thinking` block. The block is bound to a different conversation.")
            .thenText("Recovered.")
        val outcome = chat().say(fake, "timer")
        assertEquals("Recovered.", outcome.reply)
        assertEquals(3, fake.requests.size)
        val retried = fake.requests[2]
        assertFalse(retried.messages.toString().contains("\"thinking\""))
        assertEquals("tool_use", retried.message(1).getJSONArray("content").getJSONObject(0).getString("type"))
        assertEquals("tool_result", retried.message(2).getJSONArray("content").getJSONObject(0).getString("type"))
    }

    @Test
    fun `refused reasoning is retried only once`() {
        val refusal = "messages.1.content.0: Invalid `signature` in `thinking` block."
        val fake = FakeClaude().thenTool("set_timer")
            .thenFail(ClaudeClient.Reason.OTHER, refusal).thenFail(ClaudeClient.Reason.OTHER, refusal)
        try {
            chat().say(fake, "timer")
            fail("expected a failure")
        } catch (e: ClaudeClient.ClaudeException) {
            assertTrue(Conversation.isReasoningRejected(e))
        }
        assertEquals(3, fake.requests.size)
    }

    @Test
    fun `other errors are not retried`() {
        val fake = FakeClaude().thenFail(ClaudeClient.Reason.OTHER, "max_tokens: too large")
        try {
            chat().say(fake, "x")
            fail("expected a failure")
        } catch (e: ClaudeClient.ClaudeException) {
            assertEquals("max_tokens: too large", e.message)
        }
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun `the refusal of reasoning is told apart from other errors`() {
        fun error(reason: ClaudeClient.Reason, message: String) = ClaudeClient.ClaudeException(reason, message, 400)
        assertTrue(Conversation.isReasoningRejected(error(ClaudeClient.Reason.OTHER, "Invalid `signature` in `thinking` block.")))
        assertTrue(Conversation.isReasoningRejected(error(ClaudeClient.Reason.OTHER, "thinking block is bound to a different conversation")))
        assertFalse(Conversation.isReasoningRejected(error(ClaudeClient.Reason.OTHER, "invalid signature")))
        assertFalse(Conversation.isReasoningRejected(error(ClaudeClient.Reason.OTHER, "thinking is not supported")))
        assertFalse(Conversation.isReasoningRejected(error(ClaudeClient.Reason.BUSY, "Invalid `signature` in `thinking` block.")))
        assertFalse(Conversation.isReasoningRejected(error(ClaudeClient.Reason.KEY_REJECTED, "")))
    }

    @Test
    fun `stripping reasoning keeps everything else`() {
        val messages = JSONArray()
            .put(ClaudeClient.userText("hello"))
            .put(
                JSONObject().put("role", "assistant").put(
                    "content",
                    JSONArray()
                        .put(JSONObject().put("type", "thinking").put("thinking", "").put("signature", "abc"))
                        .put(JSONObject().put("type", "redacted_thinking").put("data", "xyz"))
                        .put(FakeClaude.text("Let me check."))
                        .put(FakeClaude.toolUse("t1", "set_timer")),
                ),
            )
            .put(
                JSONObject().put("role", "user").put(
                    "content", JSONArray().put(JSONObject().put("type", "tool_result").put("tool_use_id", "t1").put("content", "ok")),
                ),
            )
        val stripped = Conversation.withoutReasoning(messages)
        assertEquals(3, stripped.length())
        assertEquals("hello", stripped.getJSONObject(0).getString("content"))
        val content = stripped.getJSONObject(1).getJSONArray("content")
        assertEquals(2, content.length())
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals("tool_use", content.getJSONObject(1).getString("type"))
        assertEquals("tool_result", stripped.getJSONObject(2).getJSONArray("content").getJSONObject(0).getString("type"))
        // The original is untouched.
        assertEquals(4, messages.getJSONObject(1).getJSONArray("content").length())
    }

    @Test
    fun `stripping reasoning leaves an assistant message with plain text alone`() {
        val messages = JSONArray().put(ClaudeClient.userText("a")).put(JSONObject().put("role", "assistant").put("content", "OK."))
        val stripped = Conversation.withoutReasoning(messages)
        assertEquals("OK.", stripped.getJSONObject(1).getString("content"))
    }
}
