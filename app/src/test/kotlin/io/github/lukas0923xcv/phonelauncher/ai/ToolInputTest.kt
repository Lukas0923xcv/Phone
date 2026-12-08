package io.github.lukas0923xcv.phonelauncher.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Claude puts into a tool call is read like any text from outside. */
class ToolInputTest {

    private fun json(text: String) = JSONObject(text)

    // Texts

    @Test
    fun `a text is read as it is`() {
        assertEquals("Tea", ToolInput.text(json("""{"label":"Tea"}"""), "label"))
    }

    @Test
    fun `a missing text is none`() {
        assertNull(ToolInput.text(json("{}"), "label"))
    }

    @Test
    fun `a blank text is none`() {
        assertNull(ToolInput.text(json("""{"label":""}"""), "label"))
        assertNull(ToolInput.text(json("""{"label":"   "}"""), "label"))
        assertNull(ToolInput.text(json("""{"label":"\n\t"}"""), "label"))
    }

    @Test
    fun `an explicit null is no text, and not the word null`() {
        assertNull(ToolInput.text(json("""{"album":null}"""), "album"))
        assertNull(ToolInput.text(JSONObject().put("album", JSONObject.NULL), "album"))
    }

    @Test
    fun `a number where a text belongs is read as its digits`() {
        assertEquals("17", ToolInput.text(json("""{"rule":17}"""), "rule"))
    }

    @Test
    fun `a list, an object or a yes where a text belongs is no text`() {
        assertNull(ToolInput.text(json("""{"label":["a"]}"""), "label"))
        assertNull(ToolInput.text(json("""{"label":{"a":1}}"""), "label"))
        assertNull(ToolInput.text(json("""{"label":true}"""), "label"))
    }

    @Test
    fun `a text keeps its spaces, line breaks and signs`() {
        val text = "  Grüsse \"aus\"\nZürich 😀 "
        assertEquals(text, ToolInput.text(JSONObject().put("note", text), "note"))
    }

    // Lists of texts

    @Test
    fun `a list of refs is read in order`() {
        assertEquals(listOf("a1", "i7", "a3"), ToolInput.strings(JSONArray("""["a1","i7","a3"]""")))
    }

    @Test
    fun `no list is an empty list`() {
        assertTrue(ToolInput.strings(null).isEmpty())
        assertTrue(ToolInput.strings(JSONArray()).isEmpty())
    }

    @Test
    fun `blank entries, nulls, lists and objects in a list of refs are left out`() {
        assertEquals(listOf("a1", "a2"), ToolInput.strings(JSONArray("""["a1","",null,"  ",["x"],{"ref":"y"},true,"a2"]""")))
    }

    @Test
    fun `a number in a list of refs is read as its digits`() {
        assertEquals(listOf("3", "a1"), ToolInput.strings(JSONArray("""[3,"a1"]""")))
    }

    @Test
    fun `a ref that appears twice in a list stays twice`() {
        assertEquals(listOf("a1", "a1"), ToolInput.strings(JSONArray("""["a1","a1"]""")))
    }

    // Whole numbers

    @Test
    fun `a whole number is read`() {
        assertEquals(5, ToolInput.int(json("""{"columns":5}"""), "columns"))
        assertEquals(0, ToolInput.int(json("""{"x":0}"""), "x"))
        assertEquals(-3, ToolInput.int(json("""{"x":-3}"""), "x"))
    }

    @Test
    fun `a missing number or an explicit null is none`() {
        assertNull(ToolInput.int(json("{}"), "columns"))
        assertNull(ToolInput.int(json("""{"columns":null}"""), "columns"))
    }

    @Test
    fun `a number that came as text is read`() {
        assertEquals(5, ToolInput.int(json("""{"columns":"5"}"""), "columns"))
        assertEquals(5, ToolInput.int(json("""{"columns":" 5 "}"""), "columns"))
        assertEquals(5, ToolInput.int(json("""{"columns":"5.0"}"""), "columns"))
    }

    @Test
    fun `a number with decimals loses them`() {
        assertEquals(4, ToolInput.int(json("""{"columns":4.9}"""), "columns"))
        assertEquals(-4, ToolInput.int(json("""{"x":-4.9}"""), "x"))
    }

    @Test
    fun `words where a number belongs are no number, and not zero`() {
        assertNull(ToolInput.int(json("""{"columns":"five"}"""), "columns"))
        assertNull(ToolInput.int(json("""{"columns":""}"""), "columns"))
        assertNull(ToolInput.int(json("""{"columns":"5 columns"}"""), "columns"))
    }

