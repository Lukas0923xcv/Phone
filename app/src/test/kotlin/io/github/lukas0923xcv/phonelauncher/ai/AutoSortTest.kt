package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sorting newly installed apps into folders: what Claude is asked and how its answer is read. */
class AutoSortTest {

    private fun folder(id: Long, title: String, vararg apps: String) = FolderItem(title).also { folder ->
        folder.id = id
        apps.forEach { folder.children.add(AppItem("com.$it", "com.$it.Main", 0, it)) }
    }

    private val ids = setOf(4L, 9L, 12L)

    // The question

    @Test
    fun `the question lists the folders with their apps and the new apps with their packages`() {
        val prompt = AutoSort.prompt(
            listOf(folder(4, "Games", "Chess", "Golf"), folder(9, "Travel", "Maps")),
            listOf(AutoSort.NewApp("Sudoku", "com.sudoku"), AutoSort.NewApp("Trains", "ch.sbb")),
        )
        assertEquals(
            "Folders on the home screen:\n" +
                "i4 \"Games\": Chess, Golf\n" +
                "i9 \"Travel\": Maps\n" +
                "\nNewly installed apps:\n" +
                "n0 \"Sudoku\" (com.sudoku)\n" +
                "n1 \"Trains\" (ch.sbb)\n" +
                "\nFor each new app, answer one line: the n-ref, a space, and the folder ref it fits best, " +
                "or NONE if no folder fits. Nothing else.",
            prompt,
        )
    }

    @Test
    fun `without folders the question still names the new apps`() {
        val prompt = AutoSort.prompt(emptyList(), listOf(AutoSort.NewApp("Sudoku", "com.sudoku")))
        assertTrue(prompt.startsWith("Folders on the home screen:\n\nNewly installed apps:\nn0 \"Sudoku\" (com.sudoku)\n"))
    }

    @Test
    fun `a shortcut in a folder leaves an empty name, as before`() {
        val mixed = folder(4, "Web", "Browser")
        mixed.children.add(ShortcutItem("com.Browser", "bookmark", 0, "News"))
        assertTrue(AutoSort.prompt(listOf(mixed), emptyList()).contains("i4 \"Web\": Browser, \n"))
    }

    // The answer

    @Test
    fun `a plain answer is read line by line`() {
        assertEquals(mapOf(0 to 4L, 1 to 9L), AutoSort.parse("n0 i4\nn1 i9", 2, ids))
    }

    @Test
    fun `NONE leaves the app without a folder`() {
        assertEquals(mapOf(1 to 9L), AutoSort.parse("n0 NONE\nn1 i9", 2, ids))
    }

    @Test
    fun `an empty answer sorts nothing`() {
        assertTrue(AutoSort.parse("", 3, ids).isEmpty())
        assertTrue(AutoSort.parse("   \n\n", 3, ids).isEmpty())
    }

    @Test
    fun `words around the pairs are skipped`() {
        val answer = "Here is where they go:\n\nn0 i4\nn1 i12\n\nLet me know if that fits."
        assertEquals(mapOf(0 to 4L, 1 to 12L), AutoSort.parse(answer, 2, ids))
    }

    @Test
    fun `extra spaces, tabs and Windows line ends do not matter`() {
        assertEquals(mapOf(0 to 4L, 1 to 9L), AutoSort.parse("  n0    i4  \r\n\tn1\ti9\r\n", 2, ids))
    }

    @Test
    fun `punctuation around a ref is ignored`() {
        assertEquals(mapOf(0 to 4L, 1 to 9L, 2 to 12L), AutoSort.parse("n0: i4\n`n1` `i9`\n\"n2\", (i12).", 3, ids))
    }

    @Test
    fun `a line that starts with a list dash is not a pair`() {
        assertTrue(AutoSort.parse("- n0 i4", 1, ids).isEmpty())
    }

    @Test
    fun `a folder Claude made up is not used`() {
        assertEquals(mapOf(1 to 9L), AutoSort.parse("n0 i77\nn1 i9", 2, ids))
    }

    @Test
    fun `an app number that was never asked about is not used`() {
        assertEquals(mapOf(0 to 4L), AutoSort.parse("n0 i4\nn5 i9\nn-1 i9", 2, ids))
    }

    @Test
    fun `of two answers for one app the first counts`() {
        assertEquals(mapOf(0 to 4L), AutoSort.parse("n0 i4\nn0 i9", 1, ids))
    }

    @Test
    fun `refs of the wrong kind are skipped`() {
        assertTrue(AutoSort.parse("i4 n0\na0 i4\nn0 a4\nn0 4\n0 i4\nn i4\nn0 i", 2, ids).isEmpty())
    }

    @Test
    fun `numbers too long to be an id are skipped instead of failing`() {
        assertTrue(AutoSort.parse("n0 i99999999999999999999999\nn99999999999999999999 i4", 2, ids).isEmpty())
    }

    @Test
    fun `digits of other scripts are not read as refs`() {
        assertTrue(AutoSort.parse("n٠ i٤", 1, ids).isEmpty())
    }

    @Test
    fun `an answer in upper case does not match the refs`() {
        assertTrue(AutoSort.parse("N0 I4", 1, ids).isEmpty())
    }

    @Test
    fun `a refusal in plain words sorts nothing`() {
        assertTrue(AutoSort.parse("I can't help with sorting apps into folders.", 2, ids).isEmpty())
    }

    @Test
    fun `whatever the answer, only apps that were asked about and folders that exist come out`() {
        val random = java.util.Random(21)
        val pieces = listOf("n0", "n1", "n2", "n7", "i4", "i9", "i12", "i5", "NONE", "none", "-", "n", "i", "x9", "\n", "\n", " ", "\t", "n1:", "i9.")
        repeat(2000) {
            val answer = (0 until random.nextInt(30)).joinToString(if (random.nextBoolean()) " " else "") { pieces[random.nextInt(pieces.size)] }
            val choice = AutoSort.parse(answer, 3, ids)
            assertTrue(choice.keys.all { it in 0..2 })
            assertTrue(choice.values.all { it in ids })
        }
    }
}
