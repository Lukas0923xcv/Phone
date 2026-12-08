package io.github.lukas0923xcv.phonelauncher.ai

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The client against a web server on this machine that plays the API. */
class ClaudeClientTest {

    private class Seen(val method: String, val path: String, val headers: Map<String, String>, val body: JSONObject)

    private lateinit var server: HttpServer
    private val seen = ArrayList<Seen>()

    /** What the server answers: status and body. */
    private var answer: (Seen) -> Pair<Int, String> = { 200 to okBody("hello") }

    private val endpoint: String get() = "http://127.0.0.1:${server.address.port}/v1/messages"

    private fun okBody(text: String, stop: String = "end_turn") = JSONObject()
        .put("id", "msg_1").put("role", "assistant").put("stop_reason", stop)
        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text))).toString()

    private fun errorBody(type: String, message: String) =
        JSONObject().put("type", "error").put("error", JSONObject().put("type", type).put("message", message)).toString()

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange: HttpExchange ->
            val text = String(exchange.requestBody.readBytes(), Charsets.UTF_8)
            val headers = exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString(",") }
            val request = Seen(exchange.requestMethod, exchange.requestURI.path, headers, JSONObject(text))
            synchronized(seen) { seen.add(request) }
            val (status, body) = answer(request)
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("content-type", "application/json")
            exchange.sendResponseHeaders(status, bytes.size.toLong().coerceAtLeast(1).takeIf { bytes.isNotEmpty() } ?: -1)
            if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
    }

    @After
    fun stop() {
        server.stop(0)
    }

    private fun client(key: String = "sk-test") = ClaudeClient(key, endpoint)

    private fun messages(text: String = "hi") = JSONArray().put(ClaudeClient.userText(text))

    private fun failure(block: () -> Unit): ClaudeClient.ClaudeException {
        try {
            block()
        } catch (e: ClaudeClient.ClaudeException) {
            return e
        }
        fail("expected a ClaudeException")
        throw IllegalStateException()
    }

    // What is sent

    @Test
    fun `the request carries the key, the API version and JSON`() {
        client("sk-secret").send(ClaudeClient.Model.FAST, "sys", messages())
        val request = seen.single()
        assertEquals("POST", request.method)
        assertEquals("/v1/messages", request.path)
        assertEquals("sk-secret", request.headers["x-api-key"])
        assertEquals("2026-10-21", request.headers["anthropic-version"])
        assertEquals("application/json", request.headers["content-type"])
    }

    @Test
    fun `the body names the model, the limit, the system prompt and the messages`() {
        client().send(ClaudeClient.Model.FAST, "You sort things.", messages("sort this"))
        val body = seen.single().body
        assertEquals("claude-haiku-5-5", body.getString("model"))
        assertEquals(8000, body.getInt("max_tokens"))
        assertEquals("You sort things.", body.getString("system"))
        assertEquals("user", body.getJSONArray("messages").getJSONObject(0).getString("role"))
        assertEquals("sort this", body.getJSONArray("messages").getJSONObject(0).getString("content"))
    }

    @Test
    fun `the fast model is sent without extras`() {
        client().send(ClaudeClient.Model.FAST, "s", messages())
        val request = seen.single()
        assertFalse(request.body.has("fallbacks"))
        assertNull(request.headers["anthropic-beta"])
    }

    @Test
    fun `the strong model asks the API for a fallback when it declines`() {
        client().send(ClaudeClient.Model.STRONG, "s", messages())
        val request = seen.single()
        assertEquals("claude-opus-5-5", request.body.getString("model"))
        assertEquals(16000, request.body.getInt("max_tokens"))
        assertEquals("default", request.body.getString("fallbacks"))
        assertEquals("server-side-fallback-2026-07-01", request.headers["anthropic-beta"])
    }

    @Test
    fun `nothing the current API refuses is sent`() {
        client().send(ClaudeClient.Model.STRONG, "s", messages())
        val body = seen.single().body
        // Sampling settings, a thinking budget and a forced tool are all errors on these models.
        for (field in listOf("temperature", "top_p", "top_k", "thinking", "tool_choice", "stream")) {
            assertFalse("unexpected field $field", body.has(field))
        }
    }

    @Test
    fun `tools are sent when there are some`() {
        val tools = JSONArray().put(ClaudeClient.tool("launch_app", "Open an app.", JSONObject()))
        client().send(ClaudeClient.Model.FAST, "s", messages(), tools)
        assertEquals("launch_app", seen.single().body.getJSONArray("tools").getJSONObject(0).getString("name"))
    }

    @Test
    fun `no tools field without tools`() {
        client().send(ClaudeClient.Model.FAST, "s", messages(), JSONArray())
        client().send(ClaudeClient.Model.FAST, "s", messages(), null)
        assertFalse(seen[0].body.has("tools"))
        assertFalse(seen[1].body.has("tools"))
    }

    @Test
    fun `umlauts and other non-ASCII text arrive intact both ways`() {
        answer = { 200 to okBody("Grüezi, schön 🙂") }
        val response = client().send(ClaudeClient.Model.FAST, "s", messages("Öffne «Zürich» bitte"))
        assertEquals("Öffne «Zürich» bitte", seen.single().body.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertEquals("Grüezi, schön 🙂", ClaudeClient.textOf(response))
    }

    // What comes back

    @Test
    fun `a good answer is returned as it is`() {
        answer = { 200 to okBody("All done.") }
        val response = client().send(ClaudeClient.Model.FAST, "s", messages())
        assertEquals("All done.", ClaudeClient.textOf(response))
        assertEquals("end_turn", response.getString("stop_reason"))
    }

    @Test
    fun `a rejected key is reported as such`() {
        answer = { 401 to errorBody("authentication_error", "invalid x-api-key") }
        val e = failure { client().send(ClaudeClient.Model.FAST, "s", messages()) }
        assertEquals(ClaudeClient.Reason.KEY_REJECTED, e.reason)
        assertEquals(401, e.status)
        assertEquals("invalid x-api-key", e.message)
    }

    @Test
    fun `a key without permission is reported as rejected`() {
        answer = { 403 to errorBody("permission_error", "not allowed") }
        assertEquals(ClaudeClient.Reason.KEY_REJECTED, failure { client().send(ClaudeClient.Model.FAST, "s", messages()) }.reason)
    }

    @Test
    fun `an empty account is reported as no credit`() {
        answer = { 400 to errorBody("invalid_request_error", "Your credit balance is too low to access the Anthropic API.") }
        assertEquals(ClaudeClient.Reason.NO_CREDIT, failure { client().send(ClaudeClient.Model.FAST, "s", messages()) }.reason)
    }

    @Test
    fun `another bad request keeps the API's own words`() {
        answer = { 400 to errorBody("invalid_request_error", "messages.1.content.0: Invalid `signature` in `thinking` block.") }
        val e = failure { client().send(ClaudeClient.Model.FAST, "s", messages()) }
        assertEquals(ClaudeClient.Reason.OTHER, e.reason)
        assertEquals(400, e.status)
        assertTrue(e.message!!.contains("signature"))
        assertTrue(Conversation.isReasoningRejected(e))
    }

    @Test
    fun `rate limits and overload count as busy`() {
        for (status in listOf(429, 500, 502, 503, 529)) {
            answer = { status to errorBody("overloaded_error", "Overloaded") }
            val e = failure { client().send(ClaudeClient.Model.FAST, "s", messages()) }
            assertEquals("status $status", ClaudeClient.Reason.BUSY, e.reason)
            assertEquals(status, e.status)
        }
    }

    @Test
    fun `an unknown address at the API is an error with its status`() {
        answer = { 404 to errorBody("not_found_error", "model: claude-x") }
        val e = failure { client().send(ClaudeClient.Model.FAST, "s", messages()) }
        assertEquals(ClaudeClient.Reason.OTHER, e.reason)
        assertEquals("model: claude-x", e.message)
    }

    @Test
    fun `an error without a readable body shows its status`() {
        answer = { 502 to "<html>Bad Gateway</html>" }
        val e = failure { client().send(ClaudeClient.Model.FAST, "s", messages()) }
        assertEquals(ClaudeClient.Reason.BUSY, e.reason)
        assertEquals("HTTP 502", e.message)
    }

    @Test
    fun `an error with an empty body shows its status`() {
        answer = { 400 to "" }
        val e = failure { client().send(ClaudeClient.Model.FAST, "s", messages()) }
        assertEquals("HTTP 400", e.message)
    }

    @Test
    fun `a page that is not from the API is an error`() {
        // What the login page of a hotel network looks like to the app.
        answer = { 200 to "<html>Please log in</html>" }
        val e = failure { client().send(ClaudeClient.Model.FAST, "s", messages()) }
        assertEquals(ClaudeClient.Reason.OTHER, e.reason)
        assertEquals(200, e.status)
    }

    @Test
    fun `a refusal is reported as declined`() {
        answer = { 200 to okBody("", stop = "refusal") }
        assertEquals(ClaudeClient.Reason.DECLINED, failure { client().send(ClaudeClient.Model.FAST, "s", messages()) }.reason)
    }

    @Test
    fun `no server at all is no connection`() {
        val port = server.address.port
        server.stop(0)
        val e = failure { ClaudeClient("k", "http://127.0.0.1:$port/v1/messages").send(ClaudeClient.Model.FAST, "s", messages()) }
        assertEquals(ClaudeClient.Reason.NO_CONNECTION, e.reason)
    }

    @Test
    fun `an address that is none is no connection`() {
        val e = failure { ClaudeClient("k", "not an address").send(ClaudeClient.Model.FAST, "s", messages()) }
        assertEquals(ClaudeClient.Reason.NO_CONNECTION, e.reason)
    }

    @Test
    fun `a running request can be cancelled from another thread`() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        answer = {
            arrived.countDown()
            release.await(10, TimeUnit.SECONDS)
            200 to okBody("too late")
        }
        val client = client()
        var caught: ClaudeClient.ClaudeException? = null
        val thread = Thread {
            try {
                client.send(ClaudeClient.Model.FAST, "s", messages())
            } catch (e: ClaudeClient.ClaudeException) {
                caught = e
            }
        }
        thread.start()
        assertTrue(arrived.await(10, TimeUnit.SECONDS))
        client.cancel()
        thread.join(10_000)
        release.countDown()
        assertFalse(thread.isAlive)
        assertEquals(ClaudeClient.Reason.NO_CONNECTION, caught?.reason)
    }

    @Test
    fun `a cancelled client sends nothing more`() {
        val client = client()
        client.cancel()
        val e = failure { client.send(ClaudeClient.Model.FAST, "s", messages()) }
        assertEquals(ClaudeClient.Reason.NO_CONNECTION, e.reason)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `two requests in a row both work`() {
        val client = client()
        client.send(ClaudeClient.Model.FAST, "s", messages("one"))
        client.send(ClaudeClient.Model.STRONG, "s", messages("two"))
        assertEquals(2, seen.size)
    }

    @Test
    fun `a whole chat runs through the real client`() {
        // The tool loop over HTTP: a tool call, its result, then the answer.
        var round = 0
        answer = { request ->
            round++
            if (round == 1) {
                200 to JSONObject().put("stop_reason", "tool_use").put(
                    "content",
                    JSONArray()
                        .put(JSONObject().put("type", "thinking").put("thinking", "").put("signature", "sig"))
                        .put(JSONObject().put("type", "tool_use").put("id", "toolu_1").put("name", "set_timer").put("input", JSONObject().put("seconds", 90))),
                ).toString()
            } else {
                val last = request.body.getJSONArray("messages").let { it.getJSONObject(it.length() - 1) }
                200 to okBody("Result was: " + last.getJSONArray("content").getJSONObject(0).getString("content"))
            }
        }
        val client = client()
        val chat = Conversation("sys") { JSONArray().put(ClaudeClient.tool("set_timer", "Timer.", JSONObject())) }
        val outcome = chat.ask(
            { model, system, messages, tools -> client.send(model, system, messages, tools) },
            "timer 90 s", "state", { name, input -> "$name for ${input.getInt("seconds")} s queued" },
        )
        assertEquals("Result was: set_timer for 90 s queued", outcome.reply)
        val second = seen[1].body.getJSONArray("messages")
        assertEquals(3, second.length())
        assertEquals("sig", second.getJSONObject(1).getJSONArray("content").getJSONObject(0).getString("signature"))
    }

    // Helpers

    @Test
    fun `the text of a response leaves out reasoning and tool calls`() {
        val response = JSONObject().put(
            "content",
            JSONArray()
                .put(JSONObject().put("type", "thinking").put("thinking", "hidden"))
                .put(JSONObject().put("type", "text").put("text", "First."))
                .put(JSONObject().put("type", "tool_use").put("name", "x"))
                .put(JSONObject().put("type", "text").put("text", "Second.")),
        )
        assertEquals("First.\nSecond.", ClaudeClient.textOf(response))
    }

    @Test
    fun `the text of an empty response is empty`() {
        assertEquals("", ClaudeClient.textOf(JSONObject()))
        assertEquals("", ClaudeClient.textOf(JSONObject().put("content", JSONArray())))
        assertEquals("", ClaudeClient.textOf(JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "  ")))))
    }

    @Test
    fun `a user message is plain text with the user role`() {
        val message = ClaudeClient.userText("hello")
        assertEquals("user", message.getString("role"))
        assertEquals("hello", message.getString("content"))
    }

    @Test
    fun `a tool definition has the shape the API expects`() {
        val tool = ClaudeClient.tool(
            "set_timer", "Start a timer.", JSONObject().put("seconds", JSONObject().put("type", "integer")), listOf("seconds"),
        )
        assertEquals("set_timer", tool.getString("name"))
        assertEquals("Start a timer.", tool.getString("description"))
        val schema = tool.getJSONObject("input_schema")
        assertEquals("object", schema.getString("type"))
        assertEquals("integer", schema.getJSONObject("properties").getJSONObject("seconds").getString("type"))
        assertEquals("seconds", schema.getJSONArray("required").getString(0))
    }

    @Test
    fun `the real address is the Messages API over HTTPS`() {
        assertEquals("https://api.anthropic.com/v1/messages", ClaudeClient.ENDPOINT)
    }

    @Test
    fun `the model names are the current ones without a date`() {
        assertEquals("claude-haiku-5-5", ClaudeClient.Model.FAST.id)
        assertEquals("claude-opus-5-5", ClaudeClient.Model.STRONG.id)
    }
}
