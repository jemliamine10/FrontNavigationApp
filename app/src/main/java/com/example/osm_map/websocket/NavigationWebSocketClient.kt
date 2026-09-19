package com.example.osm_map.websocket

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

// ---------------------------------------------------------------------------
// Modèles de données pour la communication WebSocket
// ---------------------------------------------------------------------------

data class Coordinate(
    @SerializedName("latitude") val latitude: Double,
    @SerializedName("longitude") val longitude: Double
)

data class DestinationInfo(
    @SerializedName("name") val name: String,
    @SerializedName("latitude") val latitude: Double,
    @SerializedName("longitude") val longitude: Double,
    @SerializedName("status") val status: String, // "pending", "current", "delivered", "failed"
    @SerializedName("index") val index: Int
)

data class GeoJsonGeometry(
    @SerializedName("type") val type: String = "LineString",
    @SerializedName("coordinates") val coordinates: List<List<Double>> // [[lon, lat], ...]
)

// Messages Sortants (Client -> Serveur)
data class GpsUpdateMessage(
    val type: String = "gps_update",
    val latitude: Double,
    val longitude: Double,
    val timestamp: String
)

data class AddDestinationMessage(
    val type: String = "add_destination",
    val name: String,
    val latitude: Double,
    val longitude: Double
)

data class StartNavigationMessage(
    val type: String = "start_navigation"
)

data class StopNavigationMessage(
    val type: String = "stop_navigation"
)

data class ConfirmDeliveryMessage(
    val type: String = "confirm_delivery",
    val success: Boolean
)

data class GetMapStateMessage(
    val type: String = "get_map_state"
)

data class ClearDestinationsMessage(
    val type: String = "clear_destinations"
)

// Messages Entrants (Serveur -> Client)
data class MapStateResponse(
    val driver_position: Coordinate?,
    val destinations: List<DestinationInfo>,
    val current_destination_index: Int?
)

// Une manoeuvre a venir, pour l'affichage complet virage-par-virage (liste
// TurnByTurnSheet) -- distinct de NavigationUpdateResponse qui ne porte
// que la manoeuvre COURANTE. Envoyée une seule fois par (re)calcul de
// route dans RouteResponse/RouteRecalculatedResponse.steps ; la position
// dans la liste est suivie via NavigationUpdateResponse.current_step_index,
// pas re-envoyée à chaque tick GPS.
data class RouteStepInfo(
    @SerializedName("instruction") val instruction: String,
    @SerializedName("distance_m") val distance_m: Double,
    @SerializedName("duration_s") val duration_s: Double,
    @SerializedName("maneuver_type") val maneuver_type: String
)

data class RouteResponse(
    val geometry: GeoJsonGeometry,
    val total_distance_m: Double,
    val total_duration_s: Double,
    val destination_name: String,
    val steps: List<RouteStepInfo> = emptyList()
)

data class NavigationUpdateResponse(
    val instruction: String,
    val distance_to_maneuver_m: Double,
    val bearing: Double,
    val next_maneuver: String,
    val remaining_duration_s: Double,
    val remaining_distance_m: Double,
    val matched_position: Coordinate?,
    // ETA pour TOUTE la tournee restante (etape courante + chaque etape
    // future), pas seulement la destination en cours -- null seulement si
    // le serveur n'a pas reussi a le calculer (echec OSRM /table), pas
    // "pas d'autre livraison" (voir stops_remaining_after_current pour ça).
    // Gson met null si absent du JSON, donc un serveur pas encore mis à
    // jour ne casse rien ici.
    val tour_remaining_duration_s: Double? = null,
    val tour_remaining_distance_m: Double? = null,
    val stops_remaining_after_current: Int = 0,
    // Index dans la liste RouteResponse/RouteRecalculatedResponse.steps la
    // plus récente -- permet à TurnByTurnSheet de surligner/faire défiler
    // jusqu'à l'étape courante sans recevoir toute la liste à chaque tick.
    val current_step_index: Int = 0
)

data class ArrivalResponse(
    val destination_name: String,
    val destination_index: Int
)

data class RouteRecalculatedResponse(
    val geometry: GeoJsonGeometry,
    val total_distance_m: Double,
    val total_duration_s: Double,
    val destination_name: String,
    val reason: String,
    val steps: List<RouteStepInfo> = emptyList()
)

data class ErrorResponse(
    val code: String,
    val message: String
)

// ---------------------------------------------------------------------------
// Client WebSocket principal
// ---------------------------------------------------------------------------

class NavigationWebSocketClient(private val serverUrl: String) {

    companion object {
        private const val TAG = "NavWSClient"
        private const val INITIAL_RECONNECT_DELAY_MS = 2000L
        private const val MAX_RECONNECT_DELAY_MS = 30000L
        private const val RECONNECT_BACKOFF_MULTIPLIER = 2.0
    }

