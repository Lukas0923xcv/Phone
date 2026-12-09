package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.IdentityHashMap
import kotlin.random.Random

/**
 * Arrangements nobody would write by hand: thousands of made-up home screens, each with a made-up
 * answer from Claude that names items twice, names things that do not exist, asks for cells
 * outside the grid and empties folders. Whatever comes in, the rules of the home screen hold
 * afterwards, and nothing is lost that the answer did not ask to remove.
 */
class ArrangementInvariantTest {

    private class World(
        val layout: HomeLayout,
        /** Every name Claude could use, to the item it stands for. Two names can stand for one item. */
        val refs: Map<String, HomeItem>,
        /** Apps and shortcuts that were on the home screen, in folders or not. */
        val leaves: List<HomeItem>,
        /** The folder each of those was in. */
        val parent: Map<HomeItem, FolderItem>,
        val widgets: Map<WidgetItem, List<Int>>,
    )

    private fun world(random: Random): World {
        val layout = HomeLayout(random.nextInt(3, 8), random.nextInt(4, 10), random.nextInt(3, 8))
        val leaves = ArrayList<HomeItem>()
        val parent = IdentityHashMap<HomeItem, FolderItem>()
        var count = 0
        fun leaf(): HomeItem {
            count++
            val item = if (random.nextInt(5) == 0) {
                ShortcutItem("com.s$count", "id$count", 0, "s$count")
            } else {
                AppItem("com.a$count", "com.a$count.Main", 0, "a$count")
            }
            leaves.add(item)
            return item
        }

        repeat(random.nextInt(0, 3)) { index ->
            val widget = WidgetItem(100 + index, "com.w", "com.w.P$index", 0)
            widget.spanX = random.nextInt(1, layout.columns + 1)
            widget.spanY = random.nextInt(1, 4)
            val page = random.nextInt(0, 3)
            layout.ensurePageCount(page + 1)
            val cell = layout.findFreeCell(Container.DESKTOP, page, widget.spanX, widget.spanY, 0, 0)
            if (cell != null) layout.place(widget, Container.DESKTOP, page, cell.x, cell.y)
        }
        repeat(random.nextInt(0, 30)) { index ->
            val item: HomeItem = if (random.nextInt(4) == 0) {
                FolderItem("F$index").also { folder ->
                    repeat(random.nextInt(2, 6)) {
                        val child = leaf()
                        child.id = layout.newId()
                        folder.children.add(child)
                        parent[child] = folder
                    }
                }
            } else {
                leaf()
            }
            val slot = if (random.nextInt(5) == 0) layout.firstFreeDockSlot() else null
            if (slot == null || !layout.place(item, Container.DOCK, 0, slot, 0)) {
                layout.placeAnywhere(item, random.nextInt(0, layout.pageCount))
            }
        }

        val refs = LinkedHashMap<String, HomeItem>()
        layout.allItemsDeep().forEachIndexed { index, item -> refs["i${index + 1}"] = item }
        // Apps that are not on the home screen yet.
        repeat(random.nextInt(0, 6)) { refs["a${it + 1}"] = AppItem("com.new$it", "com.new$it.Main", 0, "new$it") }
        // A second name for something that is already there, as the list of installed apps gives one.
        val present = refs.values.filterIsInstance<AppItem>().filter { it.id != 0L }
        if (present.isNotEmpty()) repeat(random.nextInt(0, 4)) { refs["b${it + 1}"] = present[random.nextInt(present.size)] }

        val widgets = IdentityHashMap<WidgetItem, List<Int>>()
        for (widget in layout.items.filterIsInstance<WidgetItem>()) widgets[widget] = placeOf(widget)
        return World(layout, refs, leaves, parent, widgets)
    }

    private fun placeOf(item: HomeItem) = listOf(item.container.ordinal, item.page, item.x, item.y, item.spanX, item.spanY)

    private fun spec(random: Random, world: World): ArrangementSpec {
        val names = world.refs.keys.toList() + listOf("x1", "x2", "")
        fun name() = names[random.nextInt(names.size)]
        fun names() = List(random.nextInt(0, 6)) { name() }
        fun coordinate(size: Int): Int? = when (random.nextInt(5)) {
            0 -> null
            1 -> random.nextInt(-3, size + 4)
            else -> random.nextInt(0, size)
        }
        fun entry(columns: Int, rows: Int): ArrangementSpec.Entry {
            val x = coordinate(columns)
            val y = coordinate(rows)
            return when (random.nextInt(8)) {
                0 -> ArrangementSpec.Entry(folderName = "New ${random.nextInt(50)}", apps = names(), x = x, y = y)
                1 -> ArrangementSpec.Entry(ref = name(), folderName = "Renamed", apps = names(), x = x, y = y)
                2 -> ArrangementSpec.Entry(ref = name(), folderName = "  ", apps = null, x = x, y = y)
                3 -> ArrangementSpec.Entry(x = x, y = y)
                else -> ArrangementSpec.Entry(ref = name(), x = x, y = y)
            }
        }
        val layout = world.layout
        val pageCount = if (random.nextInt(20) == 0) HomeLayout.MAX_PAGES + 3 else random.nextInt(0, 4)
        val pages = List(pageCount) { List(random.nextInt(0, 14)) { entry(layout.columns, layout.rows) } }
        val dock = List(random.nextInt(0, 7)) { entry(layout.dockSlots, 1) }
        val remove = List(random.nextInt(0, 4)) { name() }.toSet()
        return ArrangementSpec(pages, dock, remove)
    }

