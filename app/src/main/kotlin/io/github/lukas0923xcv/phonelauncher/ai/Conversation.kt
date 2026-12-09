package io.github.lukas0923xcv.phonelauncher.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * One chat with Claude, with nothing of Android in it, so it runs in unit tests.
 *
 * Every request of the user is its own exchange with the API. It starts with a single user
 * message that holds what was said earlier in the chat as plain text, the state of the phone and
 * the request, and it ends when Claude stops calling tools. Nothing Claude produced for an
 * earlier request is sent again in its original form. The API ties the reasoning inside an answer
 * to the exact tool list and messages it was made with and rejects it as soon as either differs,
 * which a chat that moves between two models with different tools cannot rule out.
 *
 * Pictures the user attached go into that first message ahead of its text, each after a line with
 * its ref. The newest [MAX_PICTURES] of the chat go along with every later request too, so that
 * "make that the wallpaper" still has the picture to look at.
 */
class Conversation(
    private val system: String,
    private val toolsFor: (ClaudeClient.Model) -> JSONArray,
) {

    fun interface Transport {
        fun send(model: ClaudeClient.Model, system: String, messages: JSONArray, tools: JSONArray): JSONObject
    }

    /** Runs one tool call and returns what Claude is told about it. An exception becomes an error result. */
    fun interface ToolHandler {
        fun call(name: String, input: JSONObject): String
    }

    class Outcome(val reply: String, val usedStrongModel: Boolean)

    /** A picture the user attached, as the API takes it. [ref] names it in the chat: P1, P2 and so on. */
    class Picture(val ref: String, val mediaType: String, val data: String)

    private class Exchange(val request: String, val reply: String, val calls: List<String>, val pictures: List<String>) {
        val notes = ArrayList<String>()
    }

    private val exchanges = ArrayList<Exchange>()

    /** The newest pictures of the chat, oldest first. */
    private val pictures = ArrayList<Picture>()

    /** Notes that arrived before the first request of a chat, such as an undo right after "New chat". */
    private val looseNotes = ArrayList<String>()

    val size: Int @Synchronized get() = exchanges.size

    @Synchronized
    fun reset() {
        exchanges.clear()
        looseNotes.clear()
        pictures.clear()
    }

    /** The refs of the pictures that go along with the next request, oldest first. */
    val pictureRefs: List<String> @Synchronized get() = pictures.map { it.ref }

    /** Records what the user did with the last proposal: applied it, dropped it, took it back. */
    @Synchronized
    fun note(text: String) {
        val last = exchanges.lastOrNull()
        if (last != null) last.notes.add(text) else looseNotes.add(text)
    }

    /**
     * Blocks on the network. Throws [ClaudeClient.ClaudeException]. A request that fails leaves the
     * chat as it was before it. [onRestart] is called when the request starts over on the stronger
     * model, so the caller can drop what the fast model had queued. [attached] are the pictures
     * that come with this request.
     */
    fun ask(
        transport: Transport,
        request: String,
        state: String,
        handler: ToolHandler,
        attached: List<Picture> = emptyList(),
        onRestart: () -> Unit = {},
    ): Outcome {
        val shown = synchronized(this) { (pictures + attached).takeLast(MAX_PICTURES) }
        val first = firstMessage(request, state, attached.map { it.ref }, shown.map { it.ref })
        var model = ClaudeClient.Model.FAST
        var tools = toolsFor(model)
        var messages = JSONArray().put(opening(first, shown))
        var usedStrong = false
        var reply = ""
        var calls = ArrayList<String>()
        var rounds = 0
        var strippedOnce = false
        while (rounds < MAX_ROUNDS) {
            val response = try {
                transport.send(model, system, messages, tools)
            } catch (e: ClaudeClient.ClaudeException) {
                if (!strippedOnce && isReasoningRejected(e)) {
                    // The way out the API names for this error: the same request without the reasoning.
                    strippedOnce = true
                    messages = withoutReasoning(messages)
                    continue
                }
                throw e
            }
            rounds++
            if (response.optString("stop_reason") == "max_tokens") {
                throw ClaudeClient.ClaudeException(ClaudeClient.Reason.OTHER, "the answer was cut off")
            }
            val content = response.optJSONArray("content") ?: JSONArray()
            reply = ClaudeClient.textOf(response).ifEmpty { reply }
            val uses = (0 until content.length()).mapNotNull { content.optJSONObject(it) }
                .filter { it.optString("type") == "tool_use" }
            if (uses.isEmpty()) break
            // Unchanged, reasoning included: within one request the tools and the messages before it stay the same.
            messages.put(JSONObject().put("role", "assistant").put("content", content))

            if (model == ClaudeClient.Model.FAST && uses.any { it.optString("name") == ESCALATE }) {
                // The same request again, from the start, on the stronger model. The fast model's turns are dropped.
                model = ClaudeClient.Model.STRONG
                tools = toolsFor(model)
                messages = JSONArray().put(opening(first, shown))
                usedStrong = true
                reply = ""
                calls = ArrayList()
                onRestart()
                continue
            }

            val results = JSONArray()
            for (use in uses) {
                val name = use.optString("name")
                val input = use.optJSONObject("input") ?: JSONObject()
                val (text, isError) = try {
                    handler.call(name, input) to false
                } catch (e: ClaudeClient.ClaudeException) {
                    throw e
                } catch (e: Exception) {
                    "Error: ${e.message ?: e.javaClass.simpleName}" to true
                }
                calls.add("$name ${input.toString().take(MAX_CALL_CHARS)} -> ${text.take(MAX_RESULT_CHARS)}")
                results.put(
                    JSONObject().put("type", "tool_result").put("tool_use_id", use.optString("id"))
                        .put("content", text).put("is_error", isError),
                )
            }
            // All results of one answer go back in one message.
            messages.put(JSONObject().put("role", "user").put("content", results))
        }
        synchronized(this) {
            exchanges.add(Exchange(request, reply, calls, attached.map { it.ref }))
            while (exchanges.size > MAX_EXCHANGES) exchanges.removeAt(0)
            pictures.addAll(attached)
            while (pictures.size > MAX_PICTURES) pictures.removeAt(0)
        }
        return Outcome(reply, usedStrong)
    }

    /**
     * The text every request starts with: the chat so far as plain text, the state, the request.
     * [attached] are the refs of the pictures that come with the request, [shown] those of all
     * pictures in the message, the attached ones included.
     */
    @Synchronized
    internal fun firstMessage(
        request: String,
        state: String,
        attached: List<String> = emptyList(),
        shown: List<String> = attached,
    ): String {
        val out = StringBuilder()
        if (exchanges.isNotEmpty() || looseNotes.isNotEmpty()) {
            out.append("Earlier in this chat, oldest first. These requests are dealt with. They are here so you ")
                .append("know what words like \"it\", \"again\" or \"instead\" refer to. Refs from back then may be out of date.\n")
            for (note in looseNotes) out.append('(').append(note).append(")\n")
            for (e in exchanges) {
                out.append("User: ").append(e.request.take(MAX_TEXT_CHARS))
                if (e.pictures.isNotEmpty()) out.append(" [attached ").append(e.pictures.joinToString(", ")).append(']')
                out.append('\n')
                if (e.reply.isNotBlank()) out.append("You: ").append(e.reply.take(MAX_TEXT_CHARS)).append('\n')
                for (call in e.calls) out.append("(You called ").append(call).append(")\n")
                for (note in e.notes) out.append('(').append(note).append(")\n")
            }
            out.append('\n')
        }
        out.append("Current state of the phone:\n").append(state)
        val earlier = shown.filter { it !in attached }
        if (attached.isNotEmpty()) {
            out.append("\nThe user attached ").append(if (attached.size == 1) "picture " else "pictures ")
                .append(attached.joinToString(", ")).append(" to this request. They are shown above, each after its ref.")
        }
        if (earlier.isNotEmpty()) {
            out.append("\nShown above again from earlier in this chat: ").append(earlier.joinToString(", ")).append('.')
        }
        out.append("\nThe user's request: ").append(request.ifBlank { if (attached.isNotEmpty()) NO_WORDS else request })
        return out.toString()
    }

    /** The first message of a request: its text alone, or each picture after a line with its ref and then the text. */
    internal fun opening(first: String, shown: List<Picture>): JSONObject {
        if (shown.isEmpty()) return ClaudeClient.userText(first)
        val content = JSONArray()
        for (picture in shown) {
            content.put(JSONObject().put("type", "text").put("text", "Picture ${picture.ref}:"))
            content.put(
                JSONObject().put("type", "image").put(
                    "source",
                    JSONObject().put("type", "base64").put("media_type", picture.mediaType).put("data", picture.data),
                ),
            )
        }
        content.put(JSONObject().put("type", "text").put("text", first))
        return JSONObject().put("role", "user").put("content", content)
    }

    companion object {
        const val MAX_ROUNDS = 8
        const val MAX_EXCHANGES = 10
        const val ESCALATE = "use_stronger_model"

        /** At most this many pictures go along with one request: the newest of the chat. */
        const val MAX_PICTURES = 3

        /** What stands for the request when the user sent pictures without words. */
        const val NO_WORDS = "(no words, only the attached pictures)"
        private const val MAX_TEXT_CHARS = 1200
        private const val MAX_CALL_CHARS = 400
        private const val MAX_RESULT_CHARS = 200

        /** True for the API's refusal of reasoning that was made with other tools or messages. */
        fun isReasoningRejected(e: ClaudeClient.ClaudeException): Boolean {
            val message = e.message.orEmpty()
            return e.reason == ClaudeClient.Reason.OTHER && message.contains("thinking", ignoreCase = true) &&
                (message.contains("signature", ignoreCase = true) || message.contains("different conversation", ignoreCase = true))
        }

        /** A copy of the messages without Claude's reasoning. Text, tool calls and their results stay. */
        fun withoutReasoning(messages: JSONArray): JSONArray {
            val out = JSONArray()
            for (i in 0 until messages.length()) {
                val message = messages.optJSONObject(i) ?: continue
                val content = message.optJSONArray("content")
                if (message.optString("role") != "assistant" || content == null) {
                    out.put(message)
                    continue
                }
                val kept = JSONArray()
                for (j in 0 until content.length()) {
                    val block = content.optJSONObject(j) ?: continue
                    val type = block.optString("type")
                    if (type != "thinking" && type != "redacted_thinking") kept.put(block)
                }
                out.put(JSONObject().put("role", "assistant").put("content", kept))
            }
            return out
        }
    }
}
