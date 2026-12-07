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

    fun load(): LoadResult {
        var damagedCopy: File? = null
        if (main.exists()) {
            val layout = read(main)
            if (layout != null) return LoadResult(layout, Source.MAIN, null)
            damagedCopy = setAside(main)
        }
        // A save that was interrupted between its two renames leaves the new
        // version in the temporary file.
        read(temp)?.let { return LoadResult(it, Source.UNFINISHED_SAVE, damagedCopy) }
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

    /** Copies the current file aside before an import replaces it. */
    @Synchronized
    fun keepCopy(name: String): File? {
        if (!main.exists()) return null
        val copy = File(dir, name)
        return try {
            main.copyTo(copy, overwrite = true)
        } catch (e: IOException) {
            null
        }
    }

    private fun read(file: File): HomeLayout? {
        if (!file.exists()) return null
        return try {
            LayoutJson.decode(file.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    private fun setAside(file: File): File? {
        val copy = File(dir, "layout.damaged-${System.currentTimeMillis()}.json")
        if (!file.renameTo(copy)) return null
        dir.listFiles { f -> f.name.startsWith("layout.damaged-") }
            ?.sortedByDescending { it.name }
            ?.drop(MAX_DAMAGED_COPIES)
            ?.forEach { it.delete() }
        return copy
    }

    private companion object {
        const val MAX_DAMAGED_COPIES = 3
    }
}
