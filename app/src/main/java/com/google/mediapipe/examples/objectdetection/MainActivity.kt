/*
 * Copyright 2022 The TensorFlow Authors. All Rights Reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.mediapipe.examples.objectdetection

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.mediapipe.examples.objectdetection.utils.FieldLogShare
import com.google.mediapipe.examples.objectdetection.utils.FieldLogStateMachine
import com.google.mediapipe.examples.objectdetection.utils.FieldLogger
import java.io.File
import java.util.Locale
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.setupWithNavController
import com.google.mediapipe.examples.objectdetection.databinding.ActivityMainBinding
import com.google.mediapipe.examples.objectdetection.utils.DetectionPrefs
import com.google.mediapipe.examples.objectdetection.utils.RotatableScreen
import com.google.mediapipe.examples.objectdetection.utils.SplashInfo
import com.google.mediapipe.examples.objectdetection.utils.UsbDebugLog // TEMP-ClavoUSB
import com.google.mediapipe.tasks.vision.core.RunningMode

/**
 * Main entry point into our app. This app follows the single-activity pattern, and all
 * functionality is implemented in the form of fragments.
 */

class MainActivity : AppCompatActivity() {

    private lateinit var activityMainBinding: ActivityMainBinding

    private val viewModel: MainViewModel by viewModels()
    private lateinit var detectorHelper: ObjectDetectorHelper


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.google.mediapipe.examples.objectdetection.utils.GeoLog.active = intent?.getBooleanExtra("clavo_geo", false) ?: false // TEMP-ClavoGeo
        com.google.mediapipe.examples.objectdetection.utils.LatencyRecorder.init(applicationContext) // TEMP-ClavoLat
        if (savedInstanceState == null) com.google.mediapipe.examples.objectdetection.utils.LatencyRecorder.activity("App", "app_dibuka") // TEMP-ClavoLat
        UsbDebugLog.logProcessStart(applicationContext, intent, savedInstanceState != null) // TEMP-ClavoUSB
        if (savedInstanceState == null) UsbDebugLog.logSession(this) // TEMP-ClavoUSB
        activityMainBinding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(activityMainBinding.root)


        val navHostFragment =
            supportFragmentManager.findFragmentById(R.id.fragment_container) as NavHostFragment
        val navController = navHostFragment.navController
        activityMainBinding.navigation.setupWithNavController(navController)
        activityMainBinding.navigation.setOnNavigationItemReselectedListener {
            // ignore the reselection
        }

