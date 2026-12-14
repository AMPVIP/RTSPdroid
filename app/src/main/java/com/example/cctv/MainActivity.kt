package com.example.cctv

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.SurfaceView
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : AppCompatActivity() {

    private lateinit var surfaceView: SurfaceView
    private lateinit var statusText: TextView
    private lateinit var toggleButton: Button
    private lateinit var profileSpinner: Spinner
    private var isStreaming = false

    private data class StreamProfile(
        val name: String,
        val width: Int,
        val height: Int,
        val fps: Int,
        val bitrate: Int
    )

    private val profiles = listOf(
        StreamProfile("Высокое 720p/30fps", 1280, 720, 30, 1_500_000),
        StreamProfile("Среднее 480p/15fps", 854, 480, 15, 800_000),
        StreamProfile("Низкое 360p/6fps", 640, 360, 6, 250_000)
    )

    private var selectedProfile = profiles[0]

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        surfaceView = SurfaceView(this)

        statusText = TextView(this).apply {
            text = "Не запущено"
            textSize = 16f
            setPadding(16, 16, 16, 16)
        }

        profileSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                profiles.map { it.name }
            )
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    selectedProfile = profiles[position]
                    if (isStreaming) {
                        statusText.text = "Качество выбрано. Нажмите «Стоп», затем «Старт» для применения."
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        toggleButton = Button(this).apply {
            text = "Старт"
            setOnClickListener { toggleServer() }
        }

        root.addView(surfaceView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(statusText)
        root.addView(profileSpinner)
        root.addView(toggleButton)
        setContentView(root)

        requestPermissionsIfNeeded()
    }

    private fun requestPermissionsIfNeeded() {
        val permissions = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 100)
        }
    }

    private fun hasPermissions(): Boolean {
        val base = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return base && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        }
        return base
    }

    private fun toggleServer() {
        if (isStreaming) stopServer() else startServer()
    }

    private fun startServer() {
        if (!hasPermissions()) {
            requestPermissionsIfNeeded()
            return
        }

        val intent = Intent(this, RtspService::class.java).apply {
            action = RtspService.ACTION_START
            putExtra(RtspService.EXTRA_WIDTH, selectedProfile.width)
            putExtra(RtspService.EXTRA_HEIGHT, selectedProfile.height)
            putExtra(RtspService.EXTRA_FPS, selectedProfile.fps)
            putExtra(RtspService.EXTRA_BITRATE, selectedProfile.bitrate)
        }
        ContextCompat.startForegroundService(this, intent)

        isStreaming = true
        toggleButton.text = "Стоп"
        val ip = getLocalIpAddress() ?: "0.0.0.0"
        statusText.text = "RTSP: rtsp://$ip:8554/ (${selectedProfile.name})"
    }

    private fun stopServer() {
        val intent = Intent(this, RtspService::class.java).apply {
            action = RtspService.ACTION_STOP
        }
        startService(intent)

        isStreaming = false
        toggleButton.text = "Старт"
        statusText.text = "Остановлено. Выберите качество и нажмите «Старт»."
    }

    private fun getLocalIpAddress(): String? {
        try {
            for (iface in NetworkInterface.getNetworkInterfaces()) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100) {
            if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                statusText.text = "Разрешения получены. Нажмите «Старт»"
            } else {
                statusText.text = "Необходимы разрешения для работы"
            }
        }
    }
}