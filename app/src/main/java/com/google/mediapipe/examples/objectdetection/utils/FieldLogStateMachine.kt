package com.google.mediapipe.examples.objectdetection.utils

/**
 * Mesin keadaan Log lapangan: IDLE -> RECORDING -> STOPPED (-> RECORDING lagi untuk sesi baru).
 * Juga menghitung byte tertulis; bila melewati [maxBytes], pemanggil harus berhenti otomatis.
 * Tidak thread-safe sendiri; FieldLogger menyinkronkannya.
 */
class FieldLogStateMachine(val maxBytes: Long = DEFAULT_MAX_BYTES) {
    enum class State { IDLE, RECORDING, STOPPED }
    enum class StopReason { USER, LIMIT, ERROR }

    var state: State = State.IDLE
        private set
    var stopReason: StopReason? = null
        private set
    var bytes: Long = 0
        private set

    /** true bila berpindah ke RECORDING (ditolak saat sudah merekam). */
    fun start(): Boolean {
        if (state == State.RECORDING) return false
        state = State.RECORDING
        stopReason = null
        bytes = 0
        return true
    }

    /** true bila berpindah ke STOPPED (ditolak bila tidak sedang merekam). */
    fun stop(reason: StopReason): Boolean {
        if (state != State.RECORDING) return false
        state = State.STOPPED
        stopReason = reason
        return true
    }

    /** Tambahkan byte tertulis; true bila batas ukuran terlewati. */
    fun addBytes(n: Int): Boolean {
        bytes += n
        return bytes >= maxBytes
    }

    val recording: Boolean get() = state == State.RECORDING

    companion object {
        const val DEFAULT_MAX_BYTES = 20L * 1024 * 1024
    }
}
