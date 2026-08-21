package com.example.osm_map.planning

import android.content.Context
import android.util.Log
import com.example.osm_map.websocket.data.Trip
import com.example.osm_map.websocket.data.TripService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Gestionnaire du planning courant (mission navigation manuelle, étape 3).
 *
 * Fait le lien entre :
 *  - `TripService` (store en mémoire existant, utilisé par la navigation) ;
 *  - `PlanningStore` (persistance JSON locale).
 *
 * Chaque mutation (ajout, réordonnancement, changement de statut) est
 * immédiatement re-sauvegardée → le planning survit au redémarrage.
 */
object PlanningManager {

    private const val TAG = "PlanningManager"

    private lateinit var store: PlanningStore
    private var currentId: String = ""
    private var currentName: String = ""

    val isInitialized get() = ::store.isInitialized

    /** À appeler au démarrage : recharge le planning courant ou en crée un vide. */
    fun init(context: Context) {
        if (isInitialized) return
        store = PlanningStore(context.applicationContext)

        // ⚠️ Le serveur IA peut déjà avoir envoyé des livraisons (message "trips")
        // pendant LoginActivity, AVANT que MainActivity.onCreate() n'appelle ce
        // init(). Si on charge quand même un planning sauvegardé (ou qu'on en crée
        // un vide), on écrase silencieusement ces livraisons fraîchement reçues.
        // On les adopte donc comme planning courant plutôt que de les perdre.
        if (TripService.trips.isNotEmpty()) {
            val now = Date()
            currentId = "planning_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(now)
            currentName = "Planning du " +
                    SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(now)
            persist()
            store.currentPlanningId = currentId
            Log.i(TAG, "Planning courant initialisé depuis les livraisons déjà reçues (serveur IA) : $currentName (${TripService.trips.size} livraison(s))")
            return
        }

        val savedId = store.currentPlanningId
        val loaded = savedId?.let { store.loadPlanning(it) }
        if (savedId != null && loaded != null) {
            currentId = savedId
            currentName = loaded.first
            TripService.setAll(loaded.second)
            Log.i(TAG, "Planning courant rechargé : $currentName (${loaded.second.size} livraison(s))")
        } else {
            createNewPlanning()
        }
    }

    /** Crée un nouveau planning vide et le rend courant. */
    fun createNewPlanning() {
        val now = Date()
        currentId = "planning_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(now)
        currentName = "Planning du " +
                SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(now)
        TripService.setAll(emptyList())
        persist()
        store.currentPlanningId = currentId
        Log.i(TAG, "Nouveau planning : $currentName")
    }

    val currentPlanningName: String get() = currentName

    /** Ajoute une livraison au planning courant (id auto-généré, statut planified). */
    fun addDelivery(
        name: String,
        clientName: String,
        address: String,
        packageInfo: String,
        latitude: Double,
        longitude: Double
    ): Trip {
        val trip = Trip(
            id          = "del_" + System.currentTimeMillis(),
            name        = name,
            clientName  = clientName,
            address     = address,
            latitude    = latitude,
            longitude   = longitude,
            status      = DeliveryStatus.PLANIFIED,
            packageInfo = packageInfo
        )
        TripService.add(trip)
        persist()
        return trip
    }

    /** Déplace une livraison dans l'ordre du planning (drag & drop). */
    fun moveDelivery(fromIndex: Int, toIndex: Int) {
        TripService.move(fromIndex, toIndex)
        persist()
    }

    /** Supprime une livraison du planning courant puis sauvegarde. */
    fun removeDelivery(tripId: String): Boolean {
        val removed = TripService.removeById(tripId)
        if (removed) persist()
        return removed
    }

    /**
     * Supprime un planning de l'historique. Si c'est le planning courant,
     * un nouveau planning vide est créé pour le remplacer.
     */
    fun deletePlanning(id: String): Boolean {
        val deleted = store.deletePlanning(id)
        if (deleted && id == currentId) createNewPlanning()
        return deleted
    }

    /** Marque une livraison réussie/échouée puis sauvegarde. */
    fun setStatus(tripId: String, status: String) {
        TripService.updateStatus(tripId, status)
        persist()
    }

    /** Prochaine livraison à traiter : première `planified` dans l'ordre. */
    fun nextPlanified(): Trip? =
        TripService.trips.firstOrNull { it.status == DeliveryStatus.PLANIFIED }

    /** Historique des plannings sauvegardés. */
    fun listPlannings(): List<PlanningMeta> = store.listPlannings()

    /**
     * Recharge un planning de l'historique et le rend courant.
     * Tous les statuts sont remis à `planified` (décision du 25/07/2026).
     */
    fun loadPlanning(id: String): Boolean {
        val loaded = store.loadPlanning(id) ?: return false
        currentId = id
        currentName = loaded.first
        TripService.setAll(loaded.second.map { it.copy(status = DeliveryStatus.PLANIFIED) })
        persist()
        store.currentPlanningId = id
        Log.i(TAG, "Planning rechargé : $currentName (statuts remis à planified)")
        return true
    }

    private fun persist() {
        store.savePlanning(currentId, currentName, TripService.trips)
    }

    /**
     * Persiste l'état courant de TripService sous le planning actif.
     * À appeler après une mise à jour externe de TripService (ex. réception
     * de `trips_list` depuis le serveur IA) pour que ces livraisons survivent
     * au redémarrage comme celles ajoutées manuellement.
     */
    fun persistCurrent() {
        if (!isInitialized) return
        persist()
    }
}