    @Test
    fun `a yes, a list or an object where a number belongs is no number`() {
        assertNull(ToolInput.int(json("""{"columns":true}"""), "columns"))
        assertNull(ToolInput.int(json("""{"columns":[5]}"""), "columns"))
        assertNull(ToolInput.int(json("""{"columns":{"n":5}}"""), "columns"))
    }

    @Test
    fun `a number too large for the phone is no number`() {
        assertNull(ToolInput.int(json("""{"seconds":99999999999}"""), "seconds"))
        assertNull(ToolInput.int(json("""{"seconds":-99999999999}"""), "seconds"))
        assertNull(ToolInput.int(json("""{"seconds":1e30}"""), "seconds"))
        assertNull(ToolInput.int(json("""{"seconds":"1e30"}"""), "seconds"))
        assertNull(ToolInput.int(json("""{"seconds":"NaN"}"""), "seconds"))
        assertNull(ToolInput.int(json("""{"seconds":"Infinity"}"""), "seconds"))
    }

    @Test
    fun `the largest and the smallest whole number are read`() {
        assertEquals(Int.MAX_VALUE, ToolInput.int(json("""{"n":2147483647}"""), "n"))
        assertEquals(Int.MIN_VALUE, ToolInput.int(json("""{"n":-2147483648}"""), "n"))
    }

    // Yes and no

    @Test
    fun `a yes or no is read`() {
        assertEquals(true, ToolInput.bool(json("""{"on":true}"""), "on"))
        assertEquals(false, ToolInput.bool(json("""{"on":false}"""), "on"))
    }

    @Test
    fun `a missing yes or no, or an explicit null, is none`() {
        assertNull(ToolInput.bool(json("{}"), "on"))
        assertNull(ToolInput.bool(json("""{"on":null}"""), "on"))
    }

    @Test
    fun `a yes or no that came as a word is read`() {
        for (word in listOf("true", "TRUE", " True ", "on", "yes")) {
            assertEquals(word, true, ToolInput.bool(JSONObject().put("on", word), "on"))
        }
        for (word in listOf("false", "FALSE", " False ", "off", "no")) {
            assertEquals(word, false, ToolInput.bool(JSONObject().put("on", word), "on"))
        }
    }

    @Test
    fun `a muddled value is neither yes nor no, so nothing gets switched off by it`() {
        assertNull(ToolInput.bool(json("""{"on":"maybe"}"""), "on"))
        assertNull(ToolInput.bool(json("""{"on":""}"""), "on"))
        assertNull(ToolInput.bool(json("""{"on":1}"""), "on"))
        assertNull(ToolInput.bool(json("""{"on":0}"""), "on"))
        assertNull(ToolInput.bool(json("""{"on":[true]}"""), "on"))
        assertNull(ToolInput.bool(json("""{"on":{"value":true}}"""), "on"))
    }

    // Entries of an arrangement

    @Test
    fun `a bare ref is an entry`() {
        val entry = ToolInput.entries(JSONArray("""["i5"]""")).single()
        assertEquals("i5", entry.ref)
        assertNull(entry.folderName)
        assertNull(entry.apps)
        assertNull(entry.x)
        assertNull(entry.y)
    }

    @Test
    fun `an entry with a position is read`() {
        val entry = ToolInput.entries(JSONArray("""[{"ref":"a2","x":3,"y":1}]""")).single()
        assertEquals("a2", entry.ref)
        assertEquals(3, entry.x)
        assertEquals(1, entry.y)
    }

    @Test
    fun `a new folder is an entry without a ref`() {
        val entry = ToolInput.entries(JSONArray("""[{"folder":"Games","apps":["a1","a2"]}]""")).single()
        assertNull(entry.ref)
        assertEquals("Games", entry.folderName)
        assertEquals(listOf("a1", "a2"), entry.apps)
    }

    @Test
    fun `a new folder whose ref is an explicit null has no ref`() {
        val entry = ToolInput.entries(JSONArray("""[{"ref":null,"folder":"Games","apps":["a1","a2"]}]""")).single()
        assertNull(entry.ref)
        assertEquals("Games", entry.folderName)
    }

    @Test
    fun `a folder that is renamed and refilled keeps its ref`() {
        val entry = ToolInput.entries(JSONArray("""[{"ref":"i9","folder":"Spiele","apps":["i3"]}]""")).single()
        assertEquals("i9", entry.ref)
        assertEquals("Spiele", entry.folderName)
        assertEquals(listOf("i3"), entry.apps)
    }

    @Test
    fun `a folder with an empty list of apps is told apart from one without a list`() {
        val entries = ToolInput.entries(JSONArray("""[{"ref":"i9","apps":[]},{"ref":"i8"}]"""))
        assertEquals(emptyList<String>(), entries[0].apps)
        assertNull(entries[1].apps)
    }

