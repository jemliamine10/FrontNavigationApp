package com.example.osm_map.websocket

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresPermission
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground Service — maintient le process Android vivant en arrière-plan.
 * Toute la logique audio/WebSocket reste dans WebSocketAudioService (object).
 *
 * Usage :
 * CallForegroundService.start(context, "wss://mon-serveur.com/ws")
 * CallForegroundService.stop(context)
 */
class CallForegroundService : LifecycleService() {

    companion object {
        private const val CHANNEL_ID = "call_channel"
        private const val NOTIFICATION_ID = 1

        private const val ACTION_START = "ACTION_START"
        private const val ACTION_STOP = "ACTION_STOP"
        private const val EXTRA_URL = "EXTRA_URL"

        @RequiresApi(Build.VERSION_CODES.O)
        fun start(context: Context, url: String) {
            val intent = Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, url)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    private var notificationUpdateJob: Job? = null

    // DEBUG ENTRY POINT -- remove together with DebugCommandReceiver.kt
    private var debugReceiver: android.content.BroadcastReceiver? = null

    // ----------------------------------------------------------------
    // Cycle de vie
    // ----------------------------------------------------------------

    @RequiresApi(Build.VERSION_CODES.O)
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        // DEBUG ENTRY POINT -- remove together with DebugCommandReceiver.kt
        debugReceiver = DebugCommandReceiver.register(this)
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                startForeground(NOTIFICATION_ID, buildNotification())
                WebSocketAudioService.connect(url)
                // ✅ Lance le keep-alive notification pour éviter le kill par Android
                startNotificationKeepAlive()
            }
            ACTION_STOP -> {
                stopNotificationKeepAlive()
                WebSocketAudioService.disconnect()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        // ✅ START_STICKY : Android recrée le service si tué, sans Intent
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        stopNotificationKeepAlive()
        WebSocketAudioService.stopCall()
        // DEBUG ENTRY POINT -- remove together with DebugCommandReceiver.kt
        DebugCommandReceiver.unregister(this, debugReceiver)
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    // ----------------------------------------------------------------
    // Keep-alive notification (évite le kill par Android)
    // ----------------------------------------------------------------

    private fun startNotificationKeepAlive() {
        notificationUpdateJob = CoroutineScope(Dispatchers.Main).launch {
            while (isActive) {
                delay(30_000) // Toutes les 30 secondes
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(NOTIFICATION_ID, buildNotification())
            }
        }
    }

    private fun stopNotificationKeepAlive() {
        notificationUpdateJob?.cancel()
        notificationUpdateJob = null
    }

    // ----------------------------------------------------------------
    // Notification persistante
    // ----------------------------------------------------------------

    private fun buildNotification(): Notification {
        // Intent pour arrêter l'appel depuis la notification
        val stopIntent = Intent(this, CallForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Appel en cours")
            .setContentText("Communication active")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now) // Remplacer par ta propre icône
            .setOngoing(true)           // Non-dismissable par l'utilisateur
            .setSilent(true)            // Pas de son à chaque update
            .addAction(
                android.R.drawable.ic_delete,
                "Raccrocher",
                stopPendingIntent
            )
            .build()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Appel en cours",
            NotificationManager.IMPORTANCE_LOW  // IMPORTANCE_LOW = pas de son, pas de popup
        ).apply {
            description = "Notification d'appel actif"
            setShowBadge(false)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }
}