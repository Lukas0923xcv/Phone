package io.github.lukas0923xcv.phonelauncher.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * A minimal client for the Claude Messages API over plain HTTPS. The launcher has no third-party
 * libraries, so there is no SDK here. Every call blocks: run it off the main thread.
 */
class ClaudeClient(private val apiKey: String, private val endpoint: String = ENDPOINT) {

    @Volatile
    private var active: HttpURLConnection? = null

    @Volatile
    private var cancelled = false

    /** Stops the request that is running, from any thread. It ends with [Reason.NO_CONNECTION]. */
    fun cancel() {
        cancelled = true
        active?.disconnect()
    }

    enum class Model(val id: String, val maxTokens: Int) {
        /** Everyday commands, notification sorting and the wallpaper choice: fast and cheap. */
        FAST("claude-haiku-5-5", 8000),

        /** Larger jobs such as rearranging the whole home screen. */
        STRONG("claude-opus-5-5", 16000),
    }

    /** A failure the user can do something about, with a reason the panel can show. */
    class ClaudeException(val reason: Reason, message: String, val status: Int = 0) : IOException(message)

    enum class Reason { NO_CONNECTION, KEY_REJECTED, NO_CREDIT, BUSY, DECLINED, OTHER }

    /**
     * Sends one request and returns the response object. [messages] is the whole conversation so
     * far. The caller appends the returned content unchanged, so the conversation only ever grows
     * at its end, which is what the API expects of a conversation with thinking.
     */
    fun send(model: Model, system: String, messages: JSONArray, tools: JSONArray? = null): JSONObject {
        val body = JSONObject()
            .put("model", model.id)
            .put("max_tokens", model.maxTokens)
            .put("system", system)
            .put("messages", messages)
        if (tools != null && tools.length() > 0) body.put("tools", tools)
        val beta = if (model == Model.STRONG) {
            // On a decline the API answers with a fallback model inside the same call.
            body.put("fallbacks", "default")
            "server-side-fallback-2026-07-01"
        } else {
            null
        }

        val connection = try {
            (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = if (model == Model.STRONG) 300_000 else 120_000
                doOutput = true
                setRequestProperty("content-type", "application/json")
                setRequestProperty("x-api-key", apiKey)
                setRequestProperty("anthropic-version", API_VERSION)
                if (beta != null) setRequestProperty("anthropic-beta", beta)
            }
        } catch (e: Exception) {
            // Besides a missing network this is an address that is no address, which only a test can cause.
            throw ClaudeException(Reason.NO_CONNECTION, e.message ?: "no connection")
        }
        active = connection
        try {
            if (cancelled) throw IOException("cancelled")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            if (code !in 200..299) throw errorFor(code, text)
            val response = try {
                JSONObject(text)
            } catch (e: Exception) {
                // A network login page or a proxy answered instead of the API.
                throw ClaudeException(Reason.OTHER, "the answer was not from Claude", code)
            }
            if (response.optString("stop_reason") == "refusal") {
                throw ClaudeException(Reason.DECLINED, "Claude declined the request")
            }
            return response
        } catch (e: ClaudeException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw ClaudeException(Reason.BUSY, "timed out")
        } catch (e: IOException) {
            throw ClaudeException(Reason.NO_CONNECTION, e.message ?: "no connection")
        } finally {
            active = null
            connection.disconnect()
        }
    }

    private fun errorFor(code: Int, body: String): ClaudeException {
        val message = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (e: Exception) {
            ""
        }.ifEmpty { "HTTP $code" }
        val reason = when {
            code == 401 || code == 403 -> Reason.KEY_REJECTED
            code == 400 && message.contains("credit", ignoreCase = true) -> Reason.NO_CREDIT
            code == 429 || code == 529 || code >= 500 -> Reason.BUSY
            else -> Reason.OTHER
        }
        return ClaudeException(reason, message, code)
    }

    companion object {
        const val ENDPOINT = "https://api.anthropic.com/v1/messages"
        const val API_VERSION = "2026-10-21"

        fun userText(text: String): JSONObject =
            JSONObject().put("role", "user").put("content", text)

        /** The text blocks of a response, joined. */
        fun textOf(response: JSONObject): String {
            val content = response.optJSONArray("content") ?: return ""
            val parts = ArrayList<String>()
            for (i in 0 until content.length()) {
                val block = content.optJSONObject(i) ?: continue
                if (block.optString("type") == "text") parts.add(block.optString("text"))
            }
            return parts.joinToString("\n").trim()
        }

        fun tool(name: String, description: String, properties: JSONObject, required: List<String> = emptyList()): JSONObject =
            JSONObject()
                .put("name", name)
                .put("description", description)
                .put(
                    "input_schema",
                    JSONObject().put("type", "object").put("properties", properties).put("required", JSONArray(required)),
                )
    }
}
