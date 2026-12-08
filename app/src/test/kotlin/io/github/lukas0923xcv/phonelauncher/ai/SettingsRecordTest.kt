package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import io.github.lukas0923xcv.phonelauncher.settings.LauncherSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Undo puts back, and what a change of settings touches. */
class SettingsRecordTest {

    private class Settings : LauncherSettings {
        override var iconSizeDp = 52
        override var showLabels = true
        override var iconPack: String? = null
        override var iconTint: String? = null
        override var hiddenApps: Set<String> = emptySet()
        override var swipeDownNotifications = true
        override var keyboardOnDrawerOpen = false
        override var autoSort = false

        fun all() = listOf(iconSizeDp, showLabels, iconPack, iconTint, hiddenApps, swipeDownNotifications, keyboardOnDrawerOpen, autoSort)
    }

    private class Lists {
        var rules: List<NotificationRule> = emptyList()
        var focus: List<FocusTime> = emptyList()
    }

    private fun rule(id: Long, pkg: String = "com.shop") = NotificationRule(id, NotificationRule.Action.REMOVE, pkg, "Shop", note = "n$id")
    private fun focus(id: Long, name: String = "School") = FocusTime(id, name, 480, 720, setOf(1, 2, 3), setOf("com.game"))

    private fun restore(json: JSONObject, settings: Settings, lists: Lists = Lists()) =
        SettingsRecord.restore(json, settings, { lists.rules = it }, { lists.focus = it })

    // The snapshot

    @Test
    fun `the snapshot holds every setting`() {
        val settings = Settings().apply {
            iconSizeDp = 60
            showLabels = false
            iconPack = "com.pack"
            iconTint = "#112233"
            hiddenApps = setOf("com.a/com.a.Main#0")
            swipeDownNotifications = false
            keyboardOnDrawerOpen = true
            autoSort = true
        }
        val json = SettingsRecord.snapshot(settings, listOf(rule(1)), listOf(focus(2)))
        assertEquals(60, json.getInt("iconSize"))
        assertFalse(json.getBoolean("labels"))
        assertEquals("com.pack", json.getString("iconPack"))
        assertEquals("#112233", json.getString("iconTint"))
        assertEquals("com.a/com.a.Main#0", json.getJSONArray("hidden").getString(0))
        assertFalse(json.getBoolean("swipeDown"))
        assertTrue(json.getBoolean("keyboard"))
        assertTrue(json.getBoolean("autoSort"))
        assertEquals(1, json.getJSONArray("rules").length())
        assertEquals(1, json.getJSONArray("focus").length())
    }

    @Test
    fun `no icon pack and no icon colour are written as empty texts`() {
        val json = SettingsRecord.snapshot(Settings(), emptyList(), emptyList())
        assertEquals("", json.getString("iconPack"))
        assertEquals("", json.getString("iconTint"))
    }

    @Test
    fun `the snapshot survives being written to a file and read again`() {
        val settings = Settings().apply { iconTint = "wallpaper"; hiddenApps = setOf("a#0", "b#0") }
        val text = SettingsRecord.snapshot(settings, listOf(rule(1), rule(2)), listOf(focus(3))).toString()
        val back = Settings().apply { iconTint = "#000000"; hiddenApps = setOf("z#0"); iconSizeDp = 40 }
        val lists = Lists()
        restore(JSONObject(text), back, lists)
        assertEquals(settings.all(), back.all())
        assertEquals(listOf(1L, 2L), lists.rules.map { it.id })
        assertEquals(listOf(3L), lists.focus.map { it.id })
    }

    // Undo

    @Test
    fun `undo puts every setting back`() {
        val settings = Settings()
        val lists = Lists().apply { rules = listOf(rule(1)); focus = listOf(focus(2)) }
        val before = SettingsRecord.snapshot(settings, lists.rules, lists.focus)
        val was = settings.all()

        settings.iconSizeDp = 68
        settings.showLabels = false
        settings.iconPack = "com.pack"
        settings.iconTint = "wallpaper"
        settings.hiddenApps = setOf("x#0")
        settings.swipeDownNotifications = false
        settings.keyboardOnDrawerOpen = true
        settings.autoSort = true
        lists.rules = emptyList()
        lists.focus = listOf(focus(2), focus(9))

        restore(before, settings, lists)
        assertEquals(was, settings.all())
        assertEquals(listOf(1L), lists.rules.map { it.id })
        assertEquals(listOf(2L), lists.focus.map { it.id })
    }

    @Test
    fun `undo takes an icon pack and an icon colour away again`() {
        val settings = Settings()
        val before = SettingsRecord.snapshot(settings, emptyList(), emptyList())
        settings.iconPack = "com.pack"
        settings.iconTint = "#FF0000"
        restore(before, settings)
        assertNull(settings.iconPack)
        assertNull(settings.iconTint)
    }

