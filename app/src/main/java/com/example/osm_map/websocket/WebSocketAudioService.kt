package com.example.osm_map.websocket

import android.Manifest
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import android.os.Build
import com.example.osm_map.websocket.data.TripService

/**
 * Service WebSocket audio — gère la connexion, le flux micro et le flux TTS.
 *
 * Utilise le micro et le haut-parleur intégrés de l'appareil (pas de forçage USB).
 *
 * Séquence audio :
 *  1. onOpen → initAudioOutput() → AudioTrack prêt pour jouer le TTS dès la connexion
 *  2. auth.status="waiting" → startCall() → initAudioInput() + startCapture()
 *  3. tts_start → ignoreMic=true (évite l'écho)
 *  4. tts_end   → ignoreMic=false
 */
object WebSocketAudioService {
    private const val TAG = "WebSocketAudioService"
    private var audioManager: AudioManager? = null

    // Taux d'échantillonnage pour le micro (envoi serveur)
    private const val MIC_SAMPLE_RATE   = 48000
    // Taux d'échantillonnage pour la lecture TTS (reçu du serveur — 22050 Hz d'après les logs)
    // On initialise à 22050 et on s'adapte si le serveur précise autre chose dans tts_start
    private var ttsSampleRate = 22050

    private const val CHANNEL_IN  = AudioFormat.CHANNEL_IN_MONO
    private const val CHANNEL_OUT = AudioFormat.CHANNEL_OUT_MONO
    private const val ENCODING    = AudioFormat.ENCODING_PCM_16BIT

    enum class State { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING }

    // ----------------------------------------------------------------
    // Callbacks publics → UI
    // ----------------------------------------------------------------

    var onTextReceived:    ((String) -> Unit)? = null
    var onStateChanged:    ((State) -> Unit)?  = null
    var onSpeakingChanged: ((Boolean) -> Unit)? = null
    var onEmotion:         ((String) -> Unit)?  = null

    // ----------------------------------------------------------------
    // État interne
    // ----------------------------------------------------------------

    private var isSpeaking = false
    private var silenceJob: Job? = null
    private const val SILENCE_TIMEOUT_MS = 600L

    /** Minuteur de réactivation du micro après tts_end (anti-écho). Doit être annulé/relancé
     *  à chaque nouveau tts_start/tts_end pour éviter qu'un minuteur périmé ne réactive le
     *  micro en pleine lecture TTS (voir bug ci-dessous). */
    private var ignoreMicResetJob: Job? = null

    /** Quand true : micro lu mais NON envoyé (serveur parle → anti-écho) */
    @Volatile private var ignoreMic = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val httpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var webSocket:      WebSocket?              = null
    private var serverUrl:      String                  = ""
    private var audioRecord:    AudioRecord?            = null
    private var audioTrack:     AudioTrack?             = null
    private var echoCanceler:   AcousticEchoCanceler?   = null
    private var noiseSuppressor: NoiseSuppressor?       = null

    private var captureJob:    Job?     = null
    private var isCallActive           = false  // micro actif
    private var isOutputReady          = false  // AudioTrack prêt

    private var reconnectAttempts = 0
    private var reconnectJob: Job? = null

    var currentState = State.DISCONNECTED
        set(value) { field = value; onStateChanged?.invoke(value) }

    val isConnected: Boolean
        get() = currentState == State.CONNECTED

    // ----------------------------------------------------------------
    // Connexion
    // ----------------------------------------------------------------

    fun connect(url: String) {
        if (currentState == State.CONNECTED || currentState == State.CONNECTING) return
        serverUrl = url
        reconnectAttempts = 0
        openWebSocket()
    }

    fun initAudioManager(context: android.content.Context) {
        audioManager = context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
    }

    private fun openWebSocket() {
        currentState = State.CONNECTING
        val request = Request.Builder().url(serverUrl).build()
        webSocket = httpClient.newWebSocket(request, listener)
    }

    fun disconnect() {
        reconnectJob?.cancel()
        stopSession()
        webSocket?.close(1000, "Déconnexion volontaire")
        webSocket = null
        currentState = State.DISCONNECTED
        reconnectAttempts = 0
    }

