package io.github.lukas0923xcv.phonelauncher.ai

import android.content.Context
import android.content.pm.ApplicationInfo
import java.io.File
import java.net.URI

/**
 * Where requests to Claude go. Always the real API, with one exception for the emulator tests:
 * a debug build reads an address from a file in its private storage and uses it if it points at
 * the machine the emulator runs on. A release build never looks at the file.
 */
object ClaudeEndpoint {

    private const val FILE = "debug-endpoint"

    /** The emulator's name for the computer it runs on, and the device itself. */
    private val TEST_HOSTS = setOf("10.0.2.2", "127.0.0.1", "localhost")

    fun of(context: Context): String {
        val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!debuggable) return ClaudeClient.ENDPOINT
        val text = try {
            File(context.filesDir, FILE).takeIf { it.isFile }?.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
        return choose(debuggable, text)
    }

    /** The decision itself, without Android, so tests can check that a release build cannot be redirected. */
    fun choose(debuggable: Boolean, fileText: String?): String {
        if (!debuggable) return ClaudeClient.ENDPOINT
        val candidate = fileText?.trim().orEmpty()
        if (candidate.isEmpty() || candidate.length > 200) return ClaudeClient.ENDPOINT
        val uri = try {
            URI(candidate)
        } catch (e: Exception) {
            return ClaudeClient.ENDPOINT
        }
        // An API key typed into a debug build must not be sent to any other machine.
        if (uri.scheme != "http" || uri.host !in TEST_HOSTS || uri.userInfo != null) return ClaudeClient.ENDPOINT
        return candidate
    }
}