    @Test
    fun `undo shows an app again that the change had hidden`() {
        val settings = Settings().apply { hiddenApps = setOf("old#0") }
        val before = SettingsRecord.snapshot(settings, emptyList(), emptyList())
        settings.hiddenApps = SettingsRecord.hidden(settings.hiddenApps, listOf("new#0"), hide = true)
        assertEquals(setOf("old#0", "new#0"), settings.hiddenApps)
        restore(before, settings)
        assertEquals(setOf("old#0"), settings.hiddenApps)
    }

    @Test
    fun `undo of a change that hid the first app leaves none hidden`() {
        val settings = Settings()
        val before = SettingsRecord.snapshot(settings, emptyList(), emptyList())
        settings.hiddenApps = setOf("new#0")
        restore(before, settings)
        assertTrue(settings.hiddenApps.isEmpty())
    }

    @Test
    fun `undo removes a rule and a focus time the change had made`() {
        val lists = Lists()
        val settings = Settings()
        val before = SettingsRecord.snapshot(settings, lists.rules, lists.focus)
        lists.rules = listOf(rule(5))
        lists.focus = listOf(focus(6))
        restore(before, settings, lists)
        assertTrue(lists.rules.isEmpty())
        assertTrue(lists.focus.isEmpty())
    }

    @Test
    fun `an entry of an older version leaves alone what it does not name`() {
        val settings = Settings().apply {
            iconSizeDp = 64
            iconTint = "#ABCDEF"
            autoSort = true
            hiddenApps = setOf("kept#0")
        }
        val lists = Lists().apply { rules = listOf(rule(1)); focus = listOf(focus(2)) }
        restore(JSONObject().put("labels", false), settings, lists)
        assertFalse(settings.showLabels)
        assertEquals(64, settings.iconSizeDp)
        assertEquals("#ABCDEF", settings.iconTint)
        assertTrue(settings.autoSort)
        assertEquals(setOf("kept#0"), settings.hiddenApps)
        assertEquals(1, lists.rules.size)
        assertEquals(1, lists.focus.size)
    }

    @Test
    fun `an empty entry changes nothing`() {
        val settings = Settings().apply { iconSizeDp = 44; iconPack = "com.pack" }
        val was = settings.all()
        val lists = Lists().apply { rules = listOf(rule(1)) }
        restore(JSONObject(), settings, lists)
        assertEquals(was, settings.all())
        assertEquals(1, lists.rules.size)
    }

    @Test
    fun `broken rules in an entry are dropped and the rest is kept`() {
        val json = JSONObject("""{"rules":[{"id":1,"action":"REMOVE","package":"com.a"},{"id":2,"action":"EXPLODE"},7]}""")
        val lists = Lists()
        restore(json, Settings(), lists)
        assertEquals(listOf(1L), lists.rules.map { it.id })
    }

    @Test
    fun `many changes are undone one by one, newest first`() {
        val random = java.util.Random(12)
        val settings = Settings()
        val lists = Lists()
        val history = ArrayList<Pair<JSONObject, List<Any?>>>()
        repeat(60) { round ->
            history += SettingsRecord.snapshot(settings, lists.rules, lists.focus) to (settings.all() + listOf(lists.rules.map { it.id }, lists.focus.map { it.id }))
            when (random.nextInt(8)) {
                0 -> settings.iconSizeDp = 40 + random.nextInt(29)
                1 -> settings.showLabels = !settings.showLabels
                2 -> settings.iconPack = if (random.nextBoolean()) "com.pack${random.nextInt(3)}" else null
                3 -> settings.iconTint = listOf(null, "wallpaper", "#102030")[random.nextInt(3)]
                4 -> settings.hiddenApps = SettingsRecord.hidden(settings.hiddenApps, listOf("app${random.nextInt(6)}#0"), random.nextBoolean())
                5 -> settings.autoSort = !settings.autoSort
                6 -> lists.rules = lists.rules + rule(round.toLong() + 100)
                else -> lists.focus = SettingsRecord.withFocus(lists.focus, focus(round.toLong() + 200), null)
            }
        }
        for ((before, was) in history.reversed()) {
            restore(JSONObject(before.toString()), settings, lists)
            assertEquals(was, settings.all() + listOf(lists.rules.map { it.id }, lists.focus.map { it.id }))
        }
    }

    // A change of settings

    private fun layout() = HomeLayout(4, 6, 4)

    @Test
    fun `a change touches only the settings it names`() {
        val settings = Settings()
        val was = settings.all()
        SettingsRecord.apply(PlannedAction.ChangeSettings(showLabels = false), layout(), settings)
        assertFalse(settings.showLabels)
        assertEquals(was.drop(2), settings.all().drop(2))
        assertEquals(52, settings.iconSizeDp)
    }

