package io.github.lukas0923xcv.phonelauncher.apps

import java.text.Normalizer
import java.util.Locale

/** Text matching for the app search, free of Android classes. */
object SearchUtil {

    private val marks = Regex("\\p{Mn}+")

    /** Lower case without accents, so that "zurich" finds "Zürich" and "strasse" finds "Straße". */
    fun normalize(text: String): String =
        marks.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "")
            .lowercase(Locale.ROOT)
            .replace("ß", "ss")
            .trim()

    /**
     * How well a label fits a query: 0 starts with it, 1 has a word starting
     * with it, 2 contains it, 3 matches the initials. -1 means no match.
     */
    fun rank(normalizedLabel: String, normalizedQuery: String): Int {
        if (normalizedQuery.isEmpty()) return 0
        if (normalizedLabel.startsWith(normalizedQuery)) return 0
        val words = normalizedLabel.split(' ', '-', '_', '.').filter { it.isNotEmpty() }
        if (words.any { it.startsWith(normalizedQuery) }) return 1
        if (normalizedLabel.contains(normalizedQuery)) return 2
        val initials = words.joinToString("") { it.substring(0, 1) }
        if (normalizedQuery.length >= 2 && initials.startsWith(normalizedQuery)) return 3
        return -1
    }
}
