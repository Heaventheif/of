package org.openfilemanager.core

class BoundedLruCache<K : Any, V : Any>(
    private val maxWeight: Long,
    private val weigher: (key: K, value: V) -> Long,
    private val onEvict: ((key: K, value: V) -> Unit)? = null
) {
    init {
        require(maxWeight > 0) { "maxWeight must be positive: $maxWeight" }
    }

    private val map = LinkedHashMap<K, V>(16, 0.75f, true)
    private var totalWeight = 0L

    val weight: Long get() = synchronized(this) { totalWeight }

    val size: Int get() = synchronized(this) { map.size }

    fun put(key: K, value: V) {
        val evicted = synchronized(this) {
            val out = ArrayList<Pair<K, V>>(2)
            map.remove(key)?.let { old ->
                totalWeight -= weigher(key, old)
                out.add(key to old)
            }
            totalWeight += weigher(key, value)
            map[key] = value
            evictOverLimit(out)
            out
        }
        notifyEvicted(evicted)
    }

    operator fun get(key: K): V? = synchronized(this) { map[key] }

    fun remove(key: K) {
        val evicted = synchronized(this) {
            map.remove(key)?.let { old ->
                totalWeight -= weigher(key, old)
                listOf(key to old)
            } ?: emptyList()
        }
        notifyEvicted(evicted)
    }

    fun clear() {
        val evicted = synchronized(this) {
            val out = map.map { it.key to it.value }
            map.clear()
            totalWeight = 0L
            out
        }
        notifyEvicted(evicted)
    }

    fun trim(targetWeight: Long) {
        if (targetWeight < 0) return
        val evicted = synchronized(this) {
            val out = ArrayList<Pair<K, V>>()
            val iterator = map.entries.iterator()
            while (totalWeight > targetWeight && iterator.hasNext()) {
                val entry = iterator.next()
                totalWeight -= weigher(entry.key, entry.value)
                out.add(entry.key to entry.value)
                iterator.remove()
            }
            out
        }
        notifyEvicted(evicted)
    }

    private fun evictOverLimit(out: MutableList<Pair<K, V>>) {
        val iterator = map.entries.iterator()
        while (totalWeight > maxWeight && iterator.hasNext()) {
            val entry = iterator.next()
            totalWeight -= weigher(entry.key, entry.value)
            out.add(entry.key to entry.value)
            iterator.remove()
        }
    }

    private fun notifyEvicted(entries: List<Pair<K, V>>) {
        val cb = onEvict ?: return
        for ((k, v) in entries) cb(k, v)
    }
}
