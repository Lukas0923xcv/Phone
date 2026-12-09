package io.github.lukas0923xcv.phonelauncher.ai

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * A stand-in for the Claude API in unit tests. It answers from a script, records every request,
 * and it checks the reasoning in a request the way the real API does: each thinking block is tied
 * to the model, the tool list and the messages it was made with. A request that sends one back
 * under other tools or after other messages is refused with the API's own error.
 */
class FakeClaude : Conversation.Transport {

    class Request(val model: ClaudeClient.Model, val system: String, val messages: JSONArray, val tools: JSONArray) {
        val toolNames: List<String> get() = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
        fun message(index: Int): JSONObject = messages.getJSONObject(index)
        /** The text of the first message, without the pictures and the lines that name them. */
        val firstText: String get() = textOf(message(0))

        /** The pictures in the first message, in order: the ref line before each, and the picture itself. */
        val firstPictures: List<Pair<String, JSONObject>> get() {
            val content = message(0).optJSONArray("content") ?: return emptyList()
            val out = ArrayList<Pair<String, JSONObject>>()
            for (i in 0 until content.length()) {
                val block = content.getJSONObject(i)
                if (block.getString("type") != "image") continue
                val label = if (i > 0) content.getJSONObject(i - 1).optString("text") else ""
                out += label to block
            }
            return out
        }

        private fun textOf(message: JSONObject): String {
            val content = message.opt("content")
            if (content is String) return content
            val blocks = content as? JSONArray ?: return ""
            val texts = (0 until blocks.length()).map { blocks.getJSONObject(it) }.filter { it.getString("type") == "text" }
            // The last text block holds the message; the ones before name the pictures.
            return texts.lastOrNull()?.getString("text").orEmpty()
        }
        val lastMessage: JSONObject get() = message(messages.length() - 1)
    }

    val requests = ArrayList<Request>()

    /** Each entry answers one request. A script that runs out answers with plain text. */
    private val script = ArrayDeque<(Request) -> JSONObject>()

    /** Checks the reasoning in every request, as the API does. */
    var checkBinding = true

    fun then(answer: (Request) -> JSONObject): FakeClaude {
        script.addLast(answer)
        return this
    }

    fun thenText(text: String) = then { reply(it, text(text)) }

    fun thenTool(name: String, input: JSONObject = JSONObject(), id: String = "toolu_${script.size}") =
        then { reply(it, toolUse(id, name, input), stop = "tool_use") }

    fun thenFail(reason: ClaudeClient.Reason, message: String, status: Int = 400) =
        then { throw ClaudeClient.ClaudeException(reason, message, status) }

    override fun send(model: ClaudeClient.Model, system: String, messages: JSONArray, tools: JSONArray): JSONObject {
        // A copy: the caller goes on appending to its array.
        val request = Request(model, system, JSONArray(messages.toString()), JSONArray(tools.toString()))
        requests.add(request)
        if (checkBinding) verify(request)
        val answer = script.removeFirstOrNull() ?: { reply(it, text("ok")) }
        return answer(request)
    }

    /** A response with a thinking block in front, signed for this request. */
    fun reply(request: Request, vararg blocks: JSONObject, stop: String = "end_turn"): JSONObject {
        val content = JSONArray()
        content.put(
            JSONObject().put("type", "thinking").put("thinking", "")
                .put("signature", signature(request.model, request.tools, request.messages, request.messages.length())),
        )
        blocks.forEach { content.put(it) }
        return JSONObject().put("role", "assistant").put("content", content).put("stop_reason", stop)
    }

    private fun verify(request: Request) {
        for (i in 0 until request.messages.length()) {
            val message = request.messages.getJSONObject(i)
            val content = message.opt("content") as? JSONArray ?: continue
            if (message.optString("role") != "assistant") continue
            for (j in 0 until content.length()) {
                val block = content.getJSONObject(j)
                if (block.optString("type") != "thinking") continue
                if (block.optString("signature") != signature(request.model, request.tools, request.messages, i)) {
                    throw ClaudeClient.ClaudeException(
                        ClaudeClient.Reason.OTHER,
                        "messages.$i.content.$j: Invalid `signature` in `thinking` block. The block is bound to a " +
                            "different conversation. Remove the block, or set " +
                            "`thinking.block_binding.prefix_mismatch_behavior` to \"drop_block\".",
                        400,
                    )
                }
            }
        }
    }

    companion object {
        fun text(text: String): JSONObject = JSONObject().put("type", "text").put("text", text)

        fun toolUse(id: String, name: String, input: JSONObject = JSONObject()): JSONObject =
            JSONObject().put("type", "tool_use").put("id", id).put("name", name).put("input", input)

        /** The model, the tool names in order of name, and the first [count] messages without their reasoning. */
        fun signature(model: ClaudeClient.Model, tools: JSONArray, messages: JSONArray, count: Int): String {
            val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }.sorted()
            val prefix = StringBuilder(model.id).append('|').append(names.joinToString(",")).append('|')
            for (i in 0 until count) {
                val message = messages.getJSONObject(i)
                prefix.append(message.optString("role")).append(':')
                when (val content = message.opt("content")) {
                    is JSONArray -> for (j in 0 until content.length()) {
                        val block = content.getJSONObject(j)
                        if (block.optString("type") != "thinking") prefix.append(block.toString())
                    }
                    else -> prefix.append(content.toString())
                }
                prefix.append('\n')
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(prefix.toString().toByteArray())
            return digest.joinToString("") { "%02x".format(it) }.take(24)
        }
    }
}
