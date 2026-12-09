package io.github.lukas0923xcv.phonelauncher.apps

/** The order and the letter index of the app list, free of Android classes. */
internal object AppListMath {

    /**
     * The order of the app list: by name the way the phone's language sorts it, with capital
     * letters and small ones together. Apps with the same name follow their [key], so the order
     * never depends on the order Android happened to list them in.
     */
    fun <T> byName(collator: Comparator<Any>, label: (T) -> String, key: (T) -> String): Comparator<T> =
        Comparator { a, b ->
            val byLabel = collator.compare(label(a), label(b))
            if (byLabel != 0) byLabel else key(a).compareTo(key(b))
        }

    /** The collator for [byName]: accents count, capital letters do not. */
    fun collator(locale: java.util.Locale = java.util.Locale.getDefault()): Comparator<Any> =
        java.text.Collator.getInstance(locale).apply { strength = java.text.Collator.SECONDARY }

    /**
     * What the app list shows for a search: the best matches first, and within one kind of match
     * the order the apps already had. [query] and the labels are normalized by [SearchUtil].
     */
    fun <T> search(items: List<T>, query: String, normalizedLabel: (T) -> String): List<T> {
        if (query.isEmpty()) return items
        return items.mapNotNull { item ->
            val rank = SearchUtil.rank(normalizedLabel(item), query)
            if (rank < 0) null else rank to item
        }.sortedBy { it.first }.map { it.second }
    }

    /** The letters at the side of the app list and where each one starts. */
    class Sections(val names: Array<String>, val starts: IntArray) {

        fun positionFor(section: Int): Int {
            if (starts.isEmpty()) return 0
            return starts[section.coerceIn(0, starts.size - 1)]
        }

        fun sectionFor(position: Int): Int {
            var section = 0
            for (i in starts.indices) {
                if (starts[i] <= position) section = i else break
            }
            return section
        }
    }

    /** A new letter starts wherever the first letter changes. Everything that is no letter files under "#". */
    fun sections(normalizedLabels: List<String>): Sections {
        val names = ArrayList<String>()
        val starts = ArrayList<Int>()
        var last: String? = null
        normalizedLabels.forEachIndexed { index, label ->
            // Without accents, so that "Ämter" files under A and the letters stay in one run.
            val first = label.take(1).uppercase()
            val letter = if (first.isNotEmpty() && first[0].isLetter()) first else "#"
            if (letter != last) {
                names.add(letter)
                starts.add(index)
                last = letter
            }
        }
        return Sections(names.toTypedArray(), starts.toIntArray())
    }

    /** Whether an icon stored under [key] belongs to [packageName]: an app's icon or one of its shortcuts. */
    fun isIconOfPackage(key: String, packageName: String): Boolean =
        key.startsWith("$packageName/") || key.startsWith("shortcut:$packageName/")
}
