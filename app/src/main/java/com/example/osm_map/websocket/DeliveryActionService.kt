package com.example.osm_map.websocket

import android.util.Log
import com.example.osm_map.websocket.data.TripService
import org.json.JSONObject

/**
 * Gère les commandes serveur liées aux livraisons et expose des callbacks
 * pour que MainActivity exécute les actions UI correspondantes.
 *
 * Protocole serveur (cf. .md) :
 *
 * ← Serveur envoie :
 *   {"type":"mode","value":"pipeline"}                          → UI normale
 *   {"type":"mode","value":"delivery_confirmation"}             → demander photo
 *   {"type":"delivery_confirmation_done","success":bool,"custom_reason":"..."} → résultat
 *
 * → Client envoie :
 *   {"type":"event","content":"arrived"}      → livreur arrivé
 *   {"type":"photo","success":true}           → photo prise
 *   {"type":"exit"}                           → abandon / quitter
 *   {"type":"ping"}                           → keepalive (→ pong)
 */
object DeliveryActionService {
    private const val TAG = "DeliveryActionService"

    // ----------------------------------------------------------------
    // Callbacks → MainActivity les implémente
    // ----------------------------------------------------------------

    /** Démarrer la navigation vers le trip donné */
    var onStartNavigation: ((tripId: String) -> Unit)? = null

    /** Arrêter la navigation en cours */
    var onStopNavigation: (() -> Unit)? = null

    /** Recentrer la carte */
    var onRecenter: (() -> Unit)? = null

    /** Afficher la liste des livraisons sur la carte */
    var onShowDeliveriesList: (() -> Unit)? = null

    /** Ouvrir la liste complète des instructions turn-by-turn */
    var onShowTurnByTurn: (() -> Unit)? = null

    /** Marquer un trip comme livré */
    var onMarkDelivered: ((tripId: String) -> Unit)? = null

    /** Marquer un trip comme échoué */
    var onMarkFailed: ((tripId: String) -> Unit)? = null

    /**
     * Vrai pendant que PhotoCaptureActivity est au premier plan (preuve de
     * livraison en cours). Ajouté (2026-09-18) pour que la commande vocale
     * "show me the map"/"recenter" (voir onRecenter, MainActivity) ne
     * ferme jamais cet écran par accident et n'abandonne pas une photo en
     * cours -- PhotoCaptureActivity le met à jour dans ses propres
     * onResume()/onPause().
     */
    var isPhotoCaptureActive: Boolean = false

    /**
     * Le serveur demande une preuve de livraison (mode = delivery_confirmation).
     * L'UI doit ouvrir PhotoCaptureActivity.
     */
    var onAskPhoto: (() -> Unit)? = null

    /**
     * Résultat de la confirmation de livraison (delivery_confirmation_done).
     * @param success true si la livraison est validée
     * @param reason  message explicatif (optionnel)
     */
    var onDeliveryConfirmationDone: ((success: Boolean, reason: String?) -> Unit)? = null

    /**
     * Mode UI reçu du serveur ("pipeline" ou "delivery_confirmation").
     * Peut être utilisé pour mettre à jour l'état global de l'UI.
     */
    var onModeChanged: ((mode: String) -> Unit)? = null

    // ----------------------------------------------------------------
    // Parsing — appelé depuis WebSocketAudioService.onMessage
    // ----------------------------------------------------------------

    /**
     * Gère {"type":"mode","value":"pipeline"|"delivery_confirmation"}
     * C'est le point d'entrée principal du serveur pour piloter l'UI.
     */
    fun parseMode(msg: JSONObject) {
        val value = msg.optString("value", "")
        Log.d(TAG, "mode: $value")

        onModeChanged?.invoke(value)

        when (value) {
            "pipeline" -> {
                // Mode normal : UI de navigation standard
                Log.d(TAG, "▶ Mode pipeline — UI navigation normale")
            }
            "delivery_confirmation" -> {
                // Mode delivery_confirmation reçu — la caméra sera ouverte UNIQUEMENT
                // via "ask_photo_event" (envoyé séparément par le serveur).
                // Ce message sert uniquement à notifier un changement d'état UI.
                Log.d(TAG, "📋 Mode delivery_confirmation — en attente de ask_photo_event")
            }
            else -> Log.w(TAG, "Mode inconnu: $value")
        }
    }

