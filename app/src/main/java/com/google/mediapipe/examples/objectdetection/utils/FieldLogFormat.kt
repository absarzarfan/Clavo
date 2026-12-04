package com.google.mediapipe.examples.objectdetection.utils

import java.io.Reader
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Satu peristiwa Log lapangan. [tMs] = ms sejak log dimulai. */
data class LogEvent(
    val epochMs: Long,
    val tMs: Long,
    val jenis: String,
    val sumber: String,
    val pesan: String
)

/**
 * Pembentuk baris CSV/TXT untuk Log lapangan. Murni Kotlin (tanpa API Android) supaya dapat
 * diuji unit di JVM.
 *
 * CSV: utf-8, koma, kutip ganda untuk escape. Kolom: waktu_iso, epoch_ms, t_ms, jenis, sumber, pesan.
 * Pesan = pasangan kunci=nilai dipisah titik koma.
 */
object FieldLogFormat {
    const val CSV_HEADER = "waktu_iso,epoch_ms,t_ms,jenis,sumber,pesan"
    const val MAX_CLASSES = 10

    fun isoFormatter(tz: TimeZone = TimeZone.getDefault()): SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).also { it.timeZone = tz }

    /** Satu kolom CSV: dikutip bila berisi koma, kutip ganda, atau baris baru. */
    fun csvField(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    fun csvLine(e: LogEvent, iso: SimpleDateFormat): String =
        listOf(
            iso.format(java.util.Date(e.epochMs)), e.epochMs.toString(), e.tMs.toString(),
            e.jenis, e.sumber, e.pesan
        ).joinToString(",") { csvField(it) }

    /** Nilai pesan: tanpa titik koma dan baris baru (pemisah pasangan), supaya mudah dibaca ulang. */
    fun sanitizeValue(v: String): String =
        v.replace(';', ',').replace('\n', ' ').replace('\r', ' ')

    /** "k1=v1;k2=v2" dari pasangan; nilai disanitasi. */
    fun message(vararg pairs: Pair<String, Any?>): String =
        pairs.joinToString(";") { "${sanitizeValue(it.first)}=${sanitizeValue(it.second?.toString() ?: "")}" }

    /** Isi pesan deteksi: model, waktu inferensi, jumlah, dan maksimal [MAX_CLASSES] kelas:skor. */
    fun detectionMessage(model: String, inferMs: Long, detections: List<Pair<String, Float>>): String =
        message(
            "model" to model,
            "infer_ms" to inferMs,
            "jumlah" to detections.size,
            "kelas" to detections.take(MAX_CLASSES)
                .joinToString("|") { "${it.first}:${String.format(Locale.US, "%.2f", it.second)}" }
        )

    /** Pecah satu baris CSV menjadi kolom (mendukung kutip ganda dan "" sebagai escape). */
    fun parseCsvLine(line: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> { out.add(cur.toString()); cur.setLength(0) }
                else -> cur.append(c)
            }
            i++
        }
        out.add(cur.toString())
        return out
    }

    /** "[mm:ss.mmm] jenis sumber pesan"; menit tidak dibatasi 59. */
    fun txtLine(tMs: Long, jenis: String, sumber: String, pesan: String): String {
        val t = if (tMs < 0) 0 else tMs
        return String.format(Locale.US, "[%02d:%02d.%03d] %s %s %s", t / 60000, (t / 1000) % 60, t % 1000, jenis, sumber, pesan)
    }

    /** Ubah isi CSV (dengan header) menjadi TXT. Baris rusak/terpotong dilewati. Mengembalikan jumlah baris. */
    fun csvToTxt(input: Reader, output: Writer): Int {
        var n = 0
        input.buffered().useLines { lines ->
            var first = true
            for (line in lines) {
                if (first) {
                    first = false
                    if (line.startsWith("waktu_iso")) continue
                }
                if (line.isBlank()) continue
                val f = parseCsvLine(line)
                if (f.size < 6) continue
                output.write(txtLine(f[2].toLongOrNull() ?: 0L, f[3], f[4], f[5]))
                output.write("\n")
                n++
            }
        }
        output.flush()
        return n
    }

    /**
     * Petakan peristiwa UsbDebugLog.ev ke jenis log USB: attach, detach, permission, open, stall,
     * retry, gave-up, error. Null = tidak dicatat (peristiwa keputusan internal yang berisik).
     */
    fun usbKind(event: String, detail: String): String? = when (event) {
        "ATTACHED" -> "attach"
        "DETACHED" -> "detach"
        "usb-request-permission", "usb-cancel-dev" -> "permission"
        "connect-start", "connect-result", "first-frame" -> "open"
        "decision-stall" -> "stall"
        "decision-retry" -> "retry"
        "connect-gave-up" -> "gave-up"
        "camera-closed" -> if (detail.contains("error=null")) "closed" else "error"
        else -> null
    }
}