    @Test
    fun `a change of every setting sets every one`() {
        val settings = Settings()
        val layout = layout()
        val change = PlannedAction.ChangeSettings(
            columns = 5, rows = 7, dockSlots = 5, iconSize = 60, showLabels = false, iconPack = "com.pack",
            iconPackLabel = "Pack", iconTint = "#445566", swipeDown = false, keyboard = true,
        )
        SettingsRecord.apply(change, layout, settings)
        assertEquals(listOf(5, 7, 5), listOf(layout.columns, layout.rows, layout.dockSlots))
        assertEquals(60, settings.iconSizeDp)
        assertFalse(settings.showLabels)
        assertEquals("com.pack", settings.iconPack)
        assertEquals("#445566", settings.iconTint)
        assertFalse(settings.swipeDownNotifications)
        assertTrue(settings.keyboardOnDrawerOpen)
    }

    @Test
    fun `an empty text takes the icon pack or the icon colour away`() {
        val settings = Settings().apply { iconPack = "com.pack"; iconTint = "wallpaper" }
        SettingsRecord.apply(PlannedAction.ChangeSettings(iconPack = "", iconTint = ""), layout(), settings)
        assertNull(settings.iconPack)
        assertNull(settings.iconTint)
    }

    @Test
    fun `a change of the columns alone keeps rows and dock`() {
        val layout = layout()
        SettingsRecord.apply(PlannedAction.ChangeSettings(columns = 6), layout, Settings())
        assertEquals(listOf(6, 6, 4), listOf(layout.columns, layout.rows, layout.dockSlots))
    }

    @Test
    fun `a smaller grid keeps every icon`() {
        val layout = HomeLayout(5, 7, 5)
        val items = (0 until 20).map { index ->
            AppItem("com.app$index", "com.app$index.Main", 0, "App $index").also {
                it.id = layout.newId()
                assertTrue(layout.place(it, Container.DESKTOP, 0, index % 5, index / 5))
            }
        }
        SettingsRecord.apply(PlannedAction.ChangeSettings(columns = 3, rows = 4), layout, Settings())
        assertEquals(items.map { it.id }.toSet(), layout.allItemsDeep().map { it.id }.toSet())
        for (item in layout.items) {
            assertTrue(item.x in 0 until 3)
            assertTrue(item.y in 0 until 4)
        }
    }

    @Test
    fun `a change that names no grid size leaves the arrangement alone`() {
        val layout = layout()
        val item = AppItem("com.a", "com.a.Main", 0, "A").also { it.id = layout.newId() }
        layout.ensurePageCount(3)
        assertTrue(layout.place(item, Container.DESKTOP, 2, 1, 1))
        SettingsRecord.apply(PlannedAction.ChangeSettings(iconSize = 48), layout, Settings())
        assertEquals(2, item.page)
        assertEquals(3, layout.pageCount)
    }

    // Hidden apps and focus times

    @Test
    fun `hiding adds and showing removes`() {
        assertEquals(setOf("a", "b", "c"), SettingsRecord.hidden(setOf("a"), listOf("b", "c"), hide = true))
        assertEquals(setOf("a"), SettingsRecord.hidden(setOf("a", "b", "c"), listOf("b", "c"), hide = false))
    }

    @Test
    fun `hiding what is hidden and showing what is shown change nothing`() {
        assertEquals(setOf("a"), SettingsRecord.hidden(setOf("a"), listOf("a", "a"), hide = true))
        assertEquals(setOf("a"), SettingsRecord.hidden(setOf("a"), listOf("zzz"), hide = false))
        assertEquals(emptySet<String>(), SettingsRecord.hidden(emptySet(), emptyList(), hide = false))
    }

    @Test
    fun `a new focus time joins the others`() {
        val list = SettingsRecord.withFocus(listOf(focus(1)), focus(2, "Night"), null)
        assertEquals(listOf(1L, 2L), list.map { it.id })
    }

    @Test
    fun `a focus time that replaces one takes its place`() {
        val list = SettingsRecord.withFocus(listOf(focus(1), focus(2)), focus(1, "School, longer"), 1)
        assertEquals(listOf(2L, 1L), list.map { it.id })
        assertEquals("School, longer", list.last().name)
    }

    @Test
    fun `a focus time with an id that exists never appears twice`() {
        val list = SettingsRecord.withFocus(listOf(focus(1), focus(2)), focus(2, "Again"), null)
        assertEquals(listOf(1L, 2L), list.map { it.id })
        assertEquals("Again", list.last().name)
    }

    @Test
    fun `replacing a focus time that is gone simply adds the new one`() {
        val list = SettingsRecord.withFocus(listOf(focus(1)), focus(5), 99)
        assertEquals(listOf(1L, 5L), list.map { it.id })
    }
}
