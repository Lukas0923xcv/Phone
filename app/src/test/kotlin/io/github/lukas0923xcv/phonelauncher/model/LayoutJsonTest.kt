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

    private fun positions(layout: HomeLayout): Map<String, Placement> =
        layout.items.associate { (it as AppItem).packageName to Placement(it.page, it.x, it.y) }

    /** Twelve full pages of a 4 x 6 grid, and one app on each of the cells given for the pages after them. */
    private fun fullHomeScreen(vararg later: Placement): HomeLayout {
        val layout = HomeLayout(4, 6, 4)
        for (i in 0 until HomeLayout.MAX_PAGES * 24) layout.placeAnywhere(AppItem("full$i", "c", 0, "full$i"))
        // Filling the pages in order makes them exist. The fillers come out again afterwards.
        val fillers = ArrayList<HomeItem>()
        val highest = later.maxOf { it.page }
        for (page in HomeLayout.MAX_PAGES..highest) {
            for (cell in 0 until 24) fillers.add(AppItem("filler", "c", 0, "").also { layout.placeAnywhere(it) })
        }
        for (filler in fillers) layout.remove(filler)
        later.forEachIndexed { index, spot ->
            assertTrue(layout.place(AppItem("later$index", "c", 0, "later$index"), Container.DESKTOP, spot.page, spot.x, spot.y))
        }
        return layout
    }

    @Test
    fun `icons on a thirteenth page come back where they were`() {
        val original = fullHomeScreen(Placement(12, 2, 0), Placement(12, 1, 3), Placement(13, 3, 5))
        assertEquals(14, original.pageCount)
        val restored = LayoutJson.decode(LayoutJson.encode(original))
        assertEquals(14, restored.pageCount)
        assertEquals(positions(original), positions(restored))
    }

    @Test
    fun `an empty page past the twelfth closes up when the file is read`() {
        val original = fullHomeScreen(Placement(12, 2, 0), Placement(14, 1, 1))
        assertEquals(15, original.pageCount)
        val restored = LayoutJson.decode(LayoutJson.encode(original))
        assertEquals(14, restored.pageCount)
        assertEquals(Placement(12, 2, 0), positions(restored)["later0"])
        assertEquals(Placement(13, 1, 1), positions(restored)["later1"])
    }

    @Test
    fun `a file cannot ask for millions of pages`() {
        val text = """
            {"version":1,"columns":4,"rows":6,"dockSlots":4,"pages":2000000000,"items":[
              {"id":1,"type":"app","container":"desktop","page":1999999999,"x":1,"y":2,"package":"far","class":"c","user":0,"label":"Far"},
              {"id":2,"type":"app","container":"desktop","page":0,"x":0,"y":0,"package":"near","class":"c","user":0,"label":"Near"}
            ]}
        """.trimIndent()
        val layout = LayoutJson.decode(text)
        assertEquals(HomeLayout.MAX_PAGES + 1, layout.pageCount)
        assertEquals(Placement(HomeLayout.MAX_PAGES, 1, 2), positions(layout)["far"])
    }

    @Test
    fun `a page the file does not have opens no pages`() {
        val text = """
            {"version":1,"columns":4,"rows":6,"dockSlots":4,"pages":1,"items":[
              {"id":1,"type":"app","container":"desktop","page":99,"x":0,"y":0,"package":"a","class":"c","user":0,"label":"A"},
              {"id":2,"type":"app","container":"desktop","page":7,"x":-1,"y":0,"package":"b","class":"c","user":0,"label":"B"}
            ]}
        """.trimIndent()
        val layout = LayoutJson.decode(text)
        assertEquals(1, layout.pageCount)
        assertEquals(2, layout.items.size)
    }

    @Test
    fun `repeated and missing ids are replaced by new ones`() {
        val text = """
            {"version":1,"columns":4,"rows":6,"dockSlots":4,"pages":1,"items":[
              {"type":"app","container":"desktop","page":0,"x":0,"y":0,"package":"none","class":"c"},
              {"id":1,"type":"app","container":"desktop","page":0,"x":1,"y":0,"package":"one","class":"c"},
              {"id":1,"type":"app","container":"desktop","page":0,"x":2,"y":0,"package":"again","class":"c"},
              {"id":7,"type":"folder","container":"desktop","page":0,"x":3,"y":0,"title":"F","children":[
                {"type":"app","package":"child1","class":"c"},
                {"id":7,"type":"app","package":"child2","class":"c"}
              ]}
            ]}
        """.trimIndent()
        val layout = LayoutJson.decode(text)
        val ids = layout.allItemsDeep().map { it.id }
        assertEquals(6, ids.size)
        assertEquals("ids are unique", ids.size, ids.toSet().size)
        assertTrue("no id is left at zero", ids.none { it == 0L })
        assertEquals("the first holder of an id keeps it", 1L, layout.items.first { (it as? AppItem)?.packageName == "one" }.id)
        assertEquals(7L, layout.items.first { it is FolderItem }.id)
        assertTrue(layout.newId() !in ids)
    }

    @Test
    fun `the largest possible id does not make new ids wrap around`() {
        val text = """
            {"version":1,"columns":4,"rows":6,"dockSlots":4,"pages":1,"items":[
              {"id":9223372036854775807,"type":"app","container":"desktop","page":0,"x":0,"y":0,"package":"a","class":"c"},
              {"type":"app","container":"desktop","page":0,"x":1,"y":0,"package":"b","class":"c"}
            ]}
        """.trimIndent()
        val layout = LayoutJson.decode(text)
        val ids = layout.items.map { it.id }
        assertEquals(2, ids.toSet().size)
        assertTrue(layout.newId() > 0)
    }

    private fun manyApps(count: Int): String {
        val text = StringBuilder("""{"columns":4,"rows":6,"dockSlots":4,"pages":1,"items":[""")
        for (i in 0 until count) {
            if (i > 0) text.append(',')
            text.append("""{"type":"app","package":"p$i","class":"c"}""")
        }
        return text.append("]}").toString()
    }

    // The time limit guards the search for a free cell: before it skipped full pages, this took a minute.
    @Test(timeout = 30_000)
    fun `the most entries a file may hold are all placed`() {
        val layout = LayoutJson.decode(manyApps(LayoutJson.MAX_ENTRIES))
        assertEquals(LayoutJson.MAX_ENTRIES, layout.items.size)
        val cells = layout.items.map { Triple(it.page, it.x, it.y) }
        assertEquals("no two items share a cell", cells.size, cells.toSet().size)
    }

    @Test
    fun `more entries than any home screen holds are rejected`() {
        try {
            LayoutJson.decode(manyApps(LayoutJson.MAX_ENTRIES + 1))
            fail("accepted a file with too many entries")
        } catch (expected: JSONException) {
            // The caller keeps its current layout.
        }
        val folder = StringBuilder("""{"columns":4,"rows":6,"dockSlots":4,"items":[{"type":"folder","x":0,"y":0,"children":[""")
        for (i in 0..LayoutJson.MAX_ENTRIES) {
            if (i > 0) folder.append(',')
            folder.append("""{"type":"app","package":"p$i","class":"c"}""")
        }
        try {
            LayoutJson.decode(folder.append("]}]}").toString())
            fail("accepted a folder with too many entries")
        } catch (expected: JSONException) {
            // Folder contents count as well.
        }
    }

    @Test
    fun `a widget in the dock and a cell number beyond all bounds end up on a page`() {
        val text = """
            {"version":1,"columns":4,"rows":6,"dockSlots":4,"pages":1,"items":[
              {"id":1,"type":"widget","container":"dock","page":0,"x":0,"y":0,"spanX":1,"spanY":1,
               "appWidgetId":5,"providerPackage":"w","providerClass":"w.P","user":0},
              {"id":2,"type":"app","container":"desktop","page":0,"x":2147483647,"y":0,"package":"a","class":"c"},
              {"id":3,"type":"app","container":"desktop","page":0,"x":0,"y":2147483647,"package":"b","class":"c"}
            ]}
        """.trimIndent()
        val layout = LayoutJson.decode(text)
        assertEquals(3, layout.items.size)
        for (item in layout.items) {
            assertEquals(Container.DESKTOP, item.container)
            assertTrue(item.x in 0 until layout.columns)
            assertTrue(item.y in 0 until layout.rows)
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
