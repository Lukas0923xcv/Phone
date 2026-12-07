package io.github.lukas0923xcv.phonelauncher.model

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LayoutJsonTest {

    private fun sample(): HomeLayout {
        val layout = HomeLayout(5, 6, 5)
        layout.place(AppItem("com.a", "com.a.Main", 0, "Alpha"), Container.DESKTOP, 0, 0, 0)
        layout.place(AppItem("com.b", "com.b.Main", 10, "Beta"), Container.DOCK, 0, 2, 0)
        layout.place(ShortcutItem("com.c", "bookmark-1", 0, "Gamma"), Container.DESKTOP, 1, 3, 4)
        val widget = WidgetItem(42, "com.w", "com.w.Provider", 0).apply { spanX = 4; spanY = 2 }
        layout.place(widget, Container.DESKTOP, 1, 0, 0)
        val first = AppItem("com.d", "com.d.Main", 0, "Delta")
        val second = AppItem("com.e", "com.e.Main", 0, "Epsilon")
        layout.place(first, Container.DESKTOP, 0, 1, 1)
        layout.place(second, Container.DESKTOP, 0, 2, 1)
        layout.createFolder(first, second, "Tools")
        return layout
    }

    private fun describe(layout: HomeLayout): List<String> = layout.items.map { describe(it, true) }.sorted()

    private fun describe(item: HomeItem, withPosition: Boolean): String {
        val position = if (withPosition) "${item.container}:${item.page}:${item.x},${item.y}:${item.spanX}x${item.spanY} " else ""
        return position + when (item) {
            is AppItem -> "app ${item.packageName}/${item.className}#${item.userSerial} '${item.label}'"
            is ShortcutItem -> "shortcut ${item.packageName}/${item.shortcutId}#${item.userSerial} '${item.label}'"
            is WidgetItem -> "widget ${item.appWidgetId} ${item.providerPackage}/${item.providerClass}#${item.userSerial}"
            is FolderItem -> "folder '${item.title}' " + item.children.joinToString(" | ") { describe(it, false) }
        }
    }

    @Test
    fun `a layout survives being written and read back`() {
        val original = sample()
        val restored = LayoutJson.decode(LayoutJson.encode(original))
        assertEquals(5, restored.columns)
        assertEquals(6, restored.rows)
        assertEquals(5, restored.dockSlots)
        assertEquals(original.pageCount, restored.pageCount)
        assertEquals(describe(original), describe(restored))
    }

    @Test
    fun `ids from the file are not handed out again`() {
        val restored = LayoutJson.decode(LayoutJson.encode(sample()))
        val used = restored.allItemsDeep().map { it.id }
        assertEquals("ids are unique", used.size, used.toSet().size)
        assertTrue(restored.newId() > used.max())
    }

    @Test
    fun `two entries on the same cell both survive`() {
        val text = """
            {"version":1,"columns":4,"rows":6,"dockSlots":4,"pages":1,"items":[
              {"id":1,"type":"app","container":"desktop","page":0,"x":0,"y":0,"package":"a","class":"a.M","user":0,"label":"A"},
              {"id":2,"type":"app","container":"desktop","page":0,"x":0,"y":0,"package":"b","class":"b.M","user":0,"label":"B"}
            ]}
        """.trimIndent()
        val layout = LayoutJson.decode(text)
        assertEquals(2, layout.items.size)
        assertEquals(setOf("a", "b"), layout.items.map { (it as AppItem).packageName }.toSet())
    }

    @Test
    fun `entries outside the grid are moved inside`() {
        val text = """
            {"version":1,"columns":4,"rows":6,"dockSlots":4,"pages":1,"items":[
              {"id":1,"type":"app","container":"desktop","page":0,"x":9,"y":9,"package":"a","class":"a.M","user":0,"label":"A"},
              {"id":2,"type":"app","container":"dock","page":0,"x":7,"y":0,"package":"b","class":"b.M","user":0,"label":"B"},
              {"id":3,"type":"app","container":"desktop","page":99,"x":0,"y":0,"package":"c","class":"c.M","user":0,"label":"C"}
            ]}
        """.trimIndent()
        val layout = LayoutJson.decode(text)
        assertEquals(3, layout.items.size)
        for (item in layout.items) {
            assertTrue(item.x in 0 until layout.columnsOf(item.container))
            assertTrue(item.y in 0 until layout.rowsOf(item.container))
            assertTrue(item.page in 0 until layout.pageCount)
        }
    }

    @Test
    fun `unknown and broken entries are skipped without losing the rest`() {
        val text = """
            {"version":1,"columns":4,"rows":6,"dockSlots":4,"pages":1,"items":[
              {"id":1,"type":"hologram","container":"desktop","page":0,"x":0,"y":0},
              {"id":2,"type":"app","container":"desktop","page":0,"x":1,"y":0,"class":"missing.package"},
              "not an object",
              {"id":4,"type":"folder","container":"desktop","page":0,"x":2,"y":0,"title":"Empty","children":[]},
              {"id":5,"type":"app","container":"desktop","page":0,"x":3,"y":0,"package":"ok","class":"ok.M","user":0,"label":"OK"}
            ]}
        """.trimIndent()
        val layout = LayoutJson.decode(text)
        assertEquals(1, layout.items.size)
        assertEquals("ok", (layout.items[0] as AppItem).packageName)
    }

    @Test
    fun `a folder with a single app is read as that app`() {
        val text = """
            {"version":1,"columns":4,"rows":6,"dockSlots":4,"pages":1,"items":[
              {"id":1,"type":"folder","container":"desktop","page":0,"x":2,"y":3,"title":"One","children":[
                {"id":2,"type":"app","package":"a","class":"a.M","user":0,"label":"A"}
              ]}
            ]}
        """.trimIndent()
        val layout = LayoutJson.decode(text)
        val only = layout.items.single() as AppItem
        assertEquals("a", only.packageName)
        assertEquals(2, only.x)
        assertEquals(3, only.y)
    }

    @Test
    fun `text that is no layout at all is rejected`() {
        for (text in listOf("", "hello", "[1,2,3]", "{\"some\":\"json\"}", "{\"items\":[]}")) {
            try {
                LayoutJson.decode(text)
                fail("accepted: $text")
            } catch (expected: JSONException) {
                // Rejected, so the caller keeps its current layout.
            }
        }
    }

    @Test
    fun `a grid size outside the limits is clamped`() {
        val layout = LayoutJson.decode("""{"columns":40,"rows":1,"dockSlots":0,"items":[]}""")
        assertEquals(HomeLayout.MAX_COLUMNS, layout.columns)
        assertEquals(HomeLayout.MIN_ROWS, layout.rows)
        assertEquals(HomeLayout.MIN_DOCK, layout.dockSlots)
    }
}
