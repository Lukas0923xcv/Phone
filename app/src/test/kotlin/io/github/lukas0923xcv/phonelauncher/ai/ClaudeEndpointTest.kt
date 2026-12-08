package io.github.lukas0923xcv.phonelauncher.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class ClaudeEndpointTest {

    private val real = ClaudeClient.ENDPOINT
    private val fake = "http://10.0.2.2:8765/v1/messages"

    @Test
    fun `the real address is Anthropic's API over HTTPS`() {
        assertEquals("https://api.anthropic.com/v1/messages", real)
    }

    @Test
    fun `a release build never uses another address`() {
        for (text in listOf(null, "", fake, "http://127.0.0.1:1/x", "https://evil.example/v1/messages")) {
            assertEquals("$text", real, ClaudeEndpoint.choose(debuggable = false, fileText = text))
        }
    }

    @Test
    fun `a debug build without the file uses the real address`() {
        assertEquals(real, ClaudeEndpoint.choose(true, null))
        assertEquals(real, ClaudeEndpoint.choose(true, ""))
        assertEquals(real, ClaudeEndpoint.choose(true, "  \n"))
    }

    @Test
    fun `a debug build can be pointed at the machine the emulator runs on`() {
        assertEquals(fake, ClaudeEndpoint.choose(true, fake))
        assertEquals(fake, ClaudeEndpoint.choose(true, "$fake\n"))
        assertEquals("http://127.0.0.1:9/v1/messages", ClaudeEndpoint.choose(true, "http://127.0.0.1:9/v1/messages"))
        assertEquals("http://localhost:9/v1/messages", ClaudeEndpoint.choose(true, "http://localhost:9/v1/messages"))
    }

    @Test
    fun `a debug build cannot be pointed anywhere else`() {
        val others = listOf(
            "http://evil.example/v1/messages",
            "https://evil.example/v1/messages",
            "http://10.0.2.3:8765/v1/messages",
            "http://192.168.1.10:8765/v1/messages",
            "http://10.0.2.2.evil.example/v1/messages",
            "http://evil.example/10.0.2.2",
            "http://10.0.2.2@evil.example/v1/messages",
            "http://user:pass@10.0.2.2:8765/v1/messages",
            "https://10.0.2.2:8765/v1/messages",
            "ftp://10.0.2.2/x",
            "file:///sdcard/x",
            "10.0.2.2:8765",
            "not an address",
            "http://",
            "http://10.0.2.2:8765/" + "a".repeat(300),
        )
        for (text in others) assertEquals(text, real, ClaudeEndpoint.choose(true, text))
    }
}
