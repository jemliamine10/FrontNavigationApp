package com.example.osm_map.planning

/**
 * Statuts d'une livraison (mission navigation manuelle, étape 3).
 * `planified` par défaut, puis `succeeded` ou `failed` selon la réponse
 * du livreur au dialogue d'arrivée. Pas d'état intermédiaire.
 */
object DeliveryStatus {
    const val PLANIFIED = "planified"
    const val SUCCEEDED = "succeeded"
    const val FAILED = "failed"
}
