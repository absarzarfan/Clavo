package com.google.mediapipe.examples.objectdetection.utils

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.examples.objectdetection.BuildConfig
import com.google.mediapipe.examples.objectdetection.ObjectDetectorHelper
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Log lapangan: pencatatan sesi uji lapangan yang dimulai dan dihentikan sendiri oleh pengguna,
 * lalu diekspor sebagai CSV/TXT. TIDAK menyimpan gambar, lokasi (GPS), nama, atau alamat.
 *
 * Saat TIDAK mencatat, semua titik kait hanya memeriksa flag [active] (satu pembacaan volatile):
 * tidak ada berkas, thread, atau sensor. Titik kait bersifat pasif (hanya membaca) dan tidak
 * pernah melempar galat ke logika deteksi/webcam.
 *
 * Alur: peristiwa -> [BoundedLineQueue] (tanpa I/O) -> satu thread penulis (flush tiap 1 detik atau
 * tiap 20 baris) -> CSV di getExternalFilesDir/log_lapangan. TXT dibuat dari CSV saat berhenti.
 */
object FieldLogger {
    private const val TAG = "FieldLogger"
    const val SUBDIR = "log_lapangan"
    private const val QUEUE_CAPACITY = 2000
    private const val FLUSH_EVERY_LINES = 20
    private const val DEVICE_EVERY_TICKS = 5

    interface Listener {
        /** Dipanggil di thread utama setelah berkas selesai ditulis. [txt] null bila gagal dibuat. */
        fun onStopped(reason: FieldLogStateMachine.StopReason, csv: File, txt: File?)
    }

    @Volatile var active = false
        private set
    @Volatile var listener: Listener? = null

    private val lock = Any()
    private val sm = FieldLogStateMachine()
    private val queue = BoundedLineQueue<LogEvent>(QUEUE_CAPACITY)
    private val motion = MotionAggregator()
    private val modelByMode = ConcurrentHashMap<String, String>()

    private var executor: ScheduledExecutorService? = null
    private var appCtx: Context? = null
    private var csvFile: File? = null
    private var sensorThread: HandlerThread? = null
    private var sensorListener: SensorEventListener? = null
    @Volatile private var startElapsed = 0L
    private var tickCount = 0L

    // Hanya dipakai di thread penulis.
    private var writer: BufferedWriter? = null
    private var iso: SimpleDateFormat? = null

    // ------------------------------------------------------------------ kendali

