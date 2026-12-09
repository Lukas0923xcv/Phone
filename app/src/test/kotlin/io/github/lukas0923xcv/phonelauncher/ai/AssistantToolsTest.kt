package io.github.lukas0923xcv.phonelauncher.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantToolsTest {

    private fun tools(model: ClaudeClient.Model): List<JSONObject> =
        AssistantTools.forModel(model).let { array -> (0 until array.length()).map { array.getJSONObject(it) } }

    private fun names(model: ClaudeClient.Model) = tools(model).map { it.getString("name") }

    private val fast = ClaudeClient.Model.FAST
    private val strong = ClaudeClient.Model.STRONG

    /** The tools the assistant knows how to carry out. A tool that is offered but not handled would answer "Unknown tool". */
    private val handled = listOf(
        "arrange_home", "launch_app", "open_settings", "set_timer", "set_alarm", "change_launcher_settings",
        "hide_apps", "find_wallpaper", "use_picture_as_wallpaper", "add_notification_rule", "delete_notification_rule", "get_notifications",
        "set_focus_time", "delete_focus_time", "set_auto_sort", "undo_last_change",
    )

    @Test
    fun `the strong model gets exactly the tools the assistant handles`() {
        assertEquals(handled, names(strong))
    }

    @Test
    fun `the fast model gets the same tools plus the hand-over`() {
        assertEquals(handled + Conversation.ESCALATE, names(fast))
    }

    @Test
    fun `the tools the two models share are word for word the same`() {
        val strongTools = tools(strong).map { it.toString() }
        val fastTools = tools(fast).filter { it.getString("name") != Conversation.ESCALATE }.map { it.toString() }
        assertEquals(strongTools, fastTools)
    }

    @Test
    fun `the list is the same on every call`() {
        // The API ties an answer to the tool list it was made with, so the list must not wander.
        assertEquals(AssistantTools.forModel(fast).toString(), AssistantTools.forModel(fast).toString())
        assertEquals(AssistantTools.forModel(strong).toString(), AssistantTools.forModel(strong).toString())
    }

    @Test
    fun `no tool name appears twice`() {
        assertEquals(names(fast).size, names(fast).toSet().size)
    }

    @Test
    fun `every tool has a name the API accepts`() {
        for (name in names(fast)) assertTrue(name, Regex("^[a-zA-Z0-9_-]{1,64}$").matches(name))
    }

    @Test
    fun `every tool says what it does`() {
        for (tool in tools(fast)) assertTrue(tool.getString("name"), tool.getString("description").length >= 10)
    }

    @Test
    fun `every tool has an object schema with properties`() {
        for (tool in tools(fast)) {
            val schema = tool.getJSONObject("input_schema")
            assertEquals(tool.getString("name"), "object", schema.getString("type"))
            assertTrue(tool.getString("name"), schema.has("properties"))
            assertTrue(tool.getString("name"), schema.has("required"))
        }
    }

    @Test
    fun `every required field is a property of its tool`() {
        for (tool in tools(fast)) {
            val schema = tool.getJSONObject("input_schema")
            val properties = schema.getJSONObject("properties")
            val required = schema.getJSONArray("required")
            for (i in 0 until required.length()) {
                assertTrue("${tool.getString("name")}.${required.getString(i)}", properties.has(required.getString(i)))
            }
        }
    }

    @Test
    fun `every property has a type`() {
        fun check(path: String, schema: JSONObject) {
            assertTrue(path, schema.has("type"))
            schema.optJSONObject("properties")?.let { p -> for (key in p.keys()) check("$path.$key", p.getJSONObject(key)) }
            schema.optJSONObject("items")?.let { check("$path[]", it) }
        }
        for (tool in tools(fast)) check(tool.getString("name"), tool.getJSONObject("input_schema"))
    }

    @Test
    fun `every array says what it holds`() {
        fun check(path: String, schema: JSONObject) {
            if (schema.optString("type") == "array") assertTrue(path, schema.has("items"))
            schema.optJSONObject("properties")?.let { p -> for (key in p.keys()) check("$path.$key", p.getJSONObject(key)) }
            schema.optJSONObject("items")?.let { check("$path[]", it) }
        }
        for (tool in tools(fast)) check(tool.getString("name"), tool.getJSONObject("input_schema"))
    }

    private fun property(tool: String, name: String): JSONObject =
        tools(fast).first { it.getString("name") == tool }.getJSONObject("input_schema").getJSONObject("properties").getJSONObject(name)

    private fun enumOf(tool: String, name: String): List<String> =
        property(tool, name).getJSONArray("enum").let { a -> (0 until a.length()).map { a.getString(it) } }

    @Test
    fun `the settings pages offered are the ones that can be opened`() {
        assertEquals(AssistantTools.SETTINGS_PAGES.keys.toList(), enumOf("open_settings", "page"))
    }

    @Test
    fun `every settings page leads to an Android settings action`() {
        for ((page, action) in AssistantTools.SETTINGS_PAGES) {
            assertTrue(page, action.startsWith("android.settings."))
        }
        assertEquals("android.settings.WIFI_SETTINGS", AssistantTools.SETTINGS_PAGES["wifi"])
        assertEquals("android.settings.SETTINGS", AssistantTools.SETTINGS_PAGES["all_settings"])
    }

    @Test
    fun `the common settings pages are there`() {
        for (page in listOf("wifi", "bluetooth", "display", "sound", "battery", "notifications", "all_settings")) {
            assertTrue(page, page in AssistantTools.SETTINGS_PAGES)
        }
    }

    @Test
    fun `a wallpaper can go to the home screen, the lock screen or both`() {
        assertEquals(listOf("home", "lock", "both"), enumOf("find_wallpaper", "target"))
    }

    @Test
    fun `an attached picture can go to the home screen, the lock screen or both`() {
        assertEquals(listOf("home", "lock", "both"), enumOf("use_picture_as_wallpaper", "target"))
        val tool = tools(strong).first { it.getString("name") == "use_picture_as_wallpaper" }
        assertEquals(listOf("picture"), tool.getJSONObject("input_schema").getJSONArray("required").let { a -> (0 until a.length()).map { a.getString(it) } })
        assertTrue(property("use_picture_as_wallpaper", "picture").getString("description").contains("P-ref"))
    }

    @Test
    fun `every tool offered is one the assistant carries out, and no other`() {
        val module = java.io.File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
        val assistant = java.io.File(module, "src/main/kotlin/io/github/lukas0923xcv/phonelauncher/ai/Assistant.kt").readText()
        val handle = assistant.substringAfter("private fun handle(").substringBefore("private fun appEntry(")
        // The branches of the outer when only, which sit twelve spaces in.
        val branches = Regex("""^ {12}"([a-z_]+)" ->""", RegexOption.MULTILINE).findAll(handle).map { it.groupValues[1] }.toList()
        assertEquals(names(strong).sorted(), branches.sorted())
    }

    @Test
    fun `Claude is told how attached pictures arrive and how one becomes the wallpaper`() {
        val system = AssistantTools.SYSTEM
        assertTrue(system.contains("P-ref"))
        assertTrue(system.contains("use_picture_as_wallpaper"))
        assertTrue(system.contains("find_wallpaper is only for searching the gallery"))
    }

    @Test
    fun `a notification rule removes or keeps`() {
        assertEquals(listOf("remove", "keep"), enumOf("add_notification_rule", "action"))
    }

    @Test
    fun `the arrangement takes pages of entries, a dock and removals`() {
        val pages = property("arrange_home", "pages")
        assertEquals("array", pages.getString("type"))
        assertEquals("array", pages.getJSONObject("items").getString("type"))
        val entry = pages.getJSONObject("items").getJSONObject("items").getJSONObject("properties")
        for (field in listOf("ref", "folder", "apps", "x", "y")) assertTrue(field, entry.has(field))
        assertEquals("array", property("arrange_home", "dock").getString("type"))
        assertEquals("string", property("arrange_home", "remove").getJSONObject("items").getString("type"))
    }

    @Test
    fun `the icon colour is offered and explained`() {
        val description = property("change_launcher_settings", "icon_color").getString("description")
        assertTrue(description.contains("wallpaper"))
        assertTrue(description.contains("#RRGGBB"))
        assertTrue(description.contains("original"))
    }

    @Test
    fun `tools without input have an empty schema`() {
        for (name in listOf("get_notifications", "undo_last_change")) {
            val schema = tools(fast).first { it.getString("name") == name }.getJSONObject("input_schema")
            assertEquals(name, 0, schema.getJSONObject("properties").length())
            assertEquals(name, 0, schema.getJSONArray("required").length())
        }
    }

    @Test
    fun `the whole list is valid JSON that survives a round trip`() {
        val text = AssistantTools.forModel(fast).toString()
        assertEquals(text, JSONArray(text).toString())
    }

    @Test
    fun `the instructions name the limits`() {
        val system = AssistantTools.SYSTEM
        assertTrue(system.contains("Apply"))
        assertTrue(system.contains("refs"))
        assertTrue(system.contains("cannot uninstall"))
        assertTrue(system.contains("language"))
        assertFalse(system.contains("\t"))
    }

    @Test
    fun `the instructions hold nothing that changes from call to call`() {
        // A date or a counter in here would change the prompt between requests.
        assertEquals(AssistantTools.SYSTEM, AssistantTools.SYSTEM)
        assertFalse(Regex("""\d{4}-\d{2}-\d{2}""").containsMatchIn(AssistantTools.SYSTEM))
    }
}
