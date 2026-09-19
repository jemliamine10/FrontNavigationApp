package com.example.osm_map.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.osm_map.R
import com.example.osm_map.planning.DeliveryStatus
import com.example.osm_map.websocket.data.Trip
import com.example.osm_map.websocket.data.TripService

/**
 * Liste des livraisons de la tournée courante (voir activity_trips_list.xml
 * pour les choix de mise en page). Ouvrable à la main depuis la barre
 * d'actions de la carte, ou par la voix : le serveur IA peut la pousser en
 * pleine route via DeliveryActionService.onShowDeliveriesList — c'est
 * pourquoi cet écran suit les mêmes règles de lisibilité en conduite que la
 * carte (chrome sombre, rien sous 16sp).
 */
class TripsListActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyContainer: LinearLayout
    private lateinit var txtSummary: TextView

    /**
     * Rappel TripService installé par l'écran appelant (MainActivity y
     * persiste le planning et le repousse au serveur de navigation).
     * `onTripsUpdated` est un champ unique sur un objet global : cet écran
     * l'écrasait puis le remettait à null en partant, ce qui débranchait
     * silencieusement la sauvegarde du planning pour le reste de la
     * session. Sans conséquence tant que l'écran n'était atteignable que
     * par commande vocale ; la barre d'actions de la carte y mène
     * maintenant d'un doigt, donc on le chaîne et on le rend en partant.
     */
    private var callerCallback: ((List<Trip>) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trips_list)

        recyclerView   = findViewById(R.id.recyclerView)
        emptyContainer = findViewById(R.id.emptyContainer)
        txtSummary     = findViewById(R.id.txtSummary)

        recyclerView.layoutManager = LinearLayoutManager(this)

        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }

        // Seul chemin d'accès à l'écran de réordonnancement, qui n'était
        // déclaré nulle part avant cette passe (voir AndroidManifest.xml).
        findViewById<ImageView>(R.id.btnReorder).setOnClickListener {
            startActivity(Intent(this, OrderDeliveriesActivity::class.java))
        }

        loadTrips()
        callerCallback = TripService.onTripsUpdated
        TripService.onTripsUpdated = { trips ->
            callerCallback?.invoke(trips)
            loadTrips()
        }
    }

    override fun onResume() {
        super.onResume()
        // L'écran de réordonnancement modifie la tournée dans le dos de
        // celui-ci (déplacement, suppression) : on relit en revenant
        // plutôt que de laisser une liste périmée à l'écran.
        loadTrips()
    }

    private fun loadTrips() {
        val trips = TripService.trips
        txtSummary.text = summaryOf(trips)
        if (trips.isEmpty()) {
            emptyContainer.visibility = View.VISIBLE
            recyclerView.visibility   = View.GONE
        } else {
            emptyContainer.visibility = View.GONE
            recyclerView.visibility   = View.VISIBLE
            recyclerView.adapter = TripAdapter(trips)
        }
    }

    /**
     * Remplace le badge compteur "0" en pastille bleue de l'ancienne
     * version : un nombre seul, sans unité ni contexte, oblige le chauffeur
     * à deviner de quoi il est le compte. Une phrase se lit d'un coup.
     */
    private fun summaryOf(trips: List<Trip>): String {
        if (trips.isEmpty()) return "No stops on this route"
        val done = trips.count { it.status == DeliveryStatus.SUCCEEDED }
        val stops = if (trips.size == 1) "1 stop" else "${trips.size} stops"
        return if (done == 0) stops else "$stops · $done delivered"
    }

    override fun onDestroy() {
        super.onDestroy()
        TripService.onTripsUpdated = callerCallback
    }

    // ----------------------------------------------------------------
    // RecyclerView Adapter
    // ----------------------------------------------------------------

    private inner class TripAdapter(private val trips: List<Trip>) :
        RecyclerView.Adapter<TripAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_trip, parent, false)
            return ViewHolder(view)
        }

        // Rendu partagé avec l'écran de réordonnancement — voir
        // DeliveryRowBinder pour la raison (les deux listes affichaient des
        // mots différents pour les mêmes statuts).
        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            DeliveryRowBinder.bind(holder.itemView, trips[position], position)
        }

        override fun getItemCount() = trips.size
    }
}