    /** Checks the home screen and returns everything on it, with where it is. */
    private fun checkRules(layout: HomeLayout, seed: Any): IdentityHashMap<HomeItem, String> {
        val where = LayoutRules.check(layout, "seed $seed")
        if (layout.pageCount > 1) {
            assertTrue("seed $seed: an empty page at the end", layout.itemsOn(Container.DESKTOP, layout.pageCount - 1).isNotEmpty())
        }
        return where
    }

    /** The home screen and the answer in words, for the message of a failed run. */
    private fun describe(world: World, spec: ArrangementSpec): String {
        val names = IdentityHashMap<HomeItem, String>()
        for ((name, item) in world.refs) names[item] = (names[item]?.plus("=") ?: "") + name
        fun name(item: HomeItem) = names[item] ?: "?"
        val screen = world.layout.items.joinToString("; ") { item ->
            val place = if (item.container == Container.DOCK) "dock ${item.x}" else "p${item.page} ${item.x},${item.y}"
            when (item) {
                is FolderItem -> "${name(item)} folder[${item.children.joinToString(",") { name(it) }}] $place"
                is WidgetItem -> "widget ${item.spanX}x${item.spanY} $place"
                else -> "${name(item)} $place"
            }
        }
        fun entry(e: ArrangementSpec.Entry) = "(ref=${e.ref} folder=${e.folderName} apps=${e.apps} at ${e.x},${e.y})"
        return "\nhome screen ${world.layout.columns}x${world.layout.rows}, dock ${world.layout.dockSlots}: $screen" +
            "\npages: ${spec.pages.map { page -> page.map(::entry) }}\ndock: ${spec.dock.map(::entry)}\nremove: ${spec.remove}"
    }

    private fun run(seed: Int) {
        val random = Random(seed)
        val world = world(random)
        checkRules(world.layout, "$seed, before the answer")
        val spec = spec(random, world)
        val told = describe(world, spec)
        try {
            check(seed, world, spec)
        } catch (e: AssertionError) {
            throw AssertionError(e.message + told, e)
        }
    }

    private fun check(seed: Int, world: World, spec: ArrangementSpec) {
        val result = ArrangementBuilder.apply(world.layout, spec) { world.refs[it] }
        val where = checkRules(world.layout, seed)

        val removed = IdentityHashMap<HomeItem, Boolean>()
        for (name in spec.remove) world.refs[name]?.let { removed[it] = true }

        for (leaf in world.leaves) {
            if (where.containsKey(leaf)) continue
            val folder = world.parent[leaf]
            val asked = removed.containsKey(leaf) || (folder != null && removed.containsKey(folder))
            if (!asked) fail("seed $seed: ${(leaf as? AppItem)?.label ?: (leaf as ShortcutItem).label} is gone and nobody asked for that")
        }
        for (item in removed.keys) {
            if (item is WidgetItem) continue
            assertFalse("seed $seed: something that was to be removed is still there", where.containsKey(item))
        }
        for ((widget, place) in world.widgets) {
            assertTrue("seed $seed: a widget is gone", where.containsKey(widget))
            assertEquals("seed $seed: a widget moved", place, placeOf(widget))
        }
        for (name in result.unknownRefs) {
            assertFalse("seed $seed: '$name' is reported as unknown but exists", world.refs.containsKey(name))
        }
        assertEquals("seed $seed: a name is reported twice", result.unknownRefs.size, result.unknownRefs.toSet().size)
    }

    @Test
    fun `whatever Claude answers, the rules of the home screen hold and nothing is lost`() {
        for (seed in 1..3000) run(seed)
    }

    @Test
    fun `an answer that changes nothing leaves every item in its cell`() {
        for (seed in 1..300) {
            val world = world(Random(seed))
            val before = IdentityHashMap<HomeItem, List<Int>>()
            for (item in world.layout.items) before[item] = placeOf(item)
            val pages = world.layout.pageCount
            ArrangementBuilder.apply(world.layout, ArrangementSpec(emptyList(), emptyList())) { world.refs[it] }
            checkRules(world.layout, seed)
            assertEquals("seed $seed", before.size, world.layout.items.size)
            for (item in world.layout.items) assertEquals("seed $seed", before[item], placeOf(item))
            assertEquals("seed $seed", pages, world.layout.pageCount)
        }
    }

