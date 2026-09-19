package com.example.osm_map.ui

import android.content.res.ColorStateList
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.osm_map.R
import com.example.osm_map.websocket.data.Trip

/**
 * Rendu d'une ligne de livraison (layout `item_trip`), partagé par les deux
 * écrans qui l'affichent : TripsListActivity (consultation) et
 * OrderDeliveriesActivity (réordonnancement).
 *
 * Les deux adaptateurs dupliquaient jusqu'ici le même bind à l'identique —
 * y compris la table des couleurs de statut, écrite deux fois en
 * hexadécimal en dur, avec deux vocabulaires différents
 * ("Delivered"/"Pending" d'un côté, "Succeeded"/"Planned" de l'autre) pour
 * les mêmes états. Un même colis changeait donc de mot selon l'écran d'où
 * on le regardait. Un seul point de rendu ici : les deux listes sont
 * identiques par construction, et le vocabulaire est celui du planning
 * (voir planning/DeliveryStatus.kt).
 *
 * Aucune animation : une liste ne s'anime que sous le doigt du chauffeur
 * (glisser-déposer, balayage). Pas d'entrée en fondu/glissé par ligne —
 * c'est du mouvement non sollicité sur un écran que le serveur IA peut
 * ouvrir en pleine route.
 */
object DeliveryRowBinder {

    /** Libellé + couleur d'un statut, pour le filet et le mot de droite. */
    private data class StatusStyle(val label: String, val colorRes: Int)

    /**
     * Couvre les deux vocabulaires qui arrivent ici : celui du planning
     * local (planified/succeeded/failed, voir DeliveryStatus) et celui du
     * serveur IA (delivered/failure/navigating...), qui peuplent le même
     * champ `Trip.status` selon la source de la livraison.
     */
    private fun styleFor(status: String): StatusStyle = when (status.lowercase()) {
        "succeeded", "delivered", "delivered_successfully", "success" ->
            StatusStyle("Delivered", R.color.status_succeeded_on_dark)
        "failed", "failure", "delivery_failure" ->
            StatusStyle("Failed", R.color.status_failed_on_dark)
        "in_progress", "delivering", "navigating" ->
            StatusStyle("On the way", R.color.brand_on_dark)
        else ->
            StatusStyle("Planned", R.color.status_planned_on_dark)
    }

    /**
     * @param position index 0-based dans la tournée — affiché en numéro
     *        d'arrêt (1-based) dans sa propre colonne. Le préfixe "1. "
     *        collé devant le nom du colis par l'écran de réordonnancement
     *        a disparu : le numéro est une donnée de la ligne, pas une
     *        partie du nom.
     */
    fun bind(row: View, trip: Trip, position: Int) {
        val context = row.context
        val style = styleFor(trip.status)
        val statusColor = ContextCompat.getColor(context, style.colorRes)

        row.findViewById<TextView>(R.id.txtStopNumber).text = (position + 1).toString()
        row.findViewById<TextView>(R.id.txtTripName).text = trip.name.ifBlank { trip.id }

        row.findViewById<View>(R.id.statusRail).backgroundTintList =
            ColorStateList.valueOf(statusColor)

        row.findViewById<TextView>(R.id.txtStatus).apply {
            text = style.label
            setTextColor(statusColor)
        }

        setOptional(row.findViewById(R.id.txtClient), trip.clientName)
        setOptional(row.findViewById(R.id.txtAddress), trip.address)
        setOptional(row.findViewById(R.id.txtPackage), trip.packageInfo)
    }

    /** Masque la ligne plutôt que d'afficher un libellé vide. */
    private fun setOptional(view: TextView, value: String) {
        if (value.isBlank()) {
            view.visibility = View.GONE
        } else {
            view.visibility = View.VISIBLE
            view.text = value
        }
    }
}
