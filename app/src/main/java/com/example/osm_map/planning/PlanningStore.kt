package com.example.osm_map.planning

import android.content.Context
import android.util.Log
import com.example.osm_map.websocket.data.Trip
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Métadonnées d'un planning sauvegardé (pour la liste du menu Plannings). */
data class PlanningMeta(val id: String, val name: String, val tripCount: Int)

/**
 * Persistance locale des plannings (mission navigation manuelle, étape 3).
 *
 * Un fichier JSON par planning dans filesDir/plannings/<id>.json :
 * { "id", "name", "trips": [ { id, name, client_name, address, latitude,
 *   longitude, status, package_info } ] }
 * (mêmes noms de champs snake_case que le protocole d'origine).
 *
 * L'id du planning courant est mémorisé dans les SharedPreferences ;
 * il est resauvegardé à chaque modification → survit au redémarrage.
 */
class PlanningStore(context: Context) {

    companion object {
        private const val TAG = "PlanningStore"
        private const val PREFS = "planning_store"
        private const val KEY_CURRENT_ID = "current_planning_id"
    }

    private val dir = File(context.filesDir, "plannings").apply { mkdirs() }
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var currentPlanningId: String?
        get() = prefs.getString(KEY_CURRENT_ID, null)
        set(value) {
            prefs.edit().putString(KEY_CURRENT_ID, value).apply()
        }

    fun savePlanning(id: String, name: String, trips: List<Trip>) {
        try {
            val json = JSONObject().apply {
                put("id", id)
                put("name", name)
                put("trips", JSONArray().apply {
                    trips.forEach { trip ->
                        put(JSONObject().apply {
                            put("id", trip.id)
                            put("name", trip.name)
                            put("client_name", trip.clientName)
                            put("address", trip.address)
                            put("latitude", trip.latitude)
                            put("longitude", trip.longitude)
                            put("status", trip.status)
                            put("package_info", trip.packageInfo)
                        })
                    }
                })
            }
            File(dir, "$id.json").writeText(json.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Erreur sauvegarde planning $id: ${e.message}")
        }
    }

    /** Retourne (nom, livraisons) ou null si le fichier est absent/corrompu. */
    fun loadPlanning(id: String): Pair<String, List<Trip>>? {
        val file = File(dir, "$id.json")
        if (!file.exists()) return null
        return try {
            val json = JSONObject(file.readText())
            val name = json.optString("name", id)
            val tripsArray = json.optJSONArray("trips") ?: JSONArray()
            val trips = mutableListOf<Trip>()
            for (i in 0 until tripsArray.length()) {
                val obj = tripsArray.getJSONObject(i)
                trips.add(
                    Trip(
                        id          = obj.optString("id"),
                        name        = obj.optString("name"),
                        clientName  = obj.optString("client_name"),
                        address     = obj.optString("address"),
                        latitude    = obj.optDouble("latitude", 0.0),
                        longitude   = obj.optDouble("longitude", 0.0),
                        status      = obj.optString("status", DeliveryStatus.PLANIFIED),
                        packageInfo = obj.optString("package_info")
                    )
                )
            }
            name to trips
        } catch (e: Exception) {
            Log.e(TAG, "Erreur lecture planning $id: ${e.message}")
            null
        }
    }

    /** Supprime définitivement un planning sauvegardé. */
    fun deletePlanning(id: String): Boolean = File(dir, "$id.json").delete()

    /** Tous les plannings sauvegardés, du plus récent au plus ancien. */
    fun listPlannings(): List<PlanningMeta> =
        dir.listFiles { f -> f.extension == "json" }
            ?.sortedByDescending { it.name }
            ?.mapNotNull { file ->
                try {
                    val json = JSONObject(file.readText())
                    PlanningMeta(
                        id = json.optString("id", file.nameWithoutExtension),
                        name = json.optString("name", file.nameWithoutExtension),
                        tripCount = json.optJSONArray("trips")?.length() ?: 0
                    )
                } catch (e: Exception) {
                    null
                }
            }
            ?: emptyList()
}