    @Test
    fun `the same answer twice changes nothing the second time`() {
        for (seed in 1..300) {
            val random = Random(seed)
            val world = world(random)
            // Only plain entries with a place of their own: those say where things go, so a second run has nothing to move.
            val names = world.refs.keys.toList()
            if (names.isEmpty()) continue
            val picked = names.shuffled(random).take(random.nextInt(0, 6))
            val spec = ArrangementSpec(listOf(picked.map { ArrangementSpec.Entry(ref = it) }), emptyList())
            ArrangementBuilder.apply(world.layout, spec) { world.refs[it] }
            val first = world.layout.allItemsDeep().associateWith { placeOf(it) }
            ArrangementBuilder.apply(world.layout, spec) { world.refs[it] }
            checkRules(world.layout, seed)
            val second = world.layout.allItemsDeep().associateWith { placeOf(it) }
            assertEquals("seed $seed", first.keys, second.keys)
        }
    }

    private fun freeCells(layout: HomeLayout, page: Int): Int {
        var free = 0
        for (y in 0 until layout.rows) for (x in 0 until layout.columns) {
            if (layout.isRegionFree(Container.DESKTOP, page, x, y, 1, 1)) free++
        }
        return free
    }

    private fun occupant(layout: HomeLayout, place: List<Int>): HomeItem? = layout.items.firstOrNull {
        it.container.ordinal == place[0] && it.page == place[1] &&
            place[2] >= it.x && place[2] < it.x + it.spanX && place[3] >= it.y && place[3] < it.y + it.spanY
    }

    @Test
    fun `new apps without a cell move nothing while their page has room`() {
        var tried = 0
        for (seed in 1..1500) {
            val random = Random(seed)
            val world = world(random)
            val layout = world.layout
            val fresh = world.refs.filter { (name, item) -> name.startsWith("a") && item.id == 0L }.keys.toList()
            val page = random.nextInt(0, layout.pageCount)
            val count = minOf(fresh.size, freeCells(layout, page))
            if (count == 0) continue
            tried++
            val before = IdentityHashMap<HomeItem, List<Int>>()
            for (item in layout.items) before[item] = placeOf(item)
            val pages = layout.pageCount
            val spec = ArrangementSpec(
                List(page) { emptyList<ArrangementSpec.Entry>() } + listOf(fresh.take(count).map { ArrangementSpec.Entry(ref = it) }),
                emptyList(),
            )
            ArrangementBuilder.apply(layout, spec) { world.refs[it] }
            checkRules(layout, seed)
            for ((item, place) in before) assertEquals("seed $seed: something that was there moved", place, placeOf(item))
            for (name in fresh.take(count)) {
                val item = world.refs.getValue(name)
                assertTrue("seed $seed: $name is not on the home screen", layout.items.any { it === item })
                assertEquals("seed $seed: $name is not on its page", listOf(Container.DESKTOP.ordinal, page), placeOf(item).take(2))
            }
            assertEquals("seed $seed", pages, layout.pageCount)
        }
        assertTrue("only $tried home screens had room and new apps", tried > 300)
    }

    @Test
    fun `a new app without a slot moves nothing while the dock has room`() {
        var tried = 0
        for (seed in 1..1500) {
            val world = world(Random(seed))
            val layout = world.layout
            val fresh = world.refs.filter { (name, item) -> name.startsWith("a") && item.id == 0L }.keys.toList()
            val room = (0 until layout.dockSlots).count { layout.isRegionFree(Container.DOCK, 0, it, 0, 1, 1) }
            val count = minOf(fresh.size, room)
            if (count == 0) continue
            tried++
            val before = IdentityHashMap<HomeItem, List<Int>>()
            for (item in layout.items) before[item] = placeOf(item)
            ArrangementBuilder.apply(layout, ArrangementSpec(emptyList(), fresh.take(count).map { ArrangementSpec.Entry(ref = it) })) {
                world.refs[it]
            }
            checkRules(layout, seed)
            for ((item, place) in before) assertEquals("seed $seed: something that was there moved", place, placeOf(item))
            for (name in fresh.take(count)) {
                assertEquals("seed $seed: $name is not in the dock", Container.DOCK, world.refs.getValue(name).container)
            }
        }
        assertTrue("only $tried home screens had room in the dock and new apps", tried > 300)
    }