        // Header "Putar" button: shown on Camera and Webcam only; its label always follows the
        // stored rotation of the active tab (also after a tab change or activity re-creation).
        navController.addOnDestinationChangedListener { _, destination, _ ->
            refreshRotateButton()
            FieldLogger.tabChanged(runCatching { resources.getResourceEntryName(destination.id) }.getOrDefault("?"))
        }
        setupLogButton()
        activityMainBinding.btnRotateHeader.setOnClickListener {
            val screen = navHostFragment.childFragmentManager.primaryNavigationFragment as? RotatableScreen
            if (screen != null) {
                setRotateLabel(screen.rotateNext())
            }
        }
        refreshRotateButton()
        if (savedInstanceState == null) showInfoOverlay()
    }

    // Version/credit overlay for ~1.5 s right after the system splash (cold start only). Purely a
    // view on top of the content: it does not touch detection or webcam code and ignores touches.
    private fun showInfoOverlay() {
        val root = activityMainBinding.root as android.view.ViewGroup
        val overlay = layoutInflater.inflate(R.layout.view_info_overlay, root, false)
        val models = try { assets.list("models")?.toList() ?: emptyList() } catch (e: java.io.IOException) { emptyList() }
        overlay.findViewById<android.widget.TextView>(R.id.info_line1).text = SplashInfo.line1(BuildConfig.VERSION_NAME)
        overlay.findViewById<android.widget.TextView>(R.id.info_line2).text =
            SplashInfo.line2(BuildConfig.GIT_SHA, BuildConfig.BUILD_TYPE, BuildConfig.BUILD_TIME)
        overlay.findViewById<android.widget.TextView>(R.id.info_line3).text = SplashInfo.line3(models)
        overlay.findViewById<android.widget.TextView>(R.id.info_footer).text = SplashInfo.FOOTER
        overlay.elevation = 100f
        root.addView(overlay)
        overlay.postDelayed({
            overlay.animate().alpha(0f).setDuration(250).withEndAction { root.removeView(overlay) }.start()
        }, 1500)
    }

    private fun currentRotationMode(): String? {
        val navHostFragment =
            supportFragmentManager.findFragmentById(R.id.fragment_container) as? NavHostFragment ?: return null
        return when (navHostFragment.navController.currentDestination?.id) {
            R.id.camera_fragment -> DetectionPrefs.MODE_CAMERA
            R.id.webcam_fragment -> DetectionPrefs.MODE_WEBCAM
            else -> null
        }
    }

    // Shows the button with the stored rotation of the active tab, or hides it on other screens.
    fun refreshRotateButton() {
        val mode = currentRotationMode()
        if (mode == null) {
            activityMainBinding.btnRotateHeader.visibility = View.GONE
            return
        }
        activityMainBinding.btnRotateHeader.visibility = View.VISIBLE
        setRotateLabel(DetectionPrefs.getRotation(applicationContext, mode))
    }

    private fun setRotateLabel(degrees: Int) {
        activityMainBinding.txtRotateHeader.text = "${degrees}°"
        activityMainBinding.btnRotateHeader.contentDescription = "Putar tampilan, $degrees derajat"
    }

    // ---- Log lapangan: tombol header, penghitung waktu, dialog ekspor ----
    private val logHandler = Handler(Looper.getMainLooper())
    private val logTicker = object : Runnable {
        override fun run() {
            if (!FieldLogger.active) return
            val s = FieldLogger.elapsedMs() / 1000
            activityMainBinding.txtLogHeader.text = String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
            logHandler.postDelayed(this, 1000)
        }
    }

    private val logListener = object : FieldLogger.Listener {
        override fun onStopped(reason: FieldLogStateMachine.StopReason, csv: File, txt: File?) {
            if (isFinishing || isDestroyed) return
            refreshLogButton()
            when (reason) {
                FieldLogStateMachine.StopReason.LIMIT -> Toast.makeText(this@MainActivity, R.string.log_batas, Toast.LENGTH_LONG).show()
                FieldLogStateMachine.StopReason.ERROR -> Toast.makeText(this@MainActivity, R.string.log_galat, Toast.LENGTH_LONG).show()
                else -> {}
            }
            showLogDialog(csv)
        }
    }

    private fun setupLogButton() {
        FieldLogger.listener = logListener
        activityMainBinding.btnLogHeader.setOnClickListener {
            if (FieldLogger.active) {
                FieldLogger.stop()
            } else {
                val mode = currentRotationMode()
                val label = when (mode) {
                    DetectionPrefs.MODE_CAMERA -> "Camera"
                    DetectionPrefs.MODE_WEBCAM -> "Webcam"
                    else -> null
                }
                val rot = if (mode != null) DetectionPrefs.getRotation(applicationContext, mode) else 0
                if (FieldLogger.start(this, label, rot)) Toast.makeText(this, R.string.log_dimulai, Toast.LENGTH_SHORT).show()
                refreshLogButton()
            }
        }
        activityMainBinding.btnLogHeader.setOnLongClickListener {
            if (FieldLogger.active) return@setOnLongClickListener true
            val last = FieldLogger.latestCsv(this)
            if (last == null) Toast.makeText(this, R.string.log_belum_ada, Toast.LENGTH_SHORT).show() else showLogDialog(last)
            true
        }
        refreshLogButton()
    }

    private fun refreshLogButton() {
        val b = activityMainBinding
        logHandler.removeCallbacks(logTicker)
        if (FieldLogger.active) {
            b.imgLogHeader.setImageResource(R.drawable.ic_log_stop)
            b.btnLogHeader.contentDescription = getString(R.string.log_cd_berhenti)
            logTicker.run()
        } else {
            b.imgLogHeader.setImageResource(R.drawable.ic_log_start)
            b.txtLogHeader.text = getString(R.string.log_label)
            b.btnLogHeader.contentDescription = getString(R.string.log_cd_mulai)
        }
    }

    private fun showLogDialog(csv: File) {
        val kb = (csv.length() + 1023) / 1024
        AlertDialog.Builder(this)
            .setTitle(R.string.log_dialog_judul)
            .setMessage("${csv.nameWithoutExtension}\n$kb KB")
            .setPositiveButton(R.string.log_bagikan_csv) { _, _ -> shareLog(csv, "text/csv", false) }
            .setNegativeButton(R.string.log_bagikan_txt) { _, _ -> shareLog(csv, "text/plain", true) }
            .setNeutralButton(R.string.log_tutup, null)
            .show()
    }

    // TXT dibuat dari CSV di thread latar bila belum ada; berbagi dilakukan di thread utama.
    private fun shareLog(csv: File, mime: String, txt: Boolean) {
        Thread {
            val file = if (txt) FieldLogger.ensureTxt(csv) else csv
            runOnUiThread {
                if (file == null || isFinishing || isDestroyed) {
                    Toast.makeText(this, R.string.log_gagal_bagikan, Toast.LENGTH_SHORT).show()
                } else {
                    try {
                        FieldLogShare.share(this, file, mime)
                    } catch (e: Exception) {
                        Log.w("MainActivity", "share gagal: ${e.message}")
                        Toast.makeText(this, R.string.log_gagal_bagikan, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        refreshRotateButton()
        FieldLogger.appResume()
        refreshLogButton()
    }

    override fun onPause() {
        FieldLogger.appPause()
        super.onPause()
    }

    override fun onDestroy() {
        logHandler.removeCallbacks(logTicker)
        if (FieldLogger.listener === logListener) FieldLogger.listener = null
        super.onDestroy()
    }

    // launchMode=singleTask: a USB_DEVICE_ATTACHED while the app is open lands here instead of
    // creating a new instance. Nothing is reset on purpose; UsbManager grants permission itself.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra("clavo_geo")) com.google.mediapipe.examples.objectdetection.utils.GeoLog.active = intent.getBooleanExtra("clavo_geo", false) // TEMP-ClavoGeo
        UsbDebugLog.d("MainActivity.onNewIntent action=${intent.action}") // TEMP-ClavoUSB
    }

    override fun onBackPressed() {
        finish()
    }
}