    @Test
    fun `entries that are neither a ref nor an object are left out`() {
        val entries = ToolInput.entries(JSONArray("""["i1",5,null,true,["i2"],"",{"ref":"i3"}]"""))
        assertEquals(listOf("i1", "i3"), entries.map { it.ref })
    }

    @Test
    fun `a position that is no number counts as not given`() {
        val entry = ToolInput.entries(JSONArray("""[{"ref":"i1","x":"left","y":null}]""")).single()
        assertNull(entry.x)
        assertNull(entry.y)
    }

    @Test
    fun `entries keep their order`() {
        val refs = (1..40).map { "i$it" }
        assertEquals(refs, ToolInput.entries(JSONArray(refs)).map { it.ref })
    }

    @Test
    fun `no list of entries is an empty list`() {
        assertTrue(ToolInput.entries(null).isEmpty())
    }

    // A whole arrangement

    @Test
    fun `an arrangement with pages, dock and things to take off is read`() {
        val spec = ToolInput.arrangement(
            json("""{"summary":"s","pages":[["i1",{"ref":"a2","x":0,"y":0}],["i3"]],"dock":["i4","i5"],"remove":["i6"]}"""),
        )
        assertEquals(2, spec.pages.size)
        assertEquals(listOf("i1", "a2"), spec.pages[0].map { it.ref })
        assertEquals(listOf("i3"), spec.pages[1].map { it.ref })
        assertEquals(listOf("i4", "i5"), spec.dock.map { it.ref })
        assertEquals(setOf("i6"), spec.remove)
    }

    @Test
    fun `an arrangement with nothing in it is empty and does not crash`() {
        val spec = ToolInput.arrangement(json("{}"))
        assertTrue(spec.pages.isEmpty())
        assertTrue(spec.dock.isEmpty())
        assertTrue(spec.remove.isEmpty())
    }

    @Test
    fun `an empty page in the middle stays a page`() {
        val spec = ToolInput.arrangement(json("""{"pages":[["i1"],[],["i2"]]}"""))
        assertEquals(listOf(1, 0, 1), spec.pages.map { it.size })
    }

    @Test
    fun `a page that is no list counts as an empty page, so the pages after it keep their number`() {
        val spec = ToolInput.arrangement(json("""{"pages":[["i1"],"i2",null,["i3"]]}"""))
        assertEquals(listOf(1, 0, 0, 1), spec.pages.map { it.size })
    }

    @Test
    fun `pages, dock or remove of the wrong kind count as not given`() {
        val spec = ToolInput.arrangement(json("""{"pages":"all","dock":{"a":1},"remove":"i1"}"""))
        assertTrue(spec.pages.isEmpty())
        assertTrue(spec.dock.isEmpty())
        assertTrue(spec.remove.isEmpty())
    }

    @Test
    fun `every ref of an arrangement is found, each once`() {
        val spec = ToolInput.arrangement(
            json(
                """{"pages":[["i1",{"folder":"F","apps":["a1","a2"]}],[{"ref":"i9","apps":["a2","a3"]}]],
                    "dock":["i1","i4"],"remove":["i5","a1"]}""",
            ),
        )
        assertEquals(listOf("i1", "a1", "a2", "i9", "a3", "i4", "i5"), ToolInput.refsIn(spec))
    }

    @Test
    fun `an arrangement without refs names none`() {
        assertTrue(ToolInput.refsIn(ToolInput.arrangement(json("""{"pages":[[]],"dock":[]}"""))).isEmpty())
    }

    // Days

    @Test
    fun `days are read in the order given`() {
        assertEquals(listOf(1, 3, 5), ToolInput.days(JSONArray("[1,3,5]")))
        assertEquals(listOf(7, 6), ToolInput.days(JSONArray("[7,6]")))
    }

    @Test
    fun `days that are no days of the week are left out`() {
        assertEquals(listOf(1, 7), ToolInput.days(JSONArray("""[0,1,7,8,-1,99,"mon",null,true]""")))
    }

    @Test
    fun `a day given twice counts once`() {
        assertEquals(listOf(2, 4), ToolInput.days(JSONArray("[2,4,2,4,4]")))
    }

    @Test
    fun `days that came as text are read`() {
        assertEquals(listOf(1, 2), ToolInput.days(JSONArray("""["1","2"]""")))
    }

    @Test
    fun `no days is an empty list`() {
        assertTrue(ToolInput.days(null).isEmpty())
        assertTrue(ToolInput.days(JSONArray()).isEmpty())
    }

