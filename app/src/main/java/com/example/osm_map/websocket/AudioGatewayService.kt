package com.example.osm_map.websocket

import android.app.Service
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.lifecycle.LifecycleService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress

class AudioGatewayService : LifecycleService() {
    companion object {
        private const val TAG = "AudioGatewayService"
        private const val ACTION_START = "ACTION_START_AUDIO_GATEWAY"
        private const val ACTION_STOP = "ACTION_STOP_AUDIO_GATEWAY"
        const val UDP_PORT = 50505

        fun start(context: Context) {
            val intent = Intent(context, AudioGatewayService::class.java).apply {
                action = ACTION_START
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, AudioGatewayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    private val scope = CoroutineScope(Dispatchers.IO)
    private var serverJob: Job? = null
    private var socket: DatagramSocket? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startUdpGateway()
            ACTION_STOP -> stopUdpGateway()
        }
        return Service.START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        stopUdpGateway()
    }

    private fun startUdpGateway() {
        if (serverJob?.isActive == true) {
            Log.i(TAG, "UDP gateway déjà démarrée")
            return
        }

        serverJob = scope.launch {
            try {
                socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(UDP_PORT))
                }

                Log.i(TAG, "UDP gateway démarrée sur ${socket?.localSocketAddress}")

                val buffer = ByteArray(8192)
                while (isActive && socket?.isClosed == false) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket?.receive(packet)

                    val audioData = packet.data.copyOf(packet.length)
                    Log.d(TAG, "Trame UDP reçue ${packet.length} bytes depuis ${packet.address}:${packet.port}")

                    if (!WebSocketAudioService.relayAudioFrame(audioData)) {
                        Log.w(TAG, "Audio non relayé : WebSocket indisponible")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Erreur UDP gateway: ${e.message}", e)
            } finally {
                cleanupSocket()
            }
        }
    }

    private fun stopUdpGateway() {
        serverJob?.cancel()
        serverJob = null
        cleanupSocket()
        Log.i(TAG, "UDP gateway arrêtée")
    }

    private fun cleanupSocket() {
        socket?.close()
        socket = null
    }
}
