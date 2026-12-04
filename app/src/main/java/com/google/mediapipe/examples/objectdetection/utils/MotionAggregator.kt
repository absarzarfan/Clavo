package com.google.mediapipe.examples.objectdetection.utils

import java.util.Locale

/** Ringkasan gerak per detik: rata-rata dan maksimum besaran percepatan (m/s2) dan kecepatan sudut (rad/s). */
class MotionAggregator {
    private var nAcc = 0
    private var sumAcc = 0.0
    private var maxAcc = 0.0
    private var nGyro = 0
    private var sumGyro = 0.0
    private var maxGyro = 0.0

    @Synchronized
    fun addAccel(x: Float, y: Float, z: Float) {
        val m = Math.sqrt((x * x + y * y + z * z).toDouble())
        nAcc++
        sumAcc += m
        if (m > maxAcc) maxAcc = m
    }

    @Synchronized
    fun addGyro(x: Float, y: Float, z: Float) {
        val m = Math.sqrt((x * x + y * y + z * z).toDouble())
        nGyro++
        sumGyro += m
        if (m > maxGyro) maxGyro = m
    }

    /** Pesan ringkasan jendela ini lalu reset; null bila tidak ada sampel sama sekali. */
    @Synchronized
    fun summaryAndReset(): String? {
        if (nAcc == 0 && nGyro == 0) return null
        val parts = ArrayList<Pair<String, Any?>>()
        if (nAcc > 0) {
            parts += "acc_avg" to f(sumAcc / nAcc)
            parts += "acc_max" to f(maxAcc)
            parts += "acc_n" to nAcc
        }
        if (nGyro > 0) {
            parts += "gyro_avg" to f(sumGyro / nGyro)
            parts += "gyro_max" to f(maxGyro)
            parts += "gyro_n" to nGyro
        }
        nAcc = 0; sumAcc = 0.0; maxAcc = 0.0
        nGyro = 0; sumGyro = 0.0; maxGyro = 0.0
        return FieldLogFormat.message(*parts.toTypedArray())
    }

    private fun f(v: Double) = String.format(Locale.US, "%.3f", v)
}
