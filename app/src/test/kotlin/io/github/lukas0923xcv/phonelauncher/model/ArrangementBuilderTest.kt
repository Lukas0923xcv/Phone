package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrangementBuilderTest {

    private fun app(name: String) = AppItem("com.$name", "com.$name.Main", 0, name)

    private fun labels(layout: HomeLayout): Set<String> = layout.allItemsDeep().mapNotNull {
        when (it) {
            is AppItem -> it.label
            is FolderItem -> "folder:${it.title}"
            else -> null
        }
    }.toSet()

    @Test
    fun `a folder is made from the named apps and the rest keeps a place`() {
        val layout = HomeLayout(5, 6, 5)
        val a = app("a")
        val b = app("b")
        val c = app("c")
        layout.place(a, Container.DESKTOP, 0, 0, 0)
        layout.place(b, Container.DESKTOP, 0, 1, 0)
        layout.place(c, Container.DESKTOP, 0, 2, 0)
        val refs = mapOf<String, HomeItem>("i1" to a, "i2" to b, "i3" to c)
        val spec = ArrangementSpec(
            pages = listOf(listOf(ArrangementSpec.Entry(folderName = "Games", apps = listOf("i1", "i2"), x = 0, y = 0))),
            dock = emptyList(),
        )
        val result = ArrangementBuilder.apply(layout, spec) { refs[it] }
        assertTrue(result.unknownRefs.isEmpty())
        val folder = layout.items.filterIsInstance<FolderItem>().single()
        assertEquals("Games", folder.title)
        assertEquals(listOf(a, b), folder.children)
        // c was not mentioned and must not disappear.
        assertTrue(layout.items.any { it === c })
    }

    @Test
    fun `only refs in remove leave the home screen`() {
        val layout = HomeLayout(5, 6, 5)
        val a = app("a")
        val b = app("b")
        layout.place(a, Container.DESKTOP, 0, 0, 0)
        layout.place(b, Container.DOCK, 0, 0, 0)
        val refs = mapOf<String, HomeItem>("i1" to a, "i2" to b)
        val spec = ArrangementSpec(pages = emptyList(), dock = emptyList(), remove = setOf("i1"))
        ArrangementBuilder.apply(layout, spec) { refs[it] }
        assertEquals(setOf("b"), labels(layout))
    }

    @Test
    fun `widgets stay where they are`() {
        val layout = HomeLayout(5, 6, 5)
        val widget = WidgetItem(7, "com.w", "com.w.P", 0).apply { spanX = 4; spanY = 2 }
        layout.place(widget, Container.DESKTOP, 0, 0, 0)
        val a = app("a")
        layout.place(a, Container.DESKTOP, 0, 0, 3)
        val refs = mapOf<String, HomeItem>("i1" to a)
        // Claude asks for a cell the widget covers. The app moves to a free cell instead.
        val spec = ArrangementSpec(pages = listOf(listOf(ArrangementSpec.Entry(ref = "i1", x = 1, y = 1))), dock = emptyList())
        ArrangementBuilder.apply(layout, spec) { refs[it] }
        assertEquals(0, widget.x)
        assertEquals(0, widget.y)
        assertFalse(a.y in 0..1 && a.x in 0..3)
    }

    @Test
    fun `unknown refs are reported and change nothing else`() {
        val layout = HomeLayout(5, 6, 5)
        val a = app("a")
        layout.place(a, Container.DESKTOP, 0, 0, 0)
        val spec = ArrangementSpec(pages = listOf(listOf(ArrangementSpec.Entry(ref = "i99"))), dock = emptyList())
        val result = ArrangementBuilder.apply(layout, spec) { if (it == "i1") a else null }
        assertEquals(listOf("i99"), result.unknownRefs)
        assertTrue(layout.items.any { it === a })
    }

    @Test
    fun `a folder left with one app becomes that app`() {
        val layout = HomeLayout(5, 6, 5)
        val a = app("a")
        val b = app("b")
        layout.place(a, Container.DESKTOP, 0, 0, 0)
        layout.place(b, Container.DESKTOP, 0, 1, 0)
        val folder = layout.createFolder(a, b, "Old")!!
        val refs = mapOf<String, HomeItem>("i1" to a, "i2" to b, "i3" to folder)
        // b goes to the dock, which leaves the folder with a alone.
        val spec = ArrangementSpec(pages = emptyList(), dock = listOf(ArrangementSpec.Entry(ref = "i2", x = 0)))
        ArrangementBuilder.apply(layout, spec) { refs[it] }
        assertTrue(layout.items.none { it is FolderItem })
        assertTrue(layout.items.any { it === a && it.container == Container.DESKTOP })
        assertTrue(layout.items.any { it === b && it.container == Container.DOCK })
    }
}
