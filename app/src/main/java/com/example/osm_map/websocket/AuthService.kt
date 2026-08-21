package com.example.osm_map.websocket

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Service d'authentification vocale.
 *
 * Protocole serveur (cf. .md) :
 *   1. Serveur → {"type":"welcome"}
 *   2. Serveur → {"type":"auth","status":"waiting"}  → démarrer micro
 *   3a. Succès  → {"type":"auth","status":"ok"}
 *   3b. Échec   → {"type":"auth","status":"failed"} ou {"type":"auth","status":"error","message":"..."}
 *
 * Les messages {"type":"auth_transcript","text":"..."} affichent ce que le serveur entend en live.
 */
object AuthService {
    private const val TAG = "AuthService"
    private const val AUTH_TIMEOUT_MS = 30_000L // 30 s — la reconnaissance vocale peut prendre du temps

    enum class State { IDLE, WAITING, SUCCESS, FAILED, TIMEOUT }

    var state: State = State.IDLE
        private set

    // ----------------------------------------------------------------
    // Callbacks → UI les implémente
    // ----------------------------------------------------------------

    /**
     * Le serveur est prêt et attend la voix du livreur.
     * → Démarrer le micro et afficher "Authentification en cours..."
     */
    var onAuthWaiting: (() -> Unit)? = null

    /**
     * Authentification réussie.
     * → Passer à MainActivity.
     */
    var onAuthSuccess: (() -> Unit)? = null

    /**
     * Authentification échouée ou erreur.
     * @param message explication affichable à l'utilisateur.
     */
    var onAuthFailed: ((message: String) -> Unit)? = null

    /**
     * Transcript en temps réel de ce que le serveur entend (speech-to-text intermédiaire).
     * Optionnel — peut être affiché dans l'UI pour feedback.
     */
    var onAuthTranscript: ((text: String) -> Unit)? = null

    private var timeoutJob: Job? = null

    // ----------------------------------------------------------------
    // Parsing — appelé depuis WebSocketAudioService.onMessage
    // ----------------------------------------------------------------

    /**
     * Reçoit tous les messages JSON du serveur.
     * Traite les types : "welcome", "auth", "auth_transcript".
     */
    fun parseServerMessage(json: JSONObject) {
        when (json.optString("type")) {
            "welcome" -> handleWelcome()
            "auth"    -> handleAuth(json)
            "auth_transcript" -> {
                val text = json.optString("text", "")
                if (text.isNotBlank()) {
                    Log.d(TAG, "🎤 auth_transcript: $text")
                    onAuthTranscript?.invoke(text)
                }
            }
        }
    }

    // ----------------------------------------------------------------
    // Handlers internes
    // ----------------------------------------------------------------

    private fun handleWelcome() {
        Log.d(TAG, "👋 welcome reçu — session initialisée")
        // Le serveur va envoyer auth.status=waiting juste après
        // On peut préparer l'UI ici si nécessaire
    }

    private fun handleAuth(json: JSONObject) {
        val status  = json.optString("status", "")
        val message = json.optString("message", "").ifBlank { null }

        Log.d(TAG, "📩 auth.status=$status message=$message")

        when (status) {
            "waiting" -> {
                state = State.WAITING
                Log.d(TAG, "🎤 Serveur en attente de la voix — démarrage micro")
                startAuthTimeout()
                onAuthWaiting?.invoke()
            }
            "ok" -> {
                cancelAuthTimeout()
                state = State.SUCCESS
                Log.d(TAG, "✅ Authentification réussie")
                onAuthSuccess?.invoke()
            }
            "failed" -> {
                cancelAuthTimeout()
                state = State.FAILED
                Log.w(TAG, "❌ Authentification échouée")
                onAuthFailed?.invoke(message ?: "Authentification refusée. Réessayez.")
            }
            "error" -> {
                cancelAuthTimeout()
                state = State.FAILED
                Log.e(TAG, "❌ Erreur auth: $message")
                onAuthFailed?.invoke(message ?: "Erreur d'authentification.")
            }
            else -> Log.d(TAG, "📩 auth.status inconnu: $status")
        }
    }

    // ----------------------------------------------------------------
    // Timeout
    // ----------------------------------------------------------------

    private fun startAuthTimeout() {
        cancelAuthTimeout()
        timeoutJob = CoroutineScope(Dispatchers.Main).launch {
            delay(AUTH_TIMEOUT_MS)
            if (state == State.WAITING) {
                Log.w(TAG, "⏱️ Timeout authentification")
                state = State.TIMEOUT
                onAuthFailed?.invoke("Le serveur ne répond pas. Vérifiez votre connexion.")
            }
        }
    }

    private fun cancelAuthTimeout() {
        timeoutJob?.cancel()
        timeoutJob = null
    }

    // ----------------------------------------------------------------
    // Reset
    // ----------------------------------------------------------------

    /**
     * Réinitialise l'état (à appeler en cas de déconnexion ou logout).
     */
    fun reset() {
        cancelAuthTimeout()
        state = State.IDLE
        onAuthWaiting  = null
        onAuthSuccess  = null
        onAuthFailed   = null
        onAuthTranscript = null
        DeliveryActionService.reset()
    }
}