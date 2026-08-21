package com.example.osm_map.websocket.data

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.osm_map.planning.DeliveryStatus
import org.json.JSONObject

object TripService {
    private const val TAG = "TripService"
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _trips = mutableListOf<Trip>()
    val trips: List<Trip> get() = _trips.toList()

    var driverSerial: String? = null
        private set

    var onTripsUpdated: ((List<Trip>) -> Unit)? = null

    /**
     * Normalise le vocabulaire de statut du serveur IA (PackageStatus côté Python :
     * in_stock / planned / in_progress_delivery / delivered_successfully / delivery_failure)
     * vers le vocabulaire local (DeliveryStatus : planified / succeeded / failed).
     */
    private fun normalizeServerStatus(raw: String): String = when (raw) {
        "delivered_successfully" -> DeliveryStatus.SUCCEEDED
        "delivery_failure" -> DeliveryStatus.FAILED
        "in_stock", "planned", "in_progress_delivery" -> DeliveryStatus.PLANIFIED
        // Déjà dans le vocabulaire local (ex: mis à jour localement) ou valeur inconnue : on garde tel quel.
        else -> raw
    }

    fun parseTripsNotification(data: JSONObject) {
        driverSerial = data.optString("driver_serial").ifBlank { null }
        val tripsArray = data.optJSONArray("trips") ?: return

        _trips.clear()
        for (i in 0 until tripsArray.length()) {
            val obj = tripsArray.getJSONObject(i)
            // Le serveur IA envoie "name" = adresse complète, "clientName", "packageInfo",
            // "deliveryStatus" (camelCase, pas de clé "address" séparée).
            val serverName = obj.optString("name")
            _trips.add(
                Trip(
                    id          = obj.optString("id"),
                    name        = obj.optString("clientName", serverName),
                    clientName  = obj.optString("clientName"),
                    address     = serverName,
                    latitude    = obj.optDouble("latitude", 0.0),
                    longitude   = obj.optDouble("longitude", 0.0),
                    status      = normalizeServerStatus(obj.optString("deliveryStatus")),
                    packageInfo = obj.optString("packageInfo")
                )
            )
        }

        Log.d(TAG, "✅ ${_trips.size} trip(s) reçu(s) pour driver=$driverSerial")
        mainHandler.post { onTripsUpdated?.invoke(trips) }
    }

    fun getById(id: String): Trip? = _trips.find { it.id == id }

    // ----------------------------------------------------------------
    // Gestion locale du planning (mission navigation manuelle, étape 3)
    // ----------------------------------------------------------------

    /** Remplace toute la liste (chargement d'un planning local). */
    fun setAll(newTrips: List<Trip>) {
        _trips.clear()
        _trips.addAll(newTrips)
        mainHandler.post { onTripsUpdated?.invoke(trips) }
    }

    /** Ajoute une livraison en fin de planning. */
    fun add(trip: Trip) {
        _trips.add(trip)
        mainHandler.post { onTripsUpdated?.invoke(trips) }
    }

    /** Supprime une livraison du planning. */
    fun removeById(id: String): Boolean {
        val removed = _trips.removeAll { it.id == id }
        if (removed) mainHandler.post { onTripsUpdated?.invoke(trips) }
        return removed
    }

    /** Déplace une livraison (drag & drop de l'écran Order deliveries). */
    fun move(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in _trips.indices || toIndex !in _trips.indices) return
        val trip = _trips.removeAt(fromIndex)
        _trips.add(toIndex, trip)
        mainHandler.post { onTripsUpdated?.invoke(trips) }
    }

    fun updateStatus(id: String, newStatus: String) {
        val index = _trips.indexOfFirst { it.id == id }
        if (index != -1) {
            val normalized = normalizeServerStatus(newStatus)
            _trips[index] = _trips[index].copy(status = normalized)
            Log.d(TAG, "Trip $id → status=$normalized (brut=$newStatus)")
            mainHandler.post { onTripsUpdated?.invoke(trips) }
        }
    }

    fun reset() {
        _trips.clear()
        driverSerial = null
        onTripsUpdated = null
        Log.d(TAG, "TripService réinitialisé")
    }
}