    // Timer

    @Test
    fun `a timer between one second and a day is taken`() {
        assertEquals(1, ToolInput.timerSeconds(json("""{"seconds":1}""")))
        assertEquals(90, ToolInput.timerSeconds(json("""{"seconds":90}""")))
        assertEquals(86_400, ToolInput.timerSeconds(json("""{"seconds":86400}""")))
    }

    @Test
    fun `a timer of no length, of less than nothing or of more than a day is refused`() {
        assertNull(ToolInput.timerSeconds(json("""{"seconds":0}""")))
        assertNull(ToolInput.timerSeconds(json("""{"seconds":-60}""")))
        assertNull(ToolInput.timerSeconds(json("""{"seconds":86401}""")))
    }

    @Test
    fun `a timer without a length or with words for one is refused`() {
        assertNull(ToolInput.timerSeconds(json("{}")))
        assertNull(ToolInput.timerSeconds(json("""{"seconds":null}""")))
        assertNull(ToolInput.timerSeconds(json("""{"seconds":"five minutes"}""")))
    }

    @Test
    fun `a timer whose length came as text is taken`() {
        assertEquals(300, ToolInput.timerSeconds(json("""{"seconds":"300"}""")))
    }

    // Alarm

    @Test
    fun `an alarm time is read`() {
        assertEquals(7 to 30, ToolInput.alarmTime(json("""{"hour":7,"minute":30}""")))
        assertEquals(0 to 0, ToolInput.alarmTime(json("""{"hour":0,"minute":0}""")))
        assertEquals(23 to 59, ToolInput.alarmTime(json("""{"hour":23,"minute":59}""")))
    }

    @Test
    fun `an alarm at an hour or minute that does not exist is refused`() {
        assertNull(ToolInput.alarmTime(json("""{"hour":24,"minute":0}""")))
        assertNull(ToolInput.alarmTime(json("""{"hour":-1,"minute":0}""")))
        assertNull(ToolInput.alarmTime(json("""{"hour":7,"minute":60}""")))
        assertNull(ToolInput.alarmTime(json("""{"hour":7,"minute":-1}""")))
    }

    @Test
    fun `an alarm without hour or minute is refused, and not set to midnight`() {
        assertNull(ToolInput.alarmTime(json("""{"hour":7}""")))
        assertNull(ToolInput.alarmTime(json("""{"minute":30}""")))
        assertNull(ToolInput.alarmTime(json("{}")))
        assertNull(ToolInput.alarmTime(json("""{"hour":"seven","minute":"thirty"}""")))
        assertNull(ToolInput.alarmTime(json("""{"hour":null,"minute":null}""")))
    }

    // Icon colour

    @Test
    fun `the apps' own colours are the empty text`() {
        assertEquals("", ToolInput.iconTint("original"))
        assertEquals("", ToolInput.iconTint(" Original "))
    }

    @Test
    fun `the wallpaper colour is its own word`() {
        assertEquals("wallpaper", ToolInput.iconTint("wallpaper"))
        assertEquals("wallpaper", ToolInput.iconTint("WALLPAPER"))
    }

    @Test
    fun `a colour is kept as six capital hex digits`() {
        assertEquals("#1A2B3C", ToolInput.iconTint("#1a2b3c"))
        assertEquals("#1A2B3C", ToolInput.iconTint("1A2B3C"))
        assertEquals("#000000", ToolInput.iconTint("#000000"))
        assertEquals("#FFFFFF", ToolInput.iconTint(" #ffffff "))
    }

    @Test
    fun `what is no colour is refused`() {
        for (text in listOf("", "blue", "#12345", "#1234567", "#GGGGGG", "#12 345", "rgb(1,2,3)", "#-12345", "#+12345", "0x1234")) {
            assertNull(text, ToolInput.iconTint(text))
        }
    }

    // Refs of rules and focus times

    @Test
    fun `the number in a ref is read with or without its letter`() {
        assertEquals(17L, ToolInput.id("r17", 'r'))
        assertEquals(17L, ToolInput.id("17", 'r'))
        assertEquals(17L, ToolInput.id(" f17 ", 'f'))
        assertEquals(1765234567890L, ToolInput.id("r1765234567890", 'r'))
    }

    @Test
    fun `a ref of another kind or with no number is none`() {
        assertNull(ToolInput.id("f17", 'r'))
        assertNull(ToolInput.id("r", 'r'))
        assertNull(ToolInput.id("", 'r'))
        assertNull(ToolInput.id("rule 17", 'r'))
        assertNull(ToolInput.id("r17.0", 'r'))
        assertNull(ToolInput.id("rr17", 'r'))
    }
}