    /** Mulai mencatat. false bila sudah mencatat. [mode]: "Camera"/"Webcam"/null. */
    fun start(ctx: Context, mode: String?, rotation: Int): Boolean {
        val app = ctx.applicationContext
        val file: File
        synchronized(lock) {
            if (!sm.start()) return false
            appCtx = app
            val dir = File(app.getExternalFilesDir(null) ?: app.filesDir, SUBDIR)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            var f = File(dir, "log_$stamp.csv")
            var n = 2
            while (f.exists()) f = File(dir, "log_${stamp}_${n++}.csv")
            file = f
            csvFile = f
            queue.drainTo(ArrayList())
            tickCount = 0
            startElapsed = SystemClock.elapsedRealtime()
            executor = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "FieldLogWriter").apply { isDaemon = true }
            }
            active = true
        }
        log("meta", "app", metaMessage(app, mode, rotation))
        log("aplikasi", "app", "log-mulai")
        startMotion(app)
        executor?.execute { openWriter(file) }
        executor?.scheduleWithFixedDelay({ tick() }, 1, 1, TimeUnit.SECONDS)
        return true
    }

    fun stop(reason: FieldLogStateMachine.StopReason = FieldLogStateMachine.StopReason.USER) {
        val ex: ScheduledExecutorService
        val file: File
        synchronized(lock) {
            if (!sm.stop(reason)) return
            ex = executor ?: return
            file = csvFile ?: return
        }
        queue.offer(
            LogEvent(
                System.currentTimeMillis(), elapsedMs(), "aplikasi", "app",
                FieldLogFormat.message("peristiwa" to "log-berhenti", "alasan" to reason.name.lowercase(Locale.ROOT))
            )
        )
        active = false
        stopMotion(quit = true)
        ex.execute {
            drain()
            try { writer?.close() } catch (e: Exception) { Log.w(TAG, "close: ${e.message}") }
            writer = null
            val txt = makeTxt(file)
            Handler(Looper.getMainLooper()).post { listener?.onStopped(reason, file, txt) }
        }
        ex.shutdown()
    }

    /** ms sejak log dimulai (0 bila tidak mencatat). */
    fun elapsedMs(): Long = if (active) SystemClock.elapsedRealtime() - startElapsed else 0L

    /** Log CSV terakhir di penyimpanan khusus aplikasi, atau null. */
    fun latestCsv(ctx: Context): File? {
        val app = ctx.applicationContext
        val dir = File(app.getExternalFilesDir(null) ?: app.filesDir, SUBDIR)
        return dir.listFiles { f -> f.name.startsWith("log_") && f.name.endsWith(".csv") }
            ?.maxByOrNull { it.name }
    }

    /** TXT pendamping [csv]; dibuat dari CSV bila belum ada. Panggil dari thread latar. */
    fun ensureTxt(csv: File): File? {
        val txt = File(csv.parentFile, csv.nameWithoutExtension + ".txt")
        return if (txt.exists() && txt.length() > 0) txt else makeTxt(csv)
    }

    private fun makeTxt(csv: File): File? = try {
        val txt = File(csv.parentFile, csv.nameWithoutExtension + ".txt")
        csv.reader(Charsets.UTF_8).use { r ->
            txt.writer(Charsets.UTF_8).use { w -> FieldLogFormat.csvToTxt(r, w) }
        }
        txt
    } catch (e: Exception) {
        Log.w(TAG, "TXT gagal: ${e.message}")
        null
    }

    // ------------------------------------------------------------------ titik kait pasif

    fun log(jenis: String, sumber: String, pesan: String) {
        if (!active) return
        try {
            queue.offer(LogEvent(System.currentTimeMillis(), SystemClock.elapsedRealtime() - startElapsed, jenis, sumber, pesan))
        } catch (_: Throwable) {
        }
    }

    /** Hasil deteksi selesai (dipanggil dari onResults fragmen; hanya membaca bundel). */
    fun detection(mode: String, bundle: ObjectDetectorHelper.ResultBundle) {
        if (!active) return
        try {
            val dets = bundle.results.firstOrNull()?.detections() ?: emptyList()
            val list = dets.mapNotNull { it.categories().firstOrNull() }
                .map { it.categoryName().ifEmpty { "#${it.index()}" } to it.score() }
            log("deteksi", mode, FieldLogFormat.detectionMessage(modelByMode[mode] ?: "?", bundle.inferenceTime, list))
        } catch (_: Throwable) {
        }
    }

    /** Peristiwa dari UsbDebugLog.ev; hanya jenis yang dipetakan yang dicatat. */
    fun usb(event: String, detail: String) {
        if (!active) return
        try {
            val kind = FieldLogFormat.usbKind(event, detail) ?: return
            log("usb", "webcam", FieldLogFormat.message("peristiwa" to kind, "asal" to event, "detail" to detail.take(200)))
        } catch (_: Throwable) {
        }
    }

    /** Model awal sebuah mode (tidak dicatat sebagai peristiwa). */
    fun modelSelected(mode: String, name: String) {
        modelByMode[mode] = name
    }

    /** Pengguna mengganti model. */
    fun modelChanged(mode: String, name: String) {
        modelByMode[mode] = name
        log("aplikasi", mode, FieldLogFormat.message("peristiwa" to "ganti-model", "model" to name))
    }

    fun rotationChanged(mode: String, degrees: Int) {
        log("aplikasi", mode, FieldLogFormat.message("peristiwa" to "putar", "sudut" to degrees))
    }

    fun tabChanged(tab: String) {
        log("aplikasi", "app", FieldLogFormat.message("peristiwa" to "pindah-tab", "ke" to tab))
    }

    fun appPause() {
        if (!active) return
        log("aplikasi", "app", "pause")
        stopMotion(quit = false)
    }

    fun appResume() {
        if (!active) return
        log("aplikasi", "app", "resume")
        appCtx?.let { startMotion(it) }
    }

    // ------------------------------------------------------------------ penulis (thread latar)

    private fun openWriter(file: File) {
        try {
            file.parentFile?.mkdirs()
            val w = BufferedWriter(OutputStreamWriter(FileOutputStream(file), Charsets.UTF_8))
            w.write(FieldLogFormat.CSV_HEADER)
            w.write("\n")
            w.flush()
            writer = w
            iso = FieldLogFormat.isoFormatter()
        } catch (e: Exception) {
            Log.w(TAG, "Gagal membuka berkas: ${e.message}")
            stop(FieldLogStateMachine.StopReason.ERROR)
        }
    }

    private fun tick() {
        try {
            if (!active) return
            tickCount++
            motion.summaryAndReset()?.let { log("gerak", "hp", it) }
            if (tickCount % DEVICE_EVERY_TICKS == 0L) appCtx?.let { log("perangkat", "hp", deviceMessage(it)) }
            drain()
        } catch (e: Exception) {
            Log.w(TAG, "tick: ${e.message}")
        }
    }

    private fun drain() {
        val w = writer ?: return
        val fmt = iso ?: return
        val events = ArrayList<LogEvent>()
        val dropped = queue.drainTo(events)
        if (dropped > 0) {
            events.add(
                LogEvent(
                    System.currentTimeMillis(), SystemClock.elapsedRealtime() - startElapsed, "aplikasi", "app",
                    FieldLogFormat.message("peristiwa" to "antrean-penuh", "dibuang" to dropped)
                )
            )
        }
        if (events.isEmpty()) return
        var limit = false
        try {
            var n = 0
            for (e in events) {
                val line = FieldLogFormat.csvLine(e, fmt)
                w.write(line)
                w.write("\n")
                if (synchronized(lock) { sm.addBytes(line.length + 1) }) limit = true
                if (++n % FLUSH_EVERY_LINES == 0) w.flush()
            }
            w.flush()
        } catch (e: Exception) {
            Log.w(TAG, "Tulis gagal: ${e.message}")
            stop(FieldLogStateMachine.StopReason.ERROR)
            return
        }
        if (limit && active) stop(FieldLogStateMachine.StopReason.LIMIT)
    }

    // ------------------------------------------------------------------ sampel

    private fun metaMessage(ctx: Context, mode: String?, rotation: Int): String {
        val models = ModelRepository.listModels(ctx)
        val selected = ModelRepository.resolveInitialModel(ctx, models)
        val sensors = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        return FieldLogFormat.message(
            "versionName" to BuildConfig.VERSION_NAME,
            "commit" to BuildConfig.GIT_SHA,
            "build" to BuildConfig.BUILD_TYPE,
            "hp" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "model_tersedia" to models.joinToString("|") { it.fileName },
            "model_terpilih" to (selected?.fileName ?: "-"),
            "mode" to (mode ?: "-"),
            "sudut" to rotation,
            "sensor_acc" to if (sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null) "ya" else "tidak",
            "sensor_gyro" to if (sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null) "ya" else "tidak",
            "batas_mb" to FieldLogStateMachine.DEFAULT_MAX_BYTES / (1024 * 1024)
        )
    }

    private fun deviceMessage(ctx: Context): String {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val tempTenths = i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            try {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                THERMAL_NAMES.getOrElse(pm.currentThermalStatus) { "?" }
            } catch (e: Exception) { "tidak-tersedia" }
        } else "tidak-tersedia"
        return FieldLogFormat.message(
            "baterai_persen" to pct,
            "suhu_c" to if (tempTenths == Int.MIN_VALUE) "?" else String.format(Locale.US, "%.1f", tempTenths / 10.0),
            "mengisi" to if (charging) "ya" else "tidak",
            "thermal" to thermal
        )
    }

    private val THERMAL_NAMES = listOf("NONE", "LIGHT", "MODERATE", "SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN")

    // ------------------------------------------------------------------ sensor gerak

    private fun startMotion(ctx: Context) {
        synchronized(lock) {
            if (sensorListener != null) return
            val mgr = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
            val thread = sensorThread ?: HandlerThread("FieldLogMotion").also { it.start(); sensorThread = it }
            val l = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    when (e.sensor.type) {
                        Sensor.TYPE_ACCELEROMETER -> motion.addAccel(e.values[0], e.values[1], e.values[2])
                        Sensor.TYPE_GYROSCOPE -> motion.addGyro(e.values[0], e.values[1], e.values[2])
                    }
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            val h = Handler(thread.looper)
            mgr.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { mgr.registerListener(l, it, SensorManager.SENSOR_DELAY_UI, h) }
            mgr.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { mgr.registerListener(l, it, SensorManager.SENSOR_DELAY_UI, h) }
            sensorListener = l
        }
    }

    private fun stopMotion(quit: Boolean) {
        synchronized(lock) {
            val l = sensorListener
            if (l != null) {
                (appCtx?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.unregisterListener(l)
                sensorListener = null
            }
            if (quit) {
                sensorThread?.quitSafely()
                sensorThread = null
            }
        }
    }
}
