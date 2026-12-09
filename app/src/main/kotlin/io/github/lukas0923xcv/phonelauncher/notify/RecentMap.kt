package io.github.lukas0923xcv.phonelauncher.notify

/**
 * Keeps the values of the newest [max] keys and lets older ones go. Setting a key again counts as
 * new. The launcher runs for weeks, so what it keeps per removed notification has to stop somewhere.
 */
class RecentMap<V>(private val max: Int) {

    private val map = LinkedHashMap<String, V>()

    init {
        require(max > 0)
    }

    @Synchronized
    operator fun set(key: String, value: V) {
        map.remove(key)
        map[key] = value
        val oldest = map.keys.iterator()
        while (map.size > max) {
            oldest.next()
            oldest.remove()
        }
    }

    @Synchronized
    operator fun get(key: String): V? = map[key]

    @Synchronized
    fun size(): Int = map.size
}
