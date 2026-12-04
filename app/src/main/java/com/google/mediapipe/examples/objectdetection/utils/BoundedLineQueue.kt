package com.google.mediapipe.examples.objectdetection.utils

import java.util.ArrayDeque

/**
 * Antrean berbatas: bila penuh, elemen TERLAMA dibuang dan jumlah yang terbuang dihitung.
 * offer() hanya memegang kunci sebentar (tanpa I/O), aman dipanggil dari thread callback deteksi.
 */
class BoundedLineQueue<T>(private val capacity: Int) {
    init {
        require(capacity > 0)
    }

    private val items = ArrayDeque<T>()
    private var dropped = 0

    @Synchronized
    fun offer(item: T) {
        if (items.size >= capacity) {
            items.pollFirst()
            dropped++
        }
        items.addLast(item)
    }

    /** Ambil semua isi (urut masuk) ke [out]; kembalikan jumlah terbuang sejak pengurasan lalu. */
    @Synchronized
    fun drainTo(out: MutableList<T>): Int {
        out.addAll(items)
        items.clear()
        val d = dropped
        dropped = 0
        return d
    }

    @Synchronized
    fun size(): Int = items.size
}