    @Test
    fun `what the answer does not mention moves only when the answer gave its cell away`() {
        var moved = 0
        for (seed in 1..3000) {
            val random = Random(seed)
            val world = world(random)
            val layout = world.layout
            val spec = spec(random, world)
            val told = describe(world, spec)
            // An item counts as mentioned when any name in the answer stands for it or for something inside it.
            val mentioned = IdentityHashMap<HomeItem, Boolean>()
            fun mention(name: String?) {
                val item = world.refs[name ?: return] ?: return
                mentioned[item] = true
                world.parent[item]?.let { mentioned[it] = true }
            }
            spec.remove.forEach(::mention)
            for (entry in spec.dock + spec.pages.flatten()) {
                mention(entry.ref)
                entry.apps?.forEach(::mention)
            }
            val before = IdentityHashMap<HomeItem, List<Int>>()
            for (item in layout.items) if (item !is WidgetItem && !mentioned.containsKey(item)) before[item] = placeOf(item)
            ArrangementBuilder.apply(layout, spec) { world.refs[it] }
            for ((item, place) in before) {
                if (placeOf(item) == place) continue
                moved++
                val there = occupant(layout, place)
                assertTrue("seed $seed: an item nobody mentioned left a cell that is now empty$told", there != null)
                assertFalse("seed $seed: an item nobody mentioned was pushed away by another one nobody mentioned$told", before.containsKey(there))
            }
        }
        assertTrue("only $moved items had their cell given away", moved > 100)
    }

    @Test
    fun `plain entries move an item nobody mentions only from a cell they name or off a page without room`() {
        var moved = 0
        var named = 0
        for (seed in 1..3000) {
            val random = Random(seed)
            val world = world(random)
            val layout = world.layout
            // Top-level apps and shortcuts and apps from outside, with cells in and out of the grid or none.
            val names = world.refs.filter { (_, item) -> item !is FolderItem && item !is WidgetItem && !world.parent.containsKey(item) }.keys.toList()
            if (names.isEmpty()) continue
            fun coordinate(size: Int): Int? = when (random.nextInt(4)) {
                0 -> null
                1 -> random.nextInt(-2, size + 3)
                else -> random.nextInt(0, size)
            }
            fun entries(count: Int, columns: Int, rows: Int) = List(random.nextInt(0, count)) {
                ArrangementSpec.Entry(ref = names[random.nextInt(names.size)], x = coordinate(columns), y = coordinate(rows))
            }
            val spec = ArrangementSpec(
                List(random.nextInt(0, layout.pageCount + 1)) { entries(8, layout.columns, layout.rows) },
                entries(4, layout.dockSlots, 1),
            )
            val told = describe(world, spec)
            val mentioned = IdentityHashMap<HomeItem, Boolean>()
            for (entry in spec.dock + spec.pages.flatten()) world.refs[entry.ref]?.let { mentioned[it] = true }
            val before = IdentityHashMap<HomeItem, List<Int>>()
            for (item in layout.items) if (item !is WidgetItem && !mentioned.containsKey(item)) before[item] = placeOf(item)
            ArrangementBuilder.apply(layout, spec) { world.refs[it] }
            checkRules(layout, seed)
            for ((item, place) in before) {
                if (placeOf(item) == place) continue
                moved++
                val inDock = place[0] == Container.DOCK.ordinal
                val byName = if (inDock) {
                    spec.dock.any { it.x == place[2] }
                } else {
                    spec.pages.getOrNull(place[1]).orEmpty().any { it.x == place[2] && it.y == place[3] }
                }
                if (byName) {
                    named++
                    continue
                }
                val room = if (inDock) {
                    (0 until layout.dockSlots).count { layout.isRegionFree(Container.DOCK, 0, it, 0, 1, 1) }
                } else {
                    freeCells(layout, place[1])
                }
                assertEquals("seed $seed: an item nobody mentioned lost a cell nobody named, with room left$told", 0, room)
            }
        }
        assertTrue("only $moved items moved, $named of them from a cell that was named", moved > 200 && named > 100 && moved > named)
    }

    @Test
    fun `plain entries without a cell land where they landed the first time`() {
        for (seed in 1..600) {
            val random = Random(seed)
            val world = world(random)
            val names = world.refs.keys.toList()
            if (names.isEmpty()) continue
            val picked = names.shuffled(random).take(random.nextInt(0, 6))
            // With room on the page nothing has to give way, so the second run finds the same cells.
            if (freeCells(world.layout, 0) < picked.size + 6) continue
            val spec = ArrangementSpec(listOf(picked.map { ArrangementSpec.Entry(ref = it) }), emptyList())
            ArrangementBuilder.apply(world.layout, spec) { world.refs[it] }
            val first = world.layout.allItemsDeep().associateWith { placeOf(it) }
            ArrangementBuilder.apply(world.layout, spec) { world.refs[it] }
            val second = world.layout.allItemsDeep().associateWith { placeOf(it) }
            for ((item, place) in first) assertEquals("seed $seed", place, second[item])
        }
    }
}
