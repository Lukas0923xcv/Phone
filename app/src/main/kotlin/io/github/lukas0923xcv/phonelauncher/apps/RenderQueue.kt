package io.github.lukas0923xcv.phonelauncher.apps

/**
 * Makes one result per key in the background and hands it to everyone who asked for it
 * meanwhile. A result made for settings that changed while it was made is made again and
 * not handed out. Everything but the making itself runs on the main thread.
 */
internal class RenderQueue<V : Any>(
    private val worker: (() -> Unit) -> Unit,
    private val main: (() -> Unit) -> Unit,
    /** Stands for the settings a result is made for. */
    private val stamp: () -> Int,
    private val keep: (String, V) -> Unit,
    /** What is handed out when the making failed. It is not kept. */
    private val fallback: () -> V,
) {

    /** Callbacks waiting for a result that is being made. */
    private val waiting = HashMap<String, ArrayList<(V) -> Unit>>()

    /** Keys whose result is being made from something that changed in the meantime. */
    private val outdated = HashSet<String>()

    /** How many results are being made. */
    val pending: Int
        get() = waiting.size

    /**
     * Asks for the result of [key]. [prepare] runs at once, and again for every new making, and
     * gives the work for the background.
     */
    fun request(key: String, onReady: (V) -> Unit, prepare: () -> (() -> V?)) {
        val queue = waiting[key]
        if (queue != null) {
            queue.add(onReady)
            return
        }
        waiting[key] = arrayListOf(onReady)
        start(key, prepare)
    }

    /** What is being made for these keys is made again before anyone gets it. */
    fun markOutdated(matches: (String) -> Boolean) {
        for (key in waiting.keys) {
            if (matches(key)) outdated.add(key)
        }
    }

    private fun start(key: String, prepare: () -> (() -> V?)) {
        val startedAt = stamp()
        val job = prepare()
        worker {
            val made = try {
                job()
            } catch (e: Throwable) {
                null
            }
            main done@{
                val wasOutdated = outdated.remove(key)
                if (startedAt != stamp() || wasOutdated) {
                    // The settings or the source changed while this result was made. Callbacks
                    // may have joined since, and all of them get the new one.
                    start(key, prepare)
                    return@done
                }
                val callbacks = waiting.remove(key) ?: return@done
                val result = made ?: fallback()
                if (made != null) keep(key, made)
                for (callback in callbacks) callback(result)
            }
        }
    }
}
