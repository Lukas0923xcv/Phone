package io.github.lukas0923xcv.phonelauncher.model

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Keeps the layout in a file inside the app's private storage.
 *
 * Saving writes a temporary file first and swaps it in afterwards, and the
 * previous version stays next to it as a backup. A file that cannot be read is
 * set aside under a new name instead of being overwritten, so an arrangement is
 * never lost to a half-written or damaged file.
 */
class LayoutStore(private val dir: File) {

    private val main = File(dir, "layout.json")
    private val backup = File(dir, "layout.json.bak")
    private val temp = File(dir, "layout.json.tmp")

    enum class Source { MAIN, UNFINISHED_SAVE, BACKUP, NONE }

    class LoadResult(val layout: HomeLayout?, val source: Source, val damagedCopy: File?)

    @Synchronized
    fun load(): LoadResult {
        var damagedCopy: File? = null
        if (main.exists()) {
            val layout = read(main)
            if (layout != null) return LoadResult(layout, Source.MAIN, null)
            damagedCopy = setAside(main)
        }
        // A save that was interrupted between its two renames leaves the new
        // version in the temporary file. The second rename is done now. Left
        // undone, the next save would write over the only copy of that version
        // before the new one is complete.
        read(temp)?.let {
            if (!main.exists()) temp.renameTo(main)
            return LoadResult(it, Source.UNFINISHED_SAVE, damagedCopy)
        }
        read(backup)?.let { return LoadResult(it, Source.BACKUP, damagedCopy) }
        return LoadResult(null, Source.NONE, damagedCopy)
    }

    @Synchronized
    @Throws(IOException::class)
    fun save(json: String) {
        dir.mkdirs()
        FileOutputStream(temp).use { out ->
            out.write(json.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (main.exists() && !main.renameTo(backup)) {
            backup.delete()
            if (!main.renameTo(backup)) throw IOException("cannot move ${main.name} to ${backup.name}")
        }
        if (!temp.renameTo(main)) throw IOException("cannot move ${temp.name} to ${main.name}")
    }

    /** An arrangement that was set aside before a change replaced or reshuffled it. */
    class Previous(val file: File, val savedAt: Long)

    /**
     * Sets an arrangement aside before an import or a grid change, so that the
     * change can be taken back. Only the newest few stay.
     */
    @Synchronized
    fun keepPrevious(json: String, now: Long): File? {
        val copy = File(dir, "$PREVIOUS_PREFIX$now.json")
        return try {
            dir.mkdirs()
            copy.writeText(json, Charsets.UTF_8)
            prune(PREVIOUS_PREFIX, MAX_PREVIOUS_COPIES)
            copy
        } catch (e: IOException) {
            null
        }
    }

    /** The arrangements set aside by [keepPrevious], newest first. */
    fun previous(): List<Previous> =
        dir.listFiles { f -> f.name.startsWith(PREVIOUS_PREFIX) && f.name.endsWith(".json") }
            ?.mapNotNull { f ->
                f.name.removePrefix(PREVIOUS_PREFIX).removeSuffix(".json").toLongOrNull()?.let { Previous(f, it) }
            }
            ?.sortedByDescending { it.savedAt }
            ?: emptyList()

    private fun read(file: File): HomeLayout? {
        if (!file.exists()) return null
        return try {
            LayoutJson.decode(file.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    private fun setAside(file: File): File? {
        val copy = File(dir, "$DAMAGED_PREFIX${System.currentTimeMillis()}.json")
        if (!file.renameTo(copy)) return null
        prune(DAMAGED_PREFIX, MAX_DAMAGED_COPIES)
        return copy
    }

    /**
     * Deletes all but the newest files of one kind. Their names end in the time they were written,
     * which is compared as a number: as text, 9 would count as newer than 10.
     */
    private fun prune(prefix: String, keep: Int) {
        fun time(file: File) = file.name.removePrefix(prefix).removeSuffix(".json").toLongOrNull() ?: Long.MIN_VALUE
        dir.listFiles { f -> f.name.startsWith(prefix) }
            ?.sortedWith(compareByDescending<File> { time(it) }.thenByDescending { it.name })
            ?.drop(keep)
            ?.forEach { it.delete() }
    }

    private companion object {
        const val DAMAGED_PREFIX = "layout.damaged-"
        const val PREVIOUS_PREFIX = "layout.previous-"
        const val MAX_DAMAGED_COPIES = 3
        const val MAX_PREVIOUS_COPIES = 5
    }
}