    /**
     * Gère {"type":"delivery_confirmation_done","success":bool,"custom_reason":"..."}
     */
    fun parseDeliveryConfirmationDone(msg: JSONObject) {
        val success = msg.optBoolean("success", false)
        val reason  = msg.optString("custom_reason", "").ifBlank { null }

        Log.d(TAG, "delivery_confirmation_done: success=$success reason=$reason")
        onDeliveryConfirmationDone?.invoke(success, reason)
    }

    /**
     * Gère {"type":"external_control","action":"..."}
     * Permet au serveur de piloter directement la navigation et l'UI (hors photo).
     */
    fun parseExternalControl(msg: JSONObject) {
        val action = msg.optString("action", "")
        Log.d(TAG, "external_control action: $action")

        when (action) {
            "com.avvc.maps.action.START_NAVIGATION" -> {
                val extras = msg.optJSONObject("extras")
                val tripId = extras?.optString("id", "") ?: ""
                Log.d(TAG, "START_NAVIGATION reçu (tripId='$tripId')")
                
                if (onStartNavigation != null) {
                    onStartNavigation?.invoke(tripId)
                } else {
                    Log.w(TAG, "❌ onStartNavigation est null (MainActivity en arrière-plan ou détruite ?)")
                }
            }
            "com.avvc.maps.action.STOP_NAVIGATION" -> onStopNavigation?.invoke()
            "com.avvc.maps.action.RECENTER" -> onRecenter?.invoke()
            "com.avvc.maps.action.SHOW_DELIVERIES_LIST" -> onShowDeliveriesList?.invoke()
            "com.avvc.maps.action.SHOW_TURN_BY_TURN" -> onShowTurnByTurn?.invoke()
            // MARK_DELIVERED / MARK_FAILED delibemment non gerees ici : voir
            // session_progress_notes.md -- confirmer une livraison par la
            // voix AVANT que l'arrivee soit detectee ne doit pas etre
            // possible. La confirmation vocale reelle passe deja par
            // DeliveryConfirmationHandler (yes/no + code de raison) une
            // fois l'arrivee detectee ; onMarkDelivered/onMarkFailed
            // restent definis ci-dessus pour un usage futur eventuel, mais
            // rien ne doit les invoquer via external_control pour l'instant.
            else -> Log.w(TAG, "Action external_control inconnue: $action")
        }
    }

    // ----------------------------------------------------------------
    // Émission vers le serveur (protocole exact du .md)
    // ----------------------------------------------------------------

    /**
     * Le livreur est arrivé à destination.
     * Payload: {"type":"event","content":"arrived"}
     */
    fun sendArrived() {
        WebSocketAudioService.sendJson(
            mapOf(
                "type"    to "event",
                "content" to "arrived"
            )
        )
        Log.d(TAG, "→ event:arrived")
    }

    /**
     * La photo a été prise avec succès.
     * Payload: {"type":"photo","success":true}   ← format attendu par le serveur (cf. test.html)
     */
    fun sendPhotoTaken() {
        WebSocketAudioService.sendJson(
            mapOf(
                "type"    to "photo",
                "success" to true
            )
        )
        Log.d(TAG, "→ photo success=true")
    }

    /**
     * La photo a échoué / annulée.
     * Payload: {"type":"photo","success":false}  ← format attendu par le serveur (cf. test.html)
     */
    fun sendPhotoFailed() {
        WebSocketAudioService.sendJson(
            mapOf(
                "type"    to "photo",
                "success" to false
            )
        )
        Log.d(TAG, "→ photo success=false")
    }

    /**
     * Ping keepalive.
     * Payload: {"type":"ping"}  (le serveur répond {"type":"pong"})
     */
    fun sendPing() {
        WebSocketAudioService.sendJson(mapOf("type" to "ping"))
        Log.d(TAG, "→ ping")
    }

    // ----------------------------------------------------------------
    // Reset
    // ----------------------------------------------------------------

    fun reset() {
        onStartNavigation          = null
        onStopNavigation           = null
        onRecenter                 = null
        onShowDeliveriesList       = null
        onShowTurnByTurn           = null
        onMarkDelivered            = null
        onMarkFailed               = null
        onAskPhoto                 = null
        onDeliveryConfirmationDone = null
        onModeChanged              = null
        isPhotoCaptureActive       = false
        Log.d(TAG, "DeliveryActionService réinitialisé")
    }
}