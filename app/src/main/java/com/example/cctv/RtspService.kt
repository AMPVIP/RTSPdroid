package com.example.cctv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.pedro.common.ConnectChecker
import com.pedro.rtspserver.RtspServerStream

class RtspService : Service() {

    private var rtspServer: RtspServerStream? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    companion object {
        const val ACTION_START = "com.example.cctv.START"
        const val ACTION_STOP = "com.example.cctv.STOP"
        const val EXTRA_WIDTH = "width"
        const val EXTRA_HEIGHT = "height"
        const val EXTRA_FPS = "fps"
        const val EXTRA_BITRATE = "bitrate"
        private const val CHANNEL_ID = "rtsp_service_channel"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "RtspService"
    }

    private val connectChecker = object : ConnectChecker {
        override fun onConnectionStarted(url: String) {
            Log.d(TAG, "Клиент подключается: $url")
        }
        override fun onConnectionSuccess() {
            Log.d(TAG, "Клиент подключён")
        }
        override fun onConnectionFailed(reason: String) {
            Log.e(TAG, "Ошибка подключения: $reason")
        }
        override fun onDisconnect() {
            Log.d(TAG, "Клиент отключён")
        }
        override fun onAuthError() {}
        override fun onAuthSuccess() {}
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val width = intent.getIntExtra(EXTRA_WIDTH, 1280)
                val height = intent.getIntExtra(EXTRA_HEIGHT, 720)
                val fps = intent.getIntExtra(EXTRA_FPS, 30)
                val bitrate = intent.getIntExtra(EXTRA_BITRATE, 1_500_000)
                startStream(width, height, fps, bitrate)
            }
            ACTION_STOP -> {
                stopStream()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun startStream(width: Int, height: Int, fps: Int, bitrate: Int) {
        // 1. Запуск foreground service (необходимо до сбора данных)
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // 2. Получение WakeLock и WifiLock
        acquireLocks()

        // 3. Запуск RTSP-сервера
        rtspServer?.stopStream()
        rtspServer = RtspServerStream(this, 8554, connectChecker)

        val videoPrepared = rtspServer?.prepareVideo(
            width = width,
            height = height,
            fps = fps,
            bitrate = bitrate,
            rotation = 90
        ) ?: false

        val audioPrepared = rtspServer?.prepareAudio(44100, true, 128 * 1000) ?: false

        if (videoPrepared && audioPrepared) {
            // В фоновом режиме не вызываем startPreview, чтобы избежать проблем с Surface
            rtspServer?.startStream()
            Log.d(TAG, "RTSP-сервер запущен: ${width}x${height}@${fps}fps")
        } else {
            Log.e(TAG, "Ошибка подготовки: video=$videoPrepared, audio=$audioPrepared")
            stopStream()
        }
    }

    private fun stopStream() {
        rtspServer?.stopStream()
        rtspServer = null
        releaseLocks()
        stopForeground(true)
    }

    private fun acquireLocks() {
        // WakeLock: поддержание работы CPU
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "cctv:rtsp_wakelock"
        ).apply {
            acquire(24 * 60 * 60 * 1000L) // Максимум 24 часа, обновляется при необходимости
        }

        // WifiLock: предотвращение перехода Wi-Fi в режим энергосбережения
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wifiLock = wifiManager.createWifiLock(
            WifiManager.WIFI_MODE_FULL_HIGH_PERF,
            "cctv:wifi_lock"
        ).apply {
            acquire()
        }
    }

    private fun releaseLocks() {
        wakeLock?.let {
            if (it.isHeld) it.release()
        }
        wakeLock = null
        wifiLock?.let {
            if (it.isHeld) it.release()
        }
        wifiLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "RTSP Server",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Уведомление о работе RTSP-сервера"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, RtspService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("RTSP-сервер работает")
            .setContentText("Трансляция камеры в фоновом режиме")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Стоп", stopPendingIntent)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopStream()
        super.onDestroy()
    }
}