    // ----------------------------------------------------------------
    // Envoi
    // ----------------------------------------------------------------

    fun sendText(text: String): Boolean {
        if (currentState != State.CONNECTED) return false
        return webSocket?.send(text) ?: false
    }

    fun sendJson(map: Map<String, Any>) {
        webSocket?.send(JSONObject(map).toString())
    }

    fun relayAudioFrame(audioBytes: ByteArray): Boolean {
        if (currentState != State.CONNECTED || !isCallActive) return false
        return webSocket?.send(audioBytes.toByteString()) ?: false
    }

    // ----------------------------------------------------------------
    // Session
    // ----------------------------------------------------------------

    fun stopSession() {
        if (isCallActive) webSocket?.send("""{"type":"exit"}""")
        stopCall()
        stopAudioOutput()
    }

    // ----------------------------------------------------------------
    // Audio OUTPUT — initialisation dès la connexion pour jouer le TTS
    // ----------------------------------------------------------------

    /**
     * Initialise l'AudioTrack avec le haut-parleur de l'appareil.
     * Appelé dès que la WebSocket est ouverte (onOpen) pour être prêt
     * à lire le TTS d'accueil avant même l'authentification.
     */
    private fun initAudioOutput(sampleRate: Int = ttsSampleRate) {
        if (isOutputReady) return
        try {
            // ✅ Mode communication (requis pour l'AEC matériel du téléphone)
            audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
            // ✅ Forcer le haut-parleur (sinon le son sort par l'écouteur d'oreille)
            audioManager?.isSpeakerphoneOn = true

            val minBuffer  = AudioTrack.getMinBufferSize(sampleRate, CHANNEL_OUT, ENCODING)
            val bufferSize = minBuffer.coerceAtLeast(minBuffer * 4).coerceAtLeast(32768)

            audioTrack = AudioTrack(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA) // Force le haut-parleur principal
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(ENCODING)
                    .setChannelMask(CHANNEL_OUT)
                    .build(),
                bufferSize,
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE
            )

            if (audioTrack?.state == AudioTrack.STATE_INITIALIZED) {
                audioTrack?.play()
                isOutputReady = true
                Log.i(TAG, "🔊 AudioTrack prêt (${sampleRate}Hz) — haut-parleur intégré")
            } else {
                Log.e(TAG, "❌ AudioTrack init échouée (état=${audioTrack?.state})")
                audioTrack?.release(); audioTrack = null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Erreur AudioTrack: ${e.message}", e)
            audioTrack = null
        }
    }

    private fun stopAudioOutput() {
        isOutputReady = false
        audioTrack?.pause(); audioTrack?.flush()
        audioTrack?.stop(); audioTrack?.release()
        audioTrack = null
        audioManager?.isSpeakerphoneOn = false
        audioManager?.mode = AudioManager.MODE_NORMAL
    }