    private val gson = Gson()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS) // WebSocket indéfiniment ouvert
        .pingInterval(20, TimeUnit.SECONDS)    // Keepalive ping
        .build()

    private var webSocket: WebSocket? = null
    var listener: ServerMessageListener? = null

    var isConnected = false
        private set

    private var shouldReconnect = true
    private var currentReconnectDelay = INITIAL_RECONNECT_DELAY_MS
    private var reconnectAttempts = 0

    interface ServerMessageListener {
        fun onConnected()
        fun onDisconnected()
        fun onReconnecting(attempt: Int)
        fun onMapState(response: MapStateResponse)
        fun onRoute(response: RouteResponse)
        fun onNavigationUpdate(response: NavigationUpdateResponse)
        fun onArrival(response: ArrivalResponse)
        fun onRouteRecalculated(response: RouteRecalculatedResponse)
        fun onTourComplete()
        fun onNavigationStopped()
        fun onError(response: ErrorResponse)
    }

    fun connect() {
        Log.i(TAG, "Connexion WebSocket vers $serverUrl...")
        shouldReconnect = true
        currentReconnectDelay = INITIAL_RECONNECT_DELAY_MS
        reconnectAttempts = 0
        openWebSocket()
    }

    fun disconnect() {
        Log.i(TAG, "Déconnexion WebSocket volontaire")
        shouldReconnect = false
        webSocket?.close(1000, "Client disconnecting")
        webSocket = null
        isConnected = false
    }

    fun send(message: Any): Boolean {
        val ws = webSocket
        if (ws == null || !isConnected) {
            Log.w(TAG, "Impossible d'envoyer le message : non connecté")
            return false
        }
        val json = gson.toJson(message)
        Log.d(TAG, "→ Envoi : $json")
        return ws.send(json)
    }

    private fun openWebSocket() {
        val request = Request.Builder()
            .url(serverUrl)
            .build()

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket connecté avec succès")
                isConnected = true
                currentReconnectDelay = INITIAL_RECONNECT_DELAY_MS
                reconnectAttempts = 0

                // Demander l'état initial dès la connexion
                send(GetMapStateMessage())

                mainHandler.post {
                    listener?.onConnected()
                }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                Log.d(TAG, "← Reçu : $text")
                try {
                    val obj = JsonParser.parseString(text).asJsonObject
                    val type = if (obj.has("type")) obj.get("type").asString else null

                    if (type == null) {
                        Log.w(TAG, "Message reçu sans champ 'type'")
                        return
                    }

                    mainHandler.post {
                        dispatchMessage(type, text)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Erreur parsing message serveur : ${e.message}", e)
                }
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                Log.i(TAG, "WebSocket en cours de fermeture : $code $reason")
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                Log.i(TAG, "WebSocket fermé : $code $reason")
                isConnected = false
                mainHandler.post {
                    listener?.onDisconnected()
                }
                scheduleReconnect()
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "Echec WebSocket : ${t.message}", t)
                isConnected = false
                mainHandler.post {
                    listener?.onDisconnected()
                }
                scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        if (!shouldReconnect) return

        reconnectAttempts++
        Log.i(TAG, "Planification reconnexion #$reconnectAttempts dans ${currentReconnectDelay}ms")

        mainHandler.post {
            listener?.onReconnecting(reconnectAttempts)
        }

        mainHandler.postDelayed({
            if (shouldReconnect) {
                openWebSocket()
            }
        }, currentReconnectDelay)

        currentReconnectDelay = (currentReconnectDelay * RECONNECT_BACKOFF_MULTIPLIER)
            .toLong()
            .coerceAtMost(MAX_RECONNECT_DELAY_MS)
    }

    private fun dispatchMessage(type: String, text: String) {
        val l = listener ?: return
        try {
            when (type) {
                "map_state" -> l.onMapState(gson.fromJson(text, MapStateResponse::class.java))
                "route" -> l.onRoute(gson.fromJson(text, RouteResponse::class.java))
                "navigation_update" -> l.onNavigationUpdate(gson.fromJson(text, NavigationUpdateResponse::class.java))
                "arrival" -> l.onArrival(gson.fromJson(text, ArrivalResponse::class.java))
                "route_recalculated" -> l.onRouteRecalculated(gson.fromJson(text, RouteRecalculatedResponse::class.java))
                "tour_complete" -> l.onTourComplete()
                "navigation_stopped" -> l.onNavigationStopped()
                "error" -> l.onError(gson.fromJson(text, ErrorResponse::class.java))
                else -> Log.w(TAG, "Type de message inconnu : $type")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Erreur dispatch message type=$type : ${e.message}", e)
        }
    }

    fun destroy() {
        disconnect()
        httpClient.dispatcher.executorService.shutdown()
    }
}
