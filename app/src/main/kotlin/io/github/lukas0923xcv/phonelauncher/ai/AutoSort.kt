package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.FolderItem

/** The question to Claude about where newly installed apps belong, and the reading of its answer. */
internal object AutoSort {

    const val SYSTEM = "You sort apps into home screen folders."

    /** A newly installed app as Claude is told about it. */
    class NewApp(val label: String, val packageName: String)

    fun prompt(folders: List<FolderItem>, fresh: List<NewApp>): String {
        val prompt = StringBuilder("Folders on the home screen:\n")
        for (folder in folders) {
            prompt.append("i${folder.id} \"${folder.title}\": ")
                .append(folder.children.joinToString(", ") { (it as? AppItem)?.label ?: "" }).append('\n')
        }
        prompt.append("\nNewly installed apps:\n")
        fresh.forEachIndexed { index, app -> prompt.append("n$index \"${app.label}\" (${app.packageName})\n") }
        prompt.append("\nFor each new app, answer one line: the n-ref, a space, and the folder ref it fits best, ")
            .append("or NONE if no folder fits. Nothing else.")
        return prompt.toString()
    }

    /**
     * Which folder each new app goes into, by its number in the question. Lines that say NONE or
     * anything else that is no pair of refs are left out, and so are numbers that were never asked
     * about and folders that are not in [folderIds].
     */
    fun parse(answer: String, count: Int, folderIds: Set<Long>): Map<Int, Long> {
        val choice = HashMap<Int, Long>()
        for (line in answer.lines()) {
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 2) continue
            val n = ref(parts[0], 'n')?.toInt() ?: continue
            val folderId = ref(parts[1], 'i') ?: continue
            if (n !in 0 until count || folderId !in folderIds) continue
            // The first answer for an app counts, should Claude repeat itself.
            if (n !in choice) choice[n] = folderId
        }
        return choice
    }

    /** "n3" with the prefix 'n' is 3. Punctuation around the ref is ignored. */
    private fun ref(text: String, prefix: Char): Long? {
        val clean = text.trim('"', '\'', ',', '.', ':', ';', '`', '-', '(', ')', '*')
        if (clean.length < 2 || clean[0] != prefix) return null
        val digits = clean.substring(1)
        if (digits.length > 18 || !digits.all { it in '0'..'9' }) return null
        return digits.toLong()
    }
}