    /**
     * Coupe IMMÉDIATEMENT l'audio TTS en cours de lecture, sans détruire l'AudioTrack
     * (contrairement à stopAudioOutput). Utilisé pour le "barge-in" : le serveur a
     * détecté que l'utilisateur parle par-dessus l'agent et demande l'arrêt instantané
     * (message "tts_stop"), pour ne pas continuer à débiter l'audio déjà mis en file.
     */
    private fun stopPlaybackImmediately() {
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            if (audioTrack?.state == AudioTrack.STATE_INITIALIZED) {
                audioTrack?.play() // prêt à recevoir un prochain flux TTS
            }
        } catch (e: Exception) {
            Log.w(TAG, "stopPlaybackImmediately: ${e.message}")
        }
    }

    // ----------------------------------------------------------------
    // Audio INPUT — démarré seulement quand le serveur demande la voix
    // ----------------------------------------------------------------

    /**
     * Démarre la capture micro avec le micro intégré de l'appareil.
     * Appelé depuis LoginActivity sur auth.status="waiting",
     * ou depuis MainActivity après authentification.
     */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun startCall() {
        if (isCallActive) return
        if (currentState != State.CONNECTED) {
            Log.w(TAG, "startCall ignoré — pas connecté")
            return
        }
        isCallActive = true
        ignoreMic    = false

        // S'assurer que l'output est prêt (normalement déjà initialisé sur onOpen)
        if (!isOutputReady) initAudioOutput()

        initAudioInput()
        startCapture()

        Log.i(TAG, "🎙️ Micro démarré (${MIC_SAMPLE_RATE}Hz — micro intégré)")
    }

    fun stopCall() {
        if (!isCallActive) return
        isCallActive = false
        ignoreMic    = false
        captureJob?.cancel(); captureJob = null
        silenceJob?.cancel(); silenceJob = null
        ignoreMicResetJob?.cancel(); ignoreMicResetJob = null
        if (isSpeaking) { isSpeaking = false; onSpeakingChanged?.invoke(false) }

        echoCanceler?.release(); echoCanceler = null
        noiseSuppressor?.release(); noiseSuppressor = null
        audioRecord?.stop(); audioRecord?.release(); audioRecord = null

        Log.i(TAG, "Micro arrêté")
    }

    // ----------------------------------------------------------------
    // AudioRecord — micro intégré de l'appareil
    // ----------------------------------------------------------------

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun initAudioInput() {
        val bufferSize = AudioRecord.getMinBufferSize(MIC_SAMPLE_RATE, CHANNEL_IN, ENCODING)
            .coerceAtLeast(3200)

        // ✅ VOICE_COMMUNICATION active l'AEC (écho) natif d'Android
        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MIC_SAMPLE_RATE, CHANNEL_IN, ENCODING, bufferSize
        )

        val rec = audioRecord ?: return

        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceler = AcousticEchoCanceler.create(rec.audioSessionId)
            echoCanceler?.enabled = true
        }
        if (NoiseSuppressor.isAvailable()) {
            noiseSuppressor = NoiseSuppressor.create(rec.audioSessionId)
            noiseSuppressor?.enabled = true
        }

        if (rec.state == AudioRecord.STATE_INITIALIZED) {
            rec.startRecording()
            Log.i(TAG, "🎙️ AudioRecord initialisé (${MIC_SAMPLE_RATE}Hz)")
        } else {
            Log.e(TAG, "❌ AudioRecord non initialisé (état=${rec.state})")
        }
    }

    /**
     * Capture le micro et envoie les trames au serveur en Float32 mono 48kHz.
     *
     * Format attendu par le serveur (cf. test.html) :
     *   Float32Array mono 48kHz — chaque sample en float32 little-endian dans [-1.0, 1.0]
     *   Conversion : short (PCM16) / 32768f
     *
     * Si ignoreMic == true (TTS actif) : lit le buffer mais N'envoie PAS.
     */
    private fun startCapture() {
        captureJob = scope.launch {
            // On lit en ShortArray (Int16 PCM) pour convertir en Float32
            val shortBuf = ShortArray(1600) // 1600 shorts = 3200 bytes = ~16ms @ 48kHz
            while (isActive && isCallActive) {
                val samplesRead = audioRecord?.read(shortBuf, 0, shortBuf.size) ?: break
                if (samplesRead > 0 && currentState == State.CONNECTED && !ignoreMic) {
                    // ✅ Conversion PCM16 → Float32 ([-1.0, 1.0]) — format attendu par le serveur
                    val float32Bytes = ByteBuffer
                        .allocate(samplesRead * 4)          // 4 bytes par float
                        .order(ByteOrder.LITTLE_ENDIAN)     // little-endian comme JS
                        .also { buf ->
                            for (i in 0 until samplesRead) {
                                buf.putFloat(shortBuf[i] / 32768f)
                            }
                        }
                        .array()
                    webSocket?.send(float32Bytes.toByteString())
                }
            }
        }
    }

    // ----------------------------------------------------------------
    // Lecture audio TTS
    // ----------------------------------------------------------------

    private fun playAudio(bytes: ByteArray) {
        // Réinitialiser l'output si besoin (ex: après reconnexion)
        if (!isOutputReady) {
            initAudioOutput()
        }
        if (audioTrack?.state == AudioTrack.STATE_INITIALIZED) {
            audioTrack?.write(bytes, 0, bytes.size)
            onAudioChunkPlayed()
        } else {
            Log.w(TAG, "AudioTrack non prêt pour écriture")
        }
    }

    private fun onAudioChunkPlayed() {
        if (!isSpeaking) {
            isSpeaking = true
            onSpeakingChanged?.invoke(true)
        }
        silenceJob?.cancel()
        silenceJob = scope.launch {
            delay(SILENCE_TIMEOUT_MS)
            isSpeaking = false
            onSpeakingChanged?.invoke(false)
        }
    }

    // ----------------------------------------------------------------
    // WebSocket Listener
    // ----------------------------------------------------------------

    private val listener = object : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            Log.i(TAG, "WebSocket connecté")
            reconnectAttempts = 0
            currentState = State.CONNECTED
            // ✅ Init sortie audio immédiatement pour jouer le TTS d'accueil
            scope.launch(Dispatchers.Main) { initAudioOutput() }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val msg = try { JSONObject(text) } catch (e: Exception) {
                Log.w(TAG, "JSON invalide: $text"); return
            }

            // Toujours passer au AuthService pour welcome/auth/auth_transcript
            AuthService.parseServerMessage(msg)

            val type = msg.optString("type", "")

            when (type) {

                "welcome", "auth", "auth_transcript" -> {
                    // Déjà traité par AuthService ci-dessus
                }

                "transcript" -> {
                    val t = msg.optString("text", "")
                    if (t.isNotBlank()) { Log.d(TAG, "📝 transcript: $t"); onTextReceived?.invoke(t) }
                }

                "agent_text" -> {
                    val t = msg.optString("text", "")
                    if (t.isNotBlank()) { Log.d(TAG, "🤖 agent_text: $t"); onTextReceived?.invoke(t) }
                }

                // ── TTS : serveur parle ───────────────────────────────
                "tts_start" -> {
                    val rate = msg.optInt("sample_rate", ttsSampleRate)
                    val ch   = msg.optInt("channels", 1)
                    Log.d(TAG, "🔊 tts_start ${rate}Hz ch=$ch → ignoreMic=true")

                    // Si le serveur annonce un sample rate différent, recréer l'AudioTrack
                    if (rate != ttsSampleRate || !isOutputReady) {
                        ttsSampleRate = rate
                        stopAudioOutput()
                        scope.launch(Dispatchers.Main) { initAudioOutput(rate) }
                    }

                    // ⚠️ Annuler tout minuteur de réactivation programmé par un tts_end
                    // précédent : sinon, si un nouveau tts_start arrive pendant les 800ms
                    // de "grâce" post-tts_end, ce minuteur périmé remet ignoreMic=false
                    // EN PLEIN MILIEU de la nouvelle lecture TTS → le micro renvoie alors
                    // la voix de l'agent (sortie haut-parleur) au serveur, qui la prend
                    // pour de la parole utilisateur et relance une réponse → boucle
                    // d'écho auto-entretenue ("l'agent parle sans s'arrêter").
                    ignoreMicResetJob?.cancel()
                    ignoreMic = true
                    silenceJob?.cancel()
                    if (!isSpeaking) {
                        isSpeaking = true
                        onSpeakingChanged?.invoke(true)
                    }
                }

                "tts_end" -> {
                    Log.d(TAG, "🔇 tts_end")
                    // Délai avant de réactiver le micro : laisse le buffer AudioTrack se vider
                    // (comme source.onended dans test.html) pour éviter l'écho.
                    // On annule d'abord tout minuteur précédent pour ne jamais en avoir
                    // deux en vol (voir commentaire dans tts_start).
                    ignoreMicResetJob?.cancel()
                    ignoreMicResetJob = scope.launch {
                        delay(800L) // ~ latence AudioTrack (785ms d'après les logs)
                        ignoreMic = false
                        Log.d(TAG, "✅ ignoreMic=false (après drain AudioTrack)")
                    }
                    silenceJob?.cancel()
                    silenceJob = scope.launch {
                        delay(SILENCE_TIMEOUT_MS)
                        isSpeaking = false
                        onSpeakingChanged?.invoke(false)
                    }
                }

                // ── UI State Machine ─────────────────────────────────
                "mode" -> {
                    Log.d(TAG, "🔄 mode=${msg.optString("value")}")
                    DeliveryActionService.parseMode(msg)
                }

                "delivery_confirmation_done" -> {
                    Log.d(TAG, "📦 delivery_confirmation_done")
                    DeliveryActionService.parseDeliveryConfirmationDone(msg)
                }

                "external_control" -> {
                    Log.d(TAG, "🎮 external_control")
                    DeliveryActionService.parseExternalControl(msg)
                }
                
                "ask_photo_event" -> {
                    Log.d(TAG, "📸 ask_photo_event")
                    DeliveryActionService.onAskPhoto?.invoke()
                }


                // ── Keepalive ─────────────────────────────────────────
                "pong" -> Log.d(TAG, "🏓 pong")

                // ── Fin de session ────────────────────────────────────
                "bye" -> {
                    Log.i(TAG, "👋 bye → fermeture")
                    webSocket.close(1000, "bye")
                    currentState = State.DISCONNECTED
                }

                // ── Compat / legacy ───────────────────────────────────
                "interrupted"  -> Log.d(TAG, "⛔ interrupted")

                // ── Barge-in : le serveur a détecté que l'utilisateur parle
                // par-dessus l'agent (voir pipeline_service_ws.py::_interrupt_assistant)
                // et demande l'arrêt IMMÉDIAT de la lecture TTS en cours, sans
                // attendre le tts_end normal. Sans ce câblage, l'audio déjà en
                // file continuait à jouer par-dessus la nouvelle question du
                // livreur — contribuant à l'impression d'un agent qui "parle
                // sans s'arrêter". "tts_stop_now" est conservé pour compat avec
                // un éventuel ancien protocole serveur.
                "tts_stop", "tts_stop_now" -> {
                    Log.d(TAG, "⏹ $type reçu — arrêt immédiat du TTS (barge-in)")
                    ignoreMicResetJob?.cancel()
                    stopPlaybackImmediately()
                    ignoreMic = false
                    silenceJob?.cancel()
                    if (isSpeaking) { isSpeaking = false; onSpeakingChanged?.invoke(false) }
                }

                "error"        -> Log.e(TAG, "❌ Erreur serveur: $text")

                "trips" -> {
                    Log.d(TAG, "📦 Liste des trips (nouveau format)")
                    TripService.parseTripsNotification(msg)
                }

                "update_delivery_status" -> {
                    val id     = msg.optString("id", "")
                    val status = msg.optString("status", "")
                    if (id.isNotBlank() && status.isNotBlank()) {
                        TripService.updateStatus(id, status)
                        Log.d(TAG, "🔄 Trip $id mis à jour → status=$status")
                    } else {
                        Log.w(TAG, "⚠️ update_delivery_status : id ou status manquant")
                    }
                }
                "notification" -> {
                    if (msg.optString("notification_type") == "trips_list") {
                        val data = msg.optJSONObject("data") ?: return
                        TripService.parseTripsNotification(data)
                    }
                }

                else -> Log.d(TAG, "📨 Non géré: $text")
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            // Données audio TTS PCM16 Int → AudioTrack
            playAudio(bytes.toByteArray())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            Log.i(TAG, "closing code=$code reason=$reason")
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            Log.i(TAG, "fermé code=$code - $reason")
            ignoreMic = false
            stopAudioOutput()
            if (code != 1000 && currentState != State.DISCONNECTED) scheduleReconnect()
            else currentState = State.DISCONNECTED
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.e(TAG, "erreur: ${t.javaClass.simpleName} - ${t.message}")
            ignoreMic = false
            stopAudioOutput()
            scheduleReconnect()
        }
    }

    // ----------------------------------------------------------------
    // Reconnexion exponentielle
    // ----------------------------------------------------------------

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val delayMs = (1000L * (1 shl reconnectAttempts.coerceAtMost(4))).coerceAtMost(30_000L)
            Log.i(TAG, "🔁 Reconnexion dans ${delayMs}ms (tentative ${reconnectAttempts + 1})")
            delay(delayMs)
            reconnectAttempts++
            currentState = State.RECONNECTING
            openWebSocket()
        }
    }
}