package io.github.lukas0923xcv.phonelauncher.notify

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.exp
import kotlin.math.ln

/**
 * A small word-counting filter (naive Bayes) that learns on the phone which notifications the user
 * does not care about. It learns from what the user does: a notification swiped away counts as
 * unwanted, one that was opened as wanted. Nothing of it leaves the phone.
 */
class LocalFilter(private val file: File?) {

    private var keepDocs = 0
    private var removeDocs = 0

    /** Per word: how often it appeared in wanted and in unwanted notifications. */
    private val counts = HashMap<String, IntArray>()
    private var loaded = false

    @Synchronized
    fun learnedCount(): Int {
        load()
        return keepDocs + removeDocs
    }

    /** True once both kinds have been seen often enough for the filter to decide anything. */
    @Synchronized
    fun isReady(): Boolean {
        load()
        return keepDocs >= MIN_EACH && removeDocs >= MIN_EACH
    }

    @Synchronized
    fun learn(facts: NotificationFacts, unwanted: Boolean, weight: Int = 1) {
        load()
        val index = if (unwanted) 1 else 0
        repeat(weight) {
            if (unwanted) removeDocs++ else keepDocs++
            for (token in tokens(facts)) counts.getOrPut(token) { IntArray(2) }[index]++
        }
        if (counts.size > MAX_WORDS) prune()
        save()
    }

    /** The chance from 0 to 1 that the user does not want this notification. */
    @Synchronized
    fun unwantedChance(facts: NotificationFacts): Double {
        load()
        if (keepDocs == 0 || removeDocs == 0) return 0.5
        var logOdds = ln(removeDocs.toDouble() / keepDocs)
        val keepTotal = counts.values.sumOf { it[0] } + counts.size
        val removeTotal = counts.values.sumOf { it[1] } + counts.size
        for (token in tokens(facts)) {
            val c = counts[token] ?: continue
            logOdds += ln((c[1] + 1.0) / removeTotal) - ln((c[0] + 1.0) / keepTotal)
        }
        return 1.0 / (1.0 + exp(-logOdds))
    }

    @Synchronized
    fun forget() {
        keepDocs = 0
        removeDocs = 0
        counts.clear()
        loaded = true
        save()
    }

    /** Drops the words seen least often, so the file stays small. */
    private fun prune() {
        val keep = counts.entries.sortedByDescending { it.value[0] + it.value[1] }.take(MAX_WORDS * 3 / 4)
        counts.clear()
        for ((k, v) in keep) counts[k] = v
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val text = try {
            file?.takeIf { it.exists() }?.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            null
        } ?: return
        try {
            val json = JSONObject(text)
            // Counts below zero cannot come from learning. They would turn the chance into nonsense.
            keepDocs = json.optInt("keep").coerceAtLeast(0)
            removeDocs = json.optInt("remove").coerceAtLeast(0)
            val words = json.optJSONObject("words") ?: return
            for (key in words.keys()) {
                val pair = words.optJSONArray(key) ?: continue
                counts[key] = intArrayOf(pair.optInt(0).coerceAtLeast(0), pair.optInt(1).coerceAtLeast(0))
            }
        } catch (e: Exception) {
            // A damaged file starts the learning over. It holds nothing else.
            keepDocs = 0
            removeDocs = 0
            counts.clear()
        }
    }

    private fun save() {
        val target = file ?: return
        val words = JSONObject()
        for ((k, v) in counts) words.put(k, JSONArray().put(v[0]).put(v[1]))
        val json = JSONObject().put("keep", keepDocs).put("remove", removeDocs).put("words", words)
        try {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeText(json.toString(), Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                target.delete()
                temp.renameTo(target)
            }
        } catch (e: Exception) {
            // Learning goes on in memory and is written with the next notification.
        }
    }

    companion object {
        const val MIN_EACH = 10
        const val MAX_WORDS = 4000

        /** Removes a notification only above this chance. Keeping one by mistake costs less. */
        const val THRESHOLD = 0.92

        private val WORD = Regex("[\\p{L}\\p{N}]{3,20}")

        /** The app counts three times: most of what makes a notification unwanted is where it comes from. */
        fun tokens(facts: NotificationFacts): Set<String> {
            val out = LinkedHashSet<String>()
            out += "app:${facts.packageName}"
            out += "app2:${facts.packageName}"
            out += "app3:${facts.packageName}"
            for (match in WORD.findAll("${facts.title} ${facts.text}".lowercase())) {
                if (out.size >= 64) break
                // Numbers change in every notification and teach nothing.
                if (match.value.all { it.isDigit() }) continue
                out += match.value
            }
            return out
        }
    }